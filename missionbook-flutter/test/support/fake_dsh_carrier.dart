import 'dart:async';

import 'package:dsh_client/dsh_client.dart';

/// One unary-endpoint reply. Return an [RpcResult] (Host decision) or throw a
/// [DshHttpException] like the HTTP carrier does for a refusal.
typedef FakeRpcReply = FutureOr<RpcResult> Function(Map<String, Object?> args);

/// In-memory [DshCarrier] for end-to-end tests.
///
/// It keeps the real wire vocabulary: unary calls answer [RpcResult]s, links
/// deliver `open / item / end / error` frames, and the `$events` stream opens
/// with `ready`. It therefore exercises the real [DshRpc] + [DshMux] parsing
/// instead of replacing `DshClient` with a high-level fake.
///
/// Default behavior models a minimal healthy Host: `$events` readiness, an
/// empty `workspace/follow` baseline, `session/list`, `session/create`,
/// `workspace/create`, `permissionPresets/catalog` and `$events/result`.
/// Override any endpoint with [reply], pre-refuse one with [refuse], or push
/// extra frames with [pushEvents] / [pushItem].
class FakeDshCarrier implements DshCarrier {
  FakeDshCarrier({this.clientId = 'fake-client', this.hostHome = '/root', this.release = '0.2.2-fake'}) {
    reply('session/list', (_) => RpcOk({'items': [for (final session in sessions.values) _summaryJson(session)]}));
    reply('session/create', (args) => RpcOk({'sessionId': _createSession(args).sessionId}));
    reply('workspace/create', (args) {
      final request = _asMap(args['request']);
      final workspace = {
        'workspaceId': 'w${workspaces.length + 1}',
        'path': _asString(request['path']) ?? defaultWorkspacePath,
        'title': 'fake-workspace',
        'sessionIds': <String>[],
      };
      workspaces.add(workspace);
      return RpcOk({'workspace': workspace, 'created': true});
    });
    reply('permissionPresets/catalog', (_) => RpcOk({
      'options': [
        {'value': 'workspace-write', 'name': '工作区写入'},
        {'value': 'read-only', 'name': '只读'},
      ],
      'defaultOptions': [
        {'value': 'workspace-write', 'name': '工作区写入'},
      ],
      'defaultPreset': 'workspace-write',
    }));
    reply(r'$events/result', (_) => const RpcOk(null));
  }

  final String clientId;
  final String hostHome;

  /// Release identity reported to the mux/capability readers.
  String? release;

  String defaultWorkspacePath = '/root';

  /// Session id returned by `session/create`; one is minted when absent.
  String? nextSessionId = 's1';

  final Map<String, FakeSession> sessions = {};
  final List<Map<String, Object?>> workspaces = [];

  final Map<String, FakeReplyHandler> _replies = {};
  final Set<String> _unclaimed = {};
  final List<FakeMuxLink> links = [];
  final List<({String endpoint, Map<String, Object?> args})> calls = [];
  final Map<String, int> _callCounts = {};
  final List<({String streamId, Object? value})> uplinkItems = [];
  final List<String> cancelledStreams = [];
  final List<Map<String, Object?>> eventsFrames = [];

  final List<Map<String, Object?>> _pendingApprovals = [];
  int _created = 0;

  /// Test hook overriding how `session/follow` snapshots are shaped.
  Map<String, Object?> Function(FakeSession session)? snapshotBuilder;

  FakeMuxLink? get link => links.isEmpty ? null : links.last;

  int get generationCount => links.length;

  int countCalls(String endpoint) => _callCounts[endpoint] ?? 0;

  void reply(String endpoint, FakeRpcReply handler) => _replies[endpoint] = handler;

  /// Refuses [endpoint] before a call: [allowsEndpoint] answers false and
  /// [call] throws the HTTP carrier's 404.
  void refuse(String endpoint) => _unclaimed.add(endpoint);

  FakeSession addSession(
    String sessionId, {
    String? cwd,
    bool blank = false,
    bool running = false,
    bool subagent = false,
    int cursor = -1,
    List<Object?> records = const [],
    ModelSelection? nextModel,
  }) {
    final session = FakeSession(
      sessionId,
      cwd: cwd ?? defaultWorkspacePath,
      blank: blank,
      running: running,
      subagent: subagent,
      cursor: cursor,
      records: records,
      nextModel: nextModel,
    );
    sessions[sessionId] = session;
    return session;
  }

