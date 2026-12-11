package chat.liuxin.mission_book

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build

/**
 * 系统日聚合的只读核对入口：只返回按天包级总量与亮屏合计，不含事件流。
 * 目标 HyperOS 的 INTERVAL_DAILY 跨本地午夜，当前页面/组件不启用它。
 */
internal object UsageSystemAggregate {
    fun query(context: Context, start: Long, end: Long): Map<String, Any?> {
        if (!AssistantUsageMonitorService.usageAllowed(context)) {
            return mapOf("ok" to false, "reason" to "permission_missing")
        }
        if (end <= start || end - start > 32L * 24L * 60L * 60L * 1000L) {
            return mapOf("ok" to false, "reason" to "invalid_range")
        }
        val manager = context.getSystemService(UsageStatsManager::class.java)
            ?: return mapOf("ok" to false, "reason" to "internal")
        val labels = HashMap<String, String>()
        val apps = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end)
            ?.asSequence()
            ?.filter { !UsagePackages.isExcluded(it.packageName) }
            ?.filter { it.totalTimeInForeground > 0 }
            ?.groupBy { it.packageName }
            ?.map { (pkg, values) ->
                val label = labels.getOrPut(pkg) {
                    runCatching {
                        context.packageManager.getApplicationInfo(pkg, 0)
                            .loadLabel(context.packageManager).toString().trim().take(80)
                    }.getOrNull()?.ifEmpty { null } ?: pkg
                }
                mapOf(
                    "package" to pkg,
                    "label" to label,
                    "foregroundMs" to values.sumOf { it.totalTimeInForeground },
                    "lastUsedAt" to values.maxOf { it.lastTimeUsed },
                )
            }
            ?.toList()
            ?: emptyList()
        val screenOnMs = if (Build.VERSION.SDK_INT >= 28) {
            runCatching {
                manager.queryEventStats(UsageStatsManager.INTERVAL_DAILY, start, end)
                    ?.filter { it.eventType == UsageEvents.Event.SCREEN_INTERACTIVE }
                    ?.sumOf { it.totalTime }
            }.getOrNull()
        } else null
        return mapOf(
            "ok" to true,
            "apps" to apps,
            "screenOnMs" to screenOnMs,
            "selfPackage" to context.packageName,
        )
    }
}
