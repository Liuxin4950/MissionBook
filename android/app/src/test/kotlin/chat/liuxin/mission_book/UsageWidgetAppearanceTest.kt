package chat.liuxin.mission_book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 使用统计外观 v1 的纯逻辑回归：默认值、取值域、JSON 往返。 */
class UsageWidgetAppearanceTest {
    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
        } catch (error: IllegalArgumentException) {
            return
        }
        fail("Expected IllegalArgumentException")
    }

    @Test
    fun `defaults match the contract`() {
        val defaults = UsageWidgetAppearance.defaults
        assertEquals(1, defaults.version)
        assertEquals("system", defaults.theme)
        assertEquals(5, defaults.topCount)
        assertTrue(defaults.showChart)
        assertTrue(defaults.showScreenOn)
        assertEquals(30, defaults.refreshMinutes)
        assertEquals(16, defaults.radiusDp)
        assertEquals(7, defaults.toMap().size)
    }

    @Test
    fun `fromMap fills missing keys`() {
        val appearance = UsageWidgetAppearance.fromMap(mapOf("version" to 1, "theme" to "dark"))
        assertEquals("dark", appearance.theme)
        assertEquals(5, appearance.topCount)
        assertEquals(30, appearance.refreshMinutes)
    }

    @Test
    fun `fromMap rejects missing version and invalid values`() {
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("theme" to "dark")) }
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("version" to 2)) }
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("version" to 1, "theme" to "sepia")) }
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("version" to 1, "topCount" to 0)) }
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("version" to 1, "topCount" to 6)) }
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("version" to 1, "refreshMinutes" to 20)) }
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("version" to 1, "radiusDp" to 10)) }
        assertInvalid { UsageWidgetAppearance.fromMap(mapOf("version" to 1, "showChart" to 1)) }
    }

    @Test
    fun `json round trip preserves all fields`() {
        val appearance = UsageWidgetAppearance(
            theme = UsageWidgetAppearance.THEME_DARK,
            topCount = 5,
            showChart = false,
            showScreenOn = false,
            refreshMinutes = 15,
            radiusDp = 8,
        )
        assertEquals(appearance, UsageWidgetAppearanceJson.decode(UsageWidgetAppearanceJson.encode(appearance)))
    }
}
