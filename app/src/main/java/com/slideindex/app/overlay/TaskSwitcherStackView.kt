package com.slideindex.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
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
 * 嵌入快速启动器的「后台应用」扇形牌堆：
 * - 焦点卡最大（1.0）贴在面板右侧、完整显示；后面的旧卡依次向左错开并逐级缩小（每远一张 ×0.915，最小 0.78）；
 * - 层级永远按 x 从左到右递增：右侧卡片盖住左侧卡片，并往左下方卡片投阴影；
 * - 左右滑动 / 点后卡切换焦点：旧焦点卡向右滑出消失，后卡放大并移到最右焦点位；
 * - 上划焦点卡跟手飞出关闭，下划焦点卡跟手锁定/解锁并平滑回弹；长按卡片弹任务切换器菜单。
 */
internal class TaskSwitcherStackView(
    private val ctrl: TaskSwitcherOverlayController,
) {
    private val host get() = ctrl.host

    /** 当前焦点位置：整数 = 静止在对应卡片；切换动画/拖动中为小数（0=最新）。 */
    var progress: Float = 0f

    val focusIndex: Int
        get() = progress.roundToInt().coerceIn(0, (ctrl.recentApps.size - 1).coerceAtLeast(0))

    private val renderer = StackRenderer()
    private val touch = StackTouch()
    private var progressAnimator: ValueAnimator? = null
    private var dismissAllActive = false

    private val margin: Float get() = host.dp(8f)
    private val exitShift: Float get() = host.dp(120f)

    private val closeAllMeasurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = host.sp(13f) }
    private var closeAllTextCached: String? = null
    private var closeAllTextWidth: Float = 0f
    private var closeAllTextHeight: Float = 0f

    /** 「全部关闭」文字尺寸（缓存，避免每帧重新测量）。 */
    private fun closeAllTextSize(text: String): Pair<Float, Float> {
        if (closeAllTextCached != text) {
            closeAllTextCached = text
            closeAllTextWidth = closeAllMeasurePaint.measureText(text)
            closeAllTextHeight = closeAllMeasurePaint.descent() - closeAllMeasurePaint.ascent()
        }
        return closeAllTextWidth to closeAllTextHeight
    }

    // 卡宽 = 面板 58% - 8dp、步进半张卡：恢复宽松比例；后卡位置在 layout 里做左边界收拢，不会溢到面板外。
    private fun cardWidthFor(listWidth: Float): Float =
        (listWidth * 0.58f - margin).coerceAtLeast(host.dp(64f))

    private fun cardStepFor(listWidth: Float): Float = cardWidthFor(listWidth) * 0.5f

    private fun scaleFor(r: Float): Float =
        if (r < 0f) (1f + r * 0.08f).coerceAtLeast(0.80f)
        else (1f - r * 0.085f).coerceAtLeast(0.78f)

    private fun alphaFor(r: Float): Float =
        if (r < 0f) ((r + 1f) / 0.35f).coerceIn(0f, 1f) else 1f

    fun layout(panel: RectF, topInset: Float): TaskSwitcherPanelLayout {
        val listTop = panel.top + topInset
        val footerHeight = host.dp(34f)
        val listRect = RectF(panel.left, listTop, panel.right, panel.bottom - footerHeight)
        val entries = ctrl.recentApps
        val n = entries.size
        val listWidth = listRect.width()
        val cardWidth = cardWidthFor(listWidth)
        val step = cardWidth * 0.5f
        val cardHeight = minOf(cardWidth * 1.72f, listRect.height() - host.dp(24f)).coerceAtLeast(host.dp(80f))
        progress = progress.coerceIn(0f, (n - 1).coerceAtLeast(0).toFloat())
        val rightBase = listRect.right - margin - cardWidth
        val baseCx = rightBase + cardWidth / 2f
        val baseCy = listRect.centerY()
        val rows = entries.mapIndexed { index, entry ->
            val r = index - progress
            val rect = if (r <= -1f) {
                // 已经滑出去的旧焦点卡：不参与绘制与命中。
                RectF(0f, 0f, 0f, 0f)
            } else {
                val scale = scaleFor(r)
                val w = cardWidth * scale
                val h = cardHeight * scale
                // 自然扇形排布：超出的卡片滑出面板边缘并被 canvas.clipRect 遮挡，不做边缘压缩。
                val cx = if (r < 0f) baseCx + (-r) * exitShift else baseCx - r * step
                RectF(cx - w / 2f, baseCy - h / 2f, cx + w / 2f, baseCy + h / 2f)
            }
            TaskSwitcherRowLayout(
                entry = TaskSwitcherRowEntry(entry.app.packageName, entry.taskId),
                rowRect = rect,
                closeRect = RectF(),
                freeWindowRect = RectF(),
            )
        }
        // 「全部关闭」点击范围只覆盖文字本身（外扩 4dp 便于点按），不再整条底栏都响应。
        val closeText = AppLocaleApplier.wrapOverlayContext(host.context)
            .getString(R.string.task_switcher_close_all)
        val (tw, th) = closeAllTextSize(closeText)
        val closeCx = listRect.centerX()
        val closeCy = panel.bottom - footerHeight / 2f
        val closePad = host.dp(4f)
        val closeRect = RectF(
            closeCx - tw / 2f - closePad,
            closeCy - th / 2f - closePad,
            closeCx + tw / 2f + closePad,
            closeCy + th / 2f + closePad,
        )
        return TaskSwitcherPanelLayout(
            panelRect = panel,
            listRect = listRect,
            rows = rows,
            closeAllRect = closeRect,
            scrollOffset = 0f,
            maxScrollOffset = 0f,
            listScrollPeekHeight = 0f,
        )
    }

    fun cardStep(): Float {
        val panel = ctrl.embeddedPanelRect ?: return host.dp(66f)
        return cardStepFor(panel.width())
    }

    /** 切换到第 [target] 张卡为焦点（旧焦点向右滑出，后卡放大并移到最右焦点位）。 */
    fun animateProgressTo(target: Float, animated: Boolean = true) {
        progressAnimator?.cancel()
        progressAnimator = null
        val maxIndex = (ctrl.recentApps.size - 1).coerceAtLeast(0).toFloat()
        val clamped = target.coerceIn(0f, maxIndex)
        if (!animated || abs(clamped - progress) < 0.01f) {
            progress = clamped
            host.invalidate()
            return
        }
        val from = progress
        val a = ValueAnimator.ofFloat(from, clamped)
        a.duration = (200f + 70f * abs(clamped - from)).toLong().coerceIn(200L, 360L)
        a.interpolator = DecelerateInterpolator(1.4f)
        a.addUpdateListener { anim ->
            progress = anim.animatedValue as Float
            host.invalidate()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                progress = clamped
                progressAnimator = null
                host.invalidate()
            }
        })
        progressAnimator = a
        a.start()
    }

    /** 横划惯性：松手后按速度继续滑行并减速停下（不吸附，可停在任意位置）。 */
    fun flingProgress(velocityX: Float) {
        val step = cardStep().coerceAtLeast(1f)
        val maxIndex = (ctrl.recentApps.size - 1).coerceAtLeast(0).toFloat()
        // progress 速度 = vx / step；取 0.16s 等效减速时长，限幅 4 张卡。
        val delta = (velocityX / step * 0.16f).coerceIn(-4f, 4f)
        val target = (progress + delta).coerceIn(0f, maxIndex)
        if (abs(target - progress) < 0.02f) return
        progressAnimator?.cancel()
        progressAnimator = null
        val from = progress
        val a = ValueAnimator.ofFloat(from, target)
        a.duration = (220f + 60f * abs(target - from)).toLong().coerceIn(220L, 460L)
        a.interpolator = DecelerateInterpolator(2.2f)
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

    /**
     * 「全部关闭」动画：从最前的可关闭卡片开始，一张张自动上划飞出消失；
     * 每关掉一张，剩余卡片自动重新排布并向焦点位聚拢。
     */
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
        // 选当前最靠前（离焦点最近）的未锁定卡片；锁定的跳过。
        var target = -1
        var best = Float.MAX_VALUE
        entries.forEachIndexed { index, entry ->
            if (entry.isLocked) return@forEachIndexed
            val r = index - progress
            if (r <= -1f) return@forEachIndexed
            val dist = abs(r)
            if (dist < best) {
                best = dist
                target = index
            }
        }
        if (target < 0) {
            dismissAllActive = false
            return
        }
        val cardH = ctrl.taskSwitcherLayout?.rows?.getOrNull(target)?.rowRect?.height()
            ?: host.dp(260f)
        renderer.startVerticalAnimation(target, 0f, -cardH - host.dp(24f), dismiss = true) {
            val closingRightOfFocus = target < progress - 0.001f
            if (closingRightOfFocus) progress = (progress - 1f).coerceAtLeast(0f)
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
        dismissAllActive = false
        progress = 0f
    }

    private inner class StackRenderer {
        private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
        // 只有完整落在内容区内的卡片才用系统磨砂玻璃（不能被 clipRect 框住，所以绝不传越界 bounds）；
        // 贴边/滑出中的卡片用可裁切的半透明玻璃底，保证直边遮挡划出、不在边缘生成圆角。
        private val cardGlass = Array(4) { LocalFrostedGlassDrawable { host.overlayView() } }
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

            // 层级：按 x 从左到右绘制，右侧卡片永远盖住左侧卡片。
            val drawOrder = layout.rows.indices.sortedBy { layout.rows[it].rowRect.centerX() }
            var overflow = false
            val materialSpec = OverlayMaterialSpec.fromContext(host.context)
            val isDarkTheme = OverlayPanelTheme.isDarkTheme(host.context)
            glassSlot = 0

            canvas.save()
            canvas.clipRect(layout.listRect)
            for (index in drawOrder) {
                val row = layout.rows[index]
                val entry = entries.getOrNull(index) ?: continue
                val base = row.rowRect
                if (base.width() <= 0f || base.height() <= 0f) continue
                if (!RectF.intersects(layout.listRect, base)) continue

                val r = index - progress
                val alphaScale = alphaFor(r) * when {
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
                val corner = cardRect.width() * 0.10f

                // 前卡在左下方的后卡上投下阴影，叠放层次更明显。
                drawCardShadow(canvas, cardRect, corner, theme.panelShadow, totalAlpha)

                // 卡片材质套用快速启动器同款磨砂玻璃：完整在面板内的卡片用真模糊，
                // 贴边（将被裁切）的卡片退回可裁切半透明玻璃，避免模糊溢出/边缘圆角。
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
                    cornerRadiusPx = corner,
                    alpha = totalAlpha / 255f,
                ).also { glassSlot++ }
                if (!glassDrawn) {
                    cardBgPaint.color = materialSpec.tintColor(isDarkTheme)
                    cardBgPaint.alpha = totalAlpha
                    canvas.drawRoundRect(cardRect, corner, corner, cardBgPaint)
                    if (totalAlpha >= 250) {
                        val gloss = OverlayGlassForegroundDrawable(materialSpec, isDarkTheme, corner, host.density())
                        gloss.bounds = cardRect.run {
                            android.graphics.Rect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
                        }
                        gloss.draw(canvas)
                    }
                }

                if (index == touch.highlightIndex && animIndex < 0) {
                    highlightPaint.color = theme.rowHighlight
                    canvas.drawRoundRect(cardRect, corner, corner, highlightPaint)
                }

                val bitmap = runCatching { host.iconFor(entry.app) }.getOrNull()
                // 面板过矮（卡片太矮）时隐藏应用名，图标改为垂直居中。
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

                // 卡片内应用名（图标下方居中，长名慢速跑马灯）；面板过矮时隐藏。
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
                        // 滚动速度放慢：约 40ms/px，且单程不少于 1.6s，两端停顿 1.6s。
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
            canvas.drawRoundRect(
                cx - bw, bodyTop, cx + bw, bodyTop + bh,
                host.dp(1.2f), host.dp(1.2f), lockPaint,
            )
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
        private var verticalDir: Int = 0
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
                    // 惯性滑行中按下：立即停住，交由手指接管。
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
                    verticalDir = 0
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
                        // 跟手：向右拖把左侧旧卡拉进焦点位（progress 增大），向左拖切回更新的卡。
                        val step = cardStep().coerceAtLeast(1f)
                        val maxIndex = (layout.rows.size - 1).coerceAtLeast(0).toFloat()
                        progress = (downProgress + dx / step).coerceIn(0f, maxIndex)
                        host.invalidate()
                    } else if (axis == 2 && targetIndex >= 0) {
                        // 露出的卡片都能上下划（上划关闭、下划锁定）。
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
                            // 松手不吸附：带惯性继续滑行并减速停下，可停在任意两张卡之间。
                            if (up && abs(flingVx) > host.dp(120f)) {
                                flingProgress(flingVx)
                            } else {
                                host.invalidate()
                            }
                        }
                        wasAxis == 2 && up -> {
                            val cardH = layout.rows.getOrNull(target)?.rowRect?.height() ?: host.dp(260f)
                            // 只看松手时的最终位移：先上划再回到原位（或位移不足）只回弹，不关闭也不锁定。
                            val dismissThreshold = host.dp(48f)
                            val lockThreshold = host.dp(28f)
                            when {
                                draggedY <= -dismissThreshold -> {
                                    // 关掉的是焦点右侧（更新）的卡片时，焦点下标要左移一位保持同一张卡。
                                    val closingRightOfFocus = target < progress - 0.001f
                                    renderer.startVerticalAnimation(
                                        target, draggedY, -cardH - host.dp(24f), dismiss = true,
                                    ) {
                                        if (closingRightOfFocus) {
                                            progress = (progress - 1f).coerceAtLeast(0f)
                                        }
                                        ctrl.touchHandler.performStackClose(target)
                                    }
                                }
                                draggedY >= lockThreshold -> {
                                    ctrl.touchHandler.performStackToggleLock(target)
                                    renderer.startVerticalAnimation(target, draggedY, 0f, dismiss = false) { }
                                }
                                else -> {
                                    renderer.startVerticalAnimation(target, draggedY, 0f, dismiss = false) { }
                                }
                            }
                        }
                        up -> {
                            // 点任意一张卡片（包括底层/后卡）都直接切进对应 App。
                            ctrl.touchHandler.performStackLaunch(target)
                        }
                    }
                    return true
                }
            }
            return false
        }

        private fun pickCard(layout: TaskSwitcherPanelLayout, x: Float, y: Float): Int {
            // 右侧卡片在更上层：按 centerX 从大到小命中（最右的卡片优先）。
            return layout.rows.indices
                .sortedByDescending { layout.rows[it].rowRect.centerX() }
                .firstOrNull { index ->
                    val r = layout.rows[index].rowRect
                    r.width() > 0f && r.height() > 0f &&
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
            velocityTracker?.recycle()
            velocityTracker = null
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
