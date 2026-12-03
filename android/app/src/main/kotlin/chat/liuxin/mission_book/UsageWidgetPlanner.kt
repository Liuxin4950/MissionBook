package chat.liuxin.mission_book

import kotlin.math.roundToInt

/** 使用统计小组件的一档尺寸；与今日任务共用 2×2 / 4×2 / 4×4 矩阵。 */
enum class UsageWidgetSizeClass(val wire: String) {
    BAR("bar"),
    SMALL("small"),
    MEDIUM("medium"),
    LARGE("large"),
    ;

    companion object {
        fun fromWire(value: String?): UsageWidgetSizeClass? =
            entries.firstOrNull { it.wire == value }
    }
}

/** 小组件读取的当日使用快照；数据口径由 Dart 侧复用 `FileAppUsageRepository` 生成。 */
internal data class UsageWidgetSnapshot(
    val date: String,
    /** 亮屏时长（主指标）。 */
    val screenOnSeconds: Int,
    /** 应用前台时长（次指标）。 */
    val appSeconds: Int,
    /** 屏幕关闭时长；missing 覆盖时为 null。 */
    val screenOffSeconds: Int?,
    val elapsedSeconds: Int,
    /** full / partial / missing。 */
    val screenCoverage: String,
    /** 24 小时应用前台秒数。 */
    val hourly: List<Int>,
    /** 24 小时亮屏秒数，用于开/关屏时间线。 */
    val screenHourly: List<Int>,
    val apps: List<UsageAppEntry>,
    val generatedAt: Long,
) {
    val hasData: Boolean
        get() = screenOnSeconds > 0 || appSeconds > 0 || apps.isNotEmpty()

    init {
        require(screenOnSeconds >= 0 && appSeconds >= 0) { "使用时长不能为负" }
        require(screenOffSeconds == null || screenOffSeconds >= 0) { "屏幕关闭时长不能为负" }
        require(screenCoverage in setOf("full", "partial", "missing")) { "screenCoverage 非法" }
        require(hourly.size == 24 && hourly.all { it >= 0 }) { "小时分布必须是 24 个非负数" }
        require(screenHourly.size == 24 && screenHourly.all { it >= 0 }) {
            "亮屏小时分布必须是 24 个非负数"
        }
        require(apps.size <= 8) { "Top 应用最多 8 条" }
    }
}

internal data class UsageAppEntry(
    val label: String,
    val seconds: Int,
    val share: Float,
) {
    init {
        require(seconds >= 0) { "应用时长不能为负" }
        require(share.isFinite() && share >= 0f && share <= 1f) { "占比必须在 0–1" }
    }
}

/** 使用统计组件的空态与权限态；和今日任务的 waiting/empty 语义分开。 */
internal enum class UsageWidgetState { PERMISSION, DISABLED, WAITING, EMPTY, DATA }

/** 小组件的版式：按实际宽高连续选择，不只看 provider。 */
internal enum class UsageWidgetLayout(val wire: String) {
    BAR("bar"),
    SMALL("small"),
    MEDIUM("medium"),
    LARGE("large"),
    WIDE("wide"),
}

internal class UsageWidgetLabels(
    val title: String,
    val date: String,
    val permission: String,
    val permissionHint: String,
    val disabled: String,
    val disabledHint: String,
    val waiting: String,
    val waitingHint: String,
    val empty: String,
    val emptyHint: String,
    val heroLabel: String,
    val metricApp: String,
    val metricOff: String,
    val metricScreenShort: String,
    val metricOffShort: String,
    val rankHead: String,
    val rankTail: String,
    val topAppMeta: (String, String) -> String,
    val partial: String,
    val footer: String,
    val topApps: String,
)

/** 指标的一对标签与数值；布局只负责摆放，不再拆分本地化文案。 */
internal data class UsageMetricPlan(val label: String, val value: String)

/** 大号主值拆成「小时 / 分钟」两段，单位用小号文字，避免单 TextView 富文本跨宿主差异。 */
internal data class UsageHeroPlan(val hours: String?, val minutes: String)

/** 亮屏在已记录时间里、应用前台在亮屏里的占比；用于底部的时长对比条。 */
internal data class UsageDurationComparePlan(
    val onFraction: Float,
    val frontFraction: Float,
)

internal data class UsageTopAppPlan(
    val label: String,
    val initial: String,
    val meta: String,
)

internal data class UsageAppRowPlan(
    /** 两位序号，如 `01`。 */
    val rank: String,
    val label: String,
    /** 紧凑时钟，如 `1:04`。 */
    val duration: String,
    val shareText: String,
    /** 0–10000，交给 ImageView#setImageLevel（预览计划保留）。 */
    val shareLevel: Int,
    /** 0–1，用于绘制占比条位图。 */
    val barFraction: Float,
)

