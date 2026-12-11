package chat.liuxin.mission_book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 今日任务小组件（新视觉）的纯布局回归：版式选择、焦点块/接下来、
 * 网格与时间线容量、平板双栏、尾部入口、空态与预览回执。
 *
 * 字体度量用可控近似（`1dp = 1px`，字宽 `0.6 × sp`，行高 `1.4 × sp`），
 * 因此断言的是规划器的取舍逻辑，不冒充 Android 文本测量或 Launcher 真机效果。
 */
class TodayWidgetLayoutPlannerTest {
    private class FakeMetrics(
        private val fontScale: Float = 1f,
        private val charWidthRatio: Float = 0.6f,
        private val lineHeightRatio: Float = 1.4f,
    ) : WidgetTextMetrics {
        fun sizePx(sizeSp: Int): Float = sizeSp * fontScale

        override fun textWidthPx(text: String, sizeSp: Int): Float =
            text.length * sizePx(sizeSp) * charWidthRatio

        override fun lineHeightPx(sizeSp: Int): Float = sizePx(sizeSp) * lineHeightRatio
    }

    private fun labels() = WidgetLabels(
        title = "今日任务",
        date = "11月23日",
        waiting = "等待同步，点按打开",
        empty = "今天暂无安排",
        open = "点按查看今日任务",
        untitled = "未命名任务",
        flexible = "自选时间",
        more = { count -> "另有 $count 项 ›" },
        count = { count -> "+$count" },
        timeRange = { start, end -> "$start–$end" },
        metaJoin = { time, status -> "$time · $status" },
    )

    private fun item(
        index: Int,
        title: String = "任务$index",
        start: String? = "08:00",
        end: String? = "09:40",
        status: String? = "待开始",
        current: Boolean = false,
        tone: String = WidgetItem.STATUS_TONE_NEUTRAL,
    ) = WidgetItem(
        id = "m$index",
        title = title,
        startText = start,
        endText = end,
        statusText = status,
        flexibleTime = start == null,
        currentSlot = current,
        progressText = if (current) "计划进度 62%" else null,
        statusTone = tone,
    )

    private fun items(count: Int) = (1..count).map { item(it) }

    private fun plan(
        sizeClass: WidgetSizeClass,
        widthPx: Int,
        heightPx: Int,
        items: List<WidgetItem>,
        total: Int = items.size,
        appearance: TodayWidgetAppearance = TodayWidgetAppearance(),
        metrics: WidgetTextMetrics = FakeMetrics(),
        state: WidgetSnapshotState = WidgetSnapshotState.DATA,
        theme: String = WidgetPlan.THEME_LIGHT,
        featuredItem: WidgetItem? = items.getOrNull(1),
        timeColumnWidthDp: Float = 76f,
    ): WidgetPlan = TodayWidgetLayoutPlanner.plan(
        WidgetPlanRequest(
            sizeClass = sizeClass,
            widthPx = widthPx,
            heightPx = heightPx,
            density = 1f,
            textMetrics = metrics,
            appearance = appearance,
            state = state,
            items = items,
            total = total,
            labels = labels(),
            theme = theme,
            featuredItem = featuredItem,
            timeColumnWidthDp = timeColumnWidthDp,
        ),
    )

    @Test
    fun `layout choice follows actual size`() {
        assertEquals(
            TodayWidgetLayout.SMALL,
            TodayWidgetLayoutPlanner.chooseLayout(WidgetSizeClass.LARGE, 109f, 109f),
        )
        assertEquals(
            TodayWidgetLayout.MEDIUM_PHONE,
            TodayWidgetLayoutPlanner.chooseLayout(WidgetSizeClass.MEDIUM, 330f, 164f),
        )
        assertEquals(
            TodayWidgetLayout.MEDIUM_TABLET,
            TodayWidgetLayoutPlanner.chooseLayout(WidgetSizeClass.MEDIUM, 380f, 190f),
        )
        assertEquals(
            TodayWidgetLayout.LARGE_PHONE,
            TodayWidgetLayoutPlanner.chooseLayout(WidgetSizeClass.LARGE, 220f, 220f),
        )
        assertEquals(
            TodayWidgetLayout.LARGE_TABLET,
            TodayWidgetLayoutPlanner.chooseLayout(WidgetSizeClass.LARGE, 420f, 360f),
        )
    }

