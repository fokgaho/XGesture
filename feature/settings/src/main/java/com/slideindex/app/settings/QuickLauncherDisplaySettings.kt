package com.slideindex.app.settings

import androidx.datastore.preferences.core.Preferences
import com.slideindex.app.overlay.layout.PanelIconShape
import kotlin.math.roundToInt

data class QuickLauncherDisplaySettings(
    val backgroundOpacityPercent: Int = DEFAULT_BACKGROUND_OPACITY_PERCENT,
    val iconSizeDp: Int = DEFAULT_ICON_SIZE_DP,
    val iconShape: Int = ICON_SHAPE_DEFAULT,
    val panelIconShape: PanelIconShape = PanelIconShape.FOLLOW_GLOBAL,
    /**
     * 是否在面板图标下方显示名称。
     *
     * 关掉后只显示图标，格子里的图标改为垂直居中，面板与文件夹都生效；
     * 名称仍用于无障碍朗读与搜索，不影响点击命中区域。
     */
    val showLabels: Boolean = true,
    /** 长按菜单触发方式（全局）：false = 松手触发，true = 达到长按时长立即触发。 */
    val longPressMenuImmediate: Boolean = false,
    /** 无长按菜单格子的触发方式（全局）：false = 松手触发，true = 到点立即触发默认长按行为。 */
    val longPressDefaultImmediate: Boolean = false,
    /** 长按菜单弹出方向（全局）：true = 图标上方，false = 图标下方。 */
    val longPressMenuAboveIcon: Boolean = true,
    val blurRadiusDp: Int = DEFAULT_BLUR_RADIUS_DP,
    /**
     * 是否显示面板底部那条操作栏（+ 添加 / − 编辑 / ⇄ 切面板）。
     *
     * 关掉后：普通使用态面板下方干净，进入编辑态只能走「设置 → 扩展中心 → 快速启动器」里的编辑器。
     * 但**编辑态本身仍然强制显示**——否则用户在面板内进了编辑态就再也没有「✓」可以退出来。
     */
    val showToolbar: Boolean = true,
    /**
     * 右侧面板是否左右**镜像**（默认开，维持历史设计）。
     *
     * 开着：右侧呼出时格子从右往左铺、翻页手势也跟着镜像，看起来就是左侧面板的镜像。
     * 关掉：不管从哪一侧呼出，格子一律从左往右铺，翻页也按从左往右的语义
     *（往左拖 → 下一页），和设置页预览、以及多数启动器的习惯一致。
     *
     * 注意：这里只影响「内容排版」；面板落在屏幕哪一边、从哪边滑出来仍由触发侧决定。
     */
    val mirrorOnRightSide: Boolean = true,
    /**
     * 是否在快速启动器上方显示独立的音量条/亮度条面板。
     *
     * 打开后，面板上方隔开间距单独放置一个只含亮度条与音量条的小面板，
     * 快速启动器面板本体（矩形、网格、翻页、编辑、工具栏）不受影响。
     */
    val volumeBrightnessBarsEnabled: Boolean = true,
    /** 音量条/亮度条的单条厚度（dp），越大条越粗。 */
    val volumeBrightnessBarHeightDp: Int = DEFAULT_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP,
    /**
     * 条面板内边距（dp）：滑条与面板上下边框的距离，越大条面板内部越舒展。
     */
    val volumeBrightnessBarInnerPaddingDp: Int = DEFAULT_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP,
    /** 条面板圆角（dp）。 */
    val volumeBrightnessBarCornerRadiusDp: Int = DEFAULT_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP,
    /** 条面板与快速启动器面板之间的间距（dp）。 */
    val volumeBrightnessBarGapDp: Int = DEFAULT_VOLUME_BRIGHTNESS_BAR_GAP_DP,
    /**
     * 快速启动器面板与屏幕边缘之间的距离（dp）：把面板整体从屏幕边缘内缩，
     * 不再贴着屏幕边。
     */
    val quickLauncherScreenGapDp: Int = DEFAULT_QUICK_LAUNCHER_SCREEN_GAP_DP,
    /**
     * 触发点在快速启动器面板中的垂直位置百分比（0–100）。
     * 50 = 面板垂直居中对齐触摸点（历史行为）；越小触摸点越靠面板顶端（面板整体下移）。
     */
    val quickLauncherAnchorRatioPercent: Int = DEFAULT_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT,
    /** 条面板不透明度（0–100%）。 */
    val volumeBrightnessBarOpacityPercent: Int = DEFAULT_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT,
    /**
     * 条面板上下位置互换：开 = 音量在上、亮度在下；关 = 亮度在上、音量在下。
     */
    val volumeBrightnessBarsSwapped: Boolean = false,
    /**
     * 条面板相对快速启动器的摆放位置：
     * 关（默认）= 靠外侧，放在快速启动器靠屏幕边缘的一侧；
     * 开 = 靠内侧，放在快速启动器靠屏幕中部的一侧。
     * 两种模式都保留条面板间距（[volumeBrightnessBarGapDp]）。
     */
    val volumeBrightnessBarsInnerSide: Boolean = false,
    /**
     * 条面板滑动灵敏度是否跟随条长：
     * 开（默认）= 方案 A，滑过整条高度对应 0→100%；
     * 关 = 方案 B，按固定距离（[volumeBrightnessBarDragFullRangeDp]）换算，手感与条长无关。
     */
    val volumeBrightnessBarsSensitivityFollowBar: Boolean = true,
    /** 音量条滑动灵敏度是否跟随条长（旧合并开关不传时作为兜底）。 */
    val volumeBarSensitivityFollowBar: Boolean = true,
    /** 亮度条滑动灵敏度是否跟随条长（旧合并开关不传时作为兜底）。 */
    val brightnessBarSensitivityFollowBar: Boolean = true,
    /** 音量条滑动灵敏度百分比（100 = 整条对应 0→100%，0 = 不随滑动改变，200 = 翻倍）。 */
    val volumeBarSensitivityPercent: Int = DEFAULT_BAR_SENSITIVITY_PERCENT,
    /** 亮度条滑动灵敏度百分比。 */
    val brightnessBarSensitivityPercent: Int = DEFAULT_BAR_SENSITIVITY_PERCENT,
    /** 方案 B（固定距离）下滑完 0→100% 需要的手指位移（dp）。 */
    val volumeBrightnessBarDragFullRangeDp: Int = DEFAULT_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP,
    /**
     * 多页时是否首尾相接循环翻页。
     *
     * 默认开启；关掉后恢复边界行为：第一页/最后一页继续向边界外拖会带边缘阻尼，
     * 松手也不会绕回另一端。
     */
    val cyclicPaging: Boolean = true,
) {
    companion object {
        const val MIN_BACKGROUND_OPACITY_PERCENT = 0
        const val MAX_BACKGROUND_OPACITY_PERCENT = 100
        /** 默认背景不透明度 63%。 */
        const val DEFAULT_BACKGROUND_OPACITY_PERCENT = 63

        const val MIN_ICON_SIZE_DP = 28
        const val MAX_ICON_SIZE_DP = 48
        /** 对齐 overlay 硬编码 `host.dp(38f)` */
        const val DEFAULT_ICON_SIZE_DP = 38

        /** 0 = 不模糊，仅显示纯色背景。 */
        const val MIN_BLUR_RADIUS_DP = 0
        const val MAX_BLUR_RADIUS_DP = 150
        /** 默认模糊强度 16 dp。 */
        const val DEFAULT_BLUR_RADIUS_DP = 16

        /** 不二次裁剪，保留系统绘制结果。 */
        const val ICON_SHAPE_DEFAULT = 0
        /** @deprecated 已移除；持久化值 1 会迁移为 [ICON_SHAPE_DEFAULT]。 */
        const val ICON_SHAPE_ROUNDED_LEGACY = 1
        const val ICON_SHAPE_CIRCLE = 2
        const val ICON_SHAPE_ADAPTIVE = 3

        /** 音量条/亮度条的单条厚度下限（dp）。 */
        const val MIN_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP = 12
        /** 音量条/亮度条的单条厚度上限（dp）。 */
        const val MAX_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP = 48
        /** 默认单条厚度 25dp（原版 10dp 的 2.5 倍）。 */
        const val DEFAULT_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP = 25

        /** 条面板内边距（上下）下限（dp）。 */
        const val MIN_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP = 4
        /** 条面板内边距（上下）上限（dp）。 */
        const val MAX_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP = 24
        /** 默认内边距 8dp（滑条与上下边框各 8dp）。 */
        const val DEFAULT_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP = 8

        /** 条面板圆角下限（dp）。 */
        const val MIN_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP = 4
        /** 条面板圆角上限（dp）。 */
        const val MAX_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP = 32
        /** 默认圆角 16dp。 */
        const val DEFAULT_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP = 16

        /** 条面板与快速启动器面板间距下限（dp）。 */
        const val MIN_VOLUME_BRIGHTNESS_BAR_GAP_DP = 4
        /** 条面板与快速启动器面板间距上限（dp）。 */
        const val MAX_VOLUME_BRIGHTNESS_BAR_GAP_DP = 40
        /** 默认间距 12dp。 */
        const val DEFAULT_VOLUME_BRIGHTNESS_BAR_GAP_DP = 12

        /** 快速启动器与屏幕边缘距离下限（dp）。 */
        const val MIN_QUICK_LAUNCHER_SCREEN_GAP_DP = 4
        /** 快速启动器与屏幕边缘距离上限（dp）。 */
        const val MAX_QUICK_LAUNCHER_SCREEN_GAP_DP = 80
        /** 默认快速启动器屏幕边距 4dp。 */
        const val DEFAULT_QUICK_LAUNCHER_SCREEN_GAP_DP = 4

        /** 触发点在面板中垂直位置百分比下限（0=面板顶端对齐触发点）。 */
        const val MIN_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT = 0
        /** 触发点在面板中垂直位置百分比上限（100=面板底端对齐触发点）。 */
        const val MAX_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT = 100
        /** 默认 50%：面板垂直居中对齐触摸点，与历史行为一致。 */
        const val DEFAULT_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT = 50

        /** 条面板不透明度下限（%）。 */
        const val MIN_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT = 20
        /** 条面板不透明度上限（%）。 */
        const val MAX_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT = 100
        /** 默认不透明度 60%。 */
        const val DEFAULT_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT = 60

        /** 条面板滑动全程距离（固定距离模式）下限（dp）。 */
        const val MIN_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP = 100
        /** 条面板滑动全程距离（固定距离模式）上限（dp）。 */
        const val MAX_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP = 400
        /** 默认滑动全程距离 200dp。 */
        const val DEFAULT_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP = 200

        /** 条面板滑动灵敏度百分比范围（0-200，100 = 整条对应 0→100%）。 */
        const val MIN_BAR_SENSITIVITY_PERCENT = 0
        const val MAX_BAR_SENSITIVITY_PERCENT = 200
        const val DEFAULT_BAR_SENSITIVITY_PERCENT = 100

        fun coerceIconShape(shape: Int): Int = when (shape) {
            ICON_SHAPE_CIRCLE, ICON_SHAPE_ADAPTIVE -> shape
            else -> ICON_SHAPE_DEFAULT
        }

        fun legacyBackgroundOpacityPercent(panelOpacity: Float): Int {
            val alpha = (225f * panelOpacity).toInt().coerceIn(150, 225)
            return (alpha * 100f / 255f).roundToInt()
                .coerceIn(MIN_BACKGROUND_OPACITY_PERCENT, MAX_BACKGROUND_OPACITY_PERCENT)
        }

        fun backgroundAlphaArgb(backgroundOpacityPercent: Int): Int =
            (255f * backgroundOpacityPercent.coerceIn(
                MIN_BACKGROUND_OPACITY_PERCENT,
                MAX_BACKGROUND_OPACITY_PERCENT,
            ) / 100f).roundToInt().coerceIn(0, 255)

        fun fromPreferences(prefs: Preferences): QuickLauncherDisplaySettings {
            val storedOpacity = prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_BACKGROUND_OPACITY_PERCENT]
            return QuickLauncherDisplaySettings(
                backgroundOpacityPercent = storedOpacity?.coerceIn(
                    MIN_BACKGROUND_OPACITY_PERCENT,
                    MAX_BACKGROUND_OPACITY_PERCENT,
                ) ?: DEFAULT_BACKGROUND_OPACITY_PERCENT,
                iconSizeDp = (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_ICON_SIZE_DP]
                    ?: DEFAULT_ICON_SIZE_DP)
                    .coerceIn(MIN_ICON_SIZE_DP, MAX_ICON_SIZE_DP),
                iconShape = coerceIconShape(
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_ICON_SHAPE] ?: ICON_SHAPE_DEFAULT,
                ),
                panelIconShape = PanelIconShape.fromName(
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_ICON_SHAPE_NAME]
                ),
                showLabels = prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_SHOW_LABELS] ?: true,
                longPressMenuImmediate =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_LONG_PRESS_MENU_IMMEDIATE] ?: false,
                longPressDefaultImmediate =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_LONG_PRESS_DEFAULT_IMMEDIATE] ?: false,
                longPressMenuAboveIcon =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_LONG_PRESS_MENU_ABOVE] ?: true,
                blurRadiusDp = (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_BLUR_RADIUS_DP]
                    ?: DEFAULT_BLUR_RADIUS_DP)
                    .coerceIn(MIN_BLUR_RADIUS_DP, MAX_BLUR_RADIUS_DP),
                showToolbar = prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_SHOW_TOOLBAR] ?: true,
                mirrorOnRightSide = prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_MIRROR_ON_RIGHT_SIDE] ?: true,
                volumeBrightnessBarsEnabled =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BARS_ENABLED] ?: true,
                volumeBrightnessBarHeightDp = (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP]
                    ?: DEFAULT_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP)
                    .coerceIn(MIN_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP, MAX_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP),
                volumeBrightnessBarInnerPaddingDp =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP]
                        ?: DEFAULT_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP)
                        .coerceIn(MIN_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP, MAX_VOLUME_BRIGHTNESS_BAR_INNER_PADDING_DP),
                volumeBrightnessBarCornerRadiusDp =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP]
                        ?: DEFAULT_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP)
                        .coerceIn(MIN_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP, MAX_VOLUME_BRIGHTNESS_BAR_CORNER_RADIUS_DP),
                volumeBrightnessBarGapDp =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BAR_GAP_DP]
                        ?: DEFAULT_VOLUME_BRIGHTNESS_BAR_GAP_DP)
                        .coerceIn(MIN_VOLUME_BRIGHTNESS_BAR_GAP_DP, MAX_VOLUME_BRIGHTNESS_BAR_GAP_DP),
                quickLauncherScreenGapDp =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_SCREEN_GAP_DP]
                        ?: DEFAULT_QUICK_LAUNCHER_SCREEN_GAP_DP)
                        .coerceIn(MIN_QUICK_LAUNCHER_SCREEN_GAP_DP, MAX_QUICK_LAUNCHER_SCREEN_GAP_DP),
                quickLauncherAnchorRatioPercent =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT]
                        ?: DEFAULT_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT)
                        .coerceIn(
                            MIN_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT,
                            MAX_QUICK_LAUNCHER_ANCHOR_RATIO_PERCENT,
                        ),
                volumeBrightnessBarOpacityPercent =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT]
                        ?: DEFAULT_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT)
                        .coerceIn(MIN_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT, MAX_VOLUME_BRIGHTNESS_BAR_OPACITY_PERCENT),
                volumeBrightnessBarsSwapped =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BARS_SWAPPED] ?: false,
                volumeBrightnessBarsInnerSide =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BARS_INNER_SIDE] ?: false,
                volumeBrightnessBarsSensitivityFollowBar =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BARS_SENSITIVITY_FOLLOW_BAR] ?: true,
                volumeBarSensitivityFollowBar =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BAR_SENSITIVITY_FOLLOW_BAR]
                        ?: prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BARS_SENSITIVITY_FOLLOW_BAR]
                        ?: true,
                brightnessBarSensitivityFollowBar =
                    prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_BRIGHTNESS_BAR_SENSITIVITY_FOLLOW_BAR]
                        ?: prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BARS_SENSITIVITY_FOLLOW_BAR]
                        ?: true,
                volumeBarSensitivityPercent =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BAR_SENSITIVITY_PERCENT]
                        ?: DEFAULT_BAR_SENSITIVITY_PERCENT)
                        .coerceIn(MIN_BAR_SENSITIVITY_PERCENT, MAX_BAR_SENSITIVITY_PERCENT),
                brightnessBarSensitivityPercent =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_BRIGHTNESS_BAR_SENSITIVITY_PERCENT]
                        ?: DEFAULT_BAR_SENSITIVITY_PERCENT)
                        .coerceIn(MIN_BAR_SENSITIVITY_PERCENT, MAX_BAR_SENSITIVITY_PERCENT),
                volumeBrightnessBarDragFullRangeDp =
                    (prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP]
                        ?: DEFAULT_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP)
                        .coerceIn(
                            MIN_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP,
                            MAX_VOLUME_BRIGHTNESS_BAR_DRAG_FULL_RANGE_DP,
                        ),
                cyclicPaging = prefs[SettingsPreferenceKeys.QUICK_LAUNCHER_CYCLIC_PAGING] ?: true,
            )
        }
    }
}
