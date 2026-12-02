import 'package:flutter/foundation.dart';

/// 本机外观选择：跟随系统或固定浅色/深色。
enum ThemePreference { system, light, dark }

/// 本机外观偏好；保存成功后才切换到新选择，读取失败保持跟随系统。
class ThemeSettings extends ChangeNotifier {
  ThemeSettings({required this.read, required this.write});

  final Future<String?> Function() read;
  final Future<void> Function(String) write;
  ThemePreference preference = ThemePreference.system;
  bool saving = false;
  String? error;
  bool _disposed = false;
  int _generation = 0;

  Future<void> load() async {
    final generation = ++_generation;
    try {
      final value = await read();
      if (_disposed || generation != _generation) return;
      final saved = value?.trim().toLowerCase();
      preference = ThemePreference.values.firstWhere(
        (item) => item.name == saved,
        orElse: () => ThemePreference.system,
      );
      error = null;
    } catch (exception, stack) {
      debugPrint('读取外观偏好失败：$exception\n$stack');
      if (_disposed || generation != _generation) return;
      error = '无法读取外观设置，当前跟随系统';
    }
    notifyListeners();
  }

  Future<void> select(ThemePreference value) async {
    if (saving || preference == value) return;
    _generation++;
    saving = true;
    error = null;
    notifyListeners();
    try {
      await write(value.name);
      if (_disposed) return;
      preference = value;
    } catch (exception, stack) {
      debugPrint('保存外观偏好失败：$exception\n$stack');
      if (_disposed) return;
      error = '外观设置未保存，请重试';
    } finally {
      if (!_disposed) {
        saving = false;
        notifyListeners();
      }
    }
  }

  @override
  void dispose() {
    _disposed = true;
    super.dispose();
  }
}
