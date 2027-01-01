package com.slideindex.app.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import com.slideindex.app.R
import com.slideindex.app.overlay.carousel.AppCarouselPaletteResolver
import com.slideindex.app.privilege.PrivilegeUiStrings
import com.slideindex.app.util.AppLocaleApplier
import com.slideindex.app.overlay.layout.TaskSwitcherPanelLayout
import com.slideindex.app.overlay.layout.TaskSwitcherRowEntry
import com.slideindex.app.overlay.layout.TaskSwitcherRowLayout
import com.slideindex.app.util.RecentAppEntry
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 嵌入快速启动器的「后台应用」横向堆叠卡片排版：
 * - 最新任务（index 0）固定在右侧最前层，旧任务依次向左层叠露出约半张卡片；
 * - 左右划翻动，上划关闭，下划锁定/解锁，点露出的半张旧卡也能直接切 App，长按弹任务切换器菜单。
 * 独立任务切换器仍走原来的纵向列表，互不影响。
 */
internal class TaskSwitcherStackView(
    private val ctrl: TaskSwitcherOverlayController,
) {
    private val host get() = ctrl.host

    /** 当前横向滚动偏移（px）。 */
    var scrollOffset: Float = 0f

    private val renderer = StackRenderer()
    private val touch = StackTouch()

    fun layout(panel: RectF, topInset: Float): TaskSwitcherPanelLayout {
        val listTop = panel.top + topInset
        val footerHeight = host.dp(36f)
        val listRect = RectF(panel.left, listTop, panel.right, panel.bottom - footerHeight)
        val entries = ctrl.recentApps
        val cardWidth = minOf(host.dp(104f), (listRect.width() - host.dp(16f)).coerceAtLeast(host.dp(72f)))
        val step = cardWidth * 0.5f
        val cardHeight = (listRect.height() - host.dp(24f)).coerceAtLeast(host.dp(80f))
        val cardTop = listRect.centerY() - cardHeight / 2f
        val maxScroll = if (entries.size > 1) (entries.size - 1) * step else 0f
        scrollOffset = scrollOffset.coerceIn(0f, maxScroll)
        val rightBase = listRect.right - host.dp(8f)
        val rows = entries.mapIndexed { index, entry ->
            val right = rightBase - (index * step - scrollOffset)
            val rect = RectF(right - cardWidth, cardTop, right, cardTop + cardHeight)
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

    /** 卡片步进（用于松手吸附）。 */
    fun cardStep(): Float {
        val panel = ctrl.embeddedPanelRect ?: return host.dp(52f)
        val topInset = ctrl.embeddedStackTopInset
        val listTop = panel.top + topInset
        val listHeight = (panel.bottom - host.dp(36f) - listTop).coerceAtLeast(1f)
        val cardWidth = minOf(host.dp(104f), (panel.width() - host.dp(16f)).coerceAtLeast(host.dp(72f)))
        return cardWidth * 0.5f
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
        renderer.cancelMarquee()
        scrollOffset = 0f
    }

    private inner class StackRenderer {
        private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = host.dp(1.5f)
        }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = host.sp(13.5f) }
        private val closeAllPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = host.sp(13f)
            textAlign = Paint.Align.CENTER
        }
        private val lockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = host.dp(1.5f)
        }
        private val labelRect = RectF()
        private val iconRect = RectF()
        private var marqueeRunnable: Runnable? = null
        private var marqueeStartMs = 0L
        private var marqueeActive = false

        fun draw(canvas: Canvas, layout: TaskSwitcherPanelLayout) {
            val theme = OverlayPanelTheme.colors(host.context)
            val entries = ctrl.recentApps
            if (entries.isEmpty()) {
                val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = theme.textMuted
                    textSize = host.sp(13f)
                    textAlign = Paint.Align.CENTER
                }
                val hint = if (!ctrl.taskSwitcherPrivilegedAccess) {
                    AppLocaleApplier.wrapOverlayContext(host.context).getString(PrivilegeUiStrings.taskSwitcherAccessRequiredRes())
                } else {
                    AppLocaleApplier.wrapOverlayContext(host.context).getString(R.string.task_switcher_empty)
                }
                canvas.drawText(
                    hint,
                    layout.listRect.centerX(),
                    layout.listRect.centerY() - (hintPaint.descent() + hintPaint.ascent()) / 2f,
                    hintPaint,
                )
            }

            var overflow = false
            val corner = host.dp(12f)
            // 旧卡先画、新卡后画：新卡（index 0）在最右最前层，旧卡从左侧露出半张。
            for (index in layout.rows.lastIndex downTo 0) {
                val row = layout.rows[index]
                val entry = entries.getOrNull(index) ?: continue
                val rect = row.rowRect
                if (!RectF.intersects(layout.listRect, rect)) continue
                val depth = (index * 0.5f).coerceAtMost(1f)
                cardBgPaint.color = theme.cardBackground
                cardBgPaint.alpha = (255 - 45 * depth).roundToInt()
                canvas.drawRoundRect(rect, corner, corner, cardBgPaint)

                val bitmap = runCatching { host.iconFor(entry.app) }.getOrNull()
                val border = if (bitmap != null && !bitmap.isRecycled) {
                    AppCarouselPaletteResolver.resolveCardColors(entry.app.packageName, bitmap).strokeColor
                } else {
                    theme.divider
                }
                borderPaint.color = border
                borderPaint.alpha = (255 - 55 * depth).roundToInt()
                canvas.drawRoundRect(
                    rect.left + host.dp(0.75f), rect.top + host.dp(0.75f),
                    rect.right - host.dp(0.75f), rect.bottom - host.dp(0.75f),
                    corner, corner, borderPaint,
                )
                if (index == touch.highlightIndex) {
                    highlightPaint.color = theme.rowHighlight
                    canvas.drawRoundRect(rect, corner, corner, highlightPaint)
                }

                val iconSize = minOf(host.dp(54f), rect.width() - host.dp(32f)).coerceAtLeast(host.dp(32f))
                iconRect.set(
                    rect.centerX() - iconSize / 2f,
                    rect.top + rect.height() * 0.36f - iconSize / 2f,
                    rect.centerX() + iconSize / 2f,
                    rect.top + rect.height() * 0.36f + iconSize / 2f,
                )
                if (bitmap != null && !bitmap.isRecycled) {
                    IconMaskDraw.draw(
                        canvas, bitmap, iconRect, host.settings().globalIconShape, iconPaint,
                    )
                }

                val maxLabelW = rect.width() - host.dp(16f)
                val label = entry.app.label.orEmpty()
                labelRect.set(
                    rect.centerX() - maxLabelW / 2f,
                    rect.top + rect.height() * 0.68f - host.sp(7f),
                    rect.centerX() + maxLabelW / 2f,
                    rect.top + rect.height() * 0.68f + host.sp(7f),
                )
                labelPaint.color = theme.textPrimary
                labelPaint.textAlign = Paint.Align.LEFT
                val baseline = labelRect.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
                val textWidth = labelPaint.measureText(label)
                if (textWidth <= maxLabelW) {
                    labelPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(label, rect.centerX(), baseline, labelPaint)
                } else {
                    overflow = true
                    val travel = (textWidth - maxLabelW).coerceAtLeast(1f)
                    val phase = ((SystemClock.uptimeMillis() - marqueeStartMs - 1200L).coerceAtLeast(0L) % (2L * travel.toLong() * 24L))
                    val f = phase / (travel * 24f)
                    val progress = if (f <= 1f) f else 2f - f
                    canvas.save()
                    canvas.clipRect(labelRect)
                    canvas.drawText(label, labelRect.left - travel * progress, baseline, labelPaint)
                    canvas.restore()
                }

                if (entry.isLocked) {
                    drawLockBadge(canvas, rect, theme)
                }
            }

            if (touch.closeAllHighlight) {
                highlightPaint.color = theme.rowHighlight
                canvas.drawRoundRect(layout.closeAllRect, host.dp(6f), host.dp(6f), highlightPaint)
            }
            closeAllPaint.color = theme.accent
            canvas.drawText(
                AppLocaleApplier.wrapOverlayContext(host.context).getString(R.string.task_switcher_close_all),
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

        private fun drawLockBadge(canvas: Canvas, rect: RectF, theme: OverlayPanelTheme.Colors) {
            val d = host.dp(22f)
            val cx = rect.left + host.dp(8f) + d / 2f
            val cy = rect.top + host.dp(8f) + d / 2f
            cardBgPaint.color = theme.cardBackground
            cardBgPaint.alpha = 255
            canvas.drawCircle(cx, cy, d / 2f, cardBgPaint)
            lockPaint.color = theme.accent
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
                        val lock = host.dp(20f)
                        if (abs(dx) >= lock && abs(dx) >= abs(dy) * 1.25f) axis = 1
                        else if (abs(dy) >= lock && abs(dy) >= abs(dx) * 1.25f) axis = 2
                    }
                    if (axis == 1) {
                        scrollOffset = (downScroll - dx).coerceIn(0f, layout.maxScrollOffset)
                        host.invalidate()
                    } else if (axis == 2) {
                        verticalDir = if (dy < 0) -1 else 1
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
                    reset()
                    if (target < 0) return false
                    if (wasLongPress) return true
                    when {
                        wasAxis == 1 -> {
                            val step = cardStep()
                            scrollOffset = if (step > 0f) {
                                ((scrollOffset / step).roundToInt() * step).coerceIn(0f, layout.maxScrollOffset)
                            } else 0f
                            host.invalidate()
                        }
                        wasAxis == 2 && up -> {
                            if (dir < 0) ctrl.touchHandler.performStackClose(target)
                            else ctrl.touchHandler.performStackToggleLock(target)
                        }
                        up -> ctrl.touchHandler.performStackLaunch(target)
                    }
                    return true
                }
            }
            return false
        }

        private fun pickCard(layout: TaskSwitcherPanelLayout, x: Float, y: Float): Int {
            // 新卡在后绘制（index 0），从新到旧命中：露出的旧卡左半张可独立点中。
            layout.rows.forEachIndexed { index, row ->
                val r = row.rowRect
                if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom &&
                    RectF.intersects(layout.listRect, r)
                ) {
                    return index
                }
            }
            return -1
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
        }
    }
}

