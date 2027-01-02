package com.slideindex.app.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.jvm.JvmStatic
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 「双击菜单」角标：左上角圆形角标。
 *
 * 靛蓝圆底 #4F518C + 浅色细环 + 四个白色圆角方块（右上角一个旋转 45° 成菱形）。
 * 位置与尺寸沿用原上划菜单角标（直径 max(9dp, 0.27×图标)，左上角避开右上角分身黄点）。
 */
object SwipeMenuBadgeRenderer {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4F518C.toInt()
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE7E7ED.toInt()
        style = Paint.Style.STROKE
    }
    private val squarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
    }
    private val squareRect = RectF()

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
        fillPaint.alpha = resolvedAlpha
        squarePaint.alpha = resolvedAlpha
        ringPaint.alpha = (resolvedAlpha * 0.92f).roundToInt().coerceIn(0, 255)

        // 靛蓝圆底
        canvas.drawCircle(centerX, centerY, radius, fillPaint)

        // 浅色细环
        val ringWidth = max(0.9f * density, badgeDiameter * 0.045f)
        ringPaint.strokeWidth = ringWidth
        canvas.drawCircle(centerX, centerY, radius - ringWidth / 2f, ringPaint)

        // 2x2 白色圆角方块：右上角一个旋转 45°（菱形）
        val cell = badgeDiameter * 0.205f
        val gap = badgeDiameter * 0.095f
        val offset = cell / 2f + gap / 2f
        val corner = cell * 0.18f
        drawSquare(canvas, centerX - offset, centerY - offset, cell, corner, 0f)
        drawSquare(canvas, centerX + offset, centerY - offset, cell * 1.04f, corner, 45f)
        drawSquare(canvas, centerX - offset, centerY + offset, cell, corner, 0f)
        drawSquare(canvas, centerX + offset, centerY + offset, cell, corner, 0f)
    }

    private fun drawSquare(canvas: Canvas, cx: Float, cy: Float, side: Float, corner: Float, rotation: Float) {
        canvas.save()
        if (rotation != 0f) canvas.rotate(rotation, cx, cy)
        val half = side / 2f
        squareRect.set(cx - half, cy - half, cx + half, cy + half)
        canvas.drawRoundRect(squareRect, corner, corner, squarePaint)
        canvas.restore()
    }
}
