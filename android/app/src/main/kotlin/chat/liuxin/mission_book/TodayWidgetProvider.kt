package chat.liuxin.mission_book

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.AtomicFile
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import io.flutter.plugin.common.MethodChannel
import org.json.JSONObject
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** Three picker entries share one read-only snapshot, one appearance and one renderer. */
class TodayWidgetBar : TodayWidgetProvider(WidgetSizeClass.BAR, 110, 40)
class TodayWidgetSmall : TodayWidgetProvider(WidgetSizeClass.SMALL, 109, 109)
class TodayWidgetMedium : TodayWidgetProvider(WidgetSizeClass.MEDIUM, 220, 109)
class TodayWidgetLarge : TodayWidgetProvider(WidgetSizeClass.LARGE, 220, 220)

/**
 * 三个 provider 保持原有类名与缓存/深链入口：桌面既有实例原地升级。
 *
 * 渲染流程：读一次外观快照 → 读缓存快照 → 纯规划器出 [WidgetPlan] → RemoteViews 逐项显式设置。
 * 外观保存/预览不触发任务查询，也不按墙钟重算阶段。
 */
abstract class TodayWidgetProvider(
    internal val sizeClass: WidgetSizeClass,
    internal val defaultWidthDp: Int,
    internal val defaultHeightDp: Int,
) : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        refreshDate(context)
        TodayWidgetRefreshJob.request(context)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val today = ZonedDateTime.now(scheduleZone).toLocalDate()
        val days = readDays(context)
        val day = days[today.toString()]
        val tomorrow = days[today.plusDays(1).toString()]
        val appearance = TodayWidgetAppearanceStore.read(context)
        val spec = specFor(sizeClass)
        for (id in ids) render(context, manager, id, spec, appearance, day, tomorrow, today.toString())
        scheduleMidnight(context, day != null && days.containsKey(today.plusDays(1).toString()))
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        options: Bundle,
    ) {
        val date = ZonedDateTime.now(scheduleZone).toLocalDate().toString()
        val days = readDays(context)
        val tomorrow = runCatching {
            java.time.LocalDate.parse(date).plusDays(1).toString()
        }.getOrNull()
        render(
            context, manager, id, specFor(sizeClass),
            TodayWidgetAppearanceStore.read(context), days[date],
            tomorrow?.let(days::get), date,
        )
    }

    override fun onDisabled(context: Context) {
        if (hasInstances(context)) return
        synchronized(snapshotLock) { snapshotFile(context).delete() }
        val pending = midnightIntent(context, PendingIntent.FLAG_NO_CREATE) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(pending)
        pending.cancel()
    }

    companion object {
        const val OPEN_ACTION = "chat.liuxin.mission_book.OPEN_TODAY_WIDGET"
        const val MISSION_ID = "missionId"
        internal const val MIDNIGHT_ACTION = "chat.liuxin.mission_book.TODAY_WIDGET_MIDNIGHT"
        internal const val WIDGETS_NO_INSTANCES = "noInstances"
        internal const val WIDGETS_REQUESTED = "requested"
        internal const val WIDGETS_PARTIAL_FAILURE = "partialFailure"
        internal const val WIDGETS_FAILED = "failed"
        private const val MAX_CACHE_BYTES = 256 * 1024
        private const val ALARM_REQUEST = 7031
        private val scheduleZone = ZoneId.of("Asia/Shanghai")
        private val snapshotLock = Any()
        private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

        internal data class WidgetProviderSpec(
            val provider: Class<out TodayWidgetProvider>,
            val sizeClass: WidgetSizeClass,
            val defaultWidthDp: Int,
            val defaultHeightDp: Int,
        )

        internal val specs = listOf(
            WidgetProviderSpec(TodayWidgetBar::class.java, WidgetSizeClass.BAR, 110, 40),
            WidgetProviderSpec(TodayWidgetSmall::class.java, WidgetSizeClass.SMALL, 109, 109),
            WidgetProviderSpec(TodayWidgetMedium::class.java, WidgetSizeClass.MEDIUM, 220, 109),
            WidgetProviderSpec(TodayWidgetLarge::class.java, WidgetSizeClass.LARGE, 220, 220),
        )

        internal fun specFor(sizeClass: WidgetSizeClass): WidgetProviderSpec =
            specs.first { it.sizeClass == sizeClass }

        /** 用桌面同一个 RemoteViews renderer 生成设置预览位图，避免 Flutter 另画一套。 */
        internal fun renderPreviewPng(
            context: Context,
            sizeClass: WidgetSizeClass,
            appearance: TodayWidgetAppearance,
            plan: WidgetPlan,
            widthPx: Int,
            heightPx: Int,
        ): ByteArray {
            val views = applyPlan(
                context = context,
                widgetId = 0,
                plan = plan,
                appearance = appearance,
                labels = labels(
                    context, sizeClass, ZonedDateTime.now(scheduleZone).toLocalDate().toString(),
                ),
                theme = plan.theme,
            )
            return renderRemoteViewsPng(context, views, widthPx, heightPx)
        }

        /** 桌面预览与组合预览共用：把 RemoteViews 在当前进程测量、布局并编码为 PNG。 */
        internal fun renderRemoteViewsPng(
            context: Context,
            views: RemoteViews,
            widthPx: Int,
            heightPx: Int,
        ): ByteArray {
            val rendered = views.apply(context, null)
            rendered.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            rendered.layout(0, 0, widthPx, heightPx)
            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            try {
                rendered.draw(Canvas(bitmap))
                return java.io.ByteArrayOutputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        "小组件预览位图编码失败"
                    }
                    output.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        }

        private data class Day(
            val total: Int,
            val rows: List<Row>,
            val featured: Row?,
            val completed: Int,
        )
        private data class Row(
            val id: String,
            val title: String,
            val start: String?,
            val end: String?,
            val phase: String,
            val location: String?,
        )

        /** Dart supplies a bounded, derived snapshot; neither the launcher nor Kotlin writes tasks. */
        fun publish(context: Context, json: String) {
            val bytes = json.toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_CACHE_BYTES) { "Widget snapshot is too large" }
            parseDays(json)
            synchronized(snapshotLock) {
                val file = snapshotFile(context)
                val output = file.startWrite()
                try {
                    output.write(bytes)
                    file.finishWrite(output)
                } catch (error: Exception) {
                    file.failWrite(output)
                    throw error
                }
            }
            updateAll(context)
        }

        /** Re-render from cache only. Never schedules a Dart read in response to a publish. */
        fun updateAll(context: Context) {
            redrawAll(context)
        }

        /**
         * 用已保存外观 + 已缓存快照重绘，返回契约 2.2 的四态之一。
         *
         * 每批共用同一份外观快照；单个实例异常不影响其它实例。`requested` 只表示
         * `updateAppWidget` 已交给系统，不代表 Launcher 已绘制。
         */
        fun redrawAll(context: Context): String {
            val date = ZonedDateTime.now(scheduleZone).toLocalDate().toString()
            return renderAll(
                context,
                TodayWidgetAppearanceStore.read(context),
                readDays(context),
                date,
            )
        }

        /** 通道回执用：重绘整体异常（非单实例失败）也只报 `failed`，不回滚已保存外观。 */
        internal fun redrawSafely(context: Context): String = runCatching {
            redrawAll(context)
        }.getOrElse {
            android.util.Log.w("MissionBook", "桌面小组件批量重绘失败", it)
            WIDGETS_FAILED
        }

        fun hasInstances(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            return specs.any { manager.getAppWidgetIds(ComponentName(context, it.provider)).isNotEmpty() }
        }

        internal fun refreshDate(context: Context) {
            if (!hasInstances(context)) return
            val date = ZonedDateTime.now(scheduleZone).toLocalDate()
            val days = readDays(context)
            val day = days[date.toString()]
            renderAll(context, TodayWidgetAppearanceStore.read(context), days, date.toString())
            scheduleMidnight(context, day != null && days.containsKey(date.plusDays(1).toString()))
        }

        private fun scheduleMidnight(context: Context, hasBothDays: Boolean) {
            val midnight = ZonedDateTime.now(scheduleZone).toLocalDate().plusDays(1)
                .atStartOfDay(scheduleZone).toInstant().toEpochMilli()
            // Best effort: no exact-alarm permission or permanent background service for display.
            val pending = midnightIntent(context, PendingIntent.FLAG_UPDATE_CURRENT)
            if (pending != null) {
                context.getSystemService(AlarmManager::class.java)
                    .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, midnight, pending)
            }
            if (!hasBothDays) TodayWidgetRefreshJob.request(context)
        }

        private fun midnightIntent(context: Context, flag: Int): PendingIntent? =
            PendingIntent.getBroadcast(
                context, ALARM_REQUEST,
                Intent(context, TodayWidgetDateReceiver::class.java).setAction(MIDNIGHT_ACTION),
                PendingIntent.FLAG_IMMUTABLE or flag,
            )

        private fun snapshotFile(context: Context) =
            AtomicFile(File(context.noBackupFilesDir, "today-widget-v1.json"))

        private fun readDays(context: Context): Map<String, Day> = synchronized(snapshotLock) {
            // No missing/invalid/old snapshot is displayed as a real empty schedule.
            runCatching {
                val bytes = snapshotFile(context).readFully()
                require(bytes.size <= MAX_CACHE_BYTES)
                parseDays(bytes.toString(Charsets.UTF_8))
            }.getOrDefault(emptyMap())
        }

        private fun parseDays(json: String): Map<String, Day> {
            val root = JSONObject(json)
            require(root.getInt("schemaVersion") == 1)
            val days = root.getJSONArray("days")
            require(days.length() <= 2)
            return buildMap {
                for (index in 0 until days.length()) {
                    val day = days.getJSONObject(index)
                    val date = day.getString("date")
                    val total = day.getInt("total")
                    val rows = day.getJSONArray("rows")
                    require(datePattern.matches(date) && date !in this && total >= rows.length())
                    require(rows.length() <= 20)
                    val completed = day.optInt("completed", 0).coerceIn(0, total)
                    put(date, Day(total, List(rows.length()) { i ->
                        parseRow(rows.getJSONObject(i))
                    }, day.optJSONObject("featured")?.let(::parseRow), completed))
                }
            }
        }

        private fun parseRow(row: JSONObject) = Row(
            id = row.getString("id"),
            title = row.getString("title"),
            start = row.optionalString("start"),
            end = row.optionalString("end"),
            phase = row.getString("phase"),
            location = row.optionalString("location"),
        )

        private fun JSONObject.optionalString(key: String): String? =
            if (isNull(key)) null else getString(key)

        private fun renderAll(
            context: Context,
            appearance: AppearanceSnapshot,
            days: Map<String, Day>,
            date: String,
        ): String {
            val day = days[date]
            val tomorrow = runCatching {
                java.time.LocalDate.parse(date).plusDays(1).toString()
            }.getOrNull()?.let(days::get)
            val manager = AppWidgetManager.getInstance(context)
            var total = 0
            var failed = 0
            for (spec in specs) {
                for (id in manager.getAppWidgetIds(ComponentName(context, spec.provider))) {
                    total++
                    try {
                        render(context, manager, id, spec, appearance, day, tomorrow, date)
                    } catch (error: Exception) {
                        failed++
                        android.util.Log.w("MissionBook", "桌面小组件重绘失败：$id", error)
                    }
                }
            }
            return when {
                total == 0 -> WIDGETS_NO_INSTANCES
                failed == 0 -> WIDGETS_REQUESTED
                failed == total -> WIDGETS_FAILED
                else -> WIDGETS_PARTIAL_FAILURE
            }
        }

        private fun render(
            context: Context,
            manager: AppWidgetManager,
            id: Int,
            spec: WidgetProviderSpec,
            appearance: AppearanceSnapshot,
            day: Day?,
            tomorrow: Day?,
            date: String,
        ) {
            val options = manager.getAppWidgetOptions(id)
            val density = context.resources.displayMetrics.density
            // 当前实例尺寸优先取 MIN_WIDTH/MIN_HEIGHT：多数 Launcher（含 MIUI「桌面」）
            // 不会使用 RemoteViews 的尺寸映射，混合尺寸反而会被裁到某一档；
            // 只有 Launcher 完全不报当前尺寸时才退回 OPTION_APPWIDGET_SIZES 的保守值。
            val size = TodayWidgetSizes.current(options, spec.defaultWidthDp, spec.defaultHeightDp)
            val pixels = toPx(size, density)
            manager.updateAppWidget(
                id, buildViews(context, id, spec, appearance, day, tomorrow, date, pixels),
            )
        }

        private fun toPx(size: SizeF, density: Float): WidgetPixels = WidgetPixels(
            width = Math.round(size.width * density).coerceAtLeast(1),
            height = Math.round(size.height * density).coerceAtLeast(1),
        )

        /** dp 之外的另一个单位边界：规划器只认 px，这里一次换算。 */
        internal data class WidgetPixels(val width: Int, val height: Int)

        private fun buildViews(
            context: Context,
            widgetId: Int,
            spec: WidgetProviderSpec,
            appearance: AppearanceSnapshot,
            day: Day?,
            tomorrow: Day?,
            date: String,
            size: WidgetPixels,
        ): RemoteViews {
            val draft = appearance.appearance
            val theme = resolveTheme(context, draft.theme)
            val metrics = AndroidWidgetTextMetrics(context)
            val state = when {
                day == null -> WidgetSnapshotState.WAITING
                day.total <= 0 -> WidgetSnapshotState.EMPTY
                else -> WidgetSnapshotState.DATA
            }
            val labels = labels(context, spec.sizeClass, date)
            val compact = TodayWidgetSizes.isCompact(
                size.width, size.height, context.resources.displayMetrics.density,
            )
            val items = itemsFor(context, spec.sizeClass, day, compact)
            val density = context.resources.displayMetrics.density
            if (usesTwoColumns(spec, size.width / density, size.height / density)) {
                val leftLabels = labels
                val rightDate = runCatching {
                    java.time.LocalDate.parse(date).plusDays(1).toString()
                }.getOrNull()
                val rightLabels = tomorrowLabels(context, rightDate)
                val rightItems = itemsFor(context, spec.sizeClass, tomorrow, compact = false)
                val rightState = when {
                    tomorrow == null -> WidgetSnapshotState.WAITING
                    tomorrow.total <= 0 -> WidgetSnapshotState.EMPTY
                    else -> WidgetSnapshotState.DATA
                }
                val twoColumn = TodayWidgetTwoColumnPlanner.plan(
                    WidgetTwoColumnRequest(
                        widthPx = size.width,
                        heightPx = size.height,
                        density = density,
                        textMetrics = metrics,
                        appearance = draft,
                        theme = theme,
                        leftState = state,
                        leftItems = items,
                        leftTotal = day?.total ?: 0,
                        leftLabels = leftLabels,
                        rightState = rightState,
                        rightItems = rightItems,
                        rightTotal = tomorrow?.total ?: 0,
                        rightLabels = rightLabels,
                        statsText = if (day != null) {
                            labels.stats(day.completed, day.total)
                        } else {
                            ""
                        },
                    ),
                )
                return applyTwoColumn(
                    context = context,
                    widgetId = widgetId,
                    twoColumn = twoColumn,
                    appearance = draft,
                    leftLabels = leftLabels,
                    rightLabels = rightLabels,
                    theme = theme,
                )
            }
            if (spec.sizeClass == WidgetSizeClass.BAR) {
                val bar = TodayWidgetLayoutPlanner.planBar(
                    WidgetPlanRequest(
                        sizeClass = spec.sizeClass,
                        widthPx = size.width,
                        heightPx = size.height,
                        density = context.resources.displayMetrics.density,
                        textMetrics = metrics,
                        appearance = draft,
                        state = state,
                        items = items,
                        total = day?.total ?: 0,
                        labels = labels,
                        theme = theme,
                        tomorrowTotal = tomorrow?.total ?: 0,
                    ),
                )
                return applyPlan(context, widgetId, bar, draft, labels, theme)
            }
            fun planFor(appearance: TodayWidgetAppearance) = TodayWidgetLayoutPlanner.plan(
                WidgetPlanRequest(
                    sizeClass = spec.sizeClass,
                    widthPx = size.width,
                    heightPx = size.height,
                    density = context.resources.displayMetrics.density,
                    textMetrics = metrics,
                    appearance = appearance,
                    state = state,
                    items = items,
                    total = day?.total ?: 0,
                    labels = labels,
                    theme = theme,
                    compact = compact,
                    tomorrowTotal = tomorrow?.total ?: 0,
                ),
            )
            var effective = draft
            var plan = planFor(effective)
            if (plan.rows.isEmpty() && state == WidgetSnapshotState.DATA &&
                spec.sizeClass != WidgetSizeClass.SMALL
            ) {
                // 已有任务却一行都排不下时，先让位给任务：去掉日期与尾部计数再规划一次，
                // 避免宿主上报的可用高度偏小时只剩题头，看起来像“没有数据”。
                val compact = draft.copy(showDate = false, showMore = false)
                val retry = planFor(compact)
                if (retry.rows.isNotEmpty()) {
                    effective = compact
                    plan = retry
                }
            }
            // 真机排查：把本次实际使用的尺寸与排出的行写进私有文件，便于在无日志环境核对。
            // 同时在本进程试应用首行 RemoteViews，捕获宿主会静默吞掉的 ActionException。
            val rowProbe = runCatching {
                val probe = plan.rows.firstOrNull()?.let { buildRow(context, widgetId, it, plan, effective, theme) }
                val applied = probe?.apply(context, null)
                applied?.measure(
                    View.MeasureSpec.makeMeasureSpec(size.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                )
                "ok h=${applied?.measuredHeight} kids=${(applied as? ViewGroup)?.childCount}"
            }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
            runCatching {
                File(context.noBackupFilesDir, "today-widget-render.txt").writeText(
                    buildString {
                        appendLine("widgetId=$widgetId class=${spec.sizeClass.wire}")
                        appendLine("sizePx=${size.width}x${size.height} density=${context.resources.displayMetrics.density}")
                        appendLine("state=$state rows=${plan.rows.size} layout=${plan.rowLayout} overflow=${plan.overflow}")
                        appendLine("style=${effective.style} taskSp=${effective.taskSp} headerSp=${effective.headerSp}")
                        appendLine("header=${plan.header.left} | ${plan.header.right} | ${plan.header.count}")
                        appendLine("rowApply=$rowProbe")
                        plan.rows.forEach { appendLine("row=${it.time} | ${it.title} | ${it.status}") }
                        append("footer=${plan.footer.visible} ${plan.footer.kind} ${plan.footer.text}")
                    },
                )
            }
            return applyPlan(context, widgetId, plan, effective, labels, theme)
        }

        private fun itemsFor(
            context: Context,
            sizeClass: WidgetSizeClass,
            day: Day?,
            compact: Boolean,
        ): List<WidgetItem> {
            if (day == null) return emptyList()
            val rows = if (compact || sizeClass == WidgetSizeClass.BAR) {
                // 2×2 级别与 2×1 摘要条沿用焦点排序：优先进行中/待确认/下一项，
                // 无论是小号还是被缩到 2×2 的中/大号实例。
                listOfNotNull(day.featured ?: day.rows.firstOrNull())
            } else {
                day.rows
            }
            return rows.map { row ->
                WidgetItem(
                    id = row.id,
                    title = row.title,
                    locationText = row.location,
                    startText = row.start,
                    endText = row.end,
                    statusText = phaseLabel(context, row.phase),
                    // 自选任务没有固定开始时间：不填假时间，显示「自选时间」。
                    flexibleTime = row.start == null,
                    currentSlot = row.phase == "running",
                    progressText = null,
                    statusTone = WidgetItem.toneForPhase(row.phase),
                )
            }
        }

        private fun phaseLabel(context: Context, phase: String): String? = when (phase) {
            "notStarted" -> R.string.today_widget_phase_not_started
            "running" -> R.string.today_widget_phase_running
            "paused" -> R.string.today_widget_phase_paused
            "reportPending" -> R.string.today_widget_phase_report_pending
            "evidencePending" -> R.string.today_widget_phase_evidence_pending
            "closed" -> R.string.today_widget_phase_closed
            "cancelled" -> R.string.today_widget_phase_cancelled
            else -> null
        }?.let(context::getString)

        internal fun labels(context: Context, sizeClass: WidgetSizeClass, date: String): WidgetLabels =
            buildLabels(
                context = context,
                title = context.getString(
                    if (sizeClass == WidgetSizeClass.SMALL) R.string.today_widget_title_small
                    else R.string.today_widget_title,
                ),
                date = formatDate(context, date, sizeClass == WidgetSizeClass.SMALL),
                waiting = context.getString(R.string.today_widget_load),
                empty = context.getString(R.string.today_widget_empty),
            )

        internal fun tomorrowLabels(context: Context, date: String?): WidgetLabels =
            buildLabels(
                context = context,
                title = context.getString(R.string.today_widget_tomorrow_title),
                date = date?.let { formatDate(context, it, false) } ?: "",
                waiting = context.getString(R.string.today_widget_tomorrow_waiting),
                empty = context.getString(R.string.today_widget_tomorrow_empty),
            )

        private fun formatDate(context: Context, date: String, short: Boolean): String {
            val month = date.substring(5, 7).toIntOrNull() ?: 0
            val dayOfMonth = date.substring(8, 10).toIntOrNull() ?: 0
            return context.getString(
                if (short) R.string.today_widget_date_short else R.string.today_widget_date_long,
                month, dayOfMonth,
            )
        }

        private fun buildLabels(
            context: Context,
            title: String,
            date: String,
            waiting: String,
            empty: String,
        ): WidgetLabels = WidgetLabels(
            title = title,
            date = date,
            waiting = waiting,
            empty = empty,
            open = context.getString(R.string.today_widget_open),
            untitled = context.getString(R.string.today_widget_untitled),
            flexible = context.getString(R.string.today_widget_flexible),
            more = { count -> context.getString(R.string.today_widget_more, count) },
            count = { count -> context.getString(R.string.today_widget_header_count, count) },
            timeRange = { start, end ->
                context.getString(R.string.today_widget_time_range, start, end)
            },
            metaJoin = { time, status ->
                context.getString(R.string.today_widget_row_subtitle, time, status)
            },
            tomorrow = { count -> context.getString(R.string.today_widget_tomorrow, count) },
            stats = { done, total ->
                context.getString(R.string.today_widget_stats, done, total)
            },
        )

        internal fun resolveTheme(context: Context, theme: String): String = when (theme) {
            TodayWidgetAppearance.THEME_LIGHT -> WidgetPlan.THEME_LIGHT
            TodayWidgetAppearance.THEME_DARK -> WidgetPlan.THEME_DARK
            else -> if (isNight(context)) WidgetPlan.THEME_DARK else WidgetPlan.THEME_LIGHT
        }

        private fun isNight(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

        /**
         * 显式设置可见性、文字、字号、颜色、间距、背景与点击，包括「显式深色切回系统」。
         * 每个实例的点击意图仍按组件实例与任务区分。
         */
        private fun applyPlan(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            labels: WidgetLabels,
            theme: String,
        ): RemoteViews {
            if (plan.rowLayout == WidgetPlan.ROW_LAYOUT_BAR) {
                return applyBar(context, widgetId, plan)
            }
            val views = RemoteViews(context.packageName, R.layout.today_widget)
            val colors = plan.colors
            val metrics = plan.metrics
            val openToday = activityIntent(context, widgetId, null)

            // 圆角与浅深都由卡片图片承载：setImageViewResource 是 RemoteViews 的一等接口，
            // 不依赖宿主是否支持反射式 setBackgroundResource。
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(theme, appearance.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_root_content,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
            )
            views.setOnClickPendingIntent(R.id.today_widget_root, openToday)
            views.setOnClickPendingIntent(R.id.today_widget_header, openToday)
            views.setOnClickPendingIntent(R.id.today_widget_empty, openToday)
            views.setOnClickPendingIntent(R.id.today_widget_more, openToday)

            views.setTextViewText(R.id.today_widget_title, plan.header.left)
            views.setTextViewTextSize(
                R.id.today_widget_title, TypedValue.COMPLEX_UNIT_SP, appearance.headerSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_title, colors.primaryText)
            views.setTextViewText(R.id.today_widget_date, plan.header.right)
            views.setTextViewTextSize(
                R.id.today_widget_date, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_date, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_date,
                if (plan.header.right.isEmpty()) View.GONE else View.VISIBLE,
            )
            // 头部计数是唯一使用柑橘强调面的元素：浅深主题都用同色面 + 深色 onAccent，
            // 不再把浅绿文字直接放在白底上（对比度不足）。
            views.setTextViewText(R.id.today_widget_count, plan.header.count.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_count, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_count, colors.onAccent)
            views.setImageViewResource(
                R.id.today_widget_count_surface,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_count_chip_dark
                } else {
                    R.drawable.today_widget_count_chip_light
                },
            )
            views.setViewVisibility(
                R.id.today_widget_count_surface,
                if (plan.header.count == null) View.GONE else View.VISIBLE,
            )
            views.setViewVisibility(
                R.id.today_widget_count,
                if (plan.header.count == null) View.GONE else View.VISIBLE,
            )

            views.removeAllViews(R.id.today_widget_rows)
            for ((index, row) in plan.rows.withIndex()) {
                views.addView(
                    R.id.today_widget_rows,
                    buildRow(
                        context = context,
                        widgetId = widgetId,
                        row = row,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        // 行分隔线只出现在行与行之间，最后一行不再多一条底线。
                        showDivider = plan.dividerVisible && index < plan.rows.lastIndex,
                        // API 31+ 用真实外边距渲染“行间隔”；旧版本退到行内上留白。
                        gapTopPx = if (index == 0) 0 else plan.metrics.rowGapPx,
                    ),
                )
            }
            if (Build.VERSION.SDK_INT >= 31 && plan.footer.visible) {
                views.setViewLayoutMargin(
                    R.id.today_widget_more,
                    RemoteViews.MARGIN_TOP,
                    plan.metrics.rowGapPx.toFloat(),
                    TypedValue.COMPLEX_UNIT_PX,
                )
            }
            views.setViewVisibility(
                R.id.today_widget_rows,
                if (plan.rows.isEmpty()) View.GONE else View.VISIBLE,
            )

            views.setTextViewText(R.id.today_widget_tomorrow, plan.tomorrow.orEmpty())
            views.setViewPadding(
                R.id.today_widget_tomorrow, 0, plan.metrics.rowGapPx, 0, 0,
            )
            views.setTextViewTextSize(
                R.id.today_widget_tomorrow, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_tomorrow, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_tomorrow,
                if (plan.tomorrow == null) View.GONE else View.VISIBLE,
            )

            // 空间不足退化为题头入口时也保留可点「查看今日任务」，不把拥挤当成空日。
            val emptyVisible = plan.empty != WidgetPlan.EMPTY_NONE ||
                plan.overflow == WidgetPlan.OVERFLOW_HEADER_ONLY
            val emptyText = when {
                plan.overflow == WidgetPlan.OVERFLOW_HEADER_ONLY -> labels.open
                plan.empty == WidgetPlan.EMPTY_WAITING -> labels.waiting
                plan.empty == WidgetPlan.EMPTY_EMPTY -> labels.empty
                else -> ""
            }
            views.setTextViewText(R.id.today_widget_empty, emptyText)
            views.setTextViewTextSize(
                R.id.today_widget_empty, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_empty, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_empty, if (emptyVisible) View.VISIBLE else View.GONE,
            )

            views.setTextViewText(R.id.today_widget_more, plan.footer.text.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_more, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_more, colors.accentText)
            views.setViewVisibility(
                R.id.today_widget_more,
                if (plan.footer.visible) View.VISIBLE else View.GONE,
            )
            return views
        }

        /**
         * 4×4 组合判定：大号、实际宽高达到平板级别且比例接近方形。
         * 4×2 横向长卡仍用单栏宽行；2×4 竖长卡宽度不足，也保持单栏。
         */
        internal fun usesTwoColumns(
            spec: WidgetProviderSpec,
            widthDp: Float,
            heightDp: Float,
        ): Boolean {
            if (spec.sizeClass == WidgetSizeClass.BAR || widthDp <= 0f || heightDp <= 0f) {
                return false
            }
            // 只看实际宽高：4×3 平板（约 653×308dp，比例 2.12）也进入两栏；
            // 4×2（约 812×305dp，比例 2.66）仍保持单栏，避免太矮时两栏拥挤。
            return widthDp >= 360f && heightDp >= 280f && widthDp / heightDp <= 2.35f
        }

        internal fun applyTwoColumn(
            context: Context,
            widgetId: Int,
            twoColumn: WidgetTwoColumnPlan,
            appearance: TodayWidgetAppearance,
            leftLabels: WidgetLabels,
            rightLabels: WidgetLabels,
            theme: String,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_two_column)
            val colors = twoColumn.left.colors
            val metrics = twoColumn.left.metrics
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(theme, metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_root_content,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
            )
            fun applyHeader(
                titleId: Int,
                dateId: Int,
                plan: WidgetPlan,
                labels: WidgetLabels,
            ) {
                views.setTextViewText(titleId, plan.header.left)
                views.setTextViewTextSize(titleId, TypedValue.COMPLEX_UNIT_SP, appearance.headerSp.toFloat())
                views.setTextColor(titleId, colors.primaryText)
                views.setTextViewText(dateId, plan.header.right)
                views.setTextViewTextSize(dateId, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat())
                views.setTextColor(dateId, colors.secondaryText)
            }
            fun applyColumn(
                rowsId: Int,
                moreId: Int,
                emptyId: Int,
                plan: WidgetPlan,
                labels: WidgetLabels,
            ) {
                views.removeAllViews(rowsId)
                for ((index, row) in plan.rows.withIndex()) {
                    views.addView(
                        rowsId,
                        buildRow(
                            context = context,
                            widgetId = widgetId,
                            row = row,
                            plan = plan,
                            appearance = appearance,
                            theme = theme,
                            showDivider = plan.dividerVisible && index < plan.rows.lastIndex,
                            gapTopPx = if (index == 0) 0 else plan.metrics.rowGapPx,
                        ),
                    )
                }
                views.setViewVisibility(
                    rowsId, if (plan.rows.isEmpty()) View.GONE else View.VISIBLE,
                )
                val emptyText = when (plan.empty) {
                    WidgetPlan.EMPTY_WAITING -> labels.waiting
                    WidgetPlan.EMPTY_EMPTY -> labels.empty
                    else -> ""
                }
                views.setTextViewText(emptyId, emptyText)
                views.setTextViewTextSize(emptyId, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat())
                views.setTextColor(emptyId, colors.secondaryText)
                views.setViewVisibility(emptyId, if (emptyText.isEmpty()) View.GONE else View.VISIBLE)
                views.setTextViewText(moreId, plan.footer.text.orEmpty())
                views.setTextViewTextSize(moreId, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat())
                views.setTextColor(moreId, colors.accentText)
                views.setViewVisibility(
                    moreId, if (plan.footer.visible) View.VISIBLE else View.GONE,
                )
            }
            applyHeader(
                R.id.today_widget_left_title,
                R.id.today_widget_left_date,
                twoColumn.left,
                leftLabels,
            )
            applyHeader(
                R.id.today_widget_right_title,
                R.id.today_widget_right_date,
                twoColumn.right,
                rightLabels,
            )
            applyColumn(
                R.id.today_widget_left_rows,
                R.id.today_widget_left_more,
                R.id.today_widget_left_empty,
                twoColumn.left,
                leftLabels,
            )
            applyColumn(
                R.id.today_widget_right_rows,
                R.id.today_widget_right_more,
                R.id.today_widget_right_empty,
                twoColumn.right,
                rightLabels,
            )
            views.setTextViewText(R.id.today_widget_stats, twoColumn.statsText)
            views.setTextViewTextSize(
                R.id.today_widget_stats, TypedValue.COMPLEX_UNIT_SP, appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_stats, colors.accentText)
            views.setViewVisibility(
                R.id.today_widget_stats,
                if (twoColumn.statsText.isEmpty()) View.GONE else View.VISIBLE,
            )
            val target = activityIntent(context, widgetId, null)
            views.setOnClickPendingIntent(R.id.today_widget_root, target)
            views.setOnClickPendingIntent(R.id.today_widget_left_header, target)
            views.setOnClickPendingIntent(R.id.today_widget_right_header, target)
            views.setContentDescription(R.id.today_widget_root, twoColumn.contentDescription)
            return views
        }

        /** 2×1 摘要条：同一套颜色角色，单行日期/任务/剩余数。 */
        private fun applyBar(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_bar)
            val colors = plan.colors
            val metrics = plan.metrics
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(plan.theme, metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_bar_content,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
            )
            views.setTextViewText(R.id.today_widget_bar_title, plan.header.left)
            views.setTextViewTextSize(
                R.id.today_widget_bar_title,
                TypedValue.COMPLEX_UNIT_SP,
                metrics.taskSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_bar_title, colors.primaryText)
            views.setTextViewText(R.id.today_widget_bar_date, plan.header.right)
            views.setTextViewTextSize(
                R.id.today_widget_bar_date,
                TypedValue.COMPLEX_UNIT_SP,
                metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_bar_date, colors.secondaryText)
            views.setTextViewText(R.id.today_widget_bar_count, plan.header.count.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_bar_count,
                TypedValue.COMPLEX_UNIT_SP,
                metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_bar_count, colors.accentText)
            views.setViewVisibility(
                R.id.today_widget_bar_count,
                if (plan.header.count == null) View.GONE else View.VISIBLE,
            )
            val description = buildString {
                append(plan.header.left)
                append("，").append(plan.header.right)
                if (plan.header.count != null) append("，").append(plan.header.count)
            }
            views.setContentDescription(R.id.today_widget_bar_root, description)
            views.setOnClickPendingIntent(
                R.id.today_widget_bar_root, activityIntent(context, widgetId, null),
            )
            return views
        }

        private fun buildRow(
            context: Context,
            widgetId: Int,
            row: WidgetRowPlan,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            showDivider: Boolean = plan.dividerVisible,
            gapTopPx: Int = 0,
        ): RemoteViews {
            val layout = when {
                plan.rowLayout == WidgetPlan.ROW_LAYOUT_WIDE -> R.layout.today_widget_row_compact
                plan.sizeClass == WidgetSizeClass.SMALL -> R.layout.today_widget_row_featured
                else -> R.layout.today_widget_row
            }
            val views = RemoteViews(context.packageName, layout)
            val colors = plan.colors
            val metrics = plan.metrics
            // 行高由规划器给出，API 31+ 用一等接口固定，行底图片才能可靠铺满；
            // 旧版本退回内容高度（不启用会撑满的图片表面），保证文字可见。
            if (Build.VERSION.SDK_INT >= 31) {
                views.setViewLayoutHeight(
                    R.id.today_widget_row,
                    metrics.rowHeightPx.toFloat(),
                    TypedValue.COMPLEX_UNIT_PX,
                )
                if (gapTopPx > 0) {
                    views.setViewLayoutMargin(
                        R.id.today_widget_row,
                        RemoteViews.MARGIN_TOP,
                        gapTopPx.toFloat(),
                        TypedValue.COMPLEX_UNIT_PX,
                    )
                }
            }
            // 行高双保险：API 31+ 仍设置固定高度；同时把“规划高度 - 自然内容高度”的
            // 差额作为内容层上下 padding（MIUI/HyperOS 实测会忽略 setViewLayoutHeight，
            // 但 setViewPadding 会真实撑高 wrap_content 行）。行根不再加 padding，
            // 行底图片与分隔线继续铺满整行。
            val verticalPadding = metrics.rowPaddingPx + metrics.rowExtraPaddingPx
            val gapTop = if (Build.VERSION.SDK_INT < 31) gapTopPx else 0
            views.setViewPadding(R.id.today_widget_row, 0, 0, 0, 0)
            views.setViewPadding(
                R.id.today_widget_row_content,
                metrics.rowStartInsetPx,
                verticalPadding + gapTop,
                metrics.rowEndInsetPx,
                verticalPadding,
            )
            // 卡片与时间轴都用同一层 ImageView 承载，避免 RemoteViews 在不同 Launcher 上
            // 对动态 background 的支持差异；纸页/极简显式隐藏，防止宿主复用旧行底。
            val rowSurface = when (appearance.style) {
                TodayWidgetAppearance.STYLE_TIMELINE -> when {
                    theme == WidgetPlan.THEME_DARK && row.currentSlot ->
                        R.drawable.today_widget_row_timeline_current_dark
                    theme == WidgetPlan.THEME_DARK -> R.drawable.today_widget_row_timeline_dark
                    row.currentSlot -> R.drawable.today_widget_row_timeline_current_light
                    else -> R.drawable.today_widget_row_timeline_light
                }
                else -> if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_index_dark
                } else {
                    R.drawable.today_widget_row_index_light
                }
            }
            views.setImageViewResource(R.id.today_widget_row_surface, rowSurface)
            views.setViewVisibility(
                R.id.today_widget_row_surface,
                if ((appearance.style == TodayWidgetAppearance.STYLE_INDEX ||
                        appearance.style == TodayWidgetAppearance.STYLE_TIMELINE) &&
                    Build.VERSION.SDK_INT >= 31
                ) {
                    View.VISIBLE
                } else {
                    View.GONE
                },
            )
            views.setImageViewResource(
                R.id.today_widget_row_divider,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_divider_dark
                } else {
                    R.drawable.today_widget_row_divider_light
                },
            )
            views.setViewVisibility(
                R.id.today_widget_row_divider,
                if (showDivider) View.VISIBLE else View.GONE,
            )
            // 书脊已并入索引卡行底图片，独立 spine 视图不再使用，避免宿主复用旧视图。
            views.setViewVisibility(R.id.today_widget_row_spine, View.GONE)

            views.setTextViewText(R.id.today_widget_row_title, row.title)
            views.setTextViewTextSize(
                R.id.today_widget_row_title, TypedValue.COMPLEX_UNIT_SP, appearance.taskSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_row_title, colors.primaryText)
            if (plan.rowLayout == WidgetPlan.ROW_LAYOUT_WIDE) {
                views.setTextViewText(R.id.today_widget_row_time, row.time.orEmpty())
                views.setTextViewTextSize(
                    R.id.today_widget_row_time, TypedValue.COMPLEX_UNIT_SP,
                    appearance.metaSp.toFloat(),
                )
                views.setTextColor(R.id.today_widget_row_time, colors.secondaryText)
                views.setViewVisibility(
                    R.id.today_widget_row_time,
                    if (row.showTime) View.VISIBLE else View.GONE,
                )
                views.setTextViewText(R.id.today_widget_row_status, row.status.orEmpty())
                views.setTextViewTextSize(
                    R.id.today_widget_row_status, TypedValue.COMPLEX_UNIT_SP,
                    appearance.metaSp.toFloat(),
                )
                views.setTextColor(R.id.today_widget_row_status, statusColor(colors, row.statusTone))
                views.setViewVisibility(
                    R.id.today_widget_row_status,
                    if (row.showStatus) View.VISIBLE else View.GONE,
                )
                views.setTextViewText(
                    R.id.today_widget_row_location,
                    row.location?.let { context.getString(R.string.today_widget_location_line, it) }
                        .orEmpty(),
                )
                views.setTextViewTextSize(
                    R.id.today_widget_row_location, TypedValue.COMPLEX_UNIT_SP,
                    appearance.metaSp.toFloat(),
                )
                views.setTextColor(R.id.today_widget_row_location, colors.secondaryText)
                views.setViewVisibility(
                    R.id.today_widget_row_location,
                    if (row.location == null) View.GONE else View.VISIBLE,
                )
            } else {
                views.setTextViewText(
                    R.id.today_widget_row_location,
                    row.location?.let { context.getString(R.string.today_widget_location_line, it) }
                        .orEmpty(),
                )
                views.setTextViewTextSize(
                    R.id.today_widget_row_location, TypedValue.COMPLEX_UNIT_SP,
                    appearance.metaSp.toFloat(),
                )
                views.setTextColor(R.id.today_widget_row_location, colors.secondaryText)
                views.setViewVisibility(
                    R.id.today_widget_row_location,
                    if (row.location != null) View.VISIBLE else View.GONE,
                )
                // 上下布局同样拆成时间/阶段两槽：时间用次文字色，阶段按语义色，
                // 不再把两者拼成一个纯灰副标题。
                views.setTextViewText(R.id.today_widget_row_time, row.time.orEmpty())
                views.setTextViewTextSize(
                    R.id.today_widget_row_time, TypedValue.COMPLEX_UNIT_SP,
                    appearance.metaSp.toFloat(),
                )
                views.setTextColor(R.id.today_widget_row_time, colors.secondaryText)
                views.setViewVisibility(
                    R.id.today_widget_row_time,
                    if (row.showTime) View.VISIBLE else View.GONE,
                )
                views.setTextViewText(R.id.today_widget_row_status, row.status.orEmpty())
                views.setTextViewTextSize(
                    R.id.today_widget_row_status, TypedValue.COMPLEX_UNIT_SP,
                    appearance.metaSp.toFloat(),
                )
                views.setTextColor(
                    R.id.today_widget_row_status, statusColor(colors, row.statusTone),
                )
                views.setViewVisibility(
                    R.id.today_widget_row_status,
                    if (row.showStatus) View.VISIBLE else View.GONE,
                )
                views.setViewVisibility(
                    R.id.today_widget_row_meta,
                    if (row.showTime || row.showStatus) View.VISIBLE else View.GONE,
                )
            }
            // 读屏摘要只用快照里的完整任务名称与已开启的真实详情。
            views.setContentDescription(R.id.today_widget_row, row.contentDescription)
            views.setOnClickPendingIntent(
                R.id.today_widget_row, activityIntent(context, widgetId, row.id),
            )
            return views
        }

        private fun statusColor(colors: WidgetColors, tone: String): Int = when (tone) {
            WidgetItem.STATUS_TONE_ACTIVE -> colors.accentText
            WidgetItem.STATUS_TONE_ATTENTION -> colors.warn
            WidgetItem.STATUS_TONE_MUTED -> colors.secondaryText
            else -> colors.secondaryText
        }

        internal fun surfaceDrawable(theme: String, radiusDp: Int): Int = when (theme) {
            WidgetPlan.THEME_DARK -> when (radiusDp) {
                8 -> R.drawable.today_widget_background_dark_r8
                12 -> R.drawable.today_widget_background_dark_r12
                else -> R.drawable.today_widget_background_dark
            }
            else -> when (radiusDp) {
                8 -> R.drawable.today_widget_background_light_r8
                12 -> R.drawable.today_widget_background_light_r12
                else -> R.drawable.today_widget_background_light
            }
        }

        private fun activityIntent(context: Context, widgetId: Int, missionId: String?): PendingIntent {
            // Extras do not participate in PendingIntent identity; include instance and row in data.
            val data = Uri.Builder().scheme("missionbook").authority("today-widget")
                .appendPath(widgetId.toString()).apply { if (missionId != null) appendPath(missionId) }
                .build()
            val intent = Intent(context, MainActivity::class.java).setAction(OPEN_ACTION).setData(data)
            if (missionId != null) intent.putExtra(MISSION_ID, missionId)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(context, widgetId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

/**
 * Launcher 尺寸归一：API 31+ 读 `OPTION_APPWIDGET_SIZES`（过滤非有限/非正、去重、最多 16 个，
 * 超限取最小面积的保守有效尺寸），API 24–30 / OEM 不报时用 `MIN_WIDTH`/`MIN_HEIGHT`，
 * 无效再回落到 provider 声明尺寸。返回单位是 dp。
 */
internal object TodayWidgetSizes {
    private const val MAX_ENTRIES = 16

    /**
     * 当前实例的尺寸（dp）：先读 MIN_WIDTH/MIN_HEIGHT，缺失或非法时才用尺寸列表里
     * 面积最小的保守值，最后回落 provider 声明尺寸。只返回一个尺寸，不做尺寸映射。
     */
    /** 2×2 级别的实际尺寸：宽高都不超过 160dp 时按紧凑焦点卡排版。 */
    fun isCompact(widthPx: Int, heightPx: Int, density: Float): Boolean {
        if (density <= 0f) return false
        return widthPx / density <= 160f && heightPx / density <= 160f
    }

    fun current(options: Bundle, defaultWidthDp: Int, defaultHeightDp: Int): SizeF {
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        if (width > 0 && height > 0) return SizeF(width.toFloat(), height.toFloat())
        // 少数 Launcher 只上报 MAX；在 MIN 缺失时用它，仍比“可调整尺寸列表”更接近当前实例。
        val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        if (maxWidth > 0 && maxHeight > 0) {
            return SizeF(maxWidth.toFloat(), maxHeight.toFloat())
        }
        val reported = resolve(options, defaultWidthDp, defaultHeightDp)
        return reported.firstOrNull() ?: SizeF(
            defaultWidthDp.toFloat(), defaultHeightDp.toFloat(),
        )
    }

    fun resolve(options: Bundle, defaultWidthDp: Int, defaultHeightDp: Int): List<SizeF> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val reported = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            val valid = reported.orEmpty()
                .filter { it.width.isFinite() && it.height.isFinite() && it.width > 0f && it.height > 0f }
                .distinctBy { it.width to it.height }
            if (valid.isNotEmpty()) {
                if (valid.size > MAX_ENTRIES) {
                    val conservative = valid.minByOrNull { it.width.toDouble() * it.height } ?: valid.first()
                    return listOf(conservative)
                }
                return valid
            }
        }
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, defaultWidthDp)
            .takeIf { it > 0 } ?: defaultWidthDp
        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, defaultHeightDp)
            .takeIf { it > 0 } ?: defaultHeightDp
        return listOf(SizeF(width.toFloat(), height.toFloat()))
    }
}

