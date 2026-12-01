import 'dart:convert';

import 'package:crypto/crypto.dart';
import 'package:drift/drift.dart' show GeneratedDatabase;

/// 记忆正文的归一化规则；写入去重、墓碑比对、数据库迁移与旧备份升级共用同一实现。
String normalizeMemoryContent(String value) =>
    value.trim().replaceAll(RegExp(r'\s+'), ' ');

/// 彻底清除后只保留归一化正文的 sha256：用于阻止同内容被立即重新写入，
/// 正文本身写入空串，不再保存在记忆行、版本历史或派生表中。
String memoryContentHash(String content) =>
    sha256.convert(utf8.encode(normalizeMemoryContent(content))).toString();

/// 删除仍引用指定记忆编号的选择清单与保存回执；迁移与彻底清除共用。
/// 这些回执可能保存正文或摘要，保留它们会让正文从助手工具或新导出备份重新出现。
Future<void> scrubMemoryReceipts(GeneratedDatabase db, List<String> ids) async {
  if (ids.isEmpty) return;
  final placeholders = List.filled(ids.length, '?').join(',');
  await db.customStatement(
    'DELETE FROM operation_receipts WHERE '
    "(kind='memory_save' AND entity_id IN ($placeholders)) OR "
    "(kind='memory_selection' AND EXISTS (SELECT 1 FROM "
    "json_each(result_json,'\$.items') item "
    "WHERE json_extract(item.value,'\$.id') IN ($placeholders)))",
    [...ids, ...ids],
  );
}
