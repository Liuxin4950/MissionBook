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
    val screenOn: (String) -> String,
    val appForeground: (String) -> String,
    val screenOff: (String) -> String,
    val partial: String,
    val footer: String,
    val topApps: String,
)

internal data class UsageAppRowPlan(
    val label: String,
    val duration: String,
    val shareText: String,
    /** 0–10000，交给 ImageView#setImageLevel 控制占比条长度。 */
    val shareLevel: Int,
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
    val totalSp: Int,
    val metaSp: Int,
    val appSp: Int,
    val headerHeightPx: Int,
    val totalHeightPx: Int,
    val screenHeightPx: Int,
    val appRowHeightPx: Int,
    val chartHeightPx: Int,
    val footerHeightPx: Int,
    val horizontalPaddingPx: Int,
    val verticalPaddingPx: Int,
    /** 应用行的自然内容高度（含基础 4dp 内边距），用于计算撑高时的额外 padding。 */
    val appRowBaseHeightPx: Int = 0,
    /** 图表位图的目标宽度；单栏为内容宽，两栏为左栏宽。 */
    val chartWidthPx: Int = 0,
)

internal data class UsageWidgetPlan(
    val sizeClass: UsageWidgetSizeClass,
    val theme: String,
    val colors: WidgetColors,
    val state: UsageWidgetState,
    val title: String,
    val date: String,
    /** 亮屏（主指标）。 */
    val screenOn: String?,
    /** 应用前台（次指标）。 */
    val appForeground: String?,
    /** 屏幕关闭；仅 screenCoverage 可信时非空。 */
    val screenOff: String?,
    val apps: List<UsageAppRowPlan>,
    val chart: UsageChartPlan,
    val message: String?,
    val hint: String?,
    val footer: String?,
    val metrics: UsageWidgetPlanMetrics,
    val contentDescription: String,
    /** `single` / `bar` / `twoColumn`：渲染层据此选布局。 */
    val layout: String = LAYOUT_SINGLE,
    /** 2×1 窄条在 110dp 左右时隐藏占比，给总时长和 Top1 名称留空间。 */
    val showShare: Boolean = true,
) {
    companion object {
        const val LAYOUT_SINGLE = "single"
        const val LAYOUT_BAR = "bar"
        const val LAYOUT_TWO_COLUMN = "twoColumn"
    }
}

internal data class UsageTwoColumnPlan(
    val sizeClass: UsageWidgetSizeClass,
    val theme: String,
    val colors: WidgetColors,
    val state: UsageWidgetState,
    val title: String,
    val date: String,
    val screenOn: String?,
    val appForeground: String?,
    val screenOff: String?,
    val chart: UsageChartPlan,
    val apps: List<UsageAppRowPlan>,
    val footer: String?,
    val metrics: UsageWidgetPlanMetrics,
    val contentDescription: String,
)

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

    fun percent(share: Float): String = "${(share * 100).roundToInt()}%"
}

/**
 * 使用统计小组件的纯布局规划器。
 *
 * 优先级：题头 → 总时长 → 亮屏合计（开启时优先保住）→ Top 应用 → 24 小时分布
 * （非小号且开启，至少保住 2–3 个应用）→ 尾部入口。所有尺寸（含 resize 中间态）
 * 都按同一规则连续降级，不做 provider 类型特判；小号最多 1 个应用，不显示图表。
 */
internal object UsageWidgetPlanner {
    private const val HEADER_MIN_DP = 22f
    private const val TOTAL_MIN_DP = 22f
    private const val SCREEN_MIN_DP = 13f
    private const val APP_ROW_MIN_DP = 24f
    private const val CHART_MIN_DP = 36f
    private const val FOOTER_MIN_DP = 16f
    private const val HEADER_SP = 12
    private const val TOTAL_SP = 18
    private const val META_SP = 11
    private const val APP_SP = 12
    private const val APP_BAR_DP = 3f
    private const val META_GAP_DP = 2f

