import 'dart:io';
import 'dart:typed_data';

import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/application/attachments/attachment_coordinator.dart';
import 'package:mission_book/application/attachments/attachment_file_service.dart';
import 'package:mission_book/data/assistant/drift_session_store.dart';
import 'package:mission_book/data/backup/backup_archive.dart';
import 'package:mission_book/data/backup/database_backup_restorer.dart';
import 'package:mission_book/data/local/app_database.dart';
import 'package:mission_book/data/repositories/drift_mission_repository.dart';

class _Store implements AttachmentStore {
  final values = <String, Uint8List>{};
  @override
  Future<void> writeNew(String key, Uint8List bytes) async =>
      values[key] = Uint8List.fromList(bytes);
  @override
  Future<Uint8List> read(String key) async => values[key]!;
  @override
  Future<void> delete(String key) async => values.remove(key);
  @override
  Future<Set<String>> listKeys() async => values.keys.toSet();
}

class _Picker implements ImageAttachmentPicker {
  @override
  Future<SelectedAttachment?> pick() async => null;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('v19 address backup passes the application restore preflight', () async {
    final bytes = await File(
      '/sdcard/Download/MiShare/MissionBook-2026-11-30T16-47-35-033387Z-v19-addresses.zip',
    ).readAsBytes();
    final payload = decodeBackupArchive(bytes);
    final rows = (payload['tables'] as Map)['missions'] as List;
    final located = rows
        .where((row) => (row as Map)['location'] != null)
        .length;
    expect(payload['version'], 19);
    expect(rows.length, 226);
    expect(located, 202);

    final database = AppDatabase(executor: NativeDatabase.memory());
    final store = _Store();
    final repository = DriftMissionRepository(database);
    final attachmentService = AttachmentFileService(
      store: store,
      picker: _Picker(),
    );
    final coordinator = AttachmentCoordinator(
      referencedKeys: repository.referencedAttachmentKeys,
      files: attachmentService,
    );
    final restorer = DatabaseBackupRestorer(
      database: database,
      files: store,
      attachments: coordinator,
    );
    try {
      final plan = await restorer.prepareRestore(bytes);
      expect(plan.counts['missions'], 226);
      expect(plan.counts['assistant_session_records'], 560);
      expect(plan.attachmentCount, 15);
      final result = await restorer.restore(plan);
      expect(result.counts['missions'], 226);
      expect(store.values.length, 15);
      final locatedAfterRestore = (await database.customSelect(
        'SELECT COUNT(*) AS n FROM missions WHERE location IS NOT NULL',
      ).getSingle()).read<int>('n');
      expect(locatedAfterRestore, 202);
      expect(await database.customSelect('PRAGMA foreign_key_check').get(), isEmpty);
    } finally {
      await database.close();
    }
  });
}
