import 'package:web/web.dart' as web;

import '../../application/settings/theme_settings.dart';

ThemeSettings createThemeSettings() => ThemeSettings(
  read: () async => web.window.localStorage.getItem('mission_book.page_theme'),
  write: (value) async =>
      web.window.localStorage.setItem('mission_book.page_theme', value),
);
