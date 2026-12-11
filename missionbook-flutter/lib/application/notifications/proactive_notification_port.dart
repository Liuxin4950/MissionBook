import '../../domain/notifications/proactive_notification.dart';

/// 主动助手系统通知端口：平台实现只负责呈现与撤销，不含投递策略。
abstract interface class ProactiveNotificationPort {
  bool get supported;

  Future<void> show(ProactiveNotification notice);

  Future<void> cancel(String inboxId);
}

/// Web 或不支持系统通知的平台：如实上报不支持并全部 no-op。
class UnsupportedProactiveNotificationPort
    implements ProactiveNotificationPort {
  const UnsupportedProactiveNotificationPort();

  @override
  bool get supported => false;

  @override
  Future<void> show(ProactiveNotification notice) async {}

  @override
  Future<void> cancel(String inboxId) async {}
}