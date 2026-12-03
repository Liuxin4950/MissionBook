package chat.liuxin.mission_book

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.util.AtomicFile
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import io.flutter.plugin.common.MethodChannel
import org.json.JSONObject
import java.io.File

/** 三档使用统计组件共用一份缓存、一份外观和一个渲染器。 */
class UsageWidgetBar : UsageWidgetProvider(UsageWidgetSizeClass.BAR, 110, 40)
class UsageWidgetSmall : UsageWidgetProvider(UsageWidgetSizeClass.SMALL, 109, 109)
class UsageWidgetMedium : UsageWidgetProvider(UsageWidgetSizeClass.MEDIUM, 220, 109)
class UsageWidgetLarge : UsageWidgetProvider(UsageWidgetSizeClass.LARGE, 220, 220)

/**
 * 使用统计桌面小组件。
 *
 * 数据不由 RemoteViews 现查：无界面 Flutter 入口复用现有 `FileAppUsageRepository`
 * （只读 JSONL；系统聚合兜底保持关闭）生成当日按设备本地日的快照，经 `mission_book/usage_widget` 通道写入
 * 私有缓存；本类只读缓存并用纯规划器排版。刷新由 JobScheduler 承担：添加/改样即时一次，
 * 周期按外观设置 15/30/60 分钟（至少 15 分钟）。
 *
 * 新视觉：亮屏为主值，应用前台/屏幕关闭为两个指标，底部时长对比条；
 * 图表与比例条都画成位图，避免 MIUI/HyperOS 忽略 ClipDrawable level。
 */
