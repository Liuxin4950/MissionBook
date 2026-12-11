package chat.liuxin.mission_book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 使用统计小组件（新视觉）的纯布局回归：版式选择、主值/指标、对比条、
 * 图表取舍、排行容量、空态与格式化。
 *
 * 字体度量用可控近似（1dp = 1px，字宽 0.6 × sp，行高 1.4 × sp），
 * 断言的是规划器的取舍，不冒充 Launcher 真机排版。
 */
class UsageWidgetPlannerTest {
    private class FakeMetrics(
        private val fontScale: Float = 1f,
        private val charWidthRatio: Float = 0.6f,
        private val lineHeightRatio: Float = 1.4f,
    ) : WidgetTextMetrics {
        private fun sizePx(sizeSp: Int): Float = sizeSp * fontScale

        override fun textWidthPx(text: String, sizeSp: Int): Float =
            text.length * sizePx(sizeSp) * charWidthRatio

        override fun lineHeightPx(sizeSp: Int): Float = sizePx(sizeSp) * lineHeightRatio
    }

    private fun labels() = UsageWidgetLabels(
        title = "今日亮屏",
        date = "12月3日",
        permission = "开启使用情况访问权限",
        permissionHint = "点按授权后查看今日屏幕使用",
        disabled = "应用感知未开启",
        disabledHint = "点按前往开启",
        waiting = "等待刷新",
        waitingHint = "点按查看使用详情",
        empty = "今天还没有使用记录",
        emptyHint = "点按查看使用详情",
        heroLabel = "亮屏时长",
        metricApp = "应用前台",
        metricOff = "屏幕关闭",
        metricScreenShort = "亮屏",
        metricOffShort = "熄屏",
        rankHead = "应用前台排行",
        rankTail = "时长",
        topAppMeta = { foreground, share -> "前台 $foreground · $share" },
        partial = "部分数据",
        footer = "点按查看详情 ›",
        topApps = "应用前台",
    )

    private fun snapshot(
        total: Int = 16320,
        screen: Int = 22320,
        apps: List<UsageAppEntry> = listOf(
            UsageAppEntry("微信", 2712, 0.35f),
            UsageAppEntry("浏览器", 1782, 0.23f),
            UsageAppEntry("小红书", 1317, 0.17f),
            UsageAppEntry("哔哩哔哩", 930, 0.12f),
            UsageAppEntry("备忘录", 630, 0.08f),
        ),
        hourly: List<Int> = List(24) { it * 2 },
        screenHourly: List<Int> = List(24) { if (it < 6) 0 else 3600 },
        screenOff: Int = 3600,
        coverage: String = "full",
    ) = UsageWidgetSnapshot(
        date = "2026-12-03",
        screenOnSeconds = screen,
        appSeconds = total,
        screenOffSeconds = screenOff,
        elapsedSeconds = screen + screenOff,
        screenCoverage = coverage,
        hourly = hourly,
        screenHourly = screenHourly,
        apps = apps,
        generatedAt = 0L,
    )

    private fun plan(
        sizeClass: UsageWidgetSizeClass,
        widthPx: Int,
        heightPx: Int,
        state: UsageWidgetState = UsageWidgetState.DATA,
        snapshot: UsageWidgetSnapshot? = snapshot(),
        appearance: UsageWidgetAppearance = UsageWidgetAppearance(),
        theme: String = WidgetPlan.THEME_LIGHT,
    ): UsageWidgetPlan = UsageWidgetPlanner.plan(
        UsageWidgetPlanRequest(
            sizeClass = sizeClass,
            widthPx = widthPx,
            heightPx = heightPx,
            density = 1f,
            textMetrics = FakeMetrics(),
            appearance = appearance,
            state = state,
            snapshot = snapshot,
            labels = labels(),
            theme = theme,
        ),
    )

    @Test
    fun `compact formatting keeps hero metrics readable`() {
        assertEquals("0 分钟", UsageWidgetFormat.duration(0))
        assertEquals("不足 1 分钟", UsageWidgetFormat.duration(59))
        assertEquals("45 分钟", UsageWidgetFormat.duration(2712))
        assertEquals("3时12分", UsageWidgetFormat.compact(11520))
        assertEquals("12分", UsageWidgetFormat.compact(720))
        assertEquals("3:12", UsageWidgetFormat.clock(11520))
        assertEquals("0:43", UsageWidgetFormat.clock(2580))
        assertEquals("35%", UsageWidgetFormat.percent(0.35f))
        val hero = UsageWidgetFormat.hero(11520)
        assertEquals("3", hero.hours)
        assertEquals("12", hero.minutes)
        assertEquals("3时12分", UsageWidgetFormat.heroText(hero))
        assertNull(UsageWidgetFormat.hero(720).hours)
    }

