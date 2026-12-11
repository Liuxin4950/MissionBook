import 'backup_service.dart';

/// 助手会话的导出范围。四种模式互斥；未选择具体会话时由界面阻止提交，
/// 导出侧把空 [sessionIds] 等价于全部，避免两处各自解释“空集”。
enum AssistantScopeMode { all, range, folders, sessions }

/// `range` 按会话 `updatedAt` 闭区间过滤，任一端为 null 表示不设限。
/// `folders` 的文件夹名来自 `AssistantConversationSummary.folderName`，
/// null 视为未分组，由空串选择。
final class AssistantScope {
  const AssistantScope({
    this.mode = AssistantScopeMode.all,
    this.sessionIds = const {},
    this.folders = const {},
    this.from,
    this.to,
    this.includeAttachments = true,
    this.includeReadableLog = true,
  });

  final AssistantScopeMode mode;
  final Set<String> sessionIds;
  final Set<String> folders;
  final DateTime? from;
  final DateTime? to;
  final bool includeAttachments;
  final bool includeReadableLog;
}

/// 开发环境导出范围。两个开关默认关闭；工作区文件 v1 固定不导出内容。
final class DevelopmentScope {
  const DevelopmentScope({
    this.includeSettings = false,
    this.includeSessionLogs = false,
    this.sessionIds = const {},
    this.includeWorkspaceFiles = false,
  });

  final bool includeSettings;
  final bool includeSessionLogs;
  final Set<String> sessionIds;
  final bool includeWorkspaceFiles;
}

/// 导出范围整体。业务数据始终全量导出，因此永远不为空。
final class BackupScope {
  const BackupScope({
    this.business = true,
    this.assistant = const AssistantScope(),
    this.development = const DevelopmentScope(),
    this.resources = defaultBackupResources,
  });

  final bool business;
  final AssistantScope assistant;
  final DevelopmentScope development;
  final Set<BackupResource> resources;

  bool get isEmpty => false;
}