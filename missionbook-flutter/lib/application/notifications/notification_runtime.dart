import 'dart:async';

/// 通知插件初始化/重试的最长等待。
///
/// 平台通道可能永不返回（插件挂起、通道无响应）；恢复与退出都等待这些
/// Future，必须限时，否则用户只能强杀进程。
const Duration notificationRuntimeTimeout = Duration(seconds: 3);

/// 把不可信的平台 Future 变成限时且不抛错的等待：超时记为失败后继续。
///
/// 返回的 Future 只等最多 [timeout]，原 Future 不完成也不会继续阻塞调用方。
Future<void>? boundNotificationRuntime(
  Future<void>? future, {
  required String name,
  required void Function(String name, Object error, StackTrace stack) onError,
  Duration timeout = notificationRuntimeTimeout,
}) {
  if (future == null) return null;
  return () async {
    try {
      await future.timeout(timeout);
    } catch (error, stack) {
      onError(name, error, stack);
    }
  }();
}