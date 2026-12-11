import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_client/dsh_client.dart';
import 'package:test/test.dart';

/// In-memory carrier: a scripted Host behind [DshClient.withCarrier].
class _MemoryCarrier extends DshCarrier {
  final Map<String, RpcResult Function(Map<String, Object?> args)> handlers = {};
  final List<_MemoryLink> links = [];
  final List<(String, Map<String, Object?>)> calls = [];
  Object? refuseWith;
  bool uplink = true;
  Set<String>? allowed;
  int clientIds = 0;
  void Function(_MemoryLink link, String streamId, String endpoint, Map<String, Object?> payload)? onOpen;

  @override
  String get kind => 'memory';

  @override
  DshTracer? get tracer => null;

  @override
  bool get supportsUplink => uplink;

  @override
  bool allowsEndpoint(String endpoint) => allowed?.contains(endpoint) ?? true;

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    calls.add((endpoint, args));
    if (!allowsEndpoint(endpoint)) {
      return const RpcError(DshRemoteException('METHOD_NOT_ALLOWED', 'not on the allow-list'));
    }
    return handlers[endpoint]?.call(args) ?? const RpcError(DshRemoteException('gateway/not-found', 'missing'));
  }

  @override
  Future<DshMuxLink> openLink(MuxOptions options) async {
    final refusal = refuseWith;
    if (refusal != null) throw refusal;
    final link = _MemoryLink(this);
    links.add(link);
    return link;
  }

  @override
  Future<void> close() async {}
}

class _MemoryLink implements DshMuxLink {
  _MemoryLink(this.carrier);

  final _MemoryCarrier carrier;
  late DshMuxFrameHandler onFrame;
  late DshMuxLossHandler onLost;
  final List<String> cancelled = [];
  final List<Object?> uplinked = [];
  bool closed = false;

  void item(String streamId, Object? value) => onFrame({'type': 'item', 'streamId': streamId, 'value': value});

  void lose() => onLost(const DshCarrierLostException('memory link dropped'), null);

  @override
  void start({required DshMuxFrameHandler onFrame, required DshMuxLossHandler onLost}) {
    this.onFrame = onFrame;
    this.onLost = onLost;
  }

  @override
  void open(String streamId, String endpoint, Map<String, Object?> payload) {
    if (endpoint == r'$events') {
      scheduleMicrotask(
        () => item(streamId, {
          'type': 'ready',
          'clientId': 'memory-${++carrier.clientIds}',
          'host': {'home': '/h'},
        }),
      );
      return;
    }
    carrier.onOpen?.call(this, streamId, endpoint, payload);
  }

  @override
  void sendItem(String streamId, Object? value) => uplinked.add(value);

