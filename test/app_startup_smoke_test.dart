import 'dart:io';

import 'package:drift/native.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/app.dart';
import 'package:mission_book/presentation/shell/app_shell.dart';
import 'package:mission_book/data/local/app_database.dart';

/// 真实组合根冒烟：注入内存库并把应用支持目录指向临时目录，不触碰用户数据。
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const pathProvider = MethodChannel('plugins.flutter.io/path_provider');
  late Directory support;

  setUp(() async {
    support = await Directory.systemTemp.createTemp('missionbook-smoke-');
    // 预先标记引导完成，让启动流程真正进入主界面。
    await File(
      '${support.path}/onboarding_v1.txt',
    ).writeAsString('completed\n');
    debugDefaultTargetPlatformOverride = TargetPlatform.linux;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(pathProvider, (call) async => support.path);
  });

  tearDown(() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(pathProvider, null);
    debugDefaultTargetPlatformOverride = null;
    if (await support.exists()) await support.delete(recursive: true);
  });

  testWidgets('真实启动链使用内存库构建首帧、进入主界面并在卸载时释放资源', (tester) async {
    try {
      final database = AppDatabase(executor: NativeDatabase.memory());
      await tester.pumpWidget(App.forTesting(database: database));
      expect(find.byType(MaterialApp), findsOneWidget);

      // 初始化顺序：分析队列、材料截止维护与引导读取都能在注入库上完成。
      await _waitFor(tester, () async {
        await database.select(database.missions).get();
        return true;
      });
      // 启动计时结束后进入真实 AppShell（引导已完成）。
      await _waitFor(
        tester,
        () async => find.byType(AppShell).evaluate().isNotEmpty,
        pumpStep: const Duration(milliseconds: 100),
      );
      expect(find.byType(AppShell), findsOneWidget);
      // 注入的数据库生效：临时支持目录中不应出现默认命名的工作区数据库。
      expect(File('${support.path}/mission_book.sqlite').existsSync(), isFalse);
      expect(tester.takeException(), isNull);

      // 卸载工作区后服务按顺序关闭，注入数据库连接必须被释放。
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump();
      await _waitFor(tester, () async => !await _isOpen(database));
      expect(tester.takeException(), isNull);
    } finally {
      // testWidgets 在 tearDown 之前检查 foundation 调试变量，必须在这里复位。
      debugDefaultTargetPlatformOverride = null;
    }
  });
}

Future<bool> _isOpen(AppDatabase database) async {
  try {
    await database.customSelect('SELECT 1').get();
    return true;
  } catch (_) {
    return false;
  }
}

Future<void> _waitFor(
  WidgetTester tester,
  Future<bool> Function() done, {
  Duration pumpStep = const Duration(milliseconds: 20),
}) async {
  for (var attempt = 0; attempt < 300; attempt++) {
    if (await tester.runAsync(done) == true) return;
    await tester.runAsync(
      () => Future<void>.delayed(const Duration(milliseconds: 5)),
    );
    await tester.pump(pumpStep);
  }
  fail('真实启动冒烟等待超时');
}
