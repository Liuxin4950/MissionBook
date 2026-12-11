import 'package:flutter/material.dart';

import '../../../application/assistant/assistant_conversation_store.dart';

/// 会话来源标签：侧栏与历史页共用，避免两处各写一份判断。
String assistantConversationContextLabel(AssistantConversationSummary value) =>
    value.nodeId != null
    ? '节点会话'
    : value.missionId != null
    ? '任务会话'
    : value.goalId != null
    ? '目标会话'
    : '通用会话';

/// 搜索匹配：标题与来源标签一起参与，避免命中看不见的内容。
bool assistantConversationMatches(
  AssistantConversationSummary value,
  String query,
) {
  final normalized = query.trim().toLowerCase();
  if (normalized.isEmpty) return true;
  return '${value.title} ${value.folderName ?? ''} ${assistantConversationContextLabel(value)}'
      .toLowerCase()
      .contains(normalized);
}

/// 列表副标题用的时间：今天只显示时刻，更早补上日期。
String assistantConversationTimeLabel(AssistantConversationSummary value) {
  final local = value.updatedAt.toLocal();
  final today = DateUtils.dateOnly(DateTime.now());
  final time =
      '${local.hour.toString().padLeft(2, '0')}:${local.minute.toString().padLeft(2, '0')}';
  if (DateUtils.dateOnly(local) == today) return time;
  final date = '${local.month}月${local.day}日';
  return '${local.year == today.year ? date : '${local.year}年$date'} $time';
}
