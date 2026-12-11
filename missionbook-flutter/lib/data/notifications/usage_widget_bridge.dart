import 'package:flutter/services.dart';

/// 使用统计小组件的原生通道：外观、预览、缓存发布与后台完成回执。
///
/// 数据快照由后台 Flutter 入口复用 `FileAppUsageRepository` 生成，原生只缓存与排版，
/// 不在 RemoteViews 里另查 UsageStatsManager，保证与「今天页/使用页」同一口径。
class UsageWidgetBridge {
  static const channel = MethodChannel('mission_book/usage_widget');

  static Future<Map<String, Object?>> getAppearance() =>
      _invoke('getAppearance');

  static Future<Map<String, Object?>> setAppearance(
    Map<String, Object?> appearance,
  ) => _invoke('setAppearance', {'appearance': appearance});

  static Future<Map<String, Object?>> redrawWidgets() =>
      _invoke('redrawWidgets');

  static Future<Map<String, Object?>> previewAppearance({
    required Map<String, Object?> appearance,
    required String sizeClass,
    required String theme,
  }) => _invoke('previewAppearance', {
    'appearance': appearance,
    'sizeClass': sizeClass,
    'theme': theme,
  });

  /// 发布 JSON 快照；原生校验失败会抛 `PlatformException`。
  static Future<void> publish(String json) =>
      channel.invokeMethod<void>('publish', {'json': json});

  /// 无界面入口结束：`success=false` 让 JobScheduler 按退避重试。
  static Future<void> finished(bool success) =>
      channel.invokeMethod<void>('finished', success);

  static Future<Map<String, Object?>> _invoke(
    String method, [
    Object? arguments,
  ]) async {
    final result = await channel.invokeMapMethod<String, Object?>(
      method,
      arguments,
    );
    if (result == null) {
      throw const FormatException('使用统计小组件服务没有返回结果');
    }
    return result;
  }
}
