import 'execution_event.dart';
import 'mission.dart';
import 'mission_schedule_revision.dart';
import 'user_execution_report.dart';

/// 已结束任务的轻量事实：只含统计与历史摘要所需字段，
/// 不加载执行方案、材料、失败记录或记录正文。
class MissionHistoryFacts {
  MissionHistoryFacts({
    required this.mission,
    required this.schedule,
    List<ExecutionEvent> events = const [],
    List<UserExecutionReport> userReports = const [],
  }) : events = List.unmodifiable(events),
       userReports = List.unmodifiable(userReports);

  final Mission mission;
  final MissionScheduleRevision schedule;
  final List<ExecutionEvent> events;
  final List<UserExecutionReport> userReports;

  /// 最后一个 END 事件；时间线合法时即任务的结束事实。
  ExecutionEvent? get lastEnd =>
      events.where((event) => event.type == ExecutionEventType.end).lastOrNull;

  bool get lastEventEnded =>
      events.isNotEmpty && events.last.type == ExecutionEventType.end;
}
