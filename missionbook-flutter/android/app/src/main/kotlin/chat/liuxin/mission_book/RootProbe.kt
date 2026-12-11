package chat.liuxin.mission_book

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 一次 Root 探测的结果。
 *
 * 只描述“本次显式探测”的事实，不保存授权，也不代表后续 chroot 一定能成功。
 */
internal data class RootProbeResult(
    val checked: Boolean,
    val available: Boolean,
    val manager: String,
    val suPath: String?,
    val reasonCode: String,
    val uid: Int?,
) {
    fun map(): Map<String, Any?> = mapOf(
        "checked" to checked,
        "available" to available,
        "manager" to manager,
        "suPath" to suPath,
        "reasonCode" to reasonCode,
        "uid" to uid,
    )
}

/**
 * 通过 `su -c` 显式探测 Root：读取 uid、确认 su 路径并识别 Root 管理器。
 *
 * 约束：
 * - 只在用户点击“检测 Root 权限”时调用，绝不后台轮询或静默提权；
 * - 不写入 SharedPreferences 等持久化位置，授权由 Root 管理器自己保存；
 * - 探测超时会强制结束本次 su 客户端，避免留下等待授权的进程。
 */
internal object RootProbe {
    private const val SU_TIMEOUT_MS = 20_000L

    /** 探测脚本只输出稳定标记；解析逻辑在 [parseOutput] 中可单测。 */
    private val PROBE_SCRIPT: String = listOf(
        "printf 'uid:%s\\n' \"\$(id -u 2>/dev/null)\"",
        "[ -d /data/adb/ksu ] && echo 'manager:KernelSU'",
        "[ -d /data/adb/magisk ] && echo 'manager:Magisk'",
        "[ -d /data/adb/ap ] && echo 'manager:APatch'",
        "echo 'probe-ended'",
    ).joinToString("\n")

