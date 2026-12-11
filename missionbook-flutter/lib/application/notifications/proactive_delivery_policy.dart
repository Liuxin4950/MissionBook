import 'proactive_preferences.dart';
import '../../domain/entities/proactive_inbox.dart';
import '../assistant/proactive_inbox_store.dart';

enum ProactiveDeliveryDecision { inAppOnly, systemNotification, suppressed }

/// 决定主动待办只进应用内、发系统通知还是暂缓；不写业务事实。
class ProactiveDeliveryPolicy {
  ProactiveDeliveryPolicy({
    required this.preferences,
    required this.inbox,
    required this.now,
  });

  final ProactivePreferencesStore preferences;
  final ProactiveInboxStore inbox;
  final DateTime Function() now;

  int? _lastDeliveredAt;
  final List<int> _deliveredAt = [];
  final Set<String> _deliveredIds = {};

  Future<ProactiveDeliveryDecision> decide(
    ProactiveInboxItem item, {
    required bool appForeground,
  }) async {
    final value = preferences.value;
    final at = now();
    if (!value.systemNotificationsEnabled || _quietAt(at, value)) {
      return ProactiveDeliveryDecision.inAppOnly;
    }
    if (await _ignoredStreak(item)) {
      return ProactiveDeliveryDecision.inAppOnly;
    }
    if (_coolingDown(at, value)) {
      return ProactiveDeliveryDecision.suppressed;
    }
    _pruneDelivered(at);
    if (_limitReached(at, value)) {
      return ProactiveDeliveryDecision.suppressed;
    }
    if (appForeground) return ProactiveDeliveryDecision.inAppOnly;
    return ProactiveDeliveryDecision.systemNotification;
  }

  /// 系统通知已成功展示后记账；同一待办重复确认不重复累计。
  Future<void> confirmDelivered(ProactiveInboxItem item) async {
    if (!_deliveredIds.add(item.id)) return;
    final at = now();
    final milliseconds = at.millisecondsSinceEpoch;
    _lastDeliveredAt = milliseconds;
    _deliveredAt.add(milliseconds);
    _pruneDelivered(at);
  }

  bool _quietAt(DateTime at, ProactivePreferences value) {
    final start = value.quietStartHour;
    final end = value.quietEndHour;
    if (start == end) return false;
    if (start < end) return at.hour >= start && at.hour < end;
    // 安静时段跨午夜，例如 23–7。
    return at.hour >= start || at.hour < end;
  }

  Future<bool> _ignoredStreak(ProactiveInboxItem item) async {
    final related = await inbox.list(
      statuses: const {
        ProactiveInboxStatus.dismissed,
        ProactiveInboxStatus.consumed,
      },
    );
    final recent = related
        .where(
          (candidate) =>
              candidate.missionId == item.missionId ||
              (item.goalId != null && candidate.goalId == item.goalId),
        )
        .toList()
      ..sort((a, b) => b.updatedAt.compareTo(a.updatedAt));
    if (recent.length < 3) return false;
    // 最新的三条全部被忽略才降频；中间有一次 consumed 即恢复系统通知。
    return recent
        .take(3)
        .every((candidate) => candidate.status == ProactiveInboxStatus.dismissed);
  }

  bool _coolingDown(DateTime at, ProactivePreferences value) {
    if (value.cooldownMinutes <= 0 || _lastDeliveredAt == null) return false;
    final elapsed = at.millisecondsSinceEpoch - _lastDeliveredAt!;
    return elapsed < value.cooldownMinutes * Duration.millisecondsPerMinute;
  }

  bool _limitReached(DateTime at, ProactivePreferences value) {
    final hourly = _deliveredAt.where((timestamp) {
      final delivered = DateTime.fromMillisecondsSinceEpoch(timestamp);
      return at.difference(delivered) < const Duration(hours: 1);
    }).length;
    if (value.hourlyLimit > 0 && hourly >= value.hourlyLimit) return true;
    final today = _localDay(at);
    final daily = _deliveredAt.where((timestamp) {
      return _localDay(DateTime.fromMillisecondsSinceEpoch(timestamp)) == today;
    }).length;
    return value.dailyLimit > 0 && daily >= value.dailyLimit;
  }

  void _pruneDelivered(DateTime at) {
    final cutoff = at.subtract(const Duration(hours: 24)).millisecondsSinceEpoch;
    _deliveredAt.removeWhere((timestamp) => timestamp < cutoff);
  }

  String _localDay(DateTime value) => '${value.year}-${value.month}-${value.day}';
}