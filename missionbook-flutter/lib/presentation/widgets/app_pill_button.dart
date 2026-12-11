import 'package:flutter/material.dart';

import '../../core/theme/app_metrics.dart';
import '../../core/theme/app_motion.dart';
import '../../core/theme/colors.dart';

/// 点击区域可以大于药丸。底色、悬停、按下和焦点描边都绘制在内容的同一个轮廓上。
class AppPillButton extends StatelessWidget {
  const AppPillButton({
    super.key,
    required this.onPressed,
    required this.child,
    this.background = Colors.transparent,
    this.foreground,
    this.highlightForeground,
    this.textStyle,
    this.hitPadding = EdgeInsets.zero,
    this.surfaceKey,
  });

  final VoidCallback? onPressed;
  final Widget child;
  final Color background;
  final Color? foreground;
  // 分段控件共用一个选中底色时，用图标和文字反馈鼠标交互。
  final Color? highlightForeground;
  final TextStyle? textStyle;
  final EdgeInsetsGeometry hitPadding;
  final Key? surfaceKey;

  @override
  Widget build(BuildContext context) {
    final palette = context.appColors;
    final highlight = highlightForeground;
    final foregroundStates = highlight == null
        ? null
        : WidgetStateProperty<Color>.fromMap({
            WidgetState.disabled: palette.onDisabled,
            WidgetState.pressed: palette.primary,
            WidgetState.hovered | WidgetState.focused: highlight,
            WidgetState.any: foreground ?? palette.textPrimary,
          });
    return TextButton(
      onPressed: onPressed,
      clipBehavior: Clip.none,
      style:
          TextButton.styleFrom(
            foregroundColor: foreground ?? palette.textPrimary,
            disabledForegroundColor: palette.onDisabled,
            minimumSize: const Size.square(AppMetrics.touchTargetMin),
            padding: hitPadding,
            visualDensity: VisualDensity.standard,
            shape: const StadiumBorder(),
            textStyle: textStyle,
            // TextButton 负责命中、焦点与键盘。状态反馈由下方内容层绘制。
            overlayColor: Colors.transparent,
            splashFactory: NoSplash.splashFactory,
          ).copyWith(
            foregroundColor: foregroundStates,
            iconColor: foregroundStates,
            foregroundBuilder: (context, states, content) {
              final focused = states.contains(WidgetState.focused);
              final alpha = states.contains(WidgetState.pressed)
                  ? .16
                  : focused || states.contains(WidgetState.hovered)
                  ? .09
                  : .0;
              return AnimatedContainer(
                key: surfaceKey,
                duration: AppMotion.resolve(context, AppMotion.quick),
                curve: AppMotion.curve,
                decoration: ShapeDecoration(
                  color: highlight == null
                      ? Color.alphaBlend(
                          palette.primary.withValues(alpha: alpha),
                          background,
                        )
                      : background,
                  shape: StadiumBorder(
                    side: BorderSide(
                      color: focused ? palette.primary : Colors.transparent,
                      strokeAlign: BorderSide.strokeAlignInside,
                    ),
                  ),
                ),
                child: content,
              );
            },
          ),
      child: child,
    );
  }
}
