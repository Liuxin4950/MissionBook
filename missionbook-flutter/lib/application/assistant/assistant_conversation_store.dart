import 'package:agent_core/agent_core.dart';

class AssistantConversationSummary {
  const AssistantConversationSummary({
    required this.id,
    required this.title,
    required this.createdAt,
    required this.updatedAt,
    this.missionId,
    this.goalId,
    this.nodeId,
    this.folderName,
  });

  final String id;
  final String title;
  final DateTime createdAt;
  final DateTime updatedAt;
  final String? missionId;
  final String? goalId;
  final String? nodeId;

  /// 用户指定的目录，null 表示未分组。
  final String? folderName;

  static String? normalizeFolderName(String? name) {
    final trimmed = name?.trim();
    return trimmed == null || trimmed.isEmpty ? null : trimmed;
  }
}

/// 宿主会话索引契约；应用层不认识SQLite表、Companion或写租约实现。
abstract interface class AssistantConversationStore implements SessionStore {
  Future<List<AssistantConversationSummary>> listConversations();
  Future<void> moveConversationToFolder(String id, String? folderName);
  Future<String?> readRecentBrief(String id, String revision);
  Future<void> saveRecentBrief(String id, String revision, String brief);
  Future<void> attachReference(
    String id, {
    String? missionId,
    String? goalId,
    String? nodeId,
  });
}
