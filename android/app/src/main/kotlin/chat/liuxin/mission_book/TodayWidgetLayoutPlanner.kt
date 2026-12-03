package chat.liuxin.mission_book

import kotlin.math.roundToInt

/**
 * 尺寸类别与 provider 一一对应；public 因为它出现在 provider 构造参数上，
 * 其余规划器类型保持 internal。
 */
enum class WidgetSizeClass(val wire: String) {
    BAR("bar"),
    SMALL("small"),
    MEDIUM("medium"),
    LARGE("large"),
    ;

    companion object {
        fun fromWire(value: String?): WidgetSizeClass? = entries.firstOrNull { it.wire == value }
    }
}

/** 快照状态：没有当日快照是「等待同步」，有快照但零项才是真空日。 */
internal enum class WidgetSnapshotState { WAITING, EMPTY, DATA }

/** 一条待显示任务；文字与阶段都由快照方提供，规划器不查库、不推算。 */
internal data class WidgetItem(
    val id: String,
    val title: String,
    val startText: String?,
    val endText: String?,
    val statusText: String?,
    val flexibleTime: Boolean,
    val currentSlot: Boolean,
    val progressText: String?,
    val locationText: String? = null,
    /** 语义色调：active=进行中，attention=暂停/待确认，muted=已结束，neutral=待开始。 */
    val statusTone: String = STATUS_TONE_NEUTRAL,
) {
    companion object {
        const val STATUS_TONE_ACTIVE = "active"
        const val STATUS_TONE_ATTENTION = "attention"
        const val STATUS_TONE_MUTED = "muted"
        const val STATUS_TONE_NEUTRAL = "neutral"

        /** 快照阶段 → 色调；未知阶段按中性处理，不改变阶段文字本身。 */
        fun toneForPhase(phase: String): String = when (phase) {
            "running" -> STATUS_TONE_ACTIVE
            "paused", "reportPending", "evidencePending" -> STATUS_TONE_ATTENTION
            "closed", "cancelled" -> STATUS_TONE_MUTED
            else -> STATUS_TONE_NEUTRAL
        }
    }
}

/**
 * 字体度量抽象：Android 用 `TextPaint` + `TypedValue.deriveDimension`（API 34+ 非线性缩放）实现，
 * 单测用可控的近似实现。单位统一为 px。
 */
internal interface WidgetTextMetrics {
    fun textWidthPx(text: String, sizeSp: Int): Float

    fun lineHeightPx(sizeSp: Int): Float
}

/**
 * 契约第 3 节的颜色角色，ARGB。规划器只选角色，不做动态取色。
 *
 * [accentText] 是落在普通表面上的强调文字（森林绿系）；
 * [accentSurface] 是柑橘强调面，只配 [onAccent] 深色文字，二者对比度固定。
 */
internal data class WidgetColors(
    val surface: Int,
    val content: Int,
    val rowSurface: Int,
    val spine: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val accentText: Int,
    val accentSurface: Int,
    val onAccent: Int,
    val warn: Int,
    val hairline: Int,
)

/**
 * 已本地化的文案与格式。Android 从资源构造，单测直接给字面量。
 *
 * [more] 生成尾部「另有 N 项」；[count] 生成头部「+N」；[timeRange] 生成「开始–结束」；
 * [metaJoin] 把时间与阶段拼成一行辅助信息。
 */
internal class WidgetLabels(
    val title: String,
    val date: String,
    val waiting: String,
    val empty: String,
    val open: String,
    val untitled: String,
    val flexible: String,
    val more: (Int) -> String,
    val count: (Int) -> String,
    val timeRange: (String, String) -> String,
    val metaJoin: (String, String) -> String,
    val tomorrow: (Int) -> String = { "明日 · $it 项" },
    val stats: (Int, Int) -> String = { done, total -> "今日已完成 $done / $total" },
)

internal data class WidgetRowPlan(
    val id: String,
    val time: String?,
    val title: String,
    val status: String?,
    val showTime: Boolean,
    val showStatus: Boolean,
    val titleMaxLines: Int,
    val progress: String?,
    val currentSlot: Boolean,
    val contentDescription: String,
    val location: String? = null,
    val statusTone: String = WidgetItem.STATUS_TONE_NEUTRAL,
)

internal data class WidgetHeaderPlan(
    val visible: Boolean,
    val left: String,
    /** 关闭日期时为空串；渲染层据此隐藏日期槽。 */
    val right: String,
    /** 只有「头部 +N」这一种计数会放在题头。 */
    val count: String?,
)

internal data class WidgetFooterPlan(
    /** 只有尾部「另有 N 项」是可点尾部；头部计数时 `visible=false` 但 [kind] 仍是 `headerCount`。 */
    val visible: Boolean,
    val kind: String,
    val text: String?,
)

internal data class WidgetPlanMetrics(
    val horizontalPaddingDp: Int,
    val verticalPaddingDp: Int,
    val rowPaddingDp: Int,
    val rowGapDp: Int,
    val radiusDp: Int,
    val headerSp: Int,
    val taskSp: Int,
    val metaSp: Int,
    val headerHeightDp: Int,
    val footerHeightDp: Int,
    val rowHeightDp: Int,
    val horizontalPaddingPx: Int,
    val verticalPaddingPx: Int,
    val rowPaddingPx: Int,
    val rowGapPx: Int,
    val headerHeightPx: Int,
    val footerHeightPx: Int,
    val rowHeightPx: Int,
    val rowStartInsetPx: Int,
    val rowEndInsetPx: Int,
    /** 行内容需要额外增加的上下留白（px，单边），用于在宿主忽略固定行高时把行撑到规划高度。 */
    val rowExtraPaddingPx: Int = 0,
)

