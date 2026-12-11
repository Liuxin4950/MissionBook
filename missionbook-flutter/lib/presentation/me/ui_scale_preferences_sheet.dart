import 'package:flutter/material.dart';

import '../../application/settings/ui_scale_settings.dart';
import '../../core/theme/app_metrics.dart';
import 'motion_settings_panel.dart';

/// 设置页「界面比例」弹层：小、中、高三选一，保存成功才生效。
class UiScalePreferencesSheet extends StatelessWidget {
  const UiScalePreferencesSheet({super.key, required this.settings});
  final UiScaleSettings settings;

  static String label(UiScalePreference preference) => switch (preference) {
    UiScalePreference.small => '小',
    UiScalePreference.medium => '中',
    UiScalePreference.high => '高',
  };

  static String description(UiScalePreference preference) =>
      switch (preference) {
        UiScalePreference.small => '更紧凑，单屏显示更多内容',
        UiScalePreference.medium => '默认比例',
        UiScalePreference.high => '更大的字号与间距',
      };

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: settings,
    builder: (context, _) => SafeArea(
      child: SingleChildScrollView(
        padding: const EdgeInsets.symmetric(vertical: AppMetrics.spaceSm),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(
                AppMetrics.spaceLg,
                AppMetrics.spaceXs,
                AppMetrics.spaceLg,
                AppMetrics.spaceSm,
              ),
              child: Row(
                children: [
                  Expanded(
                    child: Text(
                      '界面比例',
                      style: Theme.of(context).textTheme.titleMedium,
                    ),
                  ),
                ],
              ),
            ),
            Padding(
              padding: const EdgeInsets.symmetric(
                horizontal: AppMetrics.spaceLg,
              ),
              child: Column(
                children: [
                  for (final preference in UiScalePreference.values)
                    Padding(
                      padding: const EdgeInsets.only(
                        bottom: AppMetrics.spaceXs,
                      ),
                      child: MotionSettingsOption(
                        key: ValueKey('ui-scale-option-${preference.name}'),
                        label: label(preference),
                        description: description(preference),
                        icon: switch (preference) {
                          UiScalePreference.small => Icons.compress_outlined,
                          UiScalePreference.medium =>
                            Icons.aspect_ratio_outlined,
                          UiScalePreference.high => Icons.zoom_out_outlined,
                        },
                        selected: settings.preference == preference,
                        enabled: !settings.saving,
                        onTap: () => settings.select(preference),
                      ),
                    ),
                ],
              ),
            ),
            if (settings.error case final error?)
              Padding(
                padding: const EdgeInsets.all(AppMetrics.spaceMd),
                child: Text(
                  error,
                  style: TextStyle(color: Theme.of(context).colorScheme.error),
                ),
              ),
          ],
        ),
      ),
    ),
  );
}
