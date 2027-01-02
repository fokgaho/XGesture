package com.slideindex.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.animation.DecelerateInterpolator
import com.slideindex.app.R
import com.slideindex.app.overlay.layout.TaskSwitcherPanelLayout
import com.slideindex.app.overlay.layout.TaskSwitcherRowEntry
import com.slideindex.app.overlay.layout.TaskSwitcherRowLayout
import com.slideindex.app.privilege.PrivilegeUiStrings
import com.slideindex.app.util.AppLocaleApplier
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 嵌入快速启动器的「后台应用」循环扇形卡片：
 * - 焦点卡偏右（右侧留出一条探出位），左侧依次叠两张逐级缩小的小卡，右侧边缘露出下一张的一条；
 * - 整体无限循环滑动（无首尾尽头），跟手线性停靠、带惯性；松手最近的整数卡为当前焦点；
 * - 右侧卡片永远盖住左侧卡片；上划关闭、下划锁定（回原位不锁定）、长按菜单、点任意卡直接切 App；
 * - 完整在面板内的卡片用系统实时磨砂，贴边被裁的卡片用同色系调透玻璃（可被 clipRect 直边裁切）。
 */
internal class TaskSwitcherStackView(
    private val ctrl: TaskSwitcherOverlayController,
) {
    private val host get() = ctrl.host

    /** 无界连续焦点位置（整数=焦点卡；可无限增减实现循环）。 */
    var progress: Float = 0f

    private val renderer = StackRenderer()
    private val touch = StackTouch()
    private var progressAnimator: ValueAnimator? = null
    private var dismissAllActive = false

    private val margin: Float get() = host.dp(8f)
    private val closeAllMeasurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = host.sp(13f) }
    private var closeAllTextCached: String? = null
    private var closeAllTextWidth: Float = 0f
    private var closeAllTextHeight: Float = 0f

    private fun closeAllTextSize(text: String): Pair<Float, Float> {
        if (closeAllTextCached != text) {
            closeAllTextCached = text
            closeAllTextWidth = closeAllMeasurePaint.measureText(text)
            closeAllTextHeight = closeAllMeasurePaint.descent() - closeAllMeasurePaint.ascent()
        }
        return closeAllTextWidth to closeAllTextHeight
    }

    private fun cardWidthFor(listWidth: Float): Float =
        (listWidth * 0.58f - margin).coerceAtLeast(host.dp(64f))

    private fun cardStep(): Float {
        val panel = ctrl.embeddedPanelRect ?: return host.dp(72f)
        return cardWidthFor(panel.width()) * 0.46f
    }

    private val itemCount: Int get() = ctrl.recentApps.size.coerceAtLeast(1)

    /** 焦点卡下标（循环取模）。 */
    val focusIndex: Int
        get() {
            val n = itemCount
            return ((progress.roundToInt() % n) + n) % n
        }

    /** 卡片相对当前焦点的循环偏移，范围 [-1, n-1)：0=焦点，-1=右探出，1=左1，2=左2。 */
    private fun cyclicOffset(index: Int): Float {
        val n = itemCount
        val raw = index.toFloat() - progress
        return ((((raw + 1f) % n) + n) % n) - 1f
    }

    /** [left, scale] 四个槽位，按 offset 连续插值。 */
    private fun slotGeometry(panel: RectF, topInset: Float): SlotGeometry {
        val listTop = panel.top + topInset
        val listBottom = panel.bottom - host.dp(34f)
        val listRect = RectF(panel.left, listTop, panel.right, listBottom)
        val cardWidth = cardWidthFor(listRect.width())
        val cardHeight = minOf(cardWidth * 1.72f, listRect.height() - host.dp(24f)).coerceAtLeast(host.dp(80f))
        val rightInset = host.dp(32f)
        val focusLeft = listRect.right - rightInset - cardWidth
        val peekVisible = host.dp(32f)
        val peekLeft = (focusLeft + cardWidth) - host.dp(20f) // 被焦点卡盖住左段，右段露出 peekVisible
        val left1Left = focusLeft - cardWidth * 0.46f
        val left2Left = focusLeft - cardWidth * 0.85f
        return SlotGeometry(
            listRect = listRect,
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            baseCy = listRect.centerY(),
            peekLeft = peekLeft,
            focusLeft = focusLeft,
            left1Left = left1Left,
            left2Left = left2Left,
            corner = cardWidth * 0.10f,
            closeAllRect = RectF(panel.left, panel.bottom - host.dp(34f), panel.right, panel.bottom),
        )
    }

    private data class SlotGeometry(
        val listRect: RectF,
        val cardWidth: Float,
        val cardHeight: Float,
        val baseCy: Float,
        val peekLeft: Float,
        val focusLeft: Float,
        val left1Left: Float,
        val left2Left: Float,
        val corner: Float,
        val closeAllRect: RectF,
    )

    private data class CardPose(val left: Float, val scale: Float, val alpha: Float, val dy: Float)

    /** 层级透明度：焦点 1.0；滑向右边缘（r 0→-1）时随第二张前进线性递减到 0；往左侧下层渐隐（左1 0.55、左2 0.35）。 */
    private fun alphaFor(r: Float): Float = when {
        // 右探出卡保持不透明，由焦点卡直接盖住，不再消失。
        r < 0f -> 1f
        r < 1f -> 1f + (0.55f - 1f) * r.coerceIn(0f, 1f)
        r < 2f -> 0.55f + (0.35f - 0.55f) * (r - 1f).coerceIn(0f, 1f)
        // 循环绕回到探出位等待的卡（r∈(n-2, n-1)）保持不透明，避免划动时右侧卡片消失。
        r > itemCount - 2f -> 1f
        else -> 0.35f * ((2.55f - r) / 0.55f).coerceIn(0f, 1f)
    }

    private fun poseFor(r: Float, g: SlotGeometry): CardPose {
        val peek = CardPose(g.peekLeft, 0.90f, 1f, 0f)
        val focus = CardPose(g.focusLeft, 1f, 1f, 0f)
        val left1 = CardPose(g.left1Left, 0.90f, 0.55f, 0f)
        val left2 = CardPose(g.left2Left, 0.80f, 0.35f, 0f)
        return when {
            r < 0f -> {
                val t = (r + 1f).coerceIn(0f, 1f)
                CardPose(
                    peek.left + (focus.left - peek.left) * t,
                    peek.scale + (focus.scale - peek.scale) * t,
                    peek.alpha + (focus.alpha - peek.alpha) * t,
                    peek.dy + (focus.dy - peek.dy) * t,
                )
            }
            r < 1f -> {
                val t = r.coerceIn(0f, 1f)
                CardPose(
                    focus.left + (left1.left - focus.left) * t,
                    focus.scale + (left1.scale - focus.scale) * t,
                    focus.alpha + (left1.alpha - focus.alpha) * t,
                    focus.dy + (left1.dy - focus.dy) * t,
                )
            }
            r < 2f -> {
                val t = (r - 1f).coerceIn(0f, 1f)
                CardPose(
                    left1.left + (left2.left - left1.left) * t,
                    left1.scale + (left2.scale - left1.scale) * t,
                    left1.alpha + (left2.alpha - left1.alpha) * t,
                    left1.dy + (left2.dy - left1.dy) * t,
                )
            }
            else -> {
                if (r > itemCount - 2f) {
                    // 循环绕回、在探出位等待的卡：停在右探出位保持可见，由焦点卡盖住。
                    peek
                } else {
                    // 更深的卡片淡出隐藏，等待循环绕回右探出位。
                    val fade = ((2.55f - r) / 0.55f).coerceIn(0f, 1f)
                    CardPose(left2.left, left2.scale, left2.alpha * fade, left2.dy)
                }
            }
        }
    }

    fun layout(panel: RectF, topInset: Float): TaskSwitcherPanelLayout {
        val entries = ctrl.recentApps
        val g = slotGeometry(panel, topInset)
        val rows = entries.mapIndexed { index, entry ->
            val pose = poseFor(cyclicOffset(index), g)
            val w = g.cardWidth * pose.scale
            val h = g.cardHeight * pose.scale
            val rect = RectF(pose.left, g.baseCy - h / 2f + pose.dy, pose.left + w, g.baseCy + h / 2f + pose.dy)
            TaskSwitcherRowLayout(
                entry = TaskSwitcherRowEntry(entry.app.packageName, entry.taskId),
                rowRect = rect,
                closeRect = RectF(),
                freeWindowRect = RectF(),
            )
        }
        val closeText = AppLocaleApplier.wrapOverlayContext(host.context)
            .getString(R.string.task_switcher_close_all)
        val (tw, th) = closeAllTextSize(closeText)
        val closeCx = g.listRect.centerX()
        val closeCy = g.closeAllRect.centerY()
        val pad = host.dp(4f)
        val closeRect = RectF(closeCx - tw / 2f - pad, closeCy - th / 2f - pad,
            closeCx + tw / 2f + pad, closeCy + th / 2f + pad)
        return TaskSwitcherPanelLayout(
            panelRect = panel,
            listRect = g.listRect,
            rows = rows,
            closeAllRect = closeRect,
            scrollOffset = progress,
            maxScrollOffset = 0f,
            listScrollPeekHeight = 0f,
        )
    }

    /** 焦点切换动画（点卡/松手惯性外使用）。 */
    fun animateProgressTo(target: Float, animated: Boolean = true) {
        progressAnimator?.cancel()
        progressAnimator = null
        if (!animated || abs(target - progress) < 0.01f) {
            progress = target
            host.invalidate()
            return
        }
        val from = progress
        val a = ValueAnimator.ofFloat(from, target)
        a.duration = (200f + 70f * abs(target - from)).toLong().coerceIn(200L, 360L)
        a.interpolator = DecelerateInterpolator(1.4f)
        a.addUpdateListener { anim ->
            progress = anim.animatedValue as Float
            host.invalidate()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                progress = target
                progressAnimator = null
                host.invalidate()
            }
        })
        progressAnimator = a
        a.start()
    }

    /** 横划惯性：无界继续滑行并减速停下（不吸附，可循环）。 */
    fun flingProgress(velocityX: Float) {
        val step = cardStep().coerceAtLeast(1f)
        val delta = (velocityX / step * 0.16f).coerceIn(-4f, 4f)
        if (abs(delta) < 0.02f) return
        animateProgressTo(progress + delta, animated = true)
    }

    /** 「全部关闭」动画：从最前的可关闭卡片开始，一张张上划飞出消失，剩余卡片聚拢。 */
    fun startDismissAll() {
        if (dismissAllActive) return
        dismissAllActive = true
        dismissAllNext()
    }

    private fun dismissAllNext() {
        val entries = ctrl.recentApps
        if (entries.isEmpty()) {
            dismissAllActive = false
            return
        }
        var target = -1
        var best = Float.MAX_VALUE
        entries.forEachIndexed { index, entry ->
            if (entry.isLocked) return@forEachIndexed
            val dist = abs(cyclicOffset(index))
            if (dist < best) {
                best = dist
                target = index
            }
        }
        if (target < 0) {
            dismissAllActive = false
            return
        }
        val g = slotGeometry(ctrl.embeddedPanelRect ?: return, ctrl.embeddedStackTopInset)
        val pose = poseFor(cyclicOffset(target), g)
        val cardH = g.cardHeight * pose.scale
        renderer.startVerticalAnimation(target, 0f, -cardH - host.dp(24f), dismiss = true) {
            if (cyclicOffset(target) < -0.001f) progress -= 1f
            ctrl.touchHandler.performStackClose(target)
            dismissAllNext()
        }
    }

    fun draw(canvas: Canvas, panel: RectF, topInset: Float) {
        val layout = layout(panel, topInset)
        ctrl.taskSwitcherLayout = layout
        renderer.draw(canvas, layout)
    }

    fun handleTouch(event: MotionEvent, localX: Float, localY: Float, panel: RectF, topInset: Float): Boolean =
        touch.handle(event, localX, localY, panel, topInset)

    fun cancel() {
        progressAnimator?.cancel()
        progressAnimator = null
        touch.reset()
        renderer.cancelAnimations()
        renderer.cancelMarquee()
        renderer.clearGlass()
        dismissAllActive = false
        progress = 0f
    }

    private inner class StackRenderer {
        private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val cardGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val cardClipPath = Path()
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = host.sp(14f) }
        private val closeAllPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = host.sp(13f)
            textAlign = Paint.Align.CENTER
        }
        private val lockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = host.dp(1.5f)
        }
        private val cardRect = RectF()
        private val shadowRect = RectF()
        private val labelRect = RectF()
        private val iconRect = RectF()
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        // 完整在面板内的卡片用真磨砂；一张 blur drawable 只有一个矩形，按槽位各备一张。

        private var marqueeRunnable: Runnable? = null
        private var marqueeStartMs = 0L
        private var marqueeActive = false

        var animIndex: Int = -1
        var animOffsetY: Float = 0f
        var animAlpha: Float = 1f
        private var animator: ValueAnimator? = null

        fun cancelAnimations() {
            animator?.cancel()
            animator = null
            animIndex = -1
            animOffsetY = 0f
            animAlpha = 1f
        }

        fun startVerticalAnimation(index: Int, fromY: Float, toY: Float, dismiss: Boolean, onEnd: () -> Unit) {
            animator?.cancel()
            animIndex = index
            animOffsetY = fromY
            animAlpha = 1f
            val a = ValueAnimator.ofFloat(fromY, toY)
            a.duration = if (dismiss) 220L else 320L
            a.interpolator = if (dismiss) DecelerateInterpolator() else DecelerateInterpolator(1.6f)
            a.addUpdateListener { anim ->
                animOffsetY = anim.animatedValue as Float
                if (dismiss) {
                    val p = ((animOffsetY - fromY) / (toY - fromY).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    animAlpha = 1f - p * 0.75f
                }
                host.invalidate()
            }
            a.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    animIndex = -1
                    animOffsetY = 0f
                    animAlpha = 1f
                    onEnd()
                    host.invalidate()
                }
            })
            animator = a
            a.start()
        }

        fun isAnimating(): Boolean = animator?.isRunning == true

        /** 卡片纯色 tint：不透明纯色底，不做玻璃调透，避免边缘卡片丢失材质。 */
        private fun cardTint(spec: OverlayMaterialSpec, isDark: Boolean): Int {
            val base = spec.tintColor(isDark)
            return (base and 0x00FFFFFF) or (0xFF shl 24)
        }

        fun draw(canvas: Canvas, layout: TaskSwitcherPanelLayout) {
            val theme = OverlayPanelTheme.colors(host.context)
            val entries = ctrl.recentApps
            val ctx = AppLocaleApplier.wrapOverlayContext(host.context)
            if (entries.isEmpty()) {
                val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = theme.textMuted
                    textSize = host.sp(13f)
                    textAlign = Paint.Align.CENTER
                }
                val hint = if (!ctrl.taskSwitcherPrivilegedAccess) {
                    ctx.getString(PrivilegeUiStrings.taskSwitcherAccessRequiredRes())
                } else {
                    ctx.getString(R.string.task_switcher_empty)
                }
                canvas.drawText(
                    hint,
                    layout.listRect.centerX(),
                    layout.listRect.centerY() - (hintPaint.descent() + hintPaint.ascent()) / 2f,
                    hintPaint,
                )
            }

            val materialSpec = OverlayMaterialSpec.fromContext(host.context)
            val isDarkTheme = OverlayPanelTheme.isDarkTheme(host.context)
            val tint = cardTint(materialSpec, isDarkTheme)
            var overflow = false
            // 右侧焦点卡最后画置顶；离焦点越远越先画。
            val drawOrder = entries.indices.sortedByDescending { abs(cyclicOffset(it)) }

            canvas.save()
            // 左右各内缩 2dp 裁切卡片：卡片仍超出即裁，但不会盖住面板边缘的「高级光影微调」（内描边+高光）。
            val edgeInset = host.dp(2f)
            canvas.clipRect(
                layout.listRect.left + edgeInset,
                layout.listRect.top,
                layout.listRect.right - edgeInset,
                layout.listRect.bottom,
            )
            for (index in drawOrder) {
                val row = layout.rows.getOrNull(index) ?: continue
                val entry = entries.getOrNull(index) ?: continue
                val base = row.rowRect
                if (base.width() <= 0f || !RectF.intersects(layout.listRect, base)) continue
                val r = cyclicOffset(index)
                val poseAlpha = alphaFor(r)
                val alphaScale = poseAlpha * when {
                    animIndex == index -> animAlpha
                    touch.activeVerticalIndex == index && touch.verticalOffsetY < 0f ->
                        (1f - abs(touch.verticalOffsetY) / base.height().coerceAtLeast(1f) * 0.6f).coerceIn(0.3f, 1f)
                    else -> 1f
                }
                val totalAlpha = (255f * alphaScale).roundToInt().coerceIn(0, 255)
                if (totalAlpha <= 0) continue
                val yOffset = when {
                    animIndex == index -> animOffsetY
                    touch.activeVerticalIndex == index -> touch.verticalOffsetY
                    else -> 0f
                }
                cardRect.set(base)
                cardRect.offset(0f, yOffset)
                val cardCorner = cardRect.width() * 0.10f

                // 前卡在左下方的后卡上投下阴影。
                drawCardShadow(canvas, cardRect, cardCorner, theme.panelShadow, totalAlpha)

                // 纯色卡片：底色强制全不透明，无玻璃无透明。
                cardBgPaint.color = tint
                cardBgPaint.alpha = 255
                canvas.drawRoundRect(cardRect, cardCorner, cardCorner, cardBgPaint)

                // 光感：模拟日历组件的光反射——上下边缘有亮线、左右边缘几乎不发光。
                // 1) 竖向渐变描边：顶部最亮、底部次亮、中段（左右直边）淡到近乎透明。
                borderPaint.strokeWidth = host.dp(1f)
                borderPaint.shader = LinearGradient(
                    0f, cardRect.top, 0f, cardRect.bottom,
                    intArrayOf(
                        Color.argb(56, 255, 255, 255),
                        Color.argb(16, 255, 255, 255),
                        Color.argb(16, 255, 255, 255),
                        Color.argb(48, 255, 255, 255),
                    ),
                    floatArrayOf(0f, 0.16f, 0.84f, 1f),
                    Shader.TileMode.CLAMP,
                )
                borderPaint.alpha = totalAlpha
                canvas.drawRoundRect(cardRect, cardCorner, cardCorner, borderPaint)
                borderPaint.shader = null

                // 2) 顶部 / 底部微弱内发光（竖向渐变，只作用于上下边缘，裁在圆角内）。
                val glowSave = canvas.save()
                cardClipPath.reset()
                cardClipPath.addRoundRect(cardRect, cardCorner, cardCorner, Path.Direction.CW)
                canvas.clipPath(cardClipPath)
                cardGlowPaint.alpha = totalAlpha
                val topGlowH = cardRect.height() * 0.12f
                cardGlowPaint.shader = LinearGradient(
                    0f, cardRect.top, 0f, cardRect.top + topGlowH,
                    Color.argb(18, 255, 255, 255), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(cardRect.left, cardRect.top, cardRect.right, cardRect.top + topGlowH, cardGlowPaint)
                val bottomGlowH = cardRect.height() * 0.08f
                cardGlowPaint.shader = LinearGradient(
                    0f, cardRect.bottom - bottomGlowH, 0f, cardRect.bottom,
                    Color.TRANSPARENT, Color.argb(12, 255, 255, 255),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(cardRect.left, cardRect.bottom - bottomGlowH, cardRect.right, cardRect.bottom, cardGlowPaint)
                cardGlowPaint.shader = null
                canvas.restoreToCount(glowSave)

                if (index == touch.highlightIndex && animIndex < 0) {
                    highlightPaint.color = theme.rowHighlight
                    canvas.drawRoundRect(cardRect, cardCorner, cardCorner, highlightPaint)
                }

                val bitmap = runCatching { host.iconFor(entry.app) }.getOrNull()
                val showLabel = cardRect.height() >= host.dp(170f)
                val iconSize = minOf(host.dp(68f), cardRect.width() * 0.40f).coerceAtLeast(host.dp(26f))
                val iconCenterFactor = if (showLabel) 0.44f else 0.5f
                iconRect.set(
                    cardRect.centerX() - iconSize / 2f,
                    cardRect.top + cardRect.height() * iconCenterFactor - iconSize / 2f,
                    cardRect.centerX() + iconSize / 2f,
                    cardRect.top + cardRect.height() * iconCenterFactor + iconSize / 2f,
                )
                if (bitmap != null && !bitmap.isRecycled) {
                    IconMaskDraw.draw(canvas, bitmap, iconRect, host.settings().globalIconShape, iconPaint)
                }

                if (showLabel) {
                    val label = entry.app.label.orEmpty()
                    val maxLabelW = cardRect.width() - host.dp(18f)
                    val labelCenterY = cardRect.top + cardRect.height() * 0.62f
                    labelRect.set(
                        cardRect.centerX() - maxLabelW / 2f,
                        labelCenterY - host.sp(9f),
                        cardRect.centerX() + maxLabelW / 2f,
                        labelCenterY + host.sp(9f),
                    )
                    labelPaint.color = theme.textPrimary
                    labelPaint.alpha = totalAlpha
                    labelPaint.textAlign = Paint.Align.LEFT
                    val baseline = labelCenterY - (labelPaint.descent() + labelPaint.ascent()) / 2f
                    val textWidth = labelPaint.measureText(label)
                    if (textWidth <= maxLabelW) {
                        labelPaint.textAlign = Paint.Align.CENTER
                        canvas.drawText(label, cardRect.centerX(), baseline, labelPaint)
                    } else {
                        overflow = true
                        val travel = (textWidth - maxLabelW).coerceAtLeast(1f)
                        val oneWay = maxOf(travel.toLong() * 40L, 1600L)
                        val cycle = 2L * oneWay
                        val phase = ((SystemClock.uptimeMillis() - marqueeStartMs - 1600L).coerceAtLeast(0L) % cycle)
                        val f = phase / oneWay.toFloat()
                        val prog = if (f <= 1f) f else 2f - f
                        canvas.save()
                        canvas.clipRect(labelRect)
                        canvas.drawText(label, labelRect.left - travel * prog, baseline, labelPaint)
                        canvas.restore()
                    }
                }

                if (entry.isLocked) {
                    drawLockBadge(canvas, cardRect, theme, totalAlpha)
                }
            }
            canvas.restore()

            if (touch.closeAllHighlight) {
                highlightPaint.color = theme.rowHighlight
                canvas.drawRoundRect(layout.closeAllRect, host.dp(6f), host.dp(6f), highlightPaint)
            }
            closeAllPaint.color = theme.textMuted
            canvas.drawText(
                ctx.getString(R.string.task_switcher_close_all),
                layout.closeAllRect.centerX(),
                layout.closeAllRect.centerY() - (closeAllPaint.descent() + closeAllPaint.ascent()) / 2f,
                closeAllPaint,
            )

            if (ctrl.taskSwitcherContextMenu != null) {
                ctrl.renderer.drawContextMenu(
                    canvas,
                    TaskSwitcherRenderState(
                        loading = false,
                        privilegedAccess = ctrl.taskSwitcherPrivilegedAccess,
                        recentEntries = ctrl.recentApps,
                        rowHighlight = touch.highlightIndex,
                        closeHighlight = -1,
                        freeWindowHighlight = -1,
                        closeAllHighlight = touch.closeAllHighlight,
                        overscrollOffset = 0f,
                        overscrollEnabled = false,
                        contextMenuActive = true,
                        contextMenu = ctrl.taskSwitcherContextMenu,
                        menuHighlight = ctrl.taskSwitcherMenuHighlight,
                        menuEnterProgress = ctrl.taskSwitcherMenuEnterProgress,
                    ),
                )
            }
            syncMarquee(overflow)
        }

        private fun drawCardShadow(canvas: Canvas, rect: RectF, corner: Float, shadowColor: Int, alpha: Int) {
            val baseAlpha = (((shadowColor ushr 24) and 0xFF) / 255f).coerceAtLeast(0.24f)
            if (alpha <= 0) return
            val layers = 6
            val maxSpread = host.dp(14f)
            val maxDy = host.dp(3f)
            shadowPaint.color = shadowColor
            for (i in layers downTo 1) {
                val f = i / layers.toFloat()
                val spread = maxSpread * f
                val dy = maxDy * f
                shadowRect.set(
                    rect.left - spread,
                    rect.top - spread * 0.55f + dy,
                    rect.right + spread,
                    rect.bottom + spread * 0.85f + dy,
                )
                val layerAlpha = baseAlpha * (0.08f + 0.12f * (1f - f)) * (alpha / 255f)
                shadowPaint.alpha = (layerAlpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawRoundRect(shadowRect, corner + spread * 0.85f, corner + spread * 0.85f, shadowPaint)
            }
        }

        private fun drawLockBadge(canvas: Canvas, rect: RectF, theme: OverlayPanelTheme.Colors, alpha: Int) {
            val d = host.dp(22f) * (rect.width() / host.dp(132f)).coerceIn(0.75f, 1f)
            val cx = rect.left + host.dp(8f) + d / 2f
            val cy = rect.top + host.dp(8f) + d / 2f
            // 透明底：不画圆底，仅白色锁形图标，带轻微投影保证浅色背景可读。
            lockPaint.color = Color.WHITE
            lockPaint.alpha = alpha
            lockPaint.setShadowLayer(host.dp(1.5f), 0f, host.dp(0.5f), Color.argb(140, 0, 0, 0))
            lockPaint.alpha = alpha
            val k = d / host.dp(22f)
            val bw = host.dp(7f) * k
            val bh = host.dp(5.5f) * k
            val bodyTop = cy - host.dp(0.5f) * k
            canvas.drawRoundRect(cx - bw, bodyTop, cx + bw, bodyTop + bh, host.dp(1.2f), host.dp(1.2f), lockPaint)
            canvas.drawArc(
                cx - bw * 0.65f, cy - host.dp(6.5f) * k,
                cx + bw * 0.65f, bodyTop + host.dp(2f) * k,
                180f, 180f, false, lockPaint,
            )
        }

        private fun syncMarquee(overflow: Boolean) {
            if (!overflow) {
                cancelMarquee()
                return
            }
            if (!marqueeActive) {
                marqueeActive = true
                marqueeStartMs = SystemClock.uptimeMillis()
            }
            if (marqueeRunnable != null) return
            val runnable = Runnable {
                marqueeRunnable = null
                if (!ctrl.embeddedActive()) {
                    marqueeActive = false
                    return@Runnable
                }
                host.invalidate()
            }
            marqueeRunnable = runnable
            host.postDelayed(runnable, 50L)
        }

        fun cancelMarquee() {
            marqueeRunnable?.let { host.removeCallbacks(it) }
            marqueeRunnable = null
            marqueeActive = false
        }

        fun clearGlass() {
        }
    }

    private inner class StackTouch {
        var highlightIndex: Int = -1
        var closeAllHighlight: Boolean = false
        var activeVerticalIndex: Int = -1
        var verticalOffsetY: Float = 0f
        private var targetIndex: Int = -1
        private var downX: Float = 0f
        private var downY: Float = 0f
        private var downProgress: Float = 0f
        private var axis: Int = 0
        private var longPressFired: Boolean = false
        private var longPressRunnable: Runnable? = null
        private var velocityTracker: VelocityTracker? = null

        fun handle(event: MotionEvent, localX: Float, localY: Float, panel: RectF, topInset: Float): Boolean {
            val layout = layout(panel, topInset)
            ctrl.taskSwitcherLayout = layout
            val adjustX = host.panelEnterAdjustedX(localX, panel)
            val action = event.actionMasked

            if (ctrl.taskSwitcherContextMenu != null) {
                val consumed = ctrl.touchHandler.performStackMenuTouch(event, localX, localY)
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (ctrl.taskSwitcherContextMenu == null) reset()
                }
                return consumed
            }
            if (renderer.isAnimating()) return true

            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    progressAnimator?.cancel()
                    progressAnimator = null
                    if (layout.closeAllRect.contains(adjustX, localY)) {
                        closeAllHighlight = true
                        targetIndex = -1
                        highlightIndex = -1
                        return true
                    }
                    closeAllHighlight = false
                    targetIndex = pickCard(layout, adjustX, localY)
                    highlightIndex = targetIndex
                    downX = adjustX
                    downY = localY
                    downProgress = progress
                    axis = 0
                    longPressFired = false
                    activeVerticalIndex = -1
                    verticalOffsetY = 0f
                    ctrl.lastTaskSwitcherTouchX = localX
                    ctrl.lastTaskSwitcherTouchY = localY
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                    if (targetIndex >= 0) scheduleLongPress()
                    host.invalidate()
                    return targetIndex >= 0
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dx = adjustX - downX
                    val dy = localY - downY
                    if (axis == 0) {
                        val slop = host.dp(8f)
                        if (dx * dx + dy * dy > slop * slop) cancelLongPress()
                        val lock = host.dp(18f)
                        if (abs(dx) >= lock && abs(dx) >= abs(dy) * 1.25f) axis = 1
                        else if (abs(dy) >= lock && abs(dy) >= abs(dx) * 1.25f) axis = 2
                    }
                    if (axis == 1) {
                        // 无界循环跟手：向右拖卡片往右走，焦点前移；松手不吸附。
                        progress = downProgress + dx / cardStep().coerceAtLeast(1f)
                        host.invalidate()
                    } else if (axis == 2 && targetIndex >= 0) {
                        activeVerticalIndex = targetIndex
                        highlightIndex = -1
                        verticalOffsetY = if (dy < 0) {
                            dy.coerceAtLeast(-layout.rows[targetIndex].rowRect.height())
                        } else {
                            (dy * 0.55f).coerceAtMost(host.dp(76f))
                        }
                        host.invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    cancelLongPress()
                    val up = action == MotionEvent.ACTION_UP
                    var flingVx = 0f
                    velocityTracker?.let { vt ->
                        if (up) {
                            vt.addMovement(event)
                            vt.computeCurrentVelocity(1000)
                            flingVx = vt.xVelocity
                        }
                        vt.recycle()
                    }
                    velocityTracker = null
                    if (closeAllHighlight) {
                        val hit = up && layout.closeAllRect.contains(adjustX, localY)
                        reset()
                        if (hit) startDismissAll()
                        return true
                    }
                    val target = targetIndex
                    val wasAxis = axis
                    val wasLongPress = longPressFired
                    val draggedY = verticalOffsetY
                    reset()
                    if (target < 0) return false
                    if (wasLongPress) return true
                    when {
                        wasAxis == 1 -> {
                            if (up && abs(flingVx) > host.dp(120f)) flingProgress(flingVx)
                            else host.invalidate()
                        }
                        wasAxis == 2 && up -> {
                            val cardH = layout.rows.getOrNull(target)?.rowRect?.height() ?: host.dp(260f)
                            val dismissThreshold = host.dp(48f)
                            val lockThreshold = host.dp(28f)
                            when {
                                draggedY <= -dismissThreshold -> {
                                    renderer.startVerticalAnimation(target, draggedY, -cardH - host.dp(24f), dismiss = true) {
                                        if (cyclicOffset(target) < -0.001f) progress -= 1f
                                        ctrl.touchHandler.performStackClose(target)
                                    }
                                }
                                draggedY >= lockThreshold -> {
                                    ctrl.touchHandler.performStackToggleLock(target)
                                    renderer.startVerticalAnimation(target, draggedY, 0f, dismiss = false) { }
                                }
                                else -> renderer.startVerticalAnimation(target, draggedY, 0f, dismiss = false) { }
                            }
                        }
                        up -> ctrl.touchHandler.performStackLaunch(target)
                    }
                    return true
                }
            }
            return false
        }

        private fun pickCard(layout: TaskSwitcherPanelLayout, x: Float, y: Float): Int {
            // 焦点优先命中，其次离焦点最近的可见卡。
            return layout.rows.indices
                .sortedBy { abs(cyclicOffset(it)) }
                .firstOrNull { index ->
                    val r = layout.rows[index].rowRect
                    r.width() > 0f && x >= r.left && x <= r.right && y >= r.top && y <= r.bottom &&
                        RectF.intersects(layout.listRect, r)
                } ?: -1
        }

        private fun scheduleLongPress() {
            cancelLongPress()
            val runnable = Runnable {
                longPressRunnable = null
                if (targetIndex >= 0 && axis == 0) {
                    longPressFired = true
                    highlightIndex = -1
                    host.hapticTick()
                    ctrl.touchHandler.performStackShowMenu(targetIndex)
                    host.invalidate()
                }
            }
            longPressRunnable = runnable
            host.postDelayed(runnable, 450L)
        }

        private fun cancelLongPress() {
            longPressRunnable?.let { host.removeCallbacks(it) }
            longPressRunnable = null
        }

        fun reset() {
            cancelLongPress()
            velocityTracker?.recycle()
            velocityTracker = null
            highlightIndex = -1
            closeAllHighlight = false
            targetIndex = -1
            axis = 0
            longPressFired = false
            activeVerticalIndex = -1
            verticalOffsetY = 0f
        }
    }
}