    @Test
    fun `small card shows the featured task and entry footer`() {
        val featured = item(2, title = "数据结构与算法", current = true,
            tone = WidgetItem.STATUS_TONE_ACTIVE)
        val result = plan(
            WidgetSizeClass.SMALL, 109, 109, items(7), total = 7, featuredItem = featured,
        )
        assertEquals(TodayWidgetLayout.SMALL, result.layout)
        assertTrue(result.rows.isEmpty())
        assertNotNull(result.featured)
        assertEquals("数据结构与算法", result.featured!!.title)
        assertTrue(result.featured!!.currentSlot)
        assertEquals("另有 6 项", result.footerLeft)
        assertEquals("查看 ›", result.footerRight)
    }

    @Test
    fun `medium phone shows featured and next side by side`() {
        val list = listOf(
            item(1, tone = WidgetItem.STATUS_TONE_MUTED),
            item(2, title = "数据结构与算法", current = true,
                tone = WidgetItem.STATUS_TONE_ACTIVE),
            item(3, title = "英语听说训练"),
            item(4),
        )
        val result = plan(
            WidgetSizeClass.MEDIUM, 330, 164, list, total = 7, featuredItem = list[1],
        )
        assertEquals(TodayWidgetLayout.MEDIUM_PHONE, result.layout)
        assertEquals("数据结构与算法", result.featured!!.title)
        assertNotNull(result.next)
        assertEquals("英语听说训练", result.next!!.title)
        assertEquals("还有 5 项", result.footerLeft)
        assertEquals("7 项 ›", result.footerRight)
    }

    @Test
    fun `medium tablet fills two columns and keeps the entry`() {
        val result = plan(WidgetSizeClass.MEDIUM, 380, 190, items(7), total = 7)
        assertEquals(TodayWidgetLayout.MEDIUM_TABLET, result.layout)
        assertTrue(result.rows.size in 4..8)
        assertTrue(result.footerLeft!!.contains("查看今日安排"))
        assertTrue(result.metrics.rowHeightPx >= 26)
    }

    @Test
    fun `large phone shows focus row and timeline list`() {
        val list = items(7)
        val result = plan(
            WidgetSizeClass.LARGE, 220, 220, list, total = 7, featuredItem = list[1],
        )
        assertEquals(TodayWidgetLayout.LARGE_PHONE, result.layout)
        assertNotNull(result.featured)
        assertTrue(result.rows.isNotEmpty())
        assertTrue(result.rows.none { it.id == result.featured!!.id })
        assertEquals("查看全部 ›", result.footerRight)
        assertTrue(result.metrics.featuredHeightPx > 0)
    }

    @Test
    fun `tablet two column keeps today left and tomorrow right`() {
        val two = TodayWidgetTwoColumnPlanner.plan(
            WidgetTwoColumnRequest(
                widthPx = 800,
                heightPx = 600,
                density = 1f,
                textMetrics = FakeMetrics(),
                appearance = TodayWidgetAppearance(),
                theme = WidgetPlan.THEME_LIGHT,
                leftState = WidgetSnapshotState.DATA,
                leftItems = items(7),
                leftTotal = 7,
                leftLabels = labels(),
                rightState = WidgetSnapshotState.DATA,
                rightItems = items(3),
                rightTotal = 3,
                rightLabels = WidgetLabels(
                    title = "明日预览", date = "", waiting = "等待同步",
                    empty = "明日暂无任务", open = "打开", untitled = "未命名任务",
                    flexible = "自选时间", more = { "另有 $it 项" },
                    count = { "+$it" }, timeRange = { s, e -> "$s–$e" },
                    metaJoin = { t, s -> "$t · $s" },
                ),
                statsText = "今日已完成 1 / 7",
                completedCount = 1,
            ),
        )
        assertTrue(two.left.rows.isNotEmpty())
        assertTrue(two.right.rows.isNotEmpty())
        assertEquals("1", two.doneCount)
        assertEquals("明日预览", two.right.header.left)
        assertEquals("查看今日安排 ›", two.left.footerLeft)
    }

    @Test
    fun `2x1 bar shows current task and remaining count pill`() {
        val result = plan(
            WidgetSizeClass.BAR, 220, 40, items(3), total = 3, featuredItem = items(3).first(),
        )
        assertEquals(TodayWidgetLayout.BAR, result.layout)
        assertEquals("任务1", result.header.left)
        assertEquals("11月23日", result.header.right)
        assertEquals("+2", result.header.count)
        assertTrue(result.rows.isEmpty())
    }

    @Test
    fun `header right carries date and item count`() {
        val result = plan(WidgetSizeClass.LARGE, 220, 220, items(7), total = 7)
        assertEquals("11月23日　7 项", result.header.right)
        assertNull(result.header.count)
    }

