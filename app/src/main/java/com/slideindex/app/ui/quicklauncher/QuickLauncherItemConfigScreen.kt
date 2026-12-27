package com.slideindex.app.ui.quicklauncher

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.slideindex.app.R
import com.slideindex.app.gesture.ActionPickerCatalogPolicy
import com.slideindex.app.gesture.GestureAction
import com.slideindex.app.gesture.GestureActionType
import com.slideindex.app.gesture.GestureTriggerType
import com.slideindex.app.gesture.GestureShortcutPayload
import com.slideindex.app.gesture.SlotPickerKind
import com.slideindex.app.ui.gesturepicker.gestureActionLabelText
import com.slideindex.app.launcher.QuickLauncherItem
import com.slideindex.app.launcher.QuickLauncherItemCodec
import com.slideindex.app.launcher.QuickLauncherMenuItem
import com.slideindex.app.ui.ActionIconPickerHost
import com.slideindex.app.ui.GestureActionPickerScreen
import com.slideindex.app.ui.GestureExecuteShellCommandScreen
import com.slideindex.app.ui.GlobalIconStore
import com.slideindex.app.ui.SegmentedControl
import com.slideindex.app.ui.picker.ActivityShortcutPickActivityScreen
import com.slideindex.app.ui.picker.ActivityShortcutPickAppScreen
import com.slideindex.app.ui.picker.MyShortcutsFolderScreen
import com.slideindex.app.ui.picker.PresetShortcutsFolderScreen
import com.slideindex.app.ui.SymbolsIcon
import com.slideindex.app.ui.WidgetPanelGlassBottomBar
import com.slideindex.app.ui.miuix.CardSegment
import com.slideindex.app.ui.miuix.MiuixAdaptiveDialog
import com.slideindex.app.ui.miuix.MiuixDialogAction
import com.slideindex.app.ui.miuix.MiuixDialogActionsRow
import com.slideindex.app.ui.miuix.MiuixLabeledTextField
import com.slideindex.app.ui.miuix.MiuixSwitchRow
import com.slideindex.app.ui.settings.components.SettingsLazyScreenScaffold
import com.slideindex.app.ui.viewmodel.ExtensionSettingsViewModel
import com.slideindex.app.util.CloneBadge
import com.slideindex.app.util.GestureActionIconBitmap
import com.slideindex.app.util.GestureActionPlateShape
import com.slideindex.app.util.QuickLauncherIconResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ConfigSlot {
    CLICK, SWIPE_UP, SWIPE_DOWN, DOUBLE_CLICK,
}

private sealed interface ConfigSubPage {
    data object Picker : ConfigSubPage
    data object MyShortcuts : ConfigSubPage
    data object PresetShortcuts : ConfigSubPage
    data object PickApp : ConfigSubPage
    data class PickActivity(val packageName: String) : ConfigSubPage
    data class ShellCommand(val initialCommand: String) : ConfigSubPage
    data object BatchMyShortcuts : ConfigSubPage
    data object BatchPresetShortcuts : ConfigSubPage
}

private val WINDOW_MODE_VALUES = listOf(
    QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
    QuickLauncherItem.LAUNCH_MODE_FULLSCREEN,
    QuickLauncherItem.LAUNCH_MODE_FREEFORM,
)

private val WINDOW_MODE_LABEL_RES = listOf(
    R.string.widget_item_window_follow,
    R.string.widget_item_window_fullscreen,
    R.string.widget_item_window_freeform,
)

private data class SlotDisplay(
    val title: String,
    val typeLabel: String,
    val appPackage: String?,
    val action: GestureAction?,
    val showCloneBadge: Boolean,
    val symbolName: String,
    val isEmpty: Boolean,
)

/**
 * 快速启动器格子配置页：
 * - 单击 / 上划 / 下划 / 双击：固定单槽（动作 + 窗口模式三档）；
 * - 长按：动态快捷菜单列表（可增减条目、每项自定义名称/动作/窗口模式），长按图标弹出该列表；
 * - 清空某槽后该手势回退到原行为（长按菜单为空时长按沿用全局「长按开小窗」策略）。
 */
