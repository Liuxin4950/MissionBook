import 'package:flutter/widgets.dart';

import '../../core/layout/app_layout.dart';

/// 页面外壳的呈现宽度：并排右栏保留各页阅读/表单限宽，其余情况铺满工作区。
///
/// 由右栏宿主提供；没有右栏外壳的独立页面（测试、单独预览）不提供该作用域，
/// 继续使用页面自己的限宽。
class PageSurfaceScope extends InheritedWidget {
  const PageSurfaceScope({
    super.key,
    required this.fullWidth,
    required super.child,
  });

  /// 页面是否占据整个窗口或整个工作区（全屏子页、窄窗接管）。
  final bool fullWidth;

  static bool fullWidthOf(BuildContext context) =>
      context
          .dependOnInheritedWidgetOfExactType<PageSurfaceScope>()
          ?.fullWidth ??
      false;

  @override
  bool updateShouldNotify(PageSurfaceScope oldWidget) =>
      oldWidget.fullWidth != fullWidth;
}

/// 页面正文、顶栏与底栏共用的限宽解析。
///
/// `preferred` 为无穷大表示不设上限，直接铺满可用宽度；
/// 否则默认整窗子页与主导航页共用 `dashboardMaxWidth`，设置页可关闭该行为。
double pageContentMaxWidth(
  BuildContext context,
  double preferred, {
  bool useDashboardWidthWhenFullScreen = true,
}) {
  if (!preferred.isFinite) return preferred;
  return useDashboardWidthWhenFullScreen && PageSurfaceScope.fullWidthOf(context)
      ? AppLayout.dashboardMaxWidth
      : preferred;
}
