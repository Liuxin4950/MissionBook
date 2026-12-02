import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;

import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/services.dart';

import '../../domain/entities/app_usage.dart';
import '../../domain/repositories/app_usage_repository.dart';

const _device = MethodChannel('mission_book/device');

/// 系统 `INTERVAL_DAILY` 在目标 HyperOS 上是滚动窗口，不是本地日历日；
/// 保留代码便于其它系统核对，但默认不用它补日总量，避免跨午夜重复计数。
const bool _useSystemAggregate = false;

AppUsageRepository createAppUsageRepository() => FileAppUsageRepository();

/// 读取原生写入的 JSONL 使用明细，在 Dart 侧按区间合并与聚合。
class FileAppUsageRepository implements AppUsageRepository {
  FileAppUsageRepository({
    MethodChannel? channel,
    DateTime Function()? clock,
    bool? supported,
    Future<SystemUsageAggregate?> Function(DateTime start, DateTime end)?
    systemAggregate,
  }) : _channel = channel ?? _device,
       _clock = clock ?? DateTime.now,
       _supported = supported ?? (!kIsWeb && Platform.isAndroid),
       _systemAggregate = systemAggregate;

  final MethodChannel _channel;
  final DateTime Function() _clock;
  final bool _supported;
  final Future<SystemUsageAggregate?> Function(DateTime, DateTime)?
  _systemAggregate;
  final _systemCache = <int, Future<SystemUsageAggregate?>>{};

  Future<SystemUsageAggregate?> _system(DateTime start, DateTime end) {
    final loader = _systemAggregate;
    if (loader != null) return loader(start, end);
    return _systemCache.putIfAbsent(start.millisecondsSinceEpoch, () async {
      try {
        final value = await _channel.invokeMapMethod<String, Object?>(
          'usageSystemAggregate',
          {
            'start': start.millisecondsSinceEpoch,
            'end': end.millisecondsSinceEpoch,
          },
        );
        if (value == null || value['ok'] != true) return null;
        final apps = <SystemUsageApp>[];
        for (final raw in (value['apps'] as List? ?? const [])) {
          if (raw is! Map) continue;
          final pkg = raw['package'];
          final ms = raw['foregroundMs'];
          if (pkg is! String || ms is! num || ms <= 0) continue;
          apps.add(
            SystemUsageApp(
              packageName: pkg,
              label: raw['label'] is String ? raw['label'] as String : pkg,
              foregroundSeconds: (ms / 1000).floor(),
              lastUsedAt: raw['lastUsedAt'] is num
                  ? (raw['lastUsedAt'] as num).toInt()
                  : 0,
            ),
          );
        }
        return SystemUsageAggregate(
          apps: apps,
          screenOnSeconds: (value['screenOnMs'] as num?)?.toInt(),
        );
      } on Exception {
        return null;
      }
    });
  }

  @override
  bool get supported => _supported;