    /** 2×1 摘要条：今日总时长 + Top1（名称/时长/占比），一行完成。 */
    fun planBar(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val density = request.density
        val appearance = request.appearance
        val colors = TodayWidgetLayoutPlanner.colors(request.theme)
        val widthDp = request.widthPx / density
        val metrics = metricsFor(request, 0, 0).copy(
            totalSp = if (widthDp >= 220f) 18 else 14,
        )
        val snapshot = request.snapshot
        if (request.state != UsageWidgetState.DATA || snapshot == null || !snapshot.hasData) {
            val (message, hint) = when (request.state) {
                UsageWidgetState.PERMISSION ->
                    request.labels.permission to request.labels.permissionHint
                UsageWidgetState.DISABLED ->
                    request.labels.disabled to request.labels.disabledHint
                UsageWidgetState.EMPTY -> request.labels.empty to request.labels.emptyHint
                else -> request.labels.waiting to request.labels.waitingHint
            }
            return UsageWidgetPlan(
                sizeClass = request.sizeClass,
                theme = request.theme,
                colors = colors,
                state = request.state,
                title = request.labels.title,
                date = request.labels.date,
                screenOn = null,
                appForeground = null,
                screenOff = null,
                apps = emptyList(),
                chart = UsageChartPlan(false, List(24) { 0 }, List(24) { 0 }, ""),
                message = message,
                hint = hint,
                footer = null,
                metrics = metrics,
                contentDescription = "${request.labels.title}，$message，$hint",
                layout = UsageWidgetPlan.LAYOUT_BAR,
            )
        }
        val screenOnText = UsageWidgetFormat.duration(snapshot.screenOnSeconds)
        val top = snapshot.apps.firstOrNull()
        val apps = if (top == null) {
            emptyList()
        } else {
            listOf(
                UsageAppRowPlan(
                    label = top.label,
                    duration = UsageWidgetFormat.duration(top.seconds),
                    shareText = UsageWidgetFormat.percent(top.share),
                    shareLevel = (top.share * 10000).roundToInt().coerceIn(0, 10000),
                ),
            )
        }
        return UsageWidgetPlan(
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = colors,
            state = UsageWidgetState.DATA,
            title = request.labels.title,
            date = request.labels.date,
            screenOn = screenOnText,
            appForeground = null,
            screenOff = null,
            apps = apps,
            chart = UsageChartPlan(false, List(24) { 0 }, List(24) { 0 }, ""),
            message = null,
            hint = null,
            footer = null,
            metrics = metrics,
            contentDescription = buildString {
                append(request.labels.title).append("，亮屏 ").append(screenOnText)
                if (top != null) {
                    append("；").append(request.labels.topApps).append("：")
                    append(top.label).append(" ").append(UsageWidgetFormat.duration(top.seconds))
                    append("，占比 ").append(UsageWidgetFormat.percent(top.share))
                }
            },
            layout = UsageWidgetPlan.LAYOUT_BAR,
        )
    }