internal data class UsageChartPlan(
    val visible: Boolean,
    /** 应用前台柱 level（相对当日最大小时）。 */
    val levels: List<Int>,
    /** 亮屏时间线 level（每小时 0–10000，相对 3600 秒）。 */
    val screenLevels: List<Int>,
    val description: String,
)

internal data class UsageWidgetPlanMetrics(
    val horizontalPaddingDp: Int,
    val verticalPaddingDp: Int,
    val radiusDp: Int,
    val headerSp: Int,
    val heroSp: Int,
    val heroUnitSp: Int,
    val metaSp: Int,
    val metricLabelSp: Int,
    val metricValueSp: Int,
    val appSp: Int,
    val rankSp: Int,
    val headerHeightPx: Int,
    val heroHeightPx: Int,
    val metricHeightPx: Int,
    val compareHeightPx: Int,
    val chartHeightPx: Int,
    val axisHeightPx: Int,
    val appRowHeightPx: Int,
    val footerHeightPx: Int,
    val horizontalPaddingPx: Int,
    val verticalPaddingPx: Int,
    /** 图表位图的目标宽度；单栏为内容宽，两栏为左栏宽。 */
    val chartWidthPx: Int = 0,
    /** 排行占比条的目标宽度；两栏为右栏宽。 */
    val rankWidthPx: Int = 0,
)

internal data class UsageWidgetPlan(
    val layout: UsageWidgetLayout,
    val sizeClass: UsageWidgetSizeClass,
    val theme: String,
    val colors: WidgetColors,
    val state: UsageWidgetState,
    val title: String,
    val date: String,
    /** 亮屏主值；空态为 null。 */
    val hero: UsageHeroPlan?,
    /** 亮屏主值纯文本，供读屏与调试。 */
    val heroText: String?,
    val heroLabel: String,
    /** 应用前台 / 屏幕关闭。 */
    val metricPairs: List<UsageMetricPlan>,
    val compare: UsageDurationComparePlan?,
    /** 4×2 手机卡底部的 Top1 应用。 */
    val topApp: UsageTopAppPlan?,
    val apps: List<UsageAppRowPlan>,
    val chart: UsageChartPlan,
    val rankHead: String,
    val rankTail: String,
    val message: String?,
    val hint: String?,
    val footer: String?,
    val metrics: UsageWidgetPlanMetrics,
    val contentDescription: String,
) {
    companion object {
        const val LAYOUT_BAR = "bar"
        const val LAYOUT_SMALL = "small"
        const val LAYOUT_MEDIUM = "medium"
        const val LAYOUT_LARGE = "large"
        const val LAYOUT_TWO_COLUMN = "wide"
    }
}

internal data class UsageWidgetPlanRequest(
    val sizeClass: UsageWidgetSizeClass,
    /** Launcher 报出的当前可用宽高（px，已含 Launcher 自己的内边距）。 */
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val textMetrics: WidgetTextMetrics,
    val appearance: UsageWidgetAppearance,
    val state: UsageWidgetState,
    val snapshot: UsageWidgetSnapshot?,
    val labels: UsageWidgetLabels,
    val theme: String,
)

/** 使用统计格式化：纯函数，桌面、预览与 JVM 单测共用。 */
internal object UsageWidgetFormat {
    /** 读屏与描述用的完整时长：`3 小时 12 分钟`。 */
    fun duration(seconds: Int): String {
        if (seconds <= 0) return "0 分钟"
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        return when {
            hours > 0 -> "$hours 小时 $minutes 分钟"
            minutes > 0 -> "$minutes 分钟"
            else -> "不足 1 分钟"
        }
    }

    /** 卡片文字用的紧凑时长：`3时12分` / `12分`。 */
    fun compact(seconds: Int): String {
        if (seconds <= 0) return "0分"
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        return when {
            hours > 0 -> "${hours}时${minutes}分"
            minutes > 0 -> "${minutes}分"
            else -> "不足1分"
        }
    }

    /** 2×1 摘要条的时钟格式：`3:12`。 */
    fun clock(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        return "$hours:${minutes.toString().padStart(2, '0')}"
    }

    /** 大号主值：`3` + `时` + `12` + `分`。 */
    fun hero(seconds: Int): UsageHeroPlan {
        if (seconds <= 0) return UsageHeroPlan(null, "0")
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        return if (hours > 0) {
            UsageHeroPlan(hours.toString(), minutes.toString())
        } else {
            UsageHeroPlan(null, minutes.coerceAtLeast(1).toString())
        }
    }