  @override
  Future<AppUsageResult> query(AppUsageQuery query) async {
    if (!supported) {
      return AppUsageResult(
        groupBy: query.groupBy,
        start: query.start,
        end: query.end,
        totalSeconds: 0,
        screenOnSeconds: 0,
        hasData: false,
        note: '仅 Android 支持应用使用记录',
      );
    }
    final directory = await _directory();
    final now = _clock();
    final startMs = query.start.millisecondsSinceEpoch;
    final endMs = query.end.millisecondsSinceEpoch;
    final app = <String, List<_Interval>>{};
    final labels = <String, String>{};
    final labelEnd = <String, int>{};
    final screens = <_Interval>[];
    void addApp(String pkg, String label, int from, int to) {
      if (pkg.isEmpty || pkg == 'com.android.systemui' || pkg == 'android') {
        return;
      }
      final s = math.max(from, startMs);
      final e = math.min(to, endMs);
      if (e <= s) return;
      app.putIfAbsent(pkg, () => []).add(_Interval(s, e));
      if (e >= (labelEnd[pkg] ?? 0)) {
        labelEnd[pkg] = e;
        labels[pkg] = label.isEmpty ? pkg : label;
      }
    }

    void addScreen(int from, int to) {
      final s = math.max(from, startMs);
      final e = math.min(to, endMs);
      if (e > s) screens.add(_Interval(s, e));
    }

    for (final file in await _files(directory, query.start, query.end)) {
      try {
        for (final line in await file.readAsLines()) {
          if (line.trim().isEmpty) continue;
          final Object? value;
          try {
            value = jsonDecode(line);
          } on FormatException {
            continue;
          }
          if (value is! Map) continue;
          final start = value['start'];
          final end = value['end'];
          if (start is! int || end is! int || end <= start) continue;
          if (value['kind'] == 'screen') {
            addScreen(start, end);
          } else if (value['kind'] == 'app') {
            final pkg = value['pkg'];
            if (pkg is! String) continue;
            addApp(
              pkg,
              value['label'] is String ? value['label'] as String : pkg,
              start,
              end,
            );
          }
        }
      } on FileSystemException {
        // 半行或文件被清理时跳过该天。
      }
    }
    final state = await _readState(directory);
    if (state != null) {
      final heartbeat = state['heartbeat'];
      final fresh =
          heartbeat is int && now.millisecondsSinceEpoch - heartbeat <= 120000;
      final pkg = state['appPackage'];
      final appStart = state['appStart'];
      if (fresh && pkg is String && pkg.isNotEmpty && appStart is int) {
        addApp(
          pkg,
          state['appLabel'] is String ? state['appLabel'] as String : pkg,
          appStart,
          now.millisecondsSinceEpoch,
        );
      }
      final screenStart = state['screenStart'];
      if (fresh && screenStart is int) {
        addScreen(screenStart, now.millisecondsSinceEpoch);
      }
    }

    final filter = query.packageName;
    final merged = <String, List<_Interval>>{};
    for (final entry in app.entries) {
      if (filter != null && entry.key != filter) continue;
      final value = _merge(entry.value);
      if (value.isNotEmpty) merged[entry.key] = value;
    }
    final mergedScreen = _merge(screens);
    final appByDay = <String, Map<String, int>>{};
    for (final entry in merged.entries) {
      for (final interval in entry.value) {
        _addByDayPkg(appByDay, entry.key, interval);
      }
    }
    final screenByDay = <String, int>{};
    for (final interval in mergedScreen) {
      _addByDay(screenByDay, interval);
    }

    final first = DateTime(
      query.start.year,
      query.start.month,
      query.start.day,
    );
    final last = DateTime(query.end.year, query.end.month, query.end.day);
    final dayKeys = <String>[];
    var cursor = first;
    while (cursor.isBefore(last)) {
      dayKeys.add(_dateKey(cursor));
      cursor = DateTime(cursor.year, cursor.month, cursor.day + 1);
    }
    final chosenApp = <String, Map<String, int>>{};
    final chosenScreen = <String, int>{};
    var jsonlDays = 0;
    var systemDays = 0;
    for (final key in dayKeys) {
      final day = _parseDay(key);
      final dayEnd = DateTime(day.year, day.month, day.day + 1);
      final jsonlPkg = appByDay[key] ?? const <String, int>{};
      final jsonlMs = jsonlPkg.values.fold<int>(0, (sum, value) => sum + value);
      final jsonlScreenMs = screenByDay[key] ?? 0;
      // 目标 HyperOS 的 INTERVAL_DAILY 是滚动窗口（设备核对：02:01 仍返回
      // 7:54 的 Termux 使用量，跨本地午夜），不能当本地日历日汇总。
      // 系统聚合兜底暂时关闭，只用带时间戳的本机 JSONL，避免把昨天算进今天。
      final system = _useSystemAggregate ? await _system(day, dayEnd) : null;
      final systemPkg = <String, int>{};
      if (system != null) {
        for (final item in system.apps) {
          if (filter != null && item.packageName != filter) continue;
          final ms = item.foregroundSeconds * 1000;
          if (ms <= 0) continue;
          systemPkg[item.packageName] = (systemPkg[item.packageName] ?? 0) + ms;
          labels[item.packageName] = item.label;
        }
      }
      final systemMs = systemPkg.values.fold<int>(
        0,
        (sum, value) => sum + value,
      );
      final useSystem =
          systemMs > 0 && (jsonlMs == 0 || jsonlMs < systemMs * 0.8);
      if (useSystem) {
        systemDays++;
        chosenApp[key] = systemPkg;
      } else if (jsonlMs > 0) {
        jsonlDays++;
        chosenApp[key] = jsonlPkg;
      } else if (system != null && (system.screenOnSeconds ?? 0) > 0) {
        systemDays++;
      }
      final systemScreenMs = (system?.screenOnSeconds ?? 0) * 1000;
      chosenScreen[key] = jsonlScreenMs > 0 ? jsonlScreenMs : systemScreenMs;
    }

    var appTotalMs = 0;
    for (final perDay in chosenApp.values) {
      appTotalMs += perDay.values.fold<int>(0, (sum, value) => sum + value);
    }
    final screenTotalMs = chosenScreen.values.fold<int>(
      0,
      (sum, value) => sum + value,
    );
    var jsonlTotalMs = 0;
    for (final intervals in merged.values) {
      for (final interval in intervals) {
        jsonlTotalMs += interval.end - interval.start;
      }
    }
    final source = systemDays == 0
        ? 'jsonl'
        : jsonlDays == 0
        ? 'system'
        : 'mixed';
    final timelineOnly = query.groupBy == 'hour' || query.groupBy == 'session';
    final partial = timelineOnly && systemDays > 0;
    final coverage = {
      'jsonl_days': jsonlDays,
      'system_days': systemDays,
      'days': dayKeys.length,
    };
    final items = <AppUsageItem>[];
    final days = <AppUsageDay>[];
    final sessions = <AppUsageItem>[];
    var truncated = false;
    switch (query.groupBy) {
      case 'hour':
        final hours = List<int>.filled(24, 0);
        for (final intervals in merged.values) {
          for (final interval in intervals) {
            _addByHour(hours, interval);
          }
        }
        items.addAll([
          for (var hour = 0; hour < 24; hour++)
            AppUsageItem(
              key: '$hour',
              label: '${hour.toString().padLeft(2, '0')}:00',
              seconds: (hours[hour] / 1000).floor(),
              hour: hour,
            ),
        ]);
      case 'day':
        for (final key in dayKeys) {
          final day = _parseDay(key);
          days.add(
            AppUsageDay(
              date: day,
              appSeconds:
                  (chosenApp[key]?.values.fold<int>(
                        0,
                        (sum, value) => sum + value,
                      ) ??
                      0) ~/
                  1000,
              screenSeconds: (chosenScreen[key] ?? 0) ~/ 1000,
            ),
          );
        }
      case 'session':
        for (final entry in merged.entries) {
          for (final interval in _merge(app[entry.key]!, gapSeconds: 60)) {
            sessions.add(
              AppUsageItem(
                key: entry.key,
                label: labels[entry.key] ?? entry.key,
                seconds: ((interval.end - interval.start) / 1000).floor(),
                start: DateTime.fromMillisecondsSinceEpoch(interval.start),
                end: DateTime.fromMillisecondsSinceEpoch(interval.end),
              ),
            );
          }
        }
        sessions.sort((a, b) => b.start!.compareTo(a.start!));
        truncated = sessions.length > query.limit;
        items.addAll(sessions.take(query.limit));
      default:
        final totals = <String, int>{};
        for (final perDay in chosenApp.values) {
          for (final entry in perDay.entries) {
            totals[entry.key] = (totals[entry.key] ?? 0) + entry.value;
          }
        }
        for (final entry in totals.entries) {
          items.add(
            AppUsageItem(
              key: entry.key,
              label: labels[entry.key] ?? entry.key,
              seconds: (entry.value / 1000).floor(),
              share: appTotalMs <= 0 ? 0 : entry.value / appTotalMs,
            ),
          );
        }
        items.sort((a, b) => b.seconds.compareTo(a.seconds));
        truncated = items.length > query.limit;
        items.removeRange(query.limit.clamp(0, items.length), items.length);
    }
    final totalMs = timelineOnly ? jsonlTotalMs : appTotalMs;
    return AppUsageResult(
      groupBy: query.groupBy,
      start: query.start,
      end: query.end,
      totalSeconds: (totalMs / 1000).floor(),
      screenOnSeconds: (screenTotalMs / 1000).floor(),
      items: items,
      days: days,
      sessions: query.groupBy == 'session' ? items : const [],
      current: _current(state, query, now),
      truncated: truncated,
      hasData: totalMs > 0 || screenTotalMs > 0,
      source: source,
      partial: partial,
      coverage: coverage,
      note: systemDays > 0
          ? timelineOnly
                ? '部分日期只有系统汇总，没有时间线'
                : '部分日期来自系统汇总'
          : appTotalMs == 0 && screenTotalMs == 0
          ? '暂无使用记录'
          : null,
    );
  }

