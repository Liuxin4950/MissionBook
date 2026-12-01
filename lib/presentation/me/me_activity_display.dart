import 'package:timezone/timezone.dart' as tz;

import '../../domain/entities/execution_event.dart';
import '../../domain/entities/mission_detail.dart';
import '../../domain/entities/mission_schedule_revision.dart';
import '../../domain/rules/execution_time_rules.dart';

class ActivityDay {
  const ActivityDay({
    required this.date,
    required this.focusMinutes,
    required this.endedCount,
  });

  final DateTime date;
  final int focusMinutes;
  final int endedCount;

  String get weekdayLabel => switch (date.weekday) {
    DateTime.monday => '一',
    DateTime.tuesday => '二',
    DateTime.wednesday => '三',
    DateTime.thursday => '四',
    DateTime.friday => '五',
    DateTime.saturday => '六',
    DateTime.sunday => '日',
    _ => '',
  };

  String get accessibleDateLabel => '${date.month}月${date.day}日';
}

class ActivityWeekSummary {
  const ActivityWeekSummary({
    required this.days,
    required this.totalFocusMinutes,
    required this.activeDays,
  });

  const ActivityWeekSummary.empty()
    : days = const [],
      totalFocusMinutes = 0,
      activeDays = 0;

  final List<ActivityDay> days;
  final int totalFocusMinutes;
  final int activeDays;
}

/// 汇总最近七个上海日历日里的结束事实与应用 Focus，不合并用户自报时长。
ActivityWeekSummary summarizeRecentActivity(
  List<MissionDetail> missions, {
  required DateTime now,
}) {
  final location = tz.getLocation(defaultScheduleTimeZone);
  final localNow = tz.TZDateTime.from(now, location);
  final today = DateTime.utc(localNow.year, localNow.month, localNow.day);
  final firstDay = today.subtract(const Duration(days: 6));
  final focusSeconds = <String, int>{};
  final endedCounts = <String, int>{};

  for (final mission in missions) {
    final end = mission.events
        .where((event) => event.type == ExecutionEventType.end)
        .lastOrNull;
    if (end == null) continue;

    final date = _activityDate(mission, end, location);
    if (date.isBefore(firstDay) || date.isAfter(today)) continue;

    final dateKey = _dateKey(date);
    final focus = calculateExecutionTimes(
      mission.events,
      end.occurredAt,
      schedule: mission.schedule,
    ).focus;
    focusSeconds.update(
      dateKey,
      (value) => value + focus.inSeconds,
      ifAbsent: () => focus.inSeconds,
    );
    endedCounts.update(dateKey, (value) => value + 1, ifAbsent: () => 1);
  }

  final days = <ActivityDay>[];
  var totalFocusSeconds = 0;
  var activeDays = 0;
  for (var offset = 0; offset < 7; offset++) {
    final date = firstDay.add(Duration(days: offset));
    final dateKey = _dateKey(date);
    final seconds = focusSeconds[dateKey] ?? 0;
    final endedCount = endedCounts[dateKey] ?? 0;
    totalFocusSeconds += seconds;
    if (endedCount > 0) activeDays++;
    days.add(
      ActivityDay(
        date: date,
        focusMinutes: seconds ~/ 60,
        endedCount: endedCount,
      ),
    );
  }

  return ActivityWeekSummary(
    days: List.unmodifiable(days),
    totalFocusMinutes: totalFocusSeconds ~/ 60,
    activeDays: activeDays,
  );
}

DateTime _activityDate(
  MissionDetail mission,
  ExecutionEvent end,
  tz.Location location,
) {
  final report = mission.effectiveUserReport;
  if (report != null && report.actualStart != null) {
    final local = tz.TZDateTime.from(report.actualStart!, location);
    return DateTime.utc(local.year, local.month, local.day);
  }
  if (end.isRetrospective) return _parseDate(mission.schedule.scheduledDate);

  final stop = mission.events
      .where((event) => event.type == ExecutionEventType.stop)
      .firstOrNull;
  final instant = stop?.occurredAt ?? end.occurredAt;
  final local = tz.TZDateTime.from(instant, location);
  return DateTime.utc(local.year, local.month, local.day);
}

DateTime _parseDate(String value) {
  final fields = value.split('-').map(int.parse).toList(growable: false);
  return DateTime.utc(fields[0], fields[1], fields[2]);
}

String _dateKey(DateTime date) =>
    '${date.year.toString().padLeft(4, '0')}-'
    '${date.month.toString().padLeft(2, '0')}-'
    '${date.day.toString().padLeft(2, '0')}';

String activityDurationLabel(int minutes) {
  final hours = minutes ~/ 60;
  final remainder = minutes % 60;
  if (hours == 0) return '$remainder 分钟';
  if (remainder == 0) return '$hours 小时';
  return '$hours 小时 $remainder 分钟';
}

String activityRecordDateLabel(MissionDetail mission) {
  final value =
      mission.effectiveOccurrenceDate ?? mission.schedule.scheduledDate;
  final fields = value.split('-');
  if (fields.length != 3) return value;
  return '${int.parse(fields[1])}/${int.parse(fields[2])}';
}

int activityFocusMinutes(MissionDetail mission) {
  final end = mission.events
      .where((event) => event.type == ExecutionEventType.end)
      .lastOrNull;
  if (end == null) return 0;
  return calculateExecutionTimes(
    mission.events,
    end.occurredAt,
    schedule: mission.schedule,
  ).focus.inMinutes;
}
