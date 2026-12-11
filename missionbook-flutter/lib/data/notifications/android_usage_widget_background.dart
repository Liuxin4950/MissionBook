import 'package:flutter/widgets.dart';
import 'package:timezone/data/latest_all.dart' as tzdata;

import '../../application/usage/app_usage_service.dart';
import '../../application/usage/usage_widget_snapshot.dart';
import '../usage/app_usage_platform.dart';
import 'usage_widget_bridge.dart';

/// Android 使用统计小组件的无界面入口：生成并发布当日快照。
Future<void> runAndroidUsageWidgetBackground() async {
  WidgetsFlutterBinding.ensureInitialized();
  // 后台入口不装配 Drift 仓库，时区库必须在这里初始化，否则日期快照会抛异常。
  tzdata.initializeTimeZones();
  var success = false;
  try {
    final service = AppUsageService(createAppUsageRepository());
    final snapshot = await buildUsageWidgetSnapshot(
      service: service,
      now: DateTime.now(),
    );
    if (snapshot != null) {
      await UsageWidgetBridge.publish(encodeUsageWidgetSnapshot(snapshot));
    }
    // 未授权/感知关闭不是失败：原生会显示对应引导，周期任务继续等待状态变化。
    success = true;
  } catch (error) {
    debugPrint('使用统计小组件后台读取失败：${error.runtimeType}');
  } finally {
    try {
      await UsageWidgetBridge.finished(success);
    } catch (error) {
      debugPrint('使用统计小组件完成回执失败：${error.runtimeType}');
    }
  }
}
