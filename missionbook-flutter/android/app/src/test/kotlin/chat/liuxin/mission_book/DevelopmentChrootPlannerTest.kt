package chat.liuxin.mission_book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DevelopmentChrootPlannerTest {
    private val runtimeRoot = "/data/user/0/chat.liuxin.mission_book/files/development-runtime"
    private val rootfs = "$runtimeRoot/rootfs"

    private fun plan(
        port: Int = 3080,
        env: Map<String, String> = mapOf(),
        tokenPattern: String = DevelopmentChrootPlanner.DEFAULT_TOKEN_PATTERN,
    ) = DevelopmentChrootPlanner.plan(
        runtimeRoot = runtimeRoot,
        rootfs = rootfs,
        port = port,
        manifestEnv = env,
        tokenPattern = tokenPattern,
    )

    @Test
    fun mountsUseSelfContainedDevTree() {
        val mounts = DevelopmentChrootPlanner.mountsFor(rootfs)

        assertEquals(
            listOf(
                "$rootfs/proc",
                "$rootfs/sys",
                "$rootfs/dev",
                "$rootfs/dev/pts",
                "$rootfs/dev/shm",
                "$rootfs/dev/null",
                "$rootfs/dev/zero",
                "$rootfs/dev/full",
                "$rootfs/dev/random",
                "$rootfs/dev/urandom",
                "$rootfs/dev/tty",
                "$rootfs/dev/ptmx",
            ),
            mounts.map { it.target },
        )
        assertEquals(
            listOf("proc", "sysfs", "tmpfs", "devpts", "tmpfs") +
                List(7) { "bind" },
            mounts.map { it.type },
        )
        assertEquals("mode=755", mounts[2].options)
        assertEquals("mode=1777", mounts[4].options)
        assertFalse(mounts[2].isFileTarget)
        assertFalse(mounts[3].isFileTarget)
        assertFalse(mounts[4].isFileTarget)
        assertTrue(mounts.drop(5).all { it.isFileTarget })
        assertTrue(mounts.drop(5).all { it.source.startsWith("/dev/") })
    }

    @Test
    fun startScriptMountsDevTmpfsBeforePtsAndShm() {
        val script = plan().startScript

        val preDirs = script.indexOf("mkdir -p '$rootfs/proc' '$rootfs/sys' '$rootfs/dev'")
        val devMount = script.indexOf("mount -t tmpfs -o mode=755 'tmpfs' '$rootfs/dev'")
        val devFlag = script.indexOf("DEV_MOUNTED=1")
        val postDirs = script.indexOf("mkdir -p '$rootfs/dev/pts' '$rootfs/dev/shm'")
        val pts = script.indexOf("mount -t devpts 'devpts' '$rootfs/dev/pts'")
        val shm = script.indexOf("mount -t tmpfs -o mode=1777 'tmpfs' '$rootfs/dev/shm'")
        val nullFile = script.indexOf(": > '$rootfs/dev/null'")
        val nullBind = script.indexOf("mount -o bind '/dev/null' '$rootfs/dev/null'")
        val fdLink = script.indexOf("ln -sfn '/proc/self/fd' '$rootfs/dev/fd'")
        val chroot = script.indexOf("chroot '$rootfs'")

        assertTrue(preDirs >= 0 && devMount > preDirs)
        assertTrue(devFlag > devMount)
        assertTrue(postDirs > devFlag && pts > postDirs && shm > pts)
        assertTrue(nullFile > shm && nullBind > nullFile)
        assertTrue(fdLink > nullBind)
        assertTrue(chroot > fdLink)
        assertFalse(script.contains("rbind"))
        assertFalse(script.contains(": > '$rootfs/dev/shm'"))
        assertFalse(script.contains(": > '$rootfs/dev/pts'"))
    }

    @Test
    fun startScriptCreatesEveryDeviceFileBeforeBind() {
        val script = plan().startScript

        for (name in listOf("null", "zero", "full", "random", "urandom", "tty", "ptmx")) {
            val touch = script.indexOf(": > '$rootfs/dev/$name'")
            val bind = script.indexOf("mount -o bind '/dev/$name' '$rootfs/dev/$name'")
            assertTrue("missing file target creation for $name", touch >= 0)
            assertTrue("bind before file creation for $name", bind > touch)
        }
        for (name in listOf("fd", "stdin", "stdout", "stderr")) {
            assertTrue(script.contains("ln -sfn '/proc/self/fd"))
            assertTrue(script.contains("'$rootfs/dev/$name'"))
        }
    }

    @Test
    fun startScriptPreparesMountPointsAndCleansUpOnFailure() {
        val script = plan().startScript
        assertTrue(script.contains("fail mount_failed:proc"))
        assertTrue(script.contains("fail mount_failed:shm"))
        assertTrue(script.contains("DEV_MOUNTED=0"))
        assertTrue(script.contains("umount -l '$rootfs/dev/null'"))
        assertTrue(script.contains("rm -f '$rootfs/dev/null'"))
        assertTrue(script.contains("rm -f \"\$MARKER\" \"\$WRAPPER_PID\""))
    }

    @Test
    fun umountScriptUnmountsBindsThenTmpfsAndRemovesLinks() {
        val script = DevelopmentChrootPlanner.umountScript(runtimeRoot, rootfs)

        val umountOrder = listOf(
            "ptmx",
            "tty",
            "urandom",
            "random",
            "full",
            "zero",
            "null",
        ).map { script.indexOf("umount -l '$rootfs/dev/$it'") }
        val shm = script.indexOf("umount -l '$rootfs/dev/shm'")
        val pts = script.indexOf("umount -l '$rootfs/dev/pts'")
        val fdLink = script.indexOf("rm -f '$rootfs/dev/fd'")
        val nullFile = script.indexOf("rm -f '$rootfs/dev/null'")
        val dev = script.indexOf("umount -l '$rootfs/dev'")
        val sys = script.indexOf("umount -l '$rootfs/sys'")
        val proc = script.indexOf("umount -l '$rootfs/proc'")

        assertTrue(umountOrder.all { it >= 0 })
        assertEquals(umountOrder.sorted(), umountOrder)
        assertTrue(shm > umountOrder.last() && pts > shm)
        assertTrue(fdLink > pts && nullFile > fdLink)
        assertTrue(dev > nullFile && sys > dev && proc > sys)
        assertTrue(script.contains("failed=1"))
        assertTrue(script.contains("missionbook:chroot:unmount_failed"))
        assertTrue(script.contains("rm -f '$runtimeRoot/chroot.mounts'"))
    }

    @Test
    fun planCarriesPidFilesMarkerAndTokenRegex() {
        val plan = plan()
        assertEquals("$runtimeRoot/chroot.mounts", plan.mountMarker)
        assertEquals("$runtimeRoot/chroot.pid", plan.wrapperPidFile)
        assertEquals("$rootfs/tmp/dsh-web.pid", plan.guestPidFile)

        val match = plan.tokenRegex.find(
            "dsh web: http://127.0.0.1:3080/?token=abc_DEF-123",
        )
        assertNotNull(match)
        assertEquals("http://127.0.0.1:3080/", match!!.groupValues[1])
        assertEquals("abc_DEF-123", match.groupValues[2])
    }

    @Test
    fun chrootEnvironmentSkipsProotValuesAndUnresolvedPlaceholders() {
        // 真实已安装 manifest 的 launch.env；PROOT_* 与 LD_LIBRARY_PATH 在 chroot 中不可用。
        val manifestEnv = mapOf(
            "PROOT_LOADER" to "{NATIVE_LIB_DIR}/libproot-loader.so",
            "PROOT_TMP_DIR" to "{TMP}",
            "PROOT_L2S_DIR" to "{ROOTFS}/root/.l2s",
            "LD_LIBRARY_PATH" to "{NATIVE_LIB_DIR}",
            "CUSTOM_PLACEHOLDER" to "{ROOTFS}/custom",
            "NODE_OPTIONS" to "--dns-result-order=ipv4first",
            "pnpm_config_registry" to "https://registry.npmmirror.com/",
            "DEEPSEEK_API_KEY" to "sk-test",
            "TZ" to "Asia/Shanghai",
        )

        val plan = plan(env = manifestEnv)

        for (key in listOf(
            "PROOT_LOADER",
            "PROOT_TMP_DIR",
            "PROOT_L2S_DIR",
            "LD_LIBRARY_PATH",
            "CUSTOM_PLACEHOLDER",
        )) {
            assertNull("$key must not enter chroot", plan.environment[key])
        }
        assertEquals("--dns-result-order=ipv4first", plan.environment["NODE_OPTIONS"])
        assertEquals(
            "https://registry.npmmirror.com/",
            plan.environment["pnpm_config_registry"],
        )
        assertEquals("sk-test", plan.environment["DEEPSEEK_API_KEY"])
        assertEquals("Asia/Shanghai", plan.environment["TZ"])
        assertEquals("3080", plan.environment["PORT"])
        assertEquals("/root", plan.environment["HOME"])
        assertEquals("/root/.dsh", plan.environment["DSH_HOME"])
        assertEquals("/tmp", plan.environment["TMPDIR"])
        assertTrue(plan.startScript.contains("--port 3080"))
        assertTrue(plan.guestCommand.startsWith("/usr/bin/env -i "))
        assertFalse(plan.guestCommand.contains("{NATIVE_LIB_DIR}"))
        assertFalse(plan.guestCommand.contains("LD_LIBRARY_PATH"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPathInjection() {
        DevelopmentChrootPlanner.plan(
            runtimeRoot = "/data/files; rm -rf /",
            rootfs = rootfs,
            port = 3080,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsParentTraversalInRootfs() {
        DevelopmentChrootPlanner.plan(
            runtimeRoot = runtimeRoot,
            rootfs = "/data/files/../rootfs",
            port = 3080,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEnvironmentValueInjection() {
        plan(env = mapOf("TZ" to "Asia/Shanghai; reboot"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidEnvironmentName() {
        plan(env = mapOf("BAD-NAME" to "value"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidPort() {
        plan(port = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTokenPatternWithoutGroups() {
        plan(tokenPattern = "^never matches")
    }

    @Test
    fun parsesPidSafely() {
        assertEquals(4012, DevelopmentChrootPlanner.parsePid("4012\n"))
        assertNull(DevelopmentChrootPlanner.parsePid(""))
        assertNull(DevelopmentChrootPlanner.parsePid("not-a-pid"))
        assertNull(DevelopmentChrootPlanner.parsePid("1"))
        assertNull(DevelopmentChrootPlanner.parsePid("-5"))
    }
}
