package chat.liuxin.mission_book

import java.io.File
import java.util.Properties
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DevelopmentRuntimeInstallTransactionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun cancellationAfterRootSwapRestoresRuntimeAndUserFiles() {
        val root = temporaryFolder.newFolder("runtime")
        val staging = File(root, "installing").apply { mkdirs() }
        createInstalledRuntime(root)
        createStagedRuntime(staging)

        var checks = 0
        runCatching {
            DevelopmentRuntimeInstallTransaction.commit(
                root = root,
                staging = staging,
                version = "runtime-v2",
                manifestJson = "manifest-v2",
            ) {
                checks++
                if (checks == 3) throw CancellationException("cancel during swap")
            }
        }

        assertEquals("old-project", File(root, "rootfs/root/project/keep.txt").readText())
        assertEquals("old-dsh", File(root, "rootfs/usr/local/bin/dsh").readText())
        assertEquals("runtime-v1", File(root, "rootfs.version").readText())
        assertEquals("manifest-v1", File(root, "manifest.json").readText())
        assertFalse(File(root, "install.commit").exists())
        assertFalse(File(root, "rootfs.previous").exists())
    }

    @Test
    fun failureAfterMetadataReplacementRestoresPreviousMetadataAndHome() {
        val root = temporaryFolder.newFolder("runtime")
        val staging = File(root, "installing").apply { mkdirs() }
        createInstalledRuntime(root)
        createStagedRuntime(staging)

        var checks = 0
        runCatching {
            DevelopmentRuntimeInstallTransaction.commit(
                root = root,
                staging = staging,
                version = "runtime-v2",
                manifestJson = "manifest-v2",
            ) {
                checks++
                if (checks == 4) error("simulated failure after metadata replacement")
            }
        }

        assertEquals("old-project", File(root, "rootfs/root/project/keep.txt").readText())
        assertEquals("old-dsh", File(root, "rootfs/usr/local/bin/dsh").readText())
        assertEquals("runtime-v1", File(root, "rootfs.version").readText())
        assertEquals("manifest-v1", File(root, "manifest.json").readText())
        assertFalse(File(root, "install.commit").exists())
        assertFalse(File(root, "rootfs.previous").exists())
    }

    @Test
    fun successfulCommitKeepsUserHomeAndRemovesTransactionFiles() {
        val root = temporaryFolder.newFolder("runtime")
        val staging = File(root, "installing").apply { mkdirs() }
        createInstalledRuntime(root)
        createStagedRuntime(staging)

        DevelopmentRuntimeInstallTransaction.commit(
            root = root,
            staging = staging,
            version = "runtime-v2",
            manifestJson = "manifest-v2",
        ) {}

        assertEquals("old-project", File(root, "rootfs/root/project/keep.txt").readText())
        assertEquals("new-dsh", File(root, "rootfs/usr/local/bin/dsh").readText())
        assertEquals("runtime-v2", File(root, "rootfs.version").readText())
        assertEquals("manifest-v2", File(root, "manifest.json").readText())
        assertFalse(File(root, "install.commit").exists())
        assertFalse(File(root, "rootfs.previous").exists())
        assertTrue(File(root, "rootfs").isDirectory)
    }

    @Test
    fun recoveryAfterProcessInterruptionRestoresPreviousRuntimeAndHome() {
        val root = temporaryFolder.newFolder("runtime")
        createInstalledRuntime(root)
        val oldRoot = File(root, "rootfs")
        val previous = File(root, "rootfs.previous").apply {
            check(oldRoot.renameTo(this))
        }
        val oldHome = File(previous, "root")
        val newRoot = File(root, "rootfs").apply { mkdirs() }
        val newHome = File(newRoot, "root")
        check(oldHome.renameTo(newHome))
        val recoveredHome = File(newHome, "project/keep.txt")
        File(newRoot, "usr/local/bin/dsh").apply {
            parentFile?.mkdirs()
            writeText("new-dsh")
        }
        File(root, "rootfs.version.previous").writeText("runtime-v1")
        File(root, "manifest.json.previous").writeText("manifest-v1")
        File(root, "rootfs.version").writeText("runtime-v2")
        File(root, "manifest.json").writeText("manifest-v2")
        val commitState = Properties().apply {
            setProperty("hadRootfs", "true")
            setProperty("hadVersion", "true")
            setProperty("hadManifest", "true")
        }
        File(root, "install.commit").outputStream().use { commitState.store(it, null) }
        assertFalse(oldHome.exists())
        assertTrue(recoveredHome.exists())

        DevelopmentRuntimeInstallTransaction.recover(root)

        assertEquals("old-project", File(root, "rootfs/root/project/keep.txt").readText())
        assertEquals("old-dsh", File(root, "rootfs/usr/local/bin/dsh").readText())
        assertEquals("runtime-v1", File(root, "rootfs.version").readText())
        assertEquals("manifest-v1", File(root, "manifest.json").readText())
        assertFalse(File(root, "install.commit").exists())
        assertFalse(File(root, "rootfs.previous").exists())
    }

    private fun createInstalledRuntime(root: File) {
        val installed = File(root, "rootfs")
        File(installed, "root/project").apply {
            mkdirs()
            resolve("keep.txt").writeText("old-project")
        }
        File(installed, "usr/local/bin/dsh").apply {
            checkNotNull(parentFile).mkdirs()
            writeText("old-dsh")
        }
        File(root, "rootfs.version").writeText("runtime-v1")
        File(root, "manifest.json").writeText("manifest-v1")
    }

    private fun createStagedRuntime(staging: File) {
        File(staging, "usr/local/bin/dsh").apply {
            checkNotNull(parentFile).mkdirs()
            writeText("new-dsh")
        }
        File(staging, "opt/node/bin/node").apply {
            checkNotNull(parentFile).mkdirs()
            writeText("new-node")
        }
        File(staging, "root/default.txt").apply {
            checkNotNull(parentFile).mkdirs()
            writeText("new-default")
        }
    }
}
