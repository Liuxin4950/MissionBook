package chat.liuxin.mission_book

import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.PowerManager
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本机使用明细：每天一个 JSONL 文件，只含包名、标签和起止毫秒。
 * 原始日志位于 filesDir/usage，不进入数据库、完整备份或云同步。
 */
internal class UsageLogWriter(private val context: Context) {
    private val lock = Any()
    private val directory = File(context.filesDir, "usage")
    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val labels = HashMap<String, String>()
    private val prefs = context.getSharedPreferences("assistant_usage_local", Context.MODE_PRIVATE)
    private var appPackage: String? = null
    private var appLabel: String? = null
    private var appStart = 0L
    private var screenStart = 0L
    private var heartbeat = 0L
    private var lastWritten = 0L

    fun start() = synchronized(lock) {
        directory.mkdirs()
        pruneLocked(System.currentTimeMillis())
        recoverLocked()
    }

    /** 每次采样后更新当前段；不可用时关闭 app 与屏幕段。 */
    fun mark(packageName: String?, label: String?, now: Long) = synchronized(lock) {
        // 屏幕口径是“交互亮屏”，包含锁屏亮屏；应用段只在解锁后累计。
        if (!interactive()) {
            val hadOpen = appPackage != null || screenStart != 0L
            closeAppLocked(now)
            closeScreenLocked(now)
            heartbeat = now
            // 灭屏/锁屏后不必每 3.5s 重写 state；只在收起当前段或到达 30s 心跳时写。
            if (hadOpen || now - lastWritten >= 30_000L) {
                lastWritten = now
                writeStateLocked()
            }
            return
        }
        val screenBegan = screenStart == 0L
        if (screenBegan) screenStart = now
        val normalized = if (locked()) null else packageName?.takeIf {
            it.isNotBlank() && it != "com.android.systemui" && it != "android"
        }
        val changed = normalized != appPackage
        if (changed) {
            closeAppLocked(now)
            if (normalized != null) {
                appPackage = normalized
                appLabel = label?.trim()?.take(80)?.ifEmpty { null } ?: labelFor(normalized)
                appStart = now
            }
        }
        heartbeat = now
        if (changed || screenBegan || now - lastWritten >= 30_000L) {
            lastWritten = now
            writeStateLocked()
        }
    }

    fun heartbeat(now: Long) = synchronized(lock) {
        if (now - heartbeat < 30_000L) return
        heartbeat = now
        writeStateLocked()
    }

    fun close(now: Long) = synchronized(lock) {
        closeAppLocked(now)
        closeScreenLocked(now)
        heartbeat = now
        writeStateLocked()
    }

    fun clear() = synchronized(lock) {
        val now = System.currentTimeMillis()
        closeAppLocked(now)
        closeScreenLocked(now)
        appPackage = null
        appLabel = null
        screenStart = 0
        heartbeat = now
        directory.deleteRecursively()
        directory.mkdirs()
        writeStateLocked()
        // 清除后从当前时刻重新回填，避免把已清除的历史补回来；同步提交防止进程被杀丢标记。
        prefs.edit().putLong(CLEARED_AT, now).commit()
    }

    fun directoryPath(): String {
        directory.mkdirs()
        return directory.absolutePath
    }

    fun state(): Map<String, Any?> = synchronized(lock) {
        mapOf(
            "appPackage" to appPackage,
            "appLabel" to appLabel,
            "appStart" to appStart,
            "screenStart" to screenStart,
            "heartbeat" to heartbeat,
        )
    }

