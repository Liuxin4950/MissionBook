import 'package:flutter/material.dart';

import '../../application/platform/today_widget_appearance.dart'
    show TodayWidgetSizeClass;
import '../../application/platform/usage_widget_appearance.dart';
import '../../core/theme/app_metrics.dart';
import '../../core/theme/colors.dart';
import '../widgets/app_segmented_control.dart';
import 'today_widget_preview.dart'
    show
        TodayWidgetSizeClassLabel,
        TodayWidgetSizeSourceLabel,
        TodayWidgetThemeLabel;

/// 使用统计小组件的设置预览：只显示原生同一份 RemoteViews 渲染的 PNG。
///
/// 明暗跟随外观草稿（“色彩”控件），这里不再提供第二套临时主题开关，
/// 避免预览显示浅色而桌面实际是深色。
class UsageWidgetPreviewPane extends StatelessWidget {
  const UsageWidgetPreviewPane({
    super.key,
    required this.preview,
    required this.sizeClass,
    required this.loading,
    required this.error,
    required this.onSizeClassChanged,
    required this.onRetry,
  });

  final UsageWidgetPreview? preview;
  final TodayWidgetSizeClass sizeClass;
  final bool loading;
  final String? error;
  final ValueChanged<TodayWidgetSizeClass> onSizeClassChanged;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final current = preview;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        AppSegmentedControl<TodayWidgetSizeClass>(
          options: const {
            TodayWidgetSizeClass.bar: '2×1',
            TodayWidgetSizeClass.small: '2×2',
            TodayWidgetSizeClass.medium: '4×2',
            TodayWidgetSizeClass.large: '4×4',
          },
          selected: sizeClass,
          onSelected: onSizeClassChanged,
          optionKey: (value) =>
              ValueKey('usage-widget-preview-size-${value.name}'),
        ),
        const SizedBox(height: AppMetrics.spaceSm),
        Container(
          key: const Key('usage-widget-preview-frame'),
          padding: const EdgeInsets.all(AppMetrics.spaceMd),
          decoration: BoxDecoration(
            color: context.appColors.surfaceMuted,
            borderRadius: BorderRadius.circular(AppMetrics.radiusLg),
          ),
          child: _previewBody(context),
        ),
        if (current != null && error == null) ...[
          const SizedBox(height: AppMetrics.spaceSm),
          Wrap(
            spacing: AppMetrics.spaceSm,
            runSpacing: AppMetrics.spaceXs,
            children: [
              Text(
                '示例数据',
                key: const Key('usage-widget-preview-sample-label'),
                style: theme.textTheme.bodySmall?.copyWith(
                  color: context.appColors.primary,
                ),
              ),
              Text(
                '${current.sizeSource.label} '
                '${current.widthDp} × ${current.heightDp} dp',
                key: const Key('usage-widget-preview-size-label'),
                style: theme.textTheme.bodySmall,
              ),
            ],
          ),
        ],
        const SizedBox(height: AppMetrics.spaceXs),
        Text(
          '预览使用与桌面相同的排版计划；实际 Launcher 裁边可能有细微差异。',
          style: theme.textTheme.bodySmall?.copyWith(
            color: context.appColors.textSecondary,
          ),
        ),
      ],
    );
  }

  Widget _previewBody(BuildContext context) {
    if (loading) {
      return const SizedBox(
        height: 120,
        child: Center(
          child: LinearProgressIndicator(semanticsLabel: '正在生成使用统计预览'),
        ),
      );
    }
    if (error case final message?) {
      return SizedBox(
        height: 120,
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Text(
              message,
              key: const Key('usage-widget-preview-error'),
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.bodyMedium,
            ),
            const SizedBox(height: AppMetrics.spaceXs),
            TextButton(
              key: const Key('usage-widget-preview-retry'),
              onPressed: onRetry,
              child: const Text('重试预览'),
            ),
          ],
        ),
      );
    }
    final current = preview;
    if (current == null) {
      return const SizedBox(height: 120);
    }
    return UsageWidgetPreviewCanvas(preview: current);
  }
}

/// 直接显示原生渲染的 PNG；Flutter 不复制一套使用统计排版。
class UsageWidgetPreviewCanvas extends StatelessWidget {
  const UsageWidgetPreviewCanvas({super.key, required this.preview});

  final UsageWidgetPreview preview;

  @override
  Widget build(BuildContext context) {
    final ratio = preview.widthDp / preview.heightDp;
    return LayoutBuilder(
      builder: (context, constraints) {
        var width = constraints.maxWidth;
        var height = width / ratio;
        const maxHeight = 280.0;
        if (height > maxHeight) {
          height = maxHeight;
          width = height * ratio;
        }
        return Center(
          child: Semantics(
            container: true,
            image: true,
            label: _semanticsLabel(),
            child: ExcludeSemantics(
              child: SizedBox(
                key: const Key('usage-widget-preview-surface'),
                width: width,
                height: height,
                child: Image.memory(
                  preview.renderedPng,
                  fit: BoxFit.fill,
                  gaplessPlayback: true,
                  excludeFromSemantics: true,
                  filterQuality: FilterQuality.medium,
                ),
              ),
            ),
          ),
        );
      },
    );
  }

  String _semanticsLabel() => [
    '使用统计小组件预览',
    '示例数据',
    preview.sizeClass.label,
    '${preview.sizeSource.label} ${preview.widthDp} × ${preview.heightDp} dp',
    preview.theme.label,
  ].join('，');
}
