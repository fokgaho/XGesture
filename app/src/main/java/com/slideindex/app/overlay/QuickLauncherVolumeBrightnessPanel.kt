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
import com.slideindex.app.R
import com.slideindex.app.data.AppInfo
import com.slideindex.app.gesture.GestureAction
import com.slideindex.app.launcher.QuickLauncherItem
import com.slideindex.app.launcher.QuickLauncherItemCodec
import com.slideindex.app.launcher.QuickLauncherItemType
import com.slideindex.app.settings.QuickLauncherDisplaySettings
import com.slideindex.app.util.BrightnessControlHelper
import com.slideindex.app.util.ContinuousAdjustController
import com.slideindex.app.util.GestureActionIconBitmap
import com.slideindex.app.util.QuickLauncherIconResolver
import com.slideindex.app.util.TaskManagerUtil
import com.slideindex.app.util.TaskSwitcherMenuActions
import com.slideindex.app.util.VolumeControlHelper
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
        /** 底部页码指示区高度（dp）：与快速启动器页码距底边一致。 */
        private const val PAGE_DOTS_HEIGHT_DP = 20f
        /** 后台应用列表滚动门槛（dp）。 */
        private const val LIST_DRAG_SLOP_DP = 4f
        /** 图标与关闭胶囊之间的间距，相对图标直径：上下等比（图标底↔胶囊↔下一图标顶等距）。 */
        private const val CLOSE_GAP_RATIO = 0.205f
        /** 关闭胶囊宽度相对图标宽度的比例（扁长条，按效果图比例）。 */
        private const val CLOSE_WIDTH_RATIO = 0.50f
        /** 关闭胶囊高度相对图标宽度的比例（约 8–10dp）。 */
        private const val CLOSE_HEIGHT_RATIO = 0.22f
        /** 后台应用行高相对图标直径的比例：一屏约可见 4.5 个图标。 */
        private const val RECENT_ROW_HEIGHT_RATIO = 1.63f
        /** 后台应用长按弹出菜单延时（ms）。 */
        private const val RECENT_LONG_PRESS_MS = 450L
    }

    /** 设置开关：库 → 快速启动器 → 外观里的「音量条/亮度条面板」。 */
    private fun enabled(): Boolean = host.settings().quickLauncherDisplay.volumeBrightnessBarsEnabled

    /** 上下位置互换：开 = 音量在上、亮度在下。 */
    private fun swapped(): Boolean = host.settings().quickLauncherDisplay.volumeBrightnessBarsSwapped

    /** 条面板是否靠内侧：false（默认）= 靠外侧，true = 靠内侧。 */
    private fun placeOnInnerSide(): Boolean =
        host.settings().quickLauncherDisplay.volumeBrightnessBarsInnerSide

    /** 是否开启第二页后台应用（默认关）。 */
    private fun recentAppsEnabled(): Boolean =
        host.settings().quickLauncherDisplay.volumeBrightnessBarRecentAppsEnabled

    /** 底部页码区高度：开启第二页时才占位。 */
    private fun pageDotsHeight(): Float =
        if (recentAppsEnabled()) host.dp(PAGE_DOTS_HEIGHT_DP) else 0f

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
    private val closeRed = 0xFFE53935.toInt()
    private val closeCross = 0xFFFFFFFF.toInt()

    // ---------------- 状态 ----------------
    private var brightnessFraction = 0.5f
    private var volumeFraction = 0.5f
    private var brightnessUserAdjusting = false
    private var dragTarget: StripTarget? = null

    private enum class StripTarget { BRIGHTNESS, VOLUME }

    /** 当前页：0 = 音量/亮度条，1 = 后台应用。 */
    private var currentPage = 0
    private var brightnessActivation = 0f
    private var volumeActivation = 0f
    private var activationAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null

    /** 第二页后台应用条目（图标 + 任务标识）。 */
    private data class RecentAppChip(
        val packageName: String,
        val app: AppInfo,
        val taskId: Int,
        val rawIdentifier: String,
        val topComponent: String,
        val userId: Int,
    )

    private var recentApps = mutableListOf<RecentAppChip>()
    private var recentAppsLoading = false
    private var recentScrollY = 0f
    private var recentListStartY = 0f
    private var recentListStartScroll = 0f
    private var recentListMoved = false
    private var recentListTapIndex = -1
    private var lastQuickLauncherPanelRect = RectF()
    private var recentLongPressRunnable: Runnable? = null
    private var recentContextMenu: TaskSwitcherContextMenuLayout? = null
    private var recentMenuHighlight = -1
    private var recentMenuAwaitingRelease = false
    private var recentMenuTapActive = false
    private var pageDotTapActive = false
    private var pageDotTapStartY = 0f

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

    /** 每次快速启动器会话开始：回到第一页、清激活态，读取当前值并按需刷新后台应用。 */
    internal fun onSessionStart() {
        dismissRecentContextMenu()
        currentPage = 0
        recentScrollY = 0f
        resetActivation()
        resetTapHistory()
        recentListMoved = false
        pageDotTapActive = false
        refresh()
        if (recentAppsEnabled()) refreshRecentApps()
    }

    /** 会话结束：重置翻页与激活态，避免下次呼出残留。 */
    internal fun onSessionEnd() {
        dismissRecentContextMenu()
        currentPage = 0
        recentScrollY = 0f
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
        dismissRecentContextMenu()
        resetActivation()
        currentPage = 0
        recentListMoved = false
        pageDotTapActive = false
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

    /** 后台异步读取最近任务并映射为已安装应用图标。 */
    private fun refreshRecentApps() {
        if (!recentAppsEnabled() || !TaskManagerUtil.hasPermission()) {
            recentApps = mutableListOf()
            recentScrollY = 0f
            host.invalidate()
            return
        }
        if (recentAppsLoading) return
        recentAppsLoading = true
        val appsSnapshot = host.apps()
        val appsByPackage = appsSnapshot.associateBy { it.packageName }
        val selfPackage = appContext.packageName
        Thread {
            val chips = runCatching {
                val seen = LinkedHashSet<String>()
                TaskManagerUtil.refreshRecentTasks().mapNotNull { ref ->
                    val pkg = ref.identifier.substringBefore('/').substringBefore(':')
                    if (pkg.isBlank() || pkg == selfPackage || !seen.add(pkg)) return@mapNotNull null
                    val app = appsByPackage[pkg] ?: return@mapNotNull null
                    RecentAppChip(
                        packageName = pkg,
                        app = app,
                        taskId = ref.taskId,
                        rawIdentifier = ref.identifier,
                        topComponent = ref.topComponent.orEmpty(),
                        userId = ref.userId,
                    )
                }
            }.getOrDefault(emptyList())
            mainHandler.post {
                recentAppsLoading = false
                recentApps = chips.toMutableList()
                recentScrollY = max(0f, recentScrollY)
                host.invalidate()
            }
        }.start()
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
        val needHeight = 2f * barW + 3f * pad + pageDotsHeight()
        if (bottom - top < needHeight) return RectF(0f, 0f, 0f, 0f)
        bottom = top + (bottom - top).coerceAtLeast(needHeight)
        return RectF(left, top, left + panelWidth, bottom)
    }

    /** 底部页码指示区（横向两圆点），仅在开启第二页时存在。 */
    private fun pageDotsRect(panelRect: RectF): RectF =
        RectF(panelRect.left, panelRect.bottom - pageDotsHeight(), panelRect.right, panelRect.bottom)

    /** 第 [row] 行滑条的矩形：0 = 顶部行，1 = 底部行（按互换开关决定含义）。 */
    private fun barRect(panelRect: RectF, row: Int): RectF {
        val pad = innerPadding()
        val barW = barWidth()
        val contentTop = panelRect.top + pad
        val contentBottom = panelRect.bottom - pageDotsHeight() - pad
        val contentH = contentBottom - contentTop
        val rowH = (contentH - pad) / 2f
        val rowTop = contentTop + row * (rowH + pad)
        val left = panelRect.left + pad
        return RectF(left, rowTop, left + barW, rowTop + rowH)
    }

    /** 第二页后台应用列表可视区域：横向与面板同宽，给 3/4 面板宽的图标留足空间。 */
    private fun recentListRect(panelRect: RectF): RectF {
        val pad = innerPadding()
        return RectF(
            panelRect.left,
            panelRect.top + pad,
            panelRect.right,
            panelRect.bottom - pageDotsHeight() - pad,
        )
    }

    /** 后台应用图标尺寸：面板宽度的 3/4，单列居中。 */
    private fun recentIconSize(): Float =
        (barWidth() + innerPadding() * 2f) * 0.75f

    /** 后台应用每行的高度：按效果图约 2.1 倍图标直径，给胶囊与上下留足空间。 */
    private fun recentRowHeight(): Float = recentIconSize() * RECENT_ROW_HEIGHT_RATIO

    private fun maxRecentScroll(panelRect: RectF): Float =
        max(0f, recentApps.size * recentRowHeight() - recentListRect(panelRect).height())

    /** 第 [index] 个后台应用在列表坐标系中的矩形（已减去滚动偏移）。 */
    private fun recentChipRect(panelRect: RectF, index: Int): RectF {
        val list = recentListRect(panelRect)
        val rowH = recentRowHeight()
        val top = list.top + index * rowH - recentScrollY
        return RectF(list.left, top, list.right, top + rowH)
    }

    /** 第 [index] 个后台应用图标矩形（行顶部对齐）。 */
    private fun recentIconRect(panelRect: RectF, index: Int): RectF {
        val chip = recentChipRect(panelRect, index)
        val size = recentIconSize()
        val cx = chip.centerX()
        return RectF(cx - size / 2f, chip.top, cx + size / 2f, chip.top + size)
    }

    /** 第 [index] 个后台应用图标正下方的红色胶囊关闭按钮。 */
    private fun recentCloseRect(panelRect: RectF, index: Int): RectF {
        val icon = recentIconRect(panelRect, index)
        val w = icon.width() * CLOSE_WIDTH_RATIO
        val h = (icon.width() * CLOSE_HEIGHT_RATIO).coerceAtLeast(host.dp(6f))
        val cx = icon.centerX()
        val top = icon.bottom + icon.width() * CLOSE_GAP_RATIO
        return RectF(cx - w / 2f, top, cx + w / 2f, top + h)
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
        if (recentAppsEnabled()) drawPageDots(canvas, rect)
        if (currentPage == 1) {
            drawRecentApps(canvas, rect)
            drawRecentContextMenu(canvas)
            return
        }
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

    /** 底部横向两圆点页码指示：尺寸/间距/配色/垂直位置与快速启动器一致（内容底部与面板底部中点）。 */
    private fun drawPageDots(canvas: Canvas, panelRect: RectF) {
        val dotRadius = host.dp(2.5f)
        val dotGap = host.dp(6f)
        val cx = barRect(panelRect, 0).centerX()
        val contentBottom = panelRect.bottom - pageDotsHeight() - innerPadding()
        val cy = (contentBottom + panelRect.bottom) / 2f
        val isDark = OverlayPanelTheme.isDarkTheme(appContext)
        val activeColor = if (isDark) 0xE6FFFFFF.toInt() else 0xDC1C1C1E.toInt()
        val inactiveColor = if (isDark) 0x5AFFFFFF.toInt() else 0x501C1C1E.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (page in 0..1) {
            val x = cx + (page - 0.5f) * (dotRadius * 2f + dotGap)
            paint.color = if (page == currentPage) activeColor else inactiveColor
            canvas.drawCircle(x, cy, dotRadius, paint)
        }
    }

    /** 第二页后台应用：单列图标 + 下方红色胶囊关闭按钮 + 底部渐隐。 */
    private fun drawRecentApps(canvas: Canvas, panelRect: RectF) {
        val list = recentListRect(panelRect)
        val maxScroll = maxRecentScroll(panelRect)
        recentScrollY = recentScrollY.coerceIn(0f, maxScroll)
        if (recentApps.isEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x99FFFFFF.toInt()
                textSize = host.sp(11f)
                textAlign = Paint.Align.CENTER
            }
            val msg = if (TaskManagerUtil.hasPermission()) {
                appContext.getString(R.string.quick_launcher_bar_recent_apps_empty)
            } else {
                appContext.getString(R.string.quick_launcher_bar_recent_apps_no_permission)
            }
            canvas.drawText(msg, list.centerX(), list.centerY() + paint.textSize / 3f, paint)
            return
        }
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val settings = host.settings()
        val iconShape = settings.quickLauncherDisplay.panelIconShape.resolve(settings.globalIconShape)
        val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = closeRed
            style = Paint.Style.FILL
        }
        val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = closeCross
            style = Paint.Style.STROKE
            strokeWidth = max(1.4f, host.dp(1.4f))
            strokeCap = Paint.Cap.ROUND
        }
        val save = canvas.save()
        canvas.clipRect(list)
        recentApps.forEachIndexed { index, chip ->
            val iconRect = recentIconRect(panelRect, index)
            if (iconRect.bottom < list.top || iconRect.top > list.bottom) return@forEachIndexed
            val bitmap = recentAppIcon(chip, iconRect.width().roundToInt().coerceAtLeast(1))
            if (bitmap != null) IconMaskDraw.draw(canvas, bitmap, iconRect, iconShape, iconPaint)
            val close = recentCloseRect(panelRect, index)
            val radius = close.height() / 2f
            canvas.drawRoundRect(close, radius, radius, closePaint)
            val r = close.height() * 0.22f
            canvas.drawLine(close.centerX() - r, close.centerY() - r, close.centerX() + r, close.centerY() + r, crossPaint)
            canvas.drawLine(close.centerX() + r, close.centerY() - r, close.centerX() - r, close.centerY() + r, crossPaint)
        }
        canvas.restoreToCount(save)
    }

    /**
     * 后台应用图标：走快速启动器同一条图标解析链（含全局图标覆盖与全局图标形状），
     * 缓存未命中时提交后台解析，绘制路径不阻塞。
     */
    private fun recentAppIcon(chip: RecentAppChip, sizePx: Int): Bitmap? {
        val settings = host.settings()
        val shape = settings.quickLauncherDisplay.panelIconShape.resolve(settings.globalIconShape)
        val action = GestureAction.LaunchApp(
            packageName = chip.packageName,
            cloneUserId = chip.userId.coerceAtLeast(0),
        )
        val item = QuickLauncherItem(
            type = QuickLauncherItemType.ACTION,
            payload = QuickLauncherItemCodec.encodeActionPayload(action),
            label = chip.app.label,
        )
        val key = buildString {
            append("recent-bar\u0000").append(chip.packageName).append('\u0000').append(chip.userId)
            append('\u0000').append(sizePx).append('\u0000').append(shape.name)
            append('\u0000').append(com.slideindex.app.ui.IconThemeRevision.value)
            append('\u0000').append(com.slideindex.app.ui.GlobalIconStore.revision)
            append('\u0000').append(com.slideindex.app.ui.IconPlateModeState.plateCacheStamp)
        }
        OverlayIconLoader.peek(key)?.let { return it }
        val appsByPackage = host.apps().associateBy { it.packageName }
        val shortcuts = settings.activityShortcuts
        val commands = settings.shellCommands
        OverlayIconLoader.request(
            key = key,
            urgent = true,
            load = {
                QuickLauncherIconResolver.iconBitmap(
                    item = item,
                    appsByPackage = appsByPackage,
                    size = sizePx,
                    context = appContext,
                    activityShortcuts = shortcuts,
                    shellCommands = commands,
                    fvShape = shape,
                )
            },
            onReady = { host.invalidate() },
        )
        return null
    }

    // ---------------- 后台应用长按菜单（复用任务切换器菜单项与布局） ----------------

    private fun cancelRecentLongPress() {
        recentLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
        recentLongPressRunnable = null
    }

    private fun dismissRecentContextMenu() {
        cancelRecentLongPress()
        recentContextMenu = null
        recentMenuHighlight = -1
        recentMenuAwaitingRelease = false
        recentMenuTapActive = false
        host.invalidate()
    }

    private fun scheduleRecentLongPress(index: Int, touchX: Float, localY: Float) {
        cancelRecentLongPress()
        val runnable = Runnable {
            recentLongPressRunnable = null
            showRecentContextMenu(index, touchX, localY)
        }
        recentLongPressRunnable = runnable
        mainHandler.postDelayed(runnable, RECENT_LONG_PRESS_MS)
    }

    private fun showRecentContextMenu(index: Int, touchX: Float, localY: Float) {
        val chip = recentApps.getOrNull(index) ?: return
        val barRect = rect(lastQuickLauncherPanelRect)
        if (barRect.isEmpty) return
        host.hapticConfirmLaunch()
        // 布局工厂无条件把菜单宽度截断到 panelRect.width() - 16dp；条面板只有 25–41dp 宽，
        // 传全屏矩形作为 panelRect 才能保住菜单文字宽度（inlineInPanel=false 时位置仍按 anchor 计算）。
        val fullRect = RectF(0f, 0f, host.viewWidth().toFloat(), host.viewHeight().toFloat())
        recentContextMenu = TaskSwitcherContextMenuLayoutFactory.build(
            side = host.side(),
            panelRect = fullRect,
            listRect = recentListRect(barRect),
            rowIndex = index,
            packageName = chip.packageName,
            items = TaskSwitcherMenuActions.buildMenuItems(appContext),
            viewWidth = host.viewWidth(),
            viewHeight = host.viewHeight(),
            density = host.density(),
            anchorX = touchX,
            anchorY = localY,
            inlineInPanel = false,
        )
        recentMenuHighlight = -1
        recentMenuAwaitingRelease = true
        recentMenuTapActive = false
        host.invalidate()
    }

    private fun updateRecentMenuHighlight(touchX: Float, localY: Float): Boolean {
        val menu = recentContextMenu ?: return false
        val idx = menu.itemRects.indexOfFirst { it.contains(touchX, localY) }
        if (idx != recentMenuHighlight) {
            recentMenuHighlight = idx
            if (idx >= 0) host.hapticTick()
            host.invalidate()
        }
        return true
    }

    private fun executeRecentMenuSelection(touchX: Float, localY: Float): Boolean {
        val menu = recentContextMenu ?: return false
        val idx = menu.itemRects.indexOfFirst { it.contains(touchX, localY) }
        dismissRecentContextMenu()
        if (idx < 0) return true
        val item = menu.items[idx]
        TaskSwitcherMenuActions.execute(
            context = host.context,
            item = item,
            packageName = menu.packageName,
            settings = host.settings(),
            onSessionEnd = if (item.type == TaskSwitcherMenuItemType.FREE_WINDOW) {
                { host.gestureSession().endSession() }
            } else {
                null
            },
        )
        if (item.type == TaskSwitcherMenuItemType.APP_INFO) {
            host.post { host.gestureSession().endSession() }
        }
        return true
    }

    private fun drawRecentContextMenu(canvas: Canvas) {
        val menu = recentContextMenu ?: return
        val theme = OverlayPanelTheme.colors(appContext)
        val isDark = OverlayPanelTheme.isDarkTheme(appContext)
        val corner = host.dp(10f)
        // 不透明实色底，避免菜单文字与下方应用图标叠在一起看不清。
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) 0xFF242428.toInt() else 0xFFF5F5F7.toInt()
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.divider
            style = Paint.Style.STROKE
            strokeWidth = host.dp(0.5f)
        }
        val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.rowHighlight }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.textPrimary
            textSize = host.sp(14f)
        }
        canvas.drawRoundRect(menu.menuRect, corner, corner, cardPaint)
        canvas.drawRoundRect(menu.menuRect, corner, corner, borderPaint)
        menu.items.forEachIndexed { index, item ->
            val r = menu.itemRects[index]
            if (index == recentMenuHighlight) canvas.drawRect(r, highlightPaint)
            val baseline = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(item.label, r.left + host.dp(16f), baseline, textPaint)
        }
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
        // 长按菜单画在条面板矩形之外，必须在 rect.contains 之前接管菜单区域的触摸：
        // 长按弹出后松手不消失，再点菜单项才执行；点菜单外或会话结束才关闭。
        val openMenu = recentContextMenu
        if (openMenu != null) {
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    if (openMenu.menuRect.contains(touchX, localY)) {
                        recentMenuTapActive = true
                        recentMenuHighlight = openMenu.itemRects.indexOfFirst {
                            it.contains(touchX, localY)
                        }
                        host.invalidate()
                        return true
                    }
                    dismissRecentContextMenu()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (recentMenuTapActive || recentMenuAwaitingRelease) {
                        return updateRecentMenuHighlight(touchX, localY)
                    }
                    dismissRecentContextMenu()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (recentMenuAwaitingRelease) {
                        recentMenuAwaitingRelease = false
                        if (action == MotionEvent.ACTION_UP && recentMenuHighlight >= 0) {
                            executeRecentMenuSelection(touchX, localY)
                        } else {
                            recentMenuHighlight = -1
                            host.invalidate()
                        }
                        resetTouch()
                        return true
                    }
                    if (recentMenuTapActive) {
                        recentMenuTapActive = false
                        resetTouch()
                        if (action == MotionEvent.ACTION_UP) {
                            executeRecentMenuSelection(touchX, localY)
                        }
                        return true
                    }
                    dismissRecentContextMenu()
                    resetTouch()
                    return true
                }
            }
        }
        val rect = rect(panelRect)
        if (action == MotionEvent.ACTION_DOWN) {
            resetTouch()
            if (rect.isEmpty || !rect.contains(touchX, localY)) return false
            touchActive = true
            if (recentAppsEnabled() && pageDotsRect(rect).contains(touchX, localY)) {
                pageDotTapActive = true
                pageDotTapStartY = localY
                return true
            }
            if (currentPage == 1) {
                lastQuickLauncherPanelRect = panelRect
                recentListMoved = false
                recentListStartY = localY
                recentListStartScroll = recentScrollY
                val index = recentApps.indices.firstOrNull {
                    recentChipRect(rect, it).contains(touchX, localY)
                } ?: -1
                recentListTapIndex = index
                // 图标长按弹任务切换器菜单；胶囊关闭按钮不启动长按。
                if (index >= 0 && recentIconRect(rect, index).contains(touchX, localY)) {
                    scheduleRecentLongPress(index, touchX, localY)
                }
                return true
            }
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
            if (pageDotTapActive) {
                pageDotTapActive = false
                resetTouch()
                if (action == MotionEvent.ACTION_UP &&
                    kotlin.math.abs(localY - pageDotTapStartY) < host.dp(LIST_DRAG_SLOP_DP)
                ) {
                    currentPage = if (currentPage == 0) 1 else 0
                    resetActivation()
                    resetTapHistory()
                    if (currentPage == 1) refreshRecentApps()
                    host.invalidate()
                }
                return true
            }
            if (currentPage == 1) {
                cancelRecentLongPress()
                val moved = recentListMoved
                val tapIndex = recentListTapIndex
                resetTouch()
                if (action == MotionEvent.ACTION_UP && !moved && tapIndex >= 0) {
                    handleRecentTap(rect, touchX, localY)
                }
                host.invalidate()
                return true
            }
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
        if (pageDotTapActive) return true
        if (currentPage == 1) {
            val delta = localY - recentListStartY
            if (kotlin.math.abs(delta) >= host.dp(LIST_DRAG_SLOP_DP)) {
                recentListMoved = true
                cancelRecentLongPress()
            }
            if (recentListMoved) {
                recentScrollY = (recentListStartScroll - delta).coerceIn(0f, maxRecentScroll(rect))
                host.invalidate()
            }
            return true
        }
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
        recentListMoved = false
        recentListTapIndex = -1
        pageDotTapActive = false
        cancelRecentLongPress()
    }

    /** 第二页轻点：红叉移除最近任务卡片并 force-stop，图标切到该应用。 */
    private fun handleRecentTap(rect: RectF, touchX: Float, localY: Float) {
        val index = recentApps.indices.firstOrNull {
            recentChipRect(rect, it).contains(touchX, localY)
        } ?: return
        val chip = recentApps[index]
        if (recentCloseRect(rect, index).contains(touchX, localY)) {
            recentApps.removeAt(index)
            host.hapticTick()
            Thread {
                TaskManagerUtil.forceStopPackage(chip.packageName)
                if (TaskManagerUtil.hasPermission()) {
                    val removed = if (chip.taskId > 0) {
                        TaskManagerUtil.removeTaskById(chip.taskId)
                    } else {
                        TaskManagerUtil.removeTaskByPackage(chip.packageName)
                    }
                    if (!removed && chip.taskId > 0) {
                        TaskManagerUtil.removeTaskByPackage(chip.packageName)
                    }
                }
            }.start()
            mainHandler.postDelayed({ refreshRecentApps() }, 350L)
            host.invalidate()
            return
        }
        host.hapticConfirmLaunch()
        host.actionExecutor().switchToRecentTask(
            taskId = chip.taskId,
            rawIdentifier = chip.rawIdentifier,
            topComponent = chip.topComponent,
            packageName = chip.packageName,
            settings = host.settings(),
        )
        host.post { host.gestureSession().endSession() }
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
