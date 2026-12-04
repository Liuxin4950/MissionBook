import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/entry/app_bootstrap.dart';
import 'package:mission_book/core/diagnostics/diagnostic_log.dart';

class _MemoryWriter implements DiagnosticLogWriter {
  final records = <String>[];

  @override
  Future<void> write(String record) async => records.add(record);

  @override
  Future<void> close() async {}
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('启动入口把同步与未捕获异步错误写入同一诊断日志', () async {
    final writer = _MemoryWriter();
    final reporter = DiagnosticReporter(
      writer: writer,
      clock: () => DateTime.utc(2026, 12, 1),
    );
    final previousFlutter = FlutterError.onError;
    final previousPlatform = PlatformDispatcher.instance.onError;
    addTearDown(() {
      reporter.restore();
      FlutterError.onError = previousFlutter;
      PlatformDispatcher.instance.onError = previousPlatform;
    });

    bootstrapMissionBook(
      diagnostics: reporter,
      launch: () {
        // 未捕获的异步错误仍属于同一个 guarded zone。
        Future<void>.microtask(
          () => throw StateError('异步启动失败 sk-abcdefghijklmnop'),
        );
        throw StateError('同步启动失败');
      },
    );
    await Future<void>.delayed(const Duration(milliseconds: 10));
    await reporter.flush();
    final text = writer.records.join();
    expect(text, contains('同步启动失败'));
    expect(text, contains('异步启动失败'));
    expect(text, contains('[zone]'));
    expect(text, isNot(contains('sk-abcdefghijklmnop')));
    expect(PlatformDispatcher.instance.onError, isNotNull);
  });
}
