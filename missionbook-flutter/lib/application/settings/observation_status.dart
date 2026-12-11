import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// 应用感知状态的进程内单一副本：原生推送与设置页读取共用。
class ObservationController extends ChangeNotifier {
  ObservationController._();

  static final ObservationController instance = ObservationController._();
  static const _device = MethodChannel('mission_book/device');

  Map<String, Object?> _status = const {};
  Map<String, Object?> get status => _status;

  void update(Map<String, Object?> value) {
    if (mapEquals(_status, value)) return;
    _status = Map.unmodifiable(value);
    notifyListeners();
  }

  Future<void> refresh() async {
    try {
      final value = await _device.invokeMapMethod<String, Object?>(
        'observationStatus',
      );
      if (value != null) update(value);
    } catch (_) {
      // 非 Android 宿主、测试替身或损坏响应都保留最近成功状态。
    }
  }
}
