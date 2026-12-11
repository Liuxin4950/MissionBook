import 'package:flutter/material.dart';
import '../../core/layout/ui_scale_scope.dart';
import '../../core/theme/app_metrics.dart';

/// 内容分区共用的白色表面；不承担加载或业务状态。
class AppSectionCard extends StatelessWidget {
  const AppSectionCard({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.symmetric(
      horizontal: AppMetrics.spaceXl,
      vertical: AppMetrics.spaceMd,
    ),
    this.paperBackground = false,
  });
  final Widget child;
  final EdgeInsetsGeometry padding;
  final bool paperBackground; // 仅引导和摘要区使用纸纹，正文表单保持白底。

  static const paperTexture = DecorationImage(
    image: ResizeImage(
      AssetImage('assets/illustrations/paper-leaf-background.png'),
      width: 1024,
    ),
    fit: BoxFit.cover,
    alignment: Alignment.centerRight,
    opacity: .2, // 浅纸纹上仍保持次级正文的对比度。
  );
  @override
  Widget build(BuildContext context) {
    // 卡片密度随界面比例缩放；没有作用域或中档时保持原内边距。
    final factor = UiScaleScope.factorOf(context);
    final scaledPadding = switch (padding) {
      final EdgeInsets value => EdgeInsets.fromLTRB(
        value.left * factor,
        value.top * factor,
        value.right * factor,
        value.bottom * factor,
      ),
      // 非 EdgeInsets 的几何值（如方向性内边距）保持原样。
      _ => padding,
    };
    return Material(
      color: Theme.of(context).colorScheme.surfaceContainerLow,
      borderRadius: BorderRadius.circular(AppMetrics.radiusXl),
      clipBehavior: Clip.antiAlias,
      child: Ink(
        // 纸纹是浅色专属材质，深色主题保持纯色卡片，避免浅色纹理发亮。
        decoration: BoxDecoration(
          image:
              paperBackground &&
                  Theme.of(context).brightness == Brightness.light
              ? paperTexture
              : null,
        ),
        child: Padding(padding: scaledPadding, child: child),
      ),
    );
  }
}
