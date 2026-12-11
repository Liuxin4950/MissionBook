part of 'assistant_tools.dart';

/// 模型工具的参数准备或执行职责。
class _AssistantToolExecution {
  _AssistantToolExecution(this._tools);
  final AssistantTools _tools;
  List<AgentTool> get tools => _tools.tools;

  Future<ToolOutput?> recoverOutcome({
    required String toolName,
    required String idempotencyKey,
    required Map<String, Object?> input,
  }) async {
    const uuid = Uuid();
    if (toolName == 'manageMissions') {
      final receipt = await _tools._missions.findOperationReceipt(
        idempotencyKey,
      );
      return receipt?.kind == 'missions_${input['action']}'
          ? ToolOutput.success(
              jsonEncode(
                maintenanceOperationPage(
                  Map<String, Object?>.from(
                    jsonDecode(receipt!.resultJson) as Map,
                  ),
                  0,
                ),
              ),
            )
          : null;
    }
    if (toolName == 'startMakeup') {
      final detail = await _tools._missions.findDetail(
        missionId: input['missionId'] as String,
      );
      return detail?.events.any(
                (e) => e.id == uuid.v5(Namespace.url.value, idempotencyKey),
              ) ==
              true
          ? ToolOutput.success(
              jsonEncode({'saved': true, 'missionId': input['missionId']}),
            )
          : null;
    }
    final commandId = uuid.v5(Namespace.url.value, idempotencyKey);
    final receiptTarget = switch (toolName) {
      'saveRecord' => ('record_save', commandId),
      'setRecordOwnership' => ('record_ownership', input['recordId']),
      'useRecordAsMaterial' => ('record_material', input['missionId']),
      'reportExecution' ||
      'correctExecutionTime' => ('execution_report', input['missionId']),
      'saveMemory' => ('memory_save', input['id'] ?? commandId),
      'manageMemory' => (
        'memory_forget_batch',
        idempotencyKey.substring(0, idempotencyKey.lastIndexOf(':')),
      ),
      'retryAnalysis' => ('analysis_retry', input['id']),
      _ => null,
    };
    if (receiptTarget != null) {
      final receipt = await _tools._missions.findOperationReceipt(commandId);
      if (receipt?.kind != receiptTarget.$1 ||
          receipt?.entityId != receiptTarget.$2) {
        return null;
      }
      if (toolName == 'useRecordAsMaterial') {
        final result = jsonDecode(receipt!.resultJson);
        if (result is! Map || result['recordId'] != input['recordId']) {
          return null;
        }
        final detail = await _tools._missions.findDetail(
          missionId: input['missionId'] as String,
        );
        if (detail == null) return null;
        final submittedAt = detail.evidence
            .where((item) => item.sourceRecordId == input['recordId'])
            .map((item) => item.submittedAt)
            .firstOrNull;
        final deadline = detail.schedule.evidenceDeadlineAt;
        final missed =
            detail.failures.any(
              (failure) => failure.trigger == evidenceDeadlineMissedTrigger,
            ) ||
            (deadline != null &&
                submittedAt != null &&
                !submittedAt.isBefore(deadline));
        final deadlineResult = deadline == null
            ? EvidenceSubmissionResult.noDeadline
            : missed
            ? EvidenceSubmissionResult.deadlineMissed
            : EvidenceSubmissionResult.submitted;
        return ToolOutput.success(
          jsonEncode({
            ...Map<String, Object?>.from(result),
            'deadlineStatus': evidenceDeadlineStatus(deadlineResult),
          }),
        );
      }
      if (toolName == 'manageMemory' && _tools._memory != null) {
        return ToolOutput.success(
          jsonEncode(
            await _tools._memory.operation(
              sessionId: receiptTarget.$2 as String,
              operationId: commandId,
            ),
          ),
        );
      }
      return ToolOutput.success(receipt!.resultJson);
    }
    switch (toolName) {
      case 'completeHistory':
        final receipt = await _tools._missions.findOperationReceipt(
          idempotencyKey,
        );
        return receipt?.kind == toolName
            ? ToolOutput.success(
                jsonEncode(
                  historyOperationPage(
                    Map<String, Object?>.from(
                      jsonDecode(receipt!.resultJson) as Map,
                    ),
                    0,
                  ),
                ),
              )
            : null;
      case 'planMissions':
        final receipt = await _tools._missions.findOperationReceipt(
          idempotencyKey,
        );
        return receipt?.kind == toolName
            ? ToolOutput.success(
                jsonEncode(
                  planOperationPage(
                    Map<String, Object?>.from(
                      jsonDecode(receipt!.resultJson) as Map,
                    ),
                    0,
                  ),
                ),
              )
            : null;
      case 'updateGoal':
      case 'updateGoalNode':
        final receipt = await _tools._missions.findOperationReceipt(
          idempotencyKey,
        );
        final entityId = input[toolName == 'updateGoal' ? 'goalId' : 'nodeId'];
        return receipt?.kind == toolName && receipt?.entityId == entityId
            ? ToolOutput.success(receipt!.resultJson)
            : null;
      case 'createMission':
      case 'retryMission':
        final missionId = uuid.v5(
          Namespace.url.value,
          '$idempotencyKey:mission',
        );
        final detail = await _tools._missions.findDetail(missionId: missionId);
        return detail == null ? null : _missionResult(toolName, detail);
      case 'rescheduleMission':
      case 'updateMission':
        final receipt = await _tools._missions.findOperationReceipt(
          idempotencyKey,
        );
        if (receipt?.kind != 'mission_edit' ||
            receipt?.entityId != input['missionId']) {
          return null;
        }
        final detail = await _tools._missions.findDetail(
          missionId: input['missionId'] as String,
        );
        return detail == null ? null : _missionResult(toolName, detail);
      case 'executeMission':
        final missionId = input['missionId'] as String;
        final detail = await _tools._missions.findDetail(missionId: missionId);
        final event = detail?.events
            .where((item) => item.id == idempotencyKey)
            .firstOrNull;
        return event == null ? null : _eventResult(event, missionId);
      case 'cancelMission':
        final receipt = await _tools._missions.findOperationReceipt(
          idempotencyKey,
        );
        if (receipt?.kind != 'cancelMission' ||
            receipt?.entityId != input['missionId']) {
          return null;
        }
        return AssistantTools._success({
          'ok': true,
          'operation': toolName,
          'missionId': receipt!.entityId,
        });
      case 'createGoal':
      case 'createGoalOutline':
        final goalId = uuid.v5(Namespace.url.value, '$idempotencyKey:goal');
        final goal = await _tools._goals.findById(goalId);
        if (goal == null) return null;
        return AssistantTools._success({
          'ok': true,
          'operation': toolName,
          'goalId': goal.id,
          'title': goal.title,
          'references': [
            {'type': 'goal', 'id': goal.id, 'title': goal.title},
          ],
        });
      case 'createGoalNode':
        final nodeId = uuid.v5(Namespace.url.value, '$idempotencyKey:node');
        final node = await _tools._goals.findNodeById(nodeId);
        if (node == null) return null;
        return AssistantTools._success({
          'ok': true,
          'operation': toolName,
          'goalId': node.goalId,
          'nodeId': node.id,
        });
      default:
        return null;
    }
  }

