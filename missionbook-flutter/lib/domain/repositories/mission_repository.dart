import '../entities/evidence.dart';
import '../entities/execution_command.dart';
import '../entities/execution_event.dart';
import '../entities/execution_plan.dart';
import '../entities/historical_completion.dart';
import '../entities/mission.dart';
import '../entities/mission_detail.dart';
import '../entities/mission_maintenance.dart';
import '../entities/mission_ownership.dart';
import '../entities/mission_schedule_revision.dart';
import '../entities/operation_receipt.dart';
import '../entities/schedule_proposal.dart';
import '../entities/scheduled_mission.dart';
import '../entities/user_execution_report.dart';

/// 应用持有的任务仓储：实现共享连接的四组能力，查询不隐含维护写入。
abstract interface class MissionRepository
    implements
        MissionReadRepository,
        MissionCommandRepository,
        MissionEvidenceRepository,
        MissionSchedulingRepository {}

/// 任务仓储的纯查询契约。
abstract interface class MissionReadRepository {
  Future<List<MissionGoalChoices>> findGoalChoices();

  Future<MissionOwnershipInfo?> findOwnershipInfo(MissionOwnership ownership);

  Future<List<MissionDetail>> findForGoal(String goalId);

  /// 跨日的执行中/暂停/待确认任务，供当前任务入口恢复；执行中优先。
  Future<List<MissionDetail>> findActive();

  /// 所有已结束记录，按 END 时间倒序，复用相同事实查询。
  Future<List<MissionDetail>> findFinished();

  /// 取消记录单独列出，不冒充执行历史；按取消时刻倒序。
  Future<List<MissionDetail>> findCancelled();

  Future<List<MissionDetail>> findAllDetails();

  /// 按唯一编号读取任务、最大版本号的排期和执行方案；包含已取消任务。
  /// 任务不存在返回 null；关联数据不完整或无法转换时抛错，不伪装成“未找到”。
  /// 一次读取应取得一致的快照，且不修改任何已有记录。
  Future<MissionDetail?> findDetail(String missionId);

  /// 查询一次所选计划日期的任务，每个任务只返回最大版本号的当前排期。
  /// 固定时间任务按开始时刻升序在前，自选任务按创建时刻升序随后；
  /// 同值按任务 id 排序。包含取消任务，页面将其单独折叠。
  /// Future 完成时返回这一刻的列表；再次刷新时由页面重新调用。
  Future<List<ScheduledMission>> findScheduledOn(String scheduledDate);
}

/// 任务仓储的事实命令契约。
abstract interface class MissionCommandRepository {
  /// 固定身份的动作意图；取得写权限后重读、校验并原子追加必要事实。
  Future<ExecutionEvent> execute(ExecutionCommand command);

  /// original 是打开编辑页时读到的快照，schedule 是本次完整排期提案。
  /// 同一事务重读并检查可编辑性、旧快照，再更新名称/具体目标。
  /// 排期有变化才追加下一版本；相同请求不重复写入，旧版本与其余字段保留。
  /// 旧快照冲突或任务已取消时抛 MissionEditConflict，不覆盖新事实。
  Future<void> edit({
    required MissionDetail original,
    required String title,
    required String objective,
    required MissionScheduleRevision schedule,
    ExecutionPlanContent? content,
    VerificationPolicy? verificationPolicy,
    String? verificationCriteria,
    MissionOwnership? ownership, // 省略保留原归属；显式传空选择表示改为独立任务。
    String? description,
    String? why,
    bool updateContext = false, // true 时按表单值写说明和 Why，允许明确清空。
    String? location,
    bool updateLocation = false, // false 保留原值；true 允许明确清空为 null。
    String? operationId, // 外部入口提供固定身份时，业务事实与回执同事务保存。
  });

  /// 在写事务中重读任务并取消，只修改 cancelledAt 和 updatedAt。
  /// 不存在时抛 StateError；已取消时直接成功，保留首次取消时间。
  /// 事务内检查无执行事件；取消与开始竞争时只有一个能成功。
  Future<void> cancel(String missionId, {String? operationId});