/**
 * 规划器的字体度量适配。
 *
 * 字号用 `TypedValue.deriveDimension`（API 34+ 支持非线性字体缩放），低版本退回
 * `applyDimension`；行高取 `Paint.FontMetrics` 的真实 ascent/descent，不用 `sp × fontScale` 估算。
 */
internal class AndroidWidgetTextMetrics(context: Context) : WidgetTextMetrics {
    private val displayMetrics = context.resources.displayMetrics
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    override fun textWidthPx(text: String, sizeSp: Int): Float {
        paint.textSize = sizePx(sizeSp)
        return paint.measureText(text)
    }

    override fun lineHeightPx(sizeSp: Int): Float {
        paint.textSize = sizePx(sizeSp)
        val fontMetrics = paint.fontMetrics
        return fontMetrics.descent - fontMetrics.ascent
    }

    private fun sizePx(sizeSp: Int): Float = if (Build.VERSION.SDK_INT >= 34) {
        TypedValue.deriveDimension(
            TypedValue.COMPLEX_UNIT_SP, sizeSp.toFloat(), displayMetrics,
        )
    } else {
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, sizeSp.toFloat(), displayMetrics,
        )
    }
}

/** System time/package events and the app's best-effort Shanghai date rollover alarm. */
class TodayWidgetDateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED,
            TodayWidgetProvider.MIDNIGHT_ACTION -> {
                TodayWidgetProvider.refreshDate(context)
                runCatching { UsageWidgetProvider.onDateChanged(context) }
            }
        }
    }
}