@Composable
fun QuickLauncherItemConfigScreen(
    panelId: String,
    globalIndex: Int,
    childIndex: Int = -1,
    viewModel: ExtensionSettingsViewModel,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val item = remember(settings, panelId, globalIndex, childIndex) {
        val panel = settings.quickLauncherPanels.firstOrNull { it.id == panelId } ?: return@remember null
        if (childIndex >= 0) {
            panel.items.getOrNull(globalIndex)?.takeIf { it.isFolder }
                ?.folderItems()?.getOrNull(childIndex)
        } else {
            panel.items.getOrNull(globalIndex)
        }
    }

    var pickingSlot by remember { mutableStateOf<ConfigSlot?>(null) }
    var pickingMenuIndex by remember { mutableIntStateOf(-1) }
    /** 点「添加菜单项」进入多选模式；编辑已有菜单项或固定槽仍为单选。 */
    var pickingMenuIsNew by remember { mutableStateOf(false) }
    /** 多选模式统一已选动作（含动作/应用/目录快捷方式与我的直达/预设快捷方式勾选）。 */
    var multiSelectedActions by remember(panelId, globalIndex, childIndex) {
        mutableStateOf<List<GestureAction>>(emptyList())
    }
    var subPage by remember { mutableStateOf<ConfigSubPage>(ConfigSubPage.Picker) }
    var showExitDialog by remember { mutableStateOf(false) }

    fun beginPick(slot: ConfigSlot? = null, menuIndex: Int = -1, isNewMenu: Boolean = false) {
        pickingSlot = slot
        pickingMenuIndex = menuIndex
        pickingMenuIsNew = isNewMenu
        multiSelectedActions = emptyList()
        subPage = ConfigSubPage.Picker
    }

    fun clearPick() {
        pickingSlot = null
        pickingMenuIndex = -1
        pickingMenuIsNew = false
        multiSelectedActions = emptyList()
        subPage = ConfigSubPage.Picker
    }

    var clickPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var clickMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var swipeUpPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var swipeUpMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var swipeDownPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var swipeDownMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var doubleClickPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var doubleClickMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var menuItems by remember(panelId, globalIndex, childIndex) {
        mutableStateOf<List<QuickLauncherMenuItem>>(emptyList())
    }

    var savedClickPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var savedClickMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var savedSwipeUpPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var savedSwipeUpMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var savedSwipeDownPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var savedSwipeDownMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var savedDoubleClickPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var savedDoubleClickMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var savedMenuItems by remember(panelId, globalIndex, childIndex) {
        mutableStateOf<List<QuickLauncherMenuItem>>(emptyList())
    }

    LaunchedEffect(item?.clickActionPayload, item?.clickLaunchMode) {
        val current = item ?: return@LaunchedEffect
        clickPayload = current.clickActionPayload
        clickMode = current.clickLaunchMode
        savedClickPayload = current.clickActionPayload
        savedClickMode = current.clickLaunchMode
    }
    LaunchedEffect(item?.swipeUpActionPayload, item?.swipeUpLaunchMode) {
        val current = item ?: return@LaunchedEffect
        swipeUpPayload = current.swipeUpActionPayload
        swipeUpMode = current.swipeUpLaunchMode
        savedSwipeUpPayload = current.swipeUpActionPayload
        savedSwipeUpMode = current.swipeUpLaunchMode
    }
    LaunchedEffect(item?.swipeDownActionPayload, item?.swipeDownLaunchMode) {
        val current = item ?: return@LaunchedEffect
        swipeDownPayload = current.swipeDownActionPayload
        swipeDownMode = current.swipeDownLaunchMode
        savedSwipeDownPayload = current.swipeDownActionPayload
        savedSwipeDownMode = current.swipeDownLaunchMode
    }
    LaunchedEffect(item?.doubleClickActionPayload, item?.doubleClickLaunchMode) {
        val current = item ?: return@LaunchedEffect
        doubleClickPayload = current.doubleClickActionPayload
        doubleClickMode = current.doubleClickLaunchMode
        savedDoubleClickPayload = current.doubleClickActionPayload
        savedDoubleClickMode = current.doubleClickLaunchMode
    }
    LaunchedEffect(item?.longPressMenuItems, item?.longPressActionPayload, item?.longPressLaunchMode) {
        val current = item ?: return@LaunchedEffect
        val effective = current.effectiveLongPressMenuItems()
        menuItems = effective
        savedMenuItems = effective
    }

    val isDirty = clickPayload != savedClickPayload ||
        clickMode != savedClickMode ||
        swipeUpPayload != savedSwipeUpPayload ||
        swipeUpMode != savedSwipeUpMode ||
        swipeDownPayload != savedSwipeDownPayload ||
        swipeDownMode != savedSwipeDownMode ||
        doubleClickPayload != savedDoubleClickPayload ||
        doubleClickMode != savedDoubleClickMode ||
        menuItems != savedMenuItems

    fun saveAndExit() {
        viewModel.updateQuickLauncherItemSlots(panelId, globalIndex, childIndex) { target ->
            target.withSlotConfig(
                clickActionPayload = clickPayload,
                clickLaunchMode = clickMode,
                longPressActionPayload = "",
                longPressLaunchMode = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
                longPressMenuItems = menuItems,
                menuOffsetXDp = 0,
                menuOffsetYDp = 0,
                menuPlacement = QuickLauncherItem.MENU_PLACEMENT_ABOVE,
                menuTriggerImmediate = false,
                swipeUpActionPayload = swipeUpPayload,
                swipeUpLaunchMode = swipeUpMode,
                swipeDownActionPayload = swipeDownPayload,
                swipeDownLaunchMode = swipeDownMode,
                doubleClickActionPayload = doubleClickPayload,
                doubleClickLaunchMode = doubleClickMode,
            )
        }
        Toast.makeText(
            context,
            resources.getString(R.string.widget_item_saved_toast),
            Toast.LENGTH_SHORT,
        ).show()
        onExit()
    }

    fun requestExit() {
        if (isDirty) showExitDialog = true else onExit()
    }

    BackHandler {
        if (pickingSlot != null || pickingMenuIndex >= 0) {
            if (subPage != ConfigSubPage.Picker) subPage = ConfigSubPage.Picker else clearPick()
        } else {
            requestExit()
        }
    }

    fun applyPickedAction(action: GestureAction) {
        val encoded = if (action == GestureAction.None) {
            ""
        } else {
            QuickLauncherItemCodec.encodeActionPayload(action)
        }
        val menuIndex = pickingMenuIndex
        val slot = pickingSlot
        if (menuIndex >= 0) {
            if (encoded.isBlank()) {
                if (menuIndex < menuItems.size) {
                    menuItems = menuItems.toMutableList().also { it.removeAt(menuIndex) }
                }
            } else if (menuIndex < menuItems.size) {
                menuItems = menuItems.toMutableList().also {
                    it[menuIndex] = it[menuIndex].copy(actionPayload = encoded)
                }
            } else {
                menuItems = menuItems + QuickLauncherMenuItem(
                    label = "",
                    actionPayload = encoded,
                    launchMode = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
                )
            }
        } else {
            when (slot) {
                ConfigSlot.CLICK -> clickPayload = encoded
                ConfigSlot.SWIPE_UP -> swipeUpPayload = encoded
                ConfigSlot.SWIPE_DOWN -> swipeDownPayload = encoded
                ConfigSlot.DOUBLE_CLICK -> doubleClickPayload = encoded
                null -> Unit
            }
        }
        clearPick()
    }

    fun appendMenuActions(actions: List<GestureAction>) {
        val entries = actions.filter { it != GestureAction.None }.map { action ->
            QuickLauncherMenuItem(
                label = gestureActionLabelText(context, action),
                actionPayload = QuickLauncherItemCodec.encodeActionPayload(action),
                launchMode = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
            )
        }
        if (entries.isNotEmpty()) menuItems = menuItems + entries
    }

    fun configuredShortcutKeysFromMulti(): Set<String> = multiSelectedActions
        .filterIsInstance<GestureAction.LaunchShortcut>()
        .mapNotNull { GestureShortcutPayload.shortcutToggleKey(it.payloadKey) }
        .toSet()

    fun toggleMultiSelectedShortcut(shortcutItem: QuickLauncherItem, added: Boolean) {
        val payload = shortcutItem.payload
        val action = when {
            QuickLauncherItemCodec.parseIntentListPayload(payload) != null ->
                GestureAction.LaunchShortcut.intents(
                    QuickLauncherItemCodec.parseIntentListPayload(payload).orEmpty(),
                    shortcutItem.label,
                )
            QuickLauncherItemCodec.parseIntentPayload(payload) != null ->
                GestureAction.LaunchShortcut.intent(
                    QuickLauncherItemCodec.parseIntentPayload(payload).orEmpty(),
                    shortcutItem.label,
                )
            QuickLauncherItemCodec.parseShortcutPayload(payload) != null -> {
                val (pkg, id) = QuickLauncherItemCodec.parseShortcutPayload(payload)!!
                GestureAction.LaunchShortcut.dynamic(pkg, id, shortcutItem.label)
            }
            else -> GestureAction.LaunchShortcut.component(payload, shortcutItem.label)
        }
        val namedAction = action.copy(
            label = shortcutItem.label.ifBlank { gestureActionLabelText(context, action) },
        )
        val key = QuickLauncherItemCodec.shortcutItemKey(shortcutItem)
        if (!added) {
            val exists = multiSelectedActions.any { existing ->
                existing is GestureAction.LaunchShortcut &&
                    GestureShortcutPayload.shortcutToggleKey(existing.payloadKey) == key
            }
            if (!exists) multiSelectedActions = multiSelectedActions + namedAction
        } else {
            multiSelectedActions = multiSelectedActions.filterNot { existing ->
                existing is GestureAction.LaunchShortcut &&
                    GestureShortcutPayload.shortcutToggleKey(existing.payloadKey) == key
            }
        }
    }

    val activeSlot = pickingSlot
    val activeMenuIndex = pickingMenuIndex
    if (activeSlot != null || activeMenuIndex >= 0) {
        val currentPayload = when {
            activeMenuIndex >= 0 -> menuItems.getOrNull(activeMenuIndex)?.actionPayload.orEmpty()
            activeSlot == ConfigSlot.CLICK -> clickPayload
            activeSlot == ConfigSlot.SWIPE_UP -> swipeUpPayload
            else -> swipeDownPayload
        }
        val currentAction = if (currentPayload.isNotBlank()) {
            QuickLauncherItemCodec.parseActionPayload(currentPayload) ?: GestureAction.None
        } else {
            GestureAction.None
        }
        when (val page = subPage) {
            ConfigSubPage.Picker -> GestureActionPickerScreen(
                trigger = GestureTriggerType.SHORT_SINGLE_TAP,
                current = currentAction,
                catalogPolicy = ActionPickerCatalogPolicy.Slot(SlotPickerKind.OverlayTap),
                onDismiss = { clearPick() },
                onSelect = { action -> applyPickedAction(action) },
                onSelectMultiple = if (pickingMenuIsNew) {
                    { actions ->
                        appendMenuActions(actions)
                        clearPick()
                    }
                } else {
                    null
                },
                hostSelectedActions = if (pickingMenuIsNew) multiSelectedActions else null,
                onSelectedActionsChange = if (pickingMenuIsNew) {
                    { actions -> multiSelectedActions = actions }
                } else {
                    null
                },
                onOpenMyShortcuts = {
                    subPage = if (pickingMenuIsNew) {
                        ConfigSubPage.BatchMyShortcuts
                    } else {
                        ConfigSubPage.MyShortcuts
                    }
                },
                onOpenPresetShortcuts = {
                    subPage = if (pickingMenuIsNew) {
                        ConfigSubPage.BatchPresetShortcuts
                    } else {
                        ConfigSubPage.PresetShortcuts
                    }
                },
                onOpenPickApp = {
                    subPage = if (pickingMenuIsNew) {
                        ConfigSubPage.BatchMyShortcuts
                    } else {
                        ConfigSubPage.PickApp
                    }
                },
                onOpenExecuteShellCommand = { command ->
                    subPage = ConfigSubPage.ShellCommand(command)
                },
            )
            ConfigSubPage.MyShortcuts -> MyShortcutsFolderScreen(
                activityShortcuts = settings.activityShortcuts,
                onBack = { subPage = ConfigSubPage.Picker },
                onBrowseNewShortcut = { subPage = ConfigSubPage.PickApp },
                currentAction = currentAction,
                onSelectRadio = { action -> applyPickedAction(action) },
            )
            ConfigSubPage.PresetShortcuts -> PresetShortcutsFolderScreen(
                onBack = { subPage = ConfigSubPage.Picker },
                currentAction = currentAction,
                onSelectRadio = { action -> applyPickedAction(action) },
            )
            ConfigSubPage.PickApp -> ActivityShortcutPickAppScreen(
                onBack = { subPage = ConfigSubPage.Picker },
                onSelectApp = { app -> subPage = ConfigSubPage.PickActivity(app.packageName) },
            )
            is ConfigSubPage.PickActivity -> ActivityShortcutPickActivityScreen(
                packageName = page.packageName,
                onBack = { subPage = ConfigSubPage.PickApp },
                onSelectActivity = { activity ->
                    applyPickedAction(
                        GestureAction.LaunchShortcut.component(
                            "${activity.packageName}/${activity.className}",
                            activity.label,
                        ),
                    )
                },
            )
            is ConfigSubPage.ShellCommand -> GestureExecuteShellCommandScreen(
                initialCommand = page.initialCommand,
                shellCommands = settings.shellCommands,
                onBack = { subPage = ConfigSubPage.Picker },
                onConfirm = { command -> applyPickedAction(GestureAction.ExecuteShellCommand(command)) },
            )
            ConfigSubPage.BatchMyShortcuts -> MyShortcutsFolderScreen(
                activityShortcuts = settings.activityShortcuts,
                onBack = { subPage = ConfigSubPage.Picker },
                onBrowseNewShortcut = { subPage = ConfigSubPage.Picker },
                configuredShortcutKeys = configuredShortcutKeysFromMulti(),
                onToggle = { shortcutItem, added -> toggleMultiSelectedShortcut(shortcutItem, added) },
            )
            ConfigSubPage.BatchPresetShortcuts -> PresetShortcutsFolderScreen(
                onBack = { subPage = ConfigSubPage.Picker },
                configuredShortcutKeys = configuredShortcutKeysFromMulti(),
                onToggle = { shortcutItem, added -> toggleMultiSelectedShortcut(shortcutItem, added) },
            )
        }
        return
    }

    SettingsLazyScreenScaffold(
        title = stringResource(R.string.quick_launcher_item_title),
        onBack = ::requestExit,
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            WidgetPanelGlassBottomBar(
                leftText = stringResource(R.string.cancel),
                leftIcon = Icons.Default.Close,
                rightText = stringResource(R.string.save),
                onPreview = ::requestExit,
                onDone = ::saveAndExit,
            )
        },
    ) {
        if (item == null) {
            item(key = "missing-item") {
                CardSegment(isFirst = true, isLast = true) {
                    Text(
                        text = stringResource(R.string.widget_item_not_found),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            return@SettingsLazyScreenScaffold
        }

        item(key = "menu-position") {
            CardSegment(isFirst = true, isLast = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.quick_launcher_menu_position_title),
                        color = MiuixTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    MiuixSwitchRow(
                        title = stringResource(R.string.quick_launcher_menu_above_switch),
                        summary = stringResource(R.string.quick_launcher_menu_position_hint),
                        checked = settings.quickLauncherDisplay.longPressMenuAboveIcon,
                        onCheckedChange = { checked ->
                            viewModel.setQuickLauncherDisplaySettings(
                                settings.quickLauncherDisplay.copy(longPressMenuAboveIcon = checked),
                            )
                        },
                    )
                    MiuixSwitchRow(
                        title = stringResource(R.string.quick_launcher_menu_trigger_immediate),
                        summary = stringResource(R.string.quick_launcher_menu_trigger_immediate_desc),
                        checked = settings.quickLauncherDisplay.longPressMenuImmediate,
                        onCheckedChange = { checked ->
                            viewModel.setQuickLauncherDisplaySettings(
                                settings.quickLauncherDisplay.copy(longPressMenuImmediate = checked),
                            )
                        },
                    )
                    MiuixSwitchRow(
                        title = stringResource(R.string.quick_launcher_default_trigger_immediate),
                        summary = stringResource(R.string.quick_launcher_default_trigger_immediate_desc),
                        checked = settings.quickLauncherDisplay.longPressDefaultImmediate,
                        onCheckedChange = { checked ->
                            viewModel.setQuickLauncherDisplaySettings(
                                settings.quickLauncherDisplay.copy(longPressDefaultImmediate = checked),
                            )
                        },
                    )
                }
            }
        }
        item(key = "click-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.widget_item_click_action),
                display = resolveSlotDisplay(context, resources, item, clickPayload, isClickSlot = true),
                emptyHint = stringResource(R.string.widget_item_click_empty_hint),
                windowMode = clickMode,
                onPickAction = { beginPick(slot = ConfigSlot.CLICK) },
                onWindowModeChange = { clickMode = it },
            )
        }
        item(key = "long-menu-header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.quick_launcher_long_menu_title),
                        color = MiuixTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.quick_launcher_long_menu_hint),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = 12.sp,
                    )
                }
            }
            if (menuItems.isEmpty()) {
                item(key = "long-menu-empty") {
                    CardSegment(isFirst = true, isLast = true) {
                        Text(
                            text = stringResource(R.string.quick_launcher_long_menu_empty),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                menuItems.forEachIndexed { index, entry ->
                    item(key = "long-menu-$index") {
                        MenuItemCard(
                            index = index,
                            entry = entry,
                            display = resolveSlotDisplay(context, resources, item, entry.actionPayload, isClickSlot = false),
                            onPickAction = { beginPick(menuIndex = index) },
                            onNameChange = { newName ->
                                menuItems = menuItems.toMutableList().also {
                                    if (index in it.indices) it[index] = it[index].copy(label = newName)
                                }
                            },
                            onWindowModeChange = { mode ->
                                menuItems = menuItems.toMutableList().also {
                                    if (index in it.indices) it[index] = it[index].copy(launchMode = mode)
                                }
                            },
                            canMoveUp = index > 0,
                            canMoveDown = index < menuItems.lastIndex,
                            onMoveUp = {
                                menuItems = menuItems.toMutableList().also {
                                    if (index > 0 && index < it.size) {
                                        val prev = index - 1
                                        val tmp = it[prev]
                                        it[prev] = it[index]
                                        it[index] = tmp
                                    }
                                }
                            },
                            onMoveDown = {
                                menuItems = menuItems.toMutableList().also {
                                    if (index >= 0 && index < it.lastIndex) {
                                        val next = index + 1
                                        val tmp = it[next]
                                        it[next] = it[index]
                                        it[index] = tmp
                                    }
                                }
                            },
                            onDelete = {
                                menuItems = menuItems.toMutableList().also {
                                    if (index in it.indices) it.removeAt(index)
                                }
                            },
                        )
                    }
                }
            }
            item(key = "long-menu-add") {
                CardSegment(isFirst = true, isLast = true) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                beginPick(menuIndex = menuItems.size, isNewMenu = true)
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.quick_launcher_long_menu_add),
                            tint = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(R.string.quick_launcher_long_menu_add),
                            color = MiuixTheme.colorScheme.primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        item(key = "swipe-up-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.quick_launcher_swipe_up_action),
                display = resolveSlotDisplay(context, resources, item, swipeUpPayload, isClickSlot = false),
                emptyHint = stringResource(R.string.quick_launcher_swipe_up_empty_hint),
                windowMode = swipeUpMode,
                onPickAction = { beginPick(slot = ConfigSlot.SWIPE_UP) },
                onWindowModeChange = { swipeUpMode = it },
            )
        }
        item(key = "swipe-down-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.quick_launcher_swipe_down_action),
                display = resolveSlotDisplay(context, resources, item, swipeDownPayload, isClickSlot = false),
                emptyHint = stringResource(R.string.quick_launcher_swipe_down_empty_hint),
                windowMode = swipeDownMode,
                onPickAction = { beginPick(slot = ConfigSlot.SWIPE_DOWN) },
                onWindowModeChange = { swipeDownMode = it },
            )
        }
        item(key = "double-click-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.quick_launcher_double_click_action),
                display = resolveSlotDisplay(context, resources, item, doubleClickPayload, isClickSlot = false),
                emptyHint = stringResource(R.string.quick_launcher_double_click_empty_hint),
                windowMode = doubleClickMode,
                onPickAction = { beginPick(slot = ConfigSlot.DOUBLE_CLICK) },
                onWindowModeChange = { doubleClickMode = it },
            )
        }
        item(key = "bottom-safe-spacer") { Spacer(modifier = Modifier.height(84.dp)) }
    }

    MiuixAdaptiveDialog(
        show = showExitDialog,
        title = stringResource(R.string.widget_item_exit_title),
        summary = stringResource(R.string.widget_item_exit_message),
        onDismissRequest = { showExitDialog = false },
    ) {
        MiuixDialogActionsRow(
            actions = listOf(
                MiuixDialogAction(
                    text = stringResource(R.string.widget_item_exit_discard),
                    destructive = true,
                    onClick = {
                        showExitDialog = false
                        onExit()
                    },
                ),
                MiuixDialogAction(
                    text = stringResource(R.string.widget_item_exit_save),
                    primary = true,
                    onClick = {
                        showExitDialog = false
                        saveAndExit()
                    },
                ),
            ),
        )
    }
}