    fun heroText(hero: UsageHeroPlan): String =
        (hero.hours?.let { "${it}时" } ?: "") + "${hero.minutes}分"

    fun percent(share: Float): String = "${(share * 100).roundToInt()}%"
}

/**
 * 使用统计小组件的纯布局规划器（新视觉）。
 *
 * 版式按实例实际宽高连续选择：2×1 摘要条、2×2 焦点卡、4×2 手机横向卡、
 * 4×4 手机大卡、平板宽卡（左总览 + 右排行）。所有尺寸都按同一套规则降级，
 * 不按 provider 类型特判；字号与高度用真实字体度量计算，系统放大字体时不压字。
 */
internal object UsageWidgetPlanner {
    private const val HEADER_SP = 12
    private const val HERO_SMALL_SP = 26
    private const val HERO_LARGE_SP = 30
    private const val HERO_WIDE_SP = 30
    private const val HERO_WIDE_TALL_SP = 36
    private const val UNIT_SP = 11
    private const val UNIT_WIDE_SP = 12
    private const val META_SP = 10
    private const val METRIC_LABEL_SP = 9
    private const val METRIC_VALUE_SP = 11
    private const val APP_SP = 12
    private const val RANK_SP = 9
    private const val AXIS_SP = 8
    private const val BAR_VALUE_SP = 17
    private const val BAR_SECOND_SP = 14
    private const val HEADER_MIN_DP = 16f
    private const val COMPARE_DP = 5f
    private const val AXIS_MIN_DP = 9f
    private const val RANK_MIN_DP = 22f
    private const val CHART_MIN_DP = 18f
    private const val METRIC_MIN_DP = 18f
    private const val TOP_APP_MIN_DP = 20f
    private const val FOOTER_MIN_DP = 12f

    /** 与桌面渲染共用：宽度 ≥360dp 且高度 ≥180dp 时进入平板宽卡。 */
    fun chooseLayout(
        sizeClass: UsageWidgetSizeClass,
        widthDp: Float,
        heightDp: Float,
    ): UsageWidgetLayout = when {
        sizeClass == UsageWidgetSizeClass.BAR -> UsageWidgetLayout.BAR
        widthDp <= 160f && heightDp <= 160f -> UsageWidgetLayout.SMALL
        widthDp >= 360f && heightDp >= 180f -> UsageWidgetLayout.WIDE
        heightDp <= 200f -> UsageWidgetLayout.MEDIUM
        else -> UsageWidgetLayout.LARGE
    }

    fun plan(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val widthDp = request.widthPx / request.density
        val heightDp = request.heightPx / request.density
        return when (chooseLayout(request.sizeClass, widthDp, heightDp)) {
            UsageWidgetLayout.BAR -> planBar(request)
            UsageWidgetLayout.SMALL -> planSmall(request)
            UsageWidgetLayout.MEDIUM -> planMedium(request)
            UsageWidgetLayout.LARGE -> planLarge(request)
            UsageWidgetLayout.WIDE -> planWide(request)
        }
    }

    /** 2×1 摘要条：亮屏 / 熄屏 + 时长对比条。 */
    fun planBar(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val density = request.density
        val colors = TodayWidgetLayoutPlanner.colors(request.theme)
        val snapshot = request.snapshot
        val data = request.state == UsageWidgetState.DATA && snapshot != null && snapshot.hasData
        val hero = snapshot?.let { UsageWidgetFormat.hero(it.screenOnSeconds) }
        val compare = snapshot?.let { compareOf(it) }
        val metrics = metricsForBar(request)
        val message = if (data) null else messageFor(request)
        val hint = if (data) null else hintFor(request)
        val offText = snapshot?.screenOffSeconds?.let(UsageWidgetFormat::clock) ?: "—"
        return UsageWidgetPlan(
            layout = UsageWidgetLayout.BAR,
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = colors,
            state = if (data) UsageWidgetState.DATA else request.state,
            title = request.labels.title,
            date = request.labels.date,
            hero = if (data) hero else null,
            heroText = if (data) hero?.let(UsageWidgetFormat::heroText) else null,
            heroLabel = request.labels.heroLabel,
            metricPairs = if (data) {
                listOf(
                    UsageMetricPlan(request.labels.metricScreenShort, UsageWidgetFormat.clock(snapshot.screenOnSeconds)),
                    UsageMetricPlan(request.labels.metricOffShort, offText),
                )
            } else {
                emptyList()
            },
            compare = if (data) compare else null,
            topApp = null,
            apps = emptyList(),
            chart = emptyChart(),
            rankHead = request.labels.rankHead,
            rankTail = request.labels.rankTail,
            message = message,
            hint = hint,
            footer = null,
            metrics = metrics,
            contentDescription = buildString {
                append(request.labels.title)
                if (data) {
                    append("，亮屏 ").append(UsageWidgetFormat.duration(snapshot.screenOnSeconds))
                    snapshot.screenOffSeconds?.let {
                        append("，屏幕关闭 ").append(UsageWidgetFormat.duration(it))
                    }
                } else if (message != null) {
                    append("，").append(message)
                }
            },
        )
    }

