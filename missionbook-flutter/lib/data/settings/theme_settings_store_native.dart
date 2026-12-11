import 'dart:io';

import 'package:path_provider/path_provider.dart';

import '../../application/settings/theme_settings.dart';

ThemeSettings createThemeSettings({File? preferencesFile}) {
  Future<File> file() async =>
      preferencesFile ??
      File('${(await getApplicationSupportDirectory()).path}/page_theme.txt');
  return ThemeSettings(
    read: () async {
      final saved = await file();
      return await saved.exists() ? saved.readAsString() : null;
    },
    write: (value) async {
      final saved = await file();
      await saved.parent.create(recursive: true);
      final temporary = File('${saved.path}.tmp');
      await temporary.writeAsString(value, flush: true);
      await temporary.rename(saved.path);
    },
  );
}
