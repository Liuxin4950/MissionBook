/// 备份分区类型属于应用层契约；数据层只负责清单解析与校验。
/// 一个可独立导出与替换的数据分区。`rows` 只在导出侧统计，恢复不依赖它。
enum BackupSection {
  business('business', 'database.json'),
  assistant('assistant', 'database.json'),
  assistantReadable('assistantReadable', 'assistant-conversations.json'),
  developmentSettings(
    'developmentSettings',
    'local-resources.json#developmentSettings',
  ),
  developmentSessions('developmentSessions', 'development/manifest.json'),
  assistantSettings(
    'assistantSettings',
    'local-resources.json#assistantSettings',
  ),
  localPreferences('localPreferences', 'local-resources.json#localPreferences'),
  speechModel('speechModel', 'speech/');

  const BackupSection(this.name, this.entry);

  final String name;
  final String entry;
}

final class BackupSectionInfo {
  const BackupSectionInfo({
    required this.section,
    required this.entry,
    this.rows = const {},
    this.bytes = 0,
    this.sessions = 0,
  });

  final BackupSection section;
  final String entry;
  final Map<String, int> rows;
  final int bytes;
  final int sessions;
}

final class BackupAttachmentInfo {
  const BackupAttachmentInfo({
    required this.key,
    required this.bytes,
    required this.sha256,
  });

  final String key;
  final int bytes;
  final String sha256;
}

/// 本机资源类分区由用户在导出范围里单独勾选，清单的 `resources` 字段只列这些。
bool isBackupResourceSection(BackupSection section) =>
    section == BackupSection.assistantSettings ||
    section == BackupSection.localPreferences ||
    section == BackupSection.developmentSettings ||
    section == BackupSection.speechModel;