    /** 2×2 焦点卡：亮屏主值 + 两个指标 + 对比条 + 24 小时分布。 */
    fun planSmall(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val density = request.density
        val snapshot = request.snapshot
        val data = request.state == UsageWidgetState.DATA && snapshot != null && snapshot.hasData
        val compact = request.heightPx / density <= 135f
        val heroSp = if (compact) 22 else HERO_SMALL_SP
        val metrics = baseMetrics(request, layout = UsageWidgetLayout.SMALL, heroSp = heroSp)
        if (!data) {
            return messagePlan(request, UsageWidgetLayout.SMALL, metrics)
        }
        val contentH = (request.heightPx - 2 * metrics.verticalPaddingPx).toFloat().coerceAtLeast(1f)
        val heroH = maxOf(
            dp(if (compact) 20f else 24f, density),
            line(request, heroSp) + dp(4f, density),
        )
        val metricH = maxOf(
            dp(METRIC_MIN_DP, density),
            line(request, METRIC_LABEL_SP) + line(request, METRIC_VALUE_SP),
        )
        val compareH = dp(COMPARE_DP, density)
        val axisH = maxOf(dp(AXIS_MIN_DP, density), line(request, AXIS_SP))
        val gap = dp(6f, density)
        val base = metrics.headerHeightPx + heroH + gap
        val showCompare = contentH - base - metricH >= compareH
        val showMetrics = contentH - base >= metricH + (if (showCompare) compareH else 0f)
        var fixed = base +
            (if (showMetrics) metricH else 0f) +
            (if (showCompare) compareH else 0f)
        val chartVisible = request.appearance.showChart &&
            (snapshot.hourly.any { it > 0 } || snapshot.screenHourly.any { it > 0 }) &&
            contentH - fixed - axisH >= dp(12f, density)
        if (chartVisible) fixed += axisH
        val chartH = if (chartVisible) {
            (contentH - fixed).toInt().coerceAtLeast(dp(12f, density).toInt())
        } else {
            0
        }
        return UsageWidgetPlan(
            layout = UsageWidgetLayout.SMALL,
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = TodayWidgetLayoutPlanner.colors(request.theme),
            state = UsageWidgetState.DATA,
            title = request.labels.title,
            date = request.labels.date,
            hero = UsageWidgetFormat.hero(snapshot.screenOnSeconds),
            heroText = UsageWidgetFormat.heroText(UsageWidgetFormat.hero(snapshot.screenOnSeconds)),
            heroLabel = request.labels.heroLabel,
            metricPairs = if (showMetrics) metricsFor(request, snapshot) else emptyList(),
            compare = if (showCompare) compareOf(snapshot) else null,
            topApp = null,
            apps = emptyList(),
            chart = chartOf(request, snapshot, chartVisible),
            rankHead = request.labels.rankHead,
            rankTail = request.labels.rankTail,
            message = null,
            hint = null,
            footer = partialFooter(request, snapshot),
            metrics = metrics.copy(
                chartHeightPx = chartH,
                axisHeightPx = if (chartVisible) axisH.toInt() else 0,
                compareHeightPx = if (showCompare) compareH.toInt() else 0,
                heroHeightPx = heroH.toInt(),
                metricHeightPx = metricH.toInt(),
                chartWidthPx = (request.widthPx - 2 * metrics.horizontalPaddingPx)
                    .coerceAtLeast(1),
            ),
            contentDescription = describe(request, snapshot),
        )
    }

