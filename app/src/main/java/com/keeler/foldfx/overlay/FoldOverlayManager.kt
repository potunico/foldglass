package com.keeler.foldfx.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.WindowManager
import com.keeler.foldfx.overlay.effects.EffectCatalog
import com.keeler.foldfx.overlay.effects.FoldEffect
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.exp

/**
 * 管理每一块点亮屏幕上的透明覆盖层（TYPE_APPLICATION_OVERLAY）。
 *
 * 关键修复（X Fold3 外屏无动画）：
 * 旧版所有屏幕共用一个「中间角度峰值」进度——外屏在展开到约 30° 就熄灭，
 * 那时进度还接近 0，覆盖层根本来不及附上，所以小屏完全看不到效果。
 * 现在按屏幕宽高比识别内屏/外屏，各自维护 target/rendered 进度与缓动：
 *  - 外屏(cover)：角度 8°起、20°达峰值、50°前保持、70°后回落，赶在外屏熄灭前画满；
 *  - 内屏(main) ：保持中间态峰值（0°/180° 归零，约 95° 最强）。
 *
 * 模糊由系统合成器完成（setBlurBehindRadius）；不支持跨窗口模糊的设备降级为
 * 效果自身的压暗/高光。渲染经 Choreographer 逐帧缓动，60/90/120Hz 自适应，
 * 静止后自动停车不耗电。
 */
class FoldOverlayManager(private val appContext: Context) {

    private val displayManager =
        appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()

    private data class AttachedOverlay(
        val windowManager: WindowManager,
        val view: FoldEffectView,
        val params: WindowManager.LayoutParams,
        val isCover: Boolean,
        var lastRadius: Int = -1,
        var target: Float = 0f,
        var rendered: Float = 0f,
        var lastFrameNanos: Long = 0L,
    )

    /** displayId -> overlay */
    private val overlays = mutableMapOf<Int, AttachedOverlay>()

    /** 最近一次铰链角度（原始度数），新屏幕接入时立刻据此算进度。 */
    private var hingeAngle: Float? = null

    var activeEffect: FoldEffect = EffectCatalog.all.first()
        private set
    var intensity: Float = 1f
        set(value) {
            if (value == field) return
            field = value
            overlays.values.forEach { it.view.invalidate() }
        }

    /** 满进度时的模糊半径（px），随密度缩放，系统可能 clamp。 */
    val maxBlurRadiusPx: Int =
        (BLUR_RADIUS_DP * appContext.resources.displayMetrics.density).toInt()