    private val FIXED_CANDIDATES = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        // KernelSU 的 su 实际位于 /data/adb/ksu/bin；部分设备 /system/bin/su
        // 只是不可执行的占位，需要继续按这个顺序尝试。
        "/data/adb/ksu/bin/su",
        // Magisk 在 debug ramdisk 中提供的 su。
        "/debug_ramdisk/su",
    )

    /**
     * su 候选路径：固定路径优先，再补充 PATH 中的 su；保持顺序并去重。
     * 至少包含 `/system/bin/su`、`/system/xbin/su`、`/sbin/su`。
     */
    fun suCandidates(pathEnv: String? = System.getenv("PATH")): List<String> {
        val fromPath = pathEnv.orEmpty()
            .split(':')
            .filter { it.isNotBlank() }
            .map { "${it.trimEnd('/')}/su" }
        return (FIXED_CANDIDATES + fromPath).distinct()
    }

    /** 第一个实际存在的 su 路径；没有时返回 null。 */
    fun firstSuPath(candidates: List<String> = suCandidates()): String? =
        candidates.firstOrNull { File(it).exists() }

    fun probe(timeoutMillis: Long = SU_TIMEOUT_MS): Map<String, Any?> =
        probeInternal(timeoutMillis).map()

    internal fun probeInternal(
        timeoutMillis: Long = SU_TIMEOUT_MS,
        candidates: List<String> = suCandidates(),
    ): RootProbeResult {
        val existing = candidates.filter { File(it).exists() }
        if (existing.isEmpty()) {
            return RootProbeResult(
                checked = true,
                available = false,
                manager = "",
                suPath = null,
                reasonCode = "root_unavailable",
                uid = null,
            )
        }
        var last: RootProbeResult? = null
        for (candidate in existing) {
            val result = runCandidate(candidate, timeoutMillis)
            // 已存在但无法执行时换下一个路径；已获得明确拒绝/超时则立即停止，
            // 避免对同一个 Root 管理器重复弹授权。
            if (result.reasonCode == "root_exec_failed") {
                last = result
                continue
            }
            return result
        }
        // 所有候选都无法执行：按“不可用”返回，不把内部错误码暴露给界面。
        return RootProbeResult(
            checked = true,
            available = false,
            manager = "",
            suPath = last?.suPath ?: existing.first(),
            reasonCode = "root_unavailable",
            uid = null,
        )
    }

    private fun runCandidate(candidate: String, timeoutMillis: Long): RootProbeResult {
        val process = try {
            ProcessBuilder(candidate, "-c", PROBE_SCRIPT)
                .redirectErrorStream(true)
                .start()
        } catch (error: Exception) {
            return RootProbeResult(true, false, "", candidate, "root_exec_failed", null)
        }
        // 输出线程必须与 waitFor 并行，否则等待 Root 授权时读取会一直阻塞，
        // 超时保护就永远不生效。
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        synchronized(output) { output.append(line).append('\n') }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = runCatching {
            process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (!finished) {
            process.destroyForcibly()
            runCatching { process.waitFor(1, TimeUnit.SECONDS) }
            runCatching { reader.join(500) }
            return RootProbeResult(true, false, "", candidate, "root_timeout", null)
        }
        runCatching { reader.join(1_000) }
        val text = synchronized(output) { output.toString() }
        val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
        return classify(candidate, exitCode, text, timedOut = false)
    }

    /** 纯函数：把一次 su 调用的输出与退出码归类，便于 JVM 单测覆盖拒绝与超时。 */
    internal fun classify(
        candidate: String,
        exitCode: Int,
        output: String,
        timedOut: Boolean,
    ): RootProbeResult {
        if (timedOut) {
            return RootProbeResult(true, false, "", candidate, "root_timeout", null)
        }
        val parsed = parseOutput(output)
        // 拒绝时脚本通常拿不到 `manager:` 标记；用命中的 su 路径兜底识别，
        // 让界面能写出“KernelSU 授权被拒绝”而不是泛泛的 Root 失败。
        val inferred = managerFromCandidate(candidate)
        if (exitCode != 0) {
            return RootProbeResult(
                checked = true,
                available = false,
                manager = parsed.manager.ifEmpty { inferred },
                suPath = candidate,
                reasonCode = "root_denied",
                uid = parsed.uid,
            )
        }
        val uid = parsed.uid
        if (uid != 0) {
            return RootProbeResult(
                checked = true,
                available = false,
                manager = parsed.manager.ifEmpty { inferred },
                suPath = candidate,
                reasonCode = "root_denied",
                uid = uid,
            )
        }
        // `generic` 表示脚本没输出管理器标记；若候选路径本身属于某个管理器，
        // 仍按该管理器的稳定显示名展示。
        val manager = parsed.manager.takeIf { it.isNotEmpty() && it != "generic" }
            ?: inferred.ifEmpty { "generic" }
        return RootProbeResult(
            checked = true,
            available = true,
            manager = manager,
            suPath = candidate,
            reasonCode = "",
            uid = uid,
        )
    }

    /** su 路径本身能唯一归属管理器时返回显示名；统一使用 KernelSU / Magisk / APatch。 */
    internal fun managerFromCandidate(candidate: String): String = when {
        candidate.startsWith("/data/adb/ksu/") -> "KernelSU"
        candidate == "/debug_ramdisk/su" -> "Magisk"
        candidate.startsWith("/data/adb/ap/") -> "APatch"
        else -> ""
    }

    internal data class ParsedProbe(val uid: Int?, val manager: String)

    /**
     * 解析探测脚本输出；管理器优先 KernelSU → Magisk → APatch → generic。
     * 没有 `probe-ended` 也可能成功（部分 su 实现会截断输出），因此不强制要求。
     */
    internal fun parseOutput(output: String): ParsedProbe {
        var uid: Int? = null
        var manager = ""
        var rank = 0
        for (line in output.lineSequence()) {
            val value = line.trim()
            when {
                value.startsWith("uid:") -> uid = value.removePrefix("uid:").trim().toIntOrNull()
                value == "manager:KernelSU" && rank < 3 -> {
                    manager = "KernelSU"
                    rank = 3
                }
                value == "manager:Magisk" && rank < 2 -> {
                    manager = "Magisk"
                    rank = 2
                }
                value == "manager:APatch" && rank < 1 -> {
                    manager = "APatch"
                    rank = 1
                }
            }
        }
        return ParsedProbe(uid, manager.ifEmpty { if (uid == 0) "generic" else "" })
    }
}
