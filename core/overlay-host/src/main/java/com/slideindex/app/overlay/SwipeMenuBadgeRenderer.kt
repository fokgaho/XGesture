package com.slideindex.app.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.jvm.JvmStatic
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 「双击菜单」角标：左上角圆角方形角标。
 *
 * 白色圆角方块底 + 三条蓝色圆头横杠（列表/菜单图案），矢量绘制，任意尺寸清晰。
 * 位置沿用原上划菜单角标（左上角避开右上角分身黄点），直径 max(11dp, 0.31×图标)。
 */
object SwipeMenuBadgeRenderer {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4D9FE8.toInt()
    }
    private val rect = RectF()

    @JvmStatic
    fun draw(
        canvas: Canvas,
        iconCenterX: Float,
        iconCenterY: Float,
        iconDiameter: Float,
        alpha: Float,
        density: Float,
    ) {
        if (alpha <= 0f || iconDiameter <= 1f) return
        val badgeSize = max(11f * density, iconDiameter * 0.31f)
        val half = badgeSize / 2f
        val centerX = iconCenterX - iconDiameter * 0.34f
        val centerY = iconCenterY - iconDiameter * 0.34f
        val resolvedAlpha = (255f * alpha).coerceIn(0f, 255f).roundToInt()
        bgPaint.alpha = resolvedAlpha
        barPaint.alpha = resolvedAlpha

        // 白色圆角方块底
        val left = centerX - half
        val top = centerY - half
        rect.set(left, top, left + badgeSize, top + badgeSize)
        val corner = badgeSize * 0.32f
        canvas.drawRoundRect(rect, corner, corner, bgPaint)

        // 三条蓝色圆头横杠：上两条等长，第三条短一些
        val barRadius = badgeSize * 0.044f
        val barLeft = left + badgeSize * 0.24f
        val longBarWidth = badgeSize * 0.51f
        val shortBarWidth = badgeSize * 0.32f
        val barCenters = floatArrayOf(
            top + badgeSize * 0.30f,
            top + badgeSize * 0.50f,
            top + badgeSize * 0.70f,
        )
        for (i in barCenters.indices) {
            val cy = barCenters[i]
            val w = if (i == 2) shortBarWidth else longBarWidth
            canvas.drawRoundRect(
                barLeft, cy - barRadius, barLeft + w, cy + barRadius,
                barRadius, barRadius, barPaint,
            )
        }
    }
}
