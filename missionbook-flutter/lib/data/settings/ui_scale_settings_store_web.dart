import 'package:web/web.dart' as web;

import '../../application/settings/ui_scale_settings.dart';

UiScaleSettings createUiScaleSettings() => UiScaleSettings(
  read: () async =>
      web.window.localStorage.getItem('mission_book.page_ui_scale'),
  write: (value) async =>
      web.window.localStorage.setItem('mission_book.page_ui_scale', value),
);
