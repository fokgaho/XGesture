package com.slideindex.app.overlay

import android.graphics.RectF
import android.view.MotionEvent
import com.slideindex.app.launcher.QuickLauncherItem
import com.slideindex.app.launcher.QuickLauncherItemCodec
import com.slideindex.app.launcher.QuickLauncherItemType
import com.slideindex.app.settings.effectiveLongPressDurationMs
import com.slideindex.app.settings.opensSomething
import com.slideindex.app.settings.resolvedLaunchPolicy

internal class QuickLauncherPickResolver(
    private val touch: QuickLauncherTouchHandler
) {
    private val ctrl get() = touch.ctrl
    private val host get() = touch.host
    private val scrollHandler get() = touch.scrollHandler

    private class PendingSingleTap(
        val globalIndex: Int,
        val downTime: Long,
        val eventTime: Long,
        val rawX: Float,
        val rawY: Float,
        val touchX: Float,
        val localX: Float,
        val localY: Float,
        val runnable: Runnable,
    )

    /** 仅配置了双击动作的格子才启用：第一次单击等这个窗口判断有没有第二下。 */
    private val doubleTapWindowMs = 280L
    private var pendingSingleTap: PendingSingleTap? = null

    /** 是否正在等双击窗口；等待期间 touchHandler 不应因为单击未启动而收起面板。 */
    val doubleTapWaiting: Boolean get() = pendingSingleTap != null

    /** 等待中的格子全局索引，用于判断下一次按下是否落在同一格。 */
    fun pendingDoubleTapIndex(): Int = pendingSingleTap?.globalIndex ?: -1

    fun cancelPendingDoubleTap() {
        val pending = pendingSingleTap ?: return
        pendingSingleTap = null
        host.removeCallbacks(pending.runnable)
    }

    /** 用户点了别的格子时，立即结算此前待判定的单击，避免单击丢失。 */
    fun flushPendingDoubleTap() {
        val pending = pendingSingleTap ?: return
        pendingSingleTap = null
        host.removeCallbacks(pending.runnable)
        commitPendingSingleTap(pending)
    }

    fun continuousPickReady(): Boolean = host.panelEnterProgress() >= 1f

    fun clearHighlight() {
        host.panelGridSession().clearHighlight()
        ctrl.quickLauncherContinuousHapticIndex = -1
        ctrl.cancelFolderHover()
        cancelLongPress()
        cancelPendingDoubleTap()
    }

    fun updateHighlight(
        localX: Float,
        localY: Float,
        touchX: Float,
        eventTime: Long,
        haptic: Boolean
    ) {
        if (scrollHandler.pageInteractionActive()) return
        val panelRect = ctrl.quickLauncherPanelRect()
        if (!isSelectableTouch(localX, localY, panelRect) ||
            ctrl.quickLauncherPanelController.toolbarContains(touchX, localY)
        ) {
            clearHighlight()
            return
        }
        val effectiveX = if (host.panelContentRect().contains(touchX, localY)) {
            touchX
        } else {
            edgeProjectedX(localY)
        }
        val prev = host.panelGridSession().highlightedIndex
        host.panelGridSession().updateHighlight(effectiveX, localY)
        if (host.panelGridSession().highlightedIndex != prev) {
            syncPressTracking(eventTime)
            checkFolderHover(host.panelGridSession().highlightedIndex)
        }
        if (haptic && host.panelGridSession().highlightedIndex != prev &&
            host.panelGridSession().highlightedIndex >= 0
        ) {
            if (host.panelGridSession().highlightedIndex != ctrl.quickLauncherContinuousHapticIndex) {
                host.hapticTick()
                ctrl.quickLauncherContinuousHapticIndex = host.panelGridSession().highlightedIndex
            }
        }
    }

    private fun checkFolderHover(localIndex: Int) {
        ctrl.cancelFolderHover()
        if (localIndex < 0 || ctrl.folderOpen) return
        val item = host.panelGridSession().highlightedQuickItem() ?: return
        if (item.type != QuickLauncherItemType.FOLDER) return
        val pageSize = ctrl.quickLauncherPageSize()
        val pageStart = ctrl.quickLauncherPageIndex * pageSize
        val globalIdx = pageStart + localIndex
        val runnable = Runnable {
            if (host.panelGridSession().highlightedIndex == localIndex && !ctrl.folderOpen) {
                ctrl.openFolder(globalIdx)
            }
        }
        ctrl.folderHoverRunnable = runnable
        host.postDelayed(runnable, 180L)
    }

    fun isSelectableTouch(
        localX: Float,
        localY: Float,
        panelRect: RectF
    ): Boolean {
        if (panelRect.isEmpty) return false
        val contentRect = ctrl.quickLauncherPanelController.combinedContentRect(panelRect)
        val touchX = host.panelEnterAdjustedX(localX, contentRect)
        if (ctrl.quickLauncherPanelController.toolbarContains(touchX, localY)) return true
        if (localY < contentRect.top || localY > contentRect.bottom) return false
        if (panelRect.contains(touchX, localY)) return true
        return isInApproachZone(localX, panelRect)
    }

    fun updateEdgeTracking(rawY: Float, localX: Float, localY: Float): Boolean {
        if (!host.zoneLayout().containsTrigger(localX, localY)) return false
        val continuousPick = host.gestureSession().quickLauncherContinuousPickActive()
        if (!shouldFreezeAnchor()) {
            ctrl.quickLauncherAnchorRawY = rawY
            ctrl.quickLauncherFrozenAnchorLocalY = null
        }
        if (continuousPick && continuousPickReady()) {
            val panelRect = ctrl.quickLauncherPanelRect()
            if (isSelectableTouch(localX, localY, panelRect)) {
                val touchX = host.panelEnterAdjustedX(localX, panelRect)
                if (!scrollHandler.pageInteractionActive()) {
                    scrollHandler.applyEdgeAutoPage(touchX)
                    updateHighlight(
                        localX,
                        localY,
                        touchX,
                        android.os.SystemClock.uptimeMillis(),
                        haptic = true
                    )
                } else {
                    clearHighlight()
                }
            } else {
                clearHighlight()
            }
        } else if (!continuousPick) {
            clearHighlight()
        }
        host.invalidate()
        return true
    }

    fun performUpAction(
        event: MotionEvent,
        touchX: Float,
        localX: Float,
        localY: Float,
        forceSingleTap: Boolean = false,
    ): Boolean {
        if (ctrl.quickLauncherPanelController.editMode) return false
        if (ctrl.longPressMenuOpen) return false
        val panelRect = ctrl.quickLauncherPanelRect()
        if (!isSelectableTouch(localX, localY, panelRect)) return false
        val item = host.panelGridSession().highlightedQuickItem() ?: return false
        val longPress = !forceSingleTap && longPressTriggered(event)
        cancelLongPress()

        // 双击槽：仅当该格子配置了双击动作时启用，避免给所有格子引入单击延迟。
        val doubleClickAction = if (!longPress && !forceSingleTap) {
            QuickLauncherSlotAction.parseOverride(
                QuickLauncherSlotAction.payloadOf(item, QuickLauncherSlotAction.Slot.DOUBLE_CLICK),
            )?.let {
                QuickLauncherSlotAction.applyWindowMode(
                    it,
                    QuickLauncherSlotAction.modeOf(item, QuickLauncherSlotAction.Slot.DOUBLE_CLICK),
                )
            }
        } else {
            null
        }
        if (doubleClickAction != null) {
            val globalIndex = ctrl.quickLauncherPanelController.itemPageOffset +
                host.panelGridSession().highlightedIndex
            val previous = pendingSingleTap
            cancelPendingDoubleTap()
            if (previous != null && previous.globalIndex == globalIndex &&
                event.eventTime - previous.eventTime <= doubleTapWindowMs
            ) {
                return executeActionAndFinishSession(
                    doubleClickAction,
                    event,
                    localX,
                    localY,
                    confirmHaptic = false,
                )
            }
            val runnable = Runnable {
                val pending = pendingSingleTap ?: return@Runnable
                if (pending.globalIndex == globalIndex) commitPendingSingleTap(pending)
            }
            pendingSingleTap = PendingSingleTap(
                globalIndex = globalIndex,
                downTime = event.downTime,
                eventTime = event.eventTime,
                rawX = event.rawX,
                rawY = event.rawY,
                touchX = touchX,
                localX = localX,
                localY = localY,
                runnable = runnable,
            )
            host.postDelayed(runnable, doubleTapWindowMs)
            return false
        }
        cancelPendingDoubleTap()
        if (longPress) {
            val menu = item.effectiveLongPressMenuItems()
            if (menu.isNotEmpty()) {
                val anchor = host.panelGridSession().cellBounds
                    .getOrNull(host.panelGridSession().highlightedIndex)?.second
                if (anchor != null) {
                    ctrl.openLongPressMenu(
                        entries = menu,
                        anchor = anchor,
                        fromFolder = false,
                        placement = item.menuPlacement,
                    )
                    return false
                }
            }
        }
        if (!longPress) {
            val overrideAction = QuickLauncherSlotAction.parseOverride(
                QuickLauncherSlotAction.payloadOf(item, QuickLauncherSlotAction.Slot.CLICK),
            )?.let {
                QuickLauncherSlotAction.applyWindowMode(
                    it,
                    QuickLauncherSlotAction.modeOf(item, QuickLauncherSlotAction.Slot.CLICK),
                )
            }
            if (overrideAction != null) {
                return executeActionAndFinishSession(overrideAction, event, localX, localY, confirmHaptic = false)
            }
        }
        return when (item.type) {
            QuickLauncherItemType.FOLDER -> {
                val pageSize = ctrl.quickLauncherPageSize()
                val pageStart = ctrl.quickLauncherPageIndex * pageSize
                val localIdx = host.panelGridSession().highlightedIndex
                val targetGlobal = pageStart + localIdx
                ctrl.openFolder(targetGlobal)
                false
            }
            QuickLauncherItemType.ACTION -> {
                val action = QuickLauncherItemCodec.parseActionPayload(item.payload) ?: return false
                executeActionAndFinishSession(action, event, localX, localY, confirmHaptic = longPress)
            }
            else -> {
                if (longPress) {
                    host.hapticConfirmLaunch()
                }
                val launched = host.actionExecutor().launchQuickItem(
                    item,
                    host.settings(),
                    longPressArmed = longPress,
                    anchorRawX = event.rawX,
                    anchorRawY = event.rawY,
                    panelSide = host.side(),
                )
                // ⚠️ 不能拿 `launched` 当"有没有换前台"的判据：[launchQuickItem] 对 APP 类型
                // **恒定返回 false**（那个返回值的语义是"是否走了 action 直通"，不是"有没有启动"）。
                // 用它会让"从面板里点 App 跳走"这一路漏记「待恢复」，回到原应用时面板回不来。
                // APP / SHORTCUT 必然把前台交出去，所以按**条目类型**判断。
                if (item.type == QuickLauncherItemType.APP ||
                    item.type == QuickLauncherItemType.SHORTCUT
                ) {
                    ctrl.recordPinnedHiddenByLaunch()
                }
                ctrl.quickLauncherLaunchEndDeferMs = if (launched) 280L else 0L
                true
            }
        }
    }

    /** 双击窗口超时：按第一次单击的语义执行原单击动作并做会话收尾。 */
    private fun commitPendingSingleTap(pending: PendingSingleTap) {
        pendingSingleTap = null
        val synthetic = MotionEvent.obtain(
            pending.downTime,
            pending.eventTime,
            MotionEvent.ACTION_UP,
            pending.rawX,
            pending.rawY,
            0,
        )
        val launched = try {
            performUpAction(
                synthetic,
                pending.touchX,
                pending.localX,
                pending.localY,
                forceSingleTap = true,
            )
        } finally {
            synthetic.recycle()
        }
        if (launched) {
            touch.endQuickLauncherAfterLaunch(ctrl.quickLauncherLaunchEndDeferMs)
            ctrl.quickLauncherLaunchEndDeferMs = 0L
        } else if (host.gestureSession().quickLauncherPinned() &&
            host.gestureSession().panelMode() == OverlayPanelMode.QUICK_LAUNCHER
        ) {
            touch.finishGestureKeepingPinnedPanel()
        }
    }

    fun syncPressTracking(eventTime: Long) {
        val index = host.panelGridSession().highlightedIndex
        if (index >= 0) {
            if (index != ctrl.quickLauncherPressIndex) {
                scheduleLongPress(index)
            }
            ctrl.quickLauncherPressIndex = index
            ctrl.quickLauncherPressDownTime = eventTime
        } else {
            cancelLongPress()
            ctrl.quickLauncherPressIndex = -1
            ctrl.quickLauncherPressDownTime = 0L
        }
    }

    fun cancelLongPress() {
        ctrl.quickLauncherLongPressRunnable?.let { host.removeCallbacks(it) }
        ctrl.quickLauncherLongPressRunnable = null
        ctrl.quickLauncherLongPressIndex = -1
        ctrl.quickLauncherLongPressArmed = false
    }

    private fun scheduleLongPress(index: Int) {
        cancelLongPress()
        if (!longPressEligible()) return
        ctrl.quickLauncherLongPressIndex = index
        val runnable = Runnable {
            if (host.panelGridSession().highlightedIndex == ctrl.quickLauncherLongPressIndex &&
                ctrl.quickLauncherLongPressIndex >= 0
            ) {
                val item = host.panelGridSession().highlightedQuickItem()
                if (item != null && host.settings().quickLauncherDisplay.longPressMenuImmediate) {
                    val menu = item.effectiveLongPressMenuItems()
                    if (menu.isNotEmpty()) {
                        val anchor = host.panelGridSession().cellBounds
                            .getOrNull(host.panelGridSession().highlightedIndex)?.second
                        if (anchor != null) {
                            ctrl.quickLauncherLongPressArmed = false
                            ctrl.quickLauncherLongPressIndex = -1
                            ctrl.quickLauncherLongPressRunnable = null
                            host.hapticLongThreshold()
                            ctrl.openLongPressMenu(
                                entries = menu,
                                anchor = anchor,
                                fromFolder = false,
                                placement = if (host.settings().quickLauncherDisplay.longPressMenuAboveIcon) {
                                    QuickLauncherItem.MENU_PLACEMENT_ABOVE
                                } else {
                                    QuickLauncherItem.MENU_PLACEMENT_BELOW
                                },
                            )
                            return@Runnable
                        }
                    } else if (longPressEligible() &&
                        host.settings().quickLauncherDisplay.longPressDefaultImmediate
                    ) {
                        // 没有配置长按菜单的格子：独立全局开关控制到点立即执行默认长按行为（小窗启动）。
                        ctrl.quickLauncherLongPressArmed = false
                        ctrl.quickLauncherLongPressIndex = -1
                        ctrl.quickLauncherLongPressRunnable = null
                        host.hapticConfirmLaunch()
                        val launched = host.actionExecutor().launchQuickItem(
                            item,
                            host.settings(),
                            longPressArmed = true,
                            anchorRawX = ctrl.lastRawTouchX,
                            anchorRawY = ctrl.lastRawTouchY,
                            panelSide = host.side(),
                        )
                        if (item.type == QuickLauncherItemType.APP ||
                            item.type == QuickLauncherItemType.SHORTCUT
                        ) {
                            ctrl.recordPinnedHiddenByLaunch()
                        }
                        ctrl.quickLauncherLaunchEndDeferMs = if (launched) 280L else 0L
                        ctrl.quickLauncherLongPressImmediateConsumed = true
                        host.invalidate()
                        return@Runnable
                    }
                }
                ctrl.quickLauncherLongPressArmed = true
                host.hapticLongThreshold()
                host.invalidate()
            }
        }
        ctrl.quickLauncherLongPressRunnable = runnable
        host.postDelayed(runnable, host.settings().effectiveLongPressDurationMs().toLong())
    }

    private fun longPressEligible(): Boolean {
        val item = host.panelGridSession().highlightedQuickItem() ?: return false
        // 配了长按菜单的格子：长按必须能被识别，不再依赖全局「长按开小窗」是否开启。
        if (QuickLauncherSlotAction.hasLongPressMenu(item)) return true
        if (item.type != QuickLauncherItemType.APP && item.type != QuickLauncherItemType.SHORTCUT) return false
        return host.settings().freeWindowEnabled && host.settings().resolvedLaunchPolicy().usesLongPress()
    }

    internal fun longPressTriggered(event: MotionEvent): Boolean {
        if (ctrl.quickLauncherLongPressArmed) return true
        if (!longPressEligible()) {
            return false
        }
        if (ctrl.quickLauncherPressIndex < 0 ||
            ctrl.quickLauncherPressIndex != host.panelGridSession().highlightedIndex
        ) {
            return false
        }
        return event.eventTime - ctrl.quickLauncherPressDownTime >= host.settings().effectiveLongPressDurationMs()
    }

    private fun edgeProjectedX(localY: Float): Float {
        val rowCells = host.panelGridSession().cellBounds.filter { (_, rect) ->
            localY >= rect.top && localY <= rect.bottom
        }
        if (rowCells.isEmpty()) return host.panelContentRect().centerX()
        return when (host.side()) {
            PanelSide.LEFT, PanelSide.BOTTOM, PanelSide.TOP -> rowCells.minByOrNull { it.second.left }?.second?.centerX()
                ?: host.panelContentRect().centerX()
            PanelSide.RIGHT -> rowCells.maxByOrNull { it.second.right }?.second?.centerX()
                ?: host.panelContentRect().centerX()
        }
    }

    private fun isInApproachZone(localX: Float, panelRect: RectF): Boolean {
        val trigger = host.activeTriggerZoneRect()
        return when (host.side()) {
            PanelSide.LEFT, PanelSide.BOTTOM, PanelSide.TOP -> localX >= trigger.right && localX <= panelRect.left
            PanelSide.RIGHT -> localX <= trigger.left && localX >= panelRect.right
        }
    }

    private fun shouldFreezeAnchor(): Boolean =
        host.gestureSession().panelMode() == OverlayPanelMode.QUICK_LAUNCHER

    /** 图标上划/下划触发的覆盖动作；未配置该方向槽位时返回 false。 */
    fun performSwipeAction(
        item: com.slideindex.app.launcher.QuickLauncherItem,
        slot: QuickLauncherSlotAction.Slot,
        event: MotionEvent,
        localX: Float,
        localY: Float,
    ): Boolean {
        val action = QuickLauncherSlotAction.parseOverride(
            QuickLauncherSlotAction.payloadOf(item, slot),
        )?.let { QuickLauncherSlotAction.applyWindowMode(it, QuickLauncherSlotAction.modeOf(item, slot)) }
            ?: return false
        return executeActionAndFinishSession(action, event, localX, localY, confirmHaptic = true)
    }

    private fun executeActionAndFinishSession(
        action: com.slideindex.app.gesture.GestureAction,
        event: MotionEvent,
        localX: Float,
        localY: Float,
        confirmHaptic: Boolean,
    ): Boolean {
        val sessionEnds = host.gestureSession().performQuickLauncherAction(
            action,
            localX,
            localY,
            event.rawX,
            event.rawY,
            confirmHaptic = confirmHaptic
        )
        // 钉住：不换前台的动作执行完不收起面板，才能一连按好几个；会换前台的照旧收起。
        if (sessionEnds &&
            host.gestureSession().quickLauncherPinned() &&
            !action.opensSomething()
        ) {
            return false
        }
        if (sessionEnds && action.opensSomething()) {
            ctrl.recordPinnedHiddenByLaunch()
        }
        return sessionEnds
    }
}
