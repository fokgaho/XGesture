package com.slideindex.app.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.media.AudioManager
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import com.slideindex.app.gesture.GestureAction
import com.slideindex.app.launcher.QuickLauncherItemCodec
import com.slideindex.app.settings.QuickLauncherDisplaySettings
import com.slideindex.app.util.BrightnessControlHelper
import com.slideindex.app.util.ContinuousAdjustController
import com.slideindex.app.util.GestureActionIconBitmap
import com.slideindex.app.util.VolumeControlHelper
import kotlin.math.max
import kotlin.math.min

/**
 * 独立于快速启动器面板的「亮度 / 音量条面板」（竖向版）。
 *
 * 面板本体（矩形、网格、翻页、编辑拖拽、工具栏）不做任何改动，本类只负责条面板的
 * 几何、绘制与触摸。
 *
 * 特性：
 * - **与快速启动器同侧摆放**：右边缘触发 → 快速启动器右侧；左边缘触发 → 快速启动器左侧。
 *   默认「靠外侧」（贴近触发侧屏幕边缘），可在设置里切换为「靠内侧」；两种模式都保留条面板间距；
 * - 竖向排列：**上亮度、下音量**（可通过设置上下互换）；
 * - 滑条竖向，**仅相对滑动**：按下不跳值，移动超过门槛（亮度 3dp / 音量 2dp）后上拖 = 增加、下拖 = 减少；
 *   拖动期间及写入收敛期内显示只跟手指/内存目标值，不受系统异步队列回读延迟干扰；
 * - 同一条内双击：亮度条执行设定动作；音量条按设置执行指定动作或设定指定音量（默认 10%）；
 * - 图标纯显示、画在条内顶部：调用内置「滑动调节亮度 / 滑动调节音量」细线图标
 *   （[ThinActionIcons] 的 Brightness / VolumeUp，经 [GestureActionIconBitmap] 渲染），
 *   宽度 = 条宽度的 1/2，随单条厚度联动；
 * - 拖动走 [ContinuousAdjustController]（拖动预览、松手提交），音量广播、亮度轮询同步。
 */
