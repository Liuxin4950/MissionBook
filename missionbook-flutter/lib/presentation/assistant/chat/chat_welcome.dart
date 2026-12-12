import 'package:flutter/material.dart';

import '../../../core/layout/app_layout.dart';
import '../../../core/theme/app_metrics.dart';

/// 空会话在可用空间内居中，小窗口与软键盘出现时仍可滚动。
class ChatWelcome extends StatelessWidget {
  const ChatWelcome({
    super.key,
    required this.leading,
    required this.title,
    this.detail,
    required this.actions,
  });

  final Widget leading;
  final String title;
  final String? detail;
  final List<Widget> actions;

  @override
  Widget build(BuildContext context) => Center(
    child: SingleChildScrollView(
      padding: EdgeInsets.symmetric(
        horizontal: AppLayout.assistantReadingPadding(context),
        vertical: AppMetrics.spaceLg,
      ),
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 580),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            leading,
            const SizedBox(height: AppMetrics.spaceMd),
            Text(
              title,
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.headlineSmall,
            ),
            if (detail != null) ...[
              const SizedBox(height: AppMetrics.spaceXs),
              Text(
                detail!,
                maxLines: 3,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.center,
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ],
            const SizedBox(height: AppMetrics.spaceLg),
            Wrap(
              alignment: WrapAlignment.center,
              crossAxisAlignment: WrapCrossAlignment.center,
              spacing: AppMetrics.spaceSm,
              runSpacing: AppMetrics.spaceSm,
              children: actions,
            ),
          ],
        ),
      ),
    ),
  );
}