/**
 * 设置内预览回执：纯计算，不写偏好、不查 SQLite、不更新 Launcher。
 *
 * 与桌面同一份 [TodayWidgetLayoutPlanner]、同一份颜色角色与固定 6 条示例快照；
 * 尺寸优先取该尺寸类别已有实例的真实有效尺寸（`sizeSource=widget`），否则用参考尺寸。
 */
internal object TodayWidgetPreview {
    private const val REFERENCE_BAR_WIDTH = 110
    private const val REFERENCE_BAR_HEIGHT = 40
    private const val REFERENCE_SMALL = 109
    private const val REFERENCE_MEDIUM_WIDTH = 220
    private const val REFERENCE_MEDIUM_HEIGHT = 109
    private const val REFERENCE_LARGE = 360

    fun build(context: Context, arguments: Any?): Map<String, Any?> {
        val args = arguments as? Map<*, *> ?: throw IllegalArgumentException("参数必须是 Map")
        val appearanceMap = args["appearance"] as? Map<*, *>
            ?: throw IllegalArgumentException("appearance 必须是 Map")
        val draft = TodayWidgetAppearance.fromMap(appearanceMap)
        val sizeClass = WidgetSizeClass.fromWire(args["sizeClass"] as? String)
            ?: throw IllegalArgumentException("sizeClass 取值非法")
        val themeArgument = (args["theme"] as? String) ?: TodayWidgetAppearance.THEME_SYSTEM
        require(themeArgument in TodayWidgetAppearance.THEMES) { "theme 取值非法：$themeArgument" }
        val theme = TodayWidgetProvider.resolveTheme(context, themeArgument)
        val size = previewSize(context, sizeClass)
        val density = context.resources.displayMetrics.density
        val compact = size.widthDp <= 160 && size.heightDp <= 160
        val request = WidgetPlanRequest(
            sizeClass = sizeClass,
            widthPx = Math.round(size.widthDp * density).coerceAtLeast(1),
            heightPx = Math.round(size.heightDp * density).coerceAtLeast(1),
            density = density,
            textMetrics = AndroidWidgetTextMetrics(context),
            appearance = draft,
            state = WidgetSnapshotState.DATA,
            items = sampleItems(context),
            total = SAMPLE_TOTAL,
            labels = TodayWidgetProvider.labels(context, sizeClass, todayDate()),
            theme = theme,
            compact = compact,
        )
        val plan = if (sizeClass == WidgetSizeClass.BAR) {
            TodayWidgetLayoutPlanner.planBar(request)
        } else {
            TodayWidgetLayoutPlanner.plan(request)
        }
        val widthPx = Math.round(size.widthDp * density).coerceAtLeast(1)
        val heightPx = Math.round(size.heightDp * density).coerceAtLeast(1)
        if (TodayWidgetProvider.usesTwoColumns(
                TodayWidgetProvider.specFor(sizeClass),
                size.widthDp.toFloat(),
                size.heightDp.toFloat(),
            )
        ) {
            val todayLabels = TodayWidgetProvider.labels(context, sizeClass, todayDate())
            val tomorrowDate = runCatching {
                java.time.LocalDate.parse(todayDate()).plusDays(1).toString()
            }.getOrNull()
            val tomorrowLabels = TodayWidgetProvider.tomorrowLabels(context, tomorrowDate)
            val twoColumn = TodayWidgetTwoColumnPlanner.plan(
                WidgetTwoColumnRequest(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    textMetrics = AndroidWidgetTextMetrics(context),
                    appearance = draft,
                    theme = theme,
                    leftState = WidgetSnapshotState.DATA,
                    leftItems = sampleItems(context),
                    leftTotal = SAMPLE_TOTAL,
                    leftLabels = todayLabels,
                    rightState = WidgetSnapshotState.DATA,
                    rightItems = sampleTomorrowItems(context),
                    rightTotal = 3,
                    rightLabels = tomorrowLabels,
                    statsText = todayLabels.stats(2, SAMPLE_TOTAL),
                ),
            )
            val payload = TodayWidgetPreviewPayload.build(
                plan = twoColumn.left,
                sizeClass = sizeClass,
                sizeSource = size.source,
                widthDp = size.widthDp,
                heightDp = size.heightDp,
            ).toMutableMap()
            payload["renderedPng"] = TodayWidgetProvider.renderRemoteViewsPng(
                context,
                TodayWidgetProvider.applyTwoColumn(
                    context = context,
                    widgetId = 0,
                    twoColumn = twoColumn,
                    appearance = draft,
                    leftLabels = todayLabels,
                    rightLabels = tomorrowLabels,
                    theme = theme,
                ),
                widthPx,
                heightPx,
            )
            return payload
        }
        return TodayWidgetPreviewPayload.build(
            plan = plan,
            sizeClass = sizeClass,
            sizeSource = size.source,
            widthDp = size.widthDp,
            heightDp = size.heightDp,
        ).toMutableMap().apply {
            put(
                "renderedPng",
                TodayWidgetProvider.renderPreviewPng(
                    context, sizeClass, draft, plan, widthPx, heightPx,
                ),
            )
        }
    }