internal data class WidgetPlan(
    val sizeClass: WidgetSizeClass,
    val style: String,
    /** 已解析的 `light` / `dark`（`system` 由调用方按系统夜间模式解析后再传入）。 */
    val theme: String,
    val colors: WidgetColors,
    val metrics: WidgetPlanMetrics,
    val header: WidgetHeaderPlan,
    val rows: List<WidgetRowPlan>,
    val footer: WidgetFooterPlan,
    val empty: String,
    val overflow: String,
    /** `stack`（标题 + 辅助信息上下）或 `triSlot`（时间—任务—状态三槽）。 */
    val rowLayout: String,
    val spineVisible: Boolean,
    val dividerVisible: Boolean,
    /** 今日任务已全部展示且有明日快照时的次级摘要；不占任务行。 */
    val tomorrow: String? = null,
) {
    val visibleRowCount: Int get() = rows.size

    companion object {
        const val EMPTY_NONE = "none"
        const val EMPTY_WAITING = "waiting"
        const val EMPTY_EMPTY = "empty"

        const val OVERFLOW_NONE = "none"
        const val OVERFLOW_TIGHT = "tight"
        const val OVERFLOW_HEADER_ONLY = "headerOnly"

        const val FOOTER_NONE = "none"
        const val FOOTER_MORE = "more"
        const val FOOTER_HEADER_COUNT = "headerCount"

        const val ROW_LAYOUT_STACKED = "stacked"
        const val ROW_LAYOUT_WIDE = "wide"
        const val ROW_LAYOUT_BAR = "bar"

        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
    }
}

internal data class WidgetTwoColumnRequest(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val textMetrics: WidgetTextMetrics,
    val appearance: TodayWidgetAppearance,
    val theme: String,
    val leftState: WidgetSnapshotState,
    val leftItems: List<WidgetItem>,
    val leftTotal: Int,
    val leftLabels: WidgetLabels,
    val rightState: WidgetSnapshotState,
    val rightItems: List<WidgetItem>,
    val rightTotal: Int,
    val rightLabels: WidgetLabels,
    val statsText: String,
)

internal data class WidgetTwoColumnPlan(
    val left: WidgetPlan,
    val right: WidgetPlan,
    val statsText: String,
    val contentDescription: String,
)

/** 4×4 级别：左栏今日任务，右栏明日预览 + 今日完成统计。两栏都复用同一纯规划器。 */
internal object TodayWidgetTwoColumnPlanner {
    private const val LEFT_WEIGHT = 0.56f
    private const val COLUMN_GAP_DP = 12f
    private const val STATS_HEIGHT_DP = 20f

    fun plan(request: WidgetTwoColumnRequest): WidgetTwoColumnPlan {
        val density = request.density
        val hPad = Math.round(request.appearance.horizontalPaddingDp * density)
        val vPad = Math.round(request.appearance.verticalPaddingDp * density)
        val usableWidth = (request.widthPx - 2 * hPad).coerceAtLeast(1)
        val usableHeight = (request.heightPx - 2 * vPad).coerceAtLeast(1)
        val gap = Math.round(COLUMN_GAP_DP * density)
        val leftWidth = ((usableWidth - gap) * LEFT_WEIGHT).toInt().coerceAtLeast(1)
        val rightWidth = (usableWidth - gap - leftWidth).coerceAtLeast(1)
        val statsHeight = Math.round(STATS_HEIGHT_DP * density)
        val rightHeight = (usableHeight - statsHeight).coerceAtLeast(1)
        // 规划器入参是“含外侧留白”的整卡尺寸，这里把两栏目标可用宽高加回留白。
        val left = TodayWidgetLayoutPlanner.plan(
            WidgetPlanRequest(
                sizeClass = WidgetSizeClass.LARGE,
                widthPx = leftWidth + 2 * hPad,
                heightPx = usableHeight + 2 * vPad,
                density = density,
                textMetrics = request.textMetrics,
                appearance = request.appearance,
                state = request.leftState,
                items = request.leftItems,
                total = request.leftTotal,
                labels = request.leftLabels,
                theme = request.theme,
                compact = false,
                maxRowHeightDp = 120f,
            ),
        )
        val right = TodayWidgetLayoutPlanner.plan(
            WidgetPlanRequest(
                sizeClass = WidgetSizeClass.LARGE,
                widthPx = rightWidth + 2 * hPad,
                heightPx = rightHeight + 2 * vPad,
                density = density,
                textMetrics = request.textMetrics,
                appearance = request.appearance,
                state = request.rightState,
                items = request.rightItems,
                total = request.rightTotal,
                labels = request.rightLabels,
                theme = request.theme,
                compact = false,
                maxRowHeightDp = 120f,
            ),
        )
        val description = buildString {
            append("今日任务；")
            append(request.leftLabels.title)
            append("，").append(left.rows.size).append(" 项可见")
            append("；").append(request.statsText)
            append("；").append(request.rightLabels.title)
            if (right.rows.isNotEmpty()) {
                append("，").append(right.rows.take(3).joinToString("，") { it.title })
            } else {
                append("，").append(right.header.left)
            }
        }
        return WidgetTwoColumnPlan(left, right, request.statsText, description)
    }
}

