import 'dart:convert';
import 'dart:math' as math;

import 'package:crypto/crypto.dart';
import 'package:drift/drift.dart' show GeneratedDatabase, Variable;

/// 记忆正文的归一化规则；写入去重、墓碑比对、数据库迁移与旧备份升级共用同一实现。
String normalizeMemoryContent(String value) =>
    value.trim().replaceAll(RegExp(r'\s+'), ' ');

/// 彻底清除后只保留归一化正文的 sha256：用于阻止同内容被立即重新写入，
/// 正文本身写入空串，不再保存在记忆行、版本历史或派生表中。
String memoryContentHash(String content) =>
    sha256.convert(utf8.encode(normalizeMemoryContent(content))).toString();

/// 被清除条目的保存回执固定结果；同一 operationId 重放直接返回它，不重新执行写入。
Map<String, Object?> forgottenSaveReceipt(String id) => {
  'status': 'blocked',
  'reason': 'forgotten_memory',
  'id': id,
};

/// 从选择清单回执中移除已清除条目，保留其余条目与其他字段。
/// 未命中已清除条目时返回 null，调用方无需改写。
String? sanitizedSelectionResult(String resultJson, Set<String> cleared) {
  Object? decoded;
  try {
    decoded = jsonDecode(resultJson);
  } on FormatException {
    // 损坏回执无法解析，保持原样；它本身也不能被当前读取路径使用。
    return null;
  }
  if (decoded is! Map<String, dynamic>) return null;
  final items = decoded['items'];
  if (items is! List) return null;
  final kept = <Object?>[];
  var removed = 0;
  for (final item in items) {
    if (item is Map && cleared.contains(item['id'])) {
      removed++;
      continue;
    }
    kept.add(item);
  }
  if (removed == 0) return null;
  return jsonEncode({...decoded, 'items': kept});
}

/// 把仍引用已清除记忆的回执脱敏：
/// 保存回执改为固定的 blocked 结果，选择清单移除对应条目并保留其余内容。
/// 迁移、忘记/衰减与 v19 备份升级共用同一语义；按 400 个编号分批，避免变量上限。
Future<void> sanitizeMemoryReceipts(
  GeneratedDatabase db,
  List<String> ids,
) async {
  final cleared = ids.toSet();
  if (cleared.isEmpty) return;
  final list = cleared.toList();
  for (var start = 0; start < list.length; start += 400) {
    final batch = list.sublist(start, math.min(start + 400, list.length));
    final placeholders = List.filled(batch.length, '?').join(',');
    final saves = await db
        .customSelect(
          "SELECT id,entity_id,result_json FROM operation_receipts "
          "WHERE kind='memory_save' AND entity_id IN ($placeholders)",
          variables: [for (final id in batch) Variable.withString(id)],
        )
        .get();
    for (final row in saves) {
      final entityId = row.read<String>('entity_id');
      final sanitized = jsonEncode(forgottenSaveReceipt(entityId));
      if (row.read<String>('result_json') == sanitized) continue;
      await db.customStatement(
        'UPDATE operation_receipts SET result_json=? WHERE id=?',
        [sanitized, row.read<String>('id')],
      );
    }
    // 选择清单用单参数子串预筛候选，再由 Dart 精确解析与过滤，避免 JSON1 变量上限。
    final conditions = List.filled(
      batch.length,
      'instr(result_json, ?) > 0',
    ).join(' OR ');
    final selections = await db
        .customSelect(
          "SELECT id,result_json FROM operation_receipts "
          "WHERE kind='memory_selection' AND ($conditions)",
          variables: [
            for (final id in batch)
              Variable.withString('"id":${jsonEncode(id)}'),
          ],
        )
        .get();
    for (final row in selections) {
      final sanitized = sanitizedSelectionResult(
        row.read<String>('result_json'),
        cleared,
      );
      if (sanitized == null) continue;
      await db.customStatement(
        'UPDATE operation_receipts SET result_json=? WHERE id=?',
        [sanitized, row.read<String>('id')],
      );
    }
  }
}
