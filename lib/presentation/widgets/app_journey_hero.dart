import 'package:flutter/material.dart';

import '../../core/theme/colors.dart';
import '../../core/theme/app_metrics.dart';

const journeyArtwork = 'assets/illustrations/journey-garden-v2.png';

/// 目标引导使用品牌场景图，窄屏先看图再操作，宽屏图文并排。
class AppJourneyHero extends StatelessWidget {
  const AppJourneyHero({
    super.key,
    required this.title,
    required this.actions,
    this.subtitle = '让想做的事，有一条清晰的路。',
    this.illustrationKey,
  });
  final String title;
  final Widget actions;
  final String subtitle;
  final Key? illustrationKey;

  @override
  Widget build(BuildContext context) => ClipRRect(
    borderRadius: BorderRadius.circular(AppMetrics.radiusXxl),
    child: ColoredBox(
      color: context.appColors.card,
      child: LayoutBuilder(
        builder: (context, box) {
          final wide =
              box.maxWidth >= 680 * MediaQuery.textScalerOf(context).scale(1);
          final picture = Image.asset(
            journeyArtwork,
            key: illustrationKey,
            width: double.infinity,
            height: wide ? 280 : 170,
            fit: BoxFit.cover,
            alignment: Alignment.centerRight,
            cacheWidth: 1280,
            excludeFromSemantics: true,
          );
          final words = Padding(
            padding: EdgeInsets.all(
              wide ? AppMetrics.space3Xl : AppMetrics.spaceXl,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Image.asset(
                  'assets/illustrations/goal-waymarker.png',
                  key: const Key('goal-waymarker-artwork'),
                  width: 48,
                  height: 48,
                  cacheWidth: 144,
                  excludeFromSemantics: true,
                ),
                const SizedBox(height: AppMetrics.spaceMd),
                Text(title, style: Theme.of(context).textTheme.titleMedium),
                const SizedBox(height: AppMetrics.spaceSm),
                Text(subtitle, style: Theme.of(context).textTheme.bodyMedium),
                const SizedBox(height: AppMetrics.spaceXl),
                ConstrainedBox(
                  constraints: const BoxConstraints(
                    minHeight: AppMetrics.actionMinHeight,
                  ),
                  child: Align(alignment: Alignment.centerLeft, child: actions),
                ),
              ],
            ),
          );
          return wide
              ? Row(
                  children: [
                    Expanded(flex: 5, child: words),
                    Expanded(flex: 6, child: picture),
                  ],
                )
              : Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [picture, words],
                );
        },
      ),
    ),
  );
}
