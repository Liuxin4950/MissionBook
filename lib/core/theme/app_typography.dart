import 'package:flutter/material.dart';

import 'colors.dart';

/// 全站字号按用途集中定义；页面选择文字角色，不自行设置字号或行高。
/// 角色样式只描述字形，颜色由 `textThemeFor` 按当前色板或调用处补充。
abstract final class AppTypography {
  // 品牌和执行计时是明确的展示场景，不用于普通标题或统计数字。
  static const brandTitle = TextStyle(
    fontSize: 34,
    height: 1.2,
    letterSpacing: -.8,
    fontWeight: FontWeight.w700,
  );
  static const brandTitleCompact = TextStyle(
    fontSize: 30,
    height: 1.2,
    letterSpacing: -.8,
    fontWeight: FontWeight.w700,
  );
  static const executionTimer = TextStyle(
    fontSize: 48,
    height: 56 / 48,
    fontWeight: FontWeight.w500,
  );
  static const pageTitle = TextStyle(
    fontSize: 20,
    height: 28 / 20,
    fontWeight: FontWeight.w600,
  );
  static const dialogTitle = TextStyle(
    fontSize: 16,
    height: 24 / 16,
    fontWeight: FontWeight.w600,
  );
  static const sectionTitle = TextStyle(
    fontSize: 14,
    height: 20 / 14,
    fontWeight: FontWeight.w600,
  );
  static const itemTitle = TextStyle(
    fontSize: 12,
    height: 16 / 12,
    fontWeight: FontWeight.w500,
  );
  static const readingBody = TextStyle(
    fontSize: 14,
    height: 20 / 14,
    fontWeight: FontWeight.w400,
  );
  static const metadata = TextStyle(
    fontSize: 12,
    height: 16 / 12,
    fontWeight: FontWeight.w400,
  );

  /// 密集周表的星期和日期；保留系统缩放，完整信息由日期入口提供。
  static const calendarLabel = TextStyle(
    fontSize: 11,
    height: 14 / 11,
    fontWeight: FontWeight.w500,
  );

  /// 取景变焦刻度盘由 Canvas 绘制文字，颜色在绘制时按选中状态给出。
  static const zoomTickSelected = TextStyle(
    fontSize: 13,
    fontWeight: FontWeight.w700,
  );
  static const zoomTick = TextStyle(fontSize: 11, fontWeight: FontWeight.w400);
  static const zoomValue = TextStyle(fontSize: 14, fontWeight: FontWeight.w700);

  // 操作文字继承按钮前景色，不在文字角色中固定品牌色。
  static const primaryAction = TextStyle(
    fontSize: 14,
    height: 20 / 14,
    fontWeight: FontWeight.w600,
  );
  static const secondaryAction = TextStyle(
    fontSize: 12,
    height: 16 / 12,
    fontWeight: FontWeight.w500,
  );

  /// 补齐 Material 所有文字档位，避免未指定的档位回落到系统的大字号。
  /// 正文阅读及输入用 bodyLarge；普通说明、日期和状态用 bodyMedium/Small。
  static TextTheme textThemeFor(AppColors colors) => TextTheme(
    displayLarge: executionTimer.copyWith(color: colors.textPrimary),
    displayMedium: executionTimer.copyWith(color: colors.textPrimary),
    displaySmall: executionTimer.copyWith(color: colors.textPrimary),
    headlineLarge: pageTitle.copyWith(color: colors.textPrimary),
    headlineMedium: pageTitle.copyWith(color: colors.textPrimary),
    headlineSmall: pageTitle.copyWith(color: colors.textPrimary),
    titleLarge: dialogTitle.copyWith(color: colors.textPrimary),
    titleMedium: sectionTitle.copyWith(color: colors.textPrimary),
    titleSmall: itemTitle.copyWith(color: colors.textPrimary),
    bodyLarge: readingBody.copyWith(color: colors.textPrimary),
    bodyMedium: metadata.copyWith(color: colors.textSecondary),
    bodySmall: metadata.copyWith(color: colors.textSecondary),
    labelLarge: primaryAction,
    labelMedium: secondaryAction,
    labelSmall: secondaryAction,
  );
}