    /** 4×2 手机横向卡：主值 + 指标 + 对比条 + Top1 应用。 */
    fun planMedium(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val density = request.density
        val snapshot = request.snapshot
        val data = request.state == UsageWidgetState.DATA && snapshot != null && snapshot.hasData
        val compact = request.heightPx / density <= 135f
        val heroSp = if (compact) 22 else HERO_SMALL_SP
        val metrics = baseMetrics(request, layout = UsageWidgetLayout.MEDIUM, heroSp = heroSp)
        if (!data) {
            return messagePlan(request, UsageWidgetLayout.MEDIUM, metrics)
        }
        val contentH = (request.heightPx - 2 * metrics.verticalPaddingPx).toFloat().coerceAtLeast(1f)
        val heroH = maxOf(
            dp(if (compact) 22f else 30f, density),
            line(request, heroSp) + dp(if (compact) 4f else 6f, density),
        )
        val compareH = dp(COMPARE_DP, density)
        val topAppH = dp(TOP_APP_MIN_DP, density)
        val gap = dp(if (compact) 4f else 6f, density)
        val showCompare = contentH - metrics.headerHeightPx - heroH - gap >= compareH
        val showTopApp = snapshot.apps.isNotEmpty() && request.appearance.topCount > 0 &&
            contentH - metrics.headerHeightPx - heroH - gap * 2 -
            (if (showCompare) compareH else 0f) >= topAppH
        return UsageWidgetPlan(
            layout = UsageWidgetLayout.MEDIUM,
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = TodayWidgetLayoutPlanner.colors(request.theme),
            state = UsageWidgetState.DATA,
            title = request.labels.title,
            date = request.labels.date,
            hero = UsageWidgetFormat.hero(snapshot.screenOnSeconds),
            heroText = UsageWidgetFormat.heroText(UsageWidgetFormat.hero(snapshot.screenOnSeconds)),
            heroLabel = request.labels.heroLabel,
            metricPairs = metricsFor(request, snapshot),
            compare = if (showCompare) compareOf(snapshot) else null,
            topApp = if (showTopApp) snapshot.apps.firstOrNull()?.let { topAppOf(request, it) } else null,
            apps = emptyList(),
            chart = emptyChart(),
            rankHead = request.labels.rankHead,
            rankTail = request.labels.rankTail,
            message = null,
            hint = null,
            footer = partialFooter(request, snapshot),
            metrics = metrics.copy(
                compareHeightPx = if (showCompare) compareH.toInt() else 0,
                heroHeightPx = heroH.toInt(),
                appRowHeightPx = topAppH.toInt(),
            ),
            contentDescription = describe(request, snapshot),
        )
    }

    /** 4×4 手机大卡：主值 + 指标 + 24 小时分布 + 应用排行。 */
    fun planLarge(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val density = request.density
        val snapshot = request.snapshot
        val data = request.state == UsageWidgetState.DATA && snapshot != null && snapshot.hasData
        val heroSp = HERO_LARGE_SP
        val metrics = baseMetrics(request, layout = UsageWidgetLayout.LARGE, heroSp = heroSp)
        if (!data) {
            return messagePlan(request, UsageWidgetLayout.LARGE, metrics)
        }
        val contentH = (request.heightPx - 2 * metrics.verticalPaddingPx).toFloat().coerceAtLeast(1f)
        val heroH = maxOf(dp(34f, density), line(request, heroSp) + dp(8f, density))
        val axisH = maxOf(dp(AXIS_MIN_DP, density), line(request, AXIS_SP))
        val rankHeadH = maxOf(dp(16f, density), line(request, HEADER_SP))
        val fixed = metrics.headerHeightPx + heroH + axisH + rankHeadH + dp(12f, density)
        val body = (contentH - fixed).coerceAtLeast(0f)
        val wantChart = request.appearance.showChart &&
            (snapshot.hourly.any { it > 0 } || snapshot.screenHourly.any { it > 0 })
        val chartH = if (wantChart) {
            maxOf(dp(CHART_MIN_DP, density), body * 0.34f).coerceAtMost(body * 0.5f)
        } else {
            0f
        }
        val rankArea = (body - chartH).coerceAtLeast(0f)
        val rankMin = maxOf(dp(RANK_MIN_DP, density), line(request, APP_SP) + dp(7f, density))
        val appLimit = minOf(
            request.appearance.topCount,
            snapshot.apps.size,
            if (contentH >= dp(280f, density)) 5 else 4,
        )
        val visible = if (rankArea >= rankMin) {
            minOf(appLimit, (rankArea / rankMin).toInt().coerceAtLeast(1))
        } else {
            0
        }
        val rowH = if (visible > 0) (rankArea / visible).toInt() else 0
        return UsageWidgetPlan(
            layout = UsageWidgetLayout.LARGE,
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = TodayWidgetLayoutPlanner.colors(request.theme),
            state = UsageWidgetState.DATA,
            title = request.labels.title,
            date = request.labels.date,
            hero = UsageWidgetFormat.hero(snapshot.screenOnSeconds),
            heroText = UsageWidgetFormat.heroText(UsageWidgetFormat.hero(snapshot.screenOnSeconds)),
            heroLabel = request.labels.heroLabel,
            metricPairs = metricsFor(request, snapshot),
            compare = compareOf(snapshot),
            topApp = null,
            apps = appsOf(request, snapshot, visible),
            chart = chartOf(request, snapshot, chartH > 0f && wantChart),
            rankHead = request.labels.rankHead,
            rankTail = request.labels.rankTail,
            message = null,
            hint = null,
            footer = partialFooter(request, snapshot),
            metrics = metrics.copy(
                chartHeightPx = chartH.toInt(),
                axisHeightPx = axisH.toInt(),
                appRowHeightPx = rowH,
                heroHeightPx = heroH.toInt(),
                compareHeightPx = dp(COMPARE_DP, density).toInt(),
                chartWidthPx = (request.widthPx - 2 * metrics.horizontalPaddingPx)
                    .coerceAtLeast(1),
                rankWidthPx = (request.widthPx - 2 * metrics.horizontalPaddingPx)
                    .coerceAtLeast(1),
            ),
            contentDescription = describe(request, snapshot),
        )
    }