    private var blurSupported: Boolean = true
    private var frameCallbackScheduled = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            mainHandler.postDelayed({
                displayManager.getDisplay(displayId)?.let { maybeAttach(it) }
            }, DISPLAY_SETTLE_DELAY_MS)
        }

        override fun onDisplayRemoved(displayId: Int) = detach(displayId)

        override fun onDisplayChanged(displayId: Int) {
            val display = displayManager.getDisplay(displayId) ?: return
            if (display.state == Display.STATE_ON) {
                if (targetFor(display) > ATTACH_THRESHOLD) maybeAttach(display)
            } else {
                detach(displayId)
            }
        }
    }

    private val blurListener = Consumer<Boolean> { enabled -> blurSupported = enabled }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameCallbackScheduled = false

            for ((id, overlay) in overlays) {
                val dt = if (overlay.lastFrameNanos == 0L) {
                    1f / 60f
                } else {
                    ((frameTimeNanos - overlay.lastFrameNanos) / 1e9f).coerceIn(0f, 0.1f)
                }
                overlay.lastFrameNanos = frameTimeNanos

                val alpha = 1f - exp(-dt / EASE_TAU_SEC)
                overlay.rendered += (overlay.target - overlay.rendered) * alpha
                if (abs(overlay.target - overlay.rendered) < SETTLE_EPSILON) {
                    overlay.rendered = overlay.target
                }

                overlay.view.progress = overlay.rendered
                val radius = if (blurSupported) {
                    (overlay.rendered * maxBlurRadiusPx * intensity).toInt()
                } else 0
                val quantized = quantizeRadius(radius)
                if (overlay.lastRadius != quantized) {
                    overlay.lastRadius = quantized
                    overlay.params.setBlurBehindRadius(quantized)
                    val ok = runCatching {
                        overlay.windowManager.updateViewLayout(overlay.view, overlay.params)
                    }.isSuccess
                    if (!ok) {
                        detach(id)
                        continue
                    }
                }

                if (overlay.target <= DETACH_THRESHOLD && overlay.rendered <= DETACH_THRESHOLD) {
                    detach(id)
                }
            }

            if (overlays.isNotEmpty()) scheduleFrame()
        }
    }

    fun start() {
        hingeAngle = null
        displayManager.registerDisplayListener(displayListener, mainHandler)
        windowManager().addCrossWindowBlurEnabledListener(blurListener)
    }

    fun stop() {
        choreographer.removeFrameCallback(frameCallback)
        frameCallbackScheduled = false
        mainHandler.removeCallbacksAndMessages(null)
        displayManager.unregisterDisplayListener(displayListener)
        runCatching { windowManager().removeCrossWindowBlurEnabledListener(blurListener) }
        for (id in overlays.keys.toList()) detach(id)
    }

    fun setEffectId(id: String) {
        EffectCatalog.all.firstOrNull { it.id == id }?.let {
            if (it == activeEffect) return
            activeEffect = it
            overlays.values.forEach { o -> o.view.effect = it; o.view.invalidate() }
        }
    }

    /**
     * 接收原始铰链角度，按屏幕类型分别换算进度。
     * 外屏用「早峰值」曲线接住展开瞬间；内屏用「中间态峰值」曲线。
     */
    fun setHingeAngle(angle: Float?) {
        hingeAngle = angle
        for (display in displayManager.displays) {
            if (display.state != Display.STATE_ON) continue
            val target = targetFor(display)
            val existing = overlays[display.displayId]
            if (existing != null) {
                existing.target = if (target > ATTACH_THRESHOLD) target else 0f
            } else if (target > ATTACH_THRESHOLD) {
                maybeAttach(display)
            }
        }
        scheduleFrame()
    }

    /** 兼容旧调用：外部若直接给进度，只作用于内屏。 */
    fun setTargetProgress(progress: Float) {
        for (overlay in overlays.values) {
            if (!overlay.isCover) {
                overlay.target = if (progress > ATTACH_THRESHOLD) progress else 0f
            }
        }
        scheduleFrame()
    }

    private fun scheduleFrame() {
        if (!frameCallbackScheduled) {
            frameCallbackScheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun quantizeRadius(raw: Int) = raw - (raw % BLUR_QUANTUM_PX)

    private fun windowManager(): WindowManager =
        appContext.getSystemService(WindowManager::class.java)

    /**
     * 判断外屏：用屏幕最短边的 dp 宽度。X Fold3 外屏宽约 412dp，内屏约 700dp+。
     * 比宽高比可靠——外屏竖持时宽高比 <1，横持时 >1.8，会误判。
     */
    private fun isCoverScreen(display: Display): Boolean {
        val metrics = android.util.DisplayMetrics()
        display.getRealMetrics(metrics)
        val shortestDp = minOf(metrics.widthPixels, metrics.heightPixels) / metrics.density
        return shortestDp < COVER_SHORT_EDGE_DP
    }

    private fun targetFor(display: Display): Float =
        progressFor(hingeAngle, isCoverScreen(display))

    /**
     * 角度 -> 进度。
     * 外屏早峰值：8°起、20°满、50°保持、70°归零——外屏通常在这个区间熄灭，
     * 正好赶在熄灭前把毛玻璃画满，解决「小屏展开时没有动画」。
     * 内屏中间态：两端死区 4°，95° 峰值。
     */
    private fun progressFor(angle: Float?, isCover: Boolean): Float {
        if (angle == null) return 0f
        val a = angle.coerceIn(0f, 180f)
        val raw = if (isCover) {
            val rise = ((a - COVER_START_DEG) / (COVER_PEAK_DEG - COVER_START_DEG))
                .coerceIn(0f, 1f)
            val fall = ((COVER_END_DEG - a) / (COVER_END_DEG - COVER_HOLD_DEG))
                .coerceIn(0f, 1f)
            minOf(rise, fall)
        } else {
            val opening = ((a - EDGE_DEG) / (PEAK_DEG - EDGE_DEG)).coerceIn(0f, 1f)
            val closing = ((180f - EDGE_DEG - a) / (180f - EDGE_DEG - PEAK_DEG))
                .coerceIn(0f, 1f)
            minOf(opening, closing)
        }
        return raw * raw * (3f - 2f * raw) // smoothstep
    }

    private fun maybeAttach(display: Display) {
        if (display.state != Display.STATE_ON) return
        val id = display.displayId
        if (overlays.containsKey(id)) return
        val target = targetFor(display)
        if (target <= ATTACH_THRESHOLD) return
        try {
            val displayContext = appContext.createDisplayContext(display)
            val wm = displayContext.getSystemService(WindowManager::class.java)
            val isCover = isCoverScreen(display)
            val view = FoldEffectView(displayContext).apply {
                effect = activeEffect
                intensity = this@FoldOverlayManager.intensity
                this.isCover = isCover
                progress = target
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            val initialRadius = if (blurSupported) {
                quantizeRadius((target * maxBlurRadiusPx * intensity).toInt())
            } else 0
            if (blurSupported) params.setBlurBehindRadius(initialRadius)
            wm.addView(view, params)
            overlays[id] = AttachedOverlay(
                wm, view, params, isCover, initialRadius, target, target, 0L,
            )
            scheduleFrame()
        } catch (t: Throwable) {
            Log.w(TAG, "Could not attach overlay to display $id", t)
        }
    }

    private fun detach(displayId: Int) {
        val overlay = overlays.remove(displayId) ?: return
        runCatching { overlay.windowManager.removeView(overlay.view) }
    }

    companion object {
        private const val TAG = "FoldOverlayManager"
        private const val ATTACH_THRESHOLD = 0.03f
        private const val DETACH_THRESHOLD = 0.012f
        private const val BLUR_QUANTUM_PX = 6
        private const val BLUR_RADIUS_DP = 56
        private const val EASE_TAU_SEC = 0.08f
        private const val SETTLE_EPSILON = 0.001f
        private const val DISPLAY_SETTLE_DELAY_MS = 120L

        private const val COVER_SHORT_EDGE_DP = 500f
        // 外屏窗口可能极短（翻开即熄），起效角度压到 2°，5° 就冲到峰值，
        // 保证只要铰链一开始转动，外屏立刻附上毛玻璃覆盖层。
        private const val COVER_START_DEG = 2f
        private const val COVER_PEAK_DEG = 5f
        private const val COVER_HOLD_DEG = 60f
        private const val COVER_END_DEG = 85f

        private const val EDGE_DEG = 4f
        private const val PEAK_DEG = 95f
    }
}
