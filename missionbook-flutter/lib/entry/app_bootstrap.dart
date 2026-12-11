import 'dart:async';

import 'package:flutter/material.dart';

import '../app.dart';
import '../core/diagnostics/diagnostic_log.dart';
import '../core/diagnostics/diagnostic_log_platform.dart';

/// 统一启动入口：诊断日志先于工作区装配，未捕获的同步与异步错误都写同一日志。
/// 写日志失败只丢弃该条记录，不会阻止应用启动。
void bootstrapMissionBook({
  DiagnosticReporter? diagnostics,
  void Function()? launch,
}) {
  final reporter =
      diagnostics ?? DiagnosticReporter(writer: createDiagnosticLogWriter());
  runZonedGuarded(() {
    WidgetsFlutterBinding.ensureInitialized();
    reporter.install();
    (launch ?? runMissionBook)();
  }, (error, stack) => reporter.record(error, stack, source: 'zone'));
}
