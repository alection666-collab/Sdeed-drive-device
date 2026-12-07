package com.smartwheel.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private val link = Link()
    private lateinit var steering: SteeringSensor
    private lateinit var rumble: Rumble
    private var resumeTick by mutableIntStateOf(0)
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Полный экран без системных панелей
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())

        steering = SteeringSensor(this)
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                   else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wm.createWifiLock(mode, "smartwheel").apply { setReferenceCounted(false) }
        steering.onAngle = { if (!link.stickMode) link.value = it }

        rumble = Rumble(this)
        val sp = getSharedPreferences("sw", 0)
        rumble.enabled = sp.getBoolean("rumbleOn", true)
        rumble.strength = sp.getFloat("rumbleStr", 1f)
        rumble.source = { link.rumbleLevel() }
        steering.sensitivity = sp.getFloat("sens", 1f)
        link.stickMode = sp.getBoolean("stickMode", false)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0B0F)) { WheelScreen(link, steering, rumble, resumeTick) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        steering.start()
        rumble.start()
        wifiLock?.acquire()
        resumeTick++
    }

    override fun onPause() {
        super.onPause()
        steering.stop()
        rumble.stop()
        wifiLock?.release()
        link.stop() // не шлём устаревшее состояние, если приложение свернули
    }
}

@Composable
fun WheelScreen(link: Link, steering: SteeringSensor, rumble: Rumble, resumeTick: Int) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("sw", 0) }
    val adapter: BluetoothAdapter? = remember {
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    var ip by remember { mutableStateOf(prefs.getString("ip", "192.168.1.100") ?: "") }
    var transport by remember { mutableStateOf(prefs.getString("transport", "udp") ?: "udp") }
    var btAddr by remember { mutableStateOf(prefs.getString("btAddr", "") ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    var btHint by remember { mutableStateOf<String?>(null) }

    var running by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var sent by remember { mutableLongStateOf(0L) }
    var rtt by remember { mutableFloatStateOf(-1f) }
    var err by remember { mutableStateOf<String?>(null) }
    var angle by remember { mutableFloatStateOf(0f) }
    var hz by remember { mutableIntStateOf(0) }
    var upZ by remember { mutableFloatStateOf(0f) }
    var invert by remember { mutableStateOf(steering.invert) }
    var sens by remember { mutableFloatStateOf(steering.sensitivity) }
    var rumbleOn by remember { mutableStateOf(rumble.enabled) }
    var rumbleStr by remember { mutableFloatStateOf(rumble.strength) }
    var stickMode by remember { mutableStateOf(link.stickMode) }
    var autoConnect by remember { mutableStateOf(prefs.getBoolean("auto", true)) }
    fun setMode(stick: Boolean) {
        stickMode = stick
        link.stickMode = stick
        link.value = 0f
        link.stickX = 0f
        link.stickY = 0f
        prefs.edit().putBoolean("stickMode", stick).apply()
    }

    fun setRumble(on: Boolean) {
        rumbleOn = on
        rumble.enabled = on
        prefs.edit().putBoolean("rumbleOn", on).apply()
    }

    fun hasBtPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    var btGranted by remember { mutableStateOf(hasBtPermission()) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        btGranted = granted
    }

    fun pairedDevices(): List<BluetoothDevice> = try {
        adapter?.bondedDevices?.toList() ?: emptyList()
    } catch (e: SecurityException) { emptyList() }

    fun nameOf(d: BluetoothDevice): String = try { d.name ?: d.address } catch (e: SecurityException) { d.address }

    fun toggleConnection() {
        if (running) { link.stop(); return }
        if (transport == "udp") {
            link.startUdp(ip.trim(), 9876)
        } else {
            if (adapter == null) { btHint = "В телефоне нет Bluetooth"; showSettings = true; return }
            if (!btGranted) {
                if (Build.VERSION.SDK_INT >= 31) permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                return
            }
            if (!adapter.isEnabled) { btHint = "Включите Bluetooth на телефоне"; showSettings = true; return }
            val dev = pairedDevices().firstOrNull { it.address == btAddr }
            if (dev == null) { btHint = "Выберите ПК из списка сопряжённых устройств"; showSettings = true; return }
            btHint = null
            link.startBluetooth(adapter, dev)
        }
    }

    fun canAutoStart(): Boolean =
        if (transport == "udp") ip.isNotBlank()
        else adapter != null && btGranted && adapter.isEnabled && pairedDevices().any { it.address == btAddr }

    LaunchedEffect(resumeTick) {
        delay(600)
        if (autoConnect && !link.running && canAutoStart()) toggleConnection()
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(50)
            running = link.running
            connected = link.connected
            sent = link.sent
            rtt = link.rttMs
            err = link.error
            angle = if (link.stickMode) link.stickX * 90f else steering.angle
            hz = steering.hz
            upZ = steering.upZ
        }
    }

    val statusText = when {
        err != null -> "ОШИБКА: " + err
        !running -> "ОТКЛЮЧЕНО"
        !connected -> "ПОДКЛЮЧЕНИЕ…"
        rtt >= 0 -> (if (transport == "bt") "BLUETOOTH · " else "СВЯЗЬ · ") + "%.0f".format(rtt) + " мс"
        else -> "НЕТ ОТВЕТА ОТ ПК"
    }
    val ledColor = when {
        err != null -> Color(0xFFFF3B30)
        running && connected && rtt >= 0 -> Color(0xFF34C759)
        running -> Color(0xFFFFCC00)
        else -> Color(0xFF6A6A78)
    }

    Box(Modifier.fillMaxSize()) {
    Image(
        painter = painterResource(R.drawable.bg_dashboard),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize()
    )
    Row(
        Modifier
            .fillMaxSize()
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ТОРМОЗ
        BrakePedal(Modifier.weight(1.1f).fillMaxHeight()) { link.brake = it }

        // левый блок: LB и D-pad
        Column(
            Modifier.weight(1.25f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            PillBtn("LB", 4, link, 100.dp, 40.dp, 16)
            HandbrakeLever(link, Modifier.align(Alignment.Start).padding(top = 10.dp))
            FloatingStick(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) { x, y ->
                link.stickX = x
                link.stickY = y
            }
        }

        // центр: статус, шкала, мышь
        Column(
            Modifier.weight(2.7f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth().weight(0.16f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(ledColor))
                Text(
                    statusText, color = Color(0xFFDDDDE6), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (rumbleOn) Orange else Color(0xFF22222A))
                        .clickable { setRumble(!rumbleOn) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        if (rumbleOn) "ВИБРО ВКЛ" else "ВИБРО ВЫКЛ", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        color = if (rumbleOn) Color.Black else Color(0xFF9A9AA8)
                    )
                }
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(Color(0xFF22222A))
                        .clickable { showSettings = true }
                        .padding(8.dp)
                ) { Text("⚙", fontSize = 18.sp) }
            }

            Row(Modifier.weight(0.52f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillBtn("BACK", 6, link, 58.dp, 30.dp, 11)
                SteeringGauge(angle, abs(upZ) > 0.6f && !stickMode, Modifier.size(150.dp))
                PillBtn("START", 7, link, 58.dp, 30.dp, 11)
            }

            Row(Modifier.fillMaxWidth().weight(0.32f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MousePad(link, Modifier.weight(1f).fillMaxHeight())
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    PillBtn("ЛКМ", 14, link, 62.dp, 34.dp, 12)
                    PillBtn("ПКМ", 15, link, 62.dp, 34.dp, 12)
                }
            }
        }

        // правый блок: RB и ABXY
        Column(
            Modifier.weight(1.25f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            PillBtn("RB", 5, link, 100.dp, 40.dp, 16)
            DPad(link)
            AbxyCluster(link)
        }

        // ГАЗ
        GasPedal(Modifier.weight(0.95f).fillMaxHeight()) { link.throttle = it }
    }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Готово") } },
            title = { Text("Настройки") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { toggleConnection() },
                            colors = ButtonDefaults.buttonColors(containerColor = if (running) Color(0xFFB3261E) else Color(0xFF1F8F3A))
                        ) { Text(if (running) "СТОП" else "СТАРТ", fontWeight = FontWeight.Bold) }
                        Box(Modifier.size(10.dp).clip(CircleShape).background(ledColor))
                        Text(statusText, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = autoConnect,
                            onCheckedChange = { autoConnect = it; prefs.edit().putBoolean("auto", it).apply() }
                        )
                        Text("Подключаться автоматически при запуске", fontSize = 13.sp)
                    }

                    Text("Режим руля", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!stickMode) Button(onClick = {}) { Text("Гироскоп") }
                        else OutlinedButton(onClick = { setMode(false) }) { Text("Гироскоп") }
                        if (stickMode) Button(onClick = {}) { Text("Виртуальный стик") }
                        else OutlinedButton(onClick = { setMode(true) }) { Text("Виртуальный стик") }
                    }
                    Text(
                        if (stickMode) "Стик слева работает как левый стик геймпада (X = руль, Y = меню)."
                        else "Руль рулится наклоном телефона, стик слева работает как правый стик (камера).",
                        fontSize = 12.sp, color = Color(0xFF9A9AA8)
                    )

                    Text("Способ подключения", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val pick = { t: String -> transport = t; prefs.edit().putString("transport", t).apply(); if (running) link.stop() }
                        if (transport == "udp") Button(onClick = {}) { Text("Wi-Fi / USB") }
                        else OutlinedButton(onClick = { pick("udp") }) { Text("Wi-Fi / USB") }
                        if (transport == "bt") Button(onClick = {}) { Text("Bluetooth") }
                        else OutlinedButton(onClick = { pick("bt") }) { Text("Bluetooth") }
                    }

                    if (transport == "udp") {
                        OutlinedTextField(
                            value = ip,
                            onValueChange = { ip = it; prefs.edit().putString("ip", it).apply() },
                            label = { Text("IP-адрес компьютера") },
                            singleLine = true
                        )
                        Text("USB: включите на телефоне USB-модем и введите IP, который показывает программа на ПК.", fontSize = 12.sp, color = Color(0xFF9A9AA8))
                    } else {
                        var menuOpen by remember { mutableStateOf(false) }
                        val paired = remember(showSettings, btGranted) { pairedDevices() }
                        val selected = paired.firstOrNull { it.address == btAddr }
                        Box {
                            OutlinedButton(onClick = {
                                if (!btGranted) { if (Build.VERSION.SDK_INT >= 31) permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
                                else menuOpen = true
                            }) { Text(if (selected != null) nameOf(selected) else "Выбрать ПК из сопряжённых") }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                if (paired.isEmpty()) {
                                    DropdownMenuItem(text = { Text("Нет сопряжённых устройств") }, onClick = { menuOpen = false })
                                }
                                paired.forEach { d ->
                                    DropdownMenuItem(
                                        text = { Text(nameOf(d)) },
                                        onClick = {
                                            btAddr = d.address
                                            prefs.edit().putString("btAddr", d.address).apply()
                                            menuOpen = false
                                        }
                                    )
                                }
                            }
                        }
                        Text(
                            "1) Сопрягите телефон с ПК (Bluetooth в настройках Windows и Android).\n" +
                                "2) В программе на ПК должно быть «Bluetooth: ждёт телефон».\n" +
                                "3) Выберите ПК здесь и нажмите СТАРТ.",
                            fontSize = 12.sp, color = Color(0xFF9A9AA8)
                        )
                        btHint?.let { Text(it, color = Color(0xFFFFCC00), fontSize = 12.sp) }
                    }

                    Text("Руль", fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { steering.calibrate() }) { Text("Центр руля") }
                        Checkbox(
                            checked = invert,
                            onCheckedChange = { invert = it; steering.invert = it },
                            modifier = Modifier.padding(start = 8.dp)
                        )
                        Text("Инвертировать")
                    }
                    Text("Чувствительность руля", fontWeight = FontWeight.Bold)
                    Text(
                        "×" + "%.1f".format(sens) + "  ·  полный руль при повороте телефона ≈ " + (90f / sens).toInt() + "° (при 90° в программе на ПК)",
                        fontSize = 12.sp, color = Color(0xFF9A9AA8)
                    )
                    Slider(
                        value = sens,
                        onValueChange = { sens = Math.round(it * 10f) / 10f; steering.sensitivity = sens },
                        onValueChangeFinished = { prefs.edit().putFloat("sens", sens).apply() },
                        valueRange = 0.5f..3f
                    )
                    Text(
                        "Чем больше, тем меньше нужно поворачивать телефон. Мёртвая зона, кривая и сглаживание настраиваются в программе на ПК.",
                        fontSize = 12.sp, color = Color(0xFF9A9AA8)
                    )
                    Text("Вибрация (от игры: неровности, удары)", fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = rumbleOn,
                            onCheckedChange = { setRumble(it) }
                        )
                        Text("Включить")
                        Button(onClick = { rumble.test() }, modifier = Modifier.padding(start = 12.dp)) { Text("Проверить") }
                    }
                    Text("Сила: " + (rumbleStr * 100).toInt() + "%", fontSize = 12.sp, color = Color(0xFF9A9AA8))
                    Slider(
                        value = rumbleStr,
                        onValueChange = { rumbleStr = it; rumble.strength = it },
                        onValueChangeFinished = { prefs.edit().putFloat("rumbleStr", rumbleStr).apply() },
                        valueRange = 0.1f..1f
                    )
                    Text("Датчик: $hz Гц   ·   пакетов: $sent", fontSize = 12.sp, color = Color(0xFF9A9AA8))
                }
            }
        )
    }
}
