package com.slideindex.app.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import com.slideindex.app.settings.QuickLauncherDisplaySettings
import com.slideindex.app.util.BrightnessControlHelper
import com.slideindex.app.util.ContinuousAdjustController
import com.slideindex.app.util.VolumeControlHelper

/**
 * 独立于快速启动器面板的「亮度 / 音量条面板」（竖向版）。
 *
 * 面板本体（矩形、网格、翻页、编辑拖拽、工具栏）不做任何改动，本类只负责条面板的
 * 几何、绘制与触摸。
 *
 * 特性：
 * - **始终贴在屏幕边缘一侧**：条面板贴在与快速启动器相反的屏幕边缘（快速启动器在左，
 *   条面板贴右边缘；快速启动器在右，条面板贴左边缘），方便左右手都能触发；
 * - 竖向排列：**上亮度、下音量**（可通过设置上下互换）；
 * - 滑条竖向，**上拖 = 增加**音量/亮度；
 * - 图标纯显示、画在条内顶部：**亮度 = 圆点，音量 = 横向对称的等边三角形**；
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
    }

    /** 设置开关：库 → 快速启动器 → 外观里的「音量条/亮度条面板」。 */
    private fun enabled(): Boolean = host.settings().quickLauncherDisplay.volumeBrightnessBarsEnabled

    /** 上下位置互换：开 = 音量在上、亮度在下。 */
    private fun swapped(): Boolean = host.settings().quickLauncherDisplay.volumeBrightnessBarsSwapped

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

    /** 纯显示图标尺寸。 */
    private fun iconSize(): Float = host.dp(18f)

    // ---------------- 颜色 ----------------
    private val sliderTrack = 0x22FFFFFF.toInt()
    private val sliderTrackBorder = 0x1EFFFFFF.toInt()
    private val sliderFill = 0xFFFFFFFF.toInt()
    private val iconColor = 0xF2FFFFFF.toInt()
    private val cardBorder = 0x18FFFFFF.toInt()

    // ---------------- 状态 ----------------
    private var brightnessFraction = 0.5f
    private var volumeFraction = 0.5f
    private var brightnessUserAdjusting = false
    private var dragTarget: StripTarget? = null

    private enum class StripTarget { BRIGHTNESS, VOLUME }

    /** 连续调节控制器：拖动预览、松手提交、最新值优先。 */
    private val continuousAdjust = ContinuousAdjustController(appContext, overlayBrightness = null)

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

    /** 面板关闭时注销监听、停轮询。 */
    internal fun stop() {
        unregisterVolumeReceiver()
        unregisterBrightnessObserver()
        stopBrightnessPolling()
        brightnessUserAdjusting = false
    }

    internal fun refresh() {
        brightnessFraction = BrightnessControlHelper.readBrightnessFraction(appContext)
        volumeFraction = host.actionExecutor()
            .readVolumeFraction(VolumeControlHelper.Stream.MEDIA)
        host.invalidate()
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiver != null) return
        volumeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != VOLUME_CHANGED_ACTION) return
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
     * 计算条面板矩形（竖向，**始终贴在屏幕边缘一侧**）：
     *
     * - 贴在与快速启动器**相反**的屏幕边缘：快速启动器在左 → 条面板贴右边缘；
     *   快速启动器在右 → 条面板贴左边缘（左右手都能触发）；
     * - 优先放在快速启动器旁边（留 [panelGap]），空间不够时贴到屏幕边缘；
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
        val side = host.side()

        val rightEdgePanel = side == PanelSide.LEFT
        val left: Float
        val right: Float
        if (rightEdgePanel) {
            // 快速启动器在左：条面板贴右边缘；若旁边有空间则先按间距放在面板右侧。
            val byGap = panelRect.right + gap
            left = if (byGap + panelWidth <= screenWidth) byGap else screenWidth - panelWidth
            right = left + panelWidth
        } else {
            // 快速启动器在右：条面板贴左边缘；若旁边有空间则先按间距放在面板左侧。
            val byGap = panelRect.left - gap - panelWidth
            left = if (byGap >= 0f) byGap else 0f
            right = left + panelWidth
        }
        val top = panelRect.top.coerceAtLeast(0f)
        var bottom = panelRect.bottom.coerceAtMost(screenHeight)
        val needHeight = 2f * iconSize() + 2f * barW + 3f * pad
        if (bottom - top < needHeight) return RectF(0f, 0f, 0f, 0f)
        bottom = top + (bottom - top).coerceAtLeast(needHeight)
        return RectF(left, top, right, bottom)
    }

    /** 第 [row] 行滑条的矩形：0 = 顶部行，1 = 底部行（按互换开关决定含义）。 */
    private fun barRect(panelRect: RectF, row: Int): RectF {
        val pad = innerPadding()
        val barW = barWidth()
        val icon = iconSize()
        val contentTop = panelRect.top + pad
        val contentBottom = panelRect.bottom - pad
        val contentH = contentBottom - contentTop
        val rowH = (contentH - pad) / 2f
        val rowTop = contentTop + row * (rowH + pad)
        val left = panelRect.left + pad
        return RectF(left, rowTop, left + barW, rowTop + rowH)
    }

    /** 滑条内顶部纯显示图标的矩形。 */
    private fun iconRect(bar: RectF): RectF {
        val icon = iconSize()
        val cx = bar.centerX()
        return RectF(cx - icon / 2f, bar.top, cx + icon / 2f, bar.top + icon)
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
        if (!enabled()) return
        val rect = rect(panelRect)
        if (rect.isEmpty) return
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
        val topBar = barRect(rect, 0)
        drawVerticalSlider(canvas, trackRect(topBar), fractionFor(targetForRow(0)), radius, trackPaint, trackBorderPaint, fillPaint)
        drawIconFor(canvas, topBar, targetForRow(0))
        val bottomBar = barRect(rect, 1)
        drawVerticalSlider(canvas, trackRect(bottomBar), fractionFor(targetForRow(1)), radius, trackPaint, trackBorderPaint, fillPaint)
        drawIconFor(canvas, bottomBar, targetForRow(1))
    }

    private fun fractionFor(target: StripTarget): Float =
        if (target == StripTarget.BRIGHTNESS) brightnessFraction else volumeFraction

    private fun drawCard(canvas: Canvas, rect: RectF) {
        val corner = cornerRadius()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(barOpacity(), 0, 0, 0)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, corner, corner, paint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cardBorder
            style = Paint.Style.STROKE
            strokeWidth = host.dp(0.5f)
        }
        canvas.drawRoundRect(rect, corner, corner, borderPaint)
    }

    /** 竖向滑条：满圆角、无滑块，填充从底部往上（上拖调高）。 */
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
            val filled = RectF(track.left, track.top + track.height() - fillH, track.right, track.bottom)
            canvas.drawRoundRect(filled, radius, radius, fillPaint)
        }
        canvas.drawRoundRect(track, radius, radius, trackPaint)
        canvas.drawRoundRect(track, radius, radius, trackBorderPaint)
    }

    /** 按目标画条内顶部的纯显示图标：亮度 = 圆点，音量 = 横向对称等边三角形。 */
    private fun drawIconFor(canvas: Canvas, bar: RectF, target: StripTarget) {
        if (target == StripTarget.BRIGHTNESS) {
            drawDotIcon(canvas, iconRect(bar))
        } else {
            drawTriangleIcon(canvas, iconRect(bar))
        }
    }

    /** 亮度图标：圆点。 */
    private fun drawDotIcon(canvas: Canvas, iconRect: RectF) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(iconRect.centerX(), iconRect.centerY(), iconRect.width() / 2f, paint)
    }

    /** 音量图标：横向对称的等边三角形（顶点朝右，关于水平轴对称）。 */
    private fun drawTriangleIcon(canvas: Canvas, iconRect: RectF) {
        val cx = iconRect.centerX()
        val cy = iconRect.centerY()
        val w = iconRect.width()
        // 等边三角形：底边竖直在左，顶点在右；高 = w * √3/2。
        val h = w * 0.866f
        val path = Path()
        path.moveTo(cx - w / 2f, cy - h / 2f)
        path.lineTo(cx - w / 2f, cy + h / 2f)
        path.lineTo(cx + w / 2f, cy)
        path.close()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, paint)
    }

    // ---------------- 触摸 ----------------

    /**
     * 消费条面板区域内的触摸。区域内手势只做拖动调节，不触发翻页、选格或关面板。
     * 滑条竖向：**上拖 = 增加**（fraction = 1 - 手指在轨道内的相对位置）。
     */
    internal fun handleTouch(
        event: MotionEvent,
        touchX: Float,
        localY: Float,
        panelRect: RectF
    ): Boolean {
        if (!enabled()) return false
        val rect = rect(panelRect)
        if (rect.isEmpty || !rect.contains(touchX, localY)) return false
        val isUp = event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        if (isUp) {
            val target = dragTarget
            dragTarget = null
            if (target == StripTarget.BRIGHTNESS) {
                continuousAdjust.setFraction(
                    ContinuousAdjustController.Mode.BRIGHTNESS,
                    brightnessFraction,
                    previewOnly = false,
                )
                brightnessUserAdjusting = true
                mainHandler.postDelayed({
                    brightnessUserAdjusting = false
                    refresh()
                }, 350L)
            }
            host.invalidate()
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_DOWN &&
            event.actionMasked != MotionEvent.ACTION_MOVE
        ) {
            return false
        }
        val row = if (localY < rect.top + rect.height() / 2f) 0 else 1
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            dragTarget = targetForRow(row)
            refresh()
            return true
        }
        val target = dragTarget ?: return true
        val bar = barRect(rect, if (target == targetForRow(0)) 0 else 1)
        val track = trackRect(bar)
        val fraction = (1f - (localY - track.top) / track.height())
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
}
