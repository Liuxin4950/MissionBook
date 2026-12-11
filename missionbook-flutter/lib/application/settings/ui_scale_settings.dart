import 'package:flutter/foundation.dart';

/// 界面比例三档：同时缩放文字、页面边距和关键组件密度。
enum UiScalePreference {
  small(.9),
  medium(1),
  high(1.1);

  const UiScalePreference(this.factor);

  /// 相对默认尺寸的缩放系数；中档必须保持现有视觉不变。
  final double factor;

  /// 读取保存值；旧版、空值和未知值都回退默认中档。
  static UiScalePreference parse(String? value) {
    final saved = value?.trim().toLowerCase();
    return values.firstWhere(
      (item) => item.name == saved,
      orElse: () => UiScalePreference.medium,
    );
  }
}

/// 本机界面比例偏好；保存成功后才切换，读取失败保持默认中档。
class UiScaleSettings extends ChangeNotifier {
  UiScaleSettings({required this.read, required this.write});

  final Future<String?> Function() read;
  final Future<void> Function(String) write;
  UiScalePreference preference = UiScalePreference.medium;
  bool saving = false;
  String? error;
  bool _disposed = false;
  int _generation = 0;

  /// 当前生效的比例系数，布局和文字缩放统一从这里读取。
  double get factor => preference.factor;

  Future<void> load() async {
    final generation = ++_generation;
    try {
      final value = await read();
      if (_disposed || generation != _generation) return;
      preference = UiScalePreference.parse(value);
      error = null;
    } catch (exception, stack) {
      debugPrint('读取界面比例失败：$exception\n$stack');
      if (_disposed || generation != _generation) return;
      error = '无法读取界面比例设置，当前使用默认比例';
    }
    notifyListeners();
  }

  Future<void> select(UiScalePreference value) async {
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
      debugPrint('保存界面比例失败：$exception\n$stack');
      if (_disposed) return;
      error = '界面比例设置未保存，请重试';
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
