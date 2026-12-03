import 'package:mission_book/application/usage/app_usage_service.dart';
import 'package:mission_book/data/usage/unsupported_app_usage_repository.dart';
import 'package:mission_book/domain/entities/app_usage.dart';

/// 可控的使用记录替身：只覆盖今天页/使用页会调用的状态与查询入口。
class FakeUsageService extends AppUsageService {
  FakeUsageService({
    this.supported = true,
    this.enabled = true,
    this.granted = true,
    this.paused = false,
    this.failing = false,
    this.empty = false,
  }) : super(const UnsupportedAppUsageRepository());

  @override
  final bool supported;
  bool enabled;
  bool granted;
  bool paused;
  bool failing;
  bool empty;

  final queries =
      <
        ({
          String range,
          String? start,
          String? end,
          String groupBy,
          String? packageName,
          int limit,
        })
      >[];

  @override
  Future<Map<String, Object?>> status() async => {
    'enabled': enabled,
    'granted': granted,
    'paused': paused,
    'running': true,
    'selfPackage': 'chat.liuxin.mission_book',
  };

  @override
  Future<AppUsageResult> query({
    String range = 'today',
    String? start,
    String? end,
    String groupBy = 'app',
    String? packageName,
    int limit = 10,
  }) async {
    queries.add((
      range: range,
      start: start,
      end: end,
      groupBy: groupBy,
      packageName: packageName,
      limit: limit,
    ));
    if (failing) {
      throw const AppUsageException('internal', '读取失败，请稍后重试');
    }
    final from = DateTime(2026, 12, 2);
    return AppUsageResult(
      groupBy: groupBy,
      start: from,
      end: from.add(const Duration(days: 1)),
      totalSeconds: empty ? 0 : 3600,
      screenOnSeconds: empty ? 0 : 5400,
      screenOffSeconds: empty ? null : 1800,
      elapsedSeconds: empty ? 0 : 7200,
      screenCoverage: empty
          ? AppUsageScreenCoverage.missing
          : AppUsageScreenCoverage.full,
      screenOnByHour: List<int>.generate(24, (hour) => empty ? 0 : 1800),
      items: [
        for (var hour = 0; hour < 24; hour++)
          AppUsageItem(
            key: '$hour',
            label: '${hour.toString().padLeft(2, '0')}:00',
            seconds: !empty && hour == 17 ? 3600 : 0,
            hour: hour,
          ),
      ],
      hasData: !empty,
    );
  }
}
