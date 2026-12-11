/// “我的”页累计统计：只由已结束任务的轻量事实汇总，不保存为可写派生状态。
class MissionStatistics {
  const MissionStatistics({
    required this.endedCount,
    required this.focusMinutes,
    required this.reportedMinutes,
  });

  const MissionStatistics.empty()
    : endedCount = 0,
      focusMinutes = 0,
      reportedMinutes = 0;

  final int endedCount;
  final int focusMinutes;
  final int reportedMinutes;
}
