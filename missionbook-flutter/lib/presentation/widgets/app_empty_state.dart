import '../../core/theme/app_metrics.dart';
import 'package:flutter/material.dart';

import 'app_illustration.dart';

/// 空态共用插画尺寸、文字层级与间距；各页提供自己的真实说明和操作。
class AppEmptyState extends StatelessWidget {
  const AppEmptyState({
    super.key,
    required this.title,
    this.asset,
    this.illustrationKey,
    this.details,
    this.actions,
    this.illustrationGap = AppMetrics.spaceLg,
    this.horizontalWhenWide = false,
  });

  final String title;
  final String? asset;
  final Key? illustrationKey;
  final Widget? details;
  final Widget? actions;

  /// 插画与说明之间的距离；空卡需要紧凑时可单独收短。
  final double illustrationGap;
  final bool horizontalWhenWide;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final wide =
          horizontalWhenWide &&
          box.maxWidth >= 640 * MediaQuery.textScalerOf(context).scale(1);
      final words = Column(
        crossAxisAlignment: wide
            ? CrossAxisAlignment.start
            : CrossAxisAlignment.center,
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            title,
            style: Theme.of(context).textTheme.titleMedium,
            textAlign: wide ? TextAlign.start : TextAlign.center,
          ),
          if (details != null) ...[
            const SizedBox(height: AppMetrics.spaceMd),
            DefaultTextStyle.merge(
              textAlign: wide ? TextAlign.start : TextAlign.center,
              style: Theme.of(context).textTheme.bodyMedium,
              child: details!,
            ),
          ],
          if (actions != null) ...[
            const SizedBox(height: AppMetrics.spaceLg),
            actions!,
          ],
        ],
      );
      final picture = asset == null
          ? null
          : AppIllustration(
              key: illustrationKey,
              asset: asset!,
              width: wide ? 240 : 192,
              height: wide ? 160 : 128,
            );
      return Padding(
        padding: const EdgeInsets.symmetric(vertical: AppMetrics.spaceXxl),
        child: wide
            ? Row(
                children: [
                  if (picture != null) ...[
                    picture,
                    const SizedBox(width: AppMetrics.space3Xl),
                  ],
                  Expanded(child: words),
                ],
              )
            : Center(
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 420),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      if (picture != null) ...[
                        picture,
                        SizedBox(height: illustrationGap),
                      ],
                      words,
                    ],
                  ),
                ),
              ),
      );
    },
  );
}