  /// Publishes an `approval/request` waterfall and remembers it as pending, so
  /// a later ready generation redelivers it with the same `eventId`.
  String publishApproval({
    required String sessionId,
    String? eventId,
    String toolName = 'shell',
    String? callId,
    String? reason = 'fake approval',
  }) {
    final id = eventId ?? 'ap-${_pendingApprovals.length + 1}';
    final frame = <String, Object?>{
      'type': 'waterfall',
      'event': 'approval/request',
      'eventId': id,
      'agentId': sessionId,
      'request': {
        'toolName': toolName,
        'callId': ?callId,
        'reason': reason,
        'displayReason': {'en': reason ?? 'Allow $toolName?'},
      },
    };
    _pendingApprovals.add(frame);
    pushEvents(frame);
    return id;
  }

  /// Pushes one `$events` item to the current link (buffered until connected).
  void pushEvents(Map<String, Object?> frame) {
    eventsFrames.add(frame);
    final current = link;
    final streamId = current?._streamIdOf(hostEventsEndpoint);
    if (current != null && streamId != null) current.pushItem(streamId, frame);
  }

  void pushItem(String endpoint, Object? value) {
    final current = link;
    final streamId = current?._streamIdOf(endpoint);
    if (current != null && streamId != null) current.pushItem(streamId, value);
  }

  void pushEnd(String endpoint) {
    final current = link;
    final streamId = current?._streamIdOf(endpoint);
    if (current != null && streamId != null) current.pushEnd(streamId);
  }

  void pushStreamError(String endpoint, {required String code, required String message}) {
    final current = link;
    final streamId = current?._streamIdOf(endpoint);
    if (current != null && streamId != null) current.pushError(streamId, code, message);
  }

  /// Simulates the physical link dying; the mux backs off and reconnects.
  void dropLink() {
    final current = link;
    if (current == null) return;
    current.drop();
    links.remove(current);
  }

  /// Release identity freshly associated with the current authenticated link.
  @override
  String? get hostVersion => release;

  @override
  String get kind => 'fake';

  @override
  DshTracer? get tracer => null;

  @override
  bool get supportsUplink => true;

  @override
  Set<String>? get peerCapabilities => null;

  @override
  bool allowsEndpoint(String endpoint) => !_unclaimed.contains(endpoint);

  @override
  Future<RpcResult> call(String endpoint, Map<String, Object?> args, {Duration? timeout}) async {
    calls.add((endpoint: endpoint, args: args));
    _callCounts[endpoint] = (_callCounts[endpoint] ?? 0) + 1;
    if (_unclaimed.contains(endpoint)) {
      throw DshHttpException(404, 'unclaimed endpoint $endpoint (fake carrier)');
    }
    final handler = _replies[endpoint];
    if (handler == null) {
      _unclaimed.add(endpoint);
      throw DshHttpException(404, 'unscripted endpoint $endpoint (fake carrier)');
    }
    try {
      final result = await handler(args);
      if (result is RpcError && result.error.code == 'METHOD_NOT_ALLOWED') _unclaimed.add(endpoint);
      return result;
    } on DshHttpException catch (error) {
      if (error.statusCode == 404) _unclaimed.add(endpoint);
      rethrow;
    }
  }

  @override
  Future<DshMuxLink> openLink(MuxOptions options) async {
    final created = FakeMuxLink(this, options);
    links.add(created);
    return created;
  }

  @override
  Future<void> close() async {
    for (final current in [...links]) {
      await current.close(1000, 'fake carrier closed');
    }
    links.clear();
  }

  // ---------------------------------------------------------------------------

  void _onLinkStarted(FakeMuxLink link) {}

  void _onOpen(FakeMuxLink link, String streamId, String endpoint, Map<String, Object?> payload) {
    switch (endpoint) {
      case hostEventsEndpoint:
        link.pushItem(streamId, {
          'type': 'ready',
          'clientId': clientId,
          'host': {'home': hostHome},
        });
        for (final approval in [..._pendingApprovals]) {
          link.pushItem(streamId, approval);
        }
      case 'workspace/follow':
        link.pushItem(streamId, {
          'type': 'baseline',
          'value': {
            'items': [for (final workspace in workspaces) Map<String, Object?>.of(workspace)],
            'archivedSessionIds': <String>[],
            'pinnedSessionIds': <String>[],
          },
        });
      case 'session/control':
        link.pushItem(streamId, {
          'type': 'baseline',
          'value': {'projections': <String, Object?>{}},
        });
      case 'session/follow':
        final request = _asMap(_asMap(payload['args'])['request']);
        final address = _asMap(request['address']);
        final sessionId = _asString(address['sessionId']) ?? '';
        link.pushItem(streamId, _snapshotJson(_sessionOrAdHoc(sessionId)));
    }
  }

