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
import android.os.Build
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
 * 私有缓存；本类只读缓存并用纯规划器排版。刷新由 WorkManager 风格的 JobScheduler
 * 承担：添加/改样即时一次，周期按外观设置 15/30/60 分钟（至少 15 分钟）。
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
            val request = UsageWidgetPlanRequest(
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
            )
            val views = when {
                spec.sizeClass == UsageWidgetSizeClass.BAR ->
                    applyPlan(context, id, UsageWidgetPlanner.planBar(request))
                state == UsageWidgetState.DATA &&
                    appearance.showChart &&
                    (snapshot?.hourly?.any { it > 0 } == true ||
                        snapshot?.screenHourly?.any { it > 0 } == true) &&
                    usesTwoColumns(spec, widthPx / density, heightPx / density) ->
                    applyTwoColumn(context, id, UsageWidgetPlanner.planTwoColumn(request))
                else -> applyPlan(context, id, UsageWidgetPlanner.plan(request))
            }
            manager.updateAppWidget(id, views)
        }

        private fun readSnapshotFor(context: Context, date: String): UsageWidgetSnapshot? =
            readSnapshot(context)?.takeIf { it.date == date }

        /** 4×2 / 4×4 横向组合：宽度足够且高度不低于 2 行。 */
        internal fun usesTwoColumns(
            spec: UsageProviderSpec,
            widthDp: Float,
            heightDp: Float,
        ): Boolean {
            if (spec.sizeClass == UsageWidgetSizeClass.BAR) return false
            return widthDp >= 360f && heightDp >= 180f
        }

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

        internal fun planFor(
            context: Context,
            appearance: UsageWidgetAppearance,
            theme: String,
            date: String,
            widthPx: Int,
            heightPx: Int,
            sizeClass: UsageWidgetSizeClass,
            snapshot: UsageWidgetSnapshot?,
            status: Map<String, Any?>,
        ): UsageWidgetPlan {
            val state = stateFor(status, snapshot)
            return UsageWidgetPlanner.plan(
                UsageWidgetPlanRequest(
                    sizeClass = sizeClass,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = context.resources.displayMetrics.density,
                    textMetrics = AndroidWidgetTextMetrics(context),
                    appearance = appearance,
                    state = state,
                    snapshot = snapshot,
                    labels = labels(context, date),
                    theme = theme,
                ),
            )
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
                screenOn = { value -> context.getString(R.string.usage_widget_screen_on, value) },
                appForeground = { value ->
                    context.getString(R.string.usage_widget_app_foreground, value)
                },
                screenOff = { value -> context.getString(R.string.usage_widget_screen_off, value) },
                partial = context.getString(R.string.usage_widget_partial),
                footer = context.getString(R.string.usage_widget_footer),
                topApps = context.getString(R.string.usage_widget_top_apps),
            )
        }

        /** 4×2 / 4×4 组合渲染：左栏总时长+亮屏+图表，右栏 Top 应用。 */
        internal fun applyTwoColumn(
            context: Context,
            widgetId: Int,
            plan: UsageTwoColumnPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_two_column)
            val colors = plan.colors
            val metrics = plan.metrics
            views.setImageViewResource(
                R.id.usage_widget_card_surface,
                TodayWidgetProvider.surfaceDrawable(plan.theme, metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.usage_widget_content,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
            )
            views.setTextViewText(R.id.usage_widget_title, plan.title)
            views.setTextViewTextSize(
                R.id.usage_widget_title, TypedValue.COMPLEX_UNIT_SP, metrics.headerSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_title, colors.primaryText)
            views.setTextViewText(R.id.usage_widget_date, plan.date)
            views.setTextViewTextSize(
                R.id.usage_widget_date, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_date, colors.secondaryText)
            views.setTextViewText(R.id.usage_widget_total, plan.screenOn.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_total, TypedValue.COMPLEX_UNIT_SP, metrics.totalSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_total, colors.primaryText)
            views.setViewVisibility(
                R.id.usage_widget_total, if (plan.screenOn == null) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_screen_on, plan.appForeground.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_screen_on, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_screen_on, colors.secondaryText)
            views.setViewVisibility(
                R.id.usage_widget_screen_on,
                if (plan.appForeground == null) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_screen_off, plan.screenOff.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_screen_off, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_screen_off, colors.secondaryText)
            views.setViewVisibility(
                R.id.usage_widget_screen_off,
                if (plan.screenOff == null) View.GONE else View.VISIBLE,
            )
            val chartBitmap = if (plan.chart.visible) {
                chartBitmap(
                    context,
                    plan.chart.levels,
                    plan.chart.screenLevels,
                    plan.metrics.chartWidthPx,
                    plan.metrics.chartHeightPx,
                    colors.spine,
                )
            } else {
                null
            }
            views.setViewVisibility(
                R.id.usage_widget_chart,
                if (chartBitmap == null) View.GONE else View.VISIBLE,
            )
            if (chartBitmap != null) {
                views.setImageViewBitmap(R.id.usage_widget_chart, chartBitmap)
                views.setContentDescription(R.id.usage_widget_chart, plan.chart.description)
            }
            views.setTextViewText(R.id.usage_widget_footer, plan.footer.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_footer, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_footer, colors.accentText)
            views.setViewVisibility(
                R.id.usage_widget_footer, if (plan.footer == null) View.GONE else View.VISIBLE,
            )
            views.removeAllViews(R.id.usage_widget_apps)
            for (row in plan.apps) {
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
                        rowHeightPx = plan.metrics.appRowHeightPx,
                        baseRowHeightPx = plan.metrics.appRowBaseHeightPx,
                    ),
                )
            }
            views.setViewVisibility(
                R.id.usage_widget_apps,
                if (plan.apps.isEmpty()) View.GONE else View.VISIBLE,
            )
            views.setContentDescription(R.id.usage_widget_root, plan.contentDescription)
            views.setOnClickPendingIntent(
                R.id.usage_widget_root, openUsageIntent(context, widgetId),
            )
            views.setOnClickPendingIntent(
                R.id.usage_widget_header, openUsageIntent(context, widgetId),
            )
            return views
        }

        /** 桌面与预览共用的 RemoteViews 应用器。 */
        internal fun applyPlan(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
        ): RemoteViews {
            if (plan.layout == UsageWidgetPlan.LAYOUT_BAR) {
                return applyBar(context, widgetId, plan)
            }
            val views = RemoteViews(context.packageName, R.layout.usage_widget)
            val colors = plan.colors
            val metrics = plan.metrics
            views.setImageViewResource(
                R.id.usage_widget_card_surface,
                TodayWidgetProvider.surfaceDrawable(plan.theme, metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.usage_widget_content,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
            )
            views.setTextViewText(R.id.usage_widget_title, plan.title)
            views.setTextViewTextSize(
                R.id.usage_widget_title, TypedValue.COMPLEX_UNIT_SP, metrics.headerSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_title, colors.primaryText)
            views.setTextViewText(R.id.usage_widget_date, plan.date)
            views.setTextViewTextSize(
                R.id.usage_widget_date, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_date, colors.secondaryText)

            views.setTextViewText(R.id.usage_widget_total, plan.screenOn.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_total, TypedValue.COMPLEX_UNIT_SP, metrics.totalSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_total, colors.primaryText)
            views.setViewVisibility(
                R.id.usage_widget_total, if (plan.screenOn == null) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_screen_on, plan.appForeground.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_screen_on, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_screen_on, colors.secondaryText)
            views.setViewVisibility(
                R.id.usage_widget_screen_on,
                if (plan.appForeground == null) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_screen_off, plan.screenOff.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_screen_off, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_screen_off, colors.secondaryText)
            views.setViewVisibility(
                R.id.usage_widget_screen_off,
                if (plan.screenOff == null) View.GONE else View.VISIBLE,
            )

            views.removeAllViews(R.id.usage_widget_apps)
            for (row in plan.apps) {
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
                        rowHeightPx = plan.metrics.appRowHeightPx,
                        baseRowHeightPx = plan.metrics.appRowBaseHeightPx,
                    ),
                )
            }
            views.setViewVisibility(
                R.id.usage_widget_apps,
                if (plan.apps.isEmpty()) View.GONE else View.VISIBLE,
            )

            val chartBitmap = if (plan.chart.visible) {
                chartBitmap(
                    context,
                    plan.chart.levels,
                    plan.chart.screenLevels,
                    plan.metrics.chartWidthPx,
                    plan.metrics.chartHeightPx,
                    colors.spine,
                )
            } else {
                null
            }
            views.setViewVisibility(
                R.id.usage_widget_chart,
                if (chartBitmap == null) View.GONE else View.VISIBLE,
            )
            if (chartBitmap != null) {
                views.setImageViewBitmap(R.id.usage_widget_chart, chartBitmap)
                views.setContentDescription(R.id.usage_widget_chart, plan.chart.description)
            }

            views.setTextViewText(R.id.usage_widget_message, plan.message.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_message, TypedValue.COMPLEX_UNIT_SP, 14f,
            )
            views.setTextColor(R.id.usage_widget_message, colors.primaryText)
            views.setViewVisibility(
                R.id.usage_widget_message,
                if (plan.message == null) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_hint, plan.hint.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_hint, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_hint, colors.secondaryText)
            views.setViewVisibility(
                R.id.usage_widget_hint,
                if (plan.hint == null) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(R.id.usage_widget_footer, plan.footer.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_footer, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_footer, colors.accentText)
            views.setViewVisibility(
                R.id.usage_widget_footer,
                if (plan.footer == null) View.GONE else View.VISIBLE,
            )

            val target = if (plan.state == UsageWidgetState.PERMISSION) {
                usageAccessIntent(context, widgetId)
            } else {
                openUsageIntent(context, widgetId)
            }
            views.setOnClickPendingIntent(R.id.usage_widget_root, target)
            views.setOnClickPendingIntent(R.id.usage_widget_header, target)
            views.setOnClickPendingIntent(R.id.usage_widget_message, target)
            views.setOnClickPendingIntent(R.id.usage_widget_hint, target)
            views.setOnClickPendingIntent(R.id.usage_widget_footer, target)
            views.setContentDescription(R.id.usage_widget_root, plan.contentDescription)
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
        ): android.graphics.Bitmap? {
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

        /** 2×1 摘要条：总时长 / Top1 名称与时长 / 占比。 */
        private fun applyBar(
            context: Context,
            widgetId: Int,
            plan: UsageWidgetPlan,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_bar)
            val colors = plan.colors
            val metrics = plan.metrics
            views.setImageViewResource(
                R.id.usage_widget_card_surface,
                TodayWidgetProvider.surfaceDrawable(plan.theme, metrics.radiusDp),
            )
            views.setViewPadding(
                R.id.usage_widget_bar_content,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
                metrics.horizontalPaddingPx,
                metrics.verticalPaddingPx,
            )
            val top = plan.apps.firstOrNull()
            val dataVisible = plan.message == null
            views.setTextViewText(R.id.usage_widget_bar_total, plan.screenOn.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_bar_total, TypedValue.COMPLEX_UNIT_SP, metrics.totalSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_bar_total, colors.primaryText)
            views.setViewVisibility(
                R.id.usage_widget_bar_total,
                if (dataVisible && plan.screenOn != null) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(
                R.id.usage_widget_bar_top,
                top?.let { "${it.label} · ${it.duration}" }.orEmpty(),
            )
            views.setTextViewTextSize(
                R.id.usage_widget_bar_top, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_bar_top, colors.primaryText)
            views.setViewVisibility(
                R.id.usage_widget_bar_top, if (dataVisible && top != null) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(R.id.usage_widget_bar_share, top?.shareText.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_bar_share, TypedValue.COMPLEX_UNIT_SP, metrics.metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_bar_share, colors.accentText)
            views.setViewVisibility(
                R.id.usage_widget_bar_share,
                if (dataVisible && top != null && plan.showShare) View.VISIBLE else View.GONE,
            )
            views.setTextViewText(R.id.usage_widget_bar_message, plan.message.orEmpty())
            views.setTextViewTextSize(
                R.id.usage_widget_bar_message, TypedValue.COMPLEX_UNIT_SP, 13f,
            )
            views.setTextColor(R.id.usage_widget_bar_message, colors.primaryText)
            views.setViewVisibility(
                R.id.usage_widget_bar_message, if (plan.message == null) View.GONE else View.VISIBLE,
            )
            views.setContentDescription(R.id.usage_widget_bar_root, plan.contentDescription)
            views.setOnClickPendingIntent(
                R.id.usage_widget_bar_root,
                if (plan.state == UsageWidgetState.PERMISSION) {
                    usageAccessIntent(context, widgetId)
                } else {
                    openUsageIntent(context, widgetId)
                },
            )
            return views
        }

        private fun buildAppRow(
            context: Context,
            widgetId: Int,
            colors: WidgetColors,
            theme: String,
            appSp: Int,
            metaSp: Int,
            row: UsageAppRowPlan,
            rowHeightPx: Int,
            baseRowHeightPx: Int,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.usage_widget_app_row)
            // MIUI/HyperOS 实测忽略 setViewLayoutHeight；用上下 padding 把行撑到规划高度。
            val density = context.resources.displayMetrics.density
            val basePadding = Math.round(2f * density)
            val extra = ((rowHeightPx - baseRowHeightPx) / 2f)
                .toInt().coerceAtLeast(0)
            views.setViewPadding(
                R.id.usage_widget_app_row,
                0,
                basePadding + extra,
                0,
                basePadding + extra,
            )
            if (Build.VERSION.SDK_INT >= 31) {
                views.setViewLayoutHeight(
                    R.id.usage_widget_app_row,
                    rowHeightPx.toFloat(),
                    TypedValue.COMPLEX_UNIT_PX,
                )
            }
            views.setTextViewText(R.id.usage_widget_app_label, row.label)
            views.setTextViewTextSize(
                R.id.usage_widget_app_label, TypedValue.COMPLEX_UNIT_SP,
                appSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_app_label, colors.primaryText)
            views.setTextViewText(R.id.usage_widget_app_duration, row.duration)
            views.setTextViewTextSize(
                R.id.usage_widget_app_duration, TypedValue.COMPLEX_UNIT_SP,
                metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_app_duration, colors.secondaryText)
            views.setTextViewText(R.id.usage_widget_app_share, row.shareText)
            views.setTextViewTextSize(
                R.id.usage_widget_app_share, TypedValue.COMPLEX_UNIT_SP,
                metaSp.toFloat(),
            )
            views.setTextColor(R.id.usage_widget_app_share, colors.accentText)
            views.setImageViewResource(
                R.id.usage_widget_app_bar,
                if (theme == WidgetPlan.THEME_DARK) {
                    R.drawable.usage_widget_share_dark
                } else {
                    R.drawable.usage_widget_share_light
                },
            )
            views.setInt(R.id.usage_widget_app_bar, "setBackgroundColor", colors.hairline)
            views.setInt(R.id.usage_widget_app_bar, "setImageLevel", row.shareLevel)
            views.setContentDescription(
                R.id.usage_widget_app_row,
                "${row.label}，${row.duration}，占比 ${row.shareText}",
            )
            views.setOnClickPendingIntent(
                R.id.usage_widget_app_row, openUsageIntent(context, widgetId),
            )
            return views
        }

        /** 设置内预览：同一规划器 + 固定示例快照 + 同一 RemoteViews 渲染器。 */
        internal fun renderPreviewPng(
            context: Context,
            appearance: UsageWidgetAppearance,
            plan: UsageWidgetPlan,
            widthPx: Int,
            heightPx: Int,
        ): ByteArray {
            val views = applyPlan(context, 0, plan)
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
                        "使用统计预览位图编码失败"
                    }
                    output.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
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
        val request = UsageWidgetPlanRequest(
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
        )
        if (sizeClass != UsageWidgetSizeClass.BAR &&
            appearance.showChart &&
            (sample.hourly.any { it > 0 } || sample.screenHourly.any { it > 0 }) &&
            UsageWidgetProvider.usesTwoColumns(
                UsageWidgetProvider.specFor(sizeClass),
                size.widthDp.toFloat(),
                size.heightDp.toFloat(),
            )
        ) {
            val twoColumn = UsageWidgetPlanner.planTwoColumn(request)
            return UsageWidgetPreviewPayload.build(
                plan = twoColumn,
                sizeClass = sizeClass,
                sizeSource = size.source,
                widthDp = size.widthDp,
                heightDp = size.heightDp,
            ).toMutableMap().apply {
                put(
                    "renderedPng",
                    TodayWidgetProvider.renderRemoteViewsPng(
                        context,
                        UsageWidgetProvider.applyTwoColumn(context, 0, twoColumn),
                        widthPx,
                        heightPx,
                    ),
                )
            }
        }
        val plan = if (sizeClass == UsageWidgetSizeClass.BAR) {
            UsageWidgetPlanner.planBar(request)
        } else {
            UsageWidgetPlanner.plan(request)
        }
        return UsageWidgetPreviewPayload.build(
            plan = plan,
            sizeClass = sizeClass,
            sizeSource = size.source,
            widthDp = size.widthDp,
            heightDp = size.heightDp,
        ).toMutableMap().apply {
            put(
                "renderedPng",
                UsageWidgetProvider.renderPreviewPng(context, appearance, plan, widthPx, heightPx),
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

    private fun sampleSnapshot(context: Context): UsageWidgetSnapshot {
        val labels = context.resources.getStringArray(R.array.usage_widget_sample_apps)
        val hourly = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 1200, 3600, 3600, 3600, 3600,
            3600, 3600, 3600, 3600, 3600, 3600, 3600, 3420, 0, 0, 0, 0,
        )
        val screenHourly = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 1440, 3600, 3600, 3600, 3600,
            3600, 3600, 3600, 3600, 3600, 3600, 3600, 3600, 0, 0, 0, 0,
        )
        val entries = listOf(
            Triple(0, 15477, 0.35f),
            Triple(1, 10171, 0.23f),
            Triple(2, 7517, 0.17f),
            Triple(3, 5306, 0.12f),
            Triple(4, 3538, 0.08f),
        )
        return UsageWidgetSnapshot(
            date = todayDate(),
            screenOnSeconds = 44640,
            appSeconds = 44220,
            screenOffSeconds = 20160,
            elapsedSeconds = 64800,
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
        plan: UsageTwoColumnPlan,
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
        "state" to "data",
        "layout" to UsageWidgetPlan.LAYOUT_TWO_COLUMN,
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
            "totalSp" to plan.metrics.totalSp,
            "metaSp" to plan.metrics.metaSp,
            "appSp" to plan.metrics.appSp,
            "headerHeight" to plan.metrics.headerHeightPx,
            "totalHeight" to plan.metrics.totalHeightPx,
            "appRowHeight" to plan.metrics.appRowHeightPx,
            "chartHeight" to plan.metrics.chartHeightPx,
        ),
        "header" to linkedMapOf("title" to plan.title, "date" to plan.date),
        "screenOn" to plan.screenOn,
        "appForeground" to plan.appForeground,
        "screenOff" to plan.screenOff,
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
        "message" to null,
        "hint" to null,
        "footer" to plan.footer,
        "sample" to true,
    )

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
            "totalSp" to plan.metrics.totalSp,
            "metaSp" to plan.metrics.metaSp,
            "appSp" to plan.metrics.appSp,
            "headerHeight" to plan.metrics.headerHeightPx,
            "totalHeight" to plan.metrics.totalHeightPx,
            "appRowHeight" to plan.metrics.appRowHeightPx,
            "chartHeight" to plan.metrics.chartHeightPx,
        ),
        "header" to linkedMapOf("title" to plan.title, "date" to plan.date),
        "screenOn" to plan.screenOn,
        "appForeground" to plan.appForeground,
        "screenOff" to plan.screenOff,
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
