package com.slideindex.app.overlay

import android.graphics.RectF
import android.view.MotionEvent
import com.slideindex.app.diagnostic.EdgeDiag
import com.slideindex.app.service.QuickLauncherAddTrampoline

internal class QuickLauncherTouchHandler(
    internal val ctrl: QuickLauncherOverlayController
) {
    internal val host get() = ctrl.host
    internal val pickResolver = QuickLauncherPickResolver(this)
    internal val scrollHandler = QuickLauncherScrollHandler(this)
    internal val managementHandler = QuickLauncherManagementTouchHandler(this)
    private var lastToolbarSwitchHoverTime: Long = 0L
    /** 图标上划/下划手势的起点格子；-1 表示本次手势未落在格子上。 */
    private var swipeStartGlobalIndex: Int = -1
    private var swipeStartX: Float = 0f
    private var swipeStartY: Float = 0f
    private var swipeConsumed: Boolean = false
    /** 本次手势是否已因位移超过触摸容差而取消长按，避免轻点抖动误触长按。 */
    private var longPressSlopCancelled: Boolean = false
    private var recentsToolbarArmed: QuickLauncherPanelToolbar.ToolbarAction? = null
    /** 后台应用模式下从面板外按下退回快速启动器后，吞掉本次手势剩余的 MOVE/UP，避免被当成"点面板外"关闭面板。 */
    private var recentsExitSwipeSwallow: Boolean = false

    fun handleTouch(event: MotionEvent, localX: Float, localY: Float): Boolean {
        if (ctrl.quickLauncherExiting) return true
        if (recentsExitSwipeSwallow) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                recentsExitSwipeSwallow = false
            }
            return true
        }
        if (ctrl.longPressMenuOpen) {
            return ctrl.handleLongPressMenuTouch(event, localX, localY) { entry ->
                val action = QuickLauncherSlotAction.parseOverride(entry.actionPayload)
                    ?.let { QuickLauncherSlotAction.applyWindowMode(it, entry.launchMode) }
                if (action != null) {
                    host.gestureSession().performQuickLauncherAction(
                        action,
                        localX,
                        localY,
                        event.rawX,
                        event.rawY,
                        confirmHaptic = true,
                    )
                }
                // 点击菜单项执行后面板收起。
                endQuickLauncherAfterLaunch(ctrl.quickLauncherLaunchEndDeferMs)
                ctrl.quickLauncherLaunchEndDeferMs = 0L
            }
        }
        ctrl.lastRawTouchX = event.rawX
        ctrl.lastRawTouchY = event.rawY
        if (ctrl.quickLauncherLongPressImmediateConsumed) {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                ctrl.quickLauncherLongPressImmediateConsumed = false
                endQuickLauncherAfterLaunch(ctrl.quickLauncherLaunchEndDeferMs)
                ctrl.quickLauncherLaunchEndDeferMs = 0L
            }
            return true
        }
        val panelRect = ctrl.quickLauncherPanelRect()
        val contentRect = ctrl.quickLauncherPanelController.combinedContentRect(panelRect)
        val touchX = host.panelEnterAdjustedX(localX, contentRect)
        // 亮度/音量条面板：位于快速启动器面板上方，区域内手势单独消费，
        // 不触发面板翻页、格子选择或关闭（后台应用模式下同样可用）。
        if (ctrl.volumeBrightnessPanel.handleTouch(event, touchX, localY, panelRect)) {
            return true
        }
        // 后台应用模式：工具栏按钮仍由快速启动器处理（返回/关闭），其余触摸交给嵌入的任务切换器。
        if (ctrl.quickLauncherRecentsMode) {
            return handleRecentsModeTouch(event, touchX, localX, localY, panelRect)
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            swipeConsumed = false
            swipeStartGlobalIndex = -1
            ctrl.quickLauncherPageSwipeStartX = touchX
            ctrl.quickLauncherPageSwipeStartY = localY
            val toolbarDown = ctrl.quickLauncherPanelController.toolbarContains(touchX, localY)
            ctrl.quickLauncherToolbarTouchActive = toolbarDown
            managementHandler.beginGesture(toolbarDown)
        }
        val toolbarTouchThisGesture = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val armed = ctrl.quickLauncherToolbarTouchActive
                ctrl.quickLauncherToolbarTouchActive = false
                armed
            }
            else -> ctrl.quickLauncherToolbarTouchActive
        }
        // 「长按空白进编辑」已经生效时，这次松手不能再当成"点空白 → 关闭面板"。
        // 判定放在后面（子面板/翻页快照释放等各自的短路径之后），否则会连它们的收尾一起吃掉。
        val blankLongPressConsumed = event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        val continuousPick = host.gestureSession().quickLauncherContinuousPickActive()
        EdgeDiag.log(
            "qlTouch",
            "面板收到触摸 action=${MotionEvent.actionToString(event.actionMasked)} " + // i18n-ignore
                "continuousPick=$continuousPick 高亮=${host.panelGridSession().highlightedIndex} " + // i18n-ignore
                "local=($localX,$localY) adjustedX=$touchX"
        )
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            if (ctrl.folderOpen && ctrl.folderHandler.consumePageRelease()) {
                return true
            }
            if (!continuousPick && scrollHandler.consumePageRelease()) {
                return true
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            scrollHandler.cancelPageSnapAnimation()
            ctrl.quickLauncherPageChangedThisGesture = false
            ctrl.quickLauncherPageDragOffset = 0f
            ctrl.quickLauncherPageSwipeLocked = false
            ctrl.quickLauncherEdgePageZone = 0
            ctrl.quickLauncherEdgeAutoPageSeeded = false
            if (!host.gestureSession().isMoveTimeActionLocked()) {
                ctrl.quickLauncherOpeningGestureActive = false
            }
            ctrl.quickLauncherPageSwipeStartX = touchX
            ctrl.quickLauncherPageSwipeStartY = localY
            ctrl.quickLauncherPageSwipeTracking = ctrl.quickLauncherPageCount > 1 &&
                host.panelContentRect().contains(touchX, localY)
        }
        val tapGesture = (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL) &&
            managementHandler.isTapGesture(touchX, localY)
        val toolbarCommitAllowed = managementHandler.toolbarCommitAllowed()
        if (ctrl.folderOpen || ctrl.folderGestureActive) {
            if (ctrl.folderHandler.handleTouch(event, touchX, localX, localY)) {
                return true
            }
        }
        if (!continuousPick && managementHandler.handleManagementTouch(
                event,
                touchX,
                localY,
                panelRect,
                tapGesture = tapGesture,
                toolbarCommitAllowed = toolbarCommitAllowed
            )
        ) {
            return true
        }
        if (ctrl.quickLauncherPanelController.editMode && !continuousPick) {
            if (ctrl.quickLauncherPanelController.isDragging()) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    host.invalidate()
                }
                return true
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (continuousPick) {
                    if (pickResolver.continuousPickReady() &&
                        pickResolver.isSelectableTouch(localX, localY, panelRect)
                    ) {
                        pickResolver.updateHighlight(
                            localX,
                            localY,
                            touchX,
                            event.eventTime,
                            haptic = true
                        )
                    }
                    host.invalidate()
                    return true
                }
                if (ctrl.quickLauncherPanelController.editMode) {
                    // 面板外：点一下直接退出编辑态；面板内空白：长按退出（与"长按空白进编辑"互为开关）。
                    // 以前这里什么都不做：编辑态下点哪儿都没反应，用户会觉得"整个屏幕都变成了面板"；
                    // 顶栏被藏（例如添加页标志残留）时更是连 ✓ 都没有，只剩返回键一条路。
                    if (!panelRect.contains(touchX, localY)) {
                        ctrl.quickLauncherPanelController.setEditMode(false)
                    } else {
                        ctrl.scheduleBlankLongPress(event.eventTime, enterEditMode = false)
                    }
                    host.invalidate()
                    return true
                }
                if (!pickResolver.isSelectableTouch(localX, localY, panelRect)) {
                    endQuickLauncherSessionAnimated()
                    host.invalidate()
                    return true
                }
                host.panelGridSession().updateHighlight(touchX, localY)
                // 双击窗口内按下另一个格子/空白：立即结算上次待判定的单击，避免单击丢失。
                val pendingIndex = pickResolver.pendingDoubleTapIndex()
                if (pendingIndex >= 0) {
                    val downIndex = ctrl.quickLauncherPanelController.itemPageOffset +
                        host.panelGridSession().highlightedIndex
                    if (downIndex >= 0 && downIndex != pendingIndex) {
                        pickResolver.flushPendingDoubleTap()
                    } else if (downIndex < 0) {
                        pickResolver.cancelPendingDoubleTap()
                    }
                }
                pickResolver.syncPressTracking(event.eventTime)
                if (host.panelGridSession().highlightedIndex >= 0) {
                    host.hapticTick()
                    swipeStartGlobalIndex = ctrl.quickLauncherPanelController.itemPageOffset + host.panelGridSession().highlightedIndex
                    swipeStartX = localX
                    swipeStartY = localY
                    longPressSlopCancelled = false
                } else {
                    // 空白处（没有任何格子被高亮）：起长按计时。到点进编辑态，
                    // 短按松手仍是原来的"关闭面板"（见 ACTION_UP 分支）。
                    ctrl.scheduleBlankLongPress(event.eventTime)
                }
                host.invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                // 触摸容差位移后取消长按计时：单击时手指轻微漂移不再被判成长按
                // （上划/下划槽仍按各自 24dp 阈值独立判定）。
                if (!longPressSlopCancelled && swipeStartGlobalIndex >= 0) {
                    val dx = localX - swipeStartX
                    val dy = localY - swipeStartY
                    val slop = host.dp(8f)
                    if (dx * dx + dy * dy > slop * slop) {
                        longPressSlopCancelled = true
                        pickResolver.cancelLongPress()
                    }
                }
                // 图标上划/下划：只有配置了该方向槽位才拦截，且必须早于横滑翻页方向锁；
                // 未配置时完全沿用原手势（横滑翻页、高亮移动、长按开小窗均不受影响）。
                if (!swipeConsumed && swipeStartGlobalIndex >= 0 &&
                    !ctrl.quickLauncherPageSwipeLocked &&
                    !continuousPick &&
                    !ctrl.quickLauncherPanelController.editMode
                ) {
                    val dx = localX - swipeStartX
                    val dy = localY - swipeStartY
                    val threshold = host.dp(24f)
                    if (kotlin.math.abs(dy) > threshold &&
                        kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.25f
                    ) {
                        val item = ctrl.quickLauncherPanelController.workingItems().getOrNull(swipeStartGlobalIndex)
                        val slot = if (dy < 0) {
                            QuickLauncherSlotAction.Slot.SWIPE_UP
                        } else {
                            QuickLauncherSlotAction.Slot.SWIPE_DOWN
                        }
                        val swipeMenu = slot == QuickLauncherSlotAction.Slot.SWIPE_UP &&
                            item?.effectiveLongPressMenuItems()?.isNotEmpty() == true
                        if (item != null && (QuickLauncherSlotAction.hasPayload(item, slot) || swipeMenu)) {
                            swipeConsumed = true
                            pickResolver.cancelLongPress()
                            ctrl.cancelBlankLongPress()
                            // 菜单锚点取起划格子的矩形，必须在清高亮之前读取。
                            val localIndex = swipeStartGlobalIndex - ctrl.quickLauncherPanelController.itemPageOffset
                            val anchor = if (swipeMenu) {
                                host.panelGridSession().cellBounds.getOrNull(localIndex)?.second
                            } else null
                            pickResolver.clearHighlight()
                            val launched = pickResolver.performSwipeAction(item, slot, event, localX, localY, anchor)
                            if (launched) endQuickLauncherAfterLaunch(ctrl.quickLauncherLaunchEndDeferMs)
                            ctrl.quickLauncherLaunchEndDeferMs = 0L
                            host.invalidate()
                            return true
                        }
                    }
                }
                if (continuousPick && pickResolver.continuousPickReady()) {
                    ctrl.quickLauncherOpeningGestureActive = false
                }
                // 只有移动超过 10dp 才算"不是按住空白"，避免长按时手指的细微抖动把计时取消掉。
                if (ctrl.quickLauncherBlankPressDownTime > 0L) {
                    val dx = localX - ctrl.quickLauncherPageSwipeStartX
                    val dy = localY - ctrl.quickLauncherPageSwipeStartY
                    val slop = host.dp(10f)
                    if (dx * dx + dy * dy > slop * slop) {
                        ctrl.cancelBlankLongPress()
                    }
                }
                if (host.gestureSession().isMoveTimeActionLocked()) {
                    ctrl.quickLauncherPageSwipeStartX = touchX
                    ctrl.quickLauncherPageSwipeStartY = localY
                    ctrl.quickLauncherPageSwipeLocked = false
                }
                if (scrollHandler.consumePageSwipeMove(touchX, localY)) {
                    host.invalidate()
                    return true
                }
                if (host.gestureSession().isMoveTimeActionLocked() && !continuousPick) {
                    if (pickResolver.updateEdgeTracking(event.rawY, localX, localY)) return true
                    return true
                }
                if (ctrl.quickLauncherOpeningGestureActive &&
                    host.gestureSession().isMoveTimeActionLocked() &&
                    !continuousPick
                ) {
                    host.invalidate()
                    return true
                }
                if (pickResolver.updateEdgeTracking(event.rawY, localX, localY)) return true
                if (continuousPick) {
                    if (!pickResolver.continuousPickReady()) {
                        host.invalidate()
                        return true
                    }
                    if (ctrl.quickLauncherPanelController.toolbarContains(touchX, localY)) {
                        pickResolver.clearHighlight()
                        val action = ctrl.quickLauncherPanelController.resolveToolbarAction(touchX, localY, panelRect)
                        if (action == QuickLauncherPanelToolbar.ToolbarAction.SWITCH) {
                            val now = event.eventTime
                            if (now - lastToolbarSwitchHoverTime > 500L) {
                                lastToolbarSwitchHoverTime = now
                                ctrl.switchToNextPanel()
                                host.invalidate()
                                return true
                            }
                        }
                        host.invalidate()
                        return true
                    }
                    if (scrollHandler.pageInteractionActive()) {
                        host.invalidate()
                        return true
                    }
                    if (!pickResolver.isSelectableTouch(localX, localY, panelRect)) {
                        pickResolver.clearHighlight()
                        host.invalidate()
                        return true
                    }
                    scrollHandler.applyEdgeAutoPage(touchX)
                    pickResolver.updateHighlight(localX, localY, touchX, event.eventTime, haptic = true)
                    host.invalidate()
                    return true
                }
                val prev = host.panelGridSession().highlightedIndex
                if (pickResolver.isSelectableTouch(localX, localY, panelRect)) {
                    host.panelGridSession().updateHighlight(touchX, localY)
                    if (host.panelGridSession().highlightedIndex != prev) {
                        pickResolver.syncPressTracking(event.eventTime)
                    }
                    if (host.panelGridSession().highlightedIndex != prev &&
                        host.panelGridSession().highlightedIndex >= 0
                    ) {
                        host.hapticTick()
                    }
                } else {
                    pickResolver.clearHighlight()
                }
                host.invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (swipeConsumed) {
                    swipeConsumed = false
                    swipeStartGlobalIndex = -1
                    ctrl.quickLauncherOpeningGestureActive = false
                    ctrl.quickLauncherPageSwipeTracking = false
                    ctrl.quickLauncherPageSwipeLocked = false
                    ctrl.quickLauncherPageChangedThisGesture = false
                    host.invalidate()
                    return true
                }
                // 长按空白进编辑已经消费掉这次手势 → 只收尾，不关闭面板。
                if (blankLongPressConsumed && ctrl.consumeBlankLongPress()) {
                    ctrl.quickLauncherOpeningGestureActive = false
                    ctrl.quickLauncherPageSwipeTracking = false
                    ctrl.quickLauncherPageSwipeLocked = false
                    ctrl.quickLauncherPageChangedThisGesture = false
                    host.invalidate()
                    return true
                }
                if (host.gestureSession().releaseImmediateGestureLock()) {
                    ctrl.quickLauncherOpeningGestureActive = false
                    host.onInitiatingEdgeGestureReleased()
                    // 默认返回路线下不再为了收 Back 去抢窗口焦点，否则底层输入框的 IME
                    // 会话会被系统结束，撤销/重做也随之失效。只有确实走旧版注入键、
                    // 且当前不是钉住/连续选择时，才会用 ALT_FOCUSABLE_IM 可聚焦兜底。
                    ctrl.syncLegacyBackFocusIfNeeded()
                    host.invalidate()
                    return true
                }
                ctrl.quickLauncherOpeningGestureActive = false
                if (continuousPick) {
                    if (ctrl.quickLauncherPageSwipeLocked) {
                        scrollHandler.finishPageDrag()
                        ctrl.quickLauncherPageSwipeLocked = false
                        ctrl.quickLauncherPageSwipeTracking = false
                        ctrl.quickLauncherPageChangedThisGesture = false
                        host.invalidate()
                        return true
                    }
                    if (ctrl.quickLauncherPageSnapMotion.isRunning) {
                        host.invalidate()
                        return true
                    }
                    if (managementHandler.tryCommitToolbarOnContinuousPickUp(touchX, localY, panelRect)) {
                        host.gestureSession().clearQuickLauncherContinuousPick()
                        host.gestureSession().finishLeaveOpenFingerTracking()
                        host.notifyPresentationTouchRequirementChanged()
                        host.onInitiatingEdgeGestureReleased()
                        // 这里同样不抢窗口焦点，避免把刚拉起的添加页搜索框的 IME 抢走。
                        ctrl.syncLegacyBackFocusIfNeeded()
                        ctrl.quickLauncherPageSwipeLocked = false
                        ctrl.quickLauncherPageChangedThisGesture = false
                        host.invalidate()
                        return true
                    }
                    if (pickResolver.continuousPickReady() &&
                        pickResolver.isSelectableTouch(localX, localY, panelRect)
                    ) {
                        pickResolver.updateHighlight(localX, localY, touchX, event.eventTime, haptic = false)
                        val panelModeBeforeAction = host.gestureSession().panelMode()
                        val launchedApp = host.panelGridSession().highlightedIndex >= 0 &&
                            pickResolver.performUpAction(event, touchX, localX, localY)
                        val waitingForDoubleTap = pickResolver.doubleTapWaiting
                        val isHeaderArea = ctrl.quickLauncherHeaderHeight > 0f &&
                            localY >= panelRect.top && localY <= panelRect.top + ctrl.quickLauncherHeaderHeight &&
                            localX >= panelRect.left && localX <= panelRect.right
                        if (launchedApp) {
                            endQuickLauncherAfterLaunch(ctrl.quickLauncherLaunchEndDeferMs)
                            ctrl.quickLauncherLaunchEndDeferMs = 0L
                        } else if (!waitingForDoubleTap && !ctrl.quickLauncherPanelController.editMode &&
                            !ctrl.quickLauncherOverlayDialogHost.isShowing &&
                            host.panelGridSession().highlightedIndex < 0 &&
                            !toolbarTouchThisGesture &&
                            !isHeaderArea &&
                            host.gestureSession().panelMode() == panelModeBeforeAction
                        ) {
                            endQuickLauncherSessionAnimated()
                        } else if (!waitingForDoubleTap &&
                            host.gestureSession().quickLauncherPinned() &&
                            host.gestureSession().panelMode() == OverlayPanelMode.QUICK_LAUNCHER
                        ) {
                            // 钉住：条目已经执行（面板要留下），这里把手势收尾掉 —— 面板才进入
                            // 「钉住空闲态」，窗口也才会缩到面板矩形。
                            finishGestureKeepingPinnedPanel()
                        }
                    } else if (!ctrl.quickLauncherPanelController.editMode &&
                        !ctrl.quickLauncherOverlayDialogHost.isShowing &&
                        !toolbarTouchThisGesture &&
                        ctrl.quickLauncherPageSnapMotion.isRunning != true
                    ) {
                        endQuickLauncherSessionAnimated()
                    }
                    ctrl.quickLauncherPageSwipeLocked = false
                    ctrl.quickLauncherPageChangedThisGesture = false
                    host.invalidate()
                    return true
                }
                if (ctrl.quickLauncherPageSwipeLocked) {
                    scrollHandler.finishPageDrag()
                    ctrl.quickLauncherPageSwipeLocked = false
                    ctrl.quickLauncherPageSwipeTracking = false
                    ctrl.quickLauncherPageChangedThisGesture = false
                    host.invalidate()
                    return true
                }
                if (ctrl.quickLauncherPageSnapMotion.isRunning) {
                    host.invalidate()
                    return true
                }
                if (pickResolver.isSelectableTouch(localX, localY, panelRect)) {
                    host.panelGridSession().updateHighlight(touchX, localY)
                } else {
                    pickResolver.clearHighlight()
                }
                val isHeaderArea = ctrl.quickLauncherHeaderHeight > 0f &&
                    localY >= panelRect.top && localY <= panelRect.top + ctrl.quickLauncherHeaderHeight &&
                    localX >= panelRect.left && localX <= panelRect.right
                val panelModeBeforeAction = host.gestureSession().panelMode()
                val launchedApp = !ctrl.quickLauncherPageChangedThisGesture &&
                    pickResolver.performUpAction(event, touchX, localX, localY)
                val waitingForDoubleTap = pickResolver.doubleTapWaiting
                if (launchedApp) {
                    endQuickLauncherAfterLaunch(ctrl.quickLauncherLaunchEndDeferMs)
                    ctrl.quickLauncherLaunchEndDeferMs = 0L
                } else if (!waitingForDoubleTap && !ctrl.quickLauncherPanelController.editMode &&
                    !ctrl.quickLauncherOverlayDialogHost.isShowing &&
                    host.panelGridSession().highlightedIndex < 0 &&
                    !ctrl.quickLauncherPageChangedThisGesture &&
                    !toolbarTouchThisGesture &&
                    !isHeaderArea &&
                    host.gestureSession().panelMode() == panelModeBeforeAction
                ) {
                    endQuickLauncherSessionAnimated()
                } else if (!waitingForDoubleTap &&
                    host.gestureSession().quickLauncherPinned() &&
                    host.gestureSession().panelMode() == OverlayPanelMode.QUICK_LAUNCHER
                ) {
                    // 钉住 + 松手触发：条目执行完面板留下，手势必须收尾（否则窗口不会缩）。
                    finishGestureKeepingPinnedPanel()
                }
                ctrl.quickLauncherPageSwipeTracking = false
                ctrl.quickLauncherPageSwipeLocked = false
                ctrl.quickLauncherPageChangedThisGesture = false
                return true
            }
        }
        return false
    }

    fun applyEditDragAutoPage(touchX: Float, panelRect: RectF): Boolean =
        scrollHandler.applyEditDragAutoPage(touchX, panelRect)

    /**
     * 钉住态的手势收尾：面板留在屏上，但手指跟踪必须结束。
     *
     * 这是「窗口缩到面板矩形」的前提：[GestureSession.quickLauncherPinnedIdle] 要求 `!active`；
     * 只清面板状态而不清 active，会让面板一直停在"手势进行中"，全屏窗也就一直盖着整屏。
     */
    internal fun finishGestureKeepingPinnedPanel() {
        host.gestureSession().clearQuickLauncherContinuousPick()
        host.gestureSession().finishLeaveOpenFingerTracking()
        host.notifyPresentationTouchRequirementChanged()
        host.invalidate()
    }

    /** 后台应用模式触摸：工具栏按钮走工具栏提交，其余全部交给嵌入的任务切换器。 */
    private fun handleRecentsModeTouch(
        event: MotionEvent,
        touchX: Float,
        localX: Float,
        localY: Float,
        panelRect: RectF,
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val action = ctrl.quickLauncherPanelController.resolveToolbarAction(touchX, localY, panelRect)
                if (action != null) {
                    recentsToolbarArmed = action
                    ctrl.quickLauncherPanelController.armToolbarAction(action)
                    // 标题胶囊（SWITCH）同样支持长按切面板与拖动移动面板，行为与普通模式一致。
                    if (action == QuickLauncherPanelToolbar.ToolbarAction.SWITCH) {
                        ctrl.quickLauncherPanelController.onCapsuleDown(touchX, localY)
                    }
                    return true
                }
                recentsToolbarArmed = null
                // 返回手势（从屏幕边缘向内划）或面板外触摸：从后台应用退回快速启动器面板，
                // 不能让事件漏给下层应用（那会变成返回桌面/关掉下面的 App）。
                if (!panelRect.contains(touchX, localY)) {
                    recentsExitSwipeSwallow = true
                    ctrl.setRecentsMode(false)
                    host.invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val armed = recentsToolbarArmed
                if (armed == QuickLauncherPanelToolbar.ToolbarAction.SWITCH) {
                    if (ctrl.quickLauncherPanelController.onCapsuleMove(touchX, localY)) {
                        host.invalidate()
                    }
                    return true
                }
                if (armed != null) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val armed = recentsToolbarArmed
                recentsToolbarArmed = null
                if (armed == QuickLauncherPanelToolbar.ToolbarAction.SWITCH) {
                    ctrl.quickLauncherPanelController.onCapsuleUp()
                    ctrl.quickLauncherPanelController.armToolbarAction(null)
                    host.invalidate()
                    return true
                }
                if (armed != null) {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        ctrl.quickLauncherPanelController.commitToolbarAtRelease(
                            localX = touchX,
                            localY = localY,
                            panelRect = panelRect,
                            tapGesture = true,
                            toolbarCommitAllowed = true,
                            allowSlideRelease = false,
                        )
                    } else {
                        ctrl.quickLauncherPanelController.armToolbarAction(null)
                    }
                    return true
                }
            }
        }
        return host.handleEmbeddedTaskSwitcherTouch(event, localX, localY)
    }

    internal fun endQuickLauncherAfterLaunch(deferMs: Long) {
        if (deferMs > 0L) {
            host.postDelayed({ host.gestureSession().endSession() }, deferMs)
        } else {
            host.post { host.gestureSession().endSession() }
        }
    }

    private fun endQuickLauncherSessionAnimated() {
        pickResolver.cancelPendingDoubleTap()
        EdgeDiag.logStack("qlTouch", "endQuickLauncherSessionAnimated：关闭快速启动器面板") // i18n-ignore
        // 钉住：点面板外 / 面板空白处**不再收起面板**（这正是「钉住」的定义之一）。
        // 但必须把手指跟踪收尾掉 —— 否则会话一直 active，面板永远进不了「钉住空闲态」，
        // 窗口也就不会缩到面板矩形（表现为"面板外点不到下面的应用"）。
        if (host.gestureSession().quickLauncherPinned()) {
            EdgeDiag.log("qlTouch", "钉住面板：保留面板，仅收尾手指跟踪") // i18n-ignore
            finishGestureKeepingPinnedPanel()
            return
        }
        if (ctrl.quickLauncherExiting) return
        if (host.gestureSession().panelMode() != OverlayPanelMode.QUICK_LAUNCHER) {
            host.gestureSession().endSession()
            return
        }
        ctrl.quickLauncherExiting = true
        host.notifyPresentationTouchRequirementChanged()
        host.startPanelExitAnimation {
            ctrl.quickLauncherExiting = false
            host.gestureSession().endSession()
        }
    }
}
