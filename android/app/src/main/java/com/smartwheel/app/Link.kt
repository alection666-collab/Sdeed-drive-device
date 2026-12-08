package com.smartwheel.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Отправка состояния на ПК ~100 раз в секунду: по UDP (Wi-Fi / USB-модем) или по Bluetooth (RFCOMM).
 * Пакет 24 байта (little-endian): 'S','W', версия=2, тип=0, seq u32, время_мкс u32,
 * руль float (градусы), газ u8, тормоз u8, кнопки u16, мышь dx i8, мышь dy i8, стик X i8, стик Y i8.
 * Тип 0 (гироскоп): стик = правый стик (камера). Тип 1 (стик-режим): стик = левый (X = руль, Y = меню).
 * Кнопки (биты): 0 A, 1 B, 2 X, 3 Y, 4 LB, 5 RB, 6 Back, 7 Start, 8 Up, 9 Down, 10 Left, 11 Right,
 * 12 L3, 13 R3, 14 мышь ЛКМ, 15 мышь ПКМ.
 * ПК отвечает эхом на каждый пакет: по нему считаем задержку.
 */
class Link {
    companion object {
        val BT_UUID: UUID = UUID.fromString("6f5b7f3e-2c1a-4d7e-9a3b-8e1d5c4a2b90")
        const val PACKET = 24
    }

    @Volatile private var session: Any? = null
    @Volatile private var closer: (() -> Unit)? = null

    @Volatile var running = false
    @Volatile var connected = false
    @Volatile var sent = 0L
    @Volatile var rttMs = -1f
    @Volatile var error: String? = null

    @Volatile var value = 0f      // угол руля, градусы (в режиме стика: -1..1)
    @Volatile var stickMode = false // true: руль с виртуального стика, тип пакета = 1
    @Volatile var stickX = 0f       // плавающий стик -1..1, вправо = +
    @Volatile var stickY = 0f       // плавающий стик -1..1, вверх = +
    @Volatile var throttle = 0f   // газ 0..1
    @Volatile var brake = 0f      // тормоз 0..1
    @Volatile private var buttons = 0
    @Volatile private var echoed = 0L

    // Вибрация от игры: ПК кладёт значения моторов геймпада в байты 16 и 17 эха
    @Volatile var rumbleLarge = 0
    @Volatile var rumbleSmall = 0
    @Volatile private var lastEchoTime = 0L

    /** Текущая сила вибрации 0..255; 0, если связи нет или эхо давно не приходило. */
    fun rumbleLevel(): Int {
        if (!running || android.os.SystemClock.elapsedRealtime() - lastEchoTime > 300) return 0
        return maxOf(rumbleLarge, rumbleSmall)
    }

    private val mouseLock = Any()
    private var mx = 0f
    private var my = 0f

    fun setButton(bit: Int, pressed: Boolean) {
        synchronized(this) {
            buttons = if (pressed) buttons or (1 shl bit) else buttons and (1 shl bit).inv()
        }
    }

    /** Короткое нажатие кнопки (клик). */
    fun pulse(bit: Int, ms: Long = 70) {
        setButton(bit, true)
        thread(isDaemon = true) {
            try { Thread.sleep(ms) } catch (_: InterruptedException) {}
            setButton(bit, false)
        }
    }

    /** Движение курсора мыши на ПК (в пикселях пальца). */
    fun addMouse(dx: Float, dy: Float) {
        synchronized(mouseLock) { mx += dx; my += dy }
    }

    private fun reset() {
        sent = 0; echoed = 0; rttMs = -1f; error = null
        synchronized(mouseLock) { mx = 0f; my = 0f }
    }

    private fun fill(buf: ByteBuffer, seq: Int) {
        buf.clear()
        buf.put('S'.code.toByte()).put('W'.code.toByte()).put(2).put((if (stickMode) 1 else 0).toByte())
        buf.putInt(seq)
        buf.putInt((System.nanoTime() / 1000).toInt())
        buf.putFloat(value)
        buf.put((throttle * 255f).roundToInt().coerceIn(0, 255).toByte())
        buf.put((brake * 255f).roundToInt().coerceIn(0, 255).toByte())
        buf.putShort(buttons.toShort())
        var dx = 0
        var dy = 0
        synchronized(mouseLock) {
            dx = mx.roundToInt().coerceIn(-127, 127)
            dy = my.roundToInt().coerceIn(-127, 127)
            mx -= dx
            my -= dy
        }
        buf.put(dx.toByte())
        buf.put(dy.toByte())
        buf.put((stickX * 127f).roundToInt().coerceIn(-127, 127).toByte())
        buf.put((stickY * 127f).roundToInt().coerceIn(-127, 127).toByte())
    }

