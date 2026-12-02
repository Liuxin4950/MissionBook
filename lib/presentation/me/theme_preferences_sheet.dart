import 'package:flutter/material.dart';

import '../../application/settings/theme_settings.dart';
import '../../core/theme/app_metrics.dart';
import 'motion_settings_panel.dart';

/// 设置页「外观」弹层：跟随系统、浅色、深色三选一，保存成功才生效。
class ThemePreferencesSheet extends StatelessWidget {
  const ThemePreferencesSheet({super.key, required this.settings});
  final ThemeSettings settings;

  static String label(ThemePreference preference) => switch (preference) {
    ThemePreference.system => '跟随系统',
    ThemePreference.light => '浅色',
    ThemePreference.dark => '深色',
  };

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: settings,
    builder: (context, _) {
      final text = Theme.of(context).textTheme;
      final dark = Theme.of(context).brightness == Brightness.dark;
      return SafeArea(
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
                    Expanded(child: Text('外观', style: text.titleMedium)),
                    Text('当前${dark ? '深色' : '浅色'}', style: text.bodyMedium),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: AppMetrics.spaceLg,
                ),
                child: Column(
                  children: [
                    for (final preference in ThemePreference.values)
                      Padding(
                        padding: const EdgeInsets.only(
                          bottom: AppMetrics.spaceXs,
                        ),
                        child: MotionSettingsOption(
                          key: ValueKey('theme-option-${preference.name}'),
                          label: label(preference),
                          icon: switch (preference) {
                            ThemePreference.system =>
                              Icons.brightness_auto_outlined,
                            ThemePreference.light => Icons.light_mode_outlined,
                            ThemePreference.dark => Icons.dark_mode_outlined,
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
                    style: TextStyle(
                      color: Theme.of(context).colorScheme.error,
                    ),
                  ),
                ),
            ],
          ),
        ),
      );
    },
  );
}