abstract class UsageWidgetProvider(
    internal val sizeClass: UsageWidgetSizeClass,
    internal val defaultWidthDp: Int,
    internal val defaultHeightDp: Int,
) : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        UsageWidgetRefreshJob.schedulePeriodic(
            context, UsageWidgetAppearanceStore.read(context).refreshMinutes,
        )
        UsageWidgetRefreshJob.request(context)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) render(context, manager, id, specFor(sizeClass))
        UsageWidgetRefreshJob.schedulePeriodic(
            context, UsageWidgetAppearanceStore.read(context).refreshMinutes,
        )
        UsageWidgetRefreshJob.request(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        options: android.os.Bundle,
    ) {
        render(context, manager, id, specFor(sizeClass))
    }

    override fun onDisabled(context: Context) {
        if (hasInstances(context)) return
        synchronized(snapshotLock) {
            snapshotFile(context).delete()
            File(context.noBackupFilesDir, "usage-widget-v1.json").delete()
        }
        UsageWidgetRefreshJob.cancelPeriodic(context)
    }

    companion object {
        const val OPEN_ACTION = "chat.liuxin.mission_book.OPEN_USAGE_WIDGET"
        private const val MAX_CACHE_BYTES = 128 * 1024
        private val snapshotLock = Any()
        private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

        internal data class UsageProviderSpec(
            val provider: Class<out UsageWidgetProvider>,
            val sizeClass: UsageWidgetSizeClass,
            val defaultWidthDp: Int,
            val defaultHeightDp: Int,
        )

        internal val specs = listOf(
            UsageProviderSpec(UsageWidgetBar::class.java, UsageWidgetSizeClass.BAR, 110, 40),
            UsageProviderSpec(UsageWidgetSmall::class.java, UsageWidgetSizeClass.SMALL, 109, 109),
            UsageProviderSpec(UsageWidgetMedium::class.java, UsageWidgetSizeClass.MEDIUM, 220, 109),
            UsageProviderSpec(UsageWidgetLarge::class.java, UsageWidgetSizeClass.LARGE, 220, 220),
        )

        internal fun specFor(sizeClass: UsageWidgetSizeClass): UsageProviderSpec =
            specs.first { it.sizeClass == sizeClass }

        /** 无界面入口发布快照：先校验，再原子写入，最后重绘所有使用统计实例。 */
        fun publish(context: Context, json: String) {
            val bytes = json.toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_CACHE_BYTES) { "Usage widget snapshot is too large" }
            parseSnapshot(json)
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
            // 旧 v1 缓存口径（应用前台当主指标）不再使用，发布 v2 后删除。
            runCatching { File(context.noBackupFilesDir, "usage-widget-v1.json").delete() }
            updateAll(context)
        }

        fun updateAll(context: Context) {
            redrawAll(context)
        }

        fun redrawAll(context: Context): String {
            val date = java.time.LocalDate.now().toString()
            return renderAll(context, UsageWidgetAppearanceStore.read(context), date)
        }

        internal fun redrawSafely(context: Context): String = runCatching {
            redrawAll(context)
        }.getOrElse {
            android.util.Log.w("MissionBook", "使用统计小组件批量重绘失败", it)
            TodayWidgetProvider.WIDGETS_FAILED
        }

        fun hasInstances(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            return specs.any {
                manager.getAppWidgetIds(ComponentName(context, it.provider)).isNotEmpty()
            }
        }

        /** 日期轮换/开机/升级：缓存日期已过期，先按等待态重绘，再恢复周期与一次刷新。 */
        internal fun onDateChanged(context: Context) {
            updateAll(context)
            UsageWidgetRefreshJob.schedulePeriodic(
                context, UsageWidgetAppearanceStore.read(context).refreshMinutes,
            )
            UsageWidgetRefreshJob.request(context, 1_000)
        }

        private fun snapshotFile(context: Context) =
            AtomicFile(File(context.noBackupFilesDir, "usage-widget-v2.json"))

        internal fun readSnapshot(context: Context): UsageWidgetSnapshot? = synchronized(snapshotLock) {
            runCatching {
                val bytes = snapshotFile(context).readFully()
                require(bytes.size <= MAX_CACHE_BYTES)
                parseSnapshot(bytes.toString(Charsets.UTF_8))
            }.getOrNull()
        }

        internal fun parseSnapshot(json: String): UsageWidgetSnapshot {
            val root = JSONObject(json)
            require(root.getInt("schemaVersion") == 2) { "schemaVersion 只支持 2" }
            val date = root.getString("date")
            require(datePattern.matches(date)) { "date 必须是 YYYY-MM-DD" }
            val screen = root.getInt("screenOnSeconds")
            val app = root.getInt("appSeconds")
            require(app >= 0 && screen >= 0) { "使用时长不能为负" }
            val screenOff = if (root.isNull("screenOffSeconds")) {
                null
            } else {
                root.getInt("screenOffSeconds").also { require(it >= 0) { "screenOff 不能为负" } }
            }
            val elapsed = root.optInt("elapsedSeconds", 0).coerceAtLeast(0)
            val coverage = root.getString("screenCoverage")
            require(coverage in setOf("full", "partial", "missing")) { "screenCoverage 非法" }
            fun hours(key: String): List<Int> {
                val array = root.getJSONArray(key)
                require(array.length() == 24) { "$key 必须有 24 项" }
                return List(24) { index ->
                    array.getInt(index).also { require(it >= 0) { "$key 不能为负" } }
                }
            }
            val hourly = hours("hourly")
            val screenHourly = hours("screenHourly")
            val appsJson = root.getJSONArray("apps")
            require(appsJson.length() <= 8) { "apps 最多 8 条" }
            val apps = List(appsJson.length()) { index ->
                val item = appsJson.getJSONObject(index)
                val label = item.getString("label").trim()
                require(label.isNotEmpty() && label.length <= 80) { "app.label 非法" }
                val seconds = item.getInt("seconds")
                require(seconds >= 0) { "app.seconds 不能为负" }
                val share = item.getDouble("share")
                require(share.isFinite() && share >= 0.0 && share <= 1.0) { "app.share 必须在 0–1" }
                UsageAppEntry(label, seconds, share.toFloat())
            }
            return UsageWidgetSnapshot(
                date = date,
                screenOnSeconds = screen,
                appSeconds = app,
                screenOffSeconds = screenOff,
                elapsedSeconds = elapsed,
                screenCoverage = coverage,
                hourly = hourly,
                screenHourly = screenHourly,
                apps = apps,
                generatedAt = root.optLong("generatedAt", 0L),
            )
        }

        private fun renderAll(
            context: Context,
            appearance: UsageWidgetAppearance,
            date: String,
        ): String {
            val manager = AppWidgetManager.getInstance(context)
            var total = 0
            var failed = 0
            for (spec in specs) {
                for (id in manager.getAppWidgetIds(ComponentName(context, spec.provider))) {
                    total++
                    try {
                        render(context, manager, id, spec)
                    } catch (error: Exception) {
                        failed++
                        android.util.Log.w("MissionBook", "使用统计小组件重绘失败：$id", error)
                    }
                }
            }
            return when {
                total == 0 -> TodayWidgetProvider.WIDGETS_NO_INSTANCES
                failed == 0 -> TodayWidgetProvider.WIDGETS_REQUESTED
                failed == total -> TodayWidgetProvider.WIDGETS_FAILED
                else -> TodayWidgetProvider.WIDGETS_PARTIAL_FAILURE
            }
        }

        private fun render(
            context: Context,
            manager: AppWidgetManager,
            id: Int,
            spec: UsageProviderSpec,
        ) {
            val date = java.time.LocalDate.now().toString()
            val appearance = UsageWidgetAppearanceStore.read(context)
            val theme = TodayWidgetProvider.resolveTheme(context, appearance.theme)
            val size = TodayWidgetSizes.current(
                manager.getAppWidgetOptions(id), spec.defaultWidthDp, spec.defaultHeightDp,
            )
            val density = context.resources.displayMetrics.density
            val status = AssistantUsageMonitorService.status(context)
            val snapshot = readSnapshotFor(context, date)
            val state = stateFor(status, snapshot)
            val widthPx = Math.round(size.width * density).coerceAtLeast(1)
            val heightPx = Math.round(size.height * density).coerceAtLeast(1)
            val plan = UsageWidgetPlanner.plan(
                UsageWidgetPlanRequest(
                    sizeClass = spec.sizeClass,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    textMetrics = AndroidWidgetTextMetrics(context),
                    appearance = appearance,
                    state = state,
                    snapshot = snapshot,
                    labels = labels(context, date),
                    theme = theme,
                ),
            )
            manager.updateAppWidget(id, applyPlan(context, id, plan, widthPx, heightPx))
        }

        private fun readSnapshotFor(context: Context, date: String): UsageWidgetSnapshot? =
            readSnapshot(context)?.takeIf { it.date == date }

        internal fun stateFor(
            status: Map<String, Any?>,
            snapshot: UsageWidgetSnapshot?,
        ): UsageWidgetState = when {
            status["granted"] != true -> UsageWidgetState.PERMISSION
            status["enabled"] != true || status["paused"] == true ->
                UsageWidgetState.DISABLED
            snapshot == null -> UsageWidgetState.WAITING
            !snapshot.hasData -> UsageWidgetState.EMPTY
            else -> UsageWidgetState.DATA
        }

        internal fun labels(context: Context, date: String): UsageWidgetLabels {
            val month = date.substring(5, 7).toIntOrNull() ?: 0
            val dayOfMonth = date.substring(8, 10).toIntOrNull() ?: 0
            return UsageWidgetLabels(
                title = context.getString(R.string.usage_widget_title),
                date = context.getString(R.string.today_widget_date_long, month, dayOfMonth),
                permission = context.getString(R.string.usage_widget_permission),
                permissionHint = context.getString(R.string.usage_widget_permission_hint),
                disabled = context.getString(R.string.usage_widget_disabled),
                disabledHint = context.getString(R.string.usage_widget_disabled_hint),
                waiting = context.getString(R.string.usage_widget_waiting),
                waitingHint = context.getString(R.string.usage_widget_waiting_hint),
                empty = context.getString(R.string.usage_widget_empty),
                emptyHint = context.getString(R.string.usage_widget_empty_hint),
                heroLabel = context.getString(R.string.usage_widget_hero_label),
                metricApp = context.getString(R.string.usage_widget_metric_app),
                metricOff = context.getString(R.string.usage_widget_metric_off),
                metricScreenShort = context.getString(R.string.usage_widget_metric_screen_short),
                metricOffShort = context.getString(R.string.usage_widget_metric_off_short),
                rankHead = context.getString(R.string.usage_widget_rank_head),
                rankTail = context.getString(R.string.usage_widget_rank_tail),
                topAppMeta = { foreground, share ->
                    context.getString(R.string.usage_widget_top_app_meta, foreground, share)
                },
                partial = context.getString(R.string.usage_widget_partial),
                footer = context.getString(R.string.usage_widget_footer),
                topApps = context.getString(R.string.usage_widget_top_apps),
            )
        }

        internal fun surfaceDrawable(theme: String, radiusDp: Int): Int = when (theme) {
            WidgetPlan.THEME_DARK -> when (radiusDp) {
                8 -> R.drawable.usage_widget_background_dark_r8
                12 -> R.drawable.usage_widget_background_dark_r12
                else -> R.drawable.usage_widget_background_dark
            }
            else -> when (radiusDp) {
                8 -> R.drawable.usage_widget_background_light_r8
                12 -> R.drawable.usage_widget_background_light_r12
                else -> R.drawable.usage_widget_background_light
            }
        }

        /** 桌面、预览共用的 RemoteViews 应用器；按规划器选出的版式分发。 */
        internal fun applyPlan(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
            widthPx: Int,
            heightPx: Int,
        ): RemoteViews = when (plan.layout) {
            UsageWidgetLayout.BAR -> applyBar(context, widgetId, plan)
            UsageWidgetLayout.SMALL -> applySmall(context, widgetId, plan)
            UsageWidgetLayout.MEDIUM -> applyMedium(context, widgetId, plan)
            UsageWidgetLayout.LARGE -> applyLarge(context, widgetId, plan)
            UsageWidgetLayout.WIDE -> applyWide(context, widgetId, plan)
        }

        private fun applySurface(views: RemoteViews, plan: UsageWidgetPlan) {
            views.setImageViewResource(
                R.id.usage_widget_card_surface,
                surfaceDrawable(plan.theme, plan.metrics.radiusDp),
            )
        }

        private fun applyHeader(views: RemoteViews, plan: UsageWidgetPlan) {
            views.setTextViewText(R.id.usage_widget_title, plan.title)
            views.setTextViewTextSize(
                R.id.usage_widget_title, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.headerSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_title, plan.colors.primaryText)
            views.setTextViewText(R.id.usage_widget_date, plan.date)
            views.setTextViewTextSize(
                R.id.usage_widget_date, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_date, plan.colors.secondaryText)
        }

        private fun applyHero(views: RemoteViews, plan: UsageWidgetPlan) {
            val hero = plan.hero
            val hours = hero?.hours
            views.setTextViewText(R.id.usage_widget_hero_hours, hours.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_hero_hours, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.heroSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_hero_hours, plan.colors.spine)
            views.setViewVisibility(
                R.id.usage_widget_hero_hours,
                if (hours.isNullOrEmpty()) View.GONE else View.VISIBLE,
            )
            views.setTextViewTextSize(
                R.id.usage_widget_hero_hours_unit, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.heroUnitSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_hero_hours_unit, plan.colors.spine)
            views.setViewVisibility(
                R.id.usage_widget_hero_hours_unit,
                if (hours.isNullOrEmpty()) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_hero_minutes, hero?.minutes.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_hero_minutes, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.heroSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_hero_minutes, plan.colors.spine)
            views.setTextViewTextSize(
                R.id.usage_widget_hero_minutes_unit, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.heroUnitSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_hero_minutes_unit, plan.colors.spine)
        }

        private fun applyMetrics(views: RemoteViews, plan: UsageWidgetPlan) {
            val app = plan.metricPairs.getOrNull(0)
            val off = plan.metricPairs.getOrNull(1)
            views.setViewVisibility(
                R.id.usage_widget_metric_app_block,
                if (app == null) View.GONE else View.VISIBLE,
            )
            if (app != null) {
                views.setTextViewText(R.id.usage_widget_metric_app_label, app.label)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_app_label, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricLabelSp.toFloat(),
                )
                views.setTextColor(R.id.usage_widget_metric_app_label, plan.colors.secondaryText)
                views.setTextViewText(R.id.usage_widget_metric_app_value, app.value)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_app_value, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricValueSp.toFloat(),
                )
                views.setTextColor(R.id.usage_widget_metric_app_value, plan.colors.primaryText)
            }
            views.setViewVisibility(
                R.id.usage_widget_metric_off_block,
                if (off == null) View.GONE else View.VISIBLE,
            )
            if (off != null) {
                views.setTextViewText(R.id.usage_widget_metric_off_label, off.label)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_off_label, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricLabelSp.toFloat(),
                )
                views.setTextColor(R.id.usage_widget_metric_off_label, plan.colors.secondaryText)
                views.setTextViewText(R.id.usage_widget_metric_off_value, off.value)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_off_value, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricValueSp.toFloat(),
                )
                views.setTextColor(R.id.usage_widget_metric_off_value, plan.colors.primaryText)
            }
        }

        private fun applyCompare(
            context: Context,
            views: RemoteViews,
            plan: UsageWidgetPlan,
            widthPx: Int,
        ) {
            val compare = plan.compare
            val bitmap = if (compare != null && widthPx > 0 && plan.metrics.compareHeightPx > 0) {
                val (track, on, front) = compareColors(plan.theme)
                UsageBarRenderer.compare(
                    widthPx = widthPx,
                    heightPx = plan.metrics.compareHeightPx,
                    trackColor = track,
                    onColor = on,
                    frontColor = front,
                    onFraction = compare.onFraction,
                    frontFraction = compare.frontFraction,
                )?.also { it.density = context.resources.displayMetrics.densityDpi }
            } else {
                null
            }
            views.setViewVisibility(
                R.id.usage_widget_compare,
                if (bitmap == null) View.GONE else View.VISIBLE,
            )
            if (bitmap != null) {
                views.setImageViewBitmap(R.id.usage_widget_compare, bitmap)
            }
        }

        private fun applyChart(
            context: Context,
            views: RemoteViews,
            plan: UsageWidgetPlan,
        ) {
            val chart = plan.chart
            val bitmap = if (chart.visible && plan.metrics.chartHeightPx > 0) {
                chartBitmap(
                    context,
                    chart.levels,
                    chart.screenLevels,
                    plan.metrics.chartWidthPx,
                    plan.metrics.chartHeightPx,
                    plan.colors.spine,
                )
            } else {
                null
            }
            views.setViewVisibility(
                R.id.usage_widget_chart,
                if (bitmap == null) View.GONE else View.VISIBLE,
            )
            views.setViewVisibility(
                R.id.usage_widget_axis,
                if (bitmap == null) View.GONE else View.VISIBLE,
            )
            if (bitmap != null) {
                views.setImageViewBitmap(R.id.usage_widget_chart, bitmap)
                views.setContentDescription(R.id.usage_widget_chart, chart.description)
            }
        }

        private fun applyApps(
            context: Context,
            views: RemoteViews,
            widgetId: Int,
            plan: UsageWidgetPlan,
            barWidthPx: Int,
        ) {
            views.removeAllViews(R.id.usage_widget_apps)
            for ((index, row) in plan.apps.withIndex()) {
                views.addView(
                    R.id.usage_widget_apps,
                    buildAppRow(
                        context = context,
                        widgetId = widgetId,
                        colors = plan.colors,
                        theme = plan.theme,
                        appSp = plan.metrics.appSp,
                        metaSp = plan.metrics.metaSp,
                        row = row,
                        barWidthPx = barWidthPx,
                        showDivider = index < plan.apps.lastIndex,
                    ),
                )
            }
            views.setViewVisibility(
                R.id.usage_widget_apps,
                if (plan.apps.isEmpty()) View.GONE else View.VISIBLE,
            )
        }

        private fun setMessage(
            views: RemoteViews,
            plan: UsageWidgetPlan,
            dataId: Int,
        ) {
            val hasData = plan.state == UsageWidgetState.DATA && plan.hero != null
            views.setViewVisibility(dataId, if (hasData) View.VISIBLE else View.GONE)
            views.setViewVisibility(
                R.id.usage_widget_message_group,
                if (hasData) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_message, plan.message.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_message, TypedValue.COMPLEX_UNIT_SP, 14f,
            )
            views.setTextColor(R.id.usage_widget_message, plan.colors.primaryText)
            views.setTextViewText(R.id.usage_widget_hint, plan.hint.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_hint, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_hint, plan.colors.secondaryText)
        }

        private fun setFooter(views: RemoteViews, plan: UsageWidgetPlan) {
            views.setTextViewText(R.id.usage_widget_footer, plan.footer.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_footer, TypedValue.COMPLEX_UNIT_SP,
                plan.metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_footer, plan.colors.secondaryText)
            views.setViewVisibility(
                R.id.usage_widget_footer,
                if (plan.footer == null) View.GONE else View.VISIBLE,
            )
        }

        private fun applySmall(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget)
            applySurface(views, plan)
            views.setViewPadding(
                R.id.usage_widget_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(views, plan)
            applyHero(views, plan)
            views.setTextViewText(R.id.usage_widget_hero_label, plan.heroLabel)
            views.setTextColor(R.id.usage_widget_hero_label, plan.colors.secondaryText)
            setMessage(views, plan, R.id.usage_widget_small_data)

            val app = plan.metricPairs.getOrNull(0)
            val off = plan.metricPairs.getOrNull(1)
            views.setViewVisibility(
                R.id.usage_widget_metric_chip_app,
                if (app == null) View.GONE else View.VISIBLE,
            )
            if (app != null) {
                views.setImageViewResource(
                    R.id.usage_widget_metric_chip_app_surface,
                    if (plan.theme == WidgetPlan.THEME_DARK) {
                        R.drawable.usage_widget_metric_chip_dark
                    } else {
                        R.drawable.usage_widget_metric_chip_light
                    },
                )
                views.setTextViewText(R.id.usage_widget_metric_app_label, app.label)
                views.setTextColor(R.id.usage_widget_metric_app_label, plan.colors.secondaryText)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_app_label, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricLabelSp.toFloat(),
                )
                views.setTextViewText(R.id.usage_widget_metric_app_value, app.value)
                views.setTextColor(R.id.usage_widget_metric_app_value, plan.colors.primaryText)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_app_value, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricValueSp.toFloat(),
                )
            }
            views.setViewVisibility(
                R.id.usage_widget_metric_chip_off,
                if (off == null) View.GONE else View.VISIBLE,
            )
            if (off != null) {
                views.setImageViewResource(
                    R.id.usage_widget_metric_chip_off_surface,
                    if (plan.theme == WidgetPlan.THEME_DARK) {
                        R.drawable.usage_widget_metric_chip_dark
                    } else {
                        R.drawable.usage_widget_metric_chip_light
                    },
                )
                views.setTextViewText(R.id.usage_widget_metric_off_label, off.label)
                views.setTextColor(R.id.usage_widget_metric_off_label, plan.colors.secondaryText)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_off_label, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricLabelSp.toFloat(),
                )
                views.setTextViewText(R.id.usage_widget_metric_off_value, off.value)
                views.setTextColor(R.id.usage_widget_metric_off_value, plan.colors.primaryText)
                views.setTextViewTextSize(
                    R.id.usage_widget_metric_off_value, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricValueSp.toFloat(),
                )
            }
            applyCompare(context, views, plan, plan.metrics.chartWidthPx)
            applyChart(context, views, plan)
            setFooter(views, plan)
            val target = targetIntent(context, widgetId, plan)
            views.setOnClickPendingIntent(R.id.usage_widget_root, target)
            views.setOnClickPendingIntent(R.id.usage_widget_header, target)
            views.setOnClickPendingIntent(R.id.usage_widget_message, target)
            views.setContentDescription(R.id.usage_widget_root, plan.contentDescription)
            return views
        }

        private fun applyMedium(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_medium)
            applySurface(views, plan)
            views.setViewPadding(
                R.id.usage_widget_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(views, plan)
            applyHero(views, plan)
            views.setTextViewText(R.id.usage_widget_hero_label, plan.heroLabel)
            views.setTextColor(R.id.usage_widget_hero_label, plan.colors.secondaryText)
            applyMetrics(views, plan)
            setMessage(views, plan, R.id.usage_widget_medium_data)
            applyCompare(context, views, plan, plan.metrics.chartWidthPx)

            val topApp = plan.topApp
            views.setViewVisibility(
                R.id.usage_widget_top_app,
                if (topApp == null) View.GONE else View.VISIBLE,
            )
            if (topApp != null) {
                views.setTextViewText(R.id.usage_widget_top_app_initial, topApp.initial)
                views.setTextColor(
                    R.id.usage_widget_top_app_initial,
                    if (plan.theme == WidgetPlan.THEME_DARK) {
                        plan.colors.onAccent
                    } else {
                        plan.colors.spine
                    },
                )
                views.setTextViewTextSize(
                    R.id.usage_widget_top_app_initial, TypedValue.COMPLEX_UNIT_SP, 10f,
                )
                views.setTextViewText(R.id.usage_widget_top_app_label, topApp.label)
                views.setTextColor(R.id.usage_widget_top_app_label, plan.colors.primaryText)
                views.setTextViewTextSize(
                    R.id.usage_widget_top_app_label, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.appSp.toFloat(),
                )
                views.setTextViewText(R.id.usage_widget_top_app_meta, topApp.meta)
                views.setTextColor(R.id.usage_widget_top_app_meta, plan.colors.secondaryText)
                views.setTextViewTextSize(
                    R.id.usage_widget_top_app_meta, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metaSp.toFloat(),
                )
            }
            setFooter(views, plan)
            val target = targetIntent(context, widgetId, plan)
            views.setOnClickPendingIntent(R.id.usage_widget_root, target)
            views.setOnClickPendingIntent(R.id.usage_widget_header, target)
            views.setOnClickPendingIntent(R.id.usage_widget_message, target)
            views.setContentDescription(R.id.usage_widget_root, plan.contentDescription)
            return views
        }

        private fun applyLarge(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_large)
            applySurface(views, plan)
            views.setViewPadding(
                R.id.usage_widget_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(views, plan)
            applyHero(views, plan)
            views.setTextViewText(R.id.usage_widget_hero_label, plan.heroLabel)
            views.setTextColor(R.id.usage_widget_hero_label, plan.colors.secondaryText)
            applyMetrics(views, plan)
            setMessage(views, plan, R.id.usage_widget_large_data)
            applyChart(context, views, plan)
            views.setTextViewText(R.id.usage_widget_rank_head_label, plan.rankHead)
            views.setTextColor(R.id.usage_widget_rank_head_label, plan.colors.primaryText)
            views.setTextViewText(R.id.usage_widget_rank_head_tail, plan.rankTail)
            views.setTextColor(R.id.usage_widget_rank_head_tail, plan.colors.secondaryText)
            applyApps(context, views, widgetId, plan, plan.metrics.rankWidthPx)
            setFooter(views, plan)
            val target = targetIntent(context, widgetId, plan)
            views.setOnClickPendingIntent(R.id.usage_widget_root, target)
            views.setOnClickPendingIntent(R.id.usage_widget_header, target)
            views.setOnClickPendingIntent(R.id.usage_widget_message, target)
            views.setContentDescription(R.id.usage_widget_root, plan.contentDescription)
            return views
        }

        private fun applyWide(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_two_column)
            applySurface(views, plan)
            views.setViewPadding(
                R.id.usage_widget_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            applyHeader(views, plan)
            applyHero(views, plan)
            applyMetrics(views, plan)
            setMessage(views, plan, R.id.usage_widget_columns)
            applyChart(context, views, plan)
            views.setTextViewText(R.id.usage_widget_rank_head_label, plan.rankHead)
            views.setTextColor(R.id.usage_widget_rank_head_label, plan.colors.primaryText)
            views.setTextViewText(R.id.usage_widget_rank_head_tail, plan.rankTail)
            views.setTextColor(R.id.usage_widget_rank_head_tail, plan.colors.secondaryText)
            applyApps(context, views, widgetId, plan, plan.metrics.rankWidthPx)
            setFooter(views, plan)
            val target = targetIntent(context, widgetId, plan)
            views.setOnClickPendingIntent(R.id.usage_widget_root, target)
            views.setOnClickPendingIntent(R.id.usage_widget_header, target)
            views.setOnClickPendingIntent(R.id.usage_widget_message, target)
            views.setContentDescription(R.id.usage_widget_root, plan.contentDescription)
            return views
        }

        private fun applyBar(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_bar)
            applySurface(views, plan)
            views.setViewPadding(
                R.id.usage_widget_bar_content,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
                plan.metrics.horizontalPaddingPx,
                plan.metrics.verticalPaddingPx,
            )
            val hasData = plan.state == UsageWidgetState.DATA && plan.hero != null
            views.setViewVisibility(
                R.id.usage_widget_bar_data,
                if (hasData) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(R.id.usage_widget_bar_message, plan.message.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_bar_message, TypedValue.COMPLEX_UNIT_SP, 12f,
            )
            views.setTextColor(R.id.usage_widget_bar_message, plan.colors.primaryText)
            views.setViewVisibility(
                R.id.usage_widget_bar_message,
                if (hasData) View.GONE else View.VISIBLE,
            )
            if (hasData) {
                val on = plan.metricPairs.getOrNull(0)
                val off = plan.metricPairs.getOrNull(1)
                views.setTextViewText(R.id.usage_widget_bar_label_on, on?.label.orEmpty())
                views.setTextColor(
                    R.id.usage_widget_bar_label_on, plan.colors.secondaryText,
                )
                views.setTextViewTextSize(
                    R.id.usage_widget_bar_label_on, TypedValue.COMPLEX_UNIT_SP, 9f,
                )
                views.setTextViewText(R.id.usage_widget_bar_total, on?.value.orEmpty())
                views.setTextViewTextSize(
                    R.id.usage_widget_bar_total, TypedValue.COMPLEX_UNIT_SP,
                    plan.metrics.metricValueSp.toFloat(),
                )
                views.setTextColor(R.id.usage_widget_bar_total, plan.colors.spine)
                views.setTextViewText(R.id.usage_widget_bar_label_off, off?.label.orEmpty())
                views.setTextColor(
                    R.id.usage_widget_bar_label_off, plan.colors.secondaryText,
                )
                views.setTextViewTextSize(
                    R.id.usage_widget_bar_label_off, TypedValue.COMPLEX_UNIT_SP, 9f,
                )
                views.setTextViewText(R.id.usage_widget_bar_off, off?.value.orEmpty())
                views.setTextViewTextSize(
                    R.id.usage_widget_bar_off, TypedValue.COMPLEX_UNIT_SP, 14f,
                )
                views.setTextColor(R.id.usage_widget_bar_off, plan.colors.primaryText)
                views.setImageViewResource(
                    R.id.usage_widget_bar_divider,
                    if (plan.theme == WidgetPlan.THEME_DARK) {
                        R.drawable.today_widget_row_divider_dark
                    } else {
                        R.drawable.today_widget_row_divider_light
                    },
                )
                applyCompare(context, views, plan, plan.metrics.chartWidthPx.coerceAtLeast(
                    plan.metrics.metricValueSp,
                ))
            }
            views.setOnClickPendingIntent(
                R.id.usage_widget_bar_root, targetIntent(context, widgetId, plan),
            )
            views.setContentDescription(R.id.usage_widget_bar_root, plan.contentDescription)
            return views
        }

        /**
         * 图表位图限制最长边 300px：RemoteViews 通过 Binder 传 Bitmap，
         * 直接传平板全尺寸 ARGB 会接近/超过 1MB 事务上限。ImageView 用 fitXY 放大，
         * 柱形比例不变，渲染分辨率足够。
         */
        private fun chartBitmap(
            context: Context,
            levels: List<Int>,
            screenLevels: List<Int>,
            widthPx: Int,
            heightPx: Int,
            barColor: Int,
        ): Bitmap? {
            if (widthPx <= 0 || heightPx <= 0) return null
            // 高度必须是规划的全高，ImageView 才能以 wrap_content 撑满；只压缩宽度，
            // 把 ARGB 位图控制在约 600KB（RemoteViews/Binder 事务安全）。
            val maxWidth = (600_000 / (heightPx * 4)).coerceAtLeast(48)
            val width = minOf(widthPx, maxWidth).coerceAtLeast(1)
            return UsageChartRenderer.render(
                levels = levels,
                screenLevels = screenLevels,
                widthPx = width,
                heightPx = heightPx,
                density = 1f,
                barColor = barColor,
            )?.also {
                // 与设备 density 对齐，避免 BitmapDrawable 以 160dpi 为基准把高度放大。
                it.density = context.resources.displayMetrics.densityDpi
            }
        }

        private fun buildAppRow(
            context: Context,
            widgetId: Int,
            colors: WidgetColors,
            theme: String,
            appSp: Int,
            metaSp: Int,
            row: UsageAppRowPlan,
            barWidthPx: Int,
            showDivider: Boolean,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_app_row)
            val density = context.resources.displayMetrics.density
            // 行高保持内容自然高度并加一点余量：不再按规划高度拉伸，
            // 避免 Launcher 分配的可用高度比规划小时把最后一行裁掉一半。
            val extra = Math.round(3f * density)
            views.setViewPadding(
                R.id.usage_widget_app_row,
                0,
                extra,
                0,
                extra,
            )
            views.setTextViewText(R.id.usage_widget_app_rank, row.rank)
            views.setTextColor(R.id.usage_widget_app_rank, colors.secondaryText)
            views.setTextViewTextSize(
                R.id.usage_widget_app_rank, TypedValue.COMPLEX_UNIT_SP, 9f,
            )
            views.setTextViewText(R.id.usage_widget_app_label, row.label)
            views.setTextColor(R.id.usage_widget_app_label, colors.primaryText)
            views.setTextViewTextSize(
                R.id.usage_widget_app_label, TypedValue.COMPLEX_UNIT_SP, appSp.toFloat(),
            )
            views.setTextViewText(R.id.usage_widget_app_duration, row.duration)
            views.setTextColor(R.id.usage_widget_app_duration, colors.spine)
            views.setTextViewTextSize(
                R.id.usage_widget_app_duration, TypedValue.COMPLEX_UNIT_SP,
                metaSp.toFloat(),
            )
            val bar = if (barWidthPx > 0) {
                UsageBarRenderer.bar(
                    fraction = row.barFraction,
                    widthPx = barWidthPx,
                    heightPx = (3f * density).toInt().coerceAtLeast(1),
                    trackColor = colors.hairline,
                    fillColor = colors.spine,
                )?.also { it.density = context.resources.displayMetrics.densityDpi }
            } else {
                null
            }
            views.setViewVisibility(
                R.id.usage_widget_app_bar,
                if (bar == null) View.GONE else View.VISIBLE,
            )
            if (bar != null) {
                views.setImageViewBitmap(R.id.usage_widget_app_bar, bar)
            }
            views.setImageViewResource(
                R.id.usage_widget_app_divider,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.today_widget_row_divider_dark
                } else {
                    R.drawable.today_widget_row_divider_light
                },
            )
            views.setViewVisibility(
                R.id.usage_widget_app_divider,
                if (showDivider) View.VISIBLE else View.GONE,
            )
            views.setContentDescription(
                R.id.usage_widget_app_row,
                "${row.label}，${row.duration}，占比 ${row.shareText}",
            )
            views.setOnClickPendingIntent(
                R.id.usage_widget_app_row, openUsageIntent(context, widgetId),
            )
            return views
        }

        private fun compareColors(theme: String): Triple<Int, Int, Int> =
            if (theme == WidgetPlan.THEME_DARK) {
                Triple(0xFF2A312B.toInt(), 0xFF3A4C3F.toInt(), 0xFFA8CFB8.toInt())
            } else {
                Triple(0xFFE6EBE5.toInt(), 0xFFB7CDB8.toInt(), 0xFF527B61.toInt())
            }

        private fun targetIntent(context: Context, widgetId: Int, plan: UsageWidgetPlan): PendingIntent =
            if (plan.state == UsageWidgetState.PERMISSION) {
                usageAccessIntent(context, widgetId)
            } else {
                openUsageIntent(context, widgetId)
            }

        /** 设置内预览：同一规划器 + 固定示例快照 + 同一 RemoteViews 渲染器。 */
        internal fun renderPreviewPng(
            context: Context,
            plan: UsageWidgetPlan,
            widthPx: Int,
            heightPx: Int,
        ): ByteArray {
            val views = applyPlan(context, 0, plan, widthPx, heightPx)
            return TodayWidgetProvider.renderRemoteViewsPng(context, views, widthPx, heightPx)
        }

        private fun openUsageIntent(context: Context, widgetId: Int): PendingIntent {
            val data = Uri.Builder().scheme("missionbook").authority("usage-widget")
                .appendPath(widgetId.toString()).build()
            val intent = Intent(context, MainActivity::class.java)
                .setAction(OPEN_ACTION)
                .setData(data)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(
                context, widgetId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun usageAccessIntent(context: Context, widgetId: Int): PendingIntent {
            val data = Uri.Builder().scheme("missionbook").authority("usage-widget-auth")
                .appendPath(widgetId.toString()).build()
            val intent = Intent(context, AssistantUsageAccessActivity::class.java)
                .setData(data)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(
                context, widgetId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

/** 设置预览：纯计算，不写偏好、不更新 Launcher。 */
internal object UsageWidgetPreview {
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
        val appearance = UsageWidgetAppearance.fromMap(appearanceMap)
        val sizeClass = UsageWidgetSizeClass.fromWire(args["sizeClass"] as? String)
            ?: throw IllegalArgumentException("sizeClass 取值非法")
        val themeArgument = (args["theme"] as? String) ?: UsageWidgetAppearance.THEME_SYSTEM
        require(themeArgument in UsageWidgetAppearance.THEMES) { "theme 取值非法：$themeArgument" }
        val theme = TodayWidgetProvider.resolveTheme(context, themeArgument)
        val size = previewSize(context, sizeClass)
        val density = context.resources.displayMetrics.density
        val widthPx = Math.round(size.widthDp * density).coerceAtLeast(1)
        val heightPx = Math.round(size.heightDp * density).coerceAtLeast(1)
        val sample = sampleSnapshot(context)
        val plan = UsageWidgetPlanner.plan(
            UsageWidgetPlanRequest(
                sizeClass = sizeClass,
                widthPx = widthPx,
                heightPx = heightPx,
                density = density,
                textMetrics = AndroidWidgetTextMetrics(context),
                appearance = appearance,
                state = UsageWidgetState.DATA,
                snapshot = sample,
                labels = UsageWidgetProvider.labels(context, todayDate()),
                theme = theme,
            ),
        )
        return UsageWidgetPreviewPayload.build(
            plan = plan,
            sizeClass = sizeClass,
            sizeSource = size.source,
            widthDp = size.widthDp,
            heightDp = size.heightDp,
        ).toMutableMap().apply {
            put(
                "renderedPng",
                UsageWidgetProvider.renderPreviewPng(context, plan, widthPx, heightPx),
            )
        }
    }

    private data class PreviewSize(val widthDp: Int, val heightDp: Int, val source: String)

    private fun previewSize(context: Context, sizeClass: UsageWidgetSizeClass): PreviewSize {
        val spec = UsageWidgetProvider.specFor(sizeClass)
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, spec.provider))
        for (id in ids) {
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
            UsageWidgetSizeClass.BAR -> PreviewSize(
                REFERENCE_BAR_WIDTH, REFERENCE_BAR_HEIGHT, "reference",
            )
            UsageWidgetSizeClass.SMALL -> PreviewSize(REFERENCE_SMALL, REFERENCE_SMALL, "reference")
            UsageWidgetSizeClass.MEDIUM -> PreviewSize(
                REFERENCE_MEDIUM_WIDTH, REFERENCE_MEDIUM_HEIGHT, "reference",
            )
            UsageWidgetSizeClass.LARGE -> PreviewSize(REFERENCE_LARGE, REFERENCE_LARGE, "reference")
        }
    }

    /** 与参考稿一致的示例：亮屏 3:12、前台 2:46、熄屏 11:18，五个应用。 */
    private fun sampleSnapshot(context: Context): UsageWidgetSnapshot {
        val labels = context.resources.getStringArray(R.array.usage_widget_sample_apps)
        val hourly = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 1440, 1260, 1800, 1620,
            480, 2040, 1320, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        )
        val screenHourly = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 1800, 1440, 2160, 1800,
            720, 2160, 1440, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        )
        val entries = listOf(
            Triple(0, 3840, 0.39f),
            Triple(1, 2580, 0.26f),
            Triple(2, 1560, 0.16f),
            Triple(3, 1140, 0.11f),
            Triple(4, 720, 0.07f),
        )
        return UsageWidgetSnapshot(
            date = todayDate(),
            screenOnSeconds = 11520,
            appSeconds = 9960,
            screenOffSeconds = 40680,
            elapsedSeconds = 52200,
            screenCoverage = "full",
            hourly = hourly.toList(),
            screenHourly = screenHourly.toList(),
            apps = entries.map { (index, seconds, share) ->
                UsageAppEntry(labels.getOrNull(index) ?: "示例应用", seconds, share)
            },
            generatedAt = System.currentTimeMillis(),
        )
    }

    private fun todayDate(): String =
        java.time.LocalDate.now().toString()
}