    private data class PreviewSize(val widthDp: Int, val heightDp: Int, val source: String)

    private fun previewSize(context: Context, sizeClass: WidgetSizeClass): PreviewSize {
        val spec = TodayWidgetProvider.specFor(sizeClass)
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, spec.provider))
        for (id in ids) {
            // 预览必须和桌面 render 一样读当前实例尺寸；尺寸列表只是可调整范围，
            // 取第一个会把「放大后的实例」预览成最小尺寸。
            val size = TodayWidgetSizes.current(
                manager.getAppWidgetOptions(id), spec.defaultWidthDp, spec.defaultHeightDp,
            )
            return PreviewSize(
                widthDp = Math.round(size.width).coerceAtLeast(1),
                heightDp = Math.round(size.height).coerceAtLeast(1),
                source = "widget",
            )
        }
        return when (sizeClass) {
            WidgetSizeClass.BAR -> PreviewSize(
                REFERENCE_BAR_WIDTH, REFERENCE_BAR_HEIGHT, "reference",
            )
            WidgetSizeClass.SMALL -> PreviewSize(REFERENCE_SMALL, REFERENCE_SMALL, "reference")
            WidgetSizeClass.MEDIUM -> PreviewSize(
                REFERENCE_MEDIUM_WIDTH, REFERENCE_MEDIUM_HEIGHT, "reference",
            )
            WidgetSizeClass.LARGE -> PreviewSize(REFERENCE_LARGE, REFERENCE_LARGE, "reference")
        }
    }

    private const val SAMPLE_TOTAL = 6

    /** 固定 6 条示例：第 1 条当前时段（带计划进度文案），第 2–5 条待开始，第 6 条自选时间。 */
    private fun sampleItems(context: Context): List<WidgetItem> {
        val titles = context.resources.getStringArray(R.array.today_widget_sample_titles)
        fun title(index: Int): String =
            titles.getOrNull(index) ?: context.getString(R.string.today_widget_untitled)
        val progress = context.getString(R.string.today_widget_sample_progress)
        return listOf(
            WidgetItem(
                id = "sample-1", title = title(0), startText = "08:00", endText = "09:40",
                locationText = context.getString(R.string.today_widget_sample_location),
                statusText = context.getString(R.string.today_widget_phase_running),
                flexibleTime = false, currentSlot = true, progressText = progress,
                statusTone = WidgetItem.STATUS_TONE_ACTIVE,
            ),
            WidgetItem(
                id = "sample-2", title = title(1), startText = "10:00", endText = "11:40",
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = false, currentSlot = false, progressText = null,
            ),
            WidgetItem(
                id = "sample-3", title = title(2), startText = "14:00", endText = "15:40",
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = false, currentSlot = false, progressText = null,
            ),
            WidgetItem(
                id = "sample-4", title = title(3), startText = "16:00", endText = "16:50",
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = false, currentSlot = false, progressText = null,
            ),
            WidgetItem(
                id = "sample-5", title = title(4), startText = "18:30", endText = "19:20",
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = false, currentSlot = false, progressText = null,
            ),
            WidgetItem(
                id = "sample-6", title = title(5), startText = null, endText = null,
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = true, currentSlot = false, progressText = null,
            ),
        )
    }

    private fun sampleTomorrowItems(context: Context): List<WidgetItem> {
        val titles = context.resources.getStringArray(R.array.today_widget_sample_titles)
        fun title(index: Int): String =
            titles.getOrNull(index) ?: context.getString(R.string.today_widget_untitled)
        return listOf(
            WidgetItem(
                id = "tomorrow-1", title = title(2), startText = "08:30", endText = "10:10",
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = false, currentSlot = false, progressText = null,
                statusTone = WidgetItem.STATUS_TONE_NEUTRAL,
            ),
            WidgetItem(
                id = "tomorrow-2", title = title(3), startText = "14:00", endText = "15:40",
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = false, currentSlot = false, progressText = null,
                statusTone = WidgetItem.STATUS_TONE_NEUTRAL,
            ),
            WidgetItem(
                id = "tomorrow-3", title = title(4), startText = null, endText = null,
                statusText = context.getString(R.string.today_widget_phase_not_started),
                flexibleTime = true, currentSlot = false, progressText = null,
                statusTone = WidgetItem.STATUS_TONE_NEUTRAL,
            ),
        )
    }

    private fun todayDate(): String =
        ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).toLocalDate().toString()
}

