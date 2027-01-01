package com.slideindex.app.overlay

import com.slideindex.app.gesture.GestureAction
import com.slideindex.app.gesture.GestureActionType
import com.slideindex.app.gesture.LaunchWindowMode
import com.slideindex.app.launcher.QuickLauncherItem
import com.slideindex.app.launcher.QuickLauncherItemCodec

/**
 * 快速启动器格子的四槽动作解析与窗口模式映射。
 *
 * 与小组件面板格子配置页共用 [QuickLauncherItemCodec] 的动作编码和
 * `LAUNCH_MODE_*` 三档窗口模式；任意槽位未配置覆盖时返回 null，由调用方回退原行为。
 */
internal object QuickLauncherSlotAction {
    enum class Slot {
        CLICK, LONG_PRESS, SWIPE_UP, SWIPE_DOWN, DOUBLE_CLICK,
    }

    fun payloadOf(item: QuickLauncherItem, slot: Slot): String = when (slot) {
        Slot.CLICK -> item.clickActionPayload
        Slot.LONG_PRESS -> item.longPressActionPayload
        Slot.SWIPE_UP -> item.swipeUpActionPayload
        Slot.SWIPE_DOWN -> item.swipeDownActionPayload
        Slot.DOUBLE_CLICK -> item.doubleClickActionPayload
    }

    fun modeOf(item: QuickLauncherItem, slot: Slot): Int = when (slot) {
        Slot.CLICK -> item.clickLaunchMode
        Slot.LONG_PRESS -> item.longPressLaunchMode
        Slot.SWIPE_UP -> item.swipeUpLaunchMode
        Slot.SWIPE_DOWN -> item.swipeDownLaunchMode
        Slot.DOUBLE_CLICK -> item.doubleClickLaunchMode
    }

    fun hasPayload(item: QuickLauncherItem, slot: Slot): Boolean =
        payloadOf(item, slot).isNotBlank()

    /** 格子是否配置了上划菜单（字段名沿用 old longPressMenuItems）。 */
    fun hasLongPressMenu(item: QuickLauncherItem): Boolean =
        item.effectiveLongPressMenuItems().isNotEmpty()

    fun parseOverride(rawPayload: String): GestureAction? {
        if (rawPayload.isBlank()) return null
        QuickLauncherItemCodec.parseActionPayload(rawPayload)?.let { return it }
        return rawPayload.toIntOrNull()?.let { id ->
            runCatching {
                GestureAction.from(GestureActionType.fromId(id), "")
            }.getOrNull()
        }
    }

    /** 把格子槽的窗口模式写进启动动作；非启动应用动作不受影响。 */
    fun applyWindowMode(action: GestureAction, mode: Int): GestureAction {
        if (action !is GestureAction.LaunchApp) return action
        return when (mode) {
            QuickLauncherItem.LAUNCH_MODE_FULLSCREEN ->
                action.copy(windowMode = LaunchWindowMode.ALWAYS_FULLSCREEN)
            QuickLauncherItem.LAUNCH_MODE_FREEFORM ->
                action.copy(windowMode = LaunchWindowMode.ALWAYS_FREE_WINDOW)
            else -> action.copy(windowMode = LaunchWindowMode.FOLLOW_GLOBAL)
        }
    }

    /** 固定全屏模式不受长按开小窗影响；其余沿用当前手势的长按状态。 */
    fun effectiveLongPressArmed(mode: Int, longPressArmed: Boolean): Boolean =
        mode != QuickLauncherItem.LAUNCH_MODE_FULLSCREEN && longPressArmed
}
