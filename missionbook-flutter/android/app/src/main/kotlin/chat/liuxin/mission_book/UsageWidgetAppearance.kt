package chat.liuxin.mission_book

import android.content.Context
import android.util.AtomicFile
import java.io.File

/**
 * 使用统计小组件外观 v1（设备级，一套值作用于所有使用统计组件）。
 *
 * 与今日任务外观刻意分开：内容选项不同（Top 应用数量、小时分布、亮屏合计、
 * 刷新频率），合并成一份契约会让两个编辑器的取值域互相牵制。默认值、取值域、
 * 持久化和最终回执仍由原生负责；Dart 只做同结构草稿。
 */
internal data class UsageWidgetAppearance(
    val version: Int = VERSION,
    val theme: String = THEME_SYSTEM,
    val topCount: Int = DEFAULT_TOP_COUNT,
    val showChart: Boolean = true,
    val showScreenOn: Boolean = true,
    val refreshMinutes: Int = DEFAULT_REFRESH_MINUTES,
    val radiusDp: Int = DEFAULT_RADIUS_DP,
) {
    init {
        require(version == VERSION) { "version 只支持 $VERSION，收到 $version" }
        require(theme in THEMES) { "theme 取值非法：$theme" }
        require(topCount in TOP_COUNT_RANGE) { "topCount 超出 $TOP_COUNT_RANGE：$topCount" }
        require(refreshMinutes in REFRESH_OPTIONS) {
            "refreshMinutes 只能取 $REFRESH_OPTIONS：$refreshMinutes"
        }
        require(radiusDp in RADIUS_OPTIONS) { "radiusDp 只能取 $RADIUS_OPTIONS：$radiusDp" }
    }

    fun toMap(): Map<String, Any> = linkedMapOf(
        "version" to version,
        "theme" to theme,
        "topCount" to topCount,
        "showChart" to showChart,
        "showScreenOn" to showScreenOn,
        "refreshMinutes" to refreshMinutes,
        "radiusDp" to radiusDp,
    )

    companion object {
        const val VERSION = 1

        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        val THEMES = linkedSetOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK)

        val TOP_COUNT_RANGE = 1..5
        val REFRESH_OPTIONS = linkedSetOf(15, 30, 60)
        val RADIUS_OPTIONS = linkedSetOf(8, 12, 16)

        const val DEFAULT_TOP_COUNT = 5
        const val DEFAULT_REFRESH_MINUTES = 30
        const val DEFAULT_RADIUS_DP = 16

        val defaults: UsageWidgetAppearance get() = UsageWidgetAppearance()

        /** 缺失键补默认；未知枚举、非整数、越界、版本不符整体拒绝。 */
        fun fromMap(values: Map<*, *>): UsageWidgetAppearance = UsageWidgetAppearance(
            version = requiredVersion(values),
            theme = stringValue(values, "theme", THEME_SYSTEM, THEMES),
            topCount = intValue(values, "topCount", DEFAULT_TOP_COUNT, TOP_COUNT_RANGE),
            showChart = boolValue(values, "showChart", true),
            showScreenOn = boolValue(values, "showScreenOn", true),
            refreshMinutes = intValue(
                values, "refreshMinutes", DEFAULT_REFRESH_MINUTES, REFRESH_OPTIONS,
            ),
            radiusDp = intValue(values, "radiusDp", DEFAULT_RADIUS_DP, RADIUS_OPTIONS),
        )

        private fun requiredVersion(values: Map<*, *>): Int {
            require(values.containsKey("version") && values["version"] != null) { "version 缺失" }
            return intValue(values, "version", VERSION, VERSION..VERSION)
        }

        private fun stringValue(
            values: Map<*, *>,
            key: String,
            default: String,
            allowed: Set<String>,
        ): String {
            val raw = values[key] ?: return default
            require(raw is String) { "$key 必须是字符串" }
            require(raw in allowed) { "$key 取值非法：$raw" }
            return raw
        }

        private fun intValue(values: Map<*, *>, key: String, default: Int, range: IntRange): Int {
            val raw = values[key] ?: return default
            require(raw is Number) { "$key 必须是整数" }
            val asDouble = raw.toDouble()
            require(asDouble.isFinite() && asDouble == Math.floor(asDouble)) { "$key 必须是整数" }
            val value = raw.toLong()
            require(value >= range.first && value <= range.last) { "$key 超出 $range：$value" }
            return value.toInt()
        }

        private fun intValue(values: Map<*, *>, key: String, default: Int, allowed: Set<Int>): Int {
            val raw = values[key] ?: return default
            require(raw is Number) { "$key 必须是整数" }
            val asDouble = raw.toDouble()
            require(asDouble.isFinite() && asDouble == Math.floor(asDouble)) { "$key 必须是整数" }
            val value = raw.toLong()
            require(allowed.contains(value.toInt())) { "$key 只能取 $allowed：$value" }
            return value.toInt()
        }

        private fun boolValue(values: Map<*, *>, key: String, default: Boolean): Boolean {
            val raw = values[key] ?: return default
            require(raw is Boolean) { "$key 必须是布尔值" }
            return raw
        }
    }
}