/** 预览回执的纯组装，键名与 Dart 侧严格对齐。 */
internal object UsageWidgetPreviewPayload {
    fun build(
        plan: UsageWidgetPlan,
        sizeClass: UsageWidgetSizeClass,
        sizeSource: String,
        widthDp: Int,
        heightDp: Int,
    ): Map<String, Any?> = linkedMapOf(
        "version" to UsageWidgetAppearance.VERSION,
        "sizeClass" to sizeClass.wire,
        "sizeSource" to sizeSource,
        "widthDp" to widthDp,
        "heightDp" to heightDp,
        "theme" to plan.theme,
        "state" to plan.state.name.lowercase(),
        "layout" to plan.layout.wire,
        "colors" to linkedMapOf(
            "surface" to plan.colors.surface,
            "content" to plan.colors.content,
            "primaryText" to plan.colors.primaryText,
            "secondaryText" to plan.colors.secondaryText,
            "accent" to plan.colors.accentText,
            "accentSurface" to plan.colors.accentSurface,
            "onAccent" to plan.colors.onAccent,
            "warn" to plan.colors.warn,
            "hairline" to plan.colors.hairline,
        ),
        "metrics" to linkedMapOf(
            "horizontalPadding" to plan.metrics.horizontalPaddingDp,
            "verticalPadding" to plan.metrics.verticalPaddingDp,
            "radius" to plan.metrics.radiusDp,
            "headerSp" to plan.metrics.headerSp,
            "totalSp" to plan.metrics.heroSp,
            "metaSp" to plan.metrics.metaSp,
            "appSp" to plan.metrics.appSp,
            "headerHeight" to plan.metrics.headerHeightPx,
            "totalHeight" to plan.metrics.heroHeightPx,
            "appRowHeight" to plan.metrics.appRowHeightPx,
            "chartHeight" to plan.metrics.chartHeightPx,
        ),
        "header" to linkedMapOf("title" to plan.title, "date" to plan.date),
        "screenOn" to plan.heroText,
        "appForeground" to plan.metricPairs.getOrNull(0)?.value,
        "screenOff" to plan.metricPairs.getOrNull(1)?.value,
        "apps" to plan.apps.map {
            linkedMapOf(
                "label" to it.label,
                "duration" to it.duration,
                "shareText" to it.shareText,
                "shareLevel" to it.shareLevel,
            )
        },
        "chart" to linkedMapOf(
            "visible" to plan.chart.visible,
            "levels" to plan.chart.levels,
            "screenLevels" to plan.chart.screenLevels,
            "description" to plan.chart.description,
        ),
        "message" to plan.message,
        "hint" to plan.hint,
        "footer" to plan.footer,
        "sample" to true,
    )
}

