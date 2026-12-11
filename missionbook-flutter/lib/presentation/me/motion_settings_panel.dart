import 'package:flutter/material.dart';

import '../../core/theme/app_metrics.dart';
import '../../core/theme/app_motion.dart';
import '../widgets/adaptive_columns.dart';

/// 动效强度和页面风格共用的预览、选择与错误反馈布局。
class MotionSettingsPanel extends StatelessWidget {
  const MotionSettingsPanel({
    super.key,
    required this.title,
    required this.onReplay,
    required this.replayKey,
    required this.preview,
    required this.options,
    this.maxOptionColumns = 1,
    this.error,
  });

  final String title;
  final VoidCallback onReplay;
  final Key replayKey;
  final Widget preview;
  final List<Widget> options;
  final int maxOptionColumns;
  final String? error;

  @override
  Widget build(BuildContext context) => SafeArea(
    child: SingleChildScrollView(
      padding: const EdgeInsets.symmetric(vertical: AppMetrics.spaceSm),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: AppMetrics.spaceLg),
            child: Row(
              children: [
                Expanded(
                  child: Text(
                    title,
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                ),
                TextButton.icon(
                  key: replayKey,
                  onPressed: onReplay,
                  icon: const Icon(Icons.replay),
                  label: const Text('重播'),
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: AppMetrics.spaceLg),
            child: Material(
              color: Theme.of(context).colorScheme.surfaceContainerLow,
              borderRadius: BorderRadius.circular(AppMetrics.radiusMd),
              clipBehavior: Clip.antiAlias,
              child: preview,
            ),
          ),
          if (MediaQuery.disableAnimationsOf(context))
            const Padding(
              padding: EdgeInsets.all(AppMetrics.spaceSm),
              child: Text('减少动效已生效'),
            ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: AppMetrics.spaceLg),
            child: AdaptiveColumns(
              minColumnWidth: 156,
              maxColumns: maxOptionColumns,
              spacing: AppMetrics.spaceXs,
              children: options,
            ),
          ),
          if (error != null)
            Padding(
              padding: const EdgeInsets.all(AppMetrics.spaceMd),
              child: Text(
                error!,
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
            ),
        ],
      ),
    ),
  );
}

/// 动效设置选项共用圆角底色、图标和勾选过渡。
class MotionSettingsOption extends StatelessWidget {
  const MotionSettingsOption({
    super.key,
    required this.label,
    required this.icon,
    required this.selected,
    required this.enabled,
    required this.onTap,
    this.description,
  });

  final String label;
  final IconData icon;
  final bool selected;
  final bool enabled;
  final VoidCallback onTap;

  /// 可选的第二行说明；界面比例据此交代各档差异。
  final String? description;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final duration = AppMotion.resolve(context, AppMotion.quick);
    return Material(
      animationDuration: duration,
      color: selected ? colors.primaryContainer : colors.surface,
      borderRadius: BorderRadius.circular(AppMetrics.radiusMd),
      child: ListTile(
        minTileHeight: AppMetrics.actionMinHeight,
        minLeadingWidth: AppMetrics.iconMd,
        horizontalTitleGap: AppMetrics.spaceSm,
        contentPadding: const EdgeInsets.symmetric(
          horizontal: AppMetrics.spaceMd,
        ),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(AppMetrics.radiusMd),
        ),
        leading: Icon(icon, size: AppMetrics.iconMd),
        title: Text(label),
        subtitle: description == null
            ? null
            : Text(description!, style: Theme.of(context).textTheme.bodySmall),
        selected: selected,
        enabled: enabled,
        trailing: AnimatedScale(
          scale: selected ? 1 : .6,
          duration: duration,
          curve: AppMotion.curve,
          child: AnimatedOpacity(
            opacity: selected ? 1 : 0,
            duration: duration,
            child: const ExcludeSemantics(
              child: Icon(Icons.check, size: AppMetrics.iconSm),
            ),
          ),
        ),
        onTap: enabled ? onTap : null,
      ),
    );
  }
}
