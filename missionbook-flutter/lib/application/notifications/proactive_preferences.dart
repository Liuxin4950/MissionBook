/// 主动助手提醒的本机偏好；只控制提示渠道与频率，不影响任务事实。
class ProactivePreferences {
  const ProactivePreferences({
    this.systemNotificationsEnabled = true,
    this.quietStartHour = 23,
    this.quietEndHour = 7,
    this.cooldownMinutes = 30,
    this.hourlyLimit = 2,
    this.dailyLimit = 6,
  });

  final bool systemNotificationsEnabled;
  final int quietStartHour;
  final int quietEndHour;
  final int cooldownMinutes;
  final int hourlyLimit;
  final int dailyLimit;

  ProactivePreferences copyWith({
    bool? systemNotificationsEnabled,
    int? quietStartHour,
    int? quietEndHour,
    int? cooldownMinutes,
    int? hourlyLimit,
    int? dailyLimit,
  }) => ProactivePreferences(
    systemNotificationsEnabled:
        systemNotificationsEnabled ?? this.systemNotificationsEnabled,
    quietStartHour: quietStartHour ?? this.quietStartHour,
    quietEndHour: quietEndHour ?? this.quietEndHour,
    cooldownMinutes: cooldownMinutes ?? this.cooldownMinutes,
    hourlyLimit: hourlyLimit ?? this.hourlyLimit,
    dailyLimit: dailyLimit ?? this.dailyLimit,
  );

  Map<String, Object?> toJson() => {
    'systemNotificationsEnabled': systemNotificationsEnabled,
    'quietStartHour': quietStartHour,
    'quietEndHour': quietEndHour,
    'cooldownMinutes': cooldownMinutes,
    'hourlyLimit': hourlyLimit,
    'dailyLimit': dailyLimit,
  };

  static ProactivePreferences fromJson(Map<String, Object?> json) {
    const fallback = ProactivePreferences();
    return ProactivePreferences(
      systemNotificationsEnabled:
          json['systemNotificationsEnabled'] is bool
          ? json['systemNotificationsEnabled'] as bool
          : fallback.systemNotificationsEnabled,
      quietStartHour: _int(
        json['quietStartHour'],
        0,
        23,
        fallback.quietStartHour,
      ),
      quietEndHour: _int(json['quietEndHour'], 0, 23, fallback.quietEndHour),
      cooldownMinutes: _int(
        json['cooldownMinutes'],
        0,
        1440,
        fallback.cooldownMinutes,
      ),
      hourlyLimit: _int(json['hourlyLimit'], 0, 100, fallback.hourlyLimit),
      dailyLimit: _int(json['dailyLimit'], 0, 1000, fallback.dailyLimit),
    );
  }

  static int _int(Object? value, int min, int max, int fallback) =>
      value is int && value >= min && value <= max ? value : fallback;

  void validate() {
    if (quietStartHour < 0 ||
        quietStartHour > 23 ||
        quietEndHour < 0 ||
        quietEndHour > 23) {
      throw ArgumentError('安静时段必须是 0–23 之间的整点');
    }
    if (cooldownMinutes < 0 ||
        cooldownMinutes > 1440 ||
        hourlyLimit < 0 ||
        hourlyLimit > 100 ||
        dailyLimit < 0 ||
        dailyLimit > 1000) {
      throw ArgumentError('主动提醒频率设置超出允许范围');
    }
  }
}

/// 应用层端口：设置页与策略只依赖该接口，JSON 文件实现放在 data 层。
abstract class ProactivePreferencesStore {
  ProactivePreferences get value;
  Stream<void> get changes;
  Future<void> load();
  Future<void> save(ProactivePreferences value);
}