internal data class WidgetPlanRequest(
    val sizeClass: WidgetSizeClass,
    /** Launcher 实际报出的可用宽（px），已含 Launcher 自己的内边距。 */
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val textMetrics: WidgetTextMetrics,
    val appearance: TodayWidgetAppearance,
    val state: WidgetSnapshotState,
    /** 快照里的条目（已按展示顺序、最多五条）；小号由调用方换成焦点条目。 */
    val items: List<WidgetItem>,
    /** 当日任务总数，用来算「另有 N 项」与头部 +N，不把上限当总数。 */
    val total: Int,
    val labels: WidgetLabels,
    /** 已解析主题：`light` / `dark`。 */
    val theme: String,
    /**
     * 实际尺寸退化为 2×2 级别时为 true：只保留一条焦点任务、任务名最多两行。
     * 由调用方按实例宽高判定，不再只按 provider 类型；大号缩到 2×2 时行为与小组件一致。
     */
    val compact: Boolean = sizeClass == WidgetSizeClass.SMALL,
    /** 明日总项数；内容不足时用一行「明日 · N 项」补位。 */
    val tomorrowTotal: Int = 0,
    /** 内容耗尽后单行可伸展的上限；两栏右栏允许更舒展。 */
    val maxRowHeightDp: Float = 72f,
)

/**
 * 桌面小组件的纯布局规划器：**先算再建**。
 *
 * 输入是尺寸（px）、密度、字体度量（由调用方按系统 `fontScale` 与非线性缩放构造）、外观、
 * 条目列表、快照状态与文案；输出一份 [WidgetPlan]。桌面 `RemoteViews` 与设置内预览共用这份计划，
 * 因此这里不引用任何 Android 类型，可以在 JVM 单测覆盖容量、样式、字段开关和条数。
 *
 * 契约见 `docs/设计/小组件外观契约v2.md` 2.4 与 `docs/设计/桌面小组件与平板工作区改版计划.md` 4.2。
 * 关键约定：
 * - 容量先扣外侧上下留白，题头 `24dp`、尾部 `20dp` 是测量下限，字体变大可增高；
 * - 行高按实际字体度量 + 行内上下留白，触控下限 `32dp`（不减少行数且不隐藏尾部时才补到 `48dp`）；
 * - 从大到小逐个尝试 `n`，同一 `n` 先试尾部「另有 N 项」，尾部会挤掉一行而题头装得下时改用头部「+N」；
 * - 小号始终最多一行；中/大取 `min(rowLimit, 容量, 快照条数)`；
 * - `timeMode=range` 放不下先降级为开始时间，再不足优先保留阶段；不改保存值；
 * - 自选任务不填假时间；不按墙钟重算阶段（阶段文字由快照方给出）。
 */
internal object TodayWidgetLayoutPlanner {
    private const val HEADER_MIN_DP = 24f
    private const val FOOTER_MIN_DP = 20f
    private const val ROW_TOUCH_MIN_DP = 32f
    private const val ROW_TOUCH_COMFORT_DP = 48f
    private const val TRISLOT_MIN_WIDTH_DP = 220f
    private const val TRISLOT_TITLE_DP = 160f
    private const val ROW_START_INSET_DP = 2f
    private const val ROW_END_INSET_DP = 2f
    private const val SPINE_WIDTH_DP = 3f
    private const val SPINE_GAP_DP = 6f
    private const val META_GAP_DP = 2f
    private const val SLOT_GAP_DP = 6f
    private const val HEADER_SLOT_GAP_DP = 6f

    /**
     * 契约第 3 节的明亮/深色令牌，与 `lib/core/theme/colors.dart` 同源：
     * 暖白/深中性外底、白色/深卡片面、森林绿文字强调、柑橘强调面 + 深色 onAccent。
     */
    private val lightColors = WidgetColors(
        surface = 0xFFF7F8F5.toInt(),
        content = 0xFFFFFFFF.toInt(),
        rowSurface = 0xFFF0F2EE.toInt(),
        spine = 0xFF244D3D.toInt(),
        primaryText = 0xFF282E2A.toInt(),
        secondaryText = 0xFF626A64.toInt(),
        accentText = 0xFF244D3D.toInt(),
        accentSurface = 0xFFD9F28B.toInt(),
        onAccent = 0xFF282E2A.toInt(),
        warn = 0xFF805D28.toInt(),
        hairline = 0xFFE0E5DD.toInt(),
    )
    private val darkColors = WidgetColors(
        surface = 0xFF121513.toInt(),
        content = 0xFF1B211D.toInt(),
        rowSurface = 0xFF252B26.toInt(),
        spine = 0xFFA8CFB8.toInt(),
        primaryText = 0xFFE7EBE6.toInt(),
        secondaryText = 0xFFA2AAA3.toInt(),
        accentText = 0xFFA8CFB8.toInt(),
        accentSurface = 0xFFD9F28B.toInt(),
        onAccent = 0xFF12231A.toInt(),
        warn = 0xFFDAB879.toInt(),
        hairline = 0xFF333A34.toInt(),
    )

    fun colors(theme: String): WidgetColors =
        if (theme == WidgetPlan.THEME_DARK) darkColors else lightColors