  /// 提交前重查规划依据：任务仍已结束、仍在范围内、评价仍是准备时的版本。
  /// 编辑后确认可能跨过评价重新分析，只在准备阶段检查不足以保证旧评价不落库。
  Future<void> _verifyPlanningBasis(PreparedToolCall prepared) async {
    final basis = prepared.snapshot['planningBasis'];
    final scope = prepared.snapshot['planningScope'];
    if (basis is! Map || scope is! Map) return;
    final reviewIds = basis['reviewMissionIds'];
    final versions = basis['analysisVersions'];
    if (reviewIds is! List || versions is! Map) return;
    final goalId = scope['goalId'];
    final nodeId = scope['nodeId'] as String?;
    for (final raw in reviewIds) {
      if (raw is! String) continue;
      final expected = versions[raw];
      final mission = await _tools._unifiedReader.getMission(mission: raw);
      if (mission['id'] == null ||
          mission['goalId'] != goalId ||
          (nodeId != null && mission['nodeId'] != nodeId)) {
        throw ToolRejected(
          'planning_basis_stale',
          '任务 $raw 不存在或不属于当前规划目标，计划未保存；'
          '请重新调用 getPlanningReview 后再提出计划',
        );
      }
      final detail = await _tools._missions.findDetail(missionId: raw);
      if (detail == null ||
          !detail.events.any((event) => event.type == ExecutionEventType.end)) {
        throw ToolRejected(
          'planning_basis_stale',
          '任务 $raw 尚未结束，计划未保存；请重新读取后再提出计划',
        );
      }
      // 只对实际采用的评价版本重查；未被采用的缺失/过期评价不阻断。
      if (expected is! int) continue;
      final analysis = mission['analysis'] is Map
          ? Map<String, Object?>.from(mission['analysis'] as Map)
          : const <String, Object?>{};
      if (analysis['state'] != 'ready' ||
          analysis['stale'] == true ||
          analysis['source_version'] != expected) {
        throw ToolRejected(
          'planning_basis_stale',
          '任务 $raw 的评价已更新或尚不可用，计划未保存；'
          '请重新调用 getPlanningReview 后再提出计划',
        );
      }
    }
  }

