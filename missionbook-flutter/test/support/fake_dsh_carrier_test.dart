import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_dsh_carrier.dart';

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

void main() {
  test('fake carrier 用真实 mux 完成 ready 与 unary 调用', () async {
    final host = FakeDshCarrier()
      ..addSession('s1', cwd: '/root')
      ..reply('pluginManager/listPlugins', (_) => RpcOk(<Object?>[]));
    final client = await DshClient.connectCarrier(host);
    addTearDown(client.close);

    expect(client.mux.state, DshConnectionState.connected);
    expect(client.mux.generation?.number, 1);
    expect(client.mux.generation?.clientId, 'fake-client');
    expect((await client.listSessions()).single.sessionId, 's1');
    expect(host.countCalls('session/list'), 1);
    expect(await client.listPlugins(), isEmpty);

    // 未编排的端点等同于 Host 未挂载：抛出 404 并登记为不可达。
    await expectLater(
      client.listBundles(),
      throwsA(isA<DshHttpException>()),
    );
    expect(client.supportsEndpoint('pluginManager/listBundles'), isFalse);
  });

  test(r'审批瀑布经 $events 上浮，$events/result 只提交一次', () async {
    final host = FakeDshCarrier()..addSession('s1');
    final client = await DshClient.connectCarrier(host);
    addTearDown(client.close);

    final approval = Completer<ApprovalRequestedEvent>();
    final sub = client.hostEvents.listen((event) {
      if (event is ApprovalRequestedEvent && !approval.isCompleted) {
        approval.complete(event);
      }
    });
    addTearDown(sub.cancel);

    final eventId = host.publishApproval(sessionId: 's1', callId: 'call-1');
    final event = await approval.future;
    expect(event.request.eventId, eventId);
    expect(client.mux.pendingRequests.single, isA<ApprovalRequestedEvent>());

    await client.respondApproval(event.request, ApprovalDecision.allowOnce);

    expect(host.countCalls(r'$events/result'), 1);
    expect(client.mux.pendingRequests, isEmpty);
  });

  test('链路断开后重连产生新一代并重发 ready', () async {
    final host = FakeDshCarrier()..addSession('s1');
    final client = await DshClient.connectCarrier(
      host,
      muxOptions: const MuxOptions(
        retryCaps: [Duration(milliseconds: 2)],
      ),
    );
    addTearDown(client.close);

    final generations = <int>[];
    final sub = client.mux.generations.listen((generation) {
      generations.add(generation.number);
    });
    addTearDown(sub.cancel);

    host.dropLink();
    await _until(
      () => client.mux.generation?.number == 2,
      description: 'second ready generation',
    );

    expect(generations, isNotEmpty);
    expect(client.mux.state, DshConnectionState.connected);
    expect(host.links, hasLength(1));
    expect(host.link!.opened.first.endpoint, hostEventsEndpoint);
  });
}