    @Test
    fun `layout choice follows actual size not provider class`() {
        assertEquals(
            UsageWidgetLayout.SMALL,
            UsageWidgetPlanner.chooseLayout(UsageWidgetSizeClass.LARGE, 109f, 109f),
        )
        assertEquals(
            UsageWidgetLayout.MEDIUM,
            UsageWidgetPlanner.chooseLayout(UsageWidgetSizeClass.LARGE, 330f, 164f),
        )
        assertEquals(
            UsageWidgetLayout.LARGE,
            UsageWidgetPlanner.chooseLayout(UsageWidgetSizeClass.MEDIUM, 220f, 220f),
        )
        assertEquals(
            UsageWidgetLayout.WIDE,
            UsageWidgetPlanner.chooseLayout(UsageWidgetSizeClass.MEDIUM, 380f, 190f),
        )
        assertEquals(
            UsageWidgetLayout.BAR,
            UsageWidgetPlanner.chooseLayout(UsageWidgetSizeClass.BAR, 220f, 60f),
        )
    }

    @Test
    fun `small card shows hero metrics and compare`() {
        val result = plan(UsageWidgetSizeClass.SMALL, 109, 109)
        assertEquals(UsageWidgetLayout.SMALL, result.layout)
        assertEquals(UsageWidgetState.DATA, result.state)
        assertEquals("6时12分", result.heroText)
        assertEquals(2, result.metricPairs.size)
        assertEquals("应用前台", result.metricPairs[0].label)
        assertEquals("4时32分", result.metricPairs[0].value)
        assertEquals("屏幕关闭", result.metricPairs[1].label)
        assertNotNull(result.compare)
        assertFalse(result.chart.visible)
        assertNull(result.message)
        assertTrue(result.contentDescription.contains("亮屏"))
    }

    @Test
    fun `medium phone shows top app instead of rank list`() {
        val result = plan(UsageWidgetSizeClass.MEDIUM, 330, 164)
        assertEquals(UsageWidgetLayout.MEDIUM, result.layout)
        assertEquals("6时12分", result.heroText)
        assertNotNull(result.topApp)
        assertEquals("微信", result.topApp!!.label)
        assertEquals("微", result.topApp!!.initial)
        assertTrue(result.topApp!!.meta.contains("35%"))
        assertTrue(result.apps.isEmpty())
        assertFalse(result.chart.visible)
    }

    @Test
    fun `large phone reserves chart and a few rank rows`() {
        val result = plan(UsageWidgetSizeClass.LARGE, 220, 220)
        assertEquals(UsageWidgetLayout.LARGE, result.layout)
        assertTrue(result.chart.visible)
        assertEquals(24, result.chart.levels.size)
        assertEquals(10000, result.chart.levels.max())
        assertTrue(result.apps.size in 1..4)
        assertEquals("01", result.apps.first().rank)
        assertEquals("0:45", result.apps.first().duration)
        assertTrue(result.metrics.chartHeightPx > 0)
    }

    @Test
    fun `tablet wide card fills rank list on the right`() {
        val result = plan(UsageWidgetSizeClass.MEDIUM, 800, 300)
        assertEquals(UsageWidgetLayout.WIDE, result.layout)
        assertTrue(result.chart.visible)
        assertEquals(5, result.apps.size)
        assertTrue(result.metrics.chartWidthPx < result.metrics.rankWidthPx)
        assertTrue(result.metrics.appRowHeightPx > 24)
        assertEquals("应用前台排行", result.rankHead)
        assertEquals("时长", result.rankTail)
    }

    @Test
    fun `top count clamps the rank list`() {
        val result = plan(
            UsageWidgetSizeClass.LARGE, 800, 600,
            appearance = UsageWidgetAppearance(topCount = 2),
        )
        assertEquals(2, result.apps.size)
    }

    @Test
    fun `show screen on false drops the metric pair`() {
        val result = plan(
            UsageWidgetSizeClass.MEDIUM, 330, 164,
            appearance = UsageWidgetAppearance(showScreenOn = false),
        )
        assertEquals("6时12分", result.heroText)
        assertTrue(result.metricPairs.isEmpty())
    }

