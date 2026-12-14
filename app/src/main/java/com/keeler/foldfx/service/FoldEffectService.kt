package com.keeler.foldfx.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.keeler.foldfx.R
import com.keeler.foldfx.overlay.FoldOverlayManager
import com.keeler.foldfx.prefs.Prefs
import com.keeler.foldfx.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 常驻前台服务：监听铰链角度传感器，并把角度映射成开合进度驱动毛玻璃覆盖层。
 *
 * 角度映射为「中间态峰值」：0°（合盖）与 180°（展平）时进度为 0，
 * 折叠过程中间（约 100°）进度为 1 —— 这正是 iPhone Duo 那种
 * 「只有正在翻开时才起雾，摊平后恢复清晰」的观感。
 *
 * X Fold3 适配说明：
 * - 外屏在内屏点亮前会熄灭，属于系统行为，应用无法阻止；
 * - 覆盖层会挂到每一块处于点亮状态的屏幕（内屏 + 外屏），尽量接住切换瞬间；
 * - 新增手动角度覆盖，方便不反复折手机即可调试效果。
 */
class FoldEffectService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefs: Prefs
    private lateinit var hinge: HingeMonitor
    private lateinit var overlays: FoldOverlayManager
    private var started = false

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        hinge = HingeMonitor(applicationContext)
        overlays = FoldOverlayManager(applicationContext).apply {
            setEffectId(prefs.effectId)
            intensity = prefs.intensity
        }
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                prefs.enabled = false
                _manualAngle.value = null
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                // 设置变化时热更新，不重新注册传感器。
                overlays.setEffectId(prefs.effectId)
                overlays.intensity = prefs.intensity
                if (started) return START_STICKY
                // 服务尚未启动：手动调试可能先于开关触发，继续走下面的完整启动流程，
                // 避免留下一个没有传感器、没有覆盖层、没有通知的僵尸服务。
            }
        }
        if (started) return START_STICKY
        started = true

        startForeground(NOTIFICATION_ID, buildNotification())

        // 即使没有传感器也保持服务运行：手动角度覆盖仍可用于预览。
        hinge.start()
        overlays.start()
        scope.launch {
            combine(hinge.angle, _manualAngle) { sensorAngle, manualAngle ->
                manualAngle ?: sensorAngle
            }.collect { angle ->
                overlays.setTargetProgress(angleToProgress(angle))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        started = false
        hinge.stop()
        overlays.stop()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * 把铰链角度映射成 0..1 的开合进度。
     *
     * 两端各留死区：真实传感器在完全合盖/展平时会停在 0°/180° 附近几度抖动，
     * 没有死区的话覆盖层会永远淡淡地挂着。smoothstep 让两端柔和、中段线性。
     *
     * 峰值放在 100°（而非 90°），让毛玻璃在开合中段停留更久 ——
     * 外屏切到内屏的那一下（约 10°~30°）不会过早失去效果。
     */
    private fun angleToProgress(angle: Float?): Float {
        if (angle == null) return 0f
        val a = angle.coerceIn(0f, 180f)
        val opening = ((a - EDGE_DEG) / (PEAK_DEG - EDGE_DEG)).coerceIn(0f, 1f)
        val closing = ((180f - EDGE_DEG - a) / (180f - EDGE_DEG - PEAK_DEG)).coerceIn(0f, 1f)
        val raw = minOf(opening, closing)
        return raw * raw * (3f - 2f * raw)
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "折叠毛玻璃状态", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun buildNotification(): Notification {
        val settingsIntent = Intent(this, MainActivity::class.java)
        val settingsPi = PendingIntent.getActivity(
            this, 0, settingsIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pausePi = PendingIntent.getService(
            this, 1,
            Intent(this, FoldEffectService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("折叠毛玻璃运行中")
            .setContentText("开合屏幕即可看到毛玻璃过渡效果")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(settingsPi)
            .addAction(R.drawable.ic_notification, "暂停", pausePi)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_PAUSE = "com.keeler.foldfx.action.PAUSE"
        const val ACTION_REFRESH = "com.keeler.foldfx.action.REFRESH"
        private const val CHANNEL_ID = "foldfx_status"
        private const val NOTIFICATION_ID = 1001
        private const val EDGE_DEG = 4f
        private const val PEAK_DEG = 100f

        /** 手动角度覆盖：null 表示使用真实传感器；非空值（0..180）由调试滑块写入。 */
        private val _manualAngle = kotlinx.coroutines.flow.MutableStateFlow<Float?>(null)
        val manualAngle: kotlinx.coroutines.flow.StateFlow<Float?> = _manualAngle
        val isManualMode: Boolean get() = _manualAngle.value != null

        fun start(context: Context) {
            context.startForegroundService(Intent(context, FoldEffectService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FoldEffectService::class.java))
        }

        /** 手动调试：设置一个模拟铰链角度，并确保服务在运行。 */
        fun setManualAngle(context: Context, angle: Float) {
            _manualAngle.value = angle.coerceIn(0f, 180f)
            // 用前台方式启动，避免「总开关没开时手动调试服务起不来」。
            start(context)
        }

        /** 退出手动调试，恢复使用真实铰链传感器。 */
        fun clearManualAngle(context: Context) {
            _manualAngle.value = null
            refresh(context)
        }

        /** 把设置变化应用到正在运行的服务，不重新启动它。 */
        fun refresh(context: Context) {
            context.startService(
                Intent(context, FoldEffectService::class.java).setAction(ACTION_REFRESH),
            )
        }
    }
}
