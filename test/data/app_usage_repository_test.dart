import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/data/usage/file_app_usage_repository.dart';
import 'package:mission_book/domain/entities/app_usage.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late Directory directory;
  late bool cleared;
  const channel = MethodChannel('mission_book/device');
  final now = DateTime(2026, 12, 2, 18);

  setUp(() async {
    directory = await Directory.systemTemp.createTemp('missionbook-usage-');
    cleared = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          switch (call.method) {
            case 'usageLogDirectory':
              return directory.path;
            case 'clearUsageLogs':
              cleared = true;
              return null;
          }
          return null;
        });
    await File('${directory.path}/segments-2026-12-01.jsonl').writeAsString(
      [
        jsonEncode({
          'v': 1,
          'kind': 'app',
          'pkg': 'com.example.a',
          'label': '应用A',
          'start': DateTime(2026, 12, 1, 10).millisecondsSinceEpoch,
          'end': DateTime(2026, 12, 1, 10, 30).millisecondsSinceEpoch,
        }),
        '{损坏行',
        jsonEncode({
          'v': 1,
          'kind': 'app',
          'pkg': 'com.example.b',
          'label': '应用B',
          'start': DateTime(2026, 12, 1, 11).millisecondsSinceEpoch,
          'end': DateTime(2026, 12, 1, 11, 10).millisecondsSinceEpoch,
        }),
        jsonEncode({
          'v': 1,
          'kind': 'screen',
          'start': DateTime(2026, 12, 1, 10).millisecondsSinceEpoch,
          'end': DateTime(2026, 12, 1, 12).millisecondsSinceEpoch,
        }),
        jsonEncode({
          'v': 1,
          'kind': 'app',
          'pkg': 'com.android.systemui',
          'label': '系统界面',
          'start': DateTime(2026, 12, 1, 9).millisecondsSinceEpoch,
          'end': DateTime(2026, 12, 1, 9, 30).millisecondsSinceEpoch,
        }),
      ].join('\n'),
    );
    await File('${directory.path}/segments-2026-12-02.jsonl').writeAsString(
      jsonEncode({
        'v': 1,
        'kind': 'app',
        'pkg': 'chat.liuxin.mission_book',
        'label': 'MissionBook',
        'start': DateTime(2026, 12, 2, 9).millisecondsSinceEpoch,
        'end': DateTime(2026, 12, 2, 9, 15).millisecondsSinceEpoch,
      }),
    );
    await File('${directory.path}/state.json').writeAsString(
      jsonEncode({
        'v': 1,
        'appPackage': 'chat.liuxin.mission_book',
        'appLabel': 'MissionBook',
        'appStart': DateTime(2026, 12, 2, 17).millisecondsSinceEpoch,
        'screenStart': DateTime(2026, 12, 2, 17).millisecondsSinceEpoch,
        'heartbeat': now
            .subtract(const Duration(seconds: 20))
            .millisecondsSinceEpoch,
        'selfPackage': 'chat.liuxin.mission_book',
      }),
    );
  });

  tearDown(() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    await directory.delete(recursive: true);
  });

  FileAppUsageRepository repository() => FileAppUsageRepository(
    channel: channel,
    clock: () => now,
    supported: true,
  );

  AppUsageQuery query({
    required DateTime start,
    required DateTime end,
    String groupBy = 'app',
    String? packageName,
    int limit = 10,
  }) => AppUsageQuery(
    start: start,
    end: end,
    groupBy: groupBy,
    packageName: packageName,
    limit: limit,
  );

  test('今日应用合计包含未落盘的当前段，屏幕与自身标记正确', () async {
    final result = await repository().query(
      query(start: DateTime(2026, 12, 2), end: DateTime(2026, 12, 3)),
    );
    expect(result.totalSeconds, 75 * 60);
    expect(result.screenOnSeconds, 60 * 60);
    expect(result.items.first.key, 'chat.liuxin.mission_book');
    expect(result.items.first.seconds, 75 * 60);
    expect(result.current?.self, true);
    expect(result.hasData, true);
  });

  test('昨日按应用、屏幕与占比聚合，系统界面被忽略', () async {
    final result = await repository().query(
      query(start: DateTime(2026, 12, 1), end: DateTime(2026, 12, 2)),
    );
    expect(result.totalSeconds, 40 * 60);
    expect(result.screenOnSeconds, 120 * 60);
    expect(result.items.map((item) => item.key), [
      'com.example.a',
      'com.example.b',
    ]);
    expect(result.items.first.share, closeTo(0.75, 0.001));
    expect(result.current, isNull);
  });

  test('小时分组固定 24 项，跨午夜按本地小时归属', () async {
    final result = await repository().query(
      query(
        start: DateTime(2026, 12, 2),
        end: DateTime(2026, 12, 3),
        groupBy: 'hour',
      ),
    );
    expect(result.items, hasLength(24));
    expect(result.items[9].seconds, 15 * 60);
    expect(result.items[17].seconds, 60 * 60);
    expect(
      result.items.fold<int>(0, (sum, item) => sum + item.seconds),
      75 * 60,
    );
  });

  test('日分组同时给出应用与屏幕时长', () async {
    final result = await repository().query(
      query(
        start: DateTime(2026, 12, 1),
        end: DateTime(2026, 12, 3),
        groupBy: 'day',
      ),
    );
    expect(result.days, hasLength(2));
    expect(result.days[0].appSeconds, 40 * 60);
    expect(result.days[0].screenSeconds, 120 * 60);
    expect(result.days[1].appSeconds, 75 * 60);
    expect(result.days[1].screenSeconds, 60 * 60);
  });

  test('会话按同一应用间隔 60 秒内合并，按开始时刻倒序', () async {
    final result = await repository().query(
      query(
        start: DateTime(2026, 12, 2),
        end: DateTime(2026, 12, 3),
        groupBy: 'session',
        packageName: 'chat.liuxin.mission_book',
      ),
    );
    expect(result.items, hasLength(2));
    expect(result.items.first.start, DateTime(2026, 12, 2, 17));
    expect(result.items.last.start, DateTime(2026, 12, 2, 9));
  });

  test('过期 heartbeat 的当前段不计入；包过滤与清除接口生效', () async {
    final stale = FileAppUsageRepository(
      channel: channel,
      clock: () => now.add(const Duration(hours: 1)),
      supported: true,
    );
    final result = await stale.query(
      query(
        start: DateTime(2026, 12, 2),
        end: DateTime(2026, 12, 3),
        packageName: 'com.example.b',
      ),
    );
    expect(result.totalSeconds, 0);
    await stale.clear();
    expect(cleared, true);
  });
}