    /**
     * 4×2 / 4×4 横向组合：左栏亮屏 + 应用前台/屏幕关闭 + 24h 分布，右栏 Top 应用。
     * 左侧图表与右侧应用行都按可用高度摊开，避免平板大卡下方空白。
     */
    fun planTwoColumn(request: UsageWidgetPlanRequest): UsageTwoColumnPlan {
        val density = request.density
        val appearance = request.appearance
        val colors = TodayWidgetLayoutPlanner.colors(request.theme)
        val snapshot = request.snapshot
        val title = request.labels.title
        val date = request.labels.date
        val headerH = maxOf(
            dp(HEADER_MIN_DP, density),
            maxOf(request.textMetrics.lineHeightPx(HEADER_SP), request.textMetrics.lineHeightPx(META_SP)),
        )
        val totalH = maxOf(dp(TOTAL_MIN_DP, density), request.textMetrics.lineHeightPx(TOTAL_SP))
        val screenH = maxOf(
            dp(SCREEN_MIN_DP, density),
            request.textMetrics.lineHeightPx(META_SP) + dp(META_GAP_DP, density),
        )
        val footerH = maxOf(dp(FOOTER_MIN_DP, density), request.textMetrics.lineHeightPx(META_SP))
        val usableHeight = (request.heightPx - 2 * px(6, density)).toFloat().coerceAtLeast(1f)
        val contentHeight = (usableHeight - headerH).coerceAtLeast(1f)
        val showSecondary = appearance.showScreenOn && snapshot != null
        val screenOnText = snapshot?.let { UsageWidgetFormat.duration(it.screenOnSeconds) }
        val appText = snapshot?.let { UsageWidgetFormat.duration(it.appSeconds) }
        val offText = snapshot?.screenOffSeconds?.let(UsageWidgetFormat::duration)
        val showOff = showSecondary && offText != null &&
            contentHeight - totalH - screenH >= screenH + dp(40f, density)
        val baseLeft = totalH +
            (if (showSecondary) screenH else 0f) +
            (if (showOff) screenH else 0f)
        val maxHour = snapshot?.hourly?.maxOrNull() ?: 0
        val maxScreenHour = snapshot?.screenHourly?.maxOrNull() ?: 0
        val chartVisible = appearance.showChart && (maxHour > 0 || maxScreenHour > 0) &&
            contentHeight - baseLeft >= dp(80f, density)
        val chartHeight = if (chartVisible) {
            (contentHeight - baseLeft - footerH).toInt().coerceAtLeast(px(30, density))
        } else {
            px(30, density)
        }
        val chart = UsageChartPlan(
            visible = chartVisible,
            levels = snapshot?.hourly?.map { value ->
                if (maxHour <= 0) 0 else (value.toLong() * 10000 / maxHour).toInt().coerceIn(0, 10000)
            } ?: List(24) { 0 },
            screenLevels = snapshot?.screenHourly?.map { value ->
                (value.toLong() * 10000 / 3600).toInt().coerceIn(0, 10000)
            } ?: List(24) { 0 },
            description = "24 小时亮屏与应用前台分布",
        )
        val appMinH = maxOf(
            dp(APP_ROW_MIN_DP, density),
            request.textMetrics.lineHeightPx(APP_SP) + dp(APP_BAR_DP + 3f + 4f, density),
        )
        val heightDp = request.heightPx / density
        val widthDp = request.widthPx / density
        val maxBySize = if (heightDp >= 360f || widthDp <= 160f ||
            widthDp / heightDp <= 1.8f
        ) {
            5
        } else {
            3
        }
        val appLimit = minOf(appearance.topCount, maxBySize, snapshot?.apps?.size ?: 0)
        val appCount = minOf(appLimit, (contentHeight / appMinH).toInt()).coerceAtLeast(0)
        val appRowHeight = if (appCount > 0) {
            (contentHeight / appCount).toInt().coerceAtLeast(appMinH.toInt())
        } else {
            appMinH.toInt()
        }
        val apps = snapshot?.apps?.take(appCount)?.map { app ->
            UsageAppRowPlan(
                label = app.label,
                duration = UsageWidgetFormat.duration(app.seconds),
                shareText = UsageWidgetFormat.percent(app.share),
                shareLevel = (app.share * 10000).roundToInt().coerceIn(0, 10000),
            )
        } ?: emptyList()
        val metrics = UsageWidgetPlanMetrics(
            horizontalPaddingDp = 10,
            verticalPaddingDp = 6,
            radiusDp = appearance.radiusDp,
            headerSp = HEADER_SP,
            totalSp = TOTAL_SP,
            metaSp = META_SP,
            appSp = APP_SP,
            headerHeightPx = headerH.toInt(),
            totalHeightPx = totalH.toInt(),
            screenHeightPx = screenH.toInt(),
            appRowHeightPx = appRowHeight,
            chartHeightPx = chartHeight,
            footerHeightPx = footerH.toInt(),
            horizontalPaddingPx = px(10, density),
            verticalPaddingPx = px(6, density),
            appRowBaseHeightPx = appMinH.toInt(),
            chartWidthPx = ((request.widthPx - 2 * px(10, density) - Math.round(12 * density)) * 0.44f)
                .toInt().coerceAtLeast(1),
        )
        val coveragePartial = snapshot?.screenCoverage != null &&
            snapshot.screenCoverage != "full"
        val description = buildString {
            append(title).append("，亮屏 ").append(screenOnText ?: "0 分钟")
            if (showSecondary) append("，").append(request.labels.appForeground(appText ?: "0 分钟"))
            if (showOff) append("，").append(request.labels.screenOff(offText.orEmpty()))
            if (apps.isNotEmpty()) {
                append("；").append(request.labels.topApps).append("：")
                append(apps.take(3).joinToString("，") { "${it.label} ${it.duration}" })
            }
            if (coveragePartial) append("，").append(request.labels.partial)
        }
        return UsageTwoColumnPlan(
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = colors,
            state = UsageWidgetState.DATA,
            title = title,
            date = date,
            screenOn = screenOnText,
            appForeground = if (showSecondary) {
                request.labels.appForeground(appText ?: "0 分钟")
            } else {
                null
            },
            screenOff = if (showOff) {
                request.labels.screenOff(offText)
            } else {
                null
            },
            chart = chart,
            apps = apps,
            footer = if (coveragePartial) {
                "${request.labels.partial} · ${request.labels.footer}"
            } else {
                request.labels.footer
            },
            metrics = metrics,
            contentDescription = description,
        )
    }

