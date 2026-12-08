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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0B0F), contentColor = Color(0xFFEDEDF5)) { WheelScreen(link, steering, rumble, resumeTick) }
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
    val grey = Color(0xFF9A9AA8)

    var ip by remember { mutableStateOf(prefs.getString("ip", "192.168.1.100") ?: "") }
    var transport by remember { mutableStateOf(prefs.getString("transport", "udp") ?: "udp") }
    var btAddr by remember { mutableStateOf(prefs.getString("btAddr", "") ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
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

    BackHandler(enabled = showSettings) { showSettings = false }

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
    val tabTitles = listOf("Подключение", "Руль", "Вибрация", "Информация")

    Box(Modifier.fillMaxSize()) {
        Image(
            painter = painterResource(R.drawable.bg_dashboard),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        Row(
            Modifier.fillMaxSize().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ТОРМОЗ
            BrakePedal(Modifier.weight(1.1f).fillMaxHeight()) { link.brake = it }

            // левый блок: LB, рычаг ручника, зона плавающего стика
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

            // центр: шапка, индикатор руля, мышь
            Column(
                Modifier.weight(2.7f).fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x88000000))
                        .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(11.dp).clip(CircleShape).background(ledColor))
                    Text(
                        statusText, color = Color(0xFFDDDDE6), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (rumbleOn) Orange else Color(0xFF22222A))
                            .clickable { setRumble(!rumbleOn) }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            if (rumbleOn) "ВИБРО ВКЛ" else "ВИБРО ВЫКЛ", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            color = if (rumbleOn) Color.Black else grey
                        )
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF22222A))
                            .border(1.dp, Color(0xFF4A4A56), RoundedCornerShape(50))
                            .clickable { showSettings = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) { Text("НАСТРОЙКИ ▾", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                }

                Row(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PillBtn("BACK", 6, link, 58.dp, 30.dp, 11)
                    SteeringDisplay(
                        angle, abs(upZ) > 0.6f && !stickMode,
                        if (stickMode) "ВИРТУАЛЬНЫЙ СТИК" else "ГИРОСКОП",
                        Modifier.weight(1f)
                    )
                    PillBtn("START", 7, link, 58.dp, 30.dp, 11)
                }

                Row(Modifier.fillMaxWidth().height(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MousePad(link, Modifier.weight(1f).fillMaxHeight())
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        PillBtn("ЛКМ", 14, link, 62.dp, 34.dp, 12)
                        PillBtn("ПКМ", 15, link, 62.dp, 34.dp, 12)
                    }
                }
            }

            // правый блок: RB, D-pad, ABXY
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

        // затемнение под панелью настроек
        AnimatedVisibility(visible = showSettings, enter = fadeIn(tween(200)), exit = fadeOut(tween(160))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xB3000000))
                    .pointerInput(Unit) { detectTapGestures { showSettings = false } }
            )
        }

        // выпадающая панель настроек
        AnimatedVisibility(
            visible = showSettings,
            enter = slideInVertically(tween(240)) { -it } + fadeIn(tween(240)),
            exit = slideOutVertically(tween(200)) { -it } + fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.92f)
                    .fillMaxHeight(0.96f)
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xF2121218))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(24.dp))
                    .pointerInput(Unit) { detectTapGestures { } }
            ) {
                Row(Modifier.fillMaxSize()) {
                    // рейка вкладок
                    Column(
                        Modifier.width(176.dp).fillMaxHeight().background(Color(0x66000000)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("НАСТРОЙКИ", color = Orange, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(bottom = 10.dp))
                        tabTitles.forEachIndexed { i, t -> SettingsTab(t, tab == i) { tab = i } }
                    }

                    // содержимое вкладки
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tabTitles[tab], fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFF22222A))
                                    .clickable { showSettings = false }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) { Text("ЗАКРЫТЬ ▴", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }

                        when (tab) {
                            0 -> {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(
                                        onClick = { toggleConnection() },
                                        colors = ButtonDefaults.buttonColors(containerColor = if (running) Color(0xFFB3261E) else Color(0xFF1F8F3A)),
                                        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp)
                                    ) { Text(if (running) "СТОП" else "СТАРТ", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                                    Box(Modifier.size(12.dp).clip(CircleShape).background(ledColor))
                                    Text(statusText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                }

                                Text("Способ подключения", fontWeight = FontWeight.Bold)
                                Segmented(listOf("Wi-Fi / USB", "Bluetooth"), if (transport == "udp") 0 else 1) { i ->
                                    val t = if (i == 0) "udp" else "bt"
                                    transport = t
                                    prefs.edit().putString("transport", t).apply()
                                    if (running) link.stop()
                                }

                                if (transport == "udp") {
                                    OutlinedTextField(
                                        value = ip,
                                        onValueChange = { ip = it; prefs.edit().putString("ip", it).apply() },
                                        label = { Text("IP-адрес компьютера") },
                                        singleLine = true
                                    )
                                    Text("Wi-Fi: введите IP, который показывает программа на ПК. USB: включите на телефоне USB-модем и введите IP из программы.", fontSize = 12.sp, color = grey)
                                } else {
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
                                        fontSize = 12.sp, color = grey
                                    )
                                    btHint?.let { Text(it, color = Color(0xFFFFCC00), fontSize = 12.sp) }
                                }

                                SwitchRow("Подключаться автоматически при запуске", autoConnect) {
                                    autoConnect = it
                                    prefs.edit().putBoolean("auto", it).apply()
                                }
                            }

                            1 -> {
                                Text("Источник руля", fontWeight = FontWeight.Bold)
                                Segmented(listOf("Гироскоп", "Виртуальный стик"), if (stickMode) 1 else 0) { setMode(it == 1) }
                                Text(
                                    if (stickMode) "Стик слева работает как левый стик геймпада: X = руль, Y = меню."
                                    else "Руль рулится наклоном телефона, а стик слева работает как правый стик (камера).",
                                    fontSize = 12.sp, color = grey
                                )

                                Button(onClick = { steering.calibrate() }) { Text("Задать центр руля") }
                                SwitchRow("Инвертировать руль", invert) { invert = it; steering.invert = it }

                                Text("Чувствительность  ×" + "%.1f".format(sens), fontWeight = FontWeight.Bold)
                                Slider(
                                    value = sens,
                                    onValueChange = { sens = Math.round(it * 10f) / 10f; steering.sensitivity = sens },
                                    onValueChangeFinished = { prefs.edit().putFloat("sens", sens).apply() },
                                    valueRange = 0.5f..3f
                                )
                                Text(
                                    "Полный руль при повороте телефона примерно на " + (90f / sens).toInt() + "° (при 90° в программе на ПК). " +
                                        "Мёртвая зона, кривая и сглаживание настраиваются в программе на ПК.",
                                    fontSize = 12.sp, color = grey
                                )
                            }

                            2 -> {
                                SwitchRow("Вибрация включена", rumbleOn) { setRumble(it) }
                                Text("Сила  " + (rumbleStr * 100).toInt() + "%", fontWeight = FontWeight.Bold)
                                Slider(
                                    value = rumbleStr,
                                    onValueChange = { rumbleStr = it; rumble.strength = it },
                                    onValueChangeFinished = { prefs.edit().putFloat("rumbleStr", rumbleStr).apply() },
                                    valueRange = 0.1f..1f
                                )
                                Button(onClick = { rumble.test() }) { Text("Проверить вибрацию") }
                                Text("Вибрацию присылает игра: неровности, удары, заносы. В Forza она должна быть включена в настройках контроллера.", fontSize = 12.sp, color = grey)
                            }

                            else -> {
                                Text("Статус: " + statusText)
                                Text("Способ: " + (if (transport == "bt") "Bluetooth" else "Wi-Fi / USB"))
                                Text("Датчик наклона: $hz Гц")
                                Text("Отправлено пакетов: $sent")
                                Text("Задержка туда-обратно: " + (if (rtt >= 0) "%.1f".format(rtt) + " мс" else "—"))
                                Text("SMART WHEEL", color = Orange, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