    /**
     * 2×1 固定摘要条：日期 / 下一任务 / 剩余数，一行内完成。
     * 仍返回同一 [WidgetPlan]，渲染层只按 [WidgetPlan.ROW_LAYOUT_BAR] 换布局。
     */
    fun planBar(request: WidgetPlanRequest): WidgetPlan {
        val density = request.density
        val colors = colors(request.theme)
        val hasData = request.state == WidgetSnapshotState.DATA && request.items.isNotEmpty()
        val title = when {
            request.state == WidgetSnapshotState.WAITING -> request.labels.waiting
            request.state == WidgetSnapshotState.EMPTY || !hasData -> request.labels.empty
            else -> request.items.first().title.ifBlank { request.labels.untitled }
        }
        val remaining = (request.total - 1).coerceAtLeast(0)
        val metrics = WidgetPlanMetrics(
            horizontalPaddingDp = 10,
            verticalPaddingDp = 4,
            rowPaddingDp = 0,
            rowGapDp = 0,
            radiusDp = request.appearance.radiusDp,
            headerSp = 12,
            taskSp = 12,
            metaSp = 11,
            headerHeightDp = 0,
            footerHeightDp = 0,
            rowHeightDp = 0,
            horizontalPaddingPx = Math.round(10 * density),
            verticalPaddingPx = Math.round(4 * density),
            rowPaddingPx = 0,
            rowGapPx = 0,
            headerHeightPx = 0,
            footerHeightPx = 0,
            rowHeightPx = 0,
            rowStartInsetPx = 0,
            rowEndInsetPx = 0,
        )
        return WidgetPlan(
            sizeClass = request.sizeClass,
            style = request.appearance.style,
            theme = request.theme,
            colors = colors,
            metrics = metrics,
            header = WidgetHeaderPlan(
                visible = true,
                left = title,
                right = request.labels.date,
                count = if (hasData && remaining > 0) request.labels.count(remaining) else null,
            ),
            rows = emptyList(),
            footer = WidgetFooterPlan(false, WidgetPlan.FOOTER_NONE, null),
            empty = when {
                request.state == WidgetSnapshotState.WAITING -> WidgetPlan.EMPTY_WAITING
                request.state == WidgetSnapshotState.EMPTY || !hasData -> WidgetPlan.EMPTY_EMPTY
                else -> WidgetPlan.EMPTY_NONE
            },
            overflow = WidgetPlan.OVERFLOW_NONE,
            rowLayout = WidgetPlan.ROW_LAYOUT_BAR,
            spineVisible = false,
            dividerVisible = false,
        )
    }

