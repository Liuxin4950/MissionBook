package chat.liuxin.mission_book

/**
 * 系统界面/桌面/权限控制器/文件选择器不进入应用前台统计。
 *
 * Dart `excludedUsagePackages` 保持同一集合；分别在采集、系统聚合与历史 JSONL
 * 读取三处过滤，避免旧日志绕过新口径。
 */
internal object UsagePackages {
    val EXCLUDED: Set<String> = setOf(
        "com.android.systemui",
        "android",
        "com.android.intentresolver",
        "com.android.launcher3",
        "com.miui.home",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )

    fun isExcluded(packageName: String?): Boolean =
        packageName.isNullOrBlank() || packageName in EXCLUDED
}
