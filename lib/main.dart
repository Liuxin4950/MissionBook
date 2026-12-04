import 'package:flutter/material.dart';
import 'package:timezone/data/latest_all.dart' as tzdata;

import 'entry/app_bootstrap.dart';
import 'application/missions/mission_service.dart';
import 'application/usage/app_usage_service.dart';
import 'data/local/app_database.dart';
import 'data/notifications/today_widget_bridge.dart';
import 'data/notifications/usage_widget_bridge.dart';
import 'data/repositories/drift_mission_repository.dart';
import 'data/usage/app_usage_platform.dart';
import 'application/usage/usage_widget_snapshot.dart';
import 'entry/planned_mission_background.dart';
import 'entry/windows_assistant_overlay_bootstrap.dart';

// 主入口：先安装诊断捕获，再装配应用。
void main() => bootstrapMissionBook();

/// Android 的无界面 FlutterEngine 按此名字调用；release 树摇不能移除入口。
@pragma('vm:entry-point')
Future<void> plannedMissionBackgroundMain() => runPlannedMissionBackground();

/// Android Launcher refresh: read the committed schedule without running UI or task maintenance.
@pragma('vm:entry-point')
Future<void> todayWidgetBackgroundMain() async {
  WidgetsFlutterBinding.ensureInitialized();
  final database = AppDatabase();
  final missions = MissionService(DriftMissionRepository(database));
  var success = false;
  try {
    await TodayWidgetBridge.publish(missions);
    success = true;
  } catch (error) {
    debugPrint('桌面小组件后台读取失败：${error.runtimeType}');
  } finally {
    try {
      await missions.dispose();
    } finally {
      try {
        await database.close();
      } finally {
        await TodayWidgetBridge.channel.invokeMethod<void>('finished', success);
      }
    }
  }
}

/// Android 使用统计小组件的无界面入口：复用使用记录仓库生成当日快照。
@pragma('vm:entry-point')
Future<void> usageWidgetBackgroundMain() async {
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

/// Windows 的小窗只负责界面，所有请求交回已经运行的主工作区。
@pragma('vm:entry-point')
void windowsAssistantOverlayMain() => runWindowsAssistantOverlay();
