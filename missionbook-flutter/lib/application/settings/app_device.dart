import 'dart:typed_data';
import 'local_profile.dart';
export 'local_profile.dart';

enum DevicePlatform { android, windows, web, other }

/// 系统能力只描述查询结果，不把权限获准等同于提醒服务已经接通。
class DeviceCapabilities {
  const DeviceCapabilities({
    required this.version,
    this.buildNumber,
    this.architecture,
    this.notifications,
    this.exactAlarms,
    required this.platform,
    this.executionNotifications,
    this.islandSupported,
    this.focusPermission,
    this.focusConfigured,
  });
  final String version;
  final int? buildNumber;
  final String? architecture;
  final bool? notifications;
  final bool? exactAlarms;
  final DevicePlatform platform;
  final bool? executionNotifications;
  final bool? islandSupported;
  final bool? focusPermission;
  final bool? focusConfigured;
}

abstract interface class AppDevice {
  Future<LocalProfile> readProfile();
  Future<void> saveProfile(LocalProfile profile);
  Future<DeviceCapabilities> capabilities();
  Future<void> openSettings({required bool exactAlarms});
  // null 表示用户取消；浏览器返回下载交接说明，不声称文件已经保存。
  Future<String?> saveBackup(Uint8List bytes, String fileName);
  // 文件型保存：原生接收已流式写好的临时 File；浏览器没有临时文件，调用即不支持。
  // 用 Object 承载是为了让共享接口在 Web 编译；实现方按 File 处理。
  Future<String?> saveBackupFile(Object file, String fileName);
}
