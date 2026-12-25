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
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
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
import com.slideindex.app.gesture.SlotPickerKind
import com.slideindex.app.launcher.QuickLauncherItem
import com.slideindex.app.launcher.QuickLauncherItemCodec
import com.slideindex.app.ui.GestureActionPickerScreen
import com.slideindex.app.ui.SegmentedControl
import com.slideindex.app.ui.SymbolsIcon
import com.slideindex.app.ui.WidgetPanelGlassBottomBar
import com.slideindex.app.ui.miuix.CardSegment
import com.slideindex.app.ui.miuix.MiuixAdaptiveDialog
import com.slideindex.app.ui.miuix.MiuixDialogAction
import com.slideindex.app.ui.miuix.MiuixDialogActionsRow
import com.slideindex.app.ui.settings.components.SettingsLazyScreenScaffold
import com.slideindex.app.ui.viewmodel.ExtensionSettingsViewModel
import com.slideindex.app.util.CloneBadge
import com.slideindex.app.util.GestureActionIconBitmap
import com.slideindex.app.util.GestureActionPlateShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ConfigSlot {
    CLICK, LONG_PRESS, SWIPE_UP, SWIPE_DOWN,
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
 * 快速启动器格子的四槽配置页：单击 / 长按 / 上划 / 下划，各自独立设置动作与窗口模式。
 *
 * 逻辑与小组件面板的格子配置页一致（同一套动作选择器、窗口模式三档、保存/未保存确认），
 * 只是槽位扩展为四个，并存到 [QuickLauncherItem] 的覆盖字段中；清空某槽后该手势回退到原行为。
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
    var showExitDialog by remember { mutableStateOf(false) }

    var clickPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var clickMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var longPressPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var longPressMode by remember(panelId, globalIndex, childIndex) {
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

    var savedClickPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var savedClickMode by remember(panelId, globalIndex, childIndex) {
        mutableIntStateOf(QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL)
    }
    var savedLongPressPayload by remember(panelId, globalIndex, childIndex) { mutableStateOf("") }
    var savedLongPressMode by remember(panelId, globalIndex, childIndex) {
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

    androidx.compose.runtime.LaunchedEffect(item?.clickActionPayload, item?.clickLaunchMode) {
        val current = item ?: return@LaunchedEffect
        clickPayload = current.clickActionPayload
        clickMode = current.clickLaunchMode
        savedClickPayload = current.clickActionPayload
        savedClickMode = current.clickLaunchMode
    }
    androidx.compose.runtime.LaunchedEffect(item?.longPressActionPayload, item?.longPressLaunchMode) {
        val current = item ?: return@LaunchedEffect
        longPressPayload = current.longPressActionPayload
        longPressMode = current.longPressLaunchMode
        savedLongPressPayload = current.longPressActionPayload
        savedLongPressMode = current.longPressLaunchMode
    }
    androidx.compose.runtime.LaunchedEffect(item?.swipeUpActionPayload, item?.swipeUpLaunchMode) {
        val current = item ?: return@LaunchedEffect
        swipeUpPayload = current.swipeUpActionPayload
        swipeUpMode = current.swipeUpLaunchMode
        savedSwipeUpPayload = current.swipeUpActionPayload
        savedSwipeUpMode = current.swipeUpLaunchMode
    }
    androidx.compose.runtime.LaunchedEffect(item?.swipeDownActionPayload, item?.swipeDownLaunchMode) {
        val current = item ?: return@LaunchedEffect
        swipeDownPayload = current.swipeDownActionPayload
        swipeDownMode = current.swipeDownLaunchMode
        savedSwipeDownPayload = current.swipeDownActionPayload
        savedSwipeDownMode = current.swipeDownLaunchMode
    }

    val isDirty = clickPayload != savedClickPayload ||
        clickMode != savedClickMode ||
        longPressPayload != savedLongPressPayload ||
        longPressMode != savedLongPressMode ||
        swipeUpPayload != savedSwipeUpPayload ||
        swipeUpMode != savedSwipeUpMode ||
        swipeDownPayload != savedSwipeDownPayload ||
        swipeDownMode != savedSwipeDownMode

    fun saveAndExit() {
        viewModel.updateQuickLauncherItemSlots(panelId, globalIndex, childIndex) { target ->
            target.withSlotConfig(
                clickActionPayload = clickPayload,
                clickLaunchMode = clickMode,
                longPressActionPayload = longPressPayload,
                longPressLaunchMode = longPressMode,
                swipeUpActionPayload = swipeUpPayload,
                swipeUpLaunchMode = swipeUpMode,
                swipeDownActionPayload = swipeDownPayload,
                swipeDownLaunchMode = swipeDownMode,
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
        if (pickingSlot != null) pickingSlot = null else requestExit()
    }

    val activeSlot = pickingSlot
    if (activeSlot != null) {
        val currentPayload = when (activeSlot) {
            ConfigSlot.CLICK -> clickPayload
            ConfigSlot.LONG_PRESS -> longPressPayload
            ConfigSlot.SWIPE_UP -> swipeUpPayload
            ConfigSlot.SWIPE_DOWN -> swipeDownPayload
        }
        val currentAction = if (currentPayload.isNotBlank()) {
            QuickLauncherItemCodec.parseActionPayload(currentPayload) ?: GestureAction.None
        } else {
            GestureAction.None
        }
        GestureActionPickerScreen(
            trigger = GestureTriggerType.SHORT_SINGLE_TAP,
            current = currentAction,
            catalogPolicy = ActionPickerCatalogPolicy.Slot(SlotPickerKind.OverlayTap),
            onDismiss = { pickingSlot = null },
            onSelect = { action ->
                val encoded = if (action == GestureAction.None) {
                    ""
                } else {
                    QuickLauncherItemCodec.encodeActionPayload(action)
                }
                when (activeSlot) {
                    ConfigSlot.CLICK -> clickPayload = encoded
                    ConfigSlot.LONG_PRESS -> longPressPayload = encoded
                    ConfigSlot.SWIPE_UP -> swipeUpPayload = encoded
                    ConfigSlot.SWIPE_DOWN -> swipeDownPayload = encoded
                }
                pickingSlot = null
            },
            onOpenMyShortcuts = {},
            onOpenPresetShortcuts = {},
            onOpenPickApp = {},
            onOpenExecuteShellCommand = {},
        )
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

        item(key = "click-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.widget_item_click_action),
                display = resolveSlotDisplay(context, resources, item, clickPayload, isClickSlot = true),
                emptyHint = stringResource(R.string.widget_item_click_empty_hint),
                windowMode = clickMode,
                onPickAction = { pickingSlot = ConfigSlot.CLICK },
                onWindowModeChange = { clickMode = it },
            )
        }
        item(key = "long-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.widget_item_long_action),
                display = resolveSlotDisplay(context, resources, item, longPressPayload, isClickSlot = false),
                emptyHint = stringResource(R.string.quick_launcher_long_empty_hint),
                windowMode = longPressMode,
                onPickAction = { pickingSlot = ConfigSlot.LONG_PRESS },
                onWindowModeChange = { longPressMode = it },
            )
        }
        item(key = "swipe-up-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.quick_launcher_swipe_up_action),
                display = resolveSlotDisplay(context, resources, item, swipeUpPayload, isClickSlot = false),
                emptyHint = stringResource(R.string.quick_launcher_swipe_up_empty_hint),
                windowMode = swipeUpMode,
                onPickAction = { pickingSlot = ConfigSlot.SWIPE_UP },
                onWindowModeChange = { swipeUpMode = it },
            )
        }
        item(key = "swipe-down-slot") {
            SlotCard(
                sectionTitle = stringResource(R.string.quick_launcher_swipe_down_action),
                display = resolveSlotDisplay(context, resources, item, swipeDownPayload, isClickSlot = false),
                emptyHint = stringResource(R.string.quick_launcher_swipe_down_empty_hint),
                windowMode = swipeDownMode,
                onPickAction = { pickingSlot = ConfigSlot.SWIPE_DOWN },
                onWindowModeChange = { swipeDownMode = it },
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
            title = action.type.name,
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
private fun SlotCard(
    sectionTitle: String,
    display: SlotDisplay,
    emptyHint: String,
    windowMode: Int,
    onPickAction: () -> Unit,
    onWindowModeChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    val slotIconBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = display.appPackage,
        key2 = display.action,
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
                    GestureActionIconBitmap.get(
                        action = display.action,
                        sizePx = 128,
                        tintArgb = AndroidColor.WHITE,
                        outlined = true,
                        withPlate = true,
                        plateShape = GestureActionPlateShape.ROUNDED_RECT,
                    ).asImageBitmap()
                }.getOrNull()
            } else {
                null
            }
        }
    }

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
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.surfaceContainerHigh),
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