/** 后台 Flutter 引擎需要的最小设备通道：使用记录目录、状态；系统聚合仅保留只读方法（默认关闭）。 */
internal object UsageWidgetDeviceChannel {
    fun attach(engine: io.flutter.embedding.engine.FlutterEngine, context: Context): MethodChannel {
        val channel = MethodChannel(engine.dartExecutor.binaryMessenger, "mission_book/device")
        channel.setMethodCallHandler { call, result ->
            try {
                when (call.method) {
                    "observationStatus" ->
                        result.success(AssistantUsageMonitorService.status(context))
                    "usageLogDirectory" ->
                        result.success(AssistantUsageMonitorService.usageDirectory(context))
                    "usageSystemAggregate" -> {
                        val start = call.argument<Number>("start")?.toLong()
                        val end = call.argument<Number>("end")?.toLong()
                        if (start == null || end == null) {
                            result.error("invalid_range", "缺少日期范围", null)
                        } else {
                            result.success(UsageSystemAggregate.query(context, start, end))
                        }
                    }
                    else -> result.notImplemented()
                }
            } catch (error: Exception) {
                result.error("device_operation_failed", error.message, null)
            }
        }
        return channel
    }
}

/** 使用统计外观通道：设置页与后台发布共用。 */
internal object UsageWidgetChannel {
    fun attach(
        engine: io.flutter.embedding.engine.FlutterEngine,
        context: Context,
        onFinished: ((Boolean) -> Unit)? = null,
    ): MethodChannel {
        val channel = MethodChannel(engine.dartExecutor.binaryMessenger, "mission_book/usage_widget")
        channel.setMethodCallHandler { call, result ->
            try {
                when (call.method) {
                    "getAppearance" -> result.success(appearanceEnvelope(context))
                    "setAppearance" -> {
                        val arguments = call.arguments as? Map<*, *>
                            ?: throw IllegalArgumentException("appearance 必须是 Map")
                        val values = arguments["appearance"] as? Map<*, *>
                            ?: throw IllegalArgumentException("appearance 必须是 Map")
                        val saved = UsageWidgetAppearanceStore.save(context, values)
                        UsageWidgetRefreshJob.schedulePeriodic(context, saved.refreshMinutes)
                        UsageWidgetRefreshJob.request(context, 300)
                        result.success(
                            mapOf(
                                "appearance" to saved.toMap(),
                                "widgets" to UsageWidgetProvider.redrawSafely(context),
                            ),
                        )
                    }
                    "redrawWidgets" -> result.success(
                        mapOf("widgets" to UsageWidgetProvider.redrawSafely(context)),
                    )
                    "previewAppearance" ->
                        result.success(UsageWidgetPreview.build(context, call.arguments))
                    "publish" -> {
                        val json = call.argument<String>("json")
                            ?: throw IllegalArgumentException("缺少用法快照")
                        UsageWidgetProvider.publish(context, json)
                        result.success(null)
                    }
                    "finished" -> {
                        result.success(null)
                        val success = call.arguments == true
                        onFinished?.let {
                            android.os.Handler(android.os.Looper.getMainLooper())
                                .post { it(success) }
                        }
                    }
                    else -> result.notImplemented()
                }
            } catch (error: IllegalArgumentException) {
                result.error(
                    "invalidUsageAppearance", error.message ?: "使用统计外观取值非法", null,
                )
            } catch (error: Exception) {
                result.error("usage_widget_failed", error.message, null)
            }
        }
        return channel
    }

