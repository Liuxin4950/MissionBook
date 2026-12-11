import 'package:flutter/widgets.dart';

import '../local/app_database.dart';
import '../repositories/drift_mission_repository.dart';
import '../../application/missions/mission_service.dart';
import 'today_widget_bridge.dart';

/// Android Launcher 后台刷新：只读取已提交的排期快照，不执行任务维护。
Future<void> runAndroidTodayWidgetBackground() async {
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
