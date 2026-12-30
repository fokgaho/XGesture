package com.slideindex.app.ui.quicklauncher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.slideindex.app.R
import com.slideindex.app.launcher.QuickLauncherItemCodec
import com.slideindex.app.overlay.layout.PanelIconShape
import com.slideindex.app.settings.QuickLauncherDisplaySettings
import com.slideindex.app.ui.SettingDropdownRow
import com.slideindex.app.ui.SettingsSliderRow
import com.slideindex.app.ui.gesturepicker.gestureActionLabelText
import com.slideindex.app.ui.miuix.CardItem
import com.slideindex.app.ui.miuix.MiuixSwitchRow
import com.slideindex.app.ui.miuix.groupedCardItems
import com.slideindex.app.ui.settings.components.SettingLinkRow
import com.slideindex.app.ui.settings.components.settingsCardScopeItem
import kotlin.math.roundToInt

@Composable
private fun doubleTapActionSummary(payload: String): String {
    val context = LocalContext.current
    val unset = stringResource(R.string.quick_launcher_bar_double_tap_action_unset)
    if (payload.isBlank()) return unset
    val action = QuickLauncherItemCodec.parseActionPayload(payload) ?: return unset
    return gestureActionLabelText(context, action)
}

@Composable
fun quickLauncherAppearanceCardItems(
    display: QuickLauncherDisplaySettings,
    enabled: Boolean,
    onDisplayChange: (QuickLauncherDisplaySettings) -> Unit,
): List<CardItem> {
    return buildList {
        add(
            settingsCardScopeItem("show-toolbar") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_show_toolbar),
                    summary = stringResource(R.string.quick_launcher_show_toolbar_desc),
                    checked = display.showToolbar,
                    enabled = enabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(showToolbar = checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("mirror-right-side") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_mirror_on_right_side),
                    summary = stringResource(R.string.quick_launcher_mirror_on_right_side_desc),
                    checked = display.mirrorOnRightSide,
                    enabled = enabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(mirrorOnRightSide = checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("cyclic-paging") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_cyclic_paging),
                    summary = stringResource(R.string.quick_launcher_cyclic_paging_desc),
                    checked = display.cyclicPaging,
                    enabled = enabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(cyclicPaging = checked))
                    },
                )
            },
        )
        val panelShapes = listOf(
            PanelIconShape.FOLLOW_GLOBAL,
            PanelIconShape.SQUIRCLE,
            PanelIconShape.CIRCLE,
            PanelIconShape.ROUNDED_RECT,
            PanelIconShape.ORIGINAL,
        )
        add(
            settingsCardScopeItem("icon-shape") {
                SettingDropdownRow(
                    title = stringResource(R.string.quick_launcher_icon_shape_section),
                    items = listOf(
                        stringResource(R.string.icon_shape_follow_global),
                        stringResource(R.string.fv_icon_shape_squircle),
                        stringResource(R.string.fv_icon_shape_circle),
                        stringResource(R.string.fv_icon_shape_rounded_rect),
                        stringResource(R.string.fv_icon_shape_original),
                    ),
                    selectedIndex = panelShapes.indexOf(display.panelIconShape).coerceAtLeast(0),
                    enabled = enabled,
                    onSelectedIndexChange = { index ->
                        val selected = panelShapes[index]
                        onDisplayChange(display.copy(panelIconShape = selected))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("icon-size") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_icon_size),
                    value = display.iconSizeDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_ICON_SIZE_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_ICON_SIZE_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_ICON_SIZE_DP -
                        QuickLauncherDisplaySettings.MIN_ICON_SIZE_DP - 1,
                    enabled = enabled,
                    label = stringResource(
                        R.string.quick_launcher_icon_size_value,
                        display.iconSizeDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(display.copy(iconSizeDp = value.roundToInt()))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("icon-spacing") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_icon_spacing),
                    value = display.iconSpacingDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_SPACING_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_SPACING_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_SPACING_DP -
                        QuickLauncherDisplaySettings.MIN_SPACING_DP - 1,
                    enabled = enabled,
                    label = stringResource(
                        R.string.quick_launcher_icon_size_value,
                        display.iconSpacingDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(display.copy(iconSpacingDp = value.roundToInt()))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("row-spacing") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_row_spacing),
                    value = display.rowSpacingDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_SPACING_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_SPACING_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_SPACING_DP -
                        QuickLauncherDisplaySettings.MIN_SPACING_DP - 1,
                    enabled = enabled,
                    label = stringResource(
                        R.string.quick_launcher_icon_size_value,
                        display.rowSpacingDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(display.copy(rowSpacingDp = value.roundToInt()))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("show-icon-labels") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_show_labels),
                    summary = stringResource(R.string.quick_launcher_show_labels_desc),
                    checked = display.showLabels,
                    enabled = enabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(showLabels = checked))
                    },
                )
            },
        )
    }
}