    private fun appearanceEnvelope(context: Context): Map<String, Any?> {
        val appearance = UsageWidgetAppearanceStore.read(context)
        return linkedMapOf(
            "version" to UsageWidgetAppearance.VERSION,
            "appearance" to appearance.toMap(),
            "defaults" to UsageWidgetAppearance.defaults.toMap(),
        )
    }
}

/** 立即刷新 + 按外观设置安排周期刷新。 */
object UsageWidgetRefreshJob {
    private const val ONE_SHOT_JOB_ID = 7033
    private const val PERIODIC_JOB_ID = 7034

    fun request(context: Context, delayMs: Long = 500) {
        if (!UsageWidgetProvider.hasInstances(context)) return
        // 未授权/未开启时无需启动无界面引擎；授权返回与应用恢复会再次请求。
        val status = AssistantUsageMonitorService.status(context)
        if (status["granted"] != true || status["enabled"] != true || status["paused"] == true) {
            return
        }
        val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(ONE_SHOT_JOB_ID) != null) return
        scheduler.schedule(
            android.app.job.JobInfo.Builder(
                ONE_SHOT_JOB_ID,
                ComponentName(context, UsageWidgetRefreshJobService::class.java),
            ).setMinimumLatency(delayMs.coerceAtLeast(0))
                .setOverrideDeadline(delayMs.coerceAtLeast(0) + 30_000)
                .build(),
        )
    }

    fun schedulePeriodic(context: Context, minutes: Int) {
        val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        scheduler.cancel(PERIODIC_JOB_ID)
        if (!UsageWidgetProvider.hasInstances(context)) return
        val interval = minutes.coerceIn(15, 60) * 60_000L
        val scheduled = scheduler.schedule(
            android.app.job.JobInfo.Builder(
                PERIODIC_JOB_ID,
                ComponentName(context, UsageWidgetRefreshJobService::class.java),
            ).setPeriodic(interval)
                .setRequiresBatteryNotLow(true)
                .build(),
        )
        if (scheduled != android.app.job.JobScheduler.RESULT_SUCCESS) {
            android.util.Log.w("MissionBook", "使用统计周期刷新未能调度：${interval / 60_000} 分钟")
        }
    }

    fun cancelPeriodic(context: Context) {
        context.getSystemService(android.app.job.JobScheduler::class.java)
            ?.cancel(PERIODIC_JOB_ID)
    }
}