/** The same narrow channel is used by the visible and headless Flutter engines. */
internal object TodayWidgetChannel {
    private var generation = 0L
    private var lastPublished = 0L

    fun attach(engine: io.flutter.embedding.engine.FlutterEngine, context: Context, onFinished: ((Boolean) -> Unit)? = null): MethodChannel {
        val channel = MethodChannel(engine.dartExecutor.binaryMessenger, "mission_book/today_widget")
        channel.setMethodCallHandler { call, result ->
            try {
                when (call.method) {
                    "getAppearance" -> result.success(appearanceEnvelope(context))
                    "setAppearance" -> {
                        val arguments = call.arguments as? Map<*, *>
                            ?: throw IllegalArgumentException("appearance 必须是 Map")
                        val values = arguments["appearance"] as? Map<*, *>
                            ?: throw IllegalArgumentException("appearance 必须是 Map")
                        val saved = TodayWidgetAppearanceStore.save(context, values)
                        // 保存与重绘是两个结果：保存成功不因重绘失败报失败。
                        result.success(
                            mapOf(
                                "appearance" to saved.toMap(),
                                "widgets" to TodayWidgetProvider.redrawSafely(context),
                            ),
                        )
                    }
                    "redrawWidgets" -> result.success(
                        mapOf("widgets" to TodayWidgetProvider.redrawSafely(context)),
                    )
                    "previewAppearance" -> result.success(TodayWidgetPreview.build(context, call.arguments))
                    "beginSnapshot" -> {
                        result.success(if (TodayWidgetProvider.hasInstances(context)) ++generation else null)
                    }
                    "publish" -> {
                        val token = call.argument<Number>("token")?.toLong()
                        val json = call.argument<String>("json")
                        if (token != null && token == generation && token > lastPublished &&
                            json != null && TodayWidgetProvider.hasInstances(context)) {
                            TodayWidgetProvider.publish(context, json)
                            lastPublished = token
                        }
                        result.success(null)
                    }
                    "finished" -> {
                        result.success(null)
                        val success = call.arguments == true
                        onFinished?.let { android.os.Handler(android.os.Looper.getMainLooper()).post { it(success) } }
                    }
                    else -> result.notImplemented()
                }
            } catch (error: IllegalArgumentException) {
                // 契约：非法外观一律 invalidAppearance + 中文 message，Dart 保留草稿并显示。
                result.error("invalidAppearance", error.message ?: "外观取值非法", null)
            } catch (error: Exception) {
                result.error("today_widget_failed", error.message, null)
            }
        }
        return channel
    }