    private fun handleEcho(rb: ByteArray, len: Int) {
        if (len >= PACKET) {
            val sentUs = ByteBuffer.wrap(rb, 0, len).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
            val nowUs = (System.nanoTime() / 1000).toInt()
            rttMs = (nowUs - sentUs) / 1000f
            echoed++
            rumbleLarge = rb[16].toInt() and 0xFF
            rumbleSmall = rb[17].toInt() and 0xFF
            lastEchoTime = android.os.SystemClock.elapsedRealtime()
        }
    }

    private fun fail(me: Any, e: Exception) {
        if (session === me) {
            error = e.message ?: e.toString()
            stop()
        }
    }

    // ---------------- Wi-Fi / USB-модем (UDP) ----------------
    fun startUdp(host: String, port: Int) {
        stop()
        reset()
        val me = Any()
        val s = DatagramSocket()
        try { s.trafficClass = 0xB8 } catch (_: Exception) {}
        session = me
        running = true
        connected = true
        closer = { s.close() }

        thread(isDaemon = true, name = "sw-send") {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                val addr = InetAddress.getByName(host)
                val buf = ByteBuffer.allocate(PACKET).order(ByteOrder.LITTLE_ENDIAN)
                var seq = 0
                var next = System.nanoTime()
                while (session === me) {
                    fill(buf, seq++)
                    s.send(DatagramPacket(buf.array(), PACKET, addr, port))
                    sent++
                    next += 10_000_000L // 10 мс = 100 Гц
                    val wait = next - System.nanoTime()
                    if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                    else next = System.nanoTime()
                }
            } catch (e: Exception) { fail(me, e) }
        }

        thread(isDaemon = true, name = "sw-recv") {
            val rb = ByteArray(64)
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                while (session === me) {
                    val p = DatagramPacket(rb, rb.size)
                    s.receive(p)
                    handleEcho(rb, p.length)
                }
            } catch (e: Exception) { fail(me, e) }
        }
    }

    // ---------------- Bluetooth (RFCOMM) ----------------
    @SuppressLint("MissingPermission")
    fun startBluetooth(adapter: BluetoothAdapter?, device: BluetoothDevice) {
        stop()
        reset()
        val me = Any()
        session = me
        running = true
        connected = false

        thread(isDaemon = true, name = "sw-bt") {
            try {
                // отмена поиска не нужна (мы ничего не ищем) и на Android 12+ требует лишнее разрешение BLUETOOTH_SCAN
                val sk = device.createRfcommSocketToServiceRecord(BT_UUID)
                closer = { try { sk.close() } catch (_: Exception) {} }
                sk.connect() // ждём, пока ПК ответит
                if (session !== me) { sk.close(); return@thread }
                connected = true

                val out = sk.outputStream
                val inp = DataInputStream(sk.inputStream)

                thread(isDaemon = true, name = "sw-bt-recv") {
                    val rb = ByteArray(PACKET)
                    try {
                        while (session === me) {
                            inp.readFully(rb)
                            handleEcho(rb, PACKET)
                        }
                    } catch (e: Exception) { fail(me, e) }
                }

                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                val buf = ByteBuffer.allocate(PACKET).order(ByteOrder.LITTLE_ENDIAN)
                var seq = 0
                var next = System.nanoTime()
                while (session === me) {
                    // Bluetooth - поток: если ПК не успевает отвечать, не копим очередь, а пропускаем отправку
                    if (sent - echoed <= 6) {
                        fill(buf, seq++)
                        out.write(buf.array(), 0, PACKET)
                        out.flush()
                        sent++
                    }
                    next += 10_000_000L
                    val wait = next - System.nanoTime()
                    if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                    else next = System.nanoTime()
                }
            } catch (e: Exception) { fail(me, e) }
        }
    }

    fun stop() {
        session = null
        running = false
        connected = false
        val c = closer
        closer = null
        try { c?.invoke() } catch (_: Exception) {}
    }
}
