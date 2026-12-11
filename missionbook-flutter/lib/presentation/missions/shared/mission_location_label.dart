import 'package:flutter/material.dart';

import '../../../core/theme/app_metrics.dart';

/// A compact location preview with a full label for assistive technology.
class MissionLocationLabel extends StatelessWidget {
  const MissionLocationLabel({
    super.key,
    required this.location,
    this.leadingText,
    this.style,
    this.iconSize = AppMetrics.iconSm,
    this.iconColor,
  });

  final String location;
  final String? leadingText;
  final TextStyle? style;
  final double iconSize;
  final Color? iconColor;

  @override
  Widget build(BuildContext context) => Text.rich(
    TextSpan(
      children: [
        if (leadingText case final text?) TextSpan(text: text),
        WidgetSpan(
          alignment: PlaceholderAlignment.middle,
          child: Padding(
            padding: EdgeInsetsDirectional.only(
              start: leadingText == null ? 0 : AppMetrics.spaceSm,
              end: AppMetrics.spaceXs,
            ),
            child: Icon(
              Icons.place_outlined,
              size: iconSize,
              color:
                  iconColor ??
                  style?.color ??
                  DefaultTextStyle.of(context).style.color,
            ),
          ),
        ),
        TextSpan(text: location),
      ],
    ),
    semanticsLabel: [?leadingText, '地点：$location'].join('，'),
    style: style,
    maxLines: 1,
    overflow: TextOverflow.ellipsis,
  );
}