    private fun appearanceEnvelope(context: Context): Map<String, Any?> {
        val snapshot = TodayWidgetAppearanceStore.read(context)
        return linkedMapOf(
            "version" to TodayWidgetAppearance.VERSION,
            "appearance" to snapshot.appearance.toMap(),
            "defaults" to TodayWidgetAppearance.defaults.toMap(),
            "recovered" to snapshot.recovered,
            "source" to snapshot.source.wire,
        )
    }
}

/** A bounded headless Flutter read, requested only when a widget needs a missing day. */
object TodayWidgetRefreshJob {
    private const val JOB_ID = 7032

    fun request(context: Context) {
        if (!TodayWidgetProvider.hasInstances(context)) return
        val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_ID) != null) return
        scheduler.schedule(
            android.app.job.JobInfo.Builder(
                JOB_ID,
                android.content.ComponentName(context, TodayWidgetRefreshJobService::class.java),
            ).setMinimumLatency(500).setOverrideDeadline(30_000).build(),
        )
    }
}

class TodayWidgetRefreshJobService : android.app.job.JobService() {
    private var worker: TodayWidgetRefreshWorker? = null

    override fun onStartJob(params: android.app.job.JobParameters): Boolean {
        if (!TodayWidgetProvider.hasInstances(this)) return false
        val next = TodayWidgetRefreshWorker(applicationContext) { retry ->
            worker = null
            jobFinished(params, retry)
        }
        worker = next
        next.start()
        return true
    }