  Map<String, Object?> _snapshotJson(FakeSession session) {
    final override = snapshotBuilder;
    if (override != null) return override(session);
    return {
      'type': 'snapshot',
      'cursor': session.cursor,
      'records': session.records,
      'hasMore': false,
      'header': {
        'id': session.sessionId,
        'version': 4,
        'createdAt': 0,
        'isSeeded': false,
        'cwd': session.cwd,
      },
      'projections': {
        'asOfSeq': session.cursor,
        'values': {
          if (session.nextModel case final selection?) 'modelSelection': {'next': selection.toJson()},
        },
      },
      if (session.assistantRevision != null)
        'assistantStream': {'revision': session.assistantRevision},
    };
  }

  FakeSession _sessionOrAdHoc(String sessionId) =>
      sessions[sessionId] ?? (sessions[sessionId] = FakeSession(sessionId, cwd: defaultWorkspacePath));

  FakeSession _createSession(Map<String, Object?> args) {
    final requested = _asString(_asMap(args['request'])['sessionId']);
    final id = requested ?? nextSessionId ?? 's${++_created}';
    return sessions[id] ??= FakeSession(id, cwd: defaultWorkspacePath);
  }

  Map<String, Object?> _summaryJson(FakeSession session) => {
    'sessionId': session.sessionId,
    'updatedAt': DateTime.utc(2024).millisecondsSinceEpoch,
    'running': session.running,
    'blank': session.blank,
    'agentAvailable': true,
    'cwd': session.cwd,
    if (session.subagent) 'origin': 'subagent',
  };
}

typedef FakeReplyHandler = FakeRpcReply;

/// Mutable Host-side session used by [FakeDshCarrier] stream defaults.
class FakeSession {
  FakeSession(
    this.sessionId, {
    this.cwd,
    this.blank = false,
    this.running = false,
    this.subagent = false,
    this.cursor = -1,
    this.records = const [],
    this.nextModel,
    this.assistantRevision,
  });

  final String sessionId;
  String? cwd;
  bool blank;
  bool running;
  bool subagent;
  int cursor;
  List<Object?> records;
  ModelSelection? nextModel;
  int? assistantRevision;
}

/// One logical link of [FakeDshCarrier]; tests may drop it or push frames.
class FakeMuxLink implements DshMuxLink {
  FakeMuxLink(this.carrier, this.options);

  final FakeDshCarrier carrier;
  final MuxOptions options;

  final List<({String streamId, String endpoint, Map<String, Object?> payload})> opened = [];
  final Map<String, String> _endpoints = {};
  DshMuxFrameHandler? _onFrame;
  DshMuxLossHandler? _onLost;
  bool _lost = false;

  bool get isLost => _lost;

  String? _streamIdOf(String endpoint) {
    for (final entry in _endpoints.entries) {
      if (entry.value == endpoint) return entry.key;
    }
    return null;
  }

  @override
  void start({required DshMuxFrameHandler onFrame, required DshMuxLossHandler onLost}) {
    _onFrame = onFrame;
    _onLost = onLost;
    carrier._onLinkStarted(this);
  }

  @override
  void open(String streamId, String endpoint, Map<String, Object?> payload) {
    _endpoints[streamId] = endpoint;
    opened.add((streamId: streamId, endpoint: endpoint, payload: payload));
    carrier._onOpen(this, streamId, endpoint, payload);
  }

  @override
  void sendItem(String streamId, Object? value) {
    if (_lost) return;
    carrier.uplinkItems.add((streamId: streamId, value: value));
  }

  @override
  void endUplink(String streamId) {
    if (_lost) return;
    carrier.uplinkItems.add((streamId: streamId, value: null));
  }

  @override
  void cancel(String streamId) {
    if (_lost) return;
    carrier.cancelledStreams.add(streamId);
  }

  @override
  Future<void> close(int code, String reason) async {
    _lost = true;
    carrier.links.remove(this);
  }

  void pushItem(String streamId, Object? value) {
    if (_lost) return;
    _onFrame?.call({'type': 'item', 'streamId': streamId, 'value': value});
  }

  void pushEnd(String streamId) {
    if (_lost) return;
    _onFrame?.call({'type': 'end', 'streamId': streamId});
  }

  void pushError(String streamId, String code, String message) {
    if (_lost) return;
    _onFrame?.call({
      'type': 'error',
      'streamId': streamId,
      'error': {'code': code, 'message': message},
    });
  }

  /// Fails the link as if the socket died; frames after this are ignored.
  void drop() {
    if (_lost) return;
    _lost = true;
    _onLost?.call(const DshCarrierLostException('fake link dropped'), null);
  }
}

Map<String, Object?> _asMap(Object? value) =>
    value is Map ? value.cast<String, Object?>() : <String, Object?>{};

String? _asString(Object? value) => value is String ? value : null;