private fun parseActionPayloadCompat(raw: String): GestureAction? {
    if (raw.isBlank()) return null
    QuickLauncherItemCodec.parseActionPayload(raw)?.let { return it }
    return raw.toIntOrNull()?.let { id ->
        runCatching { GestureAction.from(GestureActionType.fromId(id), "") }.getOrNull()
    }
}

private fun defaultClickAction(item: QuickLauncherItem): GestureAction? = when (item.type) {
    com.slideindex.app.launcher.QuickLauncherItemType.APP -> {
        val target = item.appTarget ?: com.slideindex.app.launcher.AppTarget(item.payload)
        GestureAction.LaunchApp(target.packageName, cloneUserId = target.cloneUserId)
    }
    com.slideindex.app.launcher.QuickLauncherItemType.ACTION -> parseActionPayloadCompat(item.payload)
    else -> null
}

private fun resolveSlotDisplay(
    context: Context,
    resources: Resources,
    item: QuickLauncherItem,
    rawPayload: String,
    isClickSlot: Boolean,
): SlotDisplay {
    val action = parseActionPayloadCompat(rawPayload)
    if (action is GestureAction.LaunchApp) {
        val label = runCatching {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(action.packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        }.getOrDefault(action.packageName)
        val defaultTarget = if (isClickSlot) item.appTarget else null
        return SlotDisplay(
            title = label,
            typeLabel = resources.getString(R.string.widget_item_type_app),
            appPackage = action.packageName,
            action = action,
            showCloneBadge = action.cloneUserId > 0 ||
                (defaultTarget != null && defaultTarget.packageName == action.packageName && defaultTarget.cloneUserId > 0),
            symbolName = "Apps",
            isEmpty = false,
        )
    }
    if (action != null) {
        return SlotDisplay(
            title = com.slideindex.app.ui.gesturepicker.gestureActionLabelText(context, action),
            typeLabel = resources.getString(R.string.widget_item_type_builtin),
            appPackage = null,
            action = action,
            showCloneBadge = false,
            symbolName = "Bolt",
            isEmpty = false,
        )
    }
    if (isClickSlot) {
        val defaultAction = defaultClickAction(item)
        if (defaultAction != null) return resolveSlotDisplay(
            context,
            resources,
            item,
            QuickLauncherItemCodec.encodeActionPayload(defaultAction),
            isClickSlot = false,
        )
        if (item.label.isNotBlank() || item.payload.isNotBlank()) {
            return SlotDisplay(
                title = item.label.ifBlank { item.payload },
                typeLabel = resources.getString(R.string.widget_item_type_default),
                appPackage = item.appTarget?.packageName,
                action = null,
                showCloneBadge = item.appTarget?.isClone == true,
                symbolName = "Apps",
                isEmpty = false,
            )
        }
    }
    return SlotDisplay(
        title = resources.getString(R.string.widget_item_type_none),
        typeLabel = resources.getString(R.string.widget_item_type_unset),
        appPackage = null,
        action = null,
        showCloneBadge = false,
        symbolName = "Block",
        isEmpty = true,
    )
}

@Composable
private fun SlotActionIcon(
    display: SlotDisplay,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val iconRevision = GlobalIconStore.revision
    val slotIconBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = display.appPackage,
        key2 = Pair(display.action, iconRevision),
        key3 = display.showCloneBadge,
    ) {
        value = withContext(Dispatchers.IO) {
            val pkg = display.appPackage
            if (!pkg.isNullOrBlank()) {
                runCatching {
                    val raw = context.packageManager.getApplicationIcon(pkg)
                        .toBitmap(128, 128, Bitmap.Config.ARGB_8888)
                    val target = if (display.showCloneBadge) {
                        val copy = raw.copy(Bitmap.Config.ARGB_8888, true)
                        val canvas = Canvas(copy)
                        CloneBadge.draw(
                            canvas = canvas,
                            centerX = copy.width / 2f,
                            centerY = copy.height / 2f,
                            iconSize = minOf(copy.width, copy.height).toFloat(),
                            circular = false,
                        )
                        copy
                    } else {
                        raw
                    }
                    target.asImageBitmap()
                }.getOrNull()
            } else if (display.action != null) {
                runCatching {
                    val shortcutIcon = (display.action as? GestureAction.LaunchShortcut)?.let { action ->
                        QuickLauncherIconResolver.menuShortcutIconBitmap(
                            action = action,
                            sizePx = 128,
                            context = context,
                        )
                    }
                    (shortcutIcon ?: GestureActionIconBitmap.get(
                        action = display.action,
                        sizePx = 128,
                        tintArgb = AndroidColor.WHITE,
                        outlined = true,
                        withPlate = true,
                        plateShape = GestureActionPlateShape.ROUNDED_RECT,
                    )).asImageBitmap()
                }.getOrNull()
            } else {
                null
            }
        }
    }
    Box(
        modifier = modifier.clip(RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = slotIconBitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = display.title,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            SymbolsIcon(display.symbolName, contentDescription = display.title)
        }
    }
}

