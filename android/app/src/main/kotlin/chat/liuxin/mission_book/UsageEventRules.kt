package chat.liuxin.mission_book

import kotlin.math.max
import kotlin.math.min

/**
 * 使用事件回填的纯规则，便于 JVM 回归而不依赖 UsageStatsManager。
 *
 * 公开事件只有 SCREEN_INTERACTIVE/NON_INTERACTIVE；OEM 的 SCREEN_ON/OFF 在系统层
 * 映射到这两类，代码不引用不存在的常量。
 */
internal object UsageEventRules {
    /** 回填起点：不得早于清除、暂停或已有记录末尾。 */
    fun backfillBegin(
        end: Long,
        windowStart: Long,
        clearedAt: Long,
        pausedAt: Long,
        resumedAt: Long,
        latestEnd: Long?,
    ): Long = maxOf(windowStart, clearedAt, pausedAt, resumedAt, latestEnd ?: 0L)
        .coerceAtMost(end)

    /** 末尾只关闭到最后一条事件，绝不无条件延伸到 now。 */
    fun tailEnd(end: Long, lastEventAt: Long): Long = min(end, max(lastEventAt, 0L))

    /** 事件达到单批上限时从最后一条事件继续；否则直接跳到切片末尾。 */
    fun nextCursor(
        cursor: Long,
        sliceEnd: Long,
        lastEventAt: Long,
        hasNextEvent: Boolean,
    ): Long = if (hasNextEvent) max(cursor + 1, lastEventAt).coerceAtMost(sliceEnd) else sliceEnd

    /** 锁屏隐藏且屏幕已交互、当前无前台时，才恢复上一次前台应用。 */
    fun canRestoreOnKeyguardHidden(
        screenInteractive: Boolean,
        currentPackage: String?,
        lastForeground: String?,
    ): Boolean = screenInteractive && currentPackage == null &&
        !UsagePackages.isExcluded(lastForeground)
}
