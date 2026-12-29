package com.slideindex.app.ui.quicklauncher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slideindex.app.R
import com.slideindex.app.activity.ActivityShortcut
import com.slideindex.app.gesture.ActionPickerCatalogPolicy
import com.slideindex.app.gesture.GestureAction
import com.slideindex.app.gesture.GestureTriggerType
import com.slideindex.app.gesture.SlotPickerKind
import com.slideindex.app.shell.ShellCommand
import com.slideindex.app.ui.GestureActionPickerScreen
import com.slideindex.app.ui.GestureExecuteShellCommandScreen
import com.slideindex.app.ui.picker.ActivityShortcutPickActivityScreen
import com.slideindex.app.ui.picker.ActivityShortcutPickAppScreen
import com.slideindex.app.ui.picker.MyShortcutsFolderScreen
import com.slideindex.app.ui.picker.PresetShortcutsFolderScreen

private sealed interface BarPickSubPage {
    data object Picker : BarPickSubPage
    data object MyShortcuts : BarPickSubPage
    data object PresetShortcuts : BarPickSubPage
    data object PickApp : BarPickSubPage
    data class PickActivity(val packageName: String) : BarPickSubPage
    data class ShellCommand(val initialCommand: String) : BarPickSubPage
}

/**
 * 条面板「双击动作」选择页：复用与格子配置页一致的动作选择器与子页路由，
 * 选中后回调 [onSelect]，清空动作时回调 [GestureAction.None]。
 */
@Composable
internal fun BarDoubleTapActionPicker(
    current: GestureAction,
    activityShortcuts: List<ActivityShortcut>,
    shellCommands: List<ShellCommand>,
    onSelect: (GestureAction) -> Unit,
    onDismiss: () -> Unit,
) {
    var subPage by remember { mutableStateOf<BarPickSubPage>(BarPickSubPage.Picker) }
    fun commit(action: GestureAction) {
        onSelect(action)
        onDismiss()
    }
    when (val page = subPage) {
        BarPickSubPage.Picker -> GestureActionPickerScreen(
            trigger = GestureTriggerType.SHORT_SINGLE_TAP,
            current = current,
            catalogPolicy = ActionPickerCatalogPolicy.Slot(SlotPickerKind.OverlayTap),
            onDismiss = onDismiss,
            onSelect = ::commit,
            onOpenMyShortcuts = { subPage = BarPickSubPage.MyShortcuts },
            onOpenPresetShortcuts = { subPage = BarPickSubPage.PresetShortcuts },
            onOpenPickApp = { subPage = BarPickSubPage.PickApp },
            onOpenExecuteShellCommand = { subPage = BarPickSubPage.ShellCommand(it) },
        )
        BarPickSubPage.MyShortcuts -> MyShortcutsFolderScreen(
            activityShortcuts = activityShortcuts,
            onBack = { subPage = BarPickSubPage.Picker },
            onBrowseNewShortcut = { subPage = BarPickSubPage.PickApp },
            currentAction = current,
            onSelectRadio = ::commit,
        )
        BarPickSubPage.PresetShortcuts -> PresetShortcutsFolderScreen(
            onBack = { subPage = BarPickSubPage.Picker },
            currentAction = current,
            onSelectRadio = ::commit,
        )
        BarPickSubPage.PickApp -> ActivityShortcutPickAppScreen(
            onBack = { subPage = BarPickSubPage.Picker },
            onSelectApp = { app -> subPage = BarPickSubPage.PickActivity(app.packageName) },
            titleResId = R.string.quick_launcher_bar_double_tap_action_pick,
        )
        is BarPickSubPage.PickActivity -> ActivityShortcutPickActivityScreen(
            packageName = page.packageName,
            onBack = { subPage = BarPickSubPage.PickApp },
            onSelectActivity = { activity ->
                commit(
                    GestureAction.LaunchShortcut.component(
                        "${activity.packageName}/${activity.className}",
                        activity.label,
                    )
                )
            },
        )
        is BarPickSubPage.ShellCommand -> GestureExecuteShellCommandScreen(
            initialCommand = page.initialCommand,
            shellCommands = shellCommands,
            onBack = { subPage = BarPickSubPage.Picker },
            onConfirm = { command -> commit(GestureAction.ExecuteShellCommand(command)) },
        )
    }
}
