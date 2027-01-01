package com.slideindex.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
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
 * 嵌入快速启动器的「后台应用」叠放卡片：
 * - 所有卡片都在面板框内：焦点卡在最上层完整显示，后面的卡依次向下错开 14dp、略微缩小，只露出底边层次；
 * - 横划：顶层焦点卡跟手滑向边缘并渐隐/缩小（沉向下层），下层卡同步升起成为新焦点；
 *   松手过阈值/惯性足够就完成切换（循环无尽头），否则弹回原位；
 * - 卡片始终被限制在面板内（超出部分由 clipRect 裁掉，不会画到框外）；
 * - 上划关闭、下划锁定（回原位不锁定）、长按菜单、点任意卡直接切 App。
 */
internal class TaskSwitcherStackView(
    private val ctrl: TaskSwitcherOverlayController,
) {
    private val host get() = ctrl.host

    /** 当前焦点卡下标（循环）。 */
    var focusIndex: Int = 0
    /** 横划进度：-1..1，负=往下一张（左滑），正=往上一张（右滑），0=静止。 */
    private var dragFrac: Float = 0f

    private val renderer = StackRenderer()
    private val touch = StackTouch()
    private var dragAnimator: ValueAnimator? = null
    private var dismissAllActive = false

    private val margin: Float get() = host.dp(8f)
    private val stepY: Float get() = host.dp(14f)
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

    private val itemCount: Int get() = ctrl.recentApps.size.coerceAtLeast(1)

    private fun normalize(index: Int): Int {
        val n = itemCount
        return ((index % n) + n) % n
    }

    /** 卡片相对焦点的正向偏移：0=焦点，1=下一张（后卡 rank1），...，n-1=上一张。 */
    private fun forwardOffset(index: Int): Int {
        val n = itemCount
        return ((index - focusIndex) % n + n) % n
    }

    private data class SlotGeometry(
        val listRect: RectF,
        val cardWidth: Float,
        val cardHeight: Float,
        val baseCx: Float,
        val baseTop: Float,
        val closeAllRect: RectF,
    )

    private data class CardPose(
        val left: Float,
        val top: Float,
        val scale: Float,
        val alpha: Float,
        val xShift: Float,
        val outgoing: Boolean,
    )

    private fun stackAlpha(rank: Float): Float =
        if (rank <= 3.15f) 1f else ((4.0f - rank) / 0.85f).coerceIn(0f, 1f)

    private fun slotGeometry(panel: RectF, topInset: Float): SlotGeometry {
        val listTop = panel.top + topInset
        val footerHeight = host.dp(34f)
        val listRect = RectF(panel.left, listTop, panel.right, panel.bottom - footerHeight)
        val cardWidth = (listRect.width() - margin * 2f).coerceAtLeast(host.dp(72f))
        val cardHeight = (listRect.height() - margin * 2f - stepY * 3f).coerceAtLeast(host.dp(80f))
        return SlotGeometry(
            listRect = listRect,
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            baseCx = listRect.centerX(),
            baseTop = listTop + margin,
            closeAllRect = RectF(panel.left, panel.bottom - footerHeight, panel.right, panel.bottom),
        )
    }

    /** 计算某张卡当前的姿态（叠放 rank + 滑出位移/渐隐）。 */
    private fun poseFor(index: Int, g: SlotGeometry): CardPose {
        val n = itemCount
        val d = forwardOffset(index)
        val t = dragFrac
        var rank: Float
        var outgoing = false
        var outgoingX = 0f
        var outgoingAlpha = 1f
        var outgoingScale = 1f

        if (t < 0f) {
            // 往下一张：焦点卡左滑渐隐，其余卡整体升一级。
            if (d == 0) {
                outgoing = true
                val k = -t
                outgoingX = -k * g.cardWidth * 0.85f
                outgoingAlpha = (1f - k).coerceIn(0f, 1f)
                outgoingScale = 1f - 0.15f * k
                rank = 0f
            } else {
                rank = d - (-t)
            }
        } else if (t > 0f) {
            // 往上一张：焦点卡右滑渐隐；上一张（forwardOffset = n-1）从下层升到焦点，其余卡往下沉一级。
            if (d == 0) {
                outgoing = true
                outgoingX = t * g.cardWidth * 0.85f
                outgoingAlpha = (1f - t).coerceIn(0f, 1f)
                outgoingScale = 1f - 0.15f * t
                rank = 0f
            } else if (d == n - 1 && n > 1) {
                rank = d * (1f - t)
            } else {
                rank = d + t
            }
        } else {
            rank = d.toFloat()
        }

        val r = rank.coerceAtLeast(0f)
        val scale = (1f - r * 0.02f).coerceAtLeast(0.9f) * outgoingScale
        val w = g.cardWidth * scale
        val top = g.baseTop + r * stepY
        val left = g.baseCx - w / 2f
        val alpha = stackAlpha(r) * outgoingAlpha
        return CardPose(left, top, scale, alpha, outgoingX, outgoing)
    }

    fun layout(panel: RectF, topInset: Float): TaskSwitcherPanelLayout {
        val entries = ctrl.recentApps
        val g = slotGeometry(panel, topInset)
        focusIndex = focusIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
        val rows = entries.mapIndexed { index, entry ->
            val pose = poseFor(index, g)
            val w = g.cardWidth * pose.scale
            val h = g.cardHeight * pose.scale
            val left = pose.left + pose.xShift
            val rect = RectF(left, pose.top, left + w, pose.top + h)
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
        val closeRect = RectF(
            closeCx - tw / 2f - pad, closeCy - th / 2f - pad,
            closeCx + tw / 2f + pad, closeCy + th / 2f + pad,
        )
        return TaskSwitcherPanelLayout(
            panelRect = panel,
            listRect = g.listRect,
            rows = rows,
            closeAllRect = closeRect,
            scrollOffset = dragFrac,
            maxScrollOffset = 1f,
            listScrollPeekHeight = 0f,
        )
    }

    /** 完成一次横划切换：target = -1（下一张）或 +1（上一张）或 0（弹回）。 */
    private fun animateDragTo(target: Float) {
        dragAnimator?.cancel()
        dragAnimator = null
        if (abs(target - dragFrac) < 0.001f) {
            commitDrag(target)
            return
        }
        val from = dragFrac
        val a = ValueAnimator.ofFloat(from, target)
        a.duration = (if (target == 0f) 180L else 240L)
        a.interpolator = DecelerateInterpolator(1.4f)
        a.addUpdateListener { anim ->
            dragFrac = anim.animatedValue as Float
            host.invalidate()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                dragAnimator = null
                commitDrag(target)
            }
        })
        dragAnimator = a
        a.start()
    }

    private fun commitDrag(target: Float) {
        if (target < 0f) {
            focusIndex = normalize(focusIndex + 1)
        } else if (target > 0f) {
            focusIndex = normalize(focusIndex - 1)
        }
        dragFrac = 0f
        host.invalidate()
    }

    /** 「全部关闭」动画：从焦点开始逐张上划飞出消失，剩余卡片聚拢。 */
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
        var best = Int.MAX_VALUE
        entries.forEachIndexed { index, entry ->
            if (entry.isLocked) return@forEachIndexed
            val d = forwardOffset(index)
            if (d < best) {
                best = d
                target = index
            }
        }
        if (target < 0) {
            dismissAllActive = false
            return
        }
        val panel = ctrl.embeddedPanelRect
        val g = slotGeometry(panel ?: return, ctrl.embeddedStackTopInset)
        val pose = poseFor(target, g)
        val cardH = g.cardHeight * pose.scale
        renderer.startVerticalAnimation(target, 0f, -cardH - host.dp(24f), dismiss = true) {
            ctrl.touchHandler.performStackClose(target)
            val remain = ctrl.recentApps.size
            if (remain > 0) {
                focusIndex = focusIndex.coerceIn(0, remain - 1)
            } else {
                focusIndex = 0
            }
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
        dragAnimator?.cancel()
        dragAnimator = null
        touch.reset()
        renderer.cancelAnimations()
        renderer.cancelMarquee()
        renderer.clearGlass()
        dismissAllActive = false
        focusIndex = 0
        dragFrac = 0f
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
        private val cardRect = RectF()
        private val shadowRect = RectF()
        private val labelRect = RectF()
        private val iconRect = RectF()
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
            val g = slotGeometry(layout.panelRect, ctrl.embeddedStackTopInset)
            val poses = entries.indices.associateWith { poseFor(it, g) }
            // 下层先画，焦点卡最后置顶；滑出中的焦点卡在最上层（渐隐）。
            val drawOrder = entries.indices.sortedWith(
                compareBy<Int> { if (poses[it]?.outgoing == true) 1 else 0 }
                    .thenByDescending { poses[it]?.let { p -> (p.top - g.baseTop) / stepY } ?: 0f }
            )

            canvas.save()
            canvas.clipRect(layout.listRect)
            for (index in drawOrder) {
                val row = layout.rows.getOrNull(index) ?: continue
                val entry = entries.getOrNull(index) ?: continue
                val pose = poses[index] ?: continue
                val base = row.rowRect
                if (base.width() <= 0f || !RectF.intersects(layout.listRect, base)) continue
                val alphaScale = pose.alpha * when {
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

                drawCardShadow(canvas, cardRect, cardCorner, theme.panelShadow, totalAlpha)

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

        private fun drawLockBadge(canvas: Canvas, rect: RectF, theme: OverlayPanelTheme.Colors, alpha: Int) {
            val d = host.dp(22f) * (rect.width() / host.dp(132f)).coerceIn(0.75f, 1f)
            val cx = rect.left + host.dp(8f) + d / 2f
            val cy = rect.top + host.dp(8f) + d / 2f
            cardBgPaint.color = theme.cardBackground
            cardBgPaint.alpha = alpha
            canvas.drawCircle(cx, cy, d / 2f, cardBgPaint)
            lockPaint.color = theme.accent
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
            if (renderer.isAnimating() || dragAnimator?.isRunning == true) return true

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
                        val lock = host.dp(16f)
                        if (abs(dx) >= lock && abs(dx) >= abs(dy) * 1.25f) axis = 1
                        else if (abs(dy) >= lock && abs(dy) >= abs(dx) * 1.25f) axis = 2
                    }
                    if (axis == 1) {
                        // 跟手：滑到约 55% 卡宽即到完全切换位。
                        val full = (panel.width() * 0.55f).coerceAtLeast(host.dp(60f))
                        dragFrac = (dx / full).coerceIn(-1f, 1f)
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
                    val frac = dragFrac
                    reset()
                    if (target < 0) return false
                    if (wasLongPress) return true
                    when {
                        wasAxis == 1 -> {
                            val threshold = 0.28f
                            val flingThreshold = host.dp(300f)
                            val toNext = frac <= -threshold || flingVx <= -flingThreshold
                            val toPrev = frac >= threshold || flingVx >= flingThreshold
                            val dest = when {
                                toNext && !toPrev -> -1f
                                toPrev && !toNext -> 1f
                                else -> 0f
                            }
                            animateDragTo(dest)
                        }
                        wasAxis == 2 && up -> {
                            val cardH = layout.rows.getOrNull(target)?.rowRect?.height() ?: host.dp(260f)
                            val dismissThreshold = host.dp(48f)
                            val lockThreshold = host.dp(28f)
                            when {
                                draggedY <= -dismissThreshold -> {
                                    renderer.startVerticalAnimation(target, draggedY, -cardH - host.dp(24f), dismiss = true) {
                                        ctrl.touchHandler.performStackClose(target)
                                        val remain = ctrl.recentApps.size
                                        focusIndex = if (remain > 0) focusIndex.coerceIn(0, remain - 1) else 0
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
            // 上层（焦点优先、再按叠放层数由浅到深）优先命中。
            return layout.rows.indices
                .sortedBy { forwardOffset(it) }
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
