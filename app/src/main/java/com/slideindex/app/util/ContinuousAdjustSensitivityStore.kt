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

    const val MIN_STEPS = 0
    const val MAX_STEPS = 200
    const val DEFAULT_STEPS = 100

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

    /**
     * 调节级数（0 = 不分级连续变化；N = 把 0→100% 均分为 N 级，每档 1/N）。
     * 复用历史 percent 键名存储，旧值自然迁移为级数。
     */
    fun sensitivitySteps(context: Context, mode: ContinuousAdjustController.Mode): Int =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(stepsKeyFor(mode), DEFAULT_STEPS)
            .coerceIn(MIN_STEPS, MAX_STEPS)

    fun setSensitivitySteps(
        context: Context,
        mode: ContinuousAdjustController.Mode,
        steps: Int,
    ) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(stepsKeyFor(mode), steps.coerceIn(MIN_STEPS, MAX_STEPS))
            .apply()
    }

    private fun followBarKeyFor(mode: ContinuousAdjustController.Mode): String = when (mode) {
        ContinuousAdjustController.Mode.VOLUME -> KEY_VOLUME_FOLLOW_BAR
        ContinuousAdjustController.Mode.BRIGHTNESS -> KEY_BRIGHTNESS_FOLLOW_BAR
    }

    private fun stepsKeyFor(mode: ContinuousAdjustController.Mode): String = when (mode) {
        ContinuousAdjustController.Mode.VOLUME -> KEY_VOLUME_PERCENT
        ContinuousAdjustController.Mode.BRIGHTNESS -> KEY_BRIGHTNESS_PERCENT
    }
}