    /** 平板宽卡：左总览（主值/指标/24 小时分布），右应用排行。 */
    fun planWide(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val density = request.density
        val snapshot = request.snapshot
        val data = request.state == UsageWidgetState.DATA && snapshot != null && snapshot.hasData
        val heightDp = request.heightPx / density
        val heroSp = if (heightDp >= 320f) HERO_WIDE_TALL_SP else HERO_WIDE_SP
        val metrics = baseMetrics(request, layout = UsageWidgetLayout.WIDE, heroSp = heroSp)
        if (!data) {
            return messagePlan(request, UsageWidgetLayout.WIDE, metrics)
        }
        val contentH = (request.heightPx - 2 * metrics.verticalPaddingPx).toFloat().coerceAtLeast(1f)
        val contentW = (request.widthPx - 2 * metrics.horizontalPaddingPx).toFloat().coerceAtLeast(1f)
        // 分隔线 1dp + 两侧 16dp 留白，与 usage_widget_two_column.xml 的结构一致。
        val gap = dp(33f, density)
        val leftW = ((contentW - gap) * 0.46f).coerceAtLeast(1f)
        val heroH = maxOf(dp(30f, density), line(request, heroSp) + dp(10f, density))
        val metricH = maxOf(dp(METRIC_MIN_DP, density), line(request, METRIC_LABEL_SP) + line(request, METRIC_VALUE_SP))
        val axisH = maxOf(dp(AXIS_MIN_DP, density), line(request, AXIS_SP))
        val fixed = metrics.headerHeightPx + heroH + metricH + axisH + dp(12f, density)
        val wantChart = request.appearance.showChart &&
            (snapshot.hourly.any { it > 0 } || snapshot.screenHourly.any { it > 0 })
        val chartH = if (wantChart) {
            (contentH - fixed).coerceAtLeast(0f)
        } else {
            0f
        }
        val rankHeadH = maxOf(dp(16f, density), line(request, HEADER_SP))
        val rankArea = (contentH - rankHeadH).coerceAtLeast(0f)
        val rankMin = maxOf(dp(26f, density), line(request, APP_SP) + dp(10f, density))
        val appLimit = minOf(request.appearance.topCount, snapshot.apps.size)
        val visible = minOf(appLimit, (rankArea / rankMin).toInt().coerceAtLeast(0))
        val rowH = if (visible > 0) (rankArea / visible).toInt() else 0
        return UsageWidgetPlan(
            layout = UsageWidgetLayout.WIDE,
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = TodayWidgetLayoutPlanner.colors(request.theme),
            state = UsageWidgetState.DATA,
            title = request.labels.title,
            date = request.labels.date,
            hero = UsageWidgetFormat.hero(snapshot.screenOnSeconds),
            heroText = UsageWidgetFormat.heroText(UsageWidgetFormat.hero(snapshot.screenOnSeconds)),
            heroLabel = request.labels.heroLabel,
            metricPairs = metricsFor(request, snapshot),
            compare = compareOf(snapshot),
            topApp = null,
            apps = appsOf(request, snapshot, visible),
            chart = chartOf(request, snapshot, chartH > dp(10f, density)),
            rankHead = request.labels.rankHead,
            rankTail = request.labels.rankTail,
            message = null,
            hint = null,
            footer = partialFooter(request, snapshot),
            metrics = metrics.copy(
                chartHeightPx = chartH.toInt(),
                axisHeightPx = axisH.toInt(),
                appRowHeightPx = rowH,
                heroHeightPx = heroH.toInt(),
                metricHeightPx = metricH.toInt(),
                compareHeightPx = dp(COMPARE_DP, density).toInt(),
                chartWidthPx = leftW.toInt().coerceAtLeast(1),
                rankWidthPx = (contentW - gap - leftW).toInt().coerceAtLeast(1),
            ),
            contentDescription = describe(request, snapshot),
        )
    }

