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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keeler.foldfx.overlay.effects.EffectCatalog
import com.keeler.foldfx.overlay.effects.FoldEffect
import com.keeler.foldfx.prefs.Prefs
import com.keeler.foldfx.service.FoldEffectService
import com.keeler.foldfx.service.hingeSensor

/** iOS 风格配色 */
private val IosBlue = Color(0xFF007AFF)
private val IosGreen = Color(0xFF34C759)
private val IosBg = Color(0xFFF2F2F7)
private val IosCard = Color(0xFFFFFFFF)
private val IosText = Color(0xFF1C1C1E)
private val IosSecondary = Color(0xFF8E8E93)
private val IosSeparator = Color(0x1A000000)

class MainActivity : ComponentActivity() {

    private var resumeTick by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.lightColorScheme(primary = IosBlue)) {
                Box(Modifier.fillMaxSize().background(IosBg)) {
                    key(resumeTick) {
                        FoldFxSettingsScreen(EffectCatalog.all)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }
}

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

@Composable
private fun FoldFxSettingsScreen(effects: List<FoldEffect>) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val hingeAngle = rememberHingeAngle()

    var enabled by remember { mutableStateOf(prefs.enabled) }
    var effectId by remember { mutableStateOf(prefs.effectId) }
    var intensity by remember { mutableFloatStateOf(prefs.intensity) }

    var manualMode by remember { mutableStateOf(FoldEffectService.isManualMode) }
    var manualAngle by remember {
        mutableFloatStateOf(FoldEffectService.manualAngle.value ?: 90f)
    }

    val hasOverlayPermission = Settings.canDrawOverlays(context)
    val batteryExempt = remember {
        val pm = context.getSystemService(PowerManager::class.java)
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 28.dp, bottom = 32.dp),
    ) {
        // 大标题（iOS Large Title 风格）
        Text(
            text = "折叠毛玻璃",
            color = IosText,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.8).sp,
        )
        Text(
            text = "vivo X Fold3 · 开合过渡特效",
            color = IosSecondary,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 2.dp),
        )

        Spacer(Modifier.height(22.dp))

        // 分组一：状态
        GroupTitle("状态")
        GroupCard {
            StatusRow(
                title = "铰链传感器",
                value = when {
                    hingeAngle == null -> "未检测到"
                    hingeAngle.value == null -> "等待读数…"
                    else -> "${hingeAngle.value!!.toInt()}° · ${if (hingeAngle.value!! < 90f) "合盖中" else "展开中"}"
                },
                icon = "◎",
                iconColor = Color(0xFF5AC8FA),
                showChevron = false,
            )
            DividerRow()
            ToggleRow(
                title = "折叠特效",
                subtitle = "开合屏幕时显示毛玻璃过渡",
                checked = enabled,
                icon = "✦",
                iconColor = IosBlue,
                onCheckedChange = { on ->
                    if (on && !Settings.canDrawOverlays(context)) {
                        context.openOverlaySettings()
                        return@ToggleRow
                    }
                    enabled = on
                    prefs.enabled = on
                    if (on) FoldEffectService.start(context) else FoldEffectService.stop(context)
                },
            )
        }

        Spacer(Modifier.height(22.dp))

        // 分组二：手动调试
        GroupTitle("手动调试")
        GroupCard {
            ToggleRow(
                title = "模拟开合",
                subtitle = "不折手机也能预览效果",
                checked = manualMode,
                icon = "◇",
                iconColor = Color(0xFFAF52DE),
                onCheckedChange = { on ->
                    if (on && !Settings.canDrawOverlays(context)) {
                        context.openOverlaySettings()
                        return@ToggleRow
                    }
                    manualMode = on
                    if (on) FoldEffectService.setManualAngle(context, manualAngle)
                    else FoldEffectService.clearManualAngle(context)
                },
            )
            if (manualMode) {
                DividerRow()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("铰链角度", color = IosText, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(
                            "${manualAngle.toInt()}°",
                            color = IosBlue,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = manualAngle,
                        onValueChange = {
                            manualAngle = it
                            FoldEffectService.setManualAngle(context, it)
                        },
                        valueRange = 0f..180f,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0f, 45f, 90f, 135f, 180f).forEach { preset ->
                            OutlinedButton(
                                onClick = {
                                    manualAngle = preset
                                    FoldEffectService.setManualAngle(context, preset)
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = IosBlue),
                            ) {
                                Text("${preset.toInt()}°", fontSize = 13.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "小提示：外屏效果在 5°~60° 最明显；内屏在 90°~135° 最强。",
                        color = IosSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { (context as? ComponentActivity)?.moveTaskToBack(true) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = IosBlue),
                    ) {
                        Text("切到桌面查看效果", fontSize = 15.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        // 分组三：视觉效果
        GroupTitle("视觉效果")
        GroupCard {
            effects.forEachIndexed { index, effect ->
                if (index > 0) DividerRow()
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
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = effectId == effect.id,
                        onClick = null,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(effect.displayName, color = IosText, fontSize = 15.sp)
                }
            }
        }
        GroupFooter("毛玻璃质感由系统合成器模糊叠加高光实现；不支持跨窗口模糊的设备会自动降级。")

        Spacer(Modifier.height(22.dp))

        // 分组四：效果强度
        GroupTitle("效果强度")
        GroupCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("强度", color = IosText, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(
                        "${(intensity * 100).toInt()}%",
                        color = IosBlue,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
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

        Spacer(Modifier.height(22.dp))

        // 分组五：权限
        GroupTitle("权限")
        GroupCard {
            PermissionRow(
                label = "显示在其他应用上层",
                granted = hasOverlayPermission,
                onGrant = { context.openOverlaySettings() },
            )
            DividerRow()
            PermissionRow(
                label = "忽略电池优化",
                granted = batteryExempt,
                onGrant = { context.requestBatteryExemption() },
            )
        }
        GroupFooter("需要这两项权限，毛玻璃覆盖层才能在开合屏幕的瞬间立即显示。")

        Spacer(Modifier.height(26.dp))
        Text(
            text = "实验性演示：内外屏切换时机由系统决定，本应用无法替换系统动画，仅在其之上叠加效果。",
            color = IosSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

/** iOS 分组标题 */
@Composable
private fun GroupTitle(text: String) {
    Text(
        text = text.uppercase(),
        color = IosSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
    )
}

/** iOS 分组圆角卡片 */
@Composable
private fun GroupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(IosCard),
        content = content,
    )
}

/** iOS 分组脚注 */
@Composable
private fun GroupFooter(text: String) {
    Text(
        text = text,
        color = IosSecondary,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(start = 16.dp, top = 7.dp, end = 16.dp),
    )
}

@Composable
private fun DividerRow() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .padding(start = 56.dp)
            .background(IosSeparator),
    )
}

@Composable
private fun IconBadge(glyph: String, color: Color) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatusRow(
    title: String,
    value: String,
    icon: String,
    iconColor: Color,
    showChevron: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, iconColor)
        Spacer(Modifier.width(12.dp))
        Text(title, color = IosText, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(value, color = IosSecondary, fontSize = 14.sp)
        if (showChevron) {
            Spacer(Modifier.width(6.dp))
            Text("›", color = IosSecondary, fontSize = 20.sp)
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    icon: String,
    iconColor: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, iconColor)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = IosText, fontSize = 15.sp)
            Text(subtitle, color = IosSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = IosGreen,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFFE5E5EA),
            ),
        )
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onGrant: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !granted, onClick = onGrant)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(if (granted) "✓" else "!", if (granted) IosGreen else Color(0xFFFF9F0A))
        Spacer(Modifier.width(12.dp))
        Text(label, color = IosText, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(
            if (granted) "已开启" else "去开启 ›",
            color = if (granted) IosGreen else IosBlue,
            fontSize = 14.sp,
        )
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