    fun plan(request: WidgetPlanRequest): WidgetPlan {
        val appearance = request.appearance
        val metrics = request.textMetrics
        val density = request.density
        val colors = colors(request.theme)
        val horizontalPaddingPx = px(appearance.horizontalPaddingDp, density)
        val verticalPaddingPx = px(appearance.verticalPaddingDp, density)
        val rowPaddingPx = px(appearance.rowPaddingDp, density)
        val rowGapPx = px(appearance.rowGapDp, density)
        val usableWidth = (request.widthPx - 2 * horizontalPaddingPx).coerceAtLeast(1).toFloat()
        val usableHeight = (request.heightPx - 2 * verticalPaddingPx).coerceAtLeast(1)
        // 题头/尾部先按测量下限预留；系统字号变大时按真实字体度量增高，而不是压字。
        val headerHeightPx = maxOf(
            dp(HEADER_MIN_DP, density),
            maxOf(
                metrics.lineHeightPx(appearance.headerSp),
                metrics.lineHeightPx(appearance.metaSp),
                // 头部 +N 是带 2dp 上下内边距的柑橘 chip，字号大时要按 chip 高度预留。
                metrics.lineHeightPx(appearance.metaSp) + dp(4f, density),
            ),
        )
        val footerHeightPx = maxOf(dp(FOOTER_MIN_DP, density), metrics.lineHeightPx(appearance.metaSp))

        // 契约 2.4：index 使用左书脊，timeline 使用时间轨；两者都不用行分隔线。
        // paper/minimal 不铺行底并保留缩进分隔线。
        val spineVisible = appearance.style == TodayWidgetAppearance.STYLE_INDEX ||
            appearance.style == TodayWidgetAppearance.STYLE_TIMELINE
        val dividerVisible = appearance.style != TodayWidgetAppearance.STYLE_INDEX &&
            appearance.style != TodayWidgetAppearance.STYLE_TIMELINE
        val rowStartInsetPx = if (spineVisible) {
            px(SPINE_WIDTH_DP.roundToInt() + SPINE_GAP_DP.roundToInt(), density)
        } else {
            px(ROW_START_INSET_DP.roundToInt(), density)
        }
        val rowEndInsetPx = px(ROW_END_INSET_DP.roundToInt(), density)
        val rowInnerWidth = (usableWidth - rowStartInsetPx - rowEndInsetPx).coerceAtLeast(1f)

        // 2×2 电话尺寸同时有地点时只给标题一行，避免 24dp 题头 + 三行内容顶出卡片。
        val titleMaxLines = if (request.compact) {
            if (request.items.any { !it.locationText.isNullOrBlank() }) 1 else 2
        } else {
            1
        }
        val slotChoice = chooseSlots(request, usableWidth, rowInnerWidth, titleMaxLines)
        val timeMode = slotChoice.timeMode
        val hasMetaLine = appearance.showDetails &&
            (timeMode != TodayWidgetAppearance.TIME_NONE || appearance.showStatus)
        val rowHeight = rowHeight(
            layout = slotChoice.layout,
            metrics = metrics,
            appearance = appearance,
            titleMaxLines = titleMaxLines,
            hasMetaLine = hasMetaLine,
            hasLocationLine = appearance.showDetails && request.items.any { !it.locationText.isNullOrBlank() },
            rowPaddingPx = rowPaddingPx,
            density = density,
        )

        val metricsPlan = WidgetPlanMetrics(
            horizontalPaddingDp = appearance.horizontalPaddingDp,
            verticalPaddingDp = appearance.verticalPaddingDp,
            rowPaddingDp = appearance.rowPaddingDp,
            rowGapDp = appearance.rowGapDp,
            radiusDp = appearance.radiusDp,
            headerSp = appearance.headerSp,
            taskSp = appearance.taskSp,
            metaSp = appearance.metaSp,
            headerHeightDp = dpInt(headerHeightPx, density),
            footerHeightDp = dpInt(footerHeightPx, density),
            rowHeightDp = dpInt(rowHeight, density),
            horizontalPaddingPx = horizontalPaddingPx,
            verticalPaddingPx = verticalPaddingPx,
            rowPaddingPx = rowPaddingPx,
            rowGapPx = rowGapPx,
            headerHeightPx = headerHeightPx.toInt(),
            footerHeightPx = footerHeightPx.toInt(),
            rowHeightPx = rowHeight.toInt(),
            rowStartInsetPx = rowStartInsetPx,
            rowEndInsetPx = rowEndInsetPx,
        )

        val headerWidths = HeaderWidths(
            left = metrics.textWidthPx(request.labels.title, appearance.headerSp),
            right = if (appearance.showDate) {
                metrics.textWidthPx(request.labels.date, appearance.metaSp)
            } else {
                0f
            },
            gap = dp(HEADER_SLOT_GAP_DP, density),
        )

        if (request.state != WidgetSnapshotState.DATA || request.items.isEmpty()) {
            val empty = if (request.state == WidgetSnapshotState.WAITING) {
                WidgetPlan.EMPTY_WAITING
            } else {
                WidgetPlan.EMPTY_EMPTY
            }
            return WidgetPlan(
                sizeClass = request.sizeClass,
                style = appearance.style,
                theme = request.theme,
                colors = colors,
                metrics = metricsPlan,
                header = header(request, count = null),
                rows = emptyList(),
                footer = WidgetFooterPlan(false, WidgetPlan.FOOTER_NONE, null),
                empty = empty,
                overflow = WidgetPlan.OVERFLOW_NONE,
                rowLayout = slotChoice.layout,
                spineVisible = spineVisible,
                dividerVisible = dividerVisible,
            )
        }

        fun fits(rowCount: Int, withFooter: Boolean, height: Float = rowHeight): Boolean {
            if (rowCount <= 0) return true
            var required = headerHeightPx + rowCount * height + (rowCount - 1) * rowGapPx
            if (withFooter) required += rowGapPx + footerHeightPx
            return required <= usableHeight + 0.01f
        }

        fun headerFitsCount(countText: String): Boolean {
            // chip 左右各 6dp 内边距要一起计入，否则窄卡会把日期挤出题头。
            val countWidth = metrics.textWidthPx(countText, appearance.metaSp) +
                dp(12f, density)
            var required = headerWidths.left + headerWidths.gap + countWidth
            if (headerWidths.right > 0f) required += headerWidths.right + headerWidths.gap
            return required <= usableWidth + 0.01f
        }

        val rowCapacity = minOf(
            appearance.rowLimit,
            request.items.size,
            if (request.compact) 1 else Int.MAX_VALUE,
        )

        var visibleRows = 0
        var footerKind = WidgetPlan.FOOTER_NONE
        var footerText: String? = null
        for (candidate in rowCapacity downTo 1) {
            val hidden = (request.total - candidate).coerceAtLeast(0)
            val wantsCount = hidden > 0
            if (wantsCount && appearance.showMore && fits(candidate, withFooter = true)) {
                visibleRows = candidate
                footerKind = WidgetPlan.FOOTER_MORE
                footerText = request.labels.more(hidden)
                break
            }
            if (fits(candidate, withFooter = false)) {
                visibleRows = candidate
                if (wantsCount && appearance.showMore) {
                    // 尾部会挤掉一行，题头装得下就改成头部 +N；装不下则不显示计数。
                    val countText = request.labels.count(hidden)
                    if (headerFitsCount(countText)) {
                        footerKind = WidgetPlan.FOOTER_HEADER_COUNT
                        footerText = countText
                    }
                }
                break
            }
        }
        if (visibleRows <= 0) {
            // 连一整行都放不下时只留可点题头入口，不硬塞行，也不假装是空日。
            return WidgetPlan(
                sizeClass = request.sizeClass,
                style = appearance.style,
                theme = request.theme,
                colors = colors,
                metrics = metricsPlan,
                header = header(request, count = null),
                rows = emptyList(),
                footer = WidgetFooterPlan(false, WidgetPlan.FOOTER_NONE, null),
                empty = WidgetPlan.EMPTY_NONE,
                overflow = WidgetPlan.OVERFLOW_HEADER_ONLY,
                rowLayout = slotChoice.layout,
                spineVisible = spineVisible,
                dividerVisible = dividerVisible,
            )
        }

        // 内容已全部展示且仍有余量时，用「明日 · N 项」补一行次级信息，再按剩余高度
        // 把行高摊开（上限 72dp），避免平板上大片空白。仍有隐藏任务时保持紧凑行。
        val hiddenToday = (request.total - visibleRows).coerceAtLeast(0)
        val contentExhausted = visibleRows >= request.items.size
        var tomorrowText: String? = null
        var tomorrowReserved = 0f
        if (contentExhausted && hiddenToday == 0 && request.tomorrowTotal > 0 &&
            footerKind != WidgetPlan.FOOTER_MORE
        ) {
            val tomorrowHeight = maxOf(dp(18f, density), metrics.lineHeightPx(appearance.metaSp))
            val without = headerHeightPx + visibleRows * rowHeight + (visibleRows - 1) * rowGapPx
            if (without + rowGapPx + tomorrowHeight <= usableHeight + 0.01f) {
                tomorrowText = request.labels.tomorrow(request.tomorrowTotal)
                tomorrowReserved = rowGapPx + tomorrowHeight
            }
        }
        val comfortableRowHeight = maxOf(rowHeight, dp(ROW_TOUCH_COMFORT_DP, density))
        val footerReserved = if (footerKind == WidgetPlan.FOOTER_MORE) {
            rowGapPx + footerHeightPx
        } else {
            0f
        }
        val availableForRows = usableHeight - headerHeightPx - footerReserved - tomorrowReserved
        val perRow = if (visibleRows > 0) {
            (availableForRows - (visibleRows - 1) * rowGapPx) / visibleRows
        } else {
            rowHeight
        }
        val finalRowHeight = if (contentExhausted && hiddenToday == 0 && perRow > comfortableRowHeight) {
            minOf(perRow, dp(request.maxRowHeightDp, density))
        } else if (
            comfortableRowHeight > rowHeight &&
            fits(visibleRows, withFooter = footerKind == WidgetPlan.FOOTER_MORE, height = comfortableRowHeight)
        ) {
            comfortableRowHeight
        } else {
            rowHeight
        }

        val rows = request.items.take(visibleRows).map { item ->
            row(
                item = item,
                appearance = appearance,
                labels = request.labels,
                layout = slotChoice.layout,
                timeMode = timeMode,
                titleMaxLines = if (slotChoice.layout == WidgetPlan.ROW_LAYOUT_WIDE) 1 else titleMaxLines,
            )
        }
        val hidden = (request.total - visibleRows).coerceAtLeast(0)
        val overflow = when {
            footerKind == WidgetPlan.FOOTER_HEADER_COUNT -> WidgetPlan.OVERFLOW_TIGHT
            hidden > 0 && footerKind == WidgetPlan.FOOTER_NONE -> WidgetPlan.OVERFLOW_TIGHT
            visibleRows < rowCapacity -> WidgetPlan.OVERFLOW_TIGHT
            else -> WidgetPlan.OVERFLOW_NONE
        }
        return WidgetPlan(
            sizeClass = request.sizeClass,
            style = appearance.style,
            theme = request.theme,
            colors = colors,
            metrics = metricsPlan.copy(
                rowHeightPx = finalRowHeight.toInt(),
                rowHeightDp = dpInt(finalRowHeight, density),
                rowExtraPaddingPx = ((finalRowHeight - rowHeight) / 2f)
                    .roundToInt().coerceAtLeast(0),
            ),
            header = header(
                request,
                count = if (footerKind == WidgetPlan.FOOTER_HEADER_COUNT) footerText else null,
            ),
            rows = rows,
            footer = WidgetFooterPlan(
                visible = footerKind == WidgetPlan.FOOTER_MORE,
                kind = footerKind,
                text = if (footerKind == WidgetPlan.FOOTER_MORE) footerText else null,
            ),
            empty = WidgetPlan.EMPTY_NONE,
            overflow = overflow,
            rowLayout = slotChoice.layout,
            spineVisible = spineVisible,
            dividerVisible = dividerVisible,
            tomorrow = tomorrowText,
        )
    }