    @Test
    fun `show date false keeps item count only`() {
        val result = plan(
            WidgetSizeClass.MEDIUM, 330, 164, items(2), total = 2,
            appearance = TodayWidgetAppearance(showDate = false),
        )
        assertEquals("2 项", result.header.right)
    }

    @Test
    fun `done rows are flagged for strikethrough`() {
        val list = listOf(
            item(1, tone = WidgetItem.STATUS_TONE_MUTED),
            item(2, tone = WidgetItem.STATUS_TONE_ACTIVE, current = true),
        )
        val result = plan(WidgetSizeClass.MEDIUM, 380, 190, list, total = 2, featuredItem = list[1])
        assertTrue(result.rows.first().done)
        assertFalse(result.rows.last().done)
    }

    @Test
    fun `time modes degrade from range to start and none`() {
        val range = plan(WidgetSizeClass.LARGE, 220, 220, items(3), total = 3)
        assertEquals("08:00–09:40", range.rows.first().time)

        val start = plan(
            WidgetSizeClass.LARGE, 220, 220, items(3), total = 3,
            appearance = TodayWidgetAppearance(timeMode = TodayWidgetAppearance.TIME_START),
        )
        assertEquals("08:00", start.rows.first().time)

        val none = plan(
            WidgetSizeClass.LARGE, 220, 220, items(3), total = 3,
            appearance = TodayWidgetAppearance(timeMode = TodayWidgetAppearance.TIME_NONE),
        )
        assertNull(none.rows.first().time)
        assertTrue(none.rows.first().showStatus)
    }

    @Test
    fun `flexible time shows the flexible label instead of a fake time`() {
        val flexible = listOf(item(1, start = null, end = null), item(2))
        val result = plan(WidgetSizeClass.LARGE, 220, 220, flexible, total = 2)
        assertEquals("自选时间", result.rows.first().time)
        assertTrue(result.rows.first().showTime)
    }

    @Test
    fun `show details false keeps only task names`() {
        val result = plan(
            WidgetSizeClass.LARGE, 220, 220, items(4), total = 4,
            appearance = TodayWidgetAppearance(showDetails = false),
        )
        assertTrue(result.rows.all { it.time == null && it.status == null })
        assertTrue(result.rows.all { !it.showTime && !it.showStatus })
    }

    @Test
    fun `waiting and empty snapshots stay distinct`() {
        val waiting = plan(
            WidgetSizeClass.MEDIUM, 330, 164, emptyList(),
            state = WidgetSnapshotState.WAITING, total = 0, featuredItem = null,
        )
        assertEquals(WidgetPlan.EMPTY_WAITING, waiting.empty)
        assertNull(waiting.featured)

        val empty = plan(
            WidgetSizeClass.MEDIUM, 330, 164, emptyList(),
            state = WidgetSnapshotState.EMPTY, total = 0, featuredItem = null,
        )
        assertEquals(WidgetPlan.EMPTY_EMPTY, empty.empty)
    }

    @Test
    fun `featured row carries the current progress`() {
        val list = listOf(
            item(1, current = true, status = "进行中", tone = WidgetItem.STATUS_TONE_ACTIVE),
            item(2),
        )
        val result = plan(
            WidgetSizeClass.LARGE, 220, 220, list, total = 2, featuredItem = list[0],
        )
        assertEquals("计划进度 62%", result.featured!!.progress)
        assertTrue(result.featured!!.currentSlot)
    }

    @Test
    fun `phase tones survive planning`() {
        val list = listOf(
            item(1, tone = WidgetItem.STATUS_TONE_ACTIVE),
            item(2, tone = WidgetItem.STATUS_TONE_ATTENTION),
            item(3, tone = WidgetItem.STATUS_TONE_MUTED),
        )
        val result = plan(WidgetSizeClass.MEDIUM, 380, 190, list, total = 3, featuredItem = list[0])
        assertEquals(WidgetItem.STATUS_TONE_ACTIVE, result.rows[0].statusTone)
        assertEquals(WidgetItem.STATUS_TONE_ATTENTION, result.rows[1].statusTone)
        assertEquals(WidgetItem.STATUS_TONE_MUTED, result.rows[2].statusTone)
        assertEquals(WidgetItem.STATUS_TONE_ACTIVE, WidgetItem.toneForPhase("running"))
        assertEquals(WidgetItem.STATUS_TONE_ATTENTION, WidgetItem.toneForPhase("reportPending"))
        assertEquals(WidgetItem.STATUS_TONE_MUTED, WidgetItem.toneForPhase("cancelled"))
    }