  @override
  Future<void> clear() async {
    if (!supported) return;
    try {
      await _channel.invokeMethod<void>('clearUsageLogs');
    } on Exception catch (error) {
      throw AppUsageException('internal', '清除使用记录失败：$error');
    }
  }

  Future<String> _directory() async {
    try {
      final path = await _channel.invokeMethod<String>('usageLogDirectory');
      if (path == null || path.isEmpty) {
        throw const AppUsageException('internal', '无法读取使用记录目录');
      }
      return path;
    } on AppUsageException {
      rethrow;
    } on Exception catch (error) {
      throw AppUsageException('internal', '读取使用记录目录失败：$error');
    }
  }

  Future<List<File>> _files(String path, DateTime start, DateTime end) async {
    final directory = Directory(path);
    if (!await directory.exists()) return const [];
    await _prune(directory);
    final files = <File>[];
    var day = DateTime(start.year, start.month, start.day - 1);
    final last = DateTime(end.year, end.month, end.day);
    while (!day.isAfter(last)) {
      final file = File('$path/segments-${_dateKey(day)}.jsonl');
      if (await file.exists()) files.add(file);
      day = DateTime(day.year, day.month, day.day + 1);
    }
    return files;
  }

  Future<Map<String, Object?>?> _readState(String path) async {
    final file = File('$path/state.json');
    if (!await file.exists()) return null;
    try {
      final value = jsonDecode(await file.readAsString());
      return value is Map ? value.cast<String, Object?>() : null;
    } on Exception {
      return null;
    }
  }

