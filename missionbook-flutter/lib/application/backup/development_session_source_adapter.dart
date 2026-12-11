import 'dart:typed_data';

import 'package:dsh_client/dsh_client.dart';

import 'development_session_source.dart';

/// 把开发模式控制器持有的 [DshClient] 接到备份域只读接口。
///
/// 控制器会在连接建立/断开时替换内部客户端，因此适配器按需从回调读取最新
/// 实例，而不是缓存连接建立时的那个客户端。
final class DevelopmentSessionSourceAdapter
    implements DevelopmentSessionSource {
  const DevelopmentSessionSourceAdapter(this._client);

  final DshClient? Function() _client;

  @override
  bool get connected => _client() != null;

  @override
  Future<List<SessionSummary>> listSessions() async {
    final client = _client();
    if (client == null) return const <SessionSummary>[];
    return client.listSessions();
  }

  @override
  Future<Uint8List> exportSession(String sessionId) async {
    final client = _client();
    if (client == null) {
      throw StateError('开发环境未连接，无法导出会话归档');
    }
    return client.exportSessionLog(sessionId);
  }
}