@Composable
private fun MenuItemCard(
    index: Int,
    entry: QuickLauncherMenuItem,
    display: SlotDisplay,
    onPickAction: () -> Unit,
    onNameChange: (String) -> Unit,
    onWindowModeChange: (Int) -> Unit,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    CardSegment(isFirst = true, isLast = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onPickAction),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(modifier = Modifier.size(48.dp)) {
                        SlotActionIcon(
                            display = display,
                            modifier = Modifier
                                .size(44.dp)
                                .align(Alignment.Center)
                                .background(MiuixTheme.colorScheme.surfaceContainerHigh),
                        )
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .align(Alignment.BottomEnd)
                                .clip(CircleShape)
                                .background(MiuixTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.widget_item_change_action),
                                tint = Color.White,
                                modifier = Modifier.size(9.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = entry.label.ifBlank { display.title },
                            color = MiuixTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = display.typeLabel,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 11.sp,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canMoveUp, onClick = onMoveUp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.quick_launcher_menu_move_up),
                            tint = if (canMoveUp) {
                                MiuixTheme.colorScheme.onSurface
                            } else {
                                MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canMoveDown, onClick = onMoveDown),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.quick_launcher_menu_move_down),
                            tint = if (canMoveDown) {
                                MiuixTheme.colorScheme.onSurface
                            } else {
                                MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDelete),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.widget_item_exit_discard),
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            MiuixLabeledTextField(
                value = entry.label,
                onValueChange = onNameChange,
                label = stringResource(R.string.quick_launcher_menu_name_label),
                modifier = Modifier.fillMaxWidth(),
            )
            val context = LocalContext.current
            val shortcutAction = remember(entry.actionPayload) {
                QuickLauncherItemCodec.parseActionPayload(entry.actionPayload)
                    ?.takeIf { it is GestureAction.LaunchShortcut } as? GestureAction.LaunchShortcut
            }
            if (shortcutAction != null) {
                val iconRevision = GlobalIconStore.revision
                val currentIconKey = remember(shortcutAction.payloadKey, iconRevision) {
                    GlobalIconStore.shortcutIcon(context, shortcutAction.payloadKey)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.quick_launcher_shortcut_custom_icon),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    ActionIconPickerHost(
                        action = shortcutAction,
                        iconKey = currentIconKey,
                        sizeDp = 36,
                        storageKey = "global:shortcut:${shortcutAction.payloadKey}",
                        onIconChange = { key ->
                            GlobalIconStore.setShortcutIcon(context, shortcutAction.payloadKey, key)
                        },
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.widget_item_window_mode),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 12.sp,
                )
                SegmentedControl(
                    items = WINDOW_MODE_VALUES,
                    selected = entry.launchMode,
                    labels = WINDOW_MODE_LABEL_RES.map { stringResource(it) },
                    onSelect = onWindowModeChange,
                )
            }
        }
    }
}