    override fun onStopJob(params: android.app.job.JobParameters): Boolean {
        worker?.cancel()
        worker = null
        return TodayWidgetProvider.hasInstances(this)
    }
}

private class TodayWidgetRefreshWorker(
    private val context: Context,
    private val done: (Boolean) -> Unit,
) {
    private var engine: io.flutter.embedding.engine.FlutterEngine? = null
    private var closed = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val timeout = Runnable { finish(false) }

    fun start() {
        handler.postDelayed(timeout, 45_000)
        try {
            val loader = io.flutter.FlutterInjector.instance().flutterLoader()
            loader.startInitialization(context)
            loader.ensureInitializationComplete(context, null)
            val created = io.flutter.embedding.engine.FlutterEngine(context)
            engine = created
            TodayWidgetChannel.attach(created, context, ::finish)
            created.dartExecutor.executeDartEntrypoint(
                io.flutter.embedding.engine.dart.DartExecutor.DartEntrypoint(
                    loader.findAppBundlePath(), "todayWidgetBackgroundMain",
                ),
            )
        } catch (error: Exception) {
            android.util.Log.w("MissionBook", "桌面小组件后台入口失败", error)
            handler.post { finish(false) }
        }
    }

    fun cancel() {
        if (closed) return
        closed = true
        handler.removeCallbacks(timeout)
        engine?.destroy()
        engine = null
    }

    private fun finish(success: Boolean) {
        if (closed) return
        cancel()
        done(!success && TodayWidgetProvider.hasInstances(context))
    }
}
