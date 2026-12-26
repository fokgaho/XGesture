package com.slideindex.app.ui.quicklauncher

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.slideindex.app.R
import com.slideindex.app.overlay.layout.PanelIconShape
import com.slideindex.app.settings.QuickLauncherDisplaySettings
import com.slideindex.app.ui.SettingDropdownRow
import com.slideindex.app.ui.SettingsSliderRow
import com.slideindex.app.ui.miuix.CardItem
import com.slideindex.app.ui.miuix.MiuixSwitchRow
import com.slideindex.app.ui.miuix.groupedCardItems
import com.slideindex.app.ui.settings.components.settingsCardScopeItem
import kotlin.math.roundToInt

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
            settingsCardScopeItem("volume-brightness-bar-inner-side") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bars_inner_side),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bars_inner_side_desc),
                    checked = display.volumeBrightnessBarsInnerSide,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(volumeBrightnessBarsInnerSide = checked))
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
            settingsCardScopeItem("volume-brightness-bar-volume-sensitivity-follow-bar") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_volume_bar_sensitivity_follow_bar),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bars_sensitivity_follow_bar_desc),
                    checked = display.volumeBarSensitivityFollowBar,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(volumeBarSensitivityFollowBar = checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-volume-sensitivity-percent") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_volume_bar_sensitivity_percent),
                    value = display.volumeBarSensitivityPercent.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_BAR_SENSITIVITY_PERCENT.toFloat()..
                        QuickLauncherDisplaySettings.MAX_BAR_SENSITIVITY_PERCENT.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_BAR_SENSITIVITY_PERCENT -
                        QuickLauncherDisplaySettings.MIN_BAR_SENSITIVITY_PERCENT - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled &&
                        display.volumeBarSensitivityFollowBar,
                    label = stringResource(
                        R.string.adjust_sensitivity_percent_value,
                        display.volumeBarSensitivityPercent,
                    ),
                    formatLabel = { "${it.roundToInt()}%" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(volumeBarSensitivityPercent = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-brightness-sensitivity-follow-bar") {
                MiuixSwitchRow(
                    title = stringResource(R.string.quick_launcher_brightness_bar_sensitivity_follow_bar),
                    summary = stringResource(R.string.quick_launcher_volume_brightness_bars_sensitivity_follow_bar_desc),
                    checked = display.brightnessBarSensitivityFollowBar,
                    enabled = enabled && display.volumeBrightnessBarsEnabled,
                    onCheckedChange = { checked ->
                        onDisplayChange(display.copy(brightnessBarSensitivityFollowBar = checked))
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-brightness-sensitivity-percent") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_brightness_bar_sensitivity_percent),
                    value = display.brightnessBarSensitivityPercent.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_BAR_SENSITIVITY_PERCENT.toFloat()..
                        QuickLauncherDisplaySettings.MAX_BAR_SENSITIVITY_PERCENT.toFloat(),
                    steps = QuickLauncherDisplaySettings.MAX_BAR_SENSITIVITY_PERCENT -
                        QuickLauncherDisplaySettings.MIN_BAR_SENSITIVITY_PERCENT - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled &&
                        display.brightnessBarSensitivityFollowBar,
                    label = stringResource(
                        R.string.adjust_sensitivity_percent_value,
                        display.brightnessBarSensitivityPercent,
                    ),
                    formatLabel = { "${it.roundToInt()}%" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(brightnessBarSensitivityPercent = value.roundToInt())
                        )
                    },
                )
            },
        )
        add(
            settingsCardScopeItem("volume-brightness-bar-drag-full-range") {
                SettingsSliderRow(
                    title = stringResource(R.string.quick_launcher_volume_brightness_bar_drag_full_range),
                    value = display.volumeBrightnessBarDragFullRangeDp.toFloat(),
                    valueRange = QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP.toFloat()..
                        QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP.toFloat(),
                    steps = (QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP -
                        QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP) / 10 - 1,
                    enabled = enabled && display.volumeBrightnessBarsEnabled &&
                        !display.volumeBarSensitivityFollowBar &&
                        !display.brightnessBarSensitivityFollowBar,
                    label = stringResource(
                        R.string.quick_launcher_volume_brightness_bar_drag_full_range_value,
                        display.volumeBrightnessBarDragFullRangeDp,
                    ),
                    formatLabel = { "${it.roundToInt()} dp" },
                    onValueChange = { value ->
                        onDisplayChange(
                            display.copy(volumeBrightnessBarDragFullRangeDp = value.roundToInt())
                        )
                    },
                )
            },
        )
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