    private data class HeaderWidths(val left: Float, val right: Float, val gap: Float)

    private data class SlotChoice(val layout: String, val timeMode: String)

    /**
     * 宽槽判定：可用宽 ≥ `220dp` **且** 时间/状态槽之外还能给任务名槽它需要的宽度
     * （需要量按实际字体度量算，最多按 `160dp` 计）。任何一条不满足就回退上下布局。
     *
     * 时间文字按「开始–结束」先试；放不下先降级为开始时间；再不足优先保留阶段（隐藏时间）。
     */
    private fun chooseSlots(
        request: WidgetPlanRequest,
        usableWidth: Float,
        rowInnerWidth: Float,
        titleMaxLines: Int,
    ): SlotChoice {
        val appearance = request.appearance
        val labels = request.labels
        if (!appearance.showDetails || request.items.isEmpty()) {
            // 关闭详情时只显示任务名，三槽没有意义；空态也没有行可排。
            return SlotChoice(WidgetPlan.ROW_LAYOUT_STACKED, TodayWidgetAppearance.TIME_NONE)
        }
        // 契约的「可用宽」指扣掉外侧左右留白后、行内边距之前的宽度。
        val wideEnough = usableWidth >= dp(TRISLOT_MIN_WIDTH_DP, request.density)
        if (!wideEnough || request.compact) {
            return SlotChoice(WidgetPlan.ROW_LAYOUT_STACKED, stackedTimeMode(request, rowInnerWidth))
        }
        val titleNeed = minOf(
            dp(TRISLOT_TITLE_DP, request.density),
            request.items.maxOfOrNull {
                request.textMetrics.textWidthPx(it.title.ifBlank { labels.untitled }, appearance.taskSp)
            } ?: 0f,
        )
        val statusWidth = if (appearance.showStatus) {
            request.items.maxOfOrNull {
                request.textMetrics.textWidthPx(it.statusText.orEmpty(), appearance.metaSp)
            } ?: 0f
        } else {
            0f
        }
        val slotGap = dp(SLOT_GAP_DP, request.density)
        val timeModes = when (appearance.timeMode) {
            TodayWidgetAppearance.TIME_RANGE -> listOf(
                TodayWidgetAppearance.TIME_RANGE,
                TodayWidgetAppearance.TIME_START,
            )
            TodayWidgetAppearance.TIME_START -> listOf(TodayWidgetAppearance.TIME_START)
            else -> listOf(TodayWidgetAppearance.TIME_NONE)
        }
        for (mode in timeModes) {
            val timeWidth = if (mode == TodayWidgetAppearance.TIME_NONE) {
                0f
            } else {
                request.items.maxOfOrNull { item ->
                    request.textMetrics.textWidthPx(
                        timeText(item, mode, labels).orEmpty(), appearance.metaSp,
                    )
                } ?: 0f
            }
            val gaps = (if (timeWidth > 0f) slotGap else 0f) + (if (statusWidth > 0f) slotGap else 0f)
            val titleWidth = rowInnerWidth - timeWidth - statusWidth - gaps
            // 时间槽存在时，任务名槽至少要有它需要的宽度（不超过 160dp）才算宽槽成立。
            if (titleWidth >= titleNeed && titleWidth > 0f) {
                return SlotChoice(WidgetPlan.ROW_LAYOUT_WIDE, mode)
            }
        }
        return SlotChoice(WidgetPlan.ROW_LAYOUT_STACKED, stackedTimeMode(request, rowInnerWidth))
    }