    @Test
    fun `all zero hourly hides chart`() {
        val result = plan(
            UsageWidgetSizeClass.LARGE, 220, 220,
            snapshot = snapshot(
                hourly = List(24) { 0 },
                screenHourly = List(24) { 0 },
            ),
        )
        assertFalse(result.chart.visible)
        assertTrue(result.apps.isNotEmpty())
    }

    @Test
    fun `permission disabled and waiting states stay distinct`() {
        val permission = plan(
            UsageWidgetSizeClass.SMALL, 109, 109,
            state = UsageWidgetState.PERMISSION, snapshot = null,
        )
        assertEquals("开启使用情况访问权限", permission.message)
        assertNull(permission.hero)
        assertTrue(permission.metricPairs.isEmpty())

        val disabled = plan(
            UsageWidgetSizeClass.MEDIUM, 330, 164,
            state = UsageWidgetState.DISABLED, snapshot = null,
        )
        assertEquals("应用感知未开启", disabled.message)

        val waiting = plan(
            UsageWidgetSizeClass.LARGE, 220, 220,
            state = UsageWidgetState.WAITING, snapshot = null,
        )
        assertEquals("等待刷新", waiting.message)
        assertNull(waiting.hint?.takeIf { it.isEmpty() })
    }

    @Test
    fun `bar shows screen on and off clocks with compare`() {
        val result = plan(UsageWidgetSizeClass.BAR, 220, 40)
        assertEquals(UsageWidgetLayout.BAR, result.layout)
        assertEquals("6时12分", result.heroText)
        assertEquals("亮屏", result.metricPairs[0].label)
        assertEquals("6:12", result.metricPairs[0].value)
        assertEquals("熄屏", result.metricPairs[1].label)
        assertEquals("1:00", result.metricPairs[1].value)
        assertNotNull(result.compare)
    }

    @Test
    fun `compare fractions map screen on and app foreground`() {
        val result = plan(UsageWidgetSizeClass.SMALL, 109, 109)
        val compare = result.compare!!
        assertEquals(22320f / 25920f, compare.onFraction, 0.0001f)
        assertEquals(16320f / 22320f, compare.frontFraction, 0.0001f)
    }

    @Test
    fun `dark theme colors stay on the widget palette`() {
        val result = plan(UsageWidgetSizeClass.LARGE, 800, 600, theme = WidgetPlan.THEME_DARK)
        assertEquals(0xFF121513.toInt(), result.colors.surface)
        assertEquals(0xFFA8CFB8.toInt(), result.colors.spine)
        assertEquals(0xFFD9F28B.toInt(), result.colors.accentSurface)
    }

    @Test
    fun `chart geometry maps 24 levels to bar heights`() {
        val levels = List(24) { if (it == 0) 0 else if (it == 1) 5000 else 10000 }
        val bars = UsageChartGeometry.bars(levels, widthPx = 240, heightPx = 120, gapPx = 2f, minBarPx = 2f)
        assertEquals(24, bars.size)
        assertEquals(0f, bars[0].height)
        assertEquals(60f, bars[1].height)
        assertEquals(120f, bars[2].height)
        assertEquals(60f, bars[1].top)
        assertTrue(bars.all { it.right <= 240.5f && it.bottom == 120f })
    }

    @Test
    fun `preview payload exposes stable keys`() {
        val plan = plan(UsageWidgetSizeClass.LARGE, 220, 220)
        val payload = UsageWidgetPreviewPayload.build(
            plan = plan,
            sizeClass = UsageWidgetSizeClass.LARGE,
            sizeSource = "reference",
            widthDp = 220,
            heightDp = 220,
        )
        assertEquals(
            setOf(
                "version", "sizeClass", "sizeSource", "widthDp", "heightDp", "theme",
                "state", "layout", "colors", "metrics", "header", "screenOn",
                "appForeground", "screenOff", "apps", "chart", "message", "hint",
                "footer", "sample",
            ),
            payload.keys,
        )
        assertEquals("large", payload["layout"])
        assertEquals("data", payload["state"])
        assertEquals(true, payload["sample"])
        @Suppress("UNCHECKED_CAST")
        val apps = payload["apps"] as List<Map<String, Any?>>
        assertEquals(
            setOf("label", "duration", "shareText", "shareLevel"),
            apps.first().keys,
        )
        @Suppress("UNCHECKED_CAST")
        val chart = payload["chart"] as Map<String, Any?>
        assertEquals(24, (chart["levels"] as List<*>).size)
    }
}
