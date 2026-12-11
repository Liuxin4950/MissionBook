package chat.liuxin.mission_book

import java.io.File
import java.util.Properties

/** Keeps an existing runtime and its /root data recoverable until replacement commits. */
internal object DevelopmentRuntimeInstallTransaction {
    private const val COMMIT_MARKER = "install.commit"
    private const val COMMIT_MARKER_NEW = "install.commit.new"
    private const val ROOTFS_PREVIOUS = "rootfs.previous"
    private const val ROOTFS_VERSION = "rootfs.version"
    private const val ROOTFS_VERSION_NEW = "rootfs.version.new"
    private const val ROOTFS_VERSION_PREVIOUS = "rootfs.version.previous"
    private const val MANIFEST = "manifest.json"
    private const val MANIFEST_NEW = "manifest.json.new"
    private const val MANIFEST_PREVIOUS = "manifest.json.previous"
    private const val INSTALLING = "installing"

    fun commit(
        root: File,
        staging: File,
        version: String,
        manifestJson: String,
        ensureNotCancelled: () -> Unit,
    ) {
        val installedRoot = File(root, "rootfs")
        val previousRoot = File(root, ROOTFS_PREVIOUS)
        val versionFile = File(root, ROOTFS_VERSION)
        val versionNext = File(root, ROOTFS_VERSION_NEW)
        val versionPrevious = File(root, ROOTFS_VERSION_PREVIOUS)
        val manifestFile = File(root, MANIFEST)
        val manifestNext = File(root, MANIFEST_NEW)
        val manifestPrevious = File(root, MANIFEST_PREVIOUS)
        val marker = File(root, COMMIT_MARKER)
        val markerNew = File(root, COMMIT_MARKER_NEW)

        check(!marker.exists() && !previousRoot.exists()) {
            "上次运行环境替换尚未恢复"
        }

        versionNext.writeText(version)
        manifestNext.writeText(manifestJson)
        val state = Properties().apply {
            setProperty("hadRootfs", installedRoot.exists().toString())
            setProperty("hadVersion", versionFile.exists().toString())
            setProperty("hadManifest", manifestFile.exists().toString())
        }
        markerNew.delete()
        markerNew.outputStream().use { state.store(it, null) }
        check(markerNew.renameTo(marker)) { "无法准备运行环境替换记录" }

        try {
            ensureNotCancelled()
            if (installedRoot.exists()) {
                check(installedRoot.renameTo(previousRoot)) { "无法暂存现有运行环境" }
            }

            val oldHome = File(previousRoot, "root")
            if (oldHome.exists()) {
                val stagedHome = File(staging, "root")
                stagedHome.deleteRecursively()
                check(oldHome.renameTo(stagedHome)) { "无法保留现有开发环境文件" }
            }
            ensureNotCancelled()

            check(staging.renameTo(installedRoot)) { "无法启用新运行环境" }
            ensureNotCancelled()

            if (versionFile.exists()) {
                check(versionFile.renameTo(versionPrevious)) { "无法暂存现有运行环境版本" }
            }
            if (manifestFile.exists()) {
                check(manifestFile.renameTo(manifestPrevious)) { "无法暂存现有运行环境清单" }
            }
            check(versionNext.renameTo(versionFile)) { "无法写入运行环境版本" }
            check(manifestNext.renameTo(manifestFile)) { "无法写入运行环境清单" }
            ensureNotCancelled()

            check(marker.delete() || !marker.exists()) { "无法完成运行环境替换" }
        } catch (error: Exception) {
            try {
                recover(root)
            } catch (recoveryError: Exception) {
                error.addSuppressed(recoveryError)
            }
            throw error
        }

        previousRoot.deleteRecursively()
        versionPrevious.delete()
        manifestPrevious.delete()
        staging.deleteRecursively()
        versionNext.delete()
        manifestNext.delete()
    }

    fun recover(root: File) {
        val marker = File(root, COMMIT_MARKER)
        if (marker.isFile) {
            val state = Properties().apply {
                marker.inputStream().use { load(it) }
            }
            check(
                listOf("hadRootfs", "hadVersion", "hadManifest").all { key ->
                    state.getProperty(key) == "true" || state.getProperty(key) == "false"
                },
            ) { "运行环境替换记录损坏，已保留现场文件供恢复" }
            rollback(root, state)
        } else {
            recoverLegacySwap(root)
            File(root, ROOTFS_VERSION_PREVIOUS).delete()
            File(root, MANIFEST_PREVIOUS).delete()
        }

        File(root, INSTALLING).deleteRecursively()
        File(root, ROOTFS_VERSION_NEW).delete()
        File(root, MANIFEST_NEW).delete()
        File(root, COMMIT_MARKER_NEW).delete()
    }

    private fun rollback(root: File, state: Properties) {
        val installedRoot = File(root, "rootfs")
        val previousRoot = File(root, ROOTFS_PREVIOUS)
        val staging = File(root, INSTALLING)
        val hadRootfs = state.getProperty("hadRootfs") == "true"

        if (previousRoot.exists()) {
            val oldHome = File(previousRoot, "root")
            if (!oldHome.exists()) {
                val newHome = sequenceOf(
                    File(installedRoot, "root"),
                    File(staging, "root"),
                ).firstOrNull(File::exists)
                if (newHome != null) {
                    check(newHome.renameTo(oldHome)) { "无法恢复已有开发环境文件" }
                }
            }
            installedRoot.deleteRecursively()
            check(previousRoot.renameTo(installedRoot)) { "无法恢复原运行环境" }
        } else if (!hadRootfs) {
            installedRoot.deleteRecursively()
        }

        restoreFile(
            File(root, ROOTFS_VERSION),
            File(root, ROOTFS_VERSION_PREVIOUS),
            state.getProperty("hadVersion") == "true",
        )
        restoreFile(
            File(root, MANIFEST),
            File(root, MANIFEST_PREVIOUS),
            state.getProperty("hadManifest") == "true",
        )

        check(markerFile(root).delete() || !markerFile(root).exists()) {
            "无法清理运行环境替换记录"
        }
    }

    private fun restoreFile(target: File, previous: File, existedBefore: Boolean) {
        if (previous.exists()) {
            target.delete()
            check(previous.renameTo(target)) { "无法恢复 ${target.name}" }
        } else if (!existedBefore) {
            target.delete()
        }
    }

    private fun recoverLegacySwap(root: File) {
        val installedRoot = File(root, "rootfs")
        val previousRoot = File(root, ROOTFS_PREVIOUS)
        val staging = File(root, INSTALLING)
        if (!installedRoot.exists() && previousRoot.exists()) {
            val oldHome = File(previousRoot, "root")
            val stagedHome = File(staging, "root")
            if (!oldHome.exists() && stagedHome.exists()) {
                check(stagedHome.renameTo(oldHome)) { "无法恢复已有开发环境文件" }
            }
            check(previousRoot.renameTo(installedRoot)) { "无法恢复上次安装前的 Linux 环境" }
        } else if (installedRoot.exists() && previousRoot.exists()) {
            val currentHome = File(installedRoot, "root")
            val previousHome = File(previousRoot, "root")
            val stagedHome = File(staging, "root")
            if (!currentHome.exists() && !previousHome.exists() && stagedHome.exists()) {
                check(stagedHome.renameTo(previousHome)) { "无法恢复已有开发环境文件" }
            }
            if (!currentHome.exists() && previousHome.exists()) {
                check(previousHome.renameTo(currentHome)) { "无法恢复已有开发环境文件" }
            }
            previousRoot.deleteRecursively()
        }
    }

    private fun markerFile(root: File) = File(root, COMMIT_MARKER)
}