    /**
     * 每次服务启动补齐最近 10 天（系统事件通常保留约 10 天）；
     * 已有记录只补上次段落末尾之后的缺口，清除后从清除时刻开始，避免重复。
     */
    fun backfillRecent() {
        if (!AssistantUsageMonitorService.usageAllowed(context)) return
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return
        val end = System.currentTimeMillis()
        val cleared = prefs.getLong(CLEARED_AT, 0)
        val begin = maxOf(
            end - 10L * 24L * 60L * 60L * 1000L,
            cleared,
            latestEndLocked() ?: 0,
        )
        if (end - begin < 60_000L) return
        var cursor = begin
        var current: String? = null
        var start = 0L
        var screen: Long? = null
        val event = UsageEvents.Event()
        fun closeAt(at: Long) {
            val pkg = current ?: return
            if (at > start) appendSegment(pkg, labelFor(pkg), start, at)
            current = null
            start = 0
        }
        fun closeScreenAt(at: Long) {
            val began = screen ?: return
            if (at > began) appendScreen(began, at)
            screen = null
        }
        while (cursor < end) {
            val sliceEnd = minOf(end, cursor + 60L * 60L * 1000L)
            val events = manager.queryEvents(cursor, sliceEnd)
            if (events != null) {
                while (events.hasNextEvent() && events.getNextEvent(event)) {
                    when (event.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED -> {
                            if (event.packageName != current) {
                                closeAt(event.timeStamp)
                                current = event.packageName
                                start = event.timeStamp
                            }
                        }
                        UsageEvents.Event.ACTIVITY_PAUSED ->
                            if (event.packageName == current) closeAt(event.timeStamp)
                        UsageEvents.Event.SCREEN_INTERACTIVE ->
                            if (screen == null) screen = event.timeStamp
                        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                            closeAt(event.timeStamp)
                            closeScreenAt(event.timeStamp)
                        }
                        UsageEvents.Event.KEYGUARD_SHOWN -> closeAt(event.timeStamp)
                        UsageEvents.Event.DEVICE_SHUTDOWN -> {
                            closeAt(event.timeStamp)
                            closeScreenAt(event.timeStamp)
                        }
                        UsageEvents.Event.KEYGUARD_HIDDEN -> Unit
                    }
                }
            }
            cursor = sliceEnd
        }
        closeAt(end)
        closeScreenAt(end)
        prefs.edit().putLong("backfilled_at", end).apply()
    }

    private fun latestEndLocked(): Long? {
        val files = directory.listFiles()
            ?.filter { it.name.startsWith("segments-") }
            ?.sortedByDescending { it.name }
            ?: return null
        for (file in files) {
            val lines = runCatching { file.readLines() }.getOrNull() ?: continue
            for (line in lines.asReversed()) {
                val value = runCatching { JSONObject(line) }.getOrNull() ?: continue
                val end = value.optLong("end", 0)
                if (end > 0) return end
            }
        }
        return null
    }

    private fun recoverLocked() {
        val file = File(directory, "state.json")
        if (!file.exists()) return
        val value = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        val end = value.optLong("heartbeat", 0).takeIf { it > 0 } ?: file.lastModified()
        val pkg = value.optString("appPackage")
        val label = value.optString("appLabel")
        val start = value.optLong("appStart", 0)
        if (pkg.isNotEmpty() && start in 1 until end) appendSegment(pkg, label.ifEmpty { labelFor(pkg) }, start, end)
        val screen = value.optLong("screenStart", 0)
        if (screen in 1 until end) appendScreen(screen, end)
        appPackage = null
        appLabel = null
        appStart = 0
        screenStart = 0
        heartbeat = end
        writeStateLocked()
    }

    private fun closeAppLocked(end: Long) {
        val pkg = appPackage ?: return
        if (appStart > 0 && end > appStart) appendSegment(pkg, appLabel ?: labelFor(pkg), appStart, end)
        appPackage = null
        appLabel = null
        appStart = 0
    }

    private fun closeScreenLocked(end: Long) {
        if (screenStart > 0 && end > screenStart) appendScreen(screenStart, end)
        screenStart = 0
    }

    private fun appendSegment(pkg: String, label: String, start: Long, end: Long) {
        if (end <= start || pkg == "com.android.systemui" || pkg == "android") return
        appendLocked(
            JSONObject()
                .put("v", 1)
                .put("kind", "app")
                .put("pkg", pkg)
                .put("label", label.take(80))
                .put("start", start)
                .put("end", end),
            start,
        )
    }

    private fun appendScreen(start: Long, end: Long) {
        if (end <= start) return
        appendLocked(
            JSONObject().put("v", 1).put("kind", "screen").put("start", start).put("end", end),
            start,
        )
    }

    private fun appendLocked(line: JSONObject, start: Long) {
        directory.mkdirs()
        val name = "segments-${dayFormat.format(Date(start))}.jsonl"
        runCatching {
            File(directory, name).appendText(line.toString() + "\n")
        }
    }

    private fun writeStateLocked() {
        directory.mkdirs()
        val value = JSONObject()
            .put("v", 1)
            .put("appPackage", appPackage ?: "")
            .put("appLabel", appLabel ?: "")
            .put("appStart", appStart)
            .put("screenStart", screenStart)
            .put("heartbeat", heartbeat)
            .put("selfPackage", context.packageName)
        runCatching {
            val target = File(directory, "state.json")
            val temporary = File(directory, "state.json.tmp")
            temporary.writeText(value.toString())
            // POSIX rename 原子替换已有文件；先 delete 会出现“无 state”的窗口。
            temporary.renameTo(target)
        }
    }

    private fun pruneLocked(now: Long) {
        val limit = now - 90L * 24L * 60L * 60L * 1000L
        val pattern = Regex("""segments-(\d{4}-\d{2}-\d{2})\.jsonl""")
        directory.listFiles()?.forEach { file ->
            val match = pattern.matchEntire(file.name) ?: return@forEach
            val date = runCatching { dayFormat.parse(match.groupValues[1]) }.getOrNull() ?: return@forEach
            if (date.time < limit) runCatching { file.delete() }
        }
    }

    private fun labelFor(pkg: String): String {
        labels[pkg]?.let { return it }
        val value = runCatching {
            context.packageManager.getApplicationInfo(pkg, 0)
                .loadLabel(context.packageManager).toString().trim().take(80)
        }.getOrNull()?.ifEmpty { null } ?: pkg
        labels[pkg] = value
        return value
    }

    private fun interactive() =
        context.getSystemService(PowerManager::class.java).isInteractive

    // isDeviceLocked 在滑动锁屏/可信设备返回 false；锁屏显示判断必须用 isKeyguardLocked。
    private fun locked() =
        context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    companion object {
        private const val CLEARED_AT = "cleared_at"
    }
}