    /** 上下布局只有一行辅助信息：范围放不下先降级开始时间，再不足保留阶段。 */
    private fun stackedTimeMode(request: WidgetPlanRequest, rowInnerWidth: Float): String {
        val appearance = request.appearance
        if (!appearance.showDetails || appearance.timeMode == TodayWidgetAppearance.TIME_NONE) {
            return TodayWidgetAppearance.TIME_NONE
        }
        if (appearance.timeMode != TodayWidgetAppearance.TIME_RANGE) {
            return TodayWidgetAppearance.TIME_START
        }
        fun tooWide(mode: String): Boolean = request.items.any { item ->
            val time = timeText(item, mode, request.labels).orEmpty()
            val status = if (appearance.showStatus) item.statusText.orEmpty() else ""
            val text = when {
                time.isNotEmpty() && status.isNotEmpty() -> request.labels.metaJoin(time, status)
                else -> time + status
            }
            request.textMetrics.textWidthPx(text, appearance.metaSp) > rowInnerWidth
        }
        return when {
            !tooWide(TodayWidgetAppearance.TIME_RANGE) -> TodayWidgetAppearance.TIME_RANGE
            !tooWide(TodayWidgetAppearance.TIME_START) -> TodayWidgetAppearance.TIME_START
            // 阶段已关闭时优先保留时间（宁可省略号），不把辅助信息整行清空。
            appearance.showStatus -> TodayWidgetAppearance.TIME_NONE
            else -> TodayWidgetAppearance.TIME_START
        }
    }

    private fun rowHeight(
        layout: String,
        metrics: WidgetTextMetrics,
        appearance: TodayWidgetAppearance,
        titleMaxLines: Int,
        hasMetaLine: Boolean,
        hasLocationLine: Boolean,
        rowPaddingPx: Int,
        density: Float,
    ): Float {
        val verticalPadding = rowPaddingPx * 2f
        val content = if (layout == WidgetPlan.ROW_LAYOUT_WIDE) {
            // 宽行中间列是标题 + 地点两行；时间/状态在左右两侧垂直居中。
            val titleAndLocation = metrics.lineHeightPx(appearance.taskSp) +
                (if (hasLocationLine) {
                    metrics.lineHeightPx(appearance.metaSp) + dp(META_GAP_DP, density)
                } else {
                    0f
                })
            maxOf(
                titleAndLocation,
                if (hasMetaLine) metrics.lineHeightPx(appearance.metaSp) else 0f,
            ) + verticalPadding
        } else {
            titleMaxLines * metrics.lineHeightPx(appearance.taskSp) +
                (if (hasMetaLine) metrics.lineHeightPx(appearance.metaSp) + dp(META_GAP_DP, density) else 0f) +
                (if (hasLocationLine) metrics.lineHeightPx(appearance.metaSp) + dp(META_GAP_DP, density) else 0f) +
                verticalPadding
        }
        return maxOf(content, dp(ROW_TOUCH_MIN_DP, density))
    }

