package com.slideindex.app.util

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.slideindex.app.diagnostic.EdgeDiag
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * 音量直连系统档位（通用版；原版 ContinuousAdjustController / VolumeControlHelper 的原逻辑保持不动）。
 *
 * 保留直连的三个特性，只对「绝对设置没到位」做通用兜底：
 * 1. 行程按调节条轨道高度换算（整条高度 = 0→100%），而不是原版的半屏固定行程；
 * 2. 目标档位线性换算、逐 1 级，无异步队列、无 10 级网格吸附；
 * 3. 同步 `setStreamVolume` 后立即回读，返回系统真实 fraction 用于显示。
 *
 * 当 ROM（如 ColorOS）静默忽略绝对设置、或单步 adjust 不是 1 档时：
 * - 绝不在主线程调用 `adjustStreamVolume`（避免主线程阻塞与系统音量条震荡）；
 * - 把收敛交给后台单线程，复用 [VolumeControlHelper.applyStreamLevel] 的回读校验、
 *   实测步长缓存、网格吸附与单调推进，只处理最新目标。
 * 正常 ROM 一次写入即到位，回退分支根本不触发，行为与纯直连完全一致。
 */
internal object DirectVolumeAdjust {
    private const val TAG = "DirectVolumeAdjust"

    private val fallbackExecutor = Executors.newSingleThreadExecutor()
    private val pendingFallbackWant = AtomicInteger(Int.MIN_VALUE)

    // 诊断包埋点（EdgeDiag 仅 debug 生效）：记录目标档位与系统回读，定位 ColorOS 的静默忽略/步长异常。
    private val diagHandler = Handler(Looper.getMainLooper())
    private var diagContext: Context? = null
    @Volatile private var lastDiagWant = -1
    private val delayedReadback = Runnable {
        val ctx = diagContext ?: return@Runnable
        val manager = ctx.getSystemService(AudioManager::class.java) ?: return@Runnable
        val stream = AudioManager.STREAM_MUSIC
        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.getStreamMinVolume(stream)
        } else {
            0
        }
        val max = manager.getStreamMaxVolume(stream).coerceAtLeast(min + 1)
        val after = manager.getStreamVolume(stream).coerceIn(min, max)
        EdgeDiag.log("volume", "directDelayed +200ms want=$lastDiagWant actual=$after range=$min..$max") // i18n-ignore
    }

    /** 与 AdjustLevelIndicatorLayoutEngine.layout 的 iconArea / labelArea 对齐。 */
    private const val TRACK_ICON_AREA_DP = 36f
    private const val TRACK_LABEL_AREA_DP = 22f

    /** 条长行程（px）：整条轨道高度对应 0→100%。 */
    fun spanPx(context: Context): Float {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        return (com.slideindex.app.overlay.AdjustLevelIndicator.PILL_HEIGHT_DP -
            TRACK_ICON_AREA_DP - TRACK_LABEL_AREA_DP)
            .coerceAtLeast(1f) * density
    }

    /** 写入媒体音量并返回系统真实 fraction（0..1）。 */
    fun write(context: Context, fraction: Float): Float {
        val clamped = fraction.coerceIn(0f, 1f)
        if (!VolumeControlHelper.hasAccess(context)) return clamped
        val manager = context.getSystemService(AudioManager::class.java) ?: return clamped
        val stream = AudioManager.STREAM_MUSIC
        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.getStreamMinVolume(stream)
        } else {
            0
        }
        val max = manager.getStreamMaxVolume(stream).coerceAtLeast(min + 1)
        val want = (clamped * (max - min)).roundToInt() + min
        runCatching { manager.setStreamVolume(stream, want, 0) }
            .onFailure { Log.w(TAG, "setStreamVolume failed want=$want", it) }
        val actual = manager.getStreamVolume(stream).coerceIn(min, max)
        var fallbackApplied = "none"
        if (actual != want) {
            fallbackApplied = "asyncFallback"
            scheduleFallback(context.applicationContext, stream, min, max, want)
        }
        EdgeDiag.log(
            "volume",
            "direct fraction=${String.format(Locale.US, "%.4f", clamped)} want=$want " +
                "setActual=$actual fallback=$fallbackApplied range=$min..$max", // i18n-ignore
        )
        diagContext = context.applicationContext
        lastDiagWant = want
        diagHandler.removeCallbacks(delayedReadback)
        diagHandler.postDelayed(delayedReadback, 200L)
        return (actual - min).toFloat() / (max - min)
    }

    /** 后台单线程收敛：只在最新目标仍未到位时复用原版的回读校验与自适应步长。 */
    private fun scheduleFallback(
        appContext: Context,
        stream: Int,
        min: Int,
        max: Int,
        want: Int,
    ) {
        pendingFallbackWant.set(want)
        runCatching {
            fallbackExecutor.execute {
                val target = pendingFallbackWant.get()
                if (target == Int.MIN_VALUE) return@execute
                val manager = appContext.getSystemService(AudioManager::class.java) ?: return@execute
                val current = manager.getStreamVolume(stream).coerceIn(min, max)
                if (current == target) {
                    pendingFallbackWant.compareAndSet(target, Int.MIN_VALUE)
                    return@execute
                }
                val finalLevel = runCatching {
                    VolumeControlHelper.applyStreamLevel(manager, stream, target, min, max)
                }.getOrElse {
                    Log.w(TAG, "fallback applyStreamLevel failed", it)
                    manager.getStreamVolume(stream).coerceIn(min, max)
                }
                pendingFallbackWant.compareAndSet(target, Int.MIN_VALUE)
                EdgeDiag.log(
                    "volume",
                    "directFallback target=$target actual=$finalLevel range=$min..$max", // i18n-ignore
                )
            }
        }.onFailure { Log.w(TAG, "fallback schedule failed", it) }
    }
}
