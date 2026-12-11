import 'dart:async';

import 'package:flutter/material.dart';

import '../data/settings/theme_settings_store.dart';
import '../presentation/assistant/desktop/windows_assistant_overlay.dart';

/// Windows 悬浮小窗的装配入口：读取本机外观偏好后再启动独立界面。
/// 与主工作区共用 page_theme.txt；未保存时跟随系统。
void runWindowsAssistantOverlay() {
  WidgetsFlutterBinding.ensureInitialized();
  debugPrint('Windows overlay isolate started');
  final themeSettings = createThemeSettings();
  unawaited(themeSettings.load());
  runApp(WindowsAssistantOverlayApp(themeSettings: themeSettings));
}