    private fun row(
        item: WidgetItem,
        appearance: TodayWidgetAppearance,
        labels: WidgetLabels,
        layout: String,
        timeMode: String,
        titleMaxLines: Int,
    ): WidgetRowPlan {
        val title = item.title.ifBlank { labels.untitled }
        val time = if (appearance.showDetails) timeText(item, timeMode, labels) else null
        val status = if (appearance.showDetails && appearance.showStatus) item.statusText else null
        val location = if (appearance.showDetails) item.locationText?.takeIf { it.isNotBlank() } else null
        val description = buildList {
            add(title)
            if (location != null) add(location)
            if (!time.isNullOrEmpty()) add(time)
            if (!status.isNullOrEmpty()) add(status)
        }.joinToString(", ")
        return WidgetRowPlan(
            id = item.id,
            time = time,
            title = title,
            status = status,
            showTime = !time.isNullOrEmpty(),
            showStatus = !status.isNullOrEmpty(),
            titleMaxLines = titleMaxLines,
            // 进度文案只给当前时段行，桌面 RemoteViews 不新增控件，预览按契约绘制。
            progress = if (item.currentSlot) item.progressText else null,
            currentSlot = item.currentSlot,
            contentDescription = description,
            location = location,
            statusTone = item.statusTone,
        )
    }

    /** 时间文案：`none` 不显示；自选/无开始时间显示「自选时间」，不填假时间。 */
    private fun timeText(item: WidgetItem, mode: String, labels: WidgetLabels): String? {
        if (mode == TodayWidgetAppearance.TIME_NONE) return null
        val start = item.startText
        if (item.flexibleTime || start.isNullOrEmpty()) return labels.flexible
        val end = item.endText
        if (mode == TodayWidgetAppearance.TIME_RANGE && !end.isNullOrEmpty() && end != start) {
            return labels.timeRange(start, end)
        }
        return start
    }

    private fun header(request: WidgetPlanRequest, count: String?): WidgetHeaderPlan = WidgetHeaderPlan(
        visible = true,
        left = request.labels.title,
        right = if (request.appearance.showDate) request.labels.date else "",
        count = count,
    )

    private fun px(dp: Int, density: Float): Int = Math.round(dp * density)

    private fun dp(value: Float, density: Float): Float = value * density

    private fun dpInt(px: Float, density: Float): Int = Math.round(px / density)
}

/**
 * `previewAppearance` 回执的纯组装：把同一份 [WidgetPlan] 投影成契约 2.4 的字段集合。
 *
 * 放在纯 Kotlin 里是为了让键名、枚举字符串、`rowLayout` 映射与行字段都能在 JVM 单测对拍；
 * Android 侧只补充尺寸来源与示例快照，不在这里推导版式或颜色。
 */
internal object TodayWidgetPreviewPayload {
    fun build(
        plan: WidgetPlan,
        sizeClass: WidgetSizeClass,
        sizeSource: String,
        widthDp: Int,
        heightDp: Int,
    ): Map<String, Any?> = linkedMapOf(
        "version" to TodayWidgetAppearance.VERSION,
        "sizeClass" to sizeClass.wire,
        "sizeSource" to sizeSource,
        "widthDp" to widthDp,
        "heightDp" to heightDp,
        "theme" to plan.theme,
        "style" to plan.style,
        "colors" to linkedMapOf(
            "surface" to plan.colors.surface,
            "content" to plan.colors.content,
            "rowSurface" to plan.colors.rowSurface,
            "spine" to plan.colors.spine,
            "primaryText" to plan.colors.primaryText,
            "secondaryText" to plan.colors.secondaryText,
            // `accent` 保留为普通表面上的文字强调色，新增柑橘面与 onAccent。
            "accent" to plan.colors.accentText,
            "accentSurface" to plan.colors.accentSurface,
            "onAccent" to plan.colors.onAccent,
            "warn" to plan.colors.warn,
            "hairline" to plan.colors.hairline,
        ),
        "metrics" to linkedMapOf(
            "horizontalPadding" to plan.metrics.horizontalPaddingDp,
            "verticalPadding" to plan.metrics.verticalPaddingDp,
            "rowPadding" to plan.metrics.rowPaddingDp,
            "rowGap" to plan.metrics.rowGapDp,
            "radius" to plan.metrics.radiusDp,
            "headerSp" to plan.metrics.headerSp,
            "taskSp" to plan.metrics.taskSp,
            "metaSp" to plan.metrics.metaSp,
            "headerHeight" to plan.metrics.headerHeightDp,
            "footerHeight" to plan.metrics.footerHeightDp,
            "rowHeight" to plan.metrics.rowHeightDp,
        ),
        "header" to linkedMapOf(
            "visible" to plan.header.visible,
            "left" to plan.header.left,
            "right" to plan.header.right,
            "count" to plan.header.count,
        ),
        "rows" to plan.rows.map { row ->
            linkedMapOf(
                "time" to row.time,
                "title" to row.title,
                "location" to row.location,
                "status" to row.status,
                "showTime" to row.showTime,
                "showStatus" to row.showStatus,
                "titleMaxLines" to row.titleMaxLines,
                "progress" to row.progress,
                "currentSlot" to row.currentSlot,
                "statusTone" to row.statusTone,
            )
        },
        "footer" to linkedMapOf(
            "visible" to plan.footer.visible,
            "kind" to plan.footer.kind,
            "text" to plan.footer.text,
        ),
        "empty" to plan.empty,
        "overflow" to plan.overflow,
        // 契约 2.4：行版式只有 wide / stacked 两种对外取值，书脊与分隔线由样式决定。
        "rowLayout" to plan.rowLayout,
        "spineVisible" to plan.spineVisible,
        "dividerVisible" to plan.dividerVisible,
        "sample" to true,
    )
}
