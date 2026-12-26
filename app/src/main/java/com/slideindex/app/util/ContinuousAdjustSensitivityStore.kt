package com.slideindex.app.util

import android.content.Context

/**
 * 内置「滑动调节亮度 / 滑动调节音量」的滑动灵敏度是否跟随调节条长度。
 *
 * 开（默认）：滑过整条高度对应 0→100%；
 * 关：沿用固定距离（半屏高度）换算，与条长无关。
 *
 * 与 [VolumeAdjustPanelStore] / [BrightnessAdjustPanelStore] 同层，各自独立开关，
 * 用轻量 SharedPreferences，避免为一个布尔拉整份设置快照。
 */
object ContinuousAdjustSensitivityStore {
    internal const val PREFS = "continuous_adjust_sensitivity"
    private const val KEY_VOLUME_FOLLOW_BAR = "volume_follow_bar"
    private const val KEY_BRIGHTNESS_FOLLOW_BAR = "brightness_follow_bar"
    private const val KEY_VOLUME_PERCENT = "volume_percent"
    private const val KEY_BRIGHTNESS_PERCENT = "brightness_percent"

    const val MIN_SENSITIVITY_PERCENT = 0
    const val MAX_SENSITIVITY_PERCENT = 200
    const val DEFAULT_SENSITIVITY_PERCENT = 100

    fun followBar(context: Context, mode: ContinuousAdjustController.Mode): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(followBarKeyFor(mode), true)

    fun setFollowBar(context: Context, mode: ContinuousAdjustController.Mode, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(followBarKeyFor(mode), enabled)
            .apply()
    }

    /** 跟随条长时的灵敏度百分比（100 = 滑过整条对应 0→100%，200 = 灵敏度翻倍，0 = 滑动不改数值）。 */
    fun sensitivityPercent(context: Context, mode: ContinuousAdjustController.Mode): Int =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(percentKeyFor(mode), DEFAULT_SENSITIVITY_PERCENT)
            .coerceIn(MIN_SENSITIVITY_PERCENT, MAX_SENSITIVITY_PERCENT)

    fun setSensitivityPercent(
        context: Context,
        mode: ContinuousAdjustController.Mode,
        percent: Int,
    ) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(
                percentKeyFor(mode),
                percent.coerceIn(MIN_SENSITIVITY_PERCENT, MAX_SENSITIVITY_PERCENT),
            )
            .apply()
    }

    private fun followBarKeyFor(mode: ContinuousAdjustController.Mode): String = when (mode) {
        ContinuousAdjustController.Mode.VOLUME -> KEY_VOLUME_FOLLOW_BAR
        ContinuousAdjustController.Mode.BRIGHTNESS -> KEY_BRIGHTNESS_FOLLOW_BAR
    }

    private fun percentKeyFor(mode: ContinuousAdjustController.Mode): String = when (mode) {
        ContinuousAdjustController.Mode.VOLUME -> KEY_VOLUME_PERCENT
        ContinuousAdjustController.Mode.BRIGHTNESS -> KEY_BRIGHTNESS_PERCENT
    }
}
