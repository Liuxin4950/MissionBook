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
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.StrikethroughSpan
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

/**
 * Three picker entries share one read-only snapshot, one appearance and one renderer.
 * 4×4 入口已移除：HyperOS 平板选择器最大 4×2，大尺寸版式改由中号实例放大后按真实尺寸触发。
 */
class TodayWidgetBar : TodayWidgetProvider(WidgetSizeClass.BAR, 110, 40)
class TodayWidgetSmall : TodayWidgetProvider(WidgetSizeClass.SMALL, 109, 109)
class TodayWidgetMedium : TodayWidgetProvider(WidgetSizeClass.MEDIUM, 220, 109)

/**
 * 三个 provider 保持原有类名与缓存/深链入口：桌面既有实例原地升级。
 *
 * 渲染流程：读一次外观快照 → 读缓存快照 → 纯规划器出 [WidgetPlan] → RemoteViews 逐项显式设置。
 * 外观保存/预览不触发任务查询，也不按墙钟重算阶段。
 *
 * 新视觉：题头右侧是日期与项数，当前任务用焦点块突出，4×2 显示「接下来」，
 * 放大后的单栏实例显示时间线，放大到平板双栏阈值时显示今日时间线 + 明日预览与完成统计。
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
                theme = plan.theme,
                widthPx = widthPx,
                labels = labels(context, sizeClass, ZonedDateTime.now(scheduleZone).toLocalDate().toString()),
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
            val widthPx = Math.round(size.width * density).coerceAtLeast(1)
            val heightPx = Math.round(size.height * density).coerceAtLeast(1)
            val draft = appearance.appearance
            val theme = resolveTheme(context, draft.theme)
            val metrics = AndroidWidgetTextMetrics(context)
            val state = when {
                day == null -> WidgetSnapshotState.WAITING
                day.total <= 0 -> WidgetSnapshotState.EMPTY
                else -> WidgetSnapshotState.DATA
            }
            val labels = labels(context, spec.sizeClass, date)
            val items = itemsFor(context, day)
            val featured = featuredItemFor(context, day)
            val widthDp = widthPx / density
            val heightDp = heightPx / density
            val layout = TodayWidgetLayoutPlanner.chooseLayout(spec.sizeClass, widthDp, heightDp)
            val request = WidgetPlanRequest(
                sizeClass = spec.sizeClass,
                widthPx = widthPx,
                heightPx = heightPx,
                density = density,
                textMetrics = metrics,
                appearance = draft,
                state = state,
                items = items,
                total = day?.total ?: 0,
                labels = labels,
                theme = theme,
                compact = TodayWidgetSizes.isCompact(widthPx, heightPx, density),
                tomorrowTotal = tomorrow?.total ?: 0,
                featuredItem = featured,
            )
            val views = if (layout == TodayWidgetLayout.LARGE_TABLET) {
                val rightDate = runCatching {
                    java.time.LocalDate.parse(date).plusDays(1).toString()
                }.getOrNull()
                val rightLabels = tomorrowLabels(context, rightDate)
                val rightItems = itemsFor(context, tomorrow)
                val rightState = when {
                    tomorrow == null -> WidgetSnapshotState.WAITING
                    tomorrow.total <= 0 -> WidgetSnapshotState.EMPTY
                    else -> WidgetSnapshotState.DATA
                }
                val twoColumn = TodayWidgetTwoColumnPlanner.plan(
                    WidgetTwoColumnRequest(
                        widthPx = widthPx,
                        heightPx = heightPx,
                        density = density,
                        textMetrics = metrics,
                        appearance = draft,
                        theme = theme,
                        leftState = state,
                        leftItems = items,
                        leftTotal = day?.total ?: 0,
                        leftLabels = labels,
                        rightState = rightState,
                        rightItems = rightItems,
                        rightTotal = tomorrow?.total ?: 0,
                        rightLabels = rightLabels,
                        statsText = if (day != null) {
                            labels.stats(day.completed, day.total)
                        } else {
                            ""
                        },
                        completedCount = day?.completed ?: 0,
                    ),
                )
                applyTwoColumn(
                    context = context,
                    widgetId = id,
                    twoColumn = twoColumn,
                    appearance = draft,
                    leftLabels = labels,
                    rightLabels = rightLabels,
                    theme = theme,
                )
            } else {
                val plan = TodayWidgetLayoutPlanner.plan(request)
                applyPlan(
                    context = context,
                    widgetId = id,
                    plan = plan,
                    appearance = draft,
                    theme = theme,
                    widthPx = widthPx,
                    labels = labels,
                )
            }
            manager.updateAppWidget(id, views)
        }

        private fun itemsFor(
            context: Context,
            day: Day?,
        ): List<WidgetItem> {
            if (day == null) return emptyList()
            return day.rows.map { row -> itemOf(context, row) }
        }

        private fun featuredItemFor(context: Context, day: Day?): WidgetItem? {
            if (day == null) return null
            val row = day.featured ?: day.rows.firstOrNull() ?: return null
            return itemOf(context, row)
        }

        private fun itemOf(context: Context, row: Row): WidgetItem = WidgetItem(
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
                title = context.getString(R.string.today_widget_title),
                date = formatDate(context, date, sizeClass == WidgetSizeClass.SMALL),
                waiting = context.getString(R.string.today_widget_load),
                empty = context.getString(R.string.today_widget_empty),
            )

        internal fun tomorrowLabels(context: Context, date: String?): WidgetLabels =
            buildLabels(
                context = context,
                title = context.getString(R.string.today_widget_tomorrow_preview),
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
            emptyHint = context.getString(R.string.today_widget_empty_hint),
            waitingHint = context.getString(R.string.today_widget_waiting_hint),
            nextLabel = context.getString(R.string.today_widget_next),
            nextEmpty = context.getString(R.string.today_widget_next_empty),
            followUp = context.getString(R.string.today_widget_follow_up),
            now = context.getString(R.string.today_widget_now),
            focus = context.getString(R.string.today_widget_focus),
            view = context.getString(R.string.today_widget_view),
            viewAll = context.getString(R.string.today_widget_view_all),
            viewToday = context.getString(R.string.today_widget_view_today),
            arrange = context.getString(R.string.today_widget_arrange),
            moreShort = { count -> context.getString(R.string.today_widget_more_short, count) },
            moreStill = { count -> context.getString(R.string.today_widget_more_still, count) },
            itemsTrailing = { count -> context.getString(R.string.today_widget_items_trailing, count) },
            countItems = { count -> context.getString(R.string.today_widget_count_items, count) },
        )

        internal fun resolveTheme(context: Context, theme: String): String = when (theme) {
            TodayWidgetAppearance.THEME_LIGHT -> WidgetPlan.THEME_LIGHT
            TodayWidgetAppearance.THEME_DARK -> WidgetPlan.THEME_DARK
            else -> if (isNight(context)) WidgetPlan.THEME_DARK else WidgetPlan.THEME_LIGHT
        }

        private fun isNight(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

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

        /**
         * 单栏版式渲染入口；按规划器选出的版式分发。所有文字、颜色与位图显式设置，
         * 不依赖宿主复用时残留的旧值。
         */
        private fun applyPlan(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            widthPx: Int,
            labels: WidgetLabels,
        ): RemoteViews = when (plan.layout) {
            TodayWidgetLayout.BAR -> applyBar(context, widgetId, plan, appearance)
            TodayWidgetLayout.SMALL -> applySmall(
                context, widgetId, plan, appearance, theme, widthPx, labels,
            )
            TodayWidgetLayout.MEDIUM_PHONE -> applyMediumPhone(
                context, widgetId, plan, appearance, theme, widthPx, labels,
            )
            TodayWidgetLayout.MEDIUM_TABLET -> applyMediumTablet(
                context, widgetId, plan, appearance, theme, labels,
            )
            TodayWidgetLayout.LARGE_PHONE -> applyLargePhone(
                context, widgetId, plan, appearance, theme, widthPx, labels,
            )
            TodayWidgetLayout.LARGE_TABLET -> applyTabletTodayColumn(
                context, widgetId, plan, appearance, theme, labels,
            )
        }

        /** 2×1 摘要条：日期 / 当前任务 / 剩余数。 */
        private fun applyBar(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_bar)
            val colors = plan.colors
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(plan.theme, plan.metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_bar_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            views.setTextViewText(R.id.today_widget_bar_date, plan.header.right)
            views.setTextViewTextSize(
                R.id.today_widget_bar_date, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_bar_date, colors.secondaryText)
            views.setTextViewText(R.id.today_widget_bar_title, plan.header.left)
            views.setTextViewTextSize(
                R.id.today_widget_bar_title, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.taskSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_bar_title, colors.primaryText)
            views.setImageViewResource(
                R.id.today_widget_bar_divider,
                if (plan.theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_divider_dark
                } else {
                    R.drawable.today_widget_row_divider_light
                },
            )
            val count = plan.header.count
            views.setTextViewText(R.id.today_widget_bar_count, count.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_bar_count, TypedValue.COMPLEX_UNIT_SP, 10f,
            )
            views.setTextColor(R.id.today_widget_bar_count, colors.onAccent)
            views.setImageViewResource(
                R.id.today_widget_bar_count_surface,
                if (plan.theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_count_chip_dark
                } else {
                    R.drawable.today_widget_count_chip_light
                },
            )
            views.setViewVisibility(
                R.id.today_widget_bar_count_chip,
                if (count == null) View.GONE else View.VISIBLE,
            )
            val description = buildString {
                append(plan.header.left)
                append("，").append(plan.header.right)
                if (count != null) append("，").append(count)
            }
            views.setContentDescription(R.id.today_widget_bar_root, description)
            views.setOnClickPendingIntent(
                R.id.today_widget_bar_root, activityIntent(context, widgetId, null),
            )
            return views
        }

        private fun applyHeader(
            context: Context,
            views: RemoteViews,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
        ) {
            views.setTextViewText(R.id.today_widget_title, plan.header.left)
            views.setTextViewTextSize(
                R.id.today_widget_title, TypedValue.COMPLEX_UNIT_SP,
                appearance.headerSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_title, plan.colors.primaryText)
            views.setTextViewText(R.id.today_widget_date, plan.header.right)
            views.setTextViewTextSize(
                R.id.today_widget_date, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_date, plan.colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_date,
                if (plan.header.right.isEmpty()) View.GONE else View.VISIBLE,
            )
        }

        private fun setEmpty(
            context: Context,
            views: RemoteViews,
            plan: WidgetPlan,
            labels: WidgetLabels,
        ) {
            val showEmpty = plan.empty != WidgetPlan.EMPTY_NONE
            val (title, hint) = when (plan.empty) {
                WidgetPlan.EMPTY_WAITING -> labels.waiting to labels.waitingHint
                WidgetPlan.EMPTY_EMPTY -> labels.empty to labels.emptyHint
                else -> "" to ""
            }
            views.setTextViewText(R.id.today_widget_empty_title, title)
            views.setTextViewTextSize(
                R.id.today_widget_empty_title, TypedValue.COMPLEX_UNIT_SP, 13f,
            )
            views.setTextColor(R.id.today_widget_empty_title, plan.colors.primaryText)
            views.setTextViewText(R.id.today_widget_empty_hint, hint)
            views.setTextViewTextSize(
                R.id.today_widget_empty_hint, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_empty_hint, plan.colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_empty_block,
                if (showEmpty) View.VISIBLE else View.GONE,
            )
        }

        private fun setFooter(
            views: RemoteViews,
            plan: WidgetPlan,
            showLeft: Boolean = true,
            showRight: Boolean = true,
        ) {
            views.setTextViewText(R.id.today_widget_footer_left, plan.footerLeft.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_footer_left, TypedValue.COMPLEX_UNIT_SP, 10f,
            )
            views.setTextColor(R.id.today_widget_footer_left, plan.colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_footer_left,
                if (showLeft && plan.footerLeft != null) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(R.id.today_widget_footer_right, plan.footerRight.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_footer_right, TypedValue.COMPLEX_UNIT_SP, 10f,
            )
            views.setTextColor(R.id.today_widget_footer_right, plan.colors.spine)
            views.setViewVisibility(
                R.id.today_widget_footer_right,
                if (showRight && plan.footerRight != null) View.VISIBLE else View.GONE,
            )
        }

        /** 2×2 焦点卡。 */
        private fun applySmall(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            widthPx: Int,
            labels: WidgetLabels,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_small)
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(theme, plan.metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_root_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(context, views, plan, appearance)
            setEmpty(context, views, plan, labels)
            val featured = plan.featured
            views.removeAllViews(R.id.today_widget_featured_holder)
            views.setViewVisibility(
                R.id.today_widget_featured_holder,
                if (featured == null) View.GONE else View.VISIBLE,
            )
            if (featured != null) {
                views.addView(
                    R.id.today_widget_featured_holder,
                    buildFeaturedRow(
                        context = context,
                        widgetId = widgetId,
                        row = featured,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        progressWidthPx = (widthPx - 2 * plan.metrics.horizontalPaddingPx -
                            Math.round(8 * context.resources.displayMetrics.density))
                            .coerceAtLeast(1),
                        titleSp = (appearance.taskSp + 1).coerceAtMost(20),
                        showStatus = true,
                        showAccent = true,
                    ),
                )
            }
            setFooter(views, plan)
            views.setViewVisibility(
                R.id.today_widget_footer,
                if (plan.empty == WidgetPlan.EMPTY_NONE) View.VISIBLE else View.GONE,
            )
            val target = activityIntent(context, widgetId, featured?.id ?: EMPTY_MISSION)
            views.setOnClickPendingIntent(R.id.today_widget_root, target)
            views.setOnClickPendingIntent(R.id.today_widget_header, target)
            views.setOnClickPendingIntent(R.id.today_widget_footer, target)
            views.setContentDescription(R.id.today_widget_root, planDescription(plan))
            return views
        }

        /** 4×2 手机卡：焦点块 + 接下来。 */        private fun applyMediumPhone(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            widthPx: Int,
            labels: WidgetLabels,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_medium)
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(theme, plan.metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_root_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(context, views, plan, appearance)
            setEmpty(context, views, plan, labels)
            val hasData = plan.empty == WidgetPlan.EMPTY_NONE
            views.setViewVisibility(
                R.id.today_widget_duo,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.setViewVisibility(
                R.id.today_widget_footer,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.setImageViewResource(
                R.id.today_widget_duo_divider,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_divider_dark
                } else {
                    R.drawable.today_widget_row_divider_light
                },
            )
            val featuredWidth = ((widthPx - 2 * plan.metrics.horizontalPaddingPx -
                Math.round(25 * context.resources.displayMetrics.density)) / 2)
                .coerceAtLeast(1)
            val featured = plan.featured
            views.removeAllViews(R.id.today_widget_featured_holder)
            if (featured != null) {
                views.addView(
                    R.id.today_widget_featured_holder,
                    buildFeaturedRow(
                        context = context,
                        widgetId = widgetId,
                        row = featured,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        progressWidthPx = featuredWidth - Math.round(14 * context.resources.displayMetrics.density),
                        titleSp = (appearance.taskSp + 1).coerceAtMost(20),
                        showStatus = true,
                        showAccent = true,
                    ),
                )
            }
            views.setTextViewText(R.id.today_widget_next_label, labels.nextLabel)
            views.setTextColor(R.id.today_widget_next_label, plan.colors.secondaryText)
            views.removeAllViews(R.id.today_widget_next_holder)
            val next = plan.next
            views.setViewVisibility(
                R.id.today_widget_next_holder,
                if (next == null) View.GONE else View.VISIBLE,
            )
            views.setViewVisibility(
                R.id.today_widget_next_empty,
                if (next == null) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(
                R.id.today_widget_next_empty,
                labels.nextEmpty,
            )
            views.setTextColor(R.id.today_widget_next_empty, plan.colors.secondaryText)
            if (next != null) {
                views.addView(
                    R.id.today_widget_next_holder,
                    buildFeaturedRow(
                        context = context,
                        widgetId = widgetId,
                        row = next,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        progressWidthPx = 0,
                        titleSp = appearance.taskSp,
                        showStatus = false,
                        showAccent = false,
                    ),
                )
            }
            setFooter(views, plan)
            val target = activityIntent(context, widgetId, featured?.id ?: EMPTY_MISSION)
            views.setOnClickPendingIntent(R.id.today_widget_root, target)
            views.setOnClickPendingIntent(R.id.today_widget_header, target)
            views.setOnClickPendingIntent(R.id.today_widget_footer, target)
            views.setOnClickPendingIntent(R.id.today_widget_next_label, target)
            views.setContentDescription(R.id.today_widget_root, planDescription(plan))
            return views
        }

        /** 4×2 平板网格：两列任务行。 */
        private fun applyMediumTablet(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            labels: WidgetLabels,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_medium_tablet)
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(theme, plan.metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_root_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(context, views, plan, appearance)
            setEmpty(context, views, plan, labels)
            val hasData = plan.empty == WidgetPlan.EMPTY_NONE
            views.setViewVisibility(
                R.id.today_widget_grid,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.setViewVisibility(
                R.id.today_widget_footer_left,
                if (plan.footerLeft != null) View.VISIBLE else View.GONE,
            )
            views.removeAllViews(R.id.today_widget_grid_left)
            views.removeAllViews(R.id.today_widget_grid_right)
            val lastLeft = if (plan.rows.size % 2 == 1) plan.rows.size - 1 else plan.rows.size - 2
            val lastRight = plan.rows.size - 1
            plan.rows.forEachIndexed { index, row ->
                val isLast = if (index % 2 == 0) index == lastLeft else index == lastRight
                views.addView(
                    if (index % 2 == 0) R.id.today_widget_grid_left else R.id.today_widget_grid_right,
                    buildListRow(
                        context = context,
                        widgetId = widgetId,
                        row = row,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        gutter = Gutter.NONE,
                        showActiveBar = true,
                        showDivider = true,
                        isLast = isLast,
                    ),
                )
            }
            views.setTextViewText(R.id.today_widget_footer_left, plan.footerLeft.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_footer_left, TypedValue.COMPLEX_UNIT_SP, 10f,
            )
            views.setTextColor(R.id.today_widget_footer_left, plan.colors.secondaryText)
            val target = activityIntent(context, widgetId, null)
            views.setOnClickPendingIntent(R.id.today_widget_root, target)
            views.setOnClickPendingIntent(R.id.today_widget_header, target)
            views.setOnClickPendingIntent(R.id.today_widget_footer_left, target)
            views.setContentDescription(R.id.today_widget_root, planDescription(plan))
            return views
        }

        /** 4×4 手机大卡：焦点行 + 时间线。 */
        private fun applyLargePhone(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            widthPx: Int,
            labels: WidgetLabels,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_large_phone)
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(theme, plan.metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_root_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(context, views, plan, appearance)
            setEmpty(context, views, plan, labels)
            val hasData = plan.empty == WidgetPlan.EMPTY_NONE
            views.setViewVisibility(
                R.id.today_widget_focus_holder,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.setViewVisibility(
                R.id.today_widget_rows,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.setViewVisibility(
                R.id.today_widget_footer,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.removeAllViews(R.id.today_widget_focus_holder)
            val featured = plan.featured
            if (featured != null) {
                views.addView(
                    R.id.today_widget_focus_holder,
                    buildFocusRow(
                        context = context,
                        widgetId = widgetId,
                        row = featured,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        progressWidthPx = (widthPx - 2 * plan.metrics.horizontalPaddingPx -
                            Math.round(60 * context.resources.displayMetrics.density))
                            .coerceAtLeast(1),
                        currentLabel = labels.now,
                    ),
                )
            }
            views.removeAllViews(R.id.today_widget_rows)
            plan.rows.forEachIndexed { index, row ->
                views.addView(
                    R.id.today_widget_rows,
                    buildListRow(
                        context = context,
                        widgetId = widgetId,
                        row = row,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        gutter = Gutter.TIMELINE,
                        showActiveBar = false,
                        showDivider = false,
                        isLast = index == plan.rows.lastIndex,
                    ),
                )
            }
            setFooter(views, plan)
            val target = activityIntent(context, widgetId, featured?.id ?: EMPTY_MISSION)
            views.setOnClickPendingIntent(R.id.today_widget_root, target)
            views.setOnClickPendingIntent(R.id.today_widget_header, target)
            views.setOnClickPendingIntent(R.id.today_widget_footer, target)
            views.setContentDescription(R.id.today_widget_root, planDescription(plan))
            return views
        }

        /** 4×4 平板左栏单独渲染（预览走这里；桌面实际使用 applyTwoColumn）。 */
        private fun applyTabletTodayColumn(
            context: Context,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            labels: WidgetLabels,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_two_column)
            views.setImageViewResource(
                R.id.today_widget_card_surface,
                surfaceDrawable(theme, plan.metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.today_widget_root_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyLeftColumn(context, views, widgetId, plan, appearance, theme, labels)
            views.setViewVisibility(R.id.today_widget_right_column, View.GONE)
            views.setViewVisibility(R.id.today_widget_column_divider, View.GONE)
            val target = activityIntent(context, widgetId, null)
            views.setOnClickPendingIntent(R.id.today_widget_root, target)
            views.setContentDescription(R.id.today_widget_root, planDescription(plan))
            return views
        }

        private fun applyLeftColumn(
            context: Context,
            views: RemoteViews,
            widgetId: Int,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            labels: WidgetLabels,
        ) {
            views.setTextViewText(R.id.today_widget_left_title, plan.header.left)
            views.setTextViewTextSize(
                R.id.today_widget_left_title, TypedValue.COMPLEX_UNIT_SP,
                appearance.headerSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_left_title, plan.colors.primaryText)
            views.setTextViewText(R.id.today_widget_left_date, plan.header.right)
            views.setTextViewTextSize(
                R.id.today_widget_left_date, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_left_date, plan.colors.secondaryText)
            views.removeAllViews(R.id.today_widget_left_rows)
            val hasData = plan.empty == WidgetPlan.EMPTY_NONE
            views.setViewVisibility(
                R.id.today_widget_left_rows,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.setViewVisibility(
                R.id.today_widget_left_empty,
                if (hasData) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(
                R.id.today_widget_left_empty,
                when (plan.empty) {
                    WidgetPlan.EMPTY_WAITING -> "${labels.waiting}\n${labels.waitingHint}"
                    else -> "${labels.empty}\n${labels.emptyHint}"
                },
            )
            views.setTextColor(R.id.today_widget_left_empty, plan.colors.secondaryText)
            val leftRowLayout = if (plan.metrics.timeColumnWidthDp >= 90) {
                R.layout.today_widget_row_wide
            } else {
                R.layout.today_widget_row_compact
            }
            plan.rows.forEachIndexed { index, row ->
                views.addView(
                    R.id.today_widget_left_rows,
                    buildListRow(
                        context = context,
                        widgetId = widgetId,
                        row = row,
                        plan = plan,
                        appearance = appearance,
                        theme = theme,
                        gutter = Gutter.TIMELINE,
                        showActiveBar = false,
                        showDivider = false,
                        isLast = index == plan.rows.lastIndex,
                        rowLayout = leftRowLayout,
                    ),
                )
            }
            views.setTextViewText(R.id.today_widget_left_footer, plan.footerLeft.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_left_footer, TypedValue.COMPLEX_UNIT_SP, 10f,
            )
            views.setTextColor(R.id.today_widget_left_footer, plan.colors.spine)
            views.setViewVisibility(
                R.id.today_widget_left_footer,
                if (plan.footerLeft == null) View.GONE else View.VISIBLE,
            )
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
            applyLeftColumn(context, views, widgetId, twoColumn.left, appearance, theme, leftLabels)
            views.setImageViewResource(
                R.id.today_widget_column_divider,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_divider_dark
                } else {
                    R.drawable.today_widget_row_divider_light
                },
            )
            // 右栏：明日预览 + 今日完成。
            views.setTextViewText(R.id.today_widget_right_title, twoColumn.right.header.left)
            views.setTextViewTextSize(
                R.id.today_widget_right_title, TypedValue.COMPLEX_UNIT_SP,
                appearance.headerSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_right_title, colors.primaryText)
            views.setTextViewText(R.id.today_widget_right_date, twoColumn.right.header.right)
            views.setViewVisibility(R.id.today_widget_right_date, View.GONE)
            views.removeAllViews(R.id.today_widget_right_rows)
            val rightHasData = twoColumn.right.empty == WidgetPlan.EMPTY_NONE
            views.setViewVisibility(
                R.id.today_widget_right_rows,
                if (rightHasData) View.VISIBLE else View.GONE,
            )
            views.setViewVisibility(
                R.id.today_widget_right_empty,
                if (rightHasData) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(
                R.id.today_widget_right_empty,
                if (twoColumn.right.empty == WidgetPlan.EMPTY_WAITING) {
                    rightLabels.waiting
                } else {
                    rightLabels.empty
                },
            )
            views.setTextColor(R.id.today_widget_right_empty, colors.secondaryText)
            twoColumn.right.rows.forEachIndexed { index, row ->
                views.addView(
                    R.id.today_widget_right_rows,
                    buildTomorrowRow(
                        context = context,
                        row = row,
                        plan = twoColumn.right,
                        theme = theme,
                        isLast = index == twoColumn.right.rows.lastIndex,
                    ),
                )
            }
            views.setImageViewResource(
                R.id.today_widget_done_surface,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_done_surface_dark
                } else {
                    R.drawable.today_widget_done_surface_light
                },
            )
            views.setTextViewText(
                R.id.today_widget_done_label,
                context.getString(R.string.today_widget_done_label),
            )
            views.setTextColor(R.id.today_widget_done_label, colors.secondaryText)
            views.setTextViewText(R.id.today_widget_done_count, twoColumn.doneCount.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_done_count, TypedValue.COMPLEX_UNIT_SP, 30f,
            )
            views.setTextColor(R.id.today_widget_done_count, colors.spine)
            views.setTextViewText(
                R.id.today_widget_done_unit,
                context.getString(R.string.today_widget_unit_item),
            )
            views.setTextColor(R.id.today_widget_done_unit, colors.secondaryText)
            views.setContentDescription(R.id.today_widget_root, twoColumn.contentDescription)
            val target = activityIntent(context, widgetId, null)
            views.setOnClickPendingIntent(R.id.today_widget_root, target)
            views.setOnClickPendingIntent(R.id.today_widget_left_header, target)
            views.setOnClickPendingIntent(R.id.today_widget_right_header, target)
            views.setOnClickPendingIntent(R.id.today_widget_left_footer, target)
            views.setOnClickPendingIntent(R.id.today_widget_done_box, target)
            return views
        }

        private enum class Gutter { NONE, TIMELINE }

        private fun buildListRow(
            context: Context,
            widgetId: Int,
            row: WidgetRowPlan,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            gutter: Gutter,
            showActiveBar: Boolean,
            showDivider: Boolean,
            isLast: Boolean = false,
            rowLayout: Int = R.layout.today_widget_row_compact,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, rowLayout)
            val colors = plan.colors
            val density = context.resources.displayMetrics.density
            val timeline = gutter == Gutter.TIMELINE
            val rowHeightPx = plan.metrics.rowHeightPx
            val locationSp = (appearance.metaSp - 1).coerceAtLeast(9)
            val textMetrics = AndroidWidgetTextMetrics(context)
            val locationLine = if (row.location != null) {
                textMetrics.lineHeightPx(locationSp) + 2f * density
            } else {
                0f
            }
            val natural = textMetrics.lineHeightPx(appearance.taskSp) +
                8f * density + locationLine
            // 拉伸上限 16dp：Launcher 报的高可能大于实际可用高度，无上限时最后一行会被容器裁掉。
            val extra = ((rowHeightPx - natural) / 2f).toInt()
                .coerceIn(0, Math.round(16f * density))
            views.setViewPadding(
                R.id.today_widget_row_content,
                if (timeline) Math.round(18 * density) else plan.metrics.rowStartInsetPx,
                extra + plan.metrics.rowPaddingPx / 2,
                plan.metrics.rowEndInsetPx,
                extra + plan.metrics.rowPaddingPx / 2,
            )
            val surface = appearance.style == TodayWidgetAppearance.STYLE_INDEX
            views.setImageViewResource(
                R.id.today_widget_row_surface,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_index_dark
                } else {
                    R.drawable.today_widget_row_index_light
                },
            )
            views.setViewVisibility(
                R.id.today_widget_row_surface,
                if (surface) View.VISIBLE else View.GONE,
            )
            views.setImageViewResource(
                R.id.today_widget_row_timeline_line,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_timeline_line_dark
                } else {
                    R.drawable.today_widget_timeline_line_light
                },
            )
            views.setViewVisibility(
                R.id.today_widget_row_timeline_line,
                if (timeline) View.VISIBLE else View.GONE,
            )
            views.setViewVisibility(
                R.id.today_widget_row_dot,
                if (timeline || showActiveBar) View.VISIBLE else View.GONE,
            )
            views.setInt(
                R.id.today_widget_row_dot,
                "setColorFilter",
                dotColor(row, plan, theme),
            )
            if (showActiveBar) {
                views.setViewVisibility(
                    R.id.today_widget_row_active_bar,
                    if (row.currentSlot) View.VISIBLE else View.GONE,
                )
                views.setInt(
                    R.id.today_widget_row_active_bar,
                    "setBackgroundColor",
                    green2Color(theme),
                )
                // 网格用左侧强调条标出进行中行，不再叠加圆点。
                views.setViewVisibility(R.id.today_widget_row_dot, View.GONE)
            } else {
                views.setViewVisibility(R.id.today_widget_row_active_bar, View.GONE)
            }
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
            views.setTextViewText(R.id.today_widget_row_title, titleText(row))
            views.setTextViewTextSize(
                R.id.today_widget_row_title, TypedValue.COMPLEX_UNIT_SP,
                appearance.taskSp.toFloat(),
            )
            views.setTextColor(
                R.id.today_widget_row_title,
                if (row.currentSlot) colors.accentText
                else if (row.done) colors.secondaryText
                else colors.primaryText,
            )
            views.setTextViewText(R.id.today_widget_row_location, row.location.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_row_location, TypedValue.COMPLEX_UNIT_SP,
                locationSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_row_location, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_row_location,
                if (row.location == null) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.today_widget_row_status, row.status.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_row_status, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(
                R.id.today_widget_row_status,
                if (row.done) colors.secondaryText else statusColor(colors, row.statusTone),
            )
            views.setViewVisibility(
                R.id.today_widget_row_status,
                if (row.showStatus) View.VISIBLE else View.GONE,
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
                if (showDivider && !isLast) View.VISIBLE else View.GONE,
            )
            views.setContentDescription(R.id.today_widget_row, row.contentDescription)
            views.setOnClickPendingIntent(
                R.id.today_widget_row, activityIntent(context, widgetId, row.id),
            )
            return views
        }

        /** 已完成行用 Span 删除线兜底：部分 Launcher 会丢弃 setPaintFlags 自定义动作。 */
        private fun titleText(row: WidgetRowPlan): CharSequence =
            if (row.done) {
                SpannableString(row.title).apply {
                    setSpan(
                        StrikethroughSpan(),
                        0,
                        length,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            } else {
                row.title
            }

        private fun buildFeaturedRow(
            context: Context,
            widgetId: Int,
            row: WidgetRowPlan,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            progressWidthPx: Int,
            titleSp: Int,
            showStatus: Boolean,
            showAccent: Boolean,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_row_featured)
            val colors = plan.colors
            views.setViewVisibility(
                R.id.today_widget_featured_accent,
                if (showAccent) View.VISIBLE else View.GONE,
            )
            views.setInt(
                R.id.today_widget_featured_accent,
                "setBackgroundColor",
                green2Color(theme),
            )
            views.setViewVisibility(
                R.id.today_widget_featured_status_row,
                if (showStatus && row.showStatus) View.VISIBLE else View.GONE,
            )
            views.setInt(
                R.id.today_widget_featured_dot,
                "setColorFilter",
                dotColor(row, plan, theme),
            )
            views.setTextViewText(R.id.today_widget_featured_status, row.status.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_featured_status, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(
                R.id.today_widget_featured_status,
                statusColor(colors, row.statusTone),
            )
            views.setTextViewText(R.id.today_widget_featured_title, titleText(row))
            views.setTextViewTextSize(
                R.id.today_widget_featured_title, TypedValue.COMPLEX_UNIT_SP, titleSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_featured_title, colors.primaryText)
            views.setInt(R.id.today_widget_featured_title, "setMaxLines", row.titleMaxLines)
            views.setTextViewText(R.id.today_widget_featured_time, row.time.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_featured_time, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_featured_time, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_featured_time,
                if (row.showTime) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(R.id.today_widget_featured_location, row.location.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_featured_location, TypedValue.COMPLEX_UNIT_SP,
                (appearance.metaSp - 1).coerceAtLeast(9).toFloat(),
            )
            views.setTextColor(R.id.today_widget_featured_location, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_featured_location,
                if (row.location == null) View.GONE else View.VISIBLE,
            )
            val progress = if (row.progress != null && progressWidthPx > 0) {
                progressBitmap(
                    context, progressWidthPx, row.progress, theme,
                )
            } else {
                null
            }
            views.setViewVisibility(
                R.id.today_widget_featured_progress,
                if (progress == null) View.GONE else View.VISIBLE,
            )
            if (progress != null) {
                views.setImageViewBitmap(R.id.today_widget_featured_progress, progress)
            }
            views.setContentDescription(R.id.today_widget_featured_row, row.contentDescription)
            views.setOnClickPendingIntent(
                R.id.today_widget_featured_row, activityIntent(context, widgetId, row.id),
            )
            return views
        }

        private fun buildFocusRow(
            context: Context,
            widgetId: Int,
            row: WidgetRowPlan,
            plan: WidgetPlan,
            appearance: TodayWidgetAppearance,
            theme: String,
            progressWidthPx: Int,
            currentLabel: String,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_focus_row)
            val colors = plan.colors
            views.setImageViewResource(
                R.id.today_widget_focus_surface,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_focus_surface_dark
                } else {
                    R.drawable.today_widget_focus_surface_light
                },
            )
            views.setViewVisibility(
                R.id.today_widget_focus_status_row,
                if (row.showStatus) View.VISIBLE else View.GONE,
            )
            views.setInt(
                R.id.today_widget_focus_dot,
                "setColorFilter",
                dotColor(row, plan, theme),
            )
            views.setTextViewText(R.id.today_widget_focus_status, row.status.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_focus_status, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(
                R.id.today_widget_focus_status,
                statusColor(colors, row.statusTone),
            )
            views.setTextViewText(R.id.today_widget_focus_title, row.title)
            views.setTextViewTextSize(
                R.id.today_widget_focus_title, TypedValue.COMPLEX_UNIT_SP,
                (appearance.taskSp + 2).coerceAtMost(20).toFloat(),
            )
            views.setTextColor(R.id.today_widget_focus_title, colors.primaryText)
            views.setTextViewText(R.id.today_widget_focus_time, row.time.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_focus_time, TypedValue.COMPLEX_UNIT_SP,
                appearance.metaSp.toFloat(),
            )
            views.setTextColor(R.id.today_widget_focus_time, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_focus_time,
                if (row.showTime) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(R.id.today_widget_focus_location, row.location.orEmpty())
            views.setTextViewTextSize(
                R.id.today_widget_focus_location, TypedValue.COMPLEX_UNIT_SP,
                (appearance.metaSp - 1).coerceAtLeast(9).toFloat(),
            )
            views.setTextColor(R.id.today_widget_focus_location, colors.secondaryText)
            views.setViewVisibility(
                R.id.today_widget_focus_location,
                if (row.location == null) View.GONE else View.VISIBLE,
            )
            val progress = if (row.progress != null && progressWidthPx > 0) {
                progressBitmap(context, progressWidthPx, row.progress, theme)
            } else {
                null
            }
            views.setViewVisibility(
                R.id.today_widget_focus_progress,
                if (progress == null) View.GONE else View.VISIBLE,
            )
            if (progress != null) {
                views.setImageViewBitmap(R.id.today_widget_focus_progress, progress)
            }
            views.setImageViewResource(
                R.id.today_widget_focus_pill_surface,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_mint_chip_dark
                } else {
                    R.drawable.today_widget_mint_chip_light
                },
            )
            views.setTextViewText(R.id.today_widget_focus_pill_text, currentLabel)
            views.setTextColor(R.id.today_widget_focus_pill_text, colors.spine)
            views.setViewVisibility(
                R.id.today_widget_focus_pill,
                if (row.currentSlot) View.VISIBLE else View.GONE,
            )
            views.setContentDescription(R.id.today_widget_focus_row, row.contentDescription)
            views.setOnClickPendingIntent(
                R.id.today_widget_focus_row, activityIntent(context, widgetId, row.id),
            )
            return views
        }

        private fun buildTomorrowRow(
            context: Context,
            row: WidgetRowPlan,
            plan: WidgetPlan,
            theme: String,
            isLast: Boolean,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.today_widget_tomorrow_row)
            views.setTextViewText(R.id.today_widget_tomorrow_time, row.time.orEmpty())
            views.setTextColor(R.id.today_widget_tomorrow_time, plan.colors.spine)
            views.setTextViewText(R.id.today_widget_tomorrow_title, row.title)
            views.setTextColor(R.id.today_widget_tomorrow_title, plan.colors.primaryText)
            views.setImageViewResource(
                R.id.today_widget_tomorrow_divider,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_divider_dark
                } else {
                    R.drawable.today_widget_row_divider_light
                },
            )
            views.setViewVisibility(
                R.id.today_widget_tomorrow_divider,
                if (isLast) View.GONE else View.VISIBLE,
            )
            return views
        }

        /** 进度文案里的百分比 → 条宽；解析不到时给参考稿的 62%。 */
        private fun progressBitmap(
            context: Context,
            widthPx: Int,
            progressText: String,
            theme: String,
        ): Bitmap? {
            val percent = Regex("([0-9]{1,3})%")
                .find(progressText)
                ?.groupValues?.getOrNull(1)?.toFloatOrNull()
                ?.div(100f)
                ?.coerceIn(0f, 1f)
                ?: 0.62f
            val (track, fill) = if (theme == WidgetPlan.THEME_DARK) {
                0xFF2A312B.toInt() to 0xFFA8CFB8.toInt()
            } else {
                0xFFE3E9E1.toInt() to 0xFF729378.toInt()
            }
            return UsageBarRenderer.bar(
                fraction = percent,
                widthPx = widthPx,
                heightPx = Math.round(4 * context.resources.displayMetrics.density)
                    .coerceAtLeast(1),
                trackColor = track,
                fillColor = fill,
            )?.also { it.density = context.resources.displayMetrics.densityDpi }
        }

        private fun green2Color(theme: String): Int =
            if (theme == WidgetPlan.THEME_DARK) 0xFF8FBF9F.toInt() else 0xFF527B61.toInt()

        private fun dotColor(row: WidgetRowPlan, plan: WidgetPlan, theme: String): Int =
            when (row.statusTone) {
                WidgetItem.STATUS_TONE_ACTIVE ->
                    if (theme == WidgetPlan.THEME_DARK) 0xFF8FBF9F.toInt() else 0xFF6C9872.toInt()
                WidgetItem.STATUS_TONE_ATTENTION -> plan.colors.warn
                WidgetItem.STATUS_TONE_MUTED -> plan.colors.secondaryText
                else ->
                    if (theme == WidgetPlan.THEME_DARK) 0xFF59635A.toInt() else 0xFFC9D3C9.toInt()
            }

        private fun statusColor(colors: WidgetColors, tone: String): Int = when (tone) {
            WidgetItem.STATUS_TONE_ACTIVE -> colors.accentText
            WidgetItem.STATUS_TONE_ATTENTION -> colors.warn
            WidgetItem.STATUS_TONE_MUTED -> colors.secondaryText
            else -> colors.secondaryText
        }

        private const val EMPTY_MISSION = "-"

        private fun planDescription(plan: WidgetPlan): String {
            val parts = mutableListOf<String>()
            plan.featured?.let { parts.add("当前 ${it.title}") }
            plan.next?.let { parts.add("接下来 ${it.title}") }
            if (plan.rows.isNotEmpty()) {
                parts.add(plan.rows.take(3).joinToString("，") { "${it.time.orEmpty()} ${it.title}" })
            }
            if (parts.isEmpty()) parts.add(plan.header.left)
            return parts.joinToString("；")
        }

        private fun activityIntent(context: Context, widgetId: Int, missionId: String?): PendingIntent {
            // Extras do not participate in PendingIntent identity; include instance and row in data.
            val data = Uri.Builder().scheme("missionbook").authority("today-widget")
                .appendPath(widgetId.toString()).apply {
                    if (missionId != null && missionId != EMPTY_MISSION) appendPath(missionId)
                }
                .build()
            val intent = Intent(context, MainActivity::class.java).setAction(OPEN_ACTION).setData(data)
            if (missionId != null && missionId != EMPTY_MISSION) intent.putExtra(MISSION_ID, missionId)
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
 * 与桌面同一份 [TodayWidgetLayoutPlanner]、同一份颜色角色与固定示例快照；
 * 尺寸优先取该尺寸类别已有实例的真实有效尺寸（`sizeSource=widget`），否则用参考尺寸。
 */
internal object TodayWidgetPreview {
    private const val REFERENCE_BAR_WIDTH = 110
    private const val REFERENCE_BAR_HEIGHT = 40
    private const val REFERENCE_SMALL = 109
    private const val REFERENCE_MEDIUM_WIDTH = 220
    private const val REFERENCE_MEDIUM_HEIGHT = 109
    private const val REFERENCE_LARGE_WIDTH = 600
    private const val REFERENCE_LARGE_HEIGHT = 400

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
        val widthPx = Math.round(size.widthDp * density).coerceAtLeast(1)
        val heightPx = Math.round(size.heightDp * density).coerceAtLeast(1)
        val items = sampleItems(context)
        val featured = items.getOrNull(1)
        val request = WidgetPlanRequest(
            sizeClass = sizeClass,
            widthPx = widthPx,
            heightPx = heightPx,
            density = density,
            textMetrics = AndroidWidgetTextMetrics(context),
            appearance = draft,
            state = WidgetSnapshotState.DATA,
            items = items,
            total = SAMPLE_TOTAL,
            labels = TodayWidgetProvider.labels(context, sizeClass, todayDate()),
            theme = theme,
            compact = size.widthDp <= 160 && size.heightDp <= 160,
            featuredItem = featured,
        )
        if (TodayWidgetLayoutPlanner.chooseLayout(
                sizeClass, size.widthDp.toFloat(), size.heightDp.toFloat(),
            ) == TodayWidgetLayout.LARGE_TABLET
        ) {
            val todayLabels = TodayWidgetProvider.labels(context, sizeClass, todayDate())
            val tomorrowLabels = TodayWidgetProvider.tomorrowLabels(context, null)
            val twoColumn = TodayWidgetTwoColumnPlanner.plan(
                WidgetTwoColumnRequest(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    textMetrics = AndroidWidgetTextMetrics(context),
                    appearance = draft,
                    theme = theme,
                    leftState = WidgetSnapshotState.DATA,
                    leftItems = items,
                    leftTotal = SAMPLE_TOTAL,
                    leftLabels = todayLabels,
                    rightState = WidgetSnapshotState.DATA,
                    rightItems = sampleTomorrowItems(context),
                    rightTotal = 3,
                    rightLabels = tomorrowLabels,
                    statsText = todayLabels.stats(1, SAMPLE_TOTAL),
                    completedCount = 1,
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
        val plan = TodayWidgetLayoutPlanner.plan(request)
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
        // 4×4 入口已移除：LARGE 只剩原生预览能力（HyperOS 平板选择器最大 4×2），无实例可取。
        val spec = TodayWidgetProvider.specs.firstOrNull { it.sizeClass == sizeClass }
        val manager = AppWidgetManager.getInstance(context)
        if (spec != null) {
            for (id in manager.getAppWidgetIds(ComponentName(context, spec.provider))) {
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
        }
        return when (sizeClass) {
            WidgetSizeClass.BAR -> PreviewSize(
                REFERENCE_BAR_WIDTH, REFERENCE_BAR_HEIGHT, "reference",
            )
            WidgetSizeClass.SMALL -> PreviewSize(REFERENCE_SMALL, REFERENCE_SMALL, "reference")
            WidgetSizeClass.MEDIUM -> PreviewSize(
                REFERENCE_MEDIUM_WIDTH, REFERENCE_MEDIUM_HEIGHT, "reference",
            )
            WidgetSizeClass.LARGE -> PreviewSize(
                REFERENCE_LARGE_WIDTH, REFERENCE_LARGE_HEIGHT, "reference",
            )
        }
    }

    private const val SAMPLE_TOTAL = 7

    /**
     * 与参考稿一致的 7 条示例：第一条已完成、第二条进行中（带进度），
     * 其余待开始，最后一条自选时间。
     */
    private fun sampleItems(context: Context): List<WidgetItem> {
        val titles = context.resources.getStringArray(R.array.today_widget_sample_titles)
        fun title(index: Int): String =
            titles.getOrNull(index) ?: context.getString(R.string.today_widget_untitled)
        val progress = context.getString(R.string.today_widget_sample_progress)
        val running = context.getString(R.string.today_widget_phase_running)
        val notStarted = context.getString(R.string.today_widget_phase_not_started)
        val closed = context.getString(R.string.today_widget_phase_closed)
        return listOf(
            WidgetItem(
                id = "sample-1", title = title(0), startText = "08:00", endText = "09:40",
                locationText = context.getString(R.string.today_widget_sample_location_2),
                statusText = closed, flexibleTime = false, currentSlot = false,
                progressText = null, statusTone = WidgetItem.STATUS_TONE_MUTED,
            ),
            WidgetItem(
                id = "sample-2", title = title(1), startText = "14:00", endText = "15:40",
                locationText = context.getString(R.string.today_widget_sample_location),
                statusText = running, flexibleTime = false, currentSlot = true,
                progressText = progress, statusTone = WidgetItem.STATUS_TONE_ACTIVE,
            ),
            WidgetItem(
                id = "sample-3", title = title(2), startText = "16:00", endText = "16:50",
                locationText = context.getString(R.string.today_widget_sample_location_3),
                statusText = notStarted, flexibleTime = false, currentSlot = false,
                progressText = null,
            ),
            WidgetItem(
                id = "sample-4", title = title(3), startText = "18:30", endText = "19:20",
                locationText = context.getString(R.string.today_widget_sample_location_4),
                statusText = notStarted, flexibleTime = false, currentSlot = false,
                progressText = null,
            ),
            WidgetItem(
                id = "sample-5", title = title(4), startText = "19:30", endText = "20:10",
                statusText = notStarted, flexibleTime = false, currentSlot = false,
                progressText = null,
            ),
            WidgetItem(
                id = "sample-6", title = title(5), startText = null, endText = null,
                statusText = notStarted, flexibleTime = true, currentSlot = false,
                progressText = null,
            ),
            WidgetItem(
                id = "sample-7", title = title(6), startText = "20:30", endText = "21:00",
                statusText = notStarted, flexibleTime = false, currentSlot = false,
                progressText = null,
            ),
        )
    }

    private fun sampleTomorrowItems(context: Context): List<WidgetItem> {
        val titles = context.resources.getStringArray(R.array.today_widget_sample_titles)
        fun title(index: Int): String =
            titles.getOrNull(index) ?: context.getString(R.string.today_widget_untitled)
        val notStarted = context.getString(R.string.today_widget_phase_not_started)
        return listOf(
            WidgetItem(
                id = "tomorrow-1", title = title(1), startText = "08:30", endText = "10:10",
                statusText = notStarted, flexibleTime = false, currentSlot = false,
                progressText = null, statusTone = WidgetItem.STATUS_TONE_NEUTRAL,
            ),
            WidgetItem(
                id = "tomorrow-2", title = title(2), startText = "14:00", endText = "15:40",
                statusText = notStarted, flexibleTime = false, currentSlot = false,
                progressText = null, statusTone = WidgetItem.STATUS_TONE_NEUTRAL,
            ),
            WidgetItem(
                id = "tomorrow-3", title = title(3), startText = null, endText = null,
                statusText = notStarted, flexibleTime = true, currentSlot = false,
                progressText = null, statusTone = WidgetItem.STATUS_TONE_NEUTRAL,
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