    private fun messagePlan(
        request: UsageWidgetPlanRequest,
        layout: UsageWidgetLayout,
        metrics: UsageWidgetPlanMetrics,
    ): UsageWidgetPlan {
        val message = messageFor(request)
        val hint = hintFor(request)
        return UsageWidgetPlan(
            layout = layout,
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = TodayWidgetLayoutPlanner.colors(request.theme),
            state = request.state,
            title = request.labels.title,
            date = request.labels.date,
            hero = null,
            heroText = null,
            heroLabel = request.labels.heroLabel,
            metricPairs = emptyList(),
            compare = null,
            topApp = null,
            apps = emptyList(),
            chart = emptyChart(),
            rankHead = request.labels.rankHead,
            rankTail = request.labels.rankTail,
            message = message,
            hint = hint,
            footer = null,
            metrics = metrics,
            contentDescription = "${request.labels.title}，$message，$hint",
        )
    }

    private fun messageFor(request: UsageWidgetPlanRequest): String = when (request.state) {
        UsageWidgetState.PERMISSION -> request.labels.permission
        UsageWidgetState.DISABLED -> request.labels.disabled
        UsageWidgetState.EMPTY -> request.labels.empty
        else -> request.labels.waiting
    }

    private fun hintFor(request: UsageWidgetPlanRequest): String = when (request.state) {
        UsageWidgetState.PERMISSION -> request.labels.permissionHint
        UsageWidgetState.DISABLED -> request.labels.disabledHint
        UsageWidgetState.EMPTY -> request.labels.emptyHint
        else -> request.labels.waitingHint
    }

    private fun metricsFor(
        request: UsageWidgetPlanRequest,
        snapshot: UsageWidgetSnapshot,
    ): List<UsageMetricPlan> {
        if (!request.appearance.showScreenOn) return emptyList()
        val result = mutableListOf(
            UsageMetricPlan(request.labels.metricApp, UsageWidgetFormat.compact(snapshot.appSeconds)),
        )
        snapshot.screenOffSeconds?.let {
            result.add(UsageMetricPlan(request.labels.metricOff, UsageWidgetFormat.compact(it)))
        }
        return result
    }

    private fun compareOf(snapshot: UsageWidgetSnapshot): UsageDurationComparePlan? {
        val off = snapshot.screenOffSeconds
        val total = if (off != null) snapshot.screenOnSeconds + off else snapshot.elapsedSeconds
        if (total <= 0) return null
        val onFraction = (snapshot.screenOnSeconds.toFloat() / total).coerceIn(0f, 1f)
        val frontFraction = if (snapshot.screenOnSeconds <= 0) {
            0f
        } else {
            (snapshot.appSeconds.toFloat() / snapshot.screenOnSeconds).coerceIn(0f, 1f)
        }
        return UsageDurationComparePlan(onFraction, frontFraction)
    }

    private fun topAppOf(request: UsageWidgetPlanRequest, app: UsageAppEntry): UsageTopAppPlan =
        UsageTopAppPlan(
            label = app.label,
            initial = app.label.take(1),
            meta = request.labels.topAppMeta(
                UsageWidgetFormat.compact(app.seconds),
                UsageWidgetFormat.percent(app.share),
            ),
        )

    private fun appsOf(
        request: UsageWidgetPlanRequest,
        snapshot: UsageWidgetSnapshot,
        count: Int,
    ): List<UsageAppRowPlan> = snapshot.apps.take(count).mapIndexed { index, app ->
        UsageAppRowPlan(
            rank = (index + 1).toString().padStart(2, '0'),
            label = app.label,
            duration = UsageWidgetFormat.clock(app.seconds),
            shareText = UsageWidgetFormat.percent(app.share),
            shareLevel = (app.share * 10000).roundToInt().coerceIn(0, 10000),
            barFraction = app.share.coerceIn(0f, 1f),
        )
    }

    private fun chartOf(
        request: UsageWidgetPlanRequest,
        snapshot: UsageWidgetSnapshot,
        visible: Boolean,
    ): UsageChartPlan {
        val maxHour = snapshot.hourly.maxOrNull() ?: 0
        return UsageChartPlan(
            visible = visible,
            levels = snapshot.hourly.map { value ->
                if (maxHour <= 0) 0 else (value.toLong() * 10000 / maxHour).toInt().coerceIn(0, 10000)
            },
            screenLevels = snapshot.screenHourly.map { value ->
                (value.toLong() * 10000 / 3600).toInt().coerceIn(0, 10000)
            },
            description = "24 小时亮屏与应用前台分布",
        )
    }

    private fun emptyChart(): UsageChartPlan =
        UsageChartPlan(false, List(24) { 0 }, List(24) { 0 }, "")

