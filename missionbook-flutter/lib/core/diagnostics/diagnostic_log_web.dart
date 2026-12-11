import 'package:flutter/foundation.dart';

import 'diagnostic_log.dart';

/// Web 没有应用支持目录：诊断降级为 console，不保留本地文件。
DiagnosticLogWriter createDiagnosticLogWriter() =>
    const ConsoleDiagnosticLogWriter();

class ConsoleDiagnosticLogWriter implements DiagnosticLogWriter {
  const ConsoleDiagnosticLogWriter();

  @override
  Future<void> write(String record) async => debugPrint(record);

  @override
  Future<void> close() async {}
}
