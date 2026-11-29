import 'dart:io';

import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/data/local/app_database.dart';
import 'package:sqlite3/sqlite3.dart';

void main() {
  test('低于初始基座的数据库拒绝升级，且不删除已有数据', () async {
    final directory = await Directory.systemTemp.createTemp(
      'missionbook-migration-',
    );
    addTearDown(() => directory.delete(recursive: true));
    final file = File('${directory.path}/mission_book.sqlite');

    final original = AppDatabase(executor: NativeDatabase(file));
    await original
        .into(original.missions)
        .insert(
          MissionsCompanion.insert(
            id: 'kept',
            title: '需要保留的任务',
            createdAt: 1,
            updatedAt: 1,
          ),
        );
    await original.close();

    // 模拟上一个开发结构：版本号低于 v19，但业务表里已有数据。
    final raw = sqlite3.open(file.path);
    raw.execute('PRAGMA user_version = 18');
    raw.close();

    final opened = AppDatabase(executor: NativeDatabase(file));
    await expectLater(
      opened.select(opened.missions).get(),
      throwsA(
        isA<StateError>().having(
          (error) => error.message,
          'message',
          contains('初始数据基座'),
        ),
      ),
    );
    await opened.close();

    // 升级被拒绝时原文件必须保持可读，不能被删表重建。
    final check = sqlite3.open(file.path);
    try {
      expect(
        check.select('SELECT title FROM missions WHERE id = ?', [
          'kept',
        ]).single['title'],
        '需要保留的任务',
      );
    } finally {
      check.close();
    }
  });
}
