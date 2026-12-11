/// 近七个上海日历日的活跃汇总；日期使用 UTC 零点表示纯日期。
class MissionActivityDay {
  const MissionActivityDay({
    required this.date,
    required this.focusMinutes,
    required this.endedCount,
  });

  final DateTime date;
  final int focusMinutes;
  final int endedCount;
}

class MissionActivityWeek {
  const MissionActivityWeek({
    required this.days,
    required this.totalFocusMinutes,
    required this.activeDays,
  });

  const MissionActivityWeek.empty()
    : days = const [],
      totalFocusMinutes = 0,
      activeDays = 0;

  final List<MissionActivityDay> days;
  final int totalFocusMinutes;
  final int activeDays;
}
