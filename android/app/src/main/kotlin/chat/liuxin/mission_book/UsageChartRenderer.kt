package chat.liuxin.mission_book

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

/** 一根柱子的几何；纯 Kotlin，可在 JVM 单测核对 level→高度的映射。 */
internal data class UsageChartBar(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val radius: Float,
) {
    val height: Float get() = bottom - top
}

/**
 * 24 小时柱状图的纯几何：把 0–10000 的 level 映射到可用高度，零值不画柱。
 * 宽度、间距、最小柱高都由调用方按密度换算，保证平板与手机比例一致。
 */
internal object UsageChartGeometry {
    const val COUNT = 24

    fun bars(
        levels: List<Int>,
        widthPx: Int,
        heightPx: Int,
        gapPx: Float,
        minBarPx: Float,
    ): List<UsageChartBar> {
        if (widthPx <= 0 || heightPx <= 0 || levels.isEmpty()) return emptyList()
        val values = levels.take(COUNT)
        val count = values.size
        val available = widthPx.toFloat() - gapPx * (count - 1)
        val slot = (available / count).coerceAtLeast(1f)
        val radius = min(slot / 2f, gapPx + 1f).coerceAtLeast(1f)
        return values.mapIndexed { index, level ->
            val barHeight = if (level <= 0) {
                0f
            } else {
                max(minBarPx, heightPx.toFloat() * level.coerceIn(0, 10000) / 10000f)
            }.coerceAtMost(heightPx.toFloat())
            val left = index * (slot + gapPx)
            UsageChartBar(
                left = left,
                top = heightPx - barHeight,
                right = left + slot,
                bottom = heightPx.toFloat(),
                radius = radius,
            )
        }
    }
}

/**
 * 用 Canvas 把 24 小时分布画成一张位图，交给 `RemoteViews.setImageViewBitmap`。
 *
 * 不再依赖 ClipDrawable 的 level（MIUI/HyperOS 实测只显示轨背景、不显示裁剪柱）。
 * 位图背景透明，柱子使用主题的 `spine` 色；全 0 数据返回 null，由调用方隐藏图表。
 */
internal object UsageChartRenderer {
    fun render(
        levels: List<Int>,
        screenLevels: List<Int>,
        widthPx: Int,
        heightPx: Int,
        density: Float,
        barColor: Int,
    ): Bitmap? {
        if (widthPx <= 0 || heightPx <= 0) return null
        if (levels.all { it <= 0 } && screenLevels.all { it <= 0 }) return null
        // 位图宽度被压缩时同步收窄间距，避免 24 根柱溢出画布。
        val gap = minOf(
            (2f * density).coerceAtLeast(1f),
            widthPx.toFloat() / (UsageChartGeometry.COUNT * 4f),
        ).coerceAtLeast(0.5f)
        val minBar = (2f * density).coerceAtLeast(1f)
        val bars = UsageChartGeometry.bars(levels, widthPx, heightPx, gap, minBar)
        val screenBars = UsageChartGeometry.bars(screenLevels, widthPx, heightPx, gap, minBar)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val screenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(
                    48,
                    Color.red(barColor),
                    Color.green(barColor),
                    Color.blue(barColor),
                )
                style = Paint.Style.FILL
            }
            for (bar in screenBars) {
                if (bar.height <= 0f) continue
                canvas.drawRoundRect(
                    RectF(bar.left, bar.top, bar.right, bar.bottom),
                    bar.radius,
                    bar.radius,
                    screenPaint,
                )
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = barColor
                style = Paint.Style.FILL
            }
            for (bar in bars) {
                if (bar.height <= 0f) continue
                canvas.drawRoundRect(
                    RectF(bar.left, bar.top, bar.right, bar.bottom),
                    bar.radius,
                    bar.radius,
                    paint,
                )
            }
            return bitmap
        } catch (error: Exception) {
            bitmap.recycle()
            throw error
        }
    }
}
