/// 主动提示队列的表名、索引名与索引 SQL 由迁移、Store 与备份共用，避免三处漂移。
/// 索引 SQL 带 `IF NOT EXISTS`，新建与增量迁移共用同一文本，可重复执行。
const proactiveInboxTableName = 'proactive_inbox';
const proactiveInboxDedupeIndex = 'proactive_inbox_dedupe';
const proactiveInboxStatusIndex = 'proactive_inbox_status_available';
const proactiveInboxMissionIndex = 'proactive_inbox_mission_version';
const proactiveInboxGoalIndex = 'proactive_inbox_goal';
const proactiveInboxDedupeIndexSql =
    'CREATE UNIQUE INDEX IF NOT EXISTS proactive_inbox_dedupe ON proactive_inbox(dedupe_key)';
const proactiveInboxStatusIndexSql =
    'CREATE INDEX IF NOT EXISTS proactive_inbox_status_available ON proactive_inbox(status, available_at)';
const proactiveInboxMissionIndexSql =
    'CREATE INDEX IF NOT EXISTS proactive_inbox_mission_version ON proactive_inbox(mission_id, analysis_version)';
const proactiveInboxGoalIndexSql =
    'CREATE INDEX IF NOT EXISTS proactive_inbox_goal ON proactive_inbox(goal_id)';
const proactiveInboxIndexSql = <String>[
  proactiveInboxDedupeIndexSql,
  proactiveInboxStatusIndexSql,
  proactiveInboxMissionIndexSql,
  proactiveInboxGoalIndexSql,
];
const proactiveInboxObjectNames = <String>{
  proactiveInboxDedupeIndex,
  proactiveInboxStatusIndex,
  proactiveInboxMissionIndex,
  proactiveInboxGoalIndex,
};