    private fun metricsFor(
        request: UsageWidgetPlanRequest,
        chartHeightPx: Int,
        appRowHeightPx: Int,
    ): UsageWidgetPlanMetrics {
        val density = request.density
        val metrics = request.textMetrics
        val headerHeightPx = maxOf(
            dp(HEADER_MIN_DP, density),
            maxOf(metrics.lineHeightPx(HEADER_SP), metrics.lineHeightPx(META_SP)),
        )
        val totalHeightPx = maxOf(dp(TOTAL_MIN_DP, density), metrics.lineHeightPx(TOTAL_SP))
        val screenHeightPx = maxOf(
            dp(SCREEN_MIN_DP, density),
            metrics.lineHeightPx(META_SP) + dp(META_GAP_DP, density),
        )
        val baseAppRow = maxOf(
            dp(APP_ROW_MIN_DP, density),
            metrics.lineHeightPx(APP_SP) + dp(APP_BAR_DP + 3f + 4f, density),
        )
        return UsageWidgetPlanMetrics(
            horizontalPaddingDp = 10,
            verticalPaddingDp = 6,
            radiusDp = request.appearance.radiusDp,
            headerSp = HEADER_SP,
            totalSp = TOTAL_SP,
            metaSp = META_SP,
            appSp = APP_SP,
            headerHeightPx = headerHeightPx.toInt(),
            totalHeightPx = totalHeightPx.toInt(),
            screenHeightPx = screenHeightPx.toInt(),
            appRowHeightPx = if (appRowHeightPx > 0) appRowHeightPx else baseAppRow.toInt(),
            chartHeightPx = if (chartHeightPx > 0) chartHeightPx else maxOf(
                dp(CHART_MIN_DP, density), dp(30f, density),
            ).toInt(),
            footerHeightPx = maxOf(dp(FOOTER_MIN_DP, density), metrics.lineHeightPx(META_SP)).toInt(),
            horizontalPaddingPx = px(10, density),
            verticalPaddingPx = px(6, density),
        )
    }

