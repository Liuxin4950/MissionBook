import 'dart:convert';
import 'dart:io';

import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/data/local/app_database.dart';
import 'package:mission_book/data/local/memory_tombstone.dart';
import 'package:mission_book/data/repositories/drift_memory_repository.dart';
import 'package:sqlite3/sqlite3.dart';

/// v19 的 forgotten 行是软删除；v20 迁移必须清空正文、补哈希并删除版本与派生行。
void main() {
  test('迁移 19→20 把 forgotten 行改成墓碑，活动记忆与其余版本保持原样', () async {
    final directory = await Directory.systemTemp.createTemp(
      'missionbook-migration-v20-',
    );
    addTearDown(() => directory.delete(recursive: true));
    final file = File('${directory.path}/mission_book.sqlite');
    const forgottenContent = '旧版本中仍保留的忘记正文\n 需要清除  ';
    const liveContent = '仍然有效的记忆';

    final created = AppDatabase(executor: NativeDatabase(file));
    await created.customStatement(
      'INSERT INTO memory_items(id,layer,topic_id,content,certainty,importance,'
      'created_at,updated_at,expires_at,forgotten,user_edited,source_kind,'
      'source_ref,goal_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      [
        'forgotten',
        'semantic',
        null,
        forgottenContent,
        'stated',
        50,
        1,
        1,
        null,
        1,
        1,
        'user',
        null,
        null,
      ],
    );
    await created.customStatement(
      'INSERT INTO memory_items(id,layer,topic_id,content,certainty,importance,'
      'created_at,updated_at,expires_at,forgotten,user_edited,source_kind,'
      'source_ref,goal_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      [
        'live',
        'semantic',
        null,
        liveContent,
        'stated',
        50,
        1,
        1,
        null,
        0,
        0,
        'assistant',
        null,
        null,
      ],
    );
    for (final (id, itemId, kind) in [
      ('version-add', 'forgotten', 'add'),
      ('version-forget', 'forgotten', 'forget'),
      ('version-live', 'live', 'add'),
    ]) {
      await created.customStatement(
        'INSERT INTO memory_versions(id,item_id,change_kind,before_json,'
        'after_json,reason,operation_id,actor,created_at) VALUES (?,?,?,?,?,?,?,?,?)',
        [
          id,
          itemId,
          kind,
          null,
          '{"content":"$forgottenContent"}',
          'migration-test',
          null,
          'user',
          1,
        ],
      );
    }
    await created.customStatement(
      'INSERT INTO memory_episodes(item_id,source_refs_json) VALUES (?,?)',
      ['forgotten', '["conversation:s:1"]'],
    );
    await created.customStatement(
      'INSERT INTO memory_procedures(item_id,steps_json,trigger_context,'
      'source_refs_json) VALUES (?,?,?,?)',
      ['forgotten', '["步骤正文"]', '触发正文', '[]'],
    );
    for (final (id, kind, entityId, resultJson) in [
      (
        'selection-receipt',
        'memory_selection',
        'session',
        jsonEncode({
          'items': [
            {'itemId': '1', 'id': 'forgotten', 'content': forgottenContent},
          ],
        }),
      ),
      (
        'save-receipt',
        'memory_save',
        'forgotten',
        jsonEncode({'previousContent': forgottenContent}),
      ),
      (
        'live-receipt',
        'memory_save',
        'live',
        jsonEncode({'previousContent': liveContent}),
      ),
    ]) {
      await created.customStatement(
        'INSERT INTO operation_receipts(id,kind,fingerprint,entity_id,'
        'result_json,created_at) VALUES (?,?,?,?,?,?)',
        [id, kind, 'fingerprint', entityId, resultJson, 1],
      );
    }
    await created.close();

    // 还原成 v19 结构：没有 content_hash 列。
    final raw = sqlite3.open(file.path);
    raw.execute('ALTER TABLE memory_items DROP COLUMN content_hash');
    raw.execute('PRAGMA user_version = 19');
    raw.close();

    final opened = AppDatabase(executor: NativeDatabase(file));
    final repository = DriftMemoryRepository(opened);
    addTearDown(() async {
      await opened.close();
    });
    final columns = await opened
        .customSelect('PRAGMA table_info(memory_items)')
        .get();
    expect(
      columns.where((row) => row.read<String>('name') == 'content_hash'),
      hasLength(1),
    );
    expect(
      (await opened.customSelect('PRAGMA user_version').getSingle()).read<int>(
        'user_version',
      ),
      opened.schemaVersion,
    );
    final forgotten =
        (await opened
                .customSelect("SELECT * FROM memory_items WHERE id='forgotten'")
                .getSingle())
            .data;
    expect(forgotten['forgotten'], 1);
    expect(forgotten['content'], isEmpty);
    expect(
      forgotten['content_hash'],
      memoryContentHash(forgottenContent),
      reason: '迁移必须使用与仓储相同的归一化哈希',
    );
    expect(
      (await opened
              .customSelect("SELECT content FROM memory_items WHERE id='live'")
              .getSingle())
          .read<String>('content'),
      liveContent,
    );
    expect(
      await opened
          .customSelect(
            "SELECT id FROM memory_versions WHERE item_id='forgotten'",
          )
          .get(),
      isEmpty,
    );
    expect(
      (await opened
          .customSelect(
            "SELECT item_id FROM memory_versions WHERE item_id='live'",
          )
          .get()),
      hasLength(1),
    );
    expect(await opened.select(opened.memoryEpisodes).get(), isEmpty);
    expect(await opened.select(opened.memoryProcedures).get(), isEmpty);
    // 迁移同时清掉仍含已忘记正文的旧回执，只保留无关条目的回执。
    expect(
      (await opened.select(opened.operationReceipts).get()).map(
        (row) => row.id,
      ),
      ['live-receipt'],
    );

    // 迁移写入的哈希继续承担墓碑职责：同内容（含空白差异）不能重新写入。
    final blocked = await repository.saveMemory({
      'id': 're-add',
      'content': '旧版本中仍保留的忘记正文 需要清除',
      'layer': 'semantic',
      'certainty': 'stated',
      'topic': '同一内容',
      'sourceKind': 'assistant',
    });
    expect(blocked['status'], 'blocked');
    expect(blocked['id'], 'forgotten');
    expect(blocked['reason'], 'protected_memory');
  });
}
