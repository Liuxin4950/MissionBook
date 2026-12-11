import 'package:flutter/material.dart';

import '../../core/layout/app_layout.dart';

/// 设置页主操作在窄窗口占满一行，在较宽内容区靠右显示为紧凑按钮。
class AppSettingsFooterAction extends StatelessWidget {
  const AppSettingsFooterAction({super.key, required this.child});

  /// 需要响应窗口宽度调整的主操作控件。
  final Widget child;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) {
      final fullWidth = constraints.maxWidth < AppLayout.mediumBreakpoint;
      return Align(
        heightFactor: 1,
        alignment: fullWidth ? Alignment.center : Alignment.centerRight,
        child: SizedBox(
          width: fullWidth ? constraints.maxWidth : 240,
          child: child,
        ),
      );
    },
  );
}