  /// 创建一个完整任务。
  ///
  /// mission：任务的基本信息。
  /// initialSchedule：该任务的第一条排期，版本号必须为 1。
  /// executionPlan：该任务的执行方案。
  ///
  /// 两个关联对象的 missionId 必须等于 mission.id。
  /// 新任务必须尚未取消。
  ///
  /// 实现必须使用同一个事务保存这三个对象：
  /// 全部成功才算完成，任何一步失败都不能留下部分记录。
  ///
  /// 成功时正常完成；校验或保存失败时，通过异常报告失败。
  Future<void> create({
    required Mission mission,
    required MissionScheduleRevision initialSchedule,
    required ExecutionPlan executionPlan,
  });

  /// 原子追加用户时间声明和必要的 END；重复编号只确认同一请求。
  Future<void> reportExecution(
    UserExecutionReport report, {
    required int expectedSequence,
    required String scheduleId,
    UserReportedResult? result,
    bool? submitOptionalEvidence,
  });
}

/// 任务仓储的材料命令与查询契约。
abstract interface class MissionEvidenceRepository {
  /// 稳定批次身份、事务重读、整批原子保存；已超时返回已提交的超时结果。
  Future<EvidenceSubmissionResult> submitEvidence(
    EvidenceSubmission submission,
  );

  Future<Evidence> correctEvidence(EvidenceCorrection correction);

  Future<void> skipOptionalEvidence(String missionId);

  Future<int> reconcileEvidenceDeadlines();

  Future<List<MissionDetail>> findPendingEvidence();

  Future<Set<String>> referencedAttachmentKeys();

  /// 关联既有记录也复用材料提交规则；任何阶段可保留材料，超时事实不被覆盖。
  Future<EvidenceSubmissionResult> attachRecordEvidence(
    String recordId,
    String missionId, {
    EvidenceDraft? expected,
    String? operationId,
  });
}

/// 任务仓储的显式调度维护契约。
abstract interface class MissionSchedulingRepository {
  /// 重读固定日程，先停止到期执行，再开始到点任务；已有 RUNNING 时保留它。
  /// STOP 独立提交后再尝试 START；开始失败不能回滚停止。
  /// 固定 START 使用计划起点，STOP 使用应结束时刻；重复唤醒不重复写事件。
  Future<List<String>> reconcileScheduledMissions();

  /// 用户动作前单独结算到期执行；成功停止的事实不随旧命令失败回滚。
  Future<List<String>> reconcileScheduledEnds();
}

/// 用户现在补做的原子命令：保留旧排期，改为今天自选并真实 START。
abstract interface class MissionMakeupRepository {
  /// 事务重读快照并校验新截止；重复 commandId 确认原事件，不重复改期。
  Future<ExecutionEvent> startMakeup(
    MissionDetail original,
    String commandId, {
    DateTime? evidenceDeadlineAt,
  });
}

/// 单条与批量取消、物理删除、撤销执行共用的事务入口。
abstract interface class MissionMaintenanceRepository {
  Future<MissionMaintenanceProposal> prepareMaintenance({
    required MissionMaintenanceAction action,
    List<String>? ids,
    String? goalId,
    String? beforeDate,
    String? phase,
  });
  Future<Map<String, Object?>> applyMaintenance(
    MissionMaintenanceProposal proposal,
    String operationId,
  );
  Future<List<Map<String, Object?>>> executionArchives(String missionId);
}

/// 计划预览只读；提交必须在写事务内复查冲突并原子保存所有条目和回执。
abstract interface class ScheduleProposalRepository {
  Future<List<ScheduleConflict>> checkPlan(ScheduleProposal plan);
  Future<OperationReceiptInfo> applyPlan(ScheduleProposal plan);
}

/// 用户补记历史完成的写入能力；与任务通用仓储分开，避免查询接口承担批量补记。
abstract interface class HistoricalCompletionRepository {
  /// 在一致快照内读取截止日期之前（可选起始日期起）的目标任务，超过上限时拒绝。
  Future<List<MissionDetail>> findHistoryScope(
    String goalId,
    String beforeDate, {
    String? afterDate,
  });
  Future<OperationReceiptInfo> completeHistory(HistoricalCompletion request);
}
