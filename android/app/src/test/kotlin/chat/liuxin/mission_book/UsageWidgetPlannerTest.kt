package chat.liuxin.mission_book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 使用统计小组件的纯布局回归：尺寸矩阵、容量降级、图表/亮屏开关、格式化与空态。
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
        title = "屏幕使用",
        date = "12月3日",
        permission = "开启使用情况访问权限",
        permissionHint = "点按授权后查看今日屏幕使用",
        disabled = "应用感知未开启",
        disabledHint = "点按前往开启",
        waiting = "等待刷新",
        waitingHint = "点按查看使用详情",
        empty = "今天还没有使用记录",
        emptyHint = "点按查看使用详情",
        screenOn = { "亮屏 $it" },
        footer = "点按查看详情 ›",
        topApps = "Top 应用",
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
    ) = UsageWidgetSnapshot(
        date = "2026-12-03",
        totalSeconds = total,
        screenOnSeconds = screen,
        hourly = hourly,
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
    fun `duration and percent formatting`() {
        assertEquals("0 分钟", UsageWidgetFormat.duration(0))
        assertEquals("不足 1 分钟", UsageWidgetFormat.duration(59))
        assertEquals("45 分钟", UsageWidgetFormat.duration(2712))
        assertEquals("1 小时 0 分钟", UsageWidgetFormat.duration(3600))
        assertEquals("4 小时 32 分钟", UsageWidgetFormat.duration(16320))
        assertEquals("35%", UsageWidgetFormat.percent(0.35f))
        assertEquals("100%", UsageWidgetFormat.percent(1f))
    }

    @Test
    fun `small shows total screen and one top app without chart`() {
        val result = plan(UsageWidgetSizeClass.SMALL, 109, 109)
        assertEquals(UsageWidgetState.DATA, result.state)
        assertEquals("4 小时 32 分钟", result.total)
        assertEquals("亮屏 6 小时 12 分钟", result.screenOn)
        assertEquals(1, result.apps.size)
        assertEquals("微信", result.apps.first().label)
        assertEquals(3500, result.apps.first().shareLevel)
        assertFalse(result.chart.visible)
        assertNull(result.message)
        assertTrue(result.contentDescription.contains("Top 应用"))
    }

    @Test
    fun `medium fits total screen and one app at 4x2`() {
        val result = plan(UsageWidgetSizeClass.MEDIUM, 220, 109)
        assertEquals("4 小时 32 分钟", result.total)
        assertNotNull(result.screenOn)
        assertEquals(1, result.apps.size)
        assertFalse(result.chart.visible)
        // 4×2 高度放不下尾部和图表，但不能出现负高度或假数据。
        assertNull(result.footer)
    }

    @Test
    fun `large reserves chart and trims one app row`() {
        val result = plan(
            UsageWidgetSizeClass.LARGE, 220, 220,
            appearance = UsageWidgetAppearance(topCount = 5),
        )
        assertEquals("4 小时 32 分钟", result.total)
        assertNotNull(result.screenOn)
        assertTrue(result.chart.visible)
        assertEquals(24, result.chart.levels.size)
        // 默认 3 条上限时图表和尾部都能放下；把上限放到 5 条时优先保住图表，退一条应用。
        assertEquals(4, result.apps.size)
        assertNull(result.footer)
    }

    @Test
    fun `tall narrow large keeps chart and four apps`() {
        val result = plan(UsageWidgetSizeClass.LARGE, 110, 220)
        assertTrue(result.chart.visible)
        assertEquals(4, result.apps.size)
    }

    @Test
    fun `tiny height falls back to header and entry`() {
        val result = plan(UsageWidgetSizeClass.LARGE, 110, 55)
        assertNull(result.total)
        assertTrue(result.apps.isEmpty())
        assertFalse(result.chart.visible)
        assertEquals("点按查看详情 ›", result.footer)
        assertTrue(result.contentDescription.contains("点按查看详情"))
    }

    @Test
    fun `show chart false frees space for more apps`() {
        val appearance = UsageWidgetAppearance(showChart = false, topCount = 5)
        val result = plan(UsageWidgetSizeClass.LARGE, 220, 220, appearance = appearance)
        assertFalse(result.chart.visible)
        assertTrue(result.apps.size >= 4)
    }

    @Test
    fun `show screen on false drops the screen line`() {
        val appearance = UsageWidgetAppearance(showScreenOn = false)
        val result = plan(UsageWidgetSizeClass.MEDIUM, 220, 109, appearance = appearance)
        assertNull(result.screenOn)
    }

    @Test
    fun `top count clamps the app list`() {
        val appearance = UsageWidgetAppearance(topCount = 2, showChart = false)
        val result = plan(UsageWidgetSizeClass.LARGE, 220, 400, appearance = appearance)
        assertEquals(2, result.apps.size)
    }

    @Test
    fun `chart levels are relative to the busiest hour`() {
        val result = plan(UsageWidgetSizeClass.LARGE, 220, 220)
        assertEquals(10000, result.chart.levels.max())
        assertEquals(0, result.chart.levels.first())
        assertTrue(result.chart.description.contains("24 小时"))
    }

    @Test
    fun `permission and disabled states show localized guidance`() {
        val permission = plan(
            UsageWidgetSizeClass.MEDIUM, 220, 109,
            state = UsageWidgetState.PERMISSION, snapshot = null,
        )
        assertEquals("开启使用情况访问权限", permission.message)
        assertTrue(permission.hint!!.contains("授权"))

        val disabled = plan(
            UsageWidgetSizeClass.MEDIUM, 220, 109,
            state = UsageWidgetState.DISABLED, snapshot = null,
        )
        assertEquals("应用感知未开启", disabled.message)

        val empty = plan(
            UsageWidgetSizeClass.MEDIUM, 220, 109,
            state = UsageWidgetState.EMPTY, snapshot = snapshot(total = 0, screen = 0, apps = emptyList()),
        )
        assertEquals("今天还没有使用记录", empty.message)
    }

    @Test
    fun `waiting state is distinct from empty`() {
        val waiting = plan(
            UsageWidgetSizeClass.MEDIUM, 220, 109,
            state = UsageWidgetState.WAITING, snapshot = null,
        )
        assertEquals("等待刷新", waiting.message)
        assertNotNull(waiting.hint)
    }

    @Test
    fun `dark theme uses app dark surface and accent`() {
        val result = plan(
            UsageWidgetSizeClass.LARGE, 220, 220, theme = WidgetPlan.THEME_DARK,
        )
        assertEquals(0xFF121513.toInt(), result.colors.surface)
        assertEquals(0xFFD9F28B.toInt(), result.colors.accentSurface)
        assertEquals(0xFF12231A.toInt(), result.colors.onAccent)
    }

    @Test
    fun `2x1 usage bar shows total and top one`() {
        val result = UsageWidgetPlanner.planBar(
            UsageWidgetPlanRequest(
                sizeClass = UsageWidgetSizeClass.BAR,
                widthPx = 220,
                heightPx = 40,
                density = 1f,
                textMetrics = FakeMetrics(),
                appearance = UsageWidgetAppearance(),
                state = UsageWidgetState.DATA,
                snapshot = snapshot(),
                labels = labels(),
                theme = WidgetPlan.THEME_LIGHT,
            ),
        )
        assertEquals(UsageWidgetPlan.LAYOUT_BAR, result.layout)
        assertEquals("4 小时 32 分钟", result.total)
        assertEquals(1, result.apps.size)
        assertEquals("微信", result.apps.first().label)
        assertNull(result.screenOn)
    }

    @Test
    fun `4x2 wide usage uses two columns and fills top three`() {
        val result = UsageWidgetPlanner.planTwoColumn(
            UsageWidgetPlanRequest(
                sizeClass = UsageWidgetSizeClass.MEDIUM,
                widthPx = 800,
                heightPx = 300,
                density = 1f,
                textMetrics = FakeMetrics(),
                appearance = UsageWidgetAppearance(topCount = 3),
                state = UsageWidgetState.DATA,
                snapshot = snapshot(),
                labels = labels(),
                theme = WidgetPlan.THEME_LIGHT,
            ),
        )
        assertEquals("4 小时 32 分钟", result.total)
        assertEquals("亮屏 6 小时 12 分钟", result.screenOn)
        assertTrue(result.chart.visible)
        assertEquals(3, result.apps.size)
        // 右栏应用行按高度摊开，不留下半屏空白。
        assertTrue(result.metrics.appRowHeightPx > 24)
        assertTrue(result.metrics.chartHeightPx >= 30)
    }

    @Test
    fun `4x4 wide usage keeps five apps when top count allows`() {
        val result = UsageWidgetPlanner.planTwoColumn(
            UsageWidgetPlanRequest(
                sizeClass = UsageWidgetSizeClass.LARGE,
                widthPx = 800,
                heightPx = 600,
                density = 1f,
                textMetrics = FakeMetrics(),
                appearance = UsageWidgetAppearance(topCount = 5),
                state = UsageWidgetState.DATA,
                snapshot = snapshot(),
                labels = labels(),
                theme = WidgetPlan.THEME_LIGHT,
            ),
        )
        assertEquals(5, result.apps.size)
        assertTrue(result.chart.visible)
        assertTrue(result.metrics.chartHeightPx > 100)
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
                "state", "colors", "metrics", "header", "total", "screenOn", "apps",
                "chart", "message", "hint", "footer", "sample",
            ),
            payload.keys,
        )
        assertEquals(1, payload["version"])
        assertEquals("large", payload["sizeClass"])
        assertEquals("reference", payload["sizeSource"])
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
        assertEquals(setOf("visible", "levels", "description"), chart.keys)
        assertEquals(24, (chart["levels"] as List<*>).size)
    }
}
