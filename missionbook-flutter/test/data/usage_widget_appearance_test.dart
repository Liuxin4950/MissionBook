import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/data/settings/today_widget_appearance.dart'
    show TodayWidgetSizeClass, TodayWidgetSizeSource, TodayWidgetTheme;
import 'package:mission_book/data/settings/usage_widget_appearance.dart';

void main() {
  test('默认值与完整字段往返，未知多余字段忽略', () {
    final defaults = UsageWidgetAppearance.defaults;
    expect(UsageWidgetAppearance.fromMap(defaults.toMap()), defaults);
    expect(defaults.toMap()['version'], 1);
    expect(defaults.toMap().length, 7);

    final custom = defaults.copyWith(
      theme: TodayWidgetTheme.dark,
      topCount: 5,
      showChart: false,
      showScreenOn: false,
      refreshMinutes: 15,
      radiusDp: 8,
    );
    expect(UsageWidgetAppearance.fromMap(custom.toMap()), custom);
    expect(custom.toMap()['refreshMinutes'], 15);
  });

  test('缺省键补默认，版本缺失或未知版本拒绝', () {
    final filled = UsageWidgetAppearance.fromMap({'version': 1});
    expect(filled, UsageWidgetAppearance.defaults);
    expect(
      () => UsageWidgetAppearance.fromMap({'theme': 'dark'}),
      throwsFormatException,
    );
    expect(
      () => UsageWidgetAppearance.fromMap({'version': 2}),
      throwsFormatException,
    );
  });

  test('越界、未知枚举与类型不符整体拒绝', () {
    for (final bad in <Map<String, Object?>>[
      {'version': 1, 'theme': 'sepia'},
      {'version': 1, 'topCount': 0},
      {'version': 1, 'topCount': 6},
      {'version': 1, 'refreshMinutes': 20},
      {'version': 1, 'radiusDp': 10},
      {'version': 1, 'showChart': 1},
      {'version': 1, 'topCount': 2.5},
    ]) {
      expect(
        () => UsageWidgetAppearance.fromMap(bad),
        throwsFormatException,
        reason: '$bad',
      );
    }
  });

  test('预览回执接受已解析主题与 PNG', () {
    final preview = UsageWidgetPreview.fromMap({
      'version': 1,
      'sizeClass': 'large',
      'sizeSource': 'reference',
      'widthDp': 220,
      'heightDp': 220,
      'theme': 'dark',
      'sample': true,
      'renderedPng': Uint8List.fromList([1, 2, 3]),
    });
    expect(preview.sizeClass, TodayWidgetSizeClass.large);
    expect(preview.sizeSource, TodayWidgetSizeSource.reference);
    expect(preview.theme, TodayWidgetTheme.dark);
    expect(preview.sample, isTrue);
    expect(preview.widthDp, 220);
  });

  test('预览回执拒绝 system 主题与缺失 PNG', () {
    final base = <Object?, Object?>{
      'version': 1,
      'sizeClass': 'medium',
      'sizeSource': 'reference',
      'widthDp': 220,
      'heightDp': 109,
      'theme': 'light',
      'renderedPng': Uint8List.fromList([1]),
    };
    expect(
      () => UsageWidgetPreview.fromMap({...base, 'theme': 'system'}),
      throwsFormatException,
    );
    expect(
      () => UsageWidgetPreview.fromMap({...base}..remove('renderedPng')),
      throwsFormatException,
    );
  });
}
