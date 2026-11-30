import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_local_notifications/flutter_local_notifications.dart';

import '../../core/theme/app_metrics.dart';
import '../../core/theme/colors.dart';
import '../widgets/app_section_card.dart';

/// 首次引导中的 Android 权限入口。系统授权只在用户点按对应动作后请求。
class AndroidPermissionSetupSheet extends StatefulWidget {
  const AndroidPermissionSetupSheet({super.key});

  @override
  State<AndroidPermissionSetupSheet> createState() =>
      _AndroidPermissionSetupSheetState();
}

class _AndroidPermissionSetupSheetState
    extends State<AndroidPermissionSetupSheet>
    with WidgetsBindingObserver {
  static const _device = MethodChannel('mission_book/device');
  final _notifications = FlutterLocalNotificationsPlugin();
  Map<String, Object?>? _capabilities;
  Map<String, Object?>? _usage;
  bool? _overlayEnabled;
  bool _busy = false;
  String? _error;
  int _readRevision = 0;
  Timer? _returnRefresh;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    unawaited(_refresh());
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed) return;
    unawaited(_refresh());
    _returnRefresh?.cancel();
    _returnRefresh = Timer(const Duration(milliseconds: 800), () {
      if (mounted) unawaited(_refresh());
    });
  }

  Future<void> _refresh() async {
    final revision = ++_readRevision;
    try {
      final values = await Future.wait<Object?>([
        _device.invokeMapMethod<String, Object?>('capabilities'),
        _device.invokeMethod<bool>('assistantOverlayEnabled'),
        _device.invokeMapMethod<String, Object?>('observationStatus'),
      ]);
      if (!mounted || revision != _readRevision) return;
      setState(() {
        _capabilities = values[0] as Map<String, Object?>?;
        _overlayEnabled = values[1] as bool?;
        _usage = values[2] as Map<String, Object?>?;
        _error = null;
      });
    } on PlatformException catch (error) {
      if (mounted && revision == _readRevision) {
        setState(() => _error = error.message ?? '无法读取权限状态');
      }
    } on MissingPluginException {
      if (mounted && revision == _readRevision) {
        setState(() => _error = '当前 Android 权限入口尚未就绪');
      }
    }
  }

  Future<void> _run(Future<void> Function() action) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await action();
    } on PlatformException catch (error) {
      if (mounted) setState(() => _error = error.message ?? '权限操作未完成');
    } on MissingPluginException {
      if (mounted) setState(() => _error = '当前权限操作不可用，请从系统设置中开启');
    } on StateError catch (error) {
      if (mounted) setState(() => _error = error.message);
    } finally {
      if (mounted) {
        setState(() => _busy = false);
        await _refresh();
      }
    }
  }

  Future<void> _requestNotifications() async {
    final android = _notifications
        .resolvePlatformSpecificImplementation<
          AndroidFlutterLocalNotificationsPlugin
        >();
    if (android == null) throw StateError('通知权限服务尚未初始化');
    await android.requestNotificationsPermission();
  }

  Future<void> _requestExactAlarms() async {
    final android = _notifications
        .resolvePlatformSpecificImplementation<
          AndroidFlutterLocalNotificationsPlugin
        >();
    if (android == null) throw StateError('闹钟权限服务尚未初始化');
    await android.requestExactAlarmsPermission();
  }

  Future<void> _toggleUsage() async {
    final enabled = _usage?['enabled'] == true;
    final granted = _usage?['granted'] == true;
    final paused = _usage?['paused'] == true;
    if (enabled && granted) {
      await _device.invokeMethod<void>('configureObservation', {
        'paused': !paused,
      });
      return;
    }
    if (!enabled) {
      await _device.invokeMethod<void>('configureObservation', {
        'enabled': true,
      });
    }
    if (!granted) await _device.invokeMethod<void>('requestUsageAccess');
  }

  String _notificationStatus() {
    if (_capabilities == null) return '正在读取';
    if (_capabilities!['notifications'] != true) return '尚未允许';
    if (_capabilities!['executionNotifications'] == false) {
      return '任务通知频道已关闭';
    }
    return '已允许';
  }

  String _usageStatus() {
    final usage = _usage;
    if (usage == null) return '正在读取';
    if (usage['enabled'] != true) return '未开启';
    if (usage['granted'] != true) return '等待系统授权';
    if (usage['paused'] == true) return '已暂停';
    if (usage['running'] != true) return '当前未运行';
    final app = usage['app'] as String?;
    final seconds = usage['seconds'] as int?;
    if (app == null || seconds == null) return '正在等待前台应用';
    final hours = seconds ~/ 3600;
    final minutes = seconds % 3600 ~/ 60;
    final duration = hours > 0 ? '$hours 小时 $minutes 分钟' : '$minutes 分钟';
    return '正在使用$app，约 $duration';
  }

  String _usageAction() {
    final usage = _usage;
    if (usage == null || usage['enabled'] != true) return '开启并授权';
    if (usage['granted'] != true) return '继续授权';
    return usage['paused'] == true ? '恢复读取' : '暂停读取';
  }

  @override
  Widget build(BuildContext context) {
    final notificationsReady =
        _capabilities?['notifications'] == true &&
        _capabilities?['executionNotifications'] != false;
    final exactAlarmsReady = _capabilities?['exactAlarms'] == true;
    final usageEnabled = _usage?['enabled'] == true;
    return Material(
      color: AppColors.background,
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxHeight: MediaQuery.sizeOf(context).height * 0.82,
        ),
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(
            AppMetrics.spaceLg,
            AppMetrics.spaceSm,
            AppMetrics.spaceLg,
            AppMetrics.spaceXl,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('系统权限', style: Theme.of(context).textTheme.titleLarge),
              const SizedBox(height: AppMetrics.spaceXs),
              Text(
                '按需开启。通知和悬浮球可单独使用，应用感知只读取当前前台应用名称和估算时长。',
                style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                  color: AppColors.textSecondary,
                ),
              ),
              const SizedBox(height: AppMetrics.spaceMd),
              _PermissionItem(
                icon: Icons.notifications_outlined,
                title: '任务通知',
                status: _notificationStatus(),
                actions: [
                  TextButton(
                    onPressed: _busy || notificationsReady
                        ? null
                        : () => _run(_requestNotifications),
                    child: const Text('授权'),
                  ),
                  TextButton(
                    onPressed: _busy
                        ? null
                        : () => _run(
                            () => _device.invokeMethod<void>(
                              'notificationSettings',
                            ),
                          ),
                    child: const Text('设置'),
                  ),
                ],
              ),
              const SizedBox(height: AppMetrics.spaceSm),
              _PermissionItem(
                icon: Icons.alarm_outlined,
                title: '准时提醒',
                status: _capabilities == null
                    ? '正在读取'
                    : exactAlarmsReady
                    ? '已允许'
                    : '可能延迟',
                actions: [
                  TextButton(
                    onPressed: _busy || exactAlarmsReady
                        ? null
                        : () => _run(_requestExactAlarms),
                    child: const Text('开启'),
                  ),
                ],
              ),
              const SizedBox(height: AppMetrics.spaceSm),
              _PermissionItem(
                icon: Icons.bubble_chart_outlined,
                title: '悬浮助手',
                status: _overlayEnabled == null
                    ? '正在读取'
                    : _overlayEnabled!
                    ? '已开启'
                    : '未开启',
                actions: [
                  TextButton(
                    onPressed: _busy || _overlayEnabled == true
                        ? null
                        : () => _run(() async {
                            await _device.invokeMethod<bool>(
                              'toggleAssistantOverlay',
                            );
                          }),
                    child: const Text('开启'),
                  ),
                ],
              ),
              const SizedBox(height: AppMetrics.spaceSm),
              _PermissionItem(
                icon: Icons.query_stats_outlined,
                title: '应用感知',
                status: _usageStatus(),
                actions: [
                  TextButton(
                    onPressed: _busy ? null : () => _run(_toggleUsage),
                    child: Text(_usageAction()),
                  ),
                  if (usageEnabled)
                    TextButton(
                      onPressed: _busy
                          ? null
                          : () => _run(
                              () => _device.invokeMethod<void>(
                                'configureObservation',
                                {'enabled': false},
                              ),
                            ),
                      child: const Text('关闭'),
                    ),
                ],
              ),
              if (_error case final error?) ...[
                const SizedBox(height: AppMetrics.spaceSm),
                Semantics(
                  liveRegion: true,
                  child: Text(
                    error,
                    style: TextStyle(
                      color: Theme.of(context).colorScheme.error,
                    ),
                  ),
                ),
              ],
              if (_busy) ...[
                const SizedBox(height: AppMetrics.spaceSm),
                const LinearProgressIndicator(),
              ],
              const SizedBox(height: AppMetrics.spaceSm),
              Align(
                alignment: Alignment.centerRight,
                child: TextButton.icon(
                  onPressed: _busy ? null : _refresh,
                  icon: const Icon(Icons.refresh_rounded),
                  label: const Text('重新读取'),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  @override
  void dispose() {
    _returnRefresh?.cancel();
    _readRevision++;
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }
}

class _PermissionItem extends StatelessWidget {
  const _PermissionItem({
    required this.icon,
    required this.title,
    required this.status,
    required this.actions,
  });

  final IconData icon;
  final String title;
  final String status;
  final List<Widget> actions;

  @override
  Widget build(BuildContext context) => AppSectionCard(
    padding: const EdgeInsets.symmetric(
      horizontal: AppMetrics.spaceMd,
      vertical: AppMetrics.spaceSm,
    ),
    child: Row(
      children: [
        Icon(icon, color: AppColors.primary),
        const SizedBox(width: AppMetrics.spaceSm),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(title, style: Theme.of(context).textTheme.titleSmall),
              Text(
                status,
                style: Theme.of(
                  context,
                ).textTheme.bodySmall?.copyWith(color: AppColors.textSecondary),
              ),
            ],
          ),
        ),
        Wrap(spacing: 0, children: actions),
      ],
    ),
  );
}
