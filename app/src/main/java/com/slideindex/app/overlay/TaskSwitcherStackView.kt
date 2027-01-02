package com.slideindex.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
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
 * - 焦点卡偏右（右侧留出一条探出位，被焦点卡盖住不消失），左侧等距排三张逐级缩小的小卡，滚动全程保持 4 张可见；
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
        (listWidth * 0.42f - margin).coerceAtLeast(host.dp(64f))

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
        val rightInset = host.dp(14f)
        val focusLeft = listRect.right - rightInset - cardWidth
        // 所有槽位都收在面板内：焦点卡右侧留探出位（被焦点卡盖住），左侧三张卡等距排列，滚动全程保持 4 张可见。
        val peekLeft = listRect.right - margin - cardWidth * 0.90f
        // 焦点到左边距的区间三等分，得到左1/左2/左3 的等距槽位。
        val leftSpan = (focusLeft - (listRect.left + margin)).coerceAtLeast(host.dp(36f))
        val leftGap = leftSpan / 3f
        val left1Left = focusLeft - leftGap
        val left2Left = focusLeft - 2f * leftGap
        val left3Left = focusLeft - 3f * leftGap
        return SlotGeometry(
            listRect = listRect,
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            baseCy = listRect.centerY(),
            peekLeft = peekLeft,
            focusLeft = focusLeft,
            left1Left = left1Left,
            left2Left = left2Left,
            left3Left = left3Left,
            leftGap = leftGap,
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
        val left3Left: Float,
        val leftGap: Float,
        val corner: Float,
        val closeAllRect: RectF,
    )

    private data class CardPose(val left: Float, val scale: Float, val alpha: Float, val dy: Float)

    /** 层级透明度：右探出/焦点 1.0（探出卡被焦点卡直接盖住，不消失）；左侧三张卡统一 75% 不透明度。 */
    private fun alphaFor(r: Float): Float = when {
        r < 0f -> 1f
        r < 1f -> 1f
        r < 2f -> 1f + (0.75f - 1f) * r.coerceIn(0f, 1f)
        r < 3f -> 0.75f
        else -> 0.75f * ((3.55f - r) / 0.55f).coerceIn(0f, 1f)
    }

    private fun poseFor(r: Float, g: SlotGeometry): CardPose {
        val peek = CardPose(g.peekLeft, 0.90f, 1f, 0f)
        val focus = CardPose(g.focusLeft, 1f, 1f, 0f)
        val left1 = CardPose(g.left1Left, 0.92f, 0.75f, 0f)
        val left2 = CardPose(g.left2Left, 0.84f, 0.75f, 0f)
        val left3 = CardPose(g.left3Left, 0.76f, 0.75f, 0f)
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
            r < 3f -> {
                val t = (r - 2f).coerceIn(0f, 1f)
                CardPose(
                    left2.left + (left3.left - left2.left) * t,
                    left2.scale + (left3.scale - left2.scale) * t,
                    left2.alpha + (left3.alpha - left2.alpha) * t,
                    left2.dy + (left3.dy - left2.dy) * t,
                )
            }
            else -> {
                // 更深的卡片淡出隐藏，等待循环绕回右探出位。
                val fade = ((3.55f - r) / 0.55f).coerceIn(0f, 1f)
                CardPose(left3.left, left3.scale, left3.alpha * fade, left3.dy)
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
            leftGap = g.leftGap,
        )
    }

    /** 焦点切换动画（点卡/松手惯性外使用）。 */
    fun animateProgressTo(target: Float, animated: Boolean = true, decel: Float = 1.4f) {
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
        a.interpolator = DecelerateInterpolator(decel)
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
        val delta = (velocityX / step * 0.10f).coerceIn(-4f, 4f)
        if (abs(delta) < 0.02f) return
        // 更强的减速曲线，让滑行收尾带明显阻尼感。
        animateProgressTo(progress + delta, animated = true, decel = 2.2f)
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
        private val lockBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lockBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val cardRect = RectF()
        private val shadowRect = RectF()
        private val labelRect = RectF()
        private val iconRect = RectF()
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        // 完整在面板内的卡片用真磨砂；一张 blur drawable 只有一个矩形，按槽位各备一张。
        private val cardGlass = Array(5) { LocalFrostedGlassDrawable { host.overlayView() } }
        private var glassSlot = 0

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

        /** 卡片玻璃 tint：比面板默认 tint 调透，避免深色主题下叠加发黑。 */
        private fun cardTint(spec: OverlayMaterialSpec, isDark: Boolean): Int {
            val base = spec.tintColor(isDark)
            val a = (((base ushr 24) and 0xFF) * 0.42f).roundToInt().coerceIn(0, 255)
            return (base and 0x00FFFFFF) or (a shl 24)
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
            glassSlot = 0
            var overflow = false
            // 右侧焦点卡最后画置顶；离焦点越远越先画。
            val drawOrder = entries.indices.sortedByDescending { abs(cyclicOffset(it)) }

            canvas.save()
            canvas.clipRect(layout.listRect)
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

                // 完整落在面板内的卡片用真磨砂；贴边/滑出中的卡片用可裁切的半透明玻璃。
                val fullyInside = cardRect.left >= layout.listRect.left + 1f &&
                    cardRect.right <= layout.listRect.right - 1f &&
                    cardRect.top >= layout.listRect.top + 1f &&
                    cardRect.bottom <= layout.listRect.bottom - 1f
                val glassDrawn = fullyInside && glassSlot < cardGlass.size && cardGlass[glassSlot].draw(
                    canvas = canvas,
                    bounds = cardRect,
                    spec = materialSpec,
                    density = host.density(),
                    isDark = isDarkTheme,
                    cornerRadiusPx = cardCorner,
                    tintColor = tint,
                    alpha = totalAlpha / 255f,
                ).also { glassSlot++ }
                if (!glassDrawn) {
                    cardBgPaint.color = tint
                    cardBgPaint.alpha = totalAlpha
                    canvas.drawRoundRect(cardRect, cardCorner, cardCorner, cardBgPaint)
                    if (totalAlpha >= 250) {
                        val gloss = OverlayGlassForegroundDrawable(materialSpec, isDarkTheme, cardCorner, host.density())
                        gloss.bounds = Rect(cardRect.left.toInt(), cardRect.top.toInt(), cardRect.right.toInt(), cardRect.bottom.toInt())
                        gloss.draw(canvas)
                    } else {
                        borderPaint.color = materialSpec.innerBorderColor(isDarkTheme)
                        borderPaint.strokeWidth = materialSpec.innerBorderWidthPx(host.density())
                        borderPaint.alpha = totalAlpha
                        canvas.drawRoundRect(cardRect, cardCorner, cardCorner, borderPaint)
                    }
                }

                if (index == touch.highlightIndex && animIndex < 0) {
                    highlightPaint.color = theme.rowHighlight
                    canvas.drawRoundRect(cardRect, cardCorner, cardCorner, highlightPaint)
                }

                val bitmap = runCatching { host.iconFor(entry.app) }.getOrNull()
                // 背景卡（r>=1）图标放到每张卡的左侧露出区，避免被前卡遮挡；焦点卡图标居中。
                val isBackground = r >= 1f
                val showLabel = cardRect.height() >= host.dp(170f) && !isBackground
                val iconSize = if (isBackground) {
                    minOf(host.dp(44f), layout.leftGap - host.dp(12f)).coerceAtLeast(host.dp(22f))
                } else {
                    minOf(host.dp(68f), cardRect.width() * 0.40f).coerceAtLeast(host.dp(26f))
                }
                val iconCenterFactor = if (showLabel) 0.44f else 0.5f
                val iconCenterX = if (isBackground) cardRect.left + layout.leftGap / 2f else cardRect.centerX()
                iconRect.set(
                    iconCenterX - iconSize / 2f,
                    cardRect.top + cardRect.height() * iconCenterFactor - iconSize / 2f,
                    iconCenterX + iconSize / 2f,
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
                    drawLockBadge(canvas, cardRect, theme, totalAlpha, isDarkTheme)
                }
            }
            canvas.restore()
            for (slot in glassSlot until cardGlass.size) cardGlass[slot].clear()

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

        private fun drawLockBadge(
            canvas: Canvas,
            rect: RectF,
            theme: OverlayPanelTheme.Colors,
            alpha: Int,
            isDark: Boolean,
        ) {
            val d = host.dp(22f) * (rect.width() / host.dp(132f)).coerceIn(0.75f, 1f)
            val cx = rect.left + host.dp(8f) + d / 2f
            val cy = rect.top + host.dp(8f) + d / 2f
            // 透明底：不画任何圆底/描边，仅白色锁形图标，带轻微投影保证浅色壁纸上可读。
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
            for (slot in cardGlass.indices) cardGlass[slot].clear()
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
