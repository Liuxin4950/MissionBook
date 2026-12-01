import 'package:flutter/services.dart';
import 'package:flutter_local_notifications/flutter_local_notifications.dart';

/// A capability that can be enabled from the Android first-run flow.
enum AndroidPermissionKind { notifications, exactAlarms, overlay, usage }

/// The permission facts needed by the onboarding and the full settings sheet.
///
/// Nullable values stay unknown when Android cannot report a capability. The
/// UI must not turn an unknown value into an enabled state.
class AndroidPermissionSnapshot {
  const AndroidPermissionSnapshot({
    this.notifications,
    this.executionNotifications,
    this.exactAlarms,
    this.overlayEnabled,
    this.usageEnabled,
    this.usageGranted,
    this.usagePaused,
  });

  final bool? notifications;
  final bool? executionNotifications;
  final bool? exactAlarms;
  final bool? overlayEnabled;
  final bool? usageEnabled;
  final bool? usageGranted;
  final bool? usagePaused;

  bool isReady(AndroidPermissionKind kind) => switch (kind) {
    AndroidPermissionKind.notifications =>
      notifications == true && executionNotifications == true,
    AndroidPermissionKind.exactAlarms => exactAlarms == true,
    AndroidPermissionKind.overlay => overlayEnabled == true,
    AndroidPermissionKind.usage =>
      usageEnabled == true && usageGranted == true && usagePaused == false,
  };
}

/// Boundary for Android permission reads and actions.
abstract interface class AndroidPermissionGateway {
  Future<AndroidPermissionSnapshot> read();

  Future<void> request(AndroidPermissionKind kind);

  Future<void> openSettings(AndroidPermissionKind kind);

  Future<void> configureUsage({bool? enabled, bool? paused});
}

AndroidPermissionGateway createAndroidPermissionGateway() =>
    MethodChannelAndroidPermissionGateway();

/// Reuses the existing MissionBook Android channels for both onboarding and
/// the later settings maintenance page.
class MethodChannelAndroidPermissionGateway
    implements AndroidPermissionGateway {
  MethodChannelAndroidPermissionGateway();

  static const _device = MethodChannel('mission_book/device');
  final _notifications = FlutterLocalNotificationsPlugin();

  @override
  Future<AndroidPermissionSnapshot> read() async {
    final values = await Future.wait<Object?>([
      _device.invokeMapMethod<String, Object?>('capabilities'),
      _device.invokeMethod<bool>('assistantOverlayEnabled'),
      _device.invokeMapMethod<String, Object?>('observationStatus'),
    ]);
    final capabilities = values[0] as Map<String, Object?>?;
    final usage = values[2] as Map<String, Object?>?;
    return AndroidPermissionSnapshot(
      notifications: capabilities?['notifications'] as bool?,
      executionNotifications: capabilities?['executionNotifications'] as bool?,
      exactAlarms: capabilities?['exactAlarms'] as bool?,
      overlayEnabled: values[1] as bool?,
      usageEnabled: usage?['enabled'] as bool?,
      usageGranted: usage?['granted'] as bool?,
      usagePaused: usage?['paused'] as bool?,
    );
  }

  @override
  Future<void> request(AndroidPermissionKind kind) async {
    switch (kind) {
      case AndroidPermissionKind.notifications:
        final snapshot = await read();
        if (snapshot.notifications == true &&
            snapshot.executionNotifications != true) {
          await openSettings(kind);
          return;
        }
        final android = _notifications
            .resolvePlatformSpecificImplementation<
              AndroidFlutterLocalNotificationsPlugin
            >();
        if (android == null) throw StateError('通知权限服务尚未初始化');
        await android.requestNotificationsPermission();
      case AndroidPermissionKind.exactAlarms:
        final android = _notifications
            .resolvePlatformSpecificImplementation<
              AndroidFlutterLocalNotificationsPlugin
            >();
        if (android == null) throw StateError('闹钟权限服务尚未初始化');
        await android.requestExactAlarmsPermission();
      case AndroidPermissionKind.overlay:
        await _device.invokeMethod<bool>('requestAssistantOverlay');
      case AndroidPermissionKind.usage:
        final snapshot = await read();
        await configureUsage(enabled: true, paused: false);
        if (snapshot.usageGranted != true) {
          await _device.invokeMethod<void>('requestUsageAccess');
        }
    }
  }

  @override
  Future<void> openSettings(AndroidPermissionKind kind) async {
    switch (kind) {
      case AndroidPermissionKind.notifications:
        await _device.invokeMethod<void>('notificationSettings');
      case AndroidPermissionKind.exactAlarms:
        await _device.invokeMethod<void>('exactAlarmSettings');
      case AndroidPermissionKind.overlay:
        await _device.invokeMethod<void>('overlaySettings');
      case AndroidPermissionKind.usage:
        await _device.invokeMethod<void>('requestUsageAccess');
    }
  }

  @override
  Future<void> configureUsage({bool? enabled, bool? paused}) async {
    final arguments = <String, Object?>{};
    if (enabled != null) arguments['enabled'] = enabled;
    if (paused != null) arguments['paused'] = paused;
    await _device.invokeMethod<void>('configureObservation', arguments);
  }
}
