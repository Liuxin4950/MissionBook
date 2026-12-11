import 'dart:convert';
import 'dart:typed_data';

import 'package:archive/archive.dart';
import 'package:crypto/crypto.dart';
import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/data/backup/backup_archive_v3.dart';
import 'package:mission_book/data/backup/backup_manifest.dart';
import 'package:mission_book/data/backup/backup_schema.dart';
import 'package:mission_book/data/local/app_database.dart';

void main() {
  test('v3 清单与开发归档被严格解析', () {
    final attachmentBytes = utf8.encode('image-bytes');
    final developmentBytes = utf8.encode('development-zip');
    final bytes = _zip({
      'manifest.json': _json({
        'format': 'mission-book-backup',
        'formatVersion': 3,
        'databaseVersion': 21,
        'schemaFingerprint': 'fingerprint',
        'exportedAt': '2026-12-08T00:00:00.000Z',
        'sections': [
          {
            'name': 'business',
            'entry': 'database.json',
            'rows': {'missions': 0},
          },
          {
            'name': 'assistant',
            'entry': 'database.json',
            'rows': {'assistant_sessions': 0},
          },
          {
            'name': 'assistantReadable',
            'entry': 'assistant-conversations.json',
          },
          {
            'name': 'developmentSessions',
            'entry': 'development/manifest.json',
            'sessions': 1,
            'bytes': developmentBytes.length,
          },
        ],
        'attachments': [
          {
            'key': 'attachments/owner/id.png',
            'bytes': attachmentBytes.length,
            'sha256': sha256.convert(attachmentBytes).toString(),
          },
        ],
        'credentialPolicy': 'excluded',
        'excludes': [
          'drafts',
          'temporaryFiles',
          'notificationMetadata',
          'credentials',
        ],
      }),
      'database.json': _json({
        'schemaVersion': 21,
        'tables': {
          'missions': <Object?>[],
          'assistant_sessions': <Object?>[],
          'assistant_session_records': <Object?>[],
        },
      }),
      'assistant-conversations.json': _json({
        'format': 'mission-book-assistant-conversations',
        'version': 1,
        'conversations': <Object?>[],
      }),
      'development/manifest.json': _json({
        'version': 1,
        'sessions': [
          {
            'sessionId': 'session-1',
            'title': '归档会话',
            'updatedAt': '2026-12-08T00:00:00.000Z',
            'bytes': developmentBytes.length,
            'sha256': sha256.convert(developmentBytes).toString(),
            'entry': 'development/sessions/session-1.zip',
          },
        ],
        'failed': <Object?>[],
        'workspaces': <Object?>[],
      }),
      'development/sessions/session-1.zip': developmentBytes,
      'attachments/owner/id.png': attachmentBytes,
    });

    final archive = decodeBackupArchiveV3(bytes);

    expect(archive.formatVersion, 3);
    expect(archive.databaseVersion, 21);
    expect(archive.sections.length, 4);
    expect(archive.rows['missions'], isEmpty);
    expect(archive.attachments.keys, ['attachments/owner/id.png']);
    expect(archive.developmentSessions.single.sessionId, 'session-1');
    expect(archive.developmentFailures, isEmpty);
  });

  test('v2 备份仍按兼容分支解析', () {
    final bytes = _zip({
      'manifest.json': _json({
        'format': 'mission-book-backup',
        'formatVersion': 2,
        'databaseVersion': 21,
        'databaseFormat': 'json',
        'schemaFingerprint': 'fingerprint',
        'exportedAt': '2026-12-08T00:00:00.000Z',
        'attachments': <Object?>[],
        'resources': <Object?>[],
      }),
      'database.json': _json({
        'schemaVersion': 21,
        'tables': <String, Object?>{},
      }),
    });

    final archive = decodeBackupArchiveV3(bytes);

    expect(archive.formatVersion, 2);
    expect(archive.databaseVersion, 21);
    expect(
      archive.sections.map((section) => section.section),
      containsAll([
        BackupSection.business,
        BackupSection.assistant,
        BackupSection.assistantReadable,
      ]),
    );
  });

  test('附件 sha256 不一致被拒绝', () {
    final attachmentBytes = utf8.encode('image-bytes');
    final bytes = _zip({
      'manifest.json': _json({
        'format': 'mission-book-backup',
        'formatVersion': 3,
        'databaseVersion': 21,
        'schemaFingerprint': 'fingerprint',
        'exportedAt': '2026-12-08T00:00:00.000Z',
        'sections': [
          {'name': 'business', 'entry': 'database.json'},
        ],
        'attachments': [
          {
            'key': 'attachments/owner/id.png',
            'bytes': attachmentBytes.length,
            'sha256': sha256.convert(utf8.encode('other')).toString(),
          },
        ],
        'credentialPolicy': 'excluded',
        'excludes': <Object?>[],
      }),
      'database.json': _json({
        'schemaVersion': 21,
        'tables': <String, Object?>{},
      }),
      'attachments/owner/id.png': attachmentBytes,
    });

    expect(() => decodeBackupArchiveV3(bytes), throwsA(isA<FormatException>()));
  });

  test('开发归档条目缺失被拒绝', () {
    final bytes = _zip({
      'manifest.json': _json({
        'format': 'mission-book-backup',
        'formatVersion': 3,
        'databaseVersion': 21,
        'schemaFingerprint': 'fingerprint',
        'exportedAt': '2026-12-08T00:00:00.000Z',
        'sections': [
          {'name': 'developmentSessions', 'entry': 'development/manifest.json'},
        ],
        'attachments': <Object?>[],
        'credentialPolicy': 'excluded',
        'excludes': <Object?>[],
      }),
      'development/manifest.json': _json({
        'version': 1,
        'sessions': [
          {
            'sessionId': 'session-1',
            'title': '归档会话',
            'updatedAt': '2026-12-08T00:00:00.000Z',
            'bytes': 8,
            'sha256': sha256.convert(utf8.encode('12345678')).toString(),
            'entry': 'development/sessions/session-1.zip',
          },
        ],
        'failed': <Object?>[],
        'workspaces': <Object?>[],
      }),
    });

    expect(() => decodeBackupArchiveV3(bytes), throwsA(isA<FormatException>()));
  });

  test('PreparedBackup 同时提供 archive、rows 与 v2 预览', () async {
    final database = AppDatabase(executor: NativeDatabase.memory());
    addTearDown(database.close);
    final tables = <String, Object?>{};
    for (final table in database.allTables) {
      tables[table.actualTableName] =
          (await database
                  .customSelect('SELECT * FROM "${table.actualTableName}"')
                  .get())
              .map((row) => row.data)
              .toList();
    }
    final bytes = _zip({
      'manifest.json': _json({
        'format': 'mission-book-backup',
        'formatVersion': 2,
        'databaseVersion': database.schemaVersion,
        'databaseFormat': 'json',
        'schemaFingerprint': await schemaFingerprint(database),
        'exportedAt': '2026-12-08T00:00:00.000Z',
        'attachments': <Object?>[],
        'resources': <Object?>[],
      }),
      'database.json': _json({
        'schemaVersion': database.schemaVersion,
        'tables': tables,
      }),
    });

    final prepared = await prepareBackupArchive(
      database: database,
      bytes: bytes,
    );

    expect(prepared.archive, isA<BackupArchiveV3>());
    expect(prepared.rows.keys, contains('missions'));
    expect(prepared.tables, prepared.rows);
    expect(prepared.preview.formatVersion, 2);
    expect(prepared.preview.sections, prepared.archive.sections);
    expect(prepared.preview.rows['missions'], 0);
    expect(prepared.preview.currentRows, contains('missions'));
    expect(prepared.preview.replaceable, contains(BackupSection.business));
    expect(prepared.preview.kept, isEmpty);
    expect(prepared.preview.attachmentCount, 0);
    expect(prepared.preview.warnings, contains('备份未包含附件'));
  });
}

Uint8List _json(Object? value) =>
    Uint8List.fromList(utf8.encode(jsonEncode(value)));

Uint8List _zip(Map<String, List<int>> entries) {
  final archive = Archive();
  for (final entry in entries.entries) {
    archive.addFile(ArchiveFile(entry.key, entry.value.length, entry.value));
  }
  return Uint8List.fromList(ZipEncoder().encode(archive));
}
