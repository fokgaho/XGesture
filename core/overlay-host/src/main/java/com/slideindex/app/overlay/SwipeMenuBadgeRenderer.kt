package com.slideindex.app.overlay

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.jvm.JvmStatic
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 「双击菜单」角标：左上角空心圆圈。
 *
 * 位置与尺寸沿用原上划菜单角标（直径 max(9dp, 0.27×图标)，左上角避开右上角分身黄点），
 * 配色 #5423E7 圆环 + 外侧白色描边，圆心镂空不遮挡图标。
 */
object SwipeMenuBadgeRenderer {
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF5423E7.toInt()
        style = Paint.Style.STROKE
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
        val ringWidth = max(1.5f * density, radius * 0.42f)
        borderPaint.alpha = resolvedAlpha
        ringPaint.alpha = resolvedAlpha
        borderPaint.strokeWidth = ringWidth + 2f * density
        ringPaint.strokeWidth = ringWidth
        canvas.drawCircle(centerX, centerY, radius, borderPaint)
        canvas.drawCircle(centerX, centerY, radius, ringPaint)
    }
}
