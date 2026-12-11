import 'package:timezone/timezone.dart' as tz;

/// 目标规划入口的宿主范围：首轮（新建大纲后）或滚动（目标详情下一周）。
enum AssistantPlanningMode { initial, rolling }

/// 一次目标规划会话的固定目标与 7 个日历日窗口（含首尾）。
///
/// 只作为内存态宿主上下文，不进入业务事实；应用重启或切换会话后重新选择。
class AssistantPlanningScope {
  const AssistantPlanningScope({
    required this.goalId,
    this.nodeId,
    required this.mode,
    required this.windowStartDate,
    required this.windowEndDate,
    required this.timeZone,
  });

  final String goalId;
  final String? nodeId;
  final AssistantPlanningMode mode;

  /// 含首日，YYYY-MM-DD。
  final String windowStartDate;

  /// 含尾日，YYYY-MM-DD。
  final String windowEndDate;

  final String timeZone;

  /// YYYY-MM-DD 字符串按字典序与日历序一致，含首尾判断。
  bool containsDate(String date) =>
      date.compareTo(windowStartDate) >= 0 &&
      date.compareTo(windowEndDate) <= 0;

  Map<String, Object?> toJson() => {
    'goalId': goalId,
    'nodeId': nodeId,
    'mode': mode.name,
    'windowStartDate': windowStartDate,
    'windowEndDate': windowEndDate,
    'timeZone': timeZone,
  };

  /// 用排期时区的本地年月日计算 [今天, 今天+6]；跨月、跨年、DST 交给 TZDateTime。
  /// 时区无效时向上抛出，不静默回退 UTC。
  static AssistantPlanningScope forGoal({
    required String goalId,
    String? nodeId,
    required AssistantPlanningMode mode,
    required DateTime now,
    required String timeZone,
  }) {
    final location = tz.getLocation(timeZone);
    final local = tz.TZDateTime.from(now.toUtc(), location);
    final start = tz.TZDateTime(location, local.year, local.month, local.day);
    final end = tz.TZDateTime(location, local.year, local.month, local.day + 6);
    return AssistantPlanningScope(
      goalId: goalId,
      nodeId: nodeId,
      mode: mode,
      windowStartDate: _ymd(start),
      windowEndDate: _ymd(end),
      timeZone: timeZone,
    );
  }

  /// 用显式起点 [startDate] 计算 [startDate, startDate+6] 的 7 个日历日窗口。
  /// 用于滚动规划从上一段计划边界续排；非法日期向上抛出，不静默回退。
  static AssistantPlanningScope forWindow({
    required String goalId,
    String? nodeId,
    required AssistantPlanningMode mode,
    required String startDate,
    required String timeZone,
  }) {
    final start = _parseDate(startDate);
    final end = _addDays(start, 6);
    return AssistantPlanningScope(
      goalId: goalId,
      nodeId: nodeId,
      mode: mode,
      windowStartDate: _ymd(start),
      windowEndDate: _ymd(end),
      timeZone: timeZone,
    );
  }

  /// 把 YYYY-MM-DD 按 [timeZone] 做日历运算加 [days] 天；非法日期向上抛出。
  static String addDays(String date, int days, String timeZone) {
    final location = tz.getLocation(timeZone);
    final parsed = _parseDate(date);
    return _ymd(tz.TZDateTime(
      location,
      parsed.year,
      parsed.month,
      parsed.day + days,
    ));
  }

  static tz.TZDateTime _parseDate(String date) {
    final parts = date.split('-').map(int.tryParse).toList();
    if (parts.length != 3) {
      throw ArgumentError('日期格式必须为 YYYY-MM-DD：$date');
    }
    final year = parts[0];
    final month = parts[1];
    final day = parts[2];
    if (year == null || month == null || day == null) {
      throw ArgumentError('日期格式必须为 YYYY-MM-DD：$date');
    }
    if (month < 1 || month > 12 || day < 1 || day > 31) {
      throw ArgumentError('日期无效：$date');
    }
    return tz.TZDateTime.utc(year, month, day);
  }

  static tz.TZDateTime _addDays(tz.TZDateTime value, int days) =>
      tz.TZDateTime.utc(value.year, value.month, value.day + days);

  static String _ymd(tz.TZDateTime value) =>
      '${value.year.toString().padLeft(4, '0')}-'
      '${value.month.toString().padLeft(2, '0')}-'
      '${value.day.toString().padLeft(2, '0')}';
}