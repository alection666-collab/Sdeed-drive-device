package com.smartwheel.app

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private val link = Link()
    private lateinit var steering: SteeringSensor
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        steering = SteeringSensor(this)
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                   else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wm.createWifiLock(mode, "smartwheel").apply { setReferenceCounted(false) }
        steering.onAngle = { link.value = it }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { WheelScreen(link, steering) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        steering.start()
        wifiLock?.acquire()
    }

    override fun onPause() {
        super.onPause()
        steering.stop()
        wifiLock?.release()
        link.stop() // не шлём устаревшее состояние, если приложение свернули
    }
}

/** Педаль: положение пальца по вертикали задаёт силу (низ = 0, верх = 100%). */
@Composable
fun Pedal(label: String, color: Color, modifier: Modifier, onValue: (Float) -> Unit) {
    var v by remember { mutableFloatStateOf(0f) }
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1E1E1E))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val ch = event.changes.firstOrNull { it.pressed }
                        if (ch != null) {
                            val f = (1f - ch.position.y / size.height).coerceIn(0f, 1f)
                            v = f
                            onValue(f)
                            ch.consume()
                        } else if (v != 0f) {
                            v = 0f
                            onValue(0f)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(color, topLeft = Offset(0f, size.height * (1f - v)), size = Size(size.width, size.height * v))
        }
        Text(label + "\n" + (v * 100).toInt() + "%", fontSize = 18.sp)
    }
}

/** Кнопка: пока палец на ней, кнопка геймпада нажата. */
@Composable
fun GameButton(label: String, bit: Int, link: Link, modifier: Modifier) {
    var down by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(64.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (down) Color(0xFFFF5A1F) else Color(0xFF333333))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    down = true
                    link.setButton(bit, true)
                    try { tryAwaitRelease() } finally {
                        down = false
                        link.setButton(bit, false)
                    }
                })
            },
        contentAlignment = Alignment.Center
    ) { Text(label, fontSize = 13.sp) }
}

@Composable
fun WheelScreen(link: Link, steering: SteeringSensor) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("sw", 0) }

    var ip by remember { mutableStateOf(prefs.getString("ip", "192.168.1.100") ?: "") }
    var running by remember { mutableStateOf(false) }
    var sent by remember { mutableLongStateOf(0L) }
    var rtt by remember { mutableFloatStateOf(-1f) }
    var err by remember { mutableStateOf<String?>(null) }
    var angle by remember { mutableFloatStateOf(0f) }
    var hz by remember { mutableIntStateOf(0) }
    var upZ by remember { mutableFloatStateOf(0f) }
    var invert by remember { mutableStateOf(steering.invert) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(50)
            running = link.running
            sent = link.sent
            rtt = link.rttMs
            err = link.error
            angle = steering.angle
            hz = steering.hz
            upZ = steering.upZ
        }
    }

    Row(
        Modifier.fillMaxSize().padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Pedal("ТОРМОЗ", Color(0xFFD32F2F), Modifier.weight(1f).fillMaxHeight()) { link.brake = it }

        Column(
            Modifier.weight(2.6f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it; prefs.edit().putString("ip", it).apply() },
                    label = { Text("IP компьютера") },
                    singleLine = true,
                    enabled = !running,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { if (running) link.stop() else link.start(ip.trim(), 9876) }) {
                    Text(if (running) "Стоп" else "Старт")
                }
            }
            Text(
                (if (rtt >= 0) "RTT " + "%.1f".format(rtt) + " мс" else "нет ответа от ПК") +
                    "  |  пакетов $sent  |  датчик $hz Гц",
                fontSize = 13.sp
            )
            err?.let { Text("Ошибка: $it", color = Color.Red, fontSize = 13.sp) }
            if (!steering.available) Text("Нет нужного датчика", color = Color.Red, fontSize = 13.sp)
            if (abs(upZ) > 0.6f) Text("Держите телефон вертикально, экраном к себе", color = Color.Yellow, fontSize = 13.sp)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("%.1f".format(angle) + "°", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.width(130.dp))
                Canvas(Modifier.weight(1f).height(28.dp)) {
                    val w = size.width
                    val h = size.height
                    drawRect(Color(0xFF2A2A2A), size = size)
                    drawRect(Color.White, topLeft = Offset(w / 2 - 2f, 0f), size = Size(4f, h))
                    val x = w / 2 + (angle.coerceIn(-90f, 90f) / 90f) * (w / 2)
                    drawRect(Color(0xFFFF5A1F), topLeft = Offset(x - 8f, 0f), size = Size(16f, h))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { steering.calibrate() }) { Text("Центр руля") }
                Checkbox(
                    checked = invert,
                    onCheckedChange = { invert = it; steering.invert = it },
                    modifier = Modifier.padding(start = 12.dp)
                )
                Text("Инвертировать руль")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GameButton("A\nВверх", 0, link, Modifier.weight(1f))
                GameButton("X\nВниз", 2, link, Modifier.weight(1f))
                GameButton("B\nРучник", 1, link, Modifier.weight(1f))
                GameButton("Y", 3, link, Modifier.weight(1f))
                GameButton("LB\nСцепл.", 4, link, Modifier.weight(1f))
                GameButton("RB", 5, link, Modifier.weight(1f))
            }
        }

        Pedal("ГАЗ", Color(0xFF2E7D32), Modifier.weight(1f).fillMaxHeight()) { link.throttle = it }
    }
}