  @override
  void endUplink(String streamId) => uplinked.add(#end);

  @override
  void cancel(String streamId) => cancelled.add(streamId);

  @override
  Future<void> close(int code, String reason) async => closed = true;
}

const fastMux = MuxOptions(readyTimeout: Duration(seconds: 2), retryCaps: [Duration(milliseconds: 10)]);

void main() {
  test('DshClient.withCarrier runs the same API over a custom carrier', () async {
    final carrier = _MemoryCarrier();
    carrier.handlers['session/list'] = (args) {
      expect(args, {'_request': <String, Object?>{}});
      return const RpcOk({
        'items': [
          {'sessionId': 's1'},
        ],
      });
    };
    final client = await DshClient.connectCarrier(carrier, muxOptions: fastMux);
    addTearDown(client.close);
    expect(client.mux.generation!.clientId, 'memory-1');
    expect((await client.listSessions()).single.sessionId, 's1');
    expect(() => client.connection, throwsStateError);
    await expectLater(client.rpc.call('bad endpoint'), throwsArgumentError);
  });

  test('link loss reconnects, a new generation reopens streams', () async {
    final carrier = _MemoryCarrier();
    final opened = <String>[];
    carrier.onOpen = (link, streamId, endpoint, payload) {
      opened.add(endpoint);
      link.item(streamId, {
        'type': 'baseline',
        'items': <Object?>[],
        'archivedSessionIds': <Object?>[],
        'pinnedSessionIds': <Object?>[],
      });
    };
    final client = await DshClient.connectCarrier(carrier, muxOptions: fastMux);
    addTearDown(client.close);
    final updates = <WorkspaceUpdate>[];
    final sub = client.watchWorkspaces().listen(updates.add);
    await _eventually(() => updates.length == 1);
    carrier.links.single.lose();
    await _eventually(() => updates.length == 2);
    expect(client.mux.generation!.clientId, 'memory-2');
    expect(opened, ['workspace/follow', 'workspace/follow']);
    await sub.cancel();
    expect(carrier.links.last.cancelled, hasLength(1));
  });

  test('a refused link parks the mux in unauthorized with the carrier reason', () async {
    final carrier = _MemoryCarrier()
      ..refuseWith = const DshCarrierRefusedException('PEER_IDENTITY_MISMATCH', 'key changed');
    final client = DshClient.withCarrier(carrier, muxOptions: fastMux);
    addTearDown(client.close);
    await expectLater(
      client.mux.ready(),
      throwsA(isA<DshCarrierRefusedException>().having((e) => e.code, 'code', 'PEER_IDENTITY_MISMATCH')),
    );
    expect(client.mux.state, DshConnectionState.unauthorized);
    expect(carrier.links, isEmpty);
    carrier.refuseWith = null;
    client.mux.reconnect();
    await client.mux.ready(timeout: const Duration(seconds: 2));
    expect(client.mux.state, DshConnectionState.connected);
  });

  test('an explicit reconnect opens a new link now, not after the backoff', () async {
    final carrier = _MemoryCarrier();
    const slowRetry = MuxOptions(readyTimeout: Duration(seconds: 2), retryCaps: [Duration(seconds: 30)]);
    final client = await DshClient.connectCarrier(carrier, muxOptions: slowRetry);
    addTearDown(client.close);
    client.mux.reconnect();
    await client.mux.ready(timeout: const Duration(seconds: 2));
    expect(carrier.links, hasLength(2));
    expect(carrier.links.first.closed, isTrue);
    expect(client.mux.generation!.clientId, 'memory-2');
  });

  test('uplink and allow-list follow the carrier', () async {
    final carrier = _MemoryCarrier()
      ..uplink = false
      ..allowed = {r'$events', 'userQuestions/attachWait'};
    carrier.onOpen = (link, streamId, endpoint, payload) {};
    final client = await DshClient.connectCarrier(carrier, muxOptions: fastMux);
    addTearDown(client.close);
    expect(client.supportsEndpoint('fileUploads/upload'), isFalse);
    await expectLater(
      client.uploadFile('s', [1]),
      throwsA(isA<DshRemoteException>().having((e) => e.code, 'code', 'METHOD_NOT_ALLOWED')),
    );
    final stream = client.claimQuestionWait('s', 'c');
    expect(stream.supportsUplink, isFalse);
    expect(() => stream.send(1), throwsUnsupportedError);
    stream.endUplink(); // no-op
    expect(carrier.links.single.uplinked, isEmpty);
    await stream.cancel();

    carrier.uplink = true;
    final duplex = client.mux.open('userQuestions/attachWait', const {});
    duplex.send({'n': 1});
    duplex.endUplink();
    await _eventually(() => carrier.links.single.uplinked.length == 2);
    await duplex.cancel();
  });

  group('DshHttpCarrier endpoint observation', () {
    test('a 404 withdraws that endpoint and leaves others allowed', () async {
      final connection = _ScriptedConnection()..statuses['workspaceFiles/readBytes'] = 404;
      final carrier = DshHttpCarrier(connection);
      addTearDown(carrier.close);
      expect(carrier.allowsEndpoint('workspaceFiles/readBytes'), isTrue);
      await expectLater(
        carrier.call('workspaceFiles/readBytes', const {}),
        throwsA(isA<DshHttpException>().having((e) => e.statusCode, 'statusCode', 404)),
      );
      expect(carrier.allowsEndpoint('workspaceFiles/readBytes'), isFalse);
      expect(carrier.allowsEndpoint('session/list'), isTrue);
    });

    test('a non-404 failure leaves every endpoint allowed', () async {
      final connection = _ScriptedConnection()..statuses['session/list'] = 500;
      final carrier = DshHttpCarrier(connection);
      addTearDown(carrier.close);
      await expectLater(
        carrier.call('session/list', const {}),
        throwsA(isA<DshHttpException>().having((e) => e.statusCode, 'statusCode', 500)),
      );
      expect(carrier.allowsEndpoint('session/list'), isTrue);
      expect(carrier.allowsEndpoint('workspaceFiles/readBytes'), isTrue);
    });

    test('a served endpoint stays allowed', () async {
      final carrier = DshHttpCarrier(_ScriptedConnection());
      addTearDown(carrier.close);
      expect(await carrier.call('session/list', const {}), isA<RpcOk>());
      expect(carrier.allowsEndpoint('session/list'), isTrue);
    });

    test('a METHOD_NOT_ALLOWED result also withdraws the endpoint', () async {
      final connection = _ScriptedConnection()
        ..results['fileUploads/upload'] = {
          'ok': false,
          'error': {'code': 'METHOD_NOT_ALLOWED', 'message': 'not on the allow-list'},
        };
      final carrier = DshHttpCarrier(connection);
      addTearDown(carrier.close);
      expect(await carrier.call('fileUploads/upload', const {}), isA<RpcError>());
      expect(carrier.allowsEndpoint('fileUploads/upload'), isFalse);
    });
  });
}

/// Scripts Host answers for [DshHttpCarrier] without opening a socket.
class _ScriptedConnection extends DshConnection {
  _ScriptedConnection() : super(Uri.parse('http://127.0.0.1:3080'));

  final Map<String, int> statuses = {};
  final Map<String, Map<String, Object?>> results = {};

  @override
  Future<DshHttpResponse> postJson(String path, Object? body, {Duration? timeout}) async {
    final endpoint = path.substring('/api/'.length);
    final status = statuses[endpoint] ?? 200;
    if (status != 200) {
      return DshHttpResponse(status, 'application/json', Uint8List.fromList(utf8.encode('{"error":"refused"}')));
    }
    final rpcId = (body as Map<String, Object?>)['rpcId'];
    final result = results[endpoint] ?? {'ok': true, 'value': <String, Object?>{}};
    return DshHttpResponse(
      200,
      'application/json',
      Uint8List.fromList(
        utf8.encode(jsonEncode({'type': 'server-response', 'rpcId': rpcId, 'result': result})),
      ),
    );
  }
}

Future<void> _eventually(bool Function() condition) async {
  final deadline = DateTime.now().add(const Duration(seconds: 5));
  while (!condition()) {
    if (DateTime.now().isAfter(deadline)) fail('condition not met');
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}
