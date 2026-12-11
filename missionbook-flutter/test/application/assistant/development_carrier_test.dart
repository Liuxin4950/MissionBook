import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/application/assistant/development_compatibility.dart';
import 'package:mission_book/application/assistant/development_mode_controller.dart';
import 'package:mission_book/application/assistant/development_runtime.dart';

import '../../support/fake_dsh_carrier.dart';

class _SettingsStore extends DevelopmentModeSettingsStore {
  DevelopmentModeSettings value = const DevelopmentModeSettings();

  @override
  Future<DevelopmentModeSettings> load() async => value;

  @override
  Future<void> save(DevelopmentModeSettings settings) async => value = settings;
}

class _Runtime extends LocalDevelopmentRuntime {
  DevelopmentRuntimeStatus statusValue = const DevelopmentRuntimeStatus(
    abi: 'x86_64',
    installed: true,
    dshVersion: '0.2.2',
  );

  @override
  Stream<DevelopmentRuntimeProgress> get progress => const Stream.empty();

  @override
  Future<DevelopmentRuntimeStatus> status({DevelopmentBackend? backend}) async =>
      statusValue;

  @override
  Future<String> start({
    DevelopmentBackend backend = DevelopmentBackend.proot,
  }) async => 'http://127.0.0.1:3080/?token=fake';

  @override
  Future<void> stop() async {}
}

