package com.keeler.foldfx.ui

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.keeler.foldfx.overlay.effects.EffectCatalog
import com.keeler.foldfx.overlay.effects.FoldEffect
import com.keeler.foldfx.prefs.Prefs
import com.keeler.foldfx.service.FoldEffectService
import com.keeler.foldfx.service.hingeSensor

class MainActivity : ComponentActivity() {

    /** 每次 onResume 递增，让权限/设置状态重新读取。 */
    private var resumeTick by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                key(resumeTick) {
                    FoldFxSettingsScreen(EffectCatalog.all)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }
}

/**
 * 实时铰链角度；无传感器设备返回 null。
 * null 同时表示「传感器不可用」——不需要额外的包装类型。
 */
@Composable
private fun rememberHingeAngle(): MutableState<Float?>? {
    val context = LocalContext.current
    val angle = remember { mutableStateOf<Float?>(null) }
    val hasSensor = remember {
        context.getSystemService(SensorManager::class.java).hingeSensor() != null
    }
    DisposableEffect(hasSensor) {
        if (!hasSensor) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm.hingeSensor() ?: return@DisposableEffect onDispose {}
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                angle.value = e.values[0]
            }
            override fun onAccuracyChanged(s: Sensor, a: Int) = Unit
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
    return angle.takeIf { hasSensor }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FoldFxSettingsScreen(effects: List<FoldEffect>) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val hingeAngle = rememberHingeAngle()

    var enabled by remember { mutableStateOf(prefs.enabled) }
    var effectId by remember { mutableStateOf(prefs.effectId) }
    var intensity by remember { mutableFloatStateOf(prefs.intensity) }

    // 手动调试状态
    var manualMode by remember { mutableStateOf(FoldEffectService.isManualMode) }
    var manualAngle by remember {
        mutableFloatStateOf(FoldEffectService.manualAngle.value ?: 90f)
    }

    val hasOverlayPermission = Settings.canDrawOverlays(context)
    val batteryExempt = remember {
        val pm = context.getSystemService(PowerManager::class.java)
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("折叠毛玻璃 · X Fold3") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 传感器状态
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("铰链传感器", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    if (hingeAngle != null) {
                        val angle = hingeAngle.value
                        Text(
                            if (angle == null) "已检测到传感器，等待首次读数…"
                            else "当前角度：${angle.toInt()}°（0° = 合盖，180° = 展平）",
                        )
                    } else {
                        Text("本机未检测到铰链角度传感器。可用下方「手动调试」预览效果。")
                    }
                }
            }

            // 总开关
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("折叠特效", style = MaterialTheme.typography.titleMedium)
                        Text("开合屏幕时显示毛玻璃过渡效果")
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { on ->
                            if (on && !Settings.canDrawOverlays(context)) {
                                context.openOverlaySettings()
                                return@Switch
                            }
                            enabled = on
                            prefs.enabled = on
                            if (on) FoldEffectService.start(context)
                            else FoldEffectService.stop(context)
                        },
                    )
                }
            }

            // 手动调试卡片
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("手动调试", style = MaterialTheme.typography.titleMedium)
                            Text("不折手机也能预览效果")
                        }
                        Switch(
                            checked = manualMode,
                            onCheckedChange = { on ->
                                if (on && !Settings.canDrawOverlays(context)) {
                                    context.openOverlaySettings()
                                    return@Switch
                                }
                                manualMode = on
                                if (on) {
                                    FoldEffectService.setManualAngle(context, manualAngle)
                                } else {
                                    FoldEffectService.clearManualAngle(context)
                                }
                            },
                        )
                    }
                    if (manualMode) {
                        Spacer(Modifier.height(12.dp))
                        Text("模拟铰链角度：${manualAngle.toInt()}°")
                        Slider(
                            value = manualAngle,
                            onValueChange = {
                                manualAngle = it
                                FoldEffectService.setManualAngle(context, it)
                            },
                            valueRange = 0f..180f,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(0f, 45f, 90f, 135f, 180f).forEach { preset ->
                                OutlinedButton(
                                    onClick = {
                                        manualAngle = preset
                                        FoldEffectService.setManualAngle(context, preset)
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("${preset.toInt()}°")
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "提示：效果在中间角度（约 90°~135°）最强，完全合盖或展平后自动消失。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                // 切到桌面观察覆盖层；回到本应用即可继续调试。
                                (context as? ComponentActivity)?.moveTaskToBack(true)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("切到桌面查看效果")
                        }
                    }
                }
            }

            // 效果选择
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("视觉效果", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    effects.forEach { effect ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = effectId == effect.id,
                                    role = Role.RadioButton,
                                    onClick = {
                                        effectId = effect.id
                                        prefs.effectId = effect.id
                                        if (enabled) FoldEffectService.refresh(context)
                                    },
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = effectId == effect.id, onClick = null)
                            Text(effect.displayName, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }

            // 强度
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("效果强度", style = MaterialTheme.typography.titleMedium)
                    Slider(
                        value = intensity,
                        onValueChange = {
                            intensity = it
                            prefs.intensity = it
                        },
                        onValueChangeFinished = {
                            if (enabled) FoldEffectService.refresh(context)
                        },
                        valueRange = 0.5f..1.5f,
                    )
                }
            }

            // 权限
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("权限", style = MaterialTheme.typography.titleMedium)
                    PermissionRow(
                        label = "显示在其他应用上层",
                        granted = hasOverlayPermission,
                        onGrant = { context.openOverlaySettings() },
                    )
                    PermissionRow(
                        label = "忽略电池优化",
                        granted = batteryExempt,
                        onGrant = { context.requestBatteryExemption() },
                    )
                    Text(
                        "折叠毛玻璃会保持一个轻量的前台服务，以便在铰链转动的瞬间立即响应。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Text(
                "实验性演示：内外屏的切换时机由系统决定，本应用无法替换系统动画，只能在其之上叠加效果。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onGrant: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        if (granted) {
            Text("已授予", color = MaterialTheme.colorScheme.primary)
        } else {
            OutlinedButton(onClick = onGrant) { Text("去授权") }
        }
    }
}

private fun Context.openOverlaySettings() {
    startActivity(
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

private fun Context.requestBatteryExemption() {
    startActivity(
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
