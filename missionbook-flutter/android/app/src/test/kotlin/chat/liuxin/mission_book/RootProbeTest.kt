package chat.liuxin.mission_book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootProbeTest {
    @Test
    fun suCandidatesIncludeCommonLocationsAndPathEntries() {
        val candidates = RootProbe.suCandidates("/system/bin:/vendor/bin")

        assertTrue(candidates.contains("/system/bin/su"))
        assertTrue(candidates.contains("/system/xbin/su"))
        assertTrue(candidates.contains("/sbin/su"))
        assertTrue(candidates.contains("/vendor/bin/su"))
        assertEquals(candidates.distinct(), candidates)
    }

    @Test
    fun suCandidatesKeepKernelSuAndMagiskPathsBeforePathEntries() {
        val candidates = RootProbe.suCandidates("/product/bin:/data/adb/ksu/bin")

        assertEquals(
            listOf(
                "/system/bin/su",
                "/system/xbin/su",
                "/sbin/su",
                "/data/adb/ksu/bin/su",
                "/debug_ramdisk/su",
                "/product/bin/su",
            ),
            candidates,
        )
        assertEquals(
            candidates.indexOf("/data/adb/ksu/bin/su"),
            candidates.lastIndexOf("/data/adb/ksu/bin/su"),
        )
    }

    @Test
    fun kernelSuCandidateWithoutMarkersStillReportsManager() {
        val result = RootProbe.classify(
            candidate = "/data/adb/ksu/bin/su",
            exitCode = 0,
            output = "uid:0\nprobe-ended\n",
            timedOut = false,
        )

        assertTrue(result.available)
        assertEquals("KernelSU", result.manager)
        assertEquals("/data/adb/ksu/bin/su", result.suPath)
    }

    @Test
    fun deniedKernelSuCandidateKeepsManagerForReadableError() {
        val result = RootProbe.classify(
            candidate = "/data/adb/ksu/bin/su",
            exitCode = 1,
            output = "",
            timedOut = false,
        )

        assertFalse(result.available)
        assertEquals("root_denied", result.reasonCode)
        assertEquals("KernelSU", result.manager)
    }

    @Test
    fun acceptsRootUidAndDetectsManager() {
        val result = RootProbe.classify(
            candidate = "/system/bin/su",
            exitCode = 0,
            output = "uid:0\nmanager:KernelSU\nprobe-ended\n",
            timedOut = false,
        )

        assertTrue(result.checked)
        assertTrue(result.available)
        assertEquals(0, result.uid)
        assertEquals("KernelSU", result.manager)
        assertEquals("/system/bin/su", result.suPath)
        assertEquals("", result.reasonCode)
    }

    @Test
    fun reportsDeniedWhenSuExitsNonZero() {
        val result = RootProbe.classify(
            candidate = "/system/bin/su",
            exitCode = 1,
            output = "Permission denied\n",
            timedOut = false,
        )

        assertFalse(result.available)
        assertEquals("root_denied", result.reasonCode)
    }

    @Test
    fun reportsTimeoutWithoutClaimingRoot() {
        val result = RootProbe.classify(
            candidate = "/sbin/su",
            exitCode = 0,
            output = "",
            timedOut = true,
        )

        assertFalse(result.available)
        assertEquals("root_timeout", result.reasonCode)
        assertNull(result.uid)
    }

    @Test
    fun rejectsNonRootUidEvenWithZeroExit() {
        val result = RootProbe.classify(
            candidate = "/system/xbin/su",
            exitCode = 0,
            output = "uid:2000\nprobe-ended\n",
            timedOut = false,
        )

        assertFalse(result.available)
        assertEquals("root_denied", result.reasonCode)
        assertEquals(2000, result.uid)
    }

    @Test
    fun parseOutputPrefersKernelSuThenMagiskThenApatch() {
        val kernelSu = RootProbe.parseOutput(
            "manager:Magisk\nmanager:APatch\nmanager:KernelSU\nuid:0\n",
        )
        assertEquals("KernelSU", kernelSu.manager)

        val magisk = RootProbe.parseOutput("manager:APatch\nmanager:Magisk\nuid:0\n")
        assertEquals("Magisk", magisk.manager)

        val apatch = RootProbe.parseOutput("manager:APatch\nuid:0\n")
        assertEquals("APatch", apatch.manager)

        val generic = RootProbe.parseOutput("uid:0\nprobe-ended\n")
        assertEquals("generic", generic.manager)
    }

    @Test
    fun mapExposesContractFields() {
        val map = RootProbe.classify(
            "/system/bin/su",
            0,
            "uid:0\nprobe-ended\n",
            false,
        ).map()

        assertEquals(true, map["checked"])
        assertEquals(true, map["available"])
        assertEquals("generic", map["manager"])
        assertEquals("/system/bin/su", map["suPath"])
        assertEquals("", map["reasonCode"])
        assertEquals(0, map["uid"])
    }

    @Test
    fun missingSuReportsUnavailableWithoutElevating() {
        // 模拟没有 su 的设备（含当前模拟器）：不得尝试提权，也不得报告可用。
        val result = RootProbe.probeInternal(
            timeoutMillis = 500,
            candidates = listOf(
                "/definitely/not/present/su",
                "/also/missing/su",
            ),
        )

        assertTrue(result.checked)
        assertFalse(result.available)
        assertEquals("root_unavailable", result.reasonCode)
        assertNull(result.suPath)
    }
}