    private fun partialFooter(
        request: UsageWidgetPlanRequest,
        snapshot: UsageWidgetSnapshot,
    ): String? = if (snapshot.screenCoverage != "full") request.labels.partial else null

    private fun describe(
        request: UsageWidgetPlanRequest,
        snapshot: UsageWidgetSnapshot,
    ): String = buildString {
        append(request.labels.title)
            .append("，亮屏 ").append(UsageWidgetFormat.duration(snapshot.screenOnSeconds))
        append("，应用前台 ").append(UsageWidgetFormat.duration(snapshot.appSeconds))
        snapshot.screenOffSeconds?.let {
            append("，屏幕关闭 ").append(UsageWidgetFormat.duration(it))
        }
        if (snapshot.apps.isNotEmpty()) {
            append("；").append(request.labels.topApps).append("：")
            append(
                snapshot.apps.take(3).joinToString("，") {
                    "${it.label} ${UsageWidgetFormat.duration(it.seconds)}"
                },
            )
        }
        if (snapshot.screenCoverage != "full") append("，").append(request.labels.partial)
    }

    private fun baseMetrics(
        request: UsageWidgetPlanRequest,
        layout: UsageWidgetLayout,
        heroSp: Int,
    ): UsageWidgetPlanMetrics {
        val density = request.density
        val hPad = px(12, density)
        val vPad = px(if (layout == UsageWidgetLayout.SMALL) 8 else 12, density)
        return UsageWidgetPlanMetrics(
            horizontalPaddingDp = 12,
            verticalPaddingDp = if (layout == UsageWidgetLayout.SMALL) 8 else 12,
            radiusDp = request.appearance.radiusDp,
            headerSp = HEADER_SP,
            heroSp = heroSp,
            heroUnitSp = if (layout == UsageWidgetLayout.WIDE) UNIT_WIDE_SP else UNIT_SP,
            metaSp = META_SP,
            metricLabelSp = METRIC_LABEL_SP,
            metricValueSp = METRIC_VALUE_SP,
            appSp = APP_SP,
            rankSp = RANK_SP,
            headerHeightPx = maxOf(
                dp(HEADER_MIN_DP, density),
                maxOf(line(request, HEADER_SP), line(request, META_SP)),
            ).toInt(),
            heroHeightPx = maxOf(dp(24f, density), line(request, heroSp)).toInt(),
            metricHeightPx = maxOf(
                dp(METRIC_MIN_DP, density),
                line(request, METRIC_LABEL_SP) + line(request, METRIC_VALUE_SP),
            ).toInt(),
            compareHeightPx = dp(COMPARE_DP, density).toInt(),
            chartHeightPx = 0,
            axisHeightPx = maxOf(dp(AXIS_MIN_DP, density), line(request, AXIS_SP)).toInt(),
            appRowHeightPx = maxOf(dp(RANK_MIN_DP, density), line(request, APP_SP)).toInt(),
            footerHeightPx = maxOf(dp(FOOTER_MIN_DP, density), line(request, META_SP)).toInt(),
            horizontalPaddingPx = hPad,
            verticalPaddingPx = vPad,
            chartWidthPx = (request.widthPx - 2 * hPad).coerceAtLeast(1),
        )
    }

    private fun metricsForBar(request: UsageWidgetPlanRequest): UsageWidgetPlanMetrics {
        val density = request.density
        val hPad = px(10, density)
        return UsageWidgetPlanMetrics(
            horizontalPaddingDp = 10,
            verticalPaddingDp = 4,
            radiusDp = request.appearance.radiusDp,
            headerSp = HEADER_SP,
            heroSp = BAR_VALUE_SP,
            heroUnitSp = UNIT_SP,
            metaSp = 9,
            metricLabelSp = 9,
            metricValueSp = BAR_VALUE_SP,
            appSp = APP_SP,
            rankSp = RANK_SP,
            headerHeightPx = 0,
            heroHeightPx = 0,
            metricHeightPx = 0,
            compareHeightPx = dp(COMPARE_DP, density).toInt(),
            chartHeightPx = 0,
            axisHeightPx = 0,
            appRowHeightPx = 0,
            footerHeightPx = 0,
            horizontalPaddingPx = hPad,
            verticalPaddingPx = px(4, density),
            chartWidthPx = (request.widthPx - 2 * hPad).coerceAtLeast(1),
        )
    }

    private fun line(request: UsageWidgetPlanRequest, sp: Int): Float =
        request.textMetrics.lineHeightPx(sp)

    private fun px(dp: Int, density: Float): Int = Math.round(dp * density)

    private fun dp(value: Float, density: Float): Float = value * density
}
