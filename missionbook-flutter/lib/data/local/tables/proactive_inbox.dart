import 'package:drift/drift.dart';

import '../proactive_inbox_schema.dart';

/// 主动提示队列：只存结构化轻量字段（问题、快捷回复、草稿摘要），不存聊天正文。
/// 任务/目标删除与过期由 Store 的 expireFor* 维护，这里不建外键。
@DataClassName('ProactiveInboxRow')
@TableIndex.sql(proactiveInboxDedupeIndexSql)
@TableIndex.sql(proactiveInboxStatusIndexSql)
@TableIndex.sql(proactiveInboxMissionIndexSql)
@TableIndex.sql(proactiveInboxGoalIndexSql)
class ProactiveInbox extends Table {
  TextColumn get id => text()();
  TextColumn get kind => text()();
  TextColumn get missionId => text()();
  TextColumn get goalId => text().nullable()();
  IntColumn get analysisVersion => integer()();

  /// 同一提示只保留一行；终态记录不会被同键写入复活。
  TextColumn get dedupeKey => text()();
  TextColumn get status => text()();
  TextColumn get question => text().nullable()();
  TextColumn get quickRepliesJson => text().nullable()();
  TextColumn get draftPlanJson => text().nullable()();
  TextColumn get error => text().nullable()();
  IntColumn get attempts => integer().withDefault(const Constant(0))();

  /// 下一次可被 claim 的时刻；生成失败时顺延重试。
  IntColumn get availableAt => integer().withDefault(const Constant(0))();
  IntColumn get createdAt => integer()();
  IntColumn get updatedAt => integer()();
  IntColumn get expiresAt => integer().nullable()();
  IntColumn get consumedAt => integer().nullable()();

  @override
  Set<Column> get primaryKey => {id};

  @override
  List<String> get customConstraints => [
    "CHECK (kind IN ('review','recover','plan'))",
    "CHECK (status IN ('pending','generating','ready','seen','consumed','dismissed','failed','expired'))",
    'CHECK (attempts >= 0)',
  ];
}