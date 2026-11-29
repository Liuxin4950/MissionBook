import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
  test('presentation 不直接依赖 data 层', () {
    // 页面只能经 application 使用业务服务与平台适配器；data 是具体实现层。
    final dataImport = RegExp(
      r'''^\s*(?:import|export)\s+['"](?:package:mission_book/)?(?:[^'"]*/)?data/''',
      multiLine: true,
    );
    final offenders = <String>[];
    for (final entity in Directory(
      'lib/presentation',
    ).listSync(recursive: true)) {
      if (entity is! File || !entity.path.endsWith('.dart')) continue;
      if (dataImport.hasMatch(entity.readAsStringSync())) {
        offenders.add(entity.path);
      }
    }
    expect(
      offenders,
      isEmpty,
      reason: 'presentation 应通过 application/platform 使用平台适配器',
    );
  });
}