@Composable
private fun SlotCard(
    sectionTitle: String,
    display: SlotDisplay,
    emptyHint: String,
    windowMode: Int,
    onPickAction: () -> Unit,
    onWindowModeChange: (Int) -> Unit,
) {
    CardSegment(isFirst = true, isLast = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = sectionTitle,
                color = MiuixTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onPickAction),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(modifier = Modifier.size(52.dp)) {
                    SlotActionIcon(
                        display = display,
                        modifier = Modifier
                            .size(48.dp)
                            .align(Alignment.Center)
                            .background(MiuixTheme.colorScheme.surfaceContainerHigh),
                    )
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .align(Alignment.BottomEnd)
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.widget_item_change_action),
                            tint = Color.White,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = display.title,
                        color = if (display.isEmpty) {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        } else {
                            MiuixTheme.colorScheme.onSurface
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = display.typeLabel,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = 12.sp,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.widget_item_window_mode),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 12.sp,
                )
                SegmentedControl(
                    items = WINDOW_MODE_VALUES,
                    selected = windowMode,
                    labels = WINDOW_MODE_LABEL_RES.map { stringResource(it) },
                    onSelect = onWindowModeChange,
                )
            }
            Text(
                text = emptyHint,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = 12.sp,
            )
        }
    }
}
