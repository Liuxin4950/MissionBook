package chat.liuxin.mission_book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageEventRulesTest {
    @Test
    fun `backfill begin never predates pause or existing tail`() {
        val end = 10_000L
        assertEquals(
            9_500L,
            UsageEventRules.backfillBegin(
                end = end,
                windowStart = 0L,
                clearedAt = 0L,
                pausedAt = 9_500L,
                resumedAt = 0L,
                latestEnd = 9_000L,
            ),
        )
        assertEquals(
            9_800L,
            UsageEventRules.backfillBegin(
                end = end,
                windowStart = 0L,
                clearedAt = 0L,
                pausedAt = 9_500L,
                resumedAt = 0L,
                latestEnd = 9_800L,
            ),
        )
        assertEquals(
            end,
            UsageEventRules.backfillBegin(
                end = end,
                windowStart = 0L,
                clearedAt = end + 100L,
                pausedAt = 0L,
                resumedAt = 0L,
                latestEnd = null,
            ),
        )
    }

    @Test
    fun `backfill begin skips the paused window after resume`() {
        assertEquals(
            9_900L,
            UsageEventRules.backfillBegin(
                end = 10_000L,
                windowStart = 0L,
                clearedAt = 0L,
                pausedAt = 8_000L,
                resumedAt = 9_900L,
                latestEnd = 8_000L,
            ),
        )
    }

    @Test
    fun `tail stops at last event instead of now`() {
        assertEquals(9_000L, UsageEventRules.tailEnd(10_000L, 9_000L))
        assertEquals(10_000L, UsageEventRules.tailEnd(10_000L, 20_000L))
        assertEquals(0L, UsageEventRules.tailEnd(10_000L, -1L))
    }

    @Test
    fun `cursor advances past the last handled event when batch has more`() {
        assertEquals(
            8_001L,
            UsageEventRules.nextCursor(
                cursor = 8_000L,
                sliceEnd = 9_000L,
                lastEventAt = 8_000L,
                hasNextEvent = true,
            ),
        )
        assertEquals(
            8_500L,
            UsageEventRules.nextCursor(
                cursor = 8_000L,
                sliceEnd = 9_000L,
                lastEventAt = 8_500L,
                hasNextEvent = true,
            ),
        )
        assertEquals(
            9_000L,
            UsageEventRules.nextCursor(
                cursor = 8_000L,
                sliceEnd = 9_000L,
                lastEventAt = 8_500L,
                hasNextEvent = false,
            ),
        )
    }

    @Test
    fun `keyguard hidden only restores a real foreground app while screen stays on`() {
        assertTrue(
            UsageEventRules.canRestoreOnKeyguardHidden(
                screenInteractive = true,
                currentPackage = null,
                lastForeground = "com.example.reader",
            ),
        )
        assertFalse(
            UsageEventRules.canRestoreOnKeyguardHidden(
                screenInteractive = false,
                currentPackage = null,
                lastForeground = "com.example.reader",
            ),
        )
        assertFalse(
            UsageEventRules.canRestoreOnKeyguardHidden(
                screenInteractive = true,
                currentPackage = "com.example.reader",
                lastForeground = "com.example.reader",
            ),
        )
        assertFalse(
            UsageEventRules.canRestoreOnKeyguardHidden(
                screenInteractive = true,
                currentPackage = null,
                lastForeground = null,
            ),
        )
        assertFalse(
            UsageEventRules.canRestoreOnKeyguardHidden(
                screenInteractive = true,
                currentPackage = null,
                lastForeground = "com.android.intentresolver",
            ),
        )
    }

    @Test
    fun `system surfaces and launchers are excluded but settings stays`() {
        val expected = setOf(
            "com.android.intentresolver",
            "com.android.launcher3",
            "com.miui.home",
            "com.android.permissioncontroller",
            "com.android.systemui",
            "android",
        )
        expected.forEach { assertTrue(it, UsagePackages.isExcluded(it)) }
        assertFalse(UsagePackages.isExcluded("com.android.settings"))
        assertFalse(UsagePackages.isExcluded("com.miui.securitycenter"))
        assertFalse(UsagePackages.isExcluded("com.example.reader"))
    }
}
