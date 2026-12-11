import 'package:flutter/material.dart';

import '../../application/settings/ui_scale_settings.dart';

/// 界面比例选择作用于完整导航树，设置页通过它读取并保存同一份偏好。
class UiScaleSettingsScope extends InheritedNotifier<UiScaleSettings> {
  const UiScaleSettingsScope({
    super.key,
    required UiScaleSettings settings,
    required super.child,
  }) : super(notifier: settings);

  UiScaleSettings get settings => notifier!;

  static UiScaleSettingsScope? maybeOf(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<UiScaleSettingsScope>();
}
