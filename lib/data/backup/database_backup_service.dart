import 'dart:convert';

import 'package:archive/archive.dart';
import 'package:flutter/foundation.dart';

import '../../application/backup/backup_service.dart';
import '../../application/attachments/attachment_coordinator.dart';
import '../assistant/drift_session_store.dart';
import '../cloud/drift_mission_sync_replica.dart';
import '../local/app_database.dart';
import '../repositories/drift_mission_repository.dart';
import 'backup_archive.dart';
import 'backup_schema.dart';
import 'local_resources.dart';

/// 事务只捕获数据库快照；附件在共享互斥保护下读取，编码和压缩不占写锁。
class DatabaseBackupService implements BackupExporter {
  DatabaseBackupService({
    required this.database,
    required this.readAttachment,
    this.attachments,
    this.localResources,
  });
  final AppDatabase database;
  final Future<Uint8List> Function(String key) readAttachment;
  final AttachmentCoordinator? attachments;
  final LocalResourceStore? localResources;

  @override
  Future<Uint8List> create({
    Set<BackupResource> resources = defaultBackupResources,
  }) async {
    final files =
        await (attachments?.synchronized(() => _collectFiles(resources)) ??
            _collectFiles(resources));
    return compute(_encode, files);
  }

  Future<Map<String, Uint8List>> _collectFiles(
    Set<BackupResource> resources,
  ) async {
    final snapshot = await database.transaction(() async {
      final tables = <String, List<Map<String, Object?>>>{};
      for (final table in database.allTables) {
        final name = table.actualTableName.replaceAll('"', '""');
        tables[name] =
            (await database.customSelect('SELECT * FROM "$name"').get())
                .map((row) => row.data)
                .where(
                  (row) =>
                      name != 'app_settings' ||
                      (!DriftSessionStore.isDerivedSetting(row['key']) &&
                          !DriftMissionSyncReplica.isLocalSetting(row['key'])),
                )
                .toList();
      }
      return (
        fingerprint: await schemaFingerprint(database),
        tables: tables,
        sessions: await database.select(database.assistantSessions).get(),
        records: await database.select(database.assistantSessionRecords).get(),
        references: await DriftMissionRepository(
          database,
        ).referencedAttachmentKeys(),
        capturedAt: DateTime.now().toUtc(),
      );
    });
    final databaseJson = Uint8List.fromList(
      utf8.encode(
        jsonEncode({
          'schemaVersion': database.schemaVersion,
          'tables': snapshot.tables,
        }),
      ),
    );
    final result = <String, Uint8List>{backupDatabaseEntry: databaseJson};
    // 可阅读的会话日志与 SQL 使用同一事务快照，不读取安全存储中的凭据。
    final sessions = snapshot.sessions;
    final records = snapshot.records;
    final bySession = <String, List<Map<String, Object?>>>{};
    records.sort((a, b) => a.sequence.compareTo(b.sequence));
    for (final record in records) {
      (bySession[record.sessionId] ??= []).add({
        'sequence': record.sequence,
        'timestamp': DateTime.fromMillisecondsSinceEpoch(
          record.timestamp,
          isUtc: true,
        ).toIso8601String(),
        'type': record.type,
        'data': jsonDecode(record.data),
        'version': record.version,
        'ignorable': record.ignorable,
      });
    }
    result['assistant-conversations.json'] = Uint8List.fromList(
      utf8.encode(
        const JsonEncoder.withIndent('  ').convert({
          'format': 'mission-book-assistant-conversations',
          'version': 1,
          'conversations': [
            for (final session in sessions)
              {
                'id': session.id,
                'title': session.title,
                'createdAt': DateTime.fromMillisecondsSinceEpoch(
                  session.createdAt,
                  isUtc: true,
                ).toIso8601String(),
                'updatedAt': DateTime.fromMillisecondsSinceEpoch(
                  session.updatedAt,
                  isUtc: true,
                ).toIso8601String(),
                'missionId': session.missionId,
                'goalId': session.goalId,
                'nodeId': session.nodeId,
                'records': bySession[session.id] ?? [],
              },
          ],
        }),
      ),
    );
    final references = snapshot.references;
    for (final key in references) {
      result[key] = await readAttachment(key);
    }
    final local =
        await localResources?.collect(resources) ?? const <String, Uint8List>{};
    result.addAll(local);
    final localSections = local.containsKey(localResourcesEntry)
        ? jsonDecode(utf8.decode(local[localResourcesEntry]!)) as Map
        : const <String, Object?>{};
    final included = <String>[
      if (localSections.containsKey('assistantSettings'))
        BackupResource.assistantSettings.name,
      if (localSections.containsKey('localProfile') ||
          localSections.containsKey('motion') ||
          localSections.containsKey('reminders'))
        BackupResource.localPreferences.name,
      if (local.keys.any((name) => name.startsWith(speechEntryPrefix)))
        BackupResource.speechModel.name,
    ];
    result['manifest.json'] = Uint8List.fromList(
      utf8.encode(
        const JsonEncoder.withIndent('  ').convert({
          'format': 'mission-book-backup',
          'formatVersion': backupFormatVersion,
          'databaseVersion': database.schemaVersion,
          'databaseFormat': 'json',
          'schemaFingerprint': snapshot.fingerprint,
          'exportedAt': snapshot.capturedAt.toIso8601String(),
          'attachments': result.keys
              .where((key) => key.startsWith('attachments/'))
              .toList(),
          'readableConversations': 'assistant-conversations.json',
          'resources': included,
          'excludes': ['drafts', 'temporaryFiles', 'notificationMetadata'],
        }),
      ),
    );
    result['README.txt'] = Uint8List.fromList(
      utf8.encode(
        'Mission Book 本地备份\n\n本 ZIP 未加密，包含 API Key 等敏感信息：请勿公开分享或上传到不受控的存储位置；已导出的旧备份无法追溯加密或清除。\n\ndatabase.json 是一致事务内导出的当前结构行数据，包含全部应用表与数据库版本；结构与版本由 manifest 的指纹校验。\nattachments/ 保存记录、任务材料与撤销历史引用的原件。\nassistant-conversations.json 提供同一快照中的会话索引和完整原始日志，包括已发送消息、引用、附件内容及工具结果。\nlocal-resources.json 按导出时的勾选保存 API Key、助手设置、本机资料、页面动效与提醒偏好。\nspeech/ 仅在勾选离线语音模型时出现，保存已下载并通过校验的模型原件。\nmanifest.json 记录格式、导出时间、附件清单与本次带走的本机资源。\n记忆的“彻底清除”只清除数据库记忆表、版本、派生行与含正文的记忆操作回执；本包中的原始会话日志、对话简报与其中的工具回执不改写，模型服务商日志与助手已生成回复也不追溯。\n在应用的数据备份页选择 ZIP，核对范围并确认后可恢复全部业务数据；包内存在的本机资源会一并写回，未包含的类别保留目标设备当前值。\n不含未发送草稿与缓存文件。\n',
      ),
    );
    return result;
  }

  static Uint8List _encode(Map<String, Uint8List> files) {
    final archive = Archive();
    for (final entry in files.entries) {
      archive.addFile(ArchiveFile(entry.key, entry.value.length, entry.value));
    }
    return Uint8List.fromList(ZipEncoder().encode(archive));
  }
}
