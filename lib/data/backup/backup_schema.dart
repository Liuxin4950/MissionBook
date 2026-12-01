import 'dart:convert';

import 'package:crypto/crypto.dart';
import 'package:drift/drift.dart' show Table, TableInfo;

import '../local/app_database.dart';
import '../local/memory_tombstone.dart';

/// v19 的忘记仍是软删除，恢复时升级为 v20 的墓碑。
/// 这是唯一的旧版本特例：当前结构不是 v20 时必须补显式升级链，
/// 不能继续用这个常量把 v19 行数据直接塞进更新的表结构。
const legacyBackupVersion = 19;
const _legacySupportedSchemaVersion = 20;

/// 当前结构的指纹：版本、表列集合、索引与触发器名称；只用于同版本完整性校验。
Future<String> schemaFingerprint(AppDatabase db) =>
    _schemaFingerprint(db, db.schemaVersion, const {});

/// 恢复时按备份声明的版本重建期望指纹。
/// v19 与 v20 的差异是 memory_items.content_hash 列与 tombstone 索引；
/// 两者都从期望结构中排除，才能复现 v19 导出时的指纹。
Future<String> restoreSchemaFingerprint(AppDatabase db, int version) {
  if (version == db.schemaVersion) return schemaFingerprint(db);
  if (version == legacyBackupVersion) {
    if (db.schemaVersion != _legacySupportedSchemaVersion) {
      throw const FormatException('当前版本不再直接支持 v19 备份，请先升级到对应版本后再恢复');
    }
    return _schemaFingerprint(
      db,
      version,
      const {
        'memory_items': {'content_hash'},
      },
      omittedObjects: const {'memory_items_tombstone'},
    );
  }
  throw const FormatException('备份数据库版本与当前应用不一致，请使用对应版本导出或恢复');
}

Future<String> _schemaFingerprint(
  AppDatabase db,
  int version,
  Map<String, Set<String>> omittedColumns, {
  Set<String> omittedObjects = const {},
}) async {
  final tables = [
    for (final table in db.allTables)
      '${table.actualTableName}(${_tableColumns(table, omittedColumns[table.actualTableName])})',
  ]..sort();
  final objects = await db
      .customSelect(
        "SELECT type,name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' AND type IN ('index','trigger') ORDER BY type,name",
      )
      .get();
  return sha256
      .convert(
        utf8.encode(
          jsonEncode({
            'version': version,
            'tables': tables,
            'objects': [
              for (final row in objects)
                if (!omittedObjects.contains(row.read<String>('name')))
                  '${row.read<String>('type')}:${row.read<String>('name')}',
            ],
          }),
        ),
      )
      .toString();
}

/// 保持 v19 导出时的表列文本格式（列表直接插入字符串），否则旧备份指纹无法复现。
String _tableColumns(TableInfo<Table, dynamic> table, Set<String>? omitted) {
  final columns = [
    for (final column in table.$columns)
      if (!(omitted?.contains(column.$name) ?? false)) column.$name,
  ]..sort();
  return columns.toString();
}

/// 把 v19 备份的行数据升级到 v20；只改行数据，不执行备份内 SQL 或 DDL。
/// 与数据库迁移共用 [memoryContentHash] 与回执脱敏规则：旧 forgotten 行清空正文
/// 并留下哈希，删除这些条目的版本、情节与流程行，记忆回执脱敏保留。
void upgradeBackupRows(
  Map<String, List<Map<String, Object?>>> rows,
  int fromVersion,
) {
  if (fromVersion != legacyBackupVersion) {
    throw FormatException('缺少 v$fromVersion 备份的行数据升级规则');
  }
  final items = rows['memory_items'];
  final versions = rows['memory_versions'];
  final episodes = rows['memory_episodes'];
  final procedures = rows['memory_procedures'];
  if (items == null ||
      versions == null ||
      episodes == null ||
      procedures == null) {
    throw const FormatException('备份表不完整或不属于当前应用');
  }
  final forgotten = <String>{};
  for (final row in items) {
    if (row.containsKey('content_hash')) {
      throw const FormatException('备份列与当前结构不一致');
    }
    if (row['forgotten'] != 1) {
      row['content_hash'] = null;
      continue;
    }
    final id = row['id'];
    final content = row['content'];
    if (id is! String || content is! String) {
      throw const FormatException('备份行数据无效');
    }
    row['content_hash'] = memoryContentHash(content);
    row['content'] = '';
    forgotten.add(id);
  }
  for (final table in [versions, episodes, procedures]) {
    table.removeWhere((row) => forgotten.contains(row['item_id']));
  }
  // 旧回执可能保存了正文片段；按与仓储相同的规则脱敏，保留可重放与其余清单项。
  for (final row in rows['operation_receipts'] ?? const []) {
    if (row['kind'] == 'memory_save') {
      final entityId = row['entity_id'];
      if (entityId is String && forgotten.contains(entityId)) {
        row['result_json'] = jsonEncode(forgottenSaveReceipt(entityId));
      }
    } else if (row['kind'] == 'memory_selection') {
      final result = row['result_json'];
      if (result is! String) continue;
      final sanitized = sanitizedSelectionResult(result, forgotten);
      if (sanitized != null) row['result_json'] = sanitized;
    }
  }
}

/// 只用当前结构的表列与参数绑定写入行数据；触发器在写入期间停用，结束后重建。
Future<void> replaceAllRows(
  AppDatabase db,
  Map<String, List<Map<String, Object?>>> rows,
) => db.transaction(() async {
  final triggers = await db
      .customSelect("SELECT name,sql FROM sqlite_master WHERE type='trigger'")
      .get();
  await db.customStatement('PRAGMA defer_foreign_keys=ON');
  for (final trigger in triggers) {
    final name = trigger.read<String>('name').replaceAll('"', '""');
    await db.customStatement('DROP TRIGGER "$name"');
  }
  for (final table in db.allTables.toList().reversed) {
    await db.customStatement('DELETE FROM "${table.actualTableName}"');
  }
  for (final table in db.allTables) {
    final columns = table.$columns.map((column) => column.$name).toList();
    final sql =
        'INSERT INTO "${table.actualTableName}" (${columns.map((name) => '"$name"').join(',')}) VALUES (${List.filled(columns.length, '?').join(',')})';
    for (final row in rows[table.actualTableName]!) {
      await db.customStatement(sql, [
        for (final column in columns) row[column],
      ]);
    }
  }
  for (final trigger in triggers) {
    await db.customStatement(trigger.read<String>('sql'));
  }
  if ((await db.customSelect('PRAGMA foreign_key_check').get()).isNotEmpty) {
    throw const FormatException('备份数据关联损坏，恢复已回滚');
  }
});
