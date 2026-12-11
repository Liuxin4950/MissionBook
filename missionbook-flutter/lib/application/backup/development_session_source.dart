import 'dart:typed_data';

import 'package:dsh_client/dsh_client.dart';

/// 开发会话源：把「列出会话 / 导出会话」从 DshClient 解耦出来。
///
/// 采集侧（DatabaseBackupService、DevelopmentBackupExporter）只依赖本接口，
/// DshClient 的连接细节由适配器提供（T10）。
abstract interface class DevelopmentSessionSource {
  /// 会话源是否可用；false 时采集侧产生零归档而不是抛错。
  bool get connected;

  /// 列出可导出的开发会话摘要。
  Future<List<SessionSummary>> listSessions();

  /// 导出指定会话的 ZIP 字节。
  Future<Uint8List> exportSession(String sessionId);
}