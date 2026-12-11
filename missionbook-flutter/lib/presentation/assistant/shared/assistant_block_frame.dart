import 'package:flutter/material.dart';

import '../../../core/theme/app_metrics.dart';

/// 图表、流程图与块级公式共用的外框；标题可省略。
class AssistantBlockFrame extends StatelessWidget {
  const AssistantBlockFrame({super.key, this.title, required this.child});

  final String? title;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(AppMetrics.spaceMd),
      decoration: BoxDecoration(
        color: colors.surfaceContainer,
        border: Border.all(color: colors.outlineVariant),
        borderRadius: BorderRadius.circular(AppMetrics.radiusSm),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (title case final value?) ...[
            Text(value, style: Theme.of(context).textTheme.titleSmall),
            const SizedBox(height: AppMetrics.spaceSm),
          ],
          child,
        ],
      ),
    );
  }
}