internal class QuickLauncherVolumeBrightnessPanel(
    private val ctrl: QuickLauncherOverlayController
) {
    private val host get() = ctrl.host
    private val appContext: Context get() = host.context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

        /** 亮度条开始滑动的门槛（dp）；阈值内的小抖动不改数值，跨过阈值后从当前位置重新起算。 */
        private const val DRAG_SLOP_DP = 3f
        /** 音量条门槛（dp）：更跟手，起步跳变由「跨过门槛后从当前帧重新起算」消除。 */
        private const val VOLUME_DRAG_SLOP_DP = 2f
        /** 音量写入异步队列的静默收敛时间（ms）：期间不用系统中间档位覆盖显示。 */
        private const val VOLUME_SETTLE_MS = 600L
        /** 同一条内双击判定窗口（ms）。 */
        private const val DOUBLE_TAP_WINDOW_MS = 280L
        /** 操作条横向放大比例（激活度 0→1 时最多放大 9%）。 */
        private const val ACTIVE_STRETCH = 0.09f
        /** 操作条纵向放大比例（受内边距限制，不压到相邻条/页码区）。 */
        private const val ACTIVE_STRETCH_Y = 0.04f
        /** 激活/回落动画时长（ms）。 */
        private const val ACTIVATE_DURATION_MS = 120L
        private const val DEACTIVATE_DURATION_MS = 180L
        /** 双击脉冲时长（ms）。 */
        private const val PULSE_DURATION_MS = 220L
    }

    /** 设置开关：库 → 快速启动器 → 外观里的「音量条/亮度条面板」。 */
    private fun enabled(): Boolean = host.settings().quickLauncherDisplay.volumeBrightnessBarsEnabled

    /** 上下位置互换：开 = 音量在上、亮度在下。 */
    private fun swapped(): Boolean = host.settings().quickLauncherDisplay.volumeBrightnessBarsSwapped

    /** 条面板是否靠内侧：false（默认）= 靠外侧，true = 靠内侧。 */
    private fun placeOnInnerSide(): Boolean =
        host.settings().quickLauncherDisplay.volumeBrightnessBarsInnerSide

    /** 条面板与快速启动器面板之间的间距。 */
    private fun panelGap(): Float =
        host.dp(host.settings().quickLauncherDisplay.volumeBrightnessBarGapDp.toFloat())

    /** 单条滑条的宽度：沿用「单条厚度」设置。 */
    private fun barWidth(): Float {
        val dp = host.settings().quickLauncherDisplay.volumeBrightnessBarHeightDp.toFloat()
        return host.dp(dp).coerceIn(
            host.dp(QuickLauncherDisplaySettings.MIN_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP.toFloat()),
            host.dp(QuickLauncherDisplaySettings.MAX_VOLUME_BRIGHTNESS_BAR_HEIGHT_DP.toFloat()),
        )
    }

    /** 条面板内边距（dp）：滑条与面板上下/左右边框的距离。 */
    private fun innerPadding(): Float =
        host.dp(host.settings().quickLauncherDisplay.volumeBrightnessBarInnerPaddingDp.toFloat())

    /** 条面板圆角（dp）。 */
    private fun cornerRadius(): Float =
        host.dp(host.settings().quickLauncherDisplay.volumeBrightnessBarCornerRadiusDp.toFloat())

    /** 条面板不透明度（0–255 alpha）。 */
    private fun barOpacity(): Int =
        (host.settings().quickLauncherDisplay.volumeBrightnessBarOpacityPercent.coerceIn(20, 100) * 255 / 100)

    /** 纯显示图标的目标宽度：条宽度的 1/2，随单条厚度联动。 */
    private fun iconWidth(): Float = barWidth() * 0.5f

    /** 图标距条顶部的内缩，避免压到滑条顶部圆角。 */
    private fun iconTopInset(): Float = barWidth() * 0.14f

    // ---------------- 颜色 ----------------
    private val sliderTrack = 0x22FFFFFF.toInt()
    private val sliderTrackBorder = 0x1EFFFFFF.toInt()
    /** 滑条填充：半透明白（约 65%），让条内已填充部分也能透出底下的毛玻璃模糊。 */
    private val sliderFill = 0xA6FFFFFF.toInt()
    private val iconColor = 0xF2FFFFFF.toInt()
    private val iconColorOnFill = 0xE6000000.toInt()

    // ---------------- 状态 ----------------
    private var brightnessFraction = 0.5f
    private var volumeFraction = 0.5f
    private var brightnessUserAdjusting = false
    private var dragTarget: StripTarget? = null

    private enum class StripTarget { BRIGHTNESS, VOLUME }

    private var brightnessActivation = 0f
    private var volumeActivation = 0f
    private var activationAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null

    /** 连续调节控制器：拖动预览、松手提交、最新值优先。 */
    private val continuousAdjust = ContinuousAdjustController(appContext, overlayBrightness = null)

    /**
     * 条面板自己的毛玻璃层，材质与快速启动器面板同源（[OverlayMaterialSpec]）。
     *
     * ⚠️ 必须独立一张：一张 BackgroundBlurDrawable 只有一个 RenderNode / 一个矩形，
     * 复用快速启动器的实例会把面板的模糊区域覆盖掉。
     */
    private val frostedGlass = LocalFrostedGlassDrawable { host.overlayView() }
    private var glassActive = false

    // ---------------- 同步监听 ----------------
    private var volumeReceiver: BroadcastReceiver? = null
    private var brightnessObserver: ContentObserver? = null
    private var brightnessPollRunnable: Runnable? = null

    /** 面板开启时注册同步监听并读取当前值。 */
    internal fun start() {
        if (!enabled()) return
        registerVolumeReceiver()
        registerBrightnessObserver()
        startBrightnessPolling()
        refresh()
    }

    /** 每次快速启动器会话开始：清激活态并读取当前亮度/音量。 */
    internal fun onSessionStart() {
        resetActivation()
        resetTapHistory()
        refresh()
    }

    /** 会话结束：重置触摸与激活态，避免下次呼出残留。 */
    internal fun onSessionEnd() {
        resetTouch()
        resetActivation()
    }

    /** 面板关闭时注销监听、停轮询。 */
    internal fun stop() {
        unregisterVolumeReceiver()
        unregisterBrightnessObserver()
        stopBrightnessPolling()
        brightnessUserAdjusting = false
        touchActive = false
        dragTarget = null
        dragMoved = false
        volumeSettleRunnable?.let { mainHandler.removeCallbacks(it) }
        volumeSettleRunnable = null
        lastVolumeDragEndMs = 0L
        resetTapHistory()
        resetActivation()
        clearGlass()
    }

    // ---------------- 激活放大动画 ----------------

    private fun resetActivation() {
        activationAnimator?.cancel()
        pulseAnimator?.cancel()
        activationAnimator = null
        pulseAnimator = null
        brightnessActivation = 0f
        volumeActivation = 0f
    }

    private fun activationOf(target: StripTarget): Float =
        if (target == StripTarget.BRIGHTNESS) brightnessActivation else volumeActivation

    private fun setActivation(target: StripTarget, value: Float, durationMs: Long) {
        val from = activationOf(target)
        if (from == value) return
        activationAnimator?.cancel()
        activationAnimator = ValueAnimator.ofFloat(from, value).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val v = it.animatedValue as Float
                if (target == StripTarget.BRIGHTNESS) brightnessActivation = v else volumeActivation = v
                host.invalidate()
            }
            start()
        }
    }

    /** 双击确认脉冲：快速放大后回落。 */
    private fun pulseActivation(target: StripTarget) {
        pulseAnimator?.cancel()
        activationAnimator?.cancel()
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = PULSE_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val v = it.animatedValue as Float
                if (target == StripTarget.BRIGHTNESS) brightnessActivation = v else volumeActivation = v
                host.invalidate()
            }
            start()
        }
    }

    /** 让本帧不再使用的毛玻璃层退出合成，避免残留上一帧的模糊区域。 */
    private fun clearGlass() {
        if (glassActive) {
            frostedGlass.clear()
            glassActive = false
        }
    }

    internal fun refresh() {
        brightnessFraction = BrightnessControlHelper.readBrightnessFraction(appContext)
        volumeFraction = host.actionExecutor()
            .readVolumeFraction(VolumeControlHelper.Stream.MEDIA)
        host.invalidate()
    }

    private fun refreshBrightness() {
        brightnessFraction = BrightnessControlHelper.readBrightnessFraction(appContext)
        host.invalidate()
    }

    /**
     * 音量写入后启动静默收敛：期间不把系统回读的中间档位画到条面板上，
     * 等异步队列排空后再用真实档位对齐一次。
     */
    private fun scheduleVolumeSettle() {
        lastVolumeDragEndMs = SystemClock.uptimeMillis()
        volumeSettleRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            volumeSettleRunnable = null
            volumeFraction = host.actionExecutor()
                .readVolumeFraction(VolumeControlHelper.Stream.MEDIA)
            host.invalidate()
        }
        volumeSettleRunnable = runnable
        mainHandler.postDelayed(runnable, VOLUME_SETTLE_MS)
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiver != null) return
        volumeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != VOLUME_CHANGED_ACTION) return
                // 拖动与写入收敛期间不让系统回读覆盖显示：异步队列的中间档位会把填充拉回造成卡顿/突跳。
                if (touchActive) return
                if (SystemClock.uptimeMillis() - lastVolumeDragEndMs < VOLUME_SETTLE_MS) return
                val streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                if (streamType == AudioManager.STREAM_MUSIC) {
                    volumeFraction = host.actionExecutor()
                        .readVolumeFraction(VolumeControlHelper.Stream.MEDIA)
                    host.invalidate()
                }
            }
        }
        appContext.registerReceiver(volumeReceiver, IntentFilter(VOLUME_CHANGED_ACTION))
    }

    private fun unregisterVolumeReceiver() {
        volumeReceiver?.let { runCatching { appContext.unregisterReceiver(it) } }
        volumeReceiver = null
    }

    private fun registerBrightnessObserver() {
        if (brightnessObserver != null) return
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                if (brightnessUserAdjusting) return
                brightnessFraction = BrightnessControlHelper.readBrightnessFraction(appContext)
                host.invalidate()
            }
        }
        brightnessObserver = observer
        runCatching {
            appContext.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
                true,
                observer,
            )
            appContext.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                true,
                observer,
            )
        }
    }

    private fun unregisterBrightnessObserver() {
        brightnessObserver?.let {
            runCatching {
                appContext.contentResolver.unregisterContentObserver(it)
            }
        }
        brightnessObserver = null
    }

    private fun startBrightnessPolling() {
        stopBrightnessPolling()
        val runnable = object : Runnable {
            override fun run() {
                if (!enabled()) {
                    stopBrightnessPolling()
                    return
                }
                if (!brightnessUserAdjusting) {
                    brightnessFraction = BrightnessControlHelper.readBrightnessFraction(appContext)
                    host.invalidate()
                }
                mainHandler.postDelayed(this, 400L)
            }
        }
        brightnessPollRunnable = runnable
        mainHandler.postDelayed(runnable, 400L)
    }

    private fun stopBrightnessPolling() {
        brightnessPollRunnable?.let { mainHandler.removeCallbacks(it) }
        brightnessPollRunnable = null
    }

    // ---------------- 几何 ----------------

    /**
     * 计算条面板矩形（竖向，与快速启动器同侧）：
     *
     * - 右边缘触发（快速启动器在右）→ 条面板在快速启动器右侧；
     *   左边缘触发（快速启动器在左）→ 条面板在快速启动器左侧；
     * - 默认「靠外侧」（贴近触发侧屏幕边缘）；开启「靠内侧」后放到快速启动器朝向屏幕中部的一侧；
     * - 两种模式都与快速启动器保留 [panelGap] 间距，空间不足时贴到屏幕边缘；
     * - 竖向与快速启动器面板对齐（上下同高），并保证至少能放下两条滑条。
     */
    internal fun rect(panelRect: RectF): RectF {
        if (!enabled() || panelRect.isEmpty) return RectF(0f, 0f, 0f, 0f)
        val barW = barWidth()
        val pad = innerPadding()
        val panelWidth = barW + pad * 2f
        val screenWidth = host.context.resources.displayMetrics.widthPixels.toFloat()
        val screenHeight = host.context.resources.displayMetrics.heightPixels.toFloat()
        val gap = panelGap()
        val onLeftSide = host.side() == PanelSide.LEFT
        // 靠外侧：右侧触发 → 面板右侧；左侧触发 → 面板左侧。
        // 靠内侧：反过来，放到快速启动器朝向屏幕中部的一侧。
        val placeOnRight = onLeftSide == placeOnInnerSide()
        val left = if (placeOnRight) {
            (panelRect.right + gap)
                .coerceAtMost(screenWidth - panelWidth)
                .coerceAtLeast(0f)
        } else {
            (panelRect.left - gap - panelWidth)
                .coerceAtLeast(0f)
                .coerceAtMost(screenWidth - panelWidth)
        }
        val top = panelRect.top.coerceAtLeast(0f)
        var bottom = panelRect.bottom.coerceAtMost(screenHeight)
        val needHeight = 2f * barW + 3f * pad
        if (bottom - top < needHeight) return RectF(0f, 0f, 0f, 0f)
        bottom = top + (bottom - top).coerceAtLeast(needHeight)
        return RectF(left, top, left + panelWidth, bottom)
    }

    /** 第 [row] 行滑条的矩形：0 = 顶部行，1 = 底部行（按互换开关决定含义）。 */
    private fun barRect(panelRect: RectF, row: Int): RectF {
        val pad = innerPadding()
        val barW = barWidth()
        val contentTop = panelRect.top + pad
        val contentBottom = panelRect.bottom - pad
        val contentH = contentBottom - contentTop
        val rowH = (contentH - pad) / 2f
        val rowTop = contentTop + row * (rowH + pad)
        val left = panelRect.left + pad
        return RectF(left, rowTop, left + barW, rowTop + rowH)
    }

    /** 滑条轨道矩形：占满整条（图标盖在轨道顶部，纯显示、不占轨道）。 */
    private fun trackRect(bar: RectF): RectF = RectF(bar.left, bar.top, bar.right, bar.bottom)

    /** 第 [row] 行对应的滑条目标（考虑上下互换）。 */
    private fun targetForRow(row: Int): StripTarget = if (row == 0) {
        if (swapped()) StripTarget.VOLUME else StripTarget.BRIGHTNESS
    } else {
        if (swapped()) StripTarget.BRIGHTNESS else StripTarget.VOLUME
    }

    // ---------------- 绘制 ----------------

    internal fun draw(canvas: Canvas, panelRect: RectF) {
        if (!enabled()) {
            clearGlass()
            return
        }
        val rect = rect(panelRect)
        if (rect.isEmpty) {
            clearGlass()
            return
        }
        drawCard(canvas, rect)
        val radius = barWidth() / 2f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = sliderTrack
            style = Paint.Style.FILL
        }
        val trackBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = sliderTrackBorder
            style = Paint.Style.STROKE
            strokeWidth = host.dp(0.5f)
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = sliderFill
            style = Paint.Style.FILL
        }

        // 先画两条滑条（占满整条），再画条内顶部的纯显示图标。
        for (row in 0..1) {
            val target = targetForRow(row)
            val fraction = fractionFor(target)
            val bar = stretchedBarRect(rect, row, target)
            drawVerticalSlider(canvas, trackRect(bar), fraction, bar.width() / 2f, trackPaint, trackBorderPaint, fillPaint)
            drawIconFor(canvas, bar, target, fraction)
        }
    }

    /** 正在操作的条横纵整体放大，幅度限制在内边距内，不压到相邻条与页码区。 */
    private fun stretchedBarRect(panelRect: RectF, row: Int, target: StripTarget): RectF {
        val bar = barRect(panelRect, row)
        val activation = activationOf(target)
        if (activation <= 0f) return bar
        val pad = innerPadding()
        val edgeRoom = max(0f, pad - host.dp(1f))
        val middleRoom = max(0f, pad / 2f - host.dp(0.5f))
        val expandX = min(bar.width() * ACTIVE_STRETCH * activation / 2f, edgeRoom)
        val desiredY = bar.height() * ACTIVE_STRETCH_Y * activation / 2f
        val expandTop = if (row == 0) min(desiredY, edgeRoom) else min(desiredY, middleRoom)
        val expandBottom = if (row == 1) min(desiredY, edgeRoom) else min(desiredY, middleRoom)
        return RectF(
            bar.left - expandX,
            bar.top - expandTop,
            bar.right + expandX,
            bar.bottom + expandBottom,
        )
    }

    private fun fractionFor(target: StripTarget): Float =
        if (target == StripTarget.BRIGHTNESS) brightnessFraction else volumeFraction

    /**
     * 面板底：与快速启动器面板同款毛玻璃材质（[OverlayMaterialSpec] 的模糊半径、着色、
     * 左上高光、内描边、深浅色），圆角用条面板自己的圆角设置；「条面板不透明度」作为
     * 整层 alpha。系统模糊不可用 / 全局关闭「面板毛玻璃」时，回退到同材质的实色底。
     */
    private fun drawCard(canvas: Canvas, rect: RectF) {
        val corner = cornerRadius()
        val alpha = barOpacity() / 255f
        val spec = OverlayMaterialSpec.fromContext(appContext)
        val isDark = OverlayPanelTheme.isDarkTheme(appContext)
        val blurDrawn = frostedGlass.draw(
            canvas = canvas,
            bounds = rect,
            spec = spec,
            density = host.density(),
            isDark = isDark,
            cornerRadiusPx = corner,
            alpha = alpha,
        )
        if (blurDrawn) {
            glassActive = true
            return
        }
        glassActive = false
        val base = spec.solidFallbackColor(isDark)
        val fallbackAlpha = (android.graphics.Color.alpha(base) * alpha).toInt().coerceIn(0, 255)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (base and 0x00FFFFFF) or (fallbackAlpha shl 24)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, corner, corner, paint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = spec.innerBorderColor(isDark).let {
                val a = (android.graphics.Color.alpha(it) * alpha).toInt().coerceIn(0, 255)
                (it and 0x00FFFFFF) or (a shl 24)
            }
            style = Paint.Style.STROKE
            strokeWidth = spec.innerBorderWidthPx(host.density())
        }
        if (borderPaint.color != 0) {
            canvas.drawRoundRect(rect, corner, corner, borderPaint)
        }
    }

    /**
     * 竖向滑条：满圆角、无滑块，填充从底部往上（上拖调高）。
     *
     * 填充必须裁剪到轨道的满圆角轮廓内：低档位时填充只剩一小截，
     * 直接按大圆角画一个很矮的圆角矩形会在轨道底部圆角处向两侧/向下突出，
     * 超出条面板容器（截图里最低音量/亮度时露出的白色小横条）。
     */
    private fun drawVerticalSlider(
        canvas: Canvas,
        track: RectF,
        fraction: Float,
        radius: Float,
        trackPaint: Paint,
        trackBorderPaint: Paint,
        fillPaint: Paint
    ) {
        val fill = fraction.coerceIn(0f, 1f)
        val fillH = track.height() * fill
        if (fillH > 0f) {
            trackClipPath.reset()
            trackClipPath.addRoundRect(track, radius, radius, Path.Direction.CW)
            val save = canvas.save()
            canvas.clipPath(trackClipPath)
            canvas.drawRect(track.left, track.bottom - fillH, track.right, track.bottom, fillPaint)
            canvas.restoreToCount(save)
        }
        canvas.drawRoundRect(track, radius, radius, trackPaint)
        canvas.drawRoundRect(track, radius, radius, trackBorderPaint)
    }

    private val trackClipPath = Path()

    /** 经 [GestureActionIconBitmap] 渲染好的图标位图 + 非透明内容包围盒。 */
    private data class IconArt(val bitmap: Bitmap, val src: Rect)

    private val iconArtCache = HashMap<String, IconArt>()

    /**
     * 取内置「滑动调节亮度 / 滑动调节音量」细线图标（[ThinActionIcons] 的
     * Brightness / VolumeUp，走 [GestureActionIconBitmap] 渲染），按当前条宽缓存。
     */
    private fun iconArtFor(target: StripTarget, tint: Int): IconArt {
        val renderPx = (barWidth() * 2f).toInt().coerceAtLeast(48)
        val action = when (target) {
            StripTarget.BRIGHTNESS -> GestureAction.AdjustBrightness()
            StripTarget.VOLUME -> GestureAction.AdjustVolume
        }
        val key = "${target.name}:$renderPx:$tint"
        iconArtCache[key]?.let { return it }
        val bitmap = GestureActionIconBitmap.get(
            action = action,
            sizePx = renderPx,
            tintArgb = tint,
        )
        val art = IconArt(bitmap, contentBounds(bitmap))
        if (iconArtCache.size >= 16) iconArtCache.clear()
        iconArtCache[key] = art
        return art
    }

    /** 扫描 alpha 得到图标实际绘制内容的包围盒（裁掉矢量图四周的透明留白）。 */
    private fun contentBounds(bitmap: Bitmap): Rect {
        val w = bitmap.width
        val h = bitmap.height
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) != 0) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return Rect(0, 0, w, h)
        return Rect(left, top, right + 1, bottom + 1)
    }

    /**
     * 画条内顶部的纯显示图标：宽度固定为条宽度的 1/2（随单条厚度联动），
     * 居中盖在滑条顶部，不参与触摸。
     */
    private fun drawIconFor(canvas: Canvas, bar: RectF, target: StripTarget, fraction: Float) {
        if (bar.width() <= 0f || bar.height() <= 0f) return
        val base = iconArtFor(target, iconColor)
        val dstW = iconWidth().coerceAtMost(bar.width())
        val dstH = dstW * base.src.height() / base.src.width().coerceAtLeast(1)
        val dstTop = bar.top + iconTopInset()
        // 图标中心已被白色填充覆盖时换成深色图标，避免白底白图标看不见。
        val centerY = dstTop + dstH / 2f
        val filledAtCenter = fraction >= ((bar.bottom - centerY) / bar.height().coerceAtLeast(1f))
        val tint = if (filledAtCenter) iconColorOnFill else iconColor
        val art = if (tint == iconColor) base else iconArtFor(target, tint)
        val dst = RectF(
            bar.centerX() - dstW / 2f,
            dstTop,
            bar.centerX() + dstW / 2f,
            dstTop + dstH,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(art.bitmap, art.src, dst, paint)
    }

    // ---------------- 触摸 ----------------

    /**
     * 本次手势是否归属于条面板（只有 ACTION_DOWN 落在条面板矩形内才为 true）。
     *
     * 不能按「当前触点是否在矩形内」逐帧判断：翻页拖到一半手指滑进条面板区域时，
     * 逐帧判断会把 MOVE / UP 吞掉，快速启动器收不到 UP 就停在半页。
     */
    private var touchActive = false

    /** 滑动起点与起始值：条面板只做**相对滑动**，不按手指绝对位置跳值（防误触）。 */
    private var dragStartY = 0f
    private var dragStartFraction = 0f
    private var dragFullRangePx = 1f
    private var dragMoved = false
    /** 最近一次音量写入结束时间（uptimeMillis）；静默期内不让系统回读覆盖显示。 */
    private var lastVolumeDragEndMs = 0L
    private var volumeSettleRunnable: Runnable? = null
    /** 双击判定：上一次轻点所在的条与抬手时间。拖动不算轻点。 */
    private var lastTapTarget: StripTarget? = null
    private var lastTapUpTimeMs = 0L

    /**
     * 消费条面板区域内的触摸（**仅滑动**）：
     * - 只有从条面板内按下的手势才归条面板，面板外按下后滑进来的 MOVE / UP 一律放行；
     * - 按下不跳值，移动超过 [DRAG_SLOP_DP] 才认定为滑动，按相对起点的位移增减（上拖 = 增加）；
     * - 轻点 / 按住不动不改亮度音量，但这次触摸仍由条面板吃掉，不穿透去翻页或关面板。
     */
    internal fun handleTouch(
        event: MotionEvent,
        touchX: Float,
        localY: Float,
        panelRect: RectF
    ): Boolean {
        val action = event.actionMasked
        if (!enabled()) {
            resetTouch()
            resetTapHistory()
            return false
        }
        val rect = rect(panelRect)
        if (action == MotionEvent.ACTION_DOWN) {
            resetTouch()
            if (rect.isEmpty || !rect.contains(touchX, localY)) return false
            touchActive = true
            val dividerY = barRect(rect, 0).bottom + innerPadding() / 2f
            val row = if (localY < dividerY) 0 else 1
            val target = targetForRow(row)
            setActivation(target, 1f, ACTIVATE_DURATION_MS)
            if (SystemClock.uptimeMillis() - lastVolumeDragEndMs < VOLUME_SETTLE_MS) {
                // 刚滑完的静默期内沿用内存目标值（与内置「滑动调节音量」显示口径一致），
                // 不回读系统异步队列尚未写完的中间档位。
                refreshBrightness()
                volumeFraction = continuousAdjust.currentFraction()
                host.invalidate()
            } else {
                refresh()
            }
            dragTarget = target
            dragStartY = localY
            dragStartFraction = fractionFor(target)
            dragFullRangePx = barRect(rect, row).height().coerceAtLeast(1f)
            dragMoved = false
            return true
        }
        if (!touchActive) return false
        val isUp = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
        if (isUp) {
            val target = dragTarget
            val moved = dragMoved
            resetTouch()
            if (action == MotionEvent.ACTION_UP && !moved && target != null) {
                val previous = lastTapTarget
                val interval = event.eventTime - lastTapUpTimeMs
                lastTapTarget = target
                lastTapUpTimeMs = event.eventTime
                if (previous == target && interval <= DOUBLE_TAP_WINDOW_MS) {
                    resetTapHistory()
                    performDoubleTap(target, event, touchX, localY)
                    host.invalidate()
                    return true
                }
            }
            target?.let { setActivation(it, 0f, DEACTIVATE_DURATION_MS) }
            when (target) {
                StripTarget.BRIGHTNESS -> {
                    if (moved) {
                        continuousAdjust.setFraction(
                            ContinuousAdjustController.Mode.BRIGHTNESS,
                            brightnessFraction,
                            previewOnly = false,
                        )
                    }
                    brightnessUserAdjusting = true
                    mainHandler.postDelayed({
                        brightnessUserAdjusting = false
                        refresh()
                    }, 350L)
                }
                StripTarget.VOLUME -> {
                    if (moved) {
                        continuousAdjust.setFraction(
                            ContinuousAdjustController.Mode.VOLUME,
                            volumeFraction,
                        )
                    }
                    scheduleVolumeSettle()
                }
                null -> Unit
            }
            host.invalidate()
            return true
        }
        if (action != MotionEvent.ACTION_MOVE) return true
        val target = dragTarget ?: return true
        if (!dragMoved) {
            val slopDp = if (target == StripTarget.VOLUME) VOLUME_DRAG_SLOP_DP else DRAG_SLOP_DP
            if (kotlin.math.abs(localY - dragStartY) < host.dp(slopDp)) return true
            dragMoved = true
            // 从跨过门槛这一帧重新起算，避免把门槛内累计的位移一次性跳出来。
            dragStartY = localY
            dragStartFraction = fractionFor(target)
        }
        val fraction = (dragStartFraction + (dragStartY - localY) / dragFullRangePx)
            .coerceIn(0f, 1f)
        when (target) {
            StripTarget.BRIGHTNESS -> {
                brightnessFraction = fraction
                continuousAdjust.setFraction(
                    ContinuousAdjustController.Mode.BRIGHTNESS,
                    fraction,
                    previewOnly = true,
                )
            }
            StripTarget.VOLUME -> {
                volumeFraction = fraction
                continuousAdjust.setFraction(ContinuousAdjustController.Mode.VOLUME, fraction)
            }
        }
        host.invalidate()
        return true
    }

    private fun resetTouch() {
        touchActive = false
        dragTarget = null
        dragMoved = false
    }

    private fun resetTapHistory() {
        lastTapTarget = null
        lastTapUpTimeMs = 0L
    }

    /** 双击亮度条 / 音量条：执行配置的动作，或（音量条默认模式）设定指定音量。 */
    private fun performDoubleTap(
        target: StripTarget,
        event: MotionEvent,
        localX: Float,
        localY: Float,
    ) {
        pulseActivation(target)
        val display = host.settings().quickLauncherDisplay
        val payload = when (target) {
            StripTarget.BRIGHTNESS -> display.brightnessBarDoubleTapActionPayload
            StripTarget.VOLUME -> {
                if (display.volumeBarDoubleTapActionMode) {
                    display.volumeBarDoubleTapActionPayload
                } else {
                    val fraction = display.volumeBarDoubleTapVolumePercent
                        .coerceIn(
                            QuickLauncherDisplaySettings.MIN_BAR_DOUBLE_TAP_VOLUME_PERCENT,
                            QuickLauncherDisplaySettings.MAX_BAR_DOUBLE_TAP_VOLUME_PERCENT,
                        ) / 100f
                    VolumeControlHelper.setFraction(
                        appContext,
                        VolumeControlHelper.Stream.MEDIA,
                        fraction,
                    )
                    volumeFraction = fraction
                    scheduleVolumeSettle()
                    return
                }
            }
        }
        if (payload.isBlank()) return
        val action = QuickLauncherItemCodec.parseActionPayload(payload) ?: return
        host.gestureSession().performQuickLauncherAction(
            action,
            localX,
            localY,
            event.rawX,
            event.rawY,
            confirmHaptic = true,
        )
    }
}
