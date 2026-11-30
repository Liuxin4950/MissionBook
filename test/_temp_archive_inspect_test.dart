import 'dart:convert';
import 'dart:io';
import 'package:archive/archive.dart';
import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/data/backup/backup_schema.dart';
import 'package:mission_book/data/local/app_database.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('inspect source columns against current schema', () async {
    final bytes = await File('/sdcard/Download/MiShare/MissionBook-2026-11-30T16-47-35-033387Z.zip').readAsBytes();
    final archive = ZipDecoder().decodeBytes(bytes, verify: true);
    final database = jsonDecode(utf8.decode(archive.findFile('database.json')!.content as List<int>)) as Map;
    final sourceTables = (database['tables'] as Map).cast<String, dynamic>();
    final db = AppDatabase(executor: NativeDatabase.memory());
    try {
      final names = db.allTables.map((table) => table.actualTableName).toSet();
      print('CURRENT_VERSION=${db.schemaVersion} TABLE_COUNT=${names.length} SOURCE_VERSION=${database['schemaVersion']} SOURCE_TABLE_COUNT=${sourceTables.length}');
      print('MISSING_TABLES=${names.difference(sourceTables.keys.toSet()).toList()..sort()}');
      print('UNKNOWN_TABLES=${sourceTables.keys.toSet().difference(names).toList()..sort()}');
      for (final table in db.allTables) {
        final name = table.actualTableName;
        final currentColumns = table.$columns.map((column) => column.$name).toSet();
        final rows = sourceTables[name] as List;
        final sourceColumns = rows.isEmpty ? currentColumns : (rows.first as Map).keys.cast<String>().toSet();
        final missing = currentColumns.difference(sourceColumns).toList()..sort();
        final extra = sourceColumns.difference(currentColumns).toList()..sort();
        if (missing.isNotEmpty || extra.isNotEmpty) print('DIFF $name rows=${rows.length} missing=$missing extra=$extra');
      }
      print('CURRENT_FINGERPRINT=${await schemaFingerprint(db)}');
    } finally {
      await db.close();
    }
  });
}
