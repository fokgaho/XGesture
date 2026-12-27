package com.slideindex.app.util

import android.content.Context

/**
 * 音量同步算法开关（条面板音量条与内置「滑动调节音量」共用）。
 *
 * 开（默认）：音量按系统 150 级线性换算，写入后回读系统真实音量校正显示，
 * 条面板带惯性平滑，快划时与系统音量条视觉节奏一致；
 * 关：沿用原来的线性换算，不做回读校正与惯性平滑。
 */
object VolumeSyncAlgorithmStore {
    internal const val PREFS = "volume_sync_algorithm"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }
}