/**
 * 本地定制的「音量 / 亮度条面板」设置，独立成格，放在作者原有外观设置的下方。
 *
 * 条面板位于快速启动器面板上方，是独立于启动面板本体的一块内容，所以它的设置
 * 不并入启动面板的设置里。
 */
@Composable
fun quickLauncherVolumeBrightnessCardItems(
    display: QuickLauncherDisplaySettings,
    enabled: Boolean,
    onDisplayChange: (QuickLauncherDisplaySettings) -> Unit,
    onPickDoubleTapAction: (String) -> Unit,
): List<CardItem> {
    return buildList {
        // 顺序：左右边缘距离 → 触发点垂直位置 → 条面板开关 → 上下互换 → 靠内侧 → 其余（按原顺序）。
        add(
            settingsCardScopeItem("quick-launcher-screen-gap") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_screen_gap),
                    value = display.quickLauncherScreenGapDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_QUICK_LAUNCHER_SCREEN_GAP_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_QUICK_LAUNCHER_SCREEN_GAP_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_QUICK_LAUNCHER_SCREEN_GAP_DP -
                        QuickLauncherDisplaySettings.MIN_QUICK_LAUNCHER_SCREEN_GAP_DP - 1,
                    enabled = enabled,
                    label = stringResource(
                        R.string.quick_launcher_screen_gap_value,
                        display.quickLauncherScreenGapDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(quickLauncherScreenGapDp = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("quick-launcher-anchor-ratio") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_anchor_ratio),
                    value = display.quickLauncherAnchorRatioPercent.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT.toFloat()..
                        QuickLauncherDisplaySettings.MAX_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT -
                        QuickLauncherDisplaySettings.MIN_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT - 1,
                    enabled = enabled,
                    label = stringResource(
                        R.string.quick_launcher_anchor_ratio_value,
                        display.quickLauncherAnchorRatioPercent,
                    ),
                    formatLabel = { "${it.roundToInt()}%" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(quickLauncherAnchorRatioPercent = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bars") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bars),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bars_desc),
                    checked = display.volumeBrightnessBarsEnabled,
                    enabled = enabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(volumeBrightnessBarsEnabled = checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-swap") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bars_swapped),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bars_swapped_desc),
                    checked = display.volumeBrightnessBarsSwapped,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(volumeBrightnessBarsSwapped = checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-recent-apps") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bar_recent_apps),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bar_recent_apps_desc),
                    checked = display.volumeBrightnessBarRecentAppsEnabled,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(volumeBrightnessBarRecentAppsEnabled = checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-inner-side") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bars_inner_side),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bars_inner_side_desc),
                    // 开关默认开 = 贴近屏幕边缘（内部 innerSide=false 表示靠外侧/贴边）。
                    checked = !display.volumeBrightnessBarsInnerSide,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(volumeBrightnessBarsInnerSide = !checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-height") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bar_height),
                    value = display.volumeBrightnessBarHeightDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP -
                        QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    label = stringResource(
                        R.string.quick_launcher_volume_brightness_bar_height_value,
                        display.volumeBrightnessBarHeightDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(volumeBrightnessBarHeightDp = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-inner-padding") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bar_inner_padding),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bar_inner_padding_desc),
                    value = display.volumeBrightnessBarInnerPaddingDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP -
                        QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    label = stringResource(
                        R.string.quick_launcher_volume_brightness_bar_inner_padding_value,
                        display.volumeBrightnessBarInnerPaddingDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(volumeBrightnessBarInnerPaddingDp = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-corner-radius") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bar_corner_radius),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bar_corner_radius_desc),
                    value = display.volumeBrightnessBarCornerRadiusDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP -
                        QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    label = stringResource(
                        R.string.quick_launcher_volume_brightness_bar_corner_radius_value,
                        display.volumeBrightnessBarCornerRadiusDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(volumeBrightnessBarCornerRadiusDp = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-gap") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bar_gap),
                    value = display.volumeBrightnessBarGapDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_GAP_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_GAP_DP.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_GAP_DP -
                        QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_GAP_DP - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    label = stringResource(
                        R.string.quick_launcher_volume_brightness_bar_gap_value,
                        display.volumeBrightnessBarGapDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(volumeBrightnessBarGapDp = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-opacity") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bar_opacity),
                    value = display.volumeBrightnessBarOpacityPercent.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT.toFloat()..
                        QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT -
                        QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    label = stringResource(
                        R.string.quick_launcher_volume_brightness_bar_opacity_value,
                        display.volumeBrightnessBarOpacityPercent,
                    ),
                    formatLabel = { "${it.roundToInt()}%" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(volumeBrightnessBarOpacityPercent = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("brightness-bar-double-tap-action") {
                SettingLinkRow(
                    title = stringResource(R.string.quick_launcher_brightness_bar_double_tap_action),
                    subtitle = doubleTapActionSummary(display.brightnessBarDoubleTapActionPayload),
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onClick = { onPickDoubleTapAction("brightness") },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-bar-double-tap-action-mode") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_volume_bar_double_tap_action_mode),
                    summary = stringResource(R.string.quick_launcher_volume_bar_double_tap_action_mode_desc),
                    checked = display.volumeBarDoubleTapActionMode,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(volumeBarDoubleTapActionMode = checked))
                    },
                )
            },
        )
        if (display.volumeBarDoubleTapActionMode) {
            add(
                settingsCardScopeItem("volume-bar-double-tap-action") {
                    SettingLinkRow(
                        title = stringResource(R.string.quick_launcher_volume_bar_double_tap_action),
                        subtitle = doubleTapActionSummary(display.volumeBarDoubleTapActionPayload),
                        enabled = enabled && display.volumeBrightnessBarsEnabled,
                        onClick = { onPickDoubleTapAction("volume") },
                    )
                },
            )
        } else {
            add(
                settingsCardScopeItem("volume-bar-double-tap-volume") {
                    SettingsSliderRow(
                        title = stringResource(R.string.quick_launcher_volume_bar_double_tap_volume),
                        value = display.volumeBarDoubleTapVolumePercent.toFloat(),
                        valueRange = QuickLauncherDisplaySettings.MIN_BAR_DOUBLE_TAP_VOLUME_PERCENT.toFloat()..
                            QuickLauncherDisplaySettings.MAX_BAR_DOUBLE_TAP_VOLUME_PERCENT.toFloat(),
                        steps = QuickLauncherDisplaySettings.MAX_BAR_DOUBLE_TAP_VOLUME_PERCENT -
                            QuickLauncherDisplaySettings.MIN_BAR_DOUBLE_TAP_VOLUME_PERCENT - 1,
                        enabled = enabled && display.volumeBrightnessBarsEnabled,
                        label = stringResource(
                            R.string.quick_launcher_volume_brightness_bar_opacity_value,
                            display.volumeBarDoubleTapVolumePercent,
                        ),
                        formatLabel = { "${it.roundToInt()}%" },
                        onValueChange = { value ->
                            onDisplayChange(
                                display.copy(volumeBarDoubleTapVolumePercent = value.roundToInt())
                            )
                        },
                    )
                },
            )
        }
    }
}

fun androidx.compose.foundation.lazy.LazyListScope.quickLauncherAppearanceSettingsSection(
    appearanceItems: List<CardItem>,
) {
    groupedCardItems("quick-launcher-appearance", appearanceItems)
}

/** 「音量 / 亮度条面板」分区（本地定制）。 */
fun androidx.compose.foundation.lazy.LazyListScope.quickLauncherVolumeBrightnessSection(
    items: List<CardItem>,
) {
    groupedCardItems("quick-launcher-volume-brightness", items)
}