/** 使用统计外观的扁平 JSON 编解码；schema 由本应用独占写入。 */
internal object UsageWidgetAppearanceJson {
    fun encode(appearance: UsageWidgetAppearance): String = buildString {
        append('{')
        var first = true
        for ((key, value) in appearance.toMap()) {
            if (!first) append(',')
            first = false
            append('"').append(key).append("\":")
            when (value) {
                is String -> append('"').append(value.replace("\\", "\\\\").replace("\"", "\\\""))
                    .append('"')
                is Int -> append(value)
                is Boolean -> append(if (value) "true" else "false")
                else -> throw IllegalArgumentException("不支持的 JSON 值：$value")
            }
        }
        append('}')
    }

    fun decode(text: String): UsageWidgetAppearance =
        UsageWidgetAppearance.fromMap(FlatJson.parseObject(text))
}

/** 设备本地使用统计外观存储：唯一写入点；损坏时回退默认并重写。 */
internal object UsageWidgetAppearanceStore {
    private const val FILE_NAME = "usage-widget-appearance-v1.json"
    private const val MAX_BYTES = 64 * 1024
    private val lock = Any()
    private var cached: UsageWidgetAppearance? = null
    private var cachedStamp: String? = null

    fun read(context: Context): UsageWidgetAppearance {
        val file = file(context)
        val currentStamp = stamp(file)
        synchronized(lock) {
            cached?.let { if (cachedStamp == currentStamp) return it }
        }
        val bytes = runCatching { AtomicFile(file).readFully() }.getOrNull()
        val resolved = if (bytes == null) {
            UsageWidgetAppearance.defaults.also { defaults ->
                runCatching { write(file, UsageWidgetAppearanceJson.encode(defaults)) }
            }
        } else {
            val text = bytes.toString(Charsets.UTF_8)
            runCatching {
                require(bytes.size <= MAX_BYTES) { "使用统计外观文件过大" }
                UsageWidgetAppearanceJson.decode(text)
            }.getOrElse {
                // 更新版本写过的文件只读默认、不回写，避免把未知结构覆盖成旧格式。
                val future = runCatching {
                    val raw = FlatJson.parseObject(text)["version"] as? Number
                    (raw?.toLong() ?: 0L) > UsageWidgetAppearance.VERSION
                }.getOrDefault(false)
                UsageWidgetAppearance.defaults.also { defaults ->
                    if (!future) {
                        runCatching { write(file, UsageWidgetAppearanceJson.encode(defaults)) }
                    }
                }
            }
        }
        synchronized(lock) {
            cached = resolved
            cachedStamp = stamp(file)
        }
        return resolved
    }

    fun save(context: Context, values: Map<*, *>): UsageWidgetAppearance {
        val appearance = UsageWidgetAppearance.fromMap(values)
        val file = file(context)
        write(file, UsageWidgetAppearanceJson.encode(appearance))
        synchronized(lock) {
            cached = appearance
            cachedStamp = stamp(file)
        }
        return appearance
    }

    private fun file(context: Context) = File(context.noBackupFilesDir, FILE_NAME)

    private fun stamp(file: File): String = "${file.exists()}:${file.lastModified()}:${file.length()}"

    private fun write(file: File, text: String) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Exception) {
            atomic.failWrite(output)
            throw error
        }
    }
}