  Future<void> _prune(Directory directory) async {
    final pattern = RegExp(r'^segments-(\d{4})-(\d{2})-(\d{2})\.jsonl$');
    final limit = _clock().subtract(const Duration(days: 90));
    try {
      await for (final entity in directory.list()) {
        if (entity is! File) continue;
        final match = pattern.firstMatch(entity.uri.pathSegments.last);
        if (match == null) continue;
        final date = DateTime(
          int.parse(match.group(1)!),
          int.parse(match.group(2)!),
          int.parse(match.group(3)!),
        );
        if (date.isBefore(limit)) await entity.delete();
      }
    } on FileSystemException {
      // 清理失败不影响读取。
    }
  }

  CurrentAppUsage? _current(
    Map<String, Object?>? state,
    AppUsageQuery query,
    DateTime now,
  ) {
    if (state == null) return null;
    final heartbeat = state['heartbeat'];
    final start = state['appStart'];
    final pkg = state['appPackage'];
    if (heartbeat is! int ||
        start is! int ||
        pkg is! String ||
        pkg.isEmpty ||
        now.millisecondsSinceEpoch - heartbeat > 120000 ||
        start < query.start.millisecondsSinceEpoch ||
        start >= query.end.millisecondsSinceEpoch) {
      return null;
    }
    final seconds = math.max(0, now.millisecondsSinceEpoch - start) ~/ 1000;
    final label = state['appLabel'] is String
        ? state['appLabel'] as String
        : pkg;
    final self = state['selfPackage'] is String && state['selfPackage'] == pkg;
    return CurrentAppUsage(
      packageName: pkg,
      label: label,
      seconds: seconds,
      self: self,
    );
  }
}

void _addByDayPkg(
  Map<String, Map<String, int>> days,
  String pkg,
  _Interval interval,
) {
  var cursor = interval.start;
  while (cursor < interval.end) {
    final local = DateTime.fromMillisecondsSinceEpoch(cursor);
    final next = DateTime(
      local.year,
      local.month,
      local.day + 1,
    ).millisecondsSinceEpoch;
    final end = math.min(interval.end, next);
    final key = _dateKey(local);
    final perDay = days.putIfAbsent(key, () => <String, int>{});
    perDay[pkg] = (perDay[pkg] ?? 0) + end - cursor;
    cursor = end;
  }
}

DateTime _parseDay(String value) {
  final parts = value.split('-').map(int.parse).toList();
  return DateTime(parts[0], parts[1], parts[2]);
}

class _Interval {
  _Interval(this.start, this.end);
  final int start;
  final int end;
}

List<_Interval> _merge(List<_Interval> input, {int gapSeconds = 0}) {
  if (input.isEmpty) return const [];
  final sorted = [...input]..sort((a, b) => a.start.compareTo(b.start));
  final result = <_Interval>[];
  var start = sorted.first.start;
  var end = sorted.first.end;
  final gapMs = gapSeconds * 1000;
  for (final interval in sorted.skip(1)) {
    if (interval.start <= end + gapMs) {
      end = math.max(end, interval.end);
    } else {
      result.add(_Interval(start, end));
      start = interval.start;
      end = interval.end;
    }
  }
  result.add(_Interval(start, end));
  return result;
}

void _addByHour(List<int> hours, _Interval interval) {
  var cursor = interval.start;
  while (cursor < interval.end) {
    final local = DateTime.fromMillisecondsSinceEpoch(cursor);
    final next = DateTime(
      local.year,
      local.month,
      local.day,
      local.hour + 1,
    ).millisecondsSinceEpoch;
    final end = math.min(interval.end, next);
    hours[local.hour] += end - cursor;
    cursor = end;
  }
}

void _addByDay(Map<String, int> days, _Interval interval) {
  var cursor = interval.start;
  while (cursor < interval.end) {
    final local = DateTime.fromMillisecondsSinceEpoch(cursor);
    final next = DateTime(
      local.year,
      local.month,
      local.day + 1,
    ).millisecondsSinceEpoch;
    final end = math.min(interval.end, next);
    final key = _dateKey(local);
    days[key] = (days[key] ?? 0) + end - cursor;
    cursor = end;
  }
}

String _dateKey(DateTime date) =>
    '${date.year.toString().padLeft(4, '0')}-'
    '${date.month.toString().padLeft(2, '0')}-'
    '${date.day.toString().padLeft(2, '0')}';
