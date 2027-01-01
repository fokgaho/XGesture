package com.slideindex.app.overlay

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.jvm.JvmStatic
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 「上划菜单」角标：左上角小圆 + 向上箭头。
 *
 * 尺寸与 [MacroBadgeRenderer] 等角标一致（直径 max(9dp, 0.27×图标)，白描边），
 * 只把位置移到左上角以避开右上角的「分身黄点」，配色改用 #5423E7 紫底 + 白色上箭头。
 */
object SwipeMenuBadgeRenderer {
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5423E7.toInt() }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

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
        val badgeDiameter = max(9f * density, iconDiameter * 0.27f)
        val radius = badgeDiameter / 2f
        val centerX = iconCenterX - iconDiameter * 0.34f
        val centerY = iconCenterY - iconDiameter * 0.34f
        val resolvedAlpha = (255f * alpha).coerceIn(0f, 255f).roundToInt()
        borderPaint.alpha = resolvedAlpha
        backgroundPaint.alpha = resolvedAlpha
        arrowPaint.alpha = resolvedAlpha
        arrowPaint.strokeWidth = max(1.1f * density, radius * 0.24f)

        canvas.drawCircle(centerX, centerY, radius + 1.5f * density, borderPaint)
        canvas.drawCircle(centerX, centerY, radius, backgroundPaint)

        val tipY = centerY - radius * 0.44f
        val baseY = centerY + radius * 0.42f
        val headY = centerY - radius * 0.06f
        val headX = radius * 0.34f
        canvas.drawLine(centerX, baseY, centerX, tipY, arrowPaint)
        canvas.drawLine(centerX - headX, headY, centerX, tipY, arrowPaint)
        canvas.drawLine(centerX + headX, headY, centerX, tipY, arrowPaint)
    }
}