Future<void> _until(
  bool Function() predicate, {
  Duration timeout = const Duration(seconds: 5),
  String description = 'condition',
}) async {
  final deadline = DateTime.now().add(timeout);
  while (!predicate()) {
    if (DateTime.now().isAfter(deadline)) {
      fail('$description not met within $timeout');
    }
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}

Future<
  ({
    DevelopmentModeController controller,
    FakeDshCarrier host,
    DshClient client,
  })
>
_activate(FakeDshCarrier host) async {
  late DshClient client;
  final controller = DevelopmentModeController(
    runtime: _Runtime(),
    settingsStore: _SettingsStore(),
    connectClient: (_) async => client = await DshClient.connectCarrier(host),
    supported: true,
  );
  addTearDown(controller.dispose);
  await controller.activate();
  await _until(() => controller.connected || controller.error != null, description: 'connection');
  return (controller: controller, host: host, client: client);
}

void main() {
  test(r'fake carrier: $events ready 后完成能力探测并读到 session/list', () async {
    final host = FakeDshCarrier()..addSession('s1', cwd: '/root/ws');
    final active = await _activate(host);
    final controller = active.controller;

    expect(controller.connected, isTrue);
    expect(controller.error, isNull);
    expect(host.countCalls('session/list'), greaterThanOrEqualTo(1));
    expect(controller.sessions.map((session) => session.sessionId), ['s1']);
    expect(controller.currentSessionId, 's1');

    // 真实 mux 在该连接代上依次打开 $events、工作区订阅和会话 follow。
    final opened = active.host.link!.opened.map((entry) => entry.endpoint).toList();
    expect(opened.first, hostEventsEndpoint);
    expect(opened, contains('workspace/follow'));
    expect(opened, contains('session/follow'));
    expect(active.host.generationCount, 1);

    // 能力探测：fake carrier 未声明 peerCapabilities，端点默认全部可达，
    // 因此 endpoint 能力打开；HTTP-only 的运行时探测按传输能力关闭。
    final support = DevelopmentFeatureSupport.fromClient(active.client);
    expect(support.canReadPluginBundles, isTrue);
    expect(active.client.supportsEndpoint('session/list'), isTrue);
    expect(support.canReadRuntimeCapabilities, isFalse);
  });

  test('端点返回 404 后对应能力关闭且连接不崩', () async {
    final host = FakeDshCarrier()..addSession('s1');
    host.reply(
      'pluginManager/listPlugins',
      (_) => throw const DshHttpException(404, 'unclaimed endpoint'),
    );
    final active = await _activate(host);

    expect(active.client.supportsEndpoint('pluginManager/listPlugins'), isTrue);
    await expectLater(
      active.client.listPlugins(),
      throwsA(isA<DshHttpException>()),
    );

    // 观察到的 404 会登记为不可达；能力快照据此关闭入口，而不是继续发请求。
    expect(active.client.supportsEndpoint('pluginManager/listPlugins'), isFalse);
    final support = DevelopmentFeatureSupport.fromClient(active.client);
    expect(support.canReadPluginEntries, isFalse);
    expect(support.canReadPluginBundles, isTrue);
    expect(active.controller.connected, isTrue);
    expect(active.controller.error, isNull);
  });

  test(r'审批请求上浮后只提交一次 $events/result', () async {
    final host = FakeDshCarrier()..addSession('s1');
    final active = await _activate(host);
    final controller = active.controller;

    host.publishApproval(
      eventId: 'ap-1',
      sessionId: 's1',
      toolName: 'shell',
      callId: 'call-1',
    );
    await _until(
      () => controller.pendingApprovals.isNotEmpty,
      description: 'approval surfaced',
    );
    final request = controller.pendingApprovals.single;
    expect(request.eventId, 'ap-1');

    await Future.wait([
      controller.answerApproval(request, ApprovalDecision.allowOnce),
      controller.answerApproval(request, ApprovalDecision.allowOnce),
    ]);

    expect(host.countCalls(r'$events/result'), 1);
    await _until(
      () => controller.pendingApprovals.isEmpty,
      description: 'approval cleared locally',
    );
    expect(host.calls.singleWhere((call) => call.endpoint == r'$events/result').args, {
      'clientId': 'fake-client',
      'eventId': 'ap-1',
      'outcome': {'kind': 'result', 'value': 'allowed-once'},
    });
    expect(active.client.mux.pendingRequests, isEmpty);
  });

  test('断线后重开 session/follow 并以 resync 快照补齐', () async {
    final host = FakeDshCarrier()
      ..addSession('s1', cwd: '/root', cursor: 3)
      ..reply('session/page', (_) => RpcOk({'records': <Object?>[], 'hasMore': false}));
    final client = await DshClient.connectCarrier(
      host,
      muxOptions: const MuxOptions(
        retryCaps: [Duration(milliseconds: 2)],
        readyTimeout: Duration(seconds: 5),
      ),
    );
    addTearDown(client.close);

    final snapshots = <SessionSnapshotEvent>[];
    final streamError = Completer<Object>();
    final sub = client.watch('s1').listen(
      (event) {
        if (event is SessionSnapshotEvent) snapshots.add(event);
      },
      onError: (Object error) {
        if (!streamError.isCompleted) streamError.complete(error);
      },
    );
    addTearDown(sub.cancel);

    await _until(() => snapshots.length == 1, description: 'first snapshot');
    expect(snapshots.single.isResync, isFalse);
    expect(snapshots.single.cursor, 3);
    expect(client.mux.generation?.number, 1);
    int followOpens() => host.calls
        .where((call) => call.endpoint == 'session/follow')
        .length;
    final followOpensBefore =
        host.link!.opened.where((entry) => entry.endpoint == 'session/follow').length;
    expect(followOpensBefore, 1);

    host.dropLink();

    await _until(
      () => snapshots.length >= 2 || streamError.isCompleted,
      description: 'resync snapshot',
    );
    expect(streamError.isCompleted, isFalse);
    expect(client.mux.generation?.number, 2);
    expect(snapshots[1].isResync, isTrue);
    expect(
      host.link!.opened.where((entry) => entry.endpoint == 'session/follow').length,
      1,
      reason: '新连接代必须重新打开 follow',
    );
    expect(followOpens(), 0, reason: 'follow 是 mux 流，不走 unary 调用');
  });

  test('会话事件流报错后可重新打开同一会话并重建订阅', () async {
    final host = FakeDshCarrier()..addSession('s1', cwd: '/root');
    final active = await _activate(host);
    final controller = active.controller;
    expect(controller.currentSessionId, 's1');

    int followOpens() => host.link!.opened
        .where((entry) => entry.endpoint == 'session/follow')
        .length;
    expect(followOpens(), 1);

    host.pushStreamError(
      'session/follow',
      code: 'session/failed',
      message: 'stream dropped',
    );
    await _until(
      () => controller.error?.contains('连接已断开') ?? false,
      description: 'session error surfaced',
    );
    // 历史会话内容仍保留用于展示，但订阅已关闭。
    expect(controller.currentSessionId, 's1');
    expect(controller.transcript.header?.id, 's1');

    await controller.openSession('s1');

    expect(followOpens(), 2, reason: '重开必须重建 session/follow 订阅');
    expect(controller.error, isNull);
    expect(controller.currentSessionId, 's1');
  });
}