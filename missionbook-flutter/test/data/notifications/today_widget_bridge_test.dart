import 'dart:async';

import 'package:drift/native.dart';

import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/application/missions/mission_service.dart';
import 'package:mission_book/data/local/app_database.dart';
import 'package:mission_book/data/notifications/today_widget_bridge.dart';
import 'package:mission_book/data/repositories/drift_mission_repository.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late AppDatabase db;
  late MissionService missions;
  late TodayWidgetBridge? bridge;
  final channel = TodayWidgetBridge.channel;

  setUp(() {
    db = AppDatabase(executor: NativeDatabase.memory());
    missions = MissionService(DriftMissionRepository(db));
    bridge = null;
  });

  tearDown(() async {
    await bridge?.close();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    await missions.dispose();
    await db.close();
  });

  test('原生发布不返回时 close 在超时后结束，不无限等待', () async {
    final never = Completer<int?>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          if (call.method == 'beginSnapshot') return never.future;
          return null;
        });
    bridge = TodayWidgetBridge(
      missions,
      closeTimeout: const Duration(milliseconds: 50),
    );
    // 让构造中的首次 refresh 真正进入原生调用。
    await Future<void>.delayed(const Duration(milliseconds: 20));

    final started = DateTime.now();
    await bridge!.close().timeout(const Duration(seconds: 2));
    expect(
      DateTime.now().difference(started),
      lessThan(const Duration(seconds: 2)),
    );
  });
}