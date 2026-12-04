import 'dart:typed_data';

/// 原生助手窗口把用户确认保存的截图交给前台记录编辑器。
abstract interface class AssistantRecordHandoff {
  /// 按原生票据取出截图；无效、过期或已消费的票据返回 `null`。
  AssistantRecordDraft? takeRecord(String id);
}

/// 已从原生窗口取出的图片草稿；创建记录前不写入业务数据。
class AssistantRecordDraft {
  const AssistantRecordDraft({required this.bytes, this.missionId});

  /// 截图字节，由记录编辑器作为初始图片使用。
  final Uint8List bytes;

  /// 截图关联的任务编号；未关联任务时为空。
  final String? missionId;
}
