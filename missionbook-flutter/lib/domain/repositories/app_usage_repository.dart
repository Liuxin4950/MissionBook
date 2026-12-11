import '../entities/app_usage.dart';

/// 本机应用使用日志的只读聚合入口；原始明细不进入业务数据库。
abstract interface class AppUsageRepository {
  bool get supported;

  Future<AppUsageResult> query(AppUsageQuery query);

  Future<void> clear();
}
