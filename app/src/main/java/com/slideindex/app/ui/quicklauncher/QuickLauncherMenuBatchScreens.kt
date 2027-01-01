package com.slideindex.app.ui.quicklauncher

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slideindex.app.R
import com.slideindex.app.gesture.ActionPickerCatalogPolicy
import com.slideindex.app.gesture.GestureAction
import com.slideindex.app.gesture.GestureTriggerType
import com.slideindex.app.gesture.SlotPickerKind
import com.slideindex.app.ui.SegmentedControl
import com.slideindex.app.ui.WidgetPanelGlassBottomBar
import com.slideindex.app.ui.gesturepicker.gestureActionLabelText
import com.slideindex.app.ui.gesturepicker.rememberActionPickerFilteredActions
import com.slideindex.app.ui.miuix.CardSegment
import com.slideindex.app.ui.miuix.MiuixLabeledTextField
import com.slideindex.app.ui.settings.components.SettingsLazyScreenScaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 批量添加上划菜单动作入口：内置动作 / 我的直达 / 预设快捷方式库，三项均支持多选，每项独立成一条上划菜单动作。 */
@Composable
fun QuickLauncherMenuBatchHubScreen(
    onBack: () -> Unit,
    onBuiltIn: () -> Unit,
    onMyShortcuts: () -> Unit,
    onPresetShortcuts: () -> Unit,
) {
    SettingsLazyScreenScaffold(
        title = stringResource(R.string.quick_launcher_menu_batch_add),
        onBack = onBack,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "batch-hint") {
            Text(
                text = stringResource(R.string.quick_launcher_menu_batch_hint),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        item(key = "batch-builtin") {
            BatchHubRow(
                title = stringResource(R.string.quick_launcher_menu_batch_builtin),
                onClick = onBuiltIn,
            )
        }
        item(key = "batch-my-shortcuts") {
            BatchHubRow(
                title = stringResource(R.string.quick_launcher_menu_batch_my_shortcuts),
                onClick = onMyShortcuts,
            )
        }
        item(key = "batch-preset") {
            BatchHubRow(
                title = stringResource(R.string.quick_launcher_menu_batch_preset),
                onClick = onPresetShortcuts,
            )
        }
        item(key = "batch-bottom-spacer") { Spacer(modifier = Modifier.height(84.dp)) }
    }
}

@Composable
private fun BatchHubRow(title: String, onClick: () -> Unit) {
    CardSegment(isFirst = true, isLast = true) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = MiuixTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 内置动作多选列表：勾选多个后一次添加为多条菜单项（不组合）。 */
@Composable
fun QuickLauncherMenuBatchActionPicker(
    onBack: () -> Unit,
    onConfirm: (List<GestureAction>) -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<GestureAction>>(emptySet()) }
    val actions = rememberActionPickerFilteredActions(
        trigger = GestureTriggerType.SHORT_SINGLE_TAP,
        searchQuery = query,
        includePointerGestureActions = false,
        includeCornerInnerZoneActions = false,
        pinNoneAtTop = false,
        catalogPolicy = ActionPickerCatalogPolicy.Slot(SlotPickerKind.OverlayTap),
    ).filter { it != GestureAction.None }

    SettingsLazyScreenScaffold(
        title = stringResource(R.string.quick_launcher_menu_batch_builtin),
        onBack = onBack,
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            WidgetPanelGlassBottomBar(
                leftText = stringResource(R.string.cancel),
                leftIcon = Icons.Default.Close,
                rightText = stringResource(R.string.quick_launcher_menu_batch_add_count, selected.size),
                onPreview = onBack,
                onDone = { onConfirm(selected.toList()) },
            )
        },
    ) {
        item(key = "batch-search") {
            CardSegment(isFirst = true, isLast = true) {
                MiuixLabeledTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = stringResource(R.string.search_hint),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        items(
            count = actions.size,
            key = { index -> "${actions[index].type.id}_${actions[index].payload}" },
        ) { index ->
            val action = actions[index]
            val checked = action in selected
            CardSegment(isFirst = true, isLast = true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selected = if (checked) selected - action else selected + action
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { next ->
                            selected = if (next) selected + action else selected - action
                        },
                    )
                    Text(
                        text = gestureActionLabelText(context, action),
                        color = MiuixTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        item(key = "batch-bottom-spacer") { Spacer(modifier = Modifier.height(84.dp)) }
    }
}