    fun plan(request: UsageWidgetPlanRequest): UsageWidgetPlan {
        val density = request.density
        val metrics = request.textMetrics
        val appearance = request.appearance
        val colors = TodayWidgetLayoutPlanner.colors(request.theme)
        val horizontalPaddingPx = px(10, density)
        val verticalPaddingPx = px(6, density)
        val headerHeightPx = maxOf(
            dp(HEADER_MIN_DP, density),
            maxOf(metrics.lineHeightPx(HEADER_SP), metrics.lineHeightPx(META_SP)),
        )
        val totalHeightPx = maxOf(dp(TOTAL_MIN_DP, density), metrics.lineHeightPx(TOTAL_SP))
        val screenHeightPx = maxOf(
            dp(SCREEN_MIN_DP, density),
            metrics.lineHeightPx(META_SP) + dp(META_GAP_DP, density),
        )
        // 行内：文字行高 + 3dp 条 + 3dp 间距 + 4dp 上下内边距。
        val appRowHeightPx = maxOf(
            dp(APP_ROW_MIN_DP, density),
            metrics.lineHeightPx(APP_SP) + dp(APP_BAR_DP + 3f + 4f, density),
        )
        val chartHeightPx = maxOf(dp(CHART_MIN_DP, density), dp(30f, density))
        val footerHeightPx = maxOf(dp(FOOTER_MIN_DP, density), metrics.lineHeightPx(META_SP))
        val planMetrics = UsageWidgetPlanMetrics(
            horizontalPaddingDp = 10,
            verticalPaddingDp = 6,
            radiusDp = appearance.radiusDp,
            headerSp = HEADER_SP,
            totalSp = TOTAL_SP,
            metaSp = META_SP,
            appSp = APP_SP,
            headerHeightPx = headerHeightPx.toInt(),
            totalHeightPx = totalHeightPx.toInt(),
            screenHeightPx = screenHeightPx.toInt(),
            appRowHeightPx = appRowHeightPx.toInt(),
            chartHeightPx = chartHeightPx.toInt(),
            footerHeightPx = footerHeightPx.toInt(),
            horizontalPaddingPx = horizontalPaddingPx,
            verticalPaddingPx = verticalPaddingPx,
            appRowBaseHeightPx = appRowHeightPx.toInt(),
            chartWidthPx = (request.widthPx - 2 * horizontalPaddingPx).coerceAtLeast(1),
        )
        val usableHeight = (request.heightPx - 2 * verticalPaddingPx).toFloat().coerceAtLeast(1f)
        val snapshot = request.snapshot
        val title = request.labels.title
        val date = request.labels.date

        if (request.state != UsageWidgetState.DATA || snapshot == null || !snapshot.hasData) {
            val (message, hint) = when (request.state) {
                UsageWidgetState.PERMISSION ->
                    request.labels.permission to request.labels.permissionHint
                UsageWidgetState.DISABLED ->
                    request.labels.disabled to request.labels.disabledHint
                UsageWidgetState.EMPTY -> request.labels.empty to request.labels.emptyHint
                else -> request.labels.waiting to request.labels.waitingHint
            }
            return UsageWidgetPlan(
                sizeClass = request.sizeClass,
                theme = request.theme,
                colors = colors,
                state = request.state,
                title = title,
                date = date,
                screenOn = null,
                appForeground = null,
                screenOff = null,
                apps = emptyList(),
                chart = UsageChartPlan(false, List(24) { 0 }, List(24) { 0 }, ""),
                message = message,
                hint = hint,
                footer = null,
                metrics = planMetrics,
                contentDescription = "$title，$message，$hint",
            )
        }

        val base = headerHeightPx + totalHeightPx
        if (base > usableHeight + 0.01f) {
            // 极窄高度：只留可点题头，不硬塞总时长。
            return UsageWidgetPlan(
                sizeClass = request.sizeClass,
                theme = request.theme,
                colors = colors,
                state = UsageWidgetState.DATA,
                title = title,
                date = date,
                screenOn = null,
                appForeground = null,
                screenOff = null,
                apps = emptyList(),
                chart = UsageChartPlan(false, List(24) { 0 }, List(24) { 0 }, ""),
                message = null,
                hint = null,
                footer = request.labels.footer,
                metrics = planMetrics,
                contentDescription = "$title，${request.labels.footer}",
            )
        }

        val widthDp = request.widthPx / density
        val heightDp = request.heightPx / density
        // 只按高度判定紧凑：2×4 竖长卡虽然窄，仍应显示多行 + 图表。
        val compact = heightDp <= 160f
        // 尺寸决定可读的 Top 数量：2×2 最多 2 个、4×2 最多 3 个、4×4/平板最高 5 个。
        // 4×2 横向卡最多 3 个；4×4 或竖向高卡最多 5 个；2×2 最多 2 个。
        val maxBySize = when (request.sizeClass) {
            UsageWidgetSizeClass.BAR -> 1
            UsageWidgetSizeClass.SMALL -> 2
            else -> if (heightDp >= 360f || widthDp <= 160f ||
                widthDp / heightDp <= 1.8f
            ) {
                5
            } else {
                3
            }
        }
        val appLimit = minOf(
            appearance.topCount,
            snapshot.apps.size,
            if (compact) 1 else maxBySize,
        )
        val screenOnText = UsageWidgetFormat.duration(snapshot.screenOnSeconds)
        val appText = UsageWidgetFormat.duration(snapshot.appSeconds)
        val offText = snapshot.screenOffSeconds?.let(UsageWidgetFormat::duration)
        // showScreenOn 保留线格式，但语义改为“显示次要指标（应用前台/屏幕关闭）”。
        var showSecondary = appearance.showScreenOn &&
            base + screenHeightPx + appRowHeightPx <= usableHeight + 0.01f
        var showOff = showSecondary && offText != null &&
            base + 2 * screenHeightPx + appRowHeightPx <= usableHeight + 0.01f
        var fixed = base +
            (if (showSecondary) screenHeightPx else 0f) +
            (if (showOff) screenHeightPx else 0f)
        var appCount = minOf(appLimit, ((usableHeight - fixed) / appRowHeightPx).toInt())
        if (appCount <= 0 && showOff) {
            showOff = false
            fixed = base + if (showSecondary) screenHeightPx else 0f
            appCount = minOf(appLimit, ((usableHeight - fixed) / appRowHeightPx).toInt())
        }
        if (appCount <= 0 && showSecondary) {
            showSecondary = false
            fixed = base
            appCount = minOf(appLimit, ((usableHeight - fixed) / appRowHeightPx).toInt())
        }
        appCount = appCount.coerceAtLeast(0)
        val maxHour = snapshot.hourly.maxOrNull() ?: 0
        val maxScreenHour = snapshot.screenHourly.maxOrNull() ?: 0

        var showChart = false
        if (!compact && appearance.showChart && (maxHour > 0 || maxScreenHour > 0)) {
            val minApps = 2
            val withAll = fixed + appCount * appRowHeightPx + chartHeightPx
            if (appCount >= minApps && withAll <= usableHeight + 0.01f) {
                showChart = true
            } else if (appCount - 1 >= minApps &&
                fixed + (appCount - 1) * appRowHeightPx + chartHeightPx <= usableHeight + 0.01f
            ) {
                // 宁可少一行 Top 应用，也保住 24 小时分布。
                appCount -= 1
                showChart = true
            }
        }

        // 图表吃掉剩余高度（至少 30dp），把平板卡片下半部分真正利用起来。
        val dynamicChartHeightPx = if (showChart) {
            (usableHeight - fixed - appCount * appRowHeightPx)
                .toInt().coerceAtLeast(chartHeightPx.toInt())
        } else {
            chartHeightPx.toInt()
        }
        // 没有图表（小时数据全 0、关闭图表或紧凑高度）时，把剩余高度摊给 Top 应用行。
        var finalAppRowHeightPx = appRowHeightPx
        if (!showChart && appCount > 0) {
            val available = usableHeight - fixed
            val perRow = available / appCount
            finalAppRowHeightPx = minOf(
                maxOf(appRowHeightPx, perRow),
                dp(96f, density),
            )
        }
        val usedHeight = fixed + appCount * finalAppRowHeightPx +
            if (showChart) dynamicChartHeightPx.toFloat() else 0f
        val showFooter = usedHeight + footerHeightPx <= usableHeight + 0.01f
        val apps = snapshot.apps.take(appCount).map { app ->
            UsageAppRowPlan(
                label = app.label,
                duration = UsageWidgetFormat.duration(app.seconds),
                shareText = UsageWidgetFormat.percent(app.share),
                shareLevel = (app.share * 10000).roundToInt().coerceIn(0, 10000),
            )
        }
        val chart = UsageChartPlan(
            visible = showChart,
            levels = snapshot.hourly.map { value ->
                if (maxHour <= 0) 0 else (value.toLong() * 10000 / maxHour).toInt().coerceIn(0, 10000)
            },
            screenLevels = snapshot.screenHourly.map { value ->
                (value.toLong() * 10000 / 3600).toInt().coerceIn(0, 10000)
            },
            description = "24 小时亮屏与应用前台分布",
        )
        val coveragePartial = snapshot.screenCoverage != "full"
        val description = buildString {
            append(title).append("，亮屏 ").append(screenOnText)
            if (showSecondary) append("，").append(request.labels.appForeground(appText))
            if (showOff) append("，").append(request.labels.screenOff(offText.orEmpty()))
            if (apps.isNotEmpty()) {
                append("；").append(request.labels.topApps).append("：")
                append(apps.take(3).joinToString("，") { "${it.label} ${it.duration}" })
            }
            if (coveragePartial) append("，").append(request.labels.partial)
        }
        return UsageWidgetPlan(
            sizeClass = request.sizeClass,
            theme = request.theme,
            colors = colors,
            state = UsageWidgetState.DATA,
            title = title,
            date = date,
            screenOn = screenOnText,
            appForeground = if (showSecondary) request.labels.appForeground(appText) else null,
            screenOff = if (showOff && offText != null) request.labels.screenOff(offText) else null,
            apps = apps,
            chart = chart,
            message = null,
            hint = null,
            footer = if (showFooter) {
                if (coveragePartial) {
                    "${request.labels.partial} · ${request.labels.footer}"
                } else {
                    request.labels.footer
                }
            } else {
                null
            },
            metrics = planMetrics.copy(
                chartHeightPx = dynamicChartHeightPx,
                appRowHeightPx = finalAppRowHeightPx.toInt(),
            ),
            contentDescription = description,
        )
    }

    private fun px(dp: Int, density: Float): Int = Math.round(dp * density)

    private fun dp(value: Float, density: Float): Float = value * density
}