    @Test
    fun `colors follow the resolved theme`() {
        val light = plan(WidgetSizeClass.MEDIUM, 330, 164, items(2))
        val dark = plan(
            WidgetSizeClass.MEDIUM, 330, 164, items(2), theme = WidgetPlan.THEME_DARK,
        )
        assertEquals(0xFFFFFFFF.toInt(), light.colors.content)
        assertEquals(0xFF1B211D.toInt(), dark.colors.content)
        assertEquals(0xFF244D3D.toInt(), light.colors.spine)
        assertEquals(0xFFA8CFB8.toInt(), dark.colors.spine)
        assertEquals(0xFFD9F28B.toInt(), light.colors.accentSurface)
        assertEquals(0xFFD9F28B.toInt(), dark.colors.accentSurface)
    }

    @Test
    fun `resized combinations keep positive row heights`() {
        val combos = listOf(109 to 109, 109 to 220, 220 to 109, 220 to 220, 330 to 164)
        for ((width, height) in combos) {
            val result = plan(WidgetSizeClass.LARGE, width, height, items(5), total = 5)
            assertTrue("size $width x $height should keep header", result.header.visible)
            if (result.rows.isNotEmpty()) {
                assertTrue(result.rows.size <= 5)
                assertTrue(result.metrics.rowHeightPx > 0)
            }
        }
    }

    @Test
    fun `location flows into list rows and featured blocks`() {
        val list = listOf(
            item(1).copy(locationText = "教学楼 A101"),
            item(2, title = "数据结构", current = true).copy(locationText = "线上"),
            item(3).copy(locationText = null),
        )
        val result = plan(
            WidgetSizeClass.LARGE, 220, 220, list, total = 3, featuredItem = list[1],
        )
        assertEquals("教学楼 A101", result.rows.first().location)
        assertEquals("线上", result.featured!!.location)
        val grid = plan(
            WidgetSizeClass.MEDIUM, 380, 190, list, total = 3, featuredItem = list[1],
        )
        assertNull(grid.rows.firstOrNull { it.id == "m3" }?.location)
        @Suppress("UNCHECKED_CAST")
        val payload = TodayWidgetPreviewPayload.build(
            plan = result,
            sizeClass = WidgetSizeClass.LARGE,
            sizeSource = "reference",
            widthDp = 220,
            heightDp = 220,
        )
        val featured = payload["featured"] as Map<String, Any?>
        assertEquals("线上", featured["location"])
        val rows = payload["rows"] as List<Map<String, Any?>>
        assertEquals("教学楼 A101", rows.first()["location"])
    }

    @Test
    fun `range degrades to start when the time column is narrow`() {
        val result = plan(
            WidgetSizeClass.LARGE, 220, 220, items(3), total = 3,
            timeColumnWidthDp = 40f,
        )
        assertEquals("08:00", result.rows.first().time)
        val wide = plan(
            WidgetSizeClass.LARGE, 220, 220, items(3), total = 3,
            timeColumnWidthDp = 100f,
        )
        assertEquals("08:00–09:40", wide.rows.first().time)
    }

    @Test
    fun `preview payload matches the dto keys`() {
        val plan = plan(WidgetSizeClass.MEDIUM, 330, 164, items(5), total = 5)
        val payload = TodayWidgetPreviewPayload.build(
            plan = plan,
            sizeClass = WidgetSizeClass.MEDIUM,
            sizeSource = "reference",
            widthDp = 330,
            heightDp = 164,
        )
        assertEquals(
            setOf(
                "version", "sizeClass", "sizeSource", "widthDp", "heightDp", "theme", "style",
                "layout", "colors", "metrics", "header", "rows", "featured", "footer",
                "empty", "overflow", "rowLayout", "spineVisible", "dividerVisible", "sample",
            ),
            payload.keys,
        )
        assertEquals(2, payload["version"])
        assertEquals("mediumPhone", payload["layout"])
        @Suppress("UNCHECKED_CAST")
        val footer = payload["footer"] as Map<String, Any?>
        assertEquals(setOf("visible", "kind", "text", "right"), footer.keys)
        @Suppress("UNCHECKED_CAST")
        val featured = payload["featured"] as Map<String, Any?>
        assertEquals(
            setOf("time", "title", "location", "status", "progress", "currentSlot", "statusTone"),
            featured.keys,
        )
    }

    @Test
    fun `accessibility summary keeps time and title`() {
        val result = plan(WidgetSizeClass.MEDIUM, 380, 190, items(1), total = 1,
            featuredItem = null)
        assertEquals("任务1, 08:00–09:40, 待开始", result.rows.first().contentDescription)
    }
}