  Future<ToolOutput> _applyPlan(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input);
    final originals = prepared.snapshot['planOriginals'];
    if (originals is! Map<String, MissionDetail>) {
      // 应用重启或超时恢复后可能没有原任务快照；宁可要求重新提案，也不能用空快照写入。
      throw const ToolRejected('plan_rejected', '计划提案上下文已丢失，请重新查询任务并提出计划');
    }
    try {
      await _verifyPlanningBasis(prepared);
      final operationId =
          prepared.snapshot['planOperationId'] as String? ??
          context.idempotencyKey;
      final plan = _tools._plans.build(prepared.input, originals, operationId);
      final receipt = await _tools._missions.applyPlan(plan);
      final page = planOperationPage(
        Map<String, Object?>.from(jsonDecode(receipt.resultJson) as Map),
        0,
      );
      return ToolOutput.success(
        jsonEncode({
          ...page,
          if (prepared.snapshot['planningBasis'] != null)
            'planningBasis': prepared.snapshot['planningBasis'],
          if (prepared.snapshot['planningScope'] is Map)
            'planningWindow': {
              'startDate': (prepared.snapshot['planningScope'] as Map)['windowStartDate'],
              'endDate': (prepared.snapshot['planningScope'] as Map)['windowEndDate'],
              'timeZone': (prepared.snapshot['planningScope'] as Map)['timeZone'],
            },
        }),
      );
    } on ToolRejected {
      // 依据过期、提案上下文丢失等已带用户可读码值，保留原码交由 Agent 恢复。
      rethrow;
    } on MissionEditConflict catch (error) {
      throw ToolRejected(
        'plan_changed',
        userErrorMessage(error, fallback: '整份计划未保存，请重试'),
      );
    } on ArgumentError catch (error) {
      throw ToolRejected('invalid_plan', '整份计划未保存：${error.message}');
    } on StateError catch (error) {
      throw ToolRejected(
        'plan_rejected',
        userErrorMessage(error, fallback: '整份计划未保存，请重试'),
      );
    }
  }

  Future<ToolOutput> _completeHistory(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input);
    try {
      final receipt = await _tools._missions.completeHistory(
        HistoricalCompletion(
          id: context.idempotencyKey,
          goalId: prepared.input['goalId'] as String,
          beforeDate: prepared.input['beforeDate'] as String,
          afterDate: prepared.input['afterDate'] as String?,
          statement: prepared.input['statement'] as String,
          originals:
              prepared.snapshot['historyMissions'] as List<MissionDetail>,
          excluded: prepared.snapshot['historyExcluded'] as List<MissionDetail>,
        ),
      );
      return ToolOutput.success(
        jsonEncode(
          historyOperationPage(
            Map<String, Object?>.from(jsonDecode(receipt.resultJson) as Map),
            0,
          ),
        ),
      );
    } on ExecutionConflict catch (error) {
      throw ToolRejected(
        'history_changed',
        userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
      );
    } on ArgumentError catch (error) {
      throw ToolRejected(
        'invalid_history',
        userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
      );
    }
  }

  Future<ToolOutput> _updateGoal(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input);
    final goal = prepared.snapshot['goal'] as Goal;
    final values = prepared.input;
    return _updateWithReceipt(
      context,
      () => _tools._goals.updateGoal(
        goal,
        title: values['title'] as String? ?? goal.title,
        description: values.containsKey('description')
            ? values['description'] as String?
            : goal.description,
        why: values.containsKey('why') ? values['why'] as String? : goal.why,
        desireLevel: values['desireLevel'] as int?,
        updateDesire: values.containsKey('desireLevel'),
        operationId: context.idempotencyKey,
      ),
    );
  }

  Future<ToolOutput> _updateNode(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input);
    final node = prepared.snapshot['node'] as GoalNode;
    final values = prepared.input;
    return _updateWithReceipt(
      context,
      () => _tools._goals.updateNode(
        node,
        title: values['title'] as String? ?? node.title,
        description: values.containsKey('description')
            ? values['description'] as String?
            : node.description,
        operationId: context.idempotencyKey,
      ),
    );
  }

  Future<ToolOutput> _updateWithReceipt(
    ToolContext context,
    Future<void> Function() write,
  ) async {
    try {
      await write();
    } catch (error) {
      final receipt = await _tools._missions.findOperationReceipt(
        context.idempotencyKey,
      );
      if (receipt != null) return ToolOutput.success(receipt.resultJson);
      if (error is ArgumentError || error is StateError) {
        throw ToolRejected(
          'edit_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    final receipt = await _tools._missions.findOperationReceipt(
      context.idempotencyKey,
    );
    if (receipt == null) throw StateError('写入后未找到操作回执');
    return ToolOutput.success(receipt.resultJson);
  }

  Future<ToolOutput> _createMission(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input);
    final values = prepared.input;
    final request = _tools._prepareWithoutWrite(
      () => _tools._missions.prepareCreation(
        title: values['title'] as String,
        scheduledDate: values['scheduledDate'] as String,
        timeZone: _tools._location.name,
        plannedDurationMinutes: values['plannedMinutes'] as int,
        timePolicy: values['fixedStartLocal'] == null
            ? TimePolicy.flexible
            : TimePolicy.fixed,
        fixedStartAt: _tools._fixedStart(values),
        objective: values['objective'] as String?,
        ownership: MissionOwnership(
          goalId: values['goalId'] as String?,
          goalNodeId: values['goalNodeId'] as String?,
        ),
        steps: AssistantTools._stringList(values['steps']),
        notes: values['notes'] as String?,
        description: values['description'] as String?,
        location: values['location'] as String?,
        why: values['why'] as String?,
        requestId: context.idempotencyKey,
      ),
    );
    try {
      await _tools._missions.createPrepared(request);
    } catch (error) {
      final saved = await _tools._missions.findDetail(
        missionId: request.mission.id,
      );
      if (saved != null) return _missionResult('createMission', saved);
      if (error is ArgumentError || error is StateError) {
        throw ToolRejected(
          'create_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    final saved = await _tools._missions.findDetail(
      missionId: request.mission.id,
    );
    if (saved == null) throw StateError('创建提交后未能读取任务');
    return _missionResult('createMission', saved);
  }

  Future<ToolOutput> _createGoalOutline(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final values = _call(context, input).input;
    final recovered = await recoverOutcome(
      toolName: 'createGoalOutline',
      idempotencyKey: context.idempotencyKey,
      input: values,
    );
    if (recovered != null) return recovered;
    final request = _tools._prepareWithoutWrite(
      () => _tools._goals.prepareOutlineImport(
        AssistantGoalOutline.parse(values),
        requestId: context.idempotencyKey,
      ),
    );
    try {
      // 复用目标导入的单一事务，不逐个创建节点造成半份大纲。
      await _tools._goals.importOutline(request);
    } catch (error) {
      final saved = await recoverOutcome(
        toolName: 'createGoalOutline',
        idempotencyKey: context.idempotencyKey,
        input: values,
      );
      if (saved != null) return saved;
      if (error is ArgumentError || error is StateError) {
        throw ToolRejected(
          'outline_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    // 导入事务实际成功后才把目标设为首轮规划范围；恢复旧回执不回调。
    _tools.onGoalOutlineCreated?.call(request.goal.id);
    return AssistantTools._success({
      'ok': true,
      'operation': 'createGoalOutline',
      'goalId': request.goal.id,
      'title': request.goal.title,
      'nodeCount': request.nodes.length,
      'references': [
        {'type': 'goal', 'id': request.goal.id, 'title': request.goal.title},
      ],
      'nextStep': AssistantGoalOutline.nextStep,
    });
  }

  Future<ToolOutput> _retryMission(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input);
    final values = prepared.input;
    final source = prepared.snapshot['detail'] as MissionDetail;
    final request = _tools._prepareWithoutWrite(
      () => _tools._missions.prepareCreation(
        title: values['title'] as String,
        scheduledDate: values['scheduledDate'] as String,
        timeZone: _tools._location.name,
        plannedDurationMinutes: values['plannedMinutes'] as int,
        timePolicy: values['fixedStartLocal'] == null
            ? TimePolicy.flexible
            : TimePolicy.fixed,
        fixedStartAt: _tools._fixedStart(values),
        retrySource: source,
        ownership: source.mission.ownership,
        objective: values['objective'] as String,
        steps: values.containsKey('steps')
            ? AssistantTools._stringList(values['steps'])
            : null,
        notes: values['notes'] as String?,
        description: source.mission.description,
        location: values.containsKey('location')
            ? values['location'] as String?
            : source.mission.location,
        why: source.mission.why,
        verificationPolicy: source.mission.verificationPolicy,
        verificationCriteria: source.executionPlan.verificationCriteria,
        evidenceDeadlineAt: values['evidenceDeadlineLocal'] == null
            ? null
            : _tools._evidenceDeadline(
                values['evidenceDeadlineLocal'] as String,
              ),
        requestId: context.idempotencyKey,
      ),
    );
    try {
      await _tools._missions.createPrepared(request);
    } catch (error) {
      final saved = await _tools._missions.findDetail(
        missionId: request.mission.id,
      );
      if (saved != null) return _missionResult('retryMission', saved);
      if (error is ArgumentError || error is StateError) {
        throw ToolRejected(
          'retry_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    final saved = await _tools._missions.findDetail(
      missionId: request.mission.id,
    );
    if (saved == null) throw StateError('新尝试保存后未能读取，请核对结果');
    return _missionResult('retryMission', saved);
  }

  Future<ToolOutput> _rescheduleMission(
    Map<String, Object?> input,
    ToolContext context, {
    String operation = 'rescheduleMission',
  }) async {
    final prepared = _call(context, input);
    final values = prepared.input;
    final original = prepared.snapshot['detail'] as MissionDetail;
    final timePolicy = switch (values['timePolicy']) {
      'FIXED' => TimePolicy.fixed,
      'FLEXIBLE' => TimePolicy.flexible,
      _ => original.schedule.timePolicy,
    };
    try {
      await _tools._missions.edit(
        original: original,
        title: values['title'] as String? ?? original.mission.title,
        objective:
            values['objective'] as String? ?? original.executionPlan.objective,
        content: values.containsKey('steps') || values.containsKey('notes')
            ? ExecutionPlanContent(
                steps:
                    AssistantTools._stringList(values['steps']) ??
                    original.executionPlan.steps,
                notes: values.containsKey('notes')
                    ? values['notes'] as String?
                    : original.executionPlan.notes,
              )
            : null,
        updateContext:
            values.containsKey('description') || values.containsKey('why'),
        description: values.containsKey('description')
            ? values['description'] as String?
            : original.mission.description,
        why: values.containsKey('why')
            ? values['why'] as String?
            : original.mission.why,
        location: values['location'] as String?,
        updateLocation: values.containsKey('location'),
        ownership: original.mission.ownership,
        scheduledDate: values['scheduledDate'] as String,
        plannedDurationMinutes:
            values['plannedMinutes'] as int? ??
            original.schedule.plannedDurationMinutes,
        timePolicy: timePolicy,
        fixedStartAt: timePolicy == TimePolicy.fixed
            ? _tools._fixedStart(values, timeZone: original.schedule.timeZone)
            : null,
        operationId: context.idempotencyKey,
      );
    } catch (error) {
      final receipt = await _tools._missions.findOperationReceipt(
        context.idempotencyKey,
      );
      if (receipt != null) {
        final saved = await _tools._missions.findDetail(
          missionId: original.mission.id,
        );
        if (saved != null) return _missionResult(operation, saved);
      }
      if (error is ArgumentError || error is MissionEditConflict) {
        throw ToolRejected(
          'edit_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    final saved = await _tools._missions.findDetail(
      missionId: original.mission.id,
    );
    if (saved == null) throw StateError('改期提交后未能读取任务');
    return _missionResult(operation, saved);
  }

  Future<ToolOutput> _executeMission(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input);
    final values = prepared.input;
    final detail = prepared.snapshot['detail'] as MissionDetail;
    final type = AssistantTools._executionType(values['type'] as String);
    final report = switch (values['report']) {
      'COMPLETED' => UserReportedResult.completed,
      'NOT_COMPLETED' => UserReportedResult.notCompleted,
      null => null,
      _ => throw const ToolRejected('invalid_report', '未知结束报告'),
    };
    if (type == ExecutionEventType.end && report == null) {
      throw const ToolRejected('report_required', '结束任务必须提供用户明确报告的结果');
    }
    if (type != ExecutionEventType.end && report != null) {
      throw const ToolRejected('unexpected_report', '只有 END 可以携带用户报告');
    }
    String? basis;
    if (type == ExecutionEventType.end) {
      basis = (values['basis'] as String?)?.trim();
      if (basis == null || basis.isEmpty) {
        throw const ToolRejected('basis_required', '结束任务必须提供用户完成依据的原话');
      }
      if (!_tools._userStatement().contains(basis)) {
        final shown = basis.length > 200
            ? '${basis.substring(0, 200)}…'
            : basis;
        throw ToolRejected(
          'user_basis_required',
          '结束未保存：basis 必须逐字引用当前用户消息（本轮最后一条用户消息）中明确说明完成结果的连续原文，保留换行标点，不能拼接、省略或改写。收到的 basis 是 ${jsonEncode(shown)}。',
        );
      }
    } else if (values['basis'] != null) {
      throw const ToolRejected('unexpected_basis', '只有 END 可以携带完成依据');
    }
    final command = _tools._prepareWithoutWrite(
      () => _tools._missions.prepareExecution(
        detail: detail,
        type: type,
        minutes: values['minutes'] as int?,
        reason: type == ExecutionEventType.end
            ? basis
            : values['reason'] as String?,
        report: report,
        submitOptionalEvidence: values['submitOptionalEvidence'] as bool?,
        userReasonCategory: values['userReasonCategory'] as String?,
        userReasonText: values['userReasonText'] as String?,
        commandId: context.idempotencyKey,
      ),
    );
    try {
      final event = await _tools._missions.execute(command);
      return _eventResult(event, detail.mission.id);
    } catch (error) {
      final current = await _tools._missions.findDetail(
        missionId: detail.mission.id,
      );
      final existing = current?.events
          .where((event) => event.id == command.id)
          .firstOrNull;
      if (existing != null) return _eventResult(existing, detail.mission.id);
      if (error is ExecutionConflict || error is ArgumentError) {
        throw ToolRejected(
          'execution_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
  }

  Future<ToolOutput> _cancelMission(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input).input;
    final missionId = prepared['missionId'] as String;
    try {
      await _tools._missions.cancel(
        missionId: missionId,
        operationId: context.idempotencyKey,
      );
    } catch (error) {
      final receipt = await _tools._missions.findOperationReceipt(
        context.idempotencyKey,
      );
      if (receipt?.kind == 'cancelMission' && receipt?.entityId == missionId) {
        return AssistantTools._success({
          'ok': true,
          'operation': 'cancelMission',
          'missionId': missionId,
        });
      }
      if (error is ExecutionConflict ||
          error is ArgumentError ||
          error is StateError) {
        throw ToolRejected(
          'cancel_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    return AssistantTools._success({
      'ok': true,
      'operation': 'cancelMission',
      'missionId': missionId,
    });
  }

  Future<ToolOutput> _createGoal(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input).input;
    final goal = _tools._prepareWithoutWrite(
      () => _tools._goals.prepareCreation(
        title: prepared['title'] as String,
        description: prepared['description'] as String?,
        why: prepared['why'] as String?,
        desireLevel: prepared['desireLevel'] as int?,
        requestId: context.idempotencyKey,
      ),
    );
    try {
      await _tools._goals.create(goal);
    } catch (error) {
      final saved = await _tools._goals.findById(goal.id);
      if (saved != null) {
        return AssistantTools._success({
          'ok': true,
          'operation': 'createGoal',
          'goalId': saved.id,
          'title': saved.title,
        });
      }
      if (error is ArgumentError || error is StateError) {
        throw ToolRejected(
          'createGoal_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    return AssistantTools._success({
      'ok': true,
      'operation': 'createGoal',
      'goalId': goal.id,
      'title': goal.title,
    });
  }

  Future<ToolOutput> _createGoalNode(
    Map<String, Object?> input,
    ToolContext context,
  ) async {
    final prepared = _call(context, input).input;
    final request = _tools._prepareWithoutWrite(
      () => _tools._goals.prepareNodeCreation(
        goalId: prepared['goalId'] as String,
        title: prepared['title'] as String,
        parentNodeId: prepared['parentNodeId'] as String?,
        description: prepared['description'] as String?,
        requestId: context.idempotencyKey,
      ),
    );
    try {
      await _tools._goals.createNode(request);
    } catch (error) {
      final saved = await _tools._goals.findNodeById(request.id);
      if (saved != null) {
        return AssistantTools._success({
          'ok': true,
          'operation': 'createGoalNode',
          'goalId': saved.goalId,
          'nodeId': saved.id,
        });
      }
      if (error is ArgumentError || error is StateError) {
        throw ToolRejected(
          'node_create_rejected',
          userErrorMessage(error, fallback: '操作未完成，请重试；仍有问题时检查模型设置'),
        );
      }
      rethrow;
    }
    return AssistantTools._success({
      'ok': true,
      'operation': 'createGoalNode',
      'goalId': request.goalId,
      'nodeId': request.id,
    });
  }

  PreparedToolCall _call(ToolContext context, Map<String, Object?> input) {
    try {
      return _tools._resolveCall(context.callId);
    } catch (_) {
      return PreparedToolCall(input);
    }
  }

  ToolOutput _missionResult(String operation, MissionDetail detail) =>
      AssistantTools._success({
        'ok': true,
        'operation': operation,
        'missionId': detail.mission.id,
        'mission': _tools._detailSummary(detail),
        'references': [
          _tools._reference(detail.mission.id, detail.mission.title),
        ],
      });

  ToolOutput _eventResult(ExecutionEvent event, String missionId) =>
      AssistantTools._success({
        'ok': true,
        'operation': 'executeMission',
        'missionId': missionId,
        'event': {
          'id': event.id,
          'sequence': event.sequence,
          'type': event.type.name,
          'occurredAt': event.occurredAt.toUtc().toIso8601String(),
          'report': event.userReportedResult?.name,
        },
        'references': [_tools._reference(missionId, '查看任务')],
      });
}
