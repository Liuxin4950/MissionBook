/// 系统界面/桌面/权限与文件选择器等非用户应用；应用前台总量与排行统一排除。
///
/// Kotlin 侧 `UsagePackages.EXCLUDED` 保持同一集合；两端各自常量，Android 数据
/// 在写入、系统聚合和 Dart 历史读取三处都过滤，避免旧日志绕过。
const Set<String> excludedUsagePackages = {
  'com.android.systemui',
  'android',
  'com.android.intentresolver',
  'com.android.launcher3',
  'com.miui.home',
  'com.android.permissioncontroller',
  'com.google.android.permissioncontroller',
};
