package com.slideindex.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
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
 * 嵌入快速启动器的「后台应用」堆叠卡片（横向重叠轮播）：
 * - 卡片约面板宽 52%、横向按 62% 卡宽错开叠放，前卡完整显示，左右邻卡各露出近半张；
 * - 当前卡尽量水平居中，滚到最新/最旧端时贴边对齐，单屏能同时看到 3 张以上卡片；
 * - 左右划 1:1 跟手切换并吸附；点露出的邻卡把它提到最前；点前卡切 App；
 * - 上划前卡跟手飞出关闭，下划前卡跟手锁定/解锁并平滑回弹；长按卡片弹任务切换器菜单。
 */
internal class TaskSwitcherStackView(
    private val ctrl: TaskSwitcherOverlayController,
) {
    private val host get() = ctrl.host

    /** 横向滚动量（dp）：0 = 最旧卡贴左，max = 最新卡贴右。 */
    var scrollOffset: Float = 0f

    private val renderer = StackRenderer()
    private val touch = StackTouch()

    private fun cardWidthFor(listWidth: Float): Float =
        (listWidth * 0.52f).coerceAtMost(listWidth - host.dp(24f)).coerceAtLeast(host.dp(64f))

    private fun cardStepFor(listWidth: Float): Float = cardWidthFor(listWidth) * 0.62f

    fun layout(panel: RectF, topInset: Float): TaskSwitcherPanelLayout {
        val listTop = panel.top + topInset
        val footerHeight = host.dp(34f)
        val listRect = RectF(panel.left, listTop, panel.right, panel.bottom - footerHeight)
        val entries = ctrl.recentApps
        val listWidth = listRect.width()
        val cardWidth = cardWidthFor(listWidth)
        val step = cardWidth * 0.62f
        val cardHeight = minOf(cardWidth * 1.68f, listRect.height() - host.dp(26f)).coerceAtLeast(host.dp(80f))
        val cardTop = listRect.top + (listRect.height() - cardHeight) / 2f
        val n = entries.size
        val contentW = if (n > 0) (n - 1) * step + cardWidth else 0f
        val maxScroll = (contentW - listWidth).coerceAtLeast(0f)
        scrollOffset = scrollOffset.coerceIn(0f, maxScroll)
        // 最新（index 0）在最右，旧任务依次向左；横向重叠 step < cardWidth。
        val rows = entries.mapIndexed { index, entry ->
            val left = listRect.left + (n - 1 - index) * step - scrollOffset
            val rect = RectF(left, cardTop, left + cardWidth, cardTop + cardHeight)
            TaskSwitcherRowLayout(
                entry = TaskSwitcherRowEntry(entry.app.packageName, entry.taskId),
                rowRect = rect,
                closeRect = RectF(),
                freeWindowRect = RectF(),
            )
        }
        return TaskSwitcherPanelLayout(
            panelRect = panel,
            listRect = listRect,
            rows = rows,
            closeAllRect = RectF(panel.left, panel.bottom - footerHeight, panel.right, panel.bottom),
            scrollOffset = scrollOffset,
            maxScrollOffset = maxScroll,
            listScrollPeekHeight = 0f,
        )
    }

    fun cardStep(): Float {
        val panel = ctrl.embeddedPanelRect ?: return host.dp(90f)
        return cardStepFor(panel.width())
    }

    /** 第 [index] 张卡居中（或到边时贴边）时的滚动量。 */
    private fun snapScrollFor(layout: TaskSwitcherPanelLayout, index: Int): Float {
        val n = layout.rows.size
        if (n <= 0) return 0f
        val cardW = layout.rows[0].rowRect.width()
        val step = cardStep()
        val target = (n - 1 - index) * step + cardW / 2f - layout.listRect.width() / 2f
        return target.coerceIn(0f, layout.maxScrollOffset)
    }

    private fun nearestFocusIndex(layout: TaskSwitcherPanelLayout): Int {
        val n = layout.rows.size
        if (n <= 0) return 0
        var best = 0
        var bestDist = Float.MAX_VALUE
        for (i in 0 until n) {
            val d = abs(scrollOffset - snapScrollFor(layout, i))
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }

    fun draw(canvas: Canvas, panel: RectF, topInset: Float) {
        val layout = layout(panel, topInset)
        ctrl.taskSwitcherLayout = layout
        renderer.draw(canvas, layout)
    }

    fun handleTouch(event: MotionEvent, localX: Float, localY: Float, panel: RectF, topInset: Float): Boolean =
        touch.handle(event, localX, localY, panel, topInset)

    fun cancel() {
        touch.reset()
        renderer.cancelAnimations()
        renderer.cancelMarquee()
        scrollOffset = 0f
    }

    private inner class StackRenderer {
        private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = host.sp(13f) }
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
            // 上划飞出：220ms 减速；下划回弹：单程平滑归位（不回弹过冲），避免来回跳两下。
            a.duration = if (dismiss) 220L else 320L
            a.interpolator = if (dismiss) DecelerateInterpolator() else DecelerateInterpolator(1.6f)
            a.addUpdateListener { anim ->
                animOffsetY = anim.animatedValue as Float
                if (dismiss) {
                    val progress = ((animOffsetY - fromY) / (toY - fromY).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    animAlpha = 1f - progress * 0.75f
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

            val focusIndex = nearestFocusIndex(layout)
            // 离焦点越远的卡片越先画，焦点卡最后画置顶；重叠部分由前卡盖住后卡。
            val drawOrder = layout.rows.indices.sortedByDescending { abs(it - focusIndex) }
            var overflow = false
            val corner = (layout.rows.firstOrNull()?.rowRect?.width() ?: host.dp(120f)) * 0.10f

            canvas.save()
            canvas.clipRect(layout.listRect)
            for (index in drawOrder) {
                val row = layout.rows[index]
                val entry = entries.getOrNull(index) ?: continue
                val base = row.rowRect
                if (!RectF.intersects(layout.listRect, base)) continue

                val yOffset = when {
                    animIndex == index -> animOffsetY
                    touch.activeVerticalIndex == index -> touch.verticalOffsetY
                    else -> 0f
                }
                val alphaScale = when {
                    animIndex == index -> animAlpha
                    touch.activeVerticalIndex == index && touch.verticalOffsetY < 0f ->
                        (1f - abs(touch.verticalOffsetY) / base.height().coerceAtLeast(1f) * 0.6f).coerceIn(0.3f, 1f)
                    else -> 1f
                }
                val totalAlpha = (255f * alphaScale).roundToInt().coerceIn(0, 255)
                cardRect.set(base)
                cardRect.offset(0f, yOffset)

                // 前卡在后面的卡片上投下阴影，重叠层次更明显。
                drawCardShadow(canvas, cardRect, corner, theme.panelShadow, totalAlpha)

                cardBgPaint.color = theme.cardBackground
                cardBgPaint.alpha = totalAlpha
                canvas.drawRoundRect(cardRect, corner, corner, cardBgPaint)

                if (index == touch.highlightIndex && animIndex < 0) {
                    highlightPaint.color = theme.rowHighlight
                    canvas.drawRoundRect(cardRect, corner, corner, highlightPaint)
                }

                val bitmap = runCatching { host.iconFor(entry.app) }.getOrNull()
                val iconSize = minOf(host.dp(60f), cardRect.width() * 0.40f).coerceAtLeast(host.dp(30f))
                iconRect.set(
                    cardRect.centerX() - iconSize / 2f,
                    cardRect.top + cardRect.height() * 0.44f - iconSize / 2f,
                    cardRect.centerX() + iconSize / 2f,
                    cardRect.top + cardRect.height() * 0.44f + iconSize / 2f,
                )
                if (bitmap != null && !bitmap.isRecycled) {
                    IconMaskDraw.draw(canvas, bitmap, iconRect, host.settings().globalIconShape, iconPaint)
                }

                // 卡片内应用名（图标下方居中，长名慢速跑马灯）。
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
                    // 滚动速度放慢：约 40ms/px，且单程不少于 1.6s，两端停顿 1.6s。
                    val oneWay = maxOf(travel.toLong() * 40L, 1600L)
                    val cycle = 2L * oneWay
                    val phase = ((SystemClock.uptimeMillis() - marqueeStartMs - 1600L).coerceAtLeast(0L) % cycle)
                    val f = phase / oneWay.toFloat()
                    val progress = if (f <= 1f) f else 2f - f
                    canvas.save()
                    canvas.clipRect(labelRect)
                    canvas.drawText(label, labelRect.left - travel * progress, baseline, labelPaint)
                    canvas.restore()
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

        /**
         * 卡片投影：多层逐渐扩大的圆角矩形叠加，外淡内浓，模拟柔和阴影。
         */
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
            val d = host.dp(22f)
            val cx = rect.left + host.dp(8f) + d / 2f
            val cy = rect.top + host.dp(8f) + d / 2f
            cardBgPaint.color = theme.cardBackground
            cardBgPaint.alpha = alpha
            canvas.drawCircle(cx, cy, d / 2f, cardBgPaint)
            lockPaint.color = theme.accent
            lockPaint.alpha = alpha
            val bw = host.dp(7f)
            val bh = host.dp(5.5f)
            val bodyTop = cy - host.dp(0.5f)
            canvas.drawRoundRect(
                cx - bw, bodyTop, cx + bw, bodyTop + bh,
                host.dp(1.2f), host.dp(1.2f), lockPaint,
            )
            canvas.drawArc(
                cx - bw * 0.65f, cy - host.dp(6.5f),
                cx + bw * 0.65f, bodyTop + host.dp(2f),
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
    }

    private inner class StackTouch {
        var highlightIndex: Int = -1
        var closeAllHighlight: Boolean = false
        var activeVerticalIndex: Int = -1
        var verticalOffsetY: Float = 0f
        private var targetIndex: Int = -1
        private var downX: Float = 0f
        private var downY: Float = 0f
        private var downScroll: Float = 0f
        private var axis: Int = 0
        private var verticalDir: Int = 0
        private var longPressFired: Boolean = false
        private var longPressRunnable: Runnable? = null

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
                    downScroll = scrollOffset
                    axis = 0
                    verticalDir = 0
                    longPressFired = false
                    activeVerticalIndex = -1
                    verticalOffsetY = 0f
                    ctrl.lastTaskSwitcherTouchX = localX
                    ctrl.lastTaskSwitcherTouchY = localY
                    if (targetIndex >= 0) scheduleLongPress()
                    host.invalidate()
                    return targetIndex >= 0
                }
                MotionEvent.ACTION_MOVE -> {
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
                        // 卡片 1:1 跟手横向滚动；松手吸附到最近的卡片。
                        scrollOffset = (downScroll + dx).coerceIn(0f, layout.maxScrollOffset)
                        host.invalidate()
                    } else if (axis == 2 && targetIndex >= 0) {
                        if (targetIndex != nearestFocusIndex(layout)) {
                            // 只允许对当前前卡做上下划，避免误触邻卡。
                            verticalDir = 0
                            activeVerticalIndex = -1
                            verticalOffsetY = 0f
                        } else {
                            verticalDir = if (dy < 0) -1 else 1
                            activeVerticalIndex = targetIndex
                            highlightIndex = -1
                            verticalOffsetY = if (dy < 0) {
                                dy.coerceAtLeast(-layout.rows[targetIndex].rowRect.height())
                            } else {
                                (dy * 0.55f).coerceAtMost(host.dp(76f))
                            }
                            host.invalidate()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    cancelLongPress()
                    val up = action == MotionEvent.ACTION_UP
                    if (closeAllHighlight) {
                        val hit = up && layout.closeAllRect.contains(adjustX, localY)
                        reset()
                        if (hit) ctrl.touchHandler.performStackCloseAll()
                        return true
                    }
                    val target = targetIndex
                    val dir = verticalDir
                    val wasAxis = axis
                    val wasLongPress = longPressFired
                    val draggedY = verticalOffsetY
                    reset()
                    if (target < 0) return false
                    if (wasLongPress) return true
                    when {
                        wasAxis == 1 -> {
                            val focus = nearestFocusIndex(layout)
                            scrollOffset = snapScrollFor(layout, focus)
                            host.invalidate()
                        }
                        wasAxis == 2 && up -> {
                            val cardH = layout.rows.getOrNull(target)?.rowRect?.height() ?: host.dp(260f)
                            if (dir < 0) {
                                renderer.startVerticalAnimation(
                                    target, draggedY, -cardH - host.dp(24f), dismiss = true,
                                ) {
                                    ctrl.touchHandler.performStackClose(target)
                                }
                            } else if (dir > 0) {
                                ctrl.touchHandler.performStackToggleLock(target)
                                renderer.startVerticalAnimation(
                                    target, draggedY, 0f, dismiss = false,
                                ) { }
                            }
                        }
                        up -> {
                            val focus = nearestFocusIndex(layout)
                            if (target != focus) {
                                // 点露出的邻卡：把它滚到最前。
                                scrollOffset = snapScrollFor(layout, target)
                                host.invalidate()
                            } else {
                                ctrl.touchHandler.performStackLaunch(target)
                            }
                        }
                    }
                    return true
                }
            }
            return false
        }

        private fun pickCard(layout: TaskSwitcherPanelLayout, x: Float, y: Float): Int {
            // 前卡（焦点）优先命中，其次离焦点最近的邻卡。
            val focus = nearestFocusIndex(layout)
            return layout.rows.indices
                .sortedBy { abs(it - focus) }
                .firstOrNull { index ->
                    val r = layout.rows[index].rowRect
                    x >= r.left && x <= r.right && y >= r.top && y <= r.bottom &&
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
            highlightIndex = -1
            closeAllHighlight = false
            targetIndex = -1
            axis = 0
            verticalDir = 0
            longPressFired = false
            activeVerticalIndex = -1
            verticalOffsetY = 0f
        }
    }
}