class UsageWidgetRefreshJobService : android.app.job.JobService() {
    private var worker: UsageWidgetRefreshWorker? = null

    override fun onStartJob(params: android.app.job.JobParameters): Boolean {
        if (!UsageWidgetProvider.hasInstances(this)) return false
        val status = AssistantUsageMonitorService.status(this)
        if (status["granted"] != true || status["enabled"] != true || status["paused"] == true) {
            // 周期任务保留；等授权/开启后由应用恢复或授权返回触发一次即时刷新。
            return false
        }
        val next = UsageWidgetRefreshWorker(applicationContext) { retry ->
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
        return UsageWidgetProvider.hasInstances(this)
    }
}

private class UsageWidgetRefreshWorker(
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
            UsageWidgetChannel.attach(created, context, ::finish)
            UsageWidgetDeviceChannel.attach(created, context)
            created.dartExecutor.executeDartEntrypoint(
                io.flutter.embedding.engine.dart.DartExecutor.DartEntrypoint(
                    loader.findAppBundlePath(), "usageWidgetBackgroundMain",
                ),
            )
        } catch (error: Exception) {
            android.util.Log.w("MissionBook", "使用统计小组件后台入口失败", error)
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
        done(!success && UsageWidgetProvider.hasInstances(context))
    }
}
