package com.smartwheel.app

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.concurrent.thread

/**
 * Вибрация телефона по сигналам игры (как в геймпаде): неровности, удары, занос.
 * Берёт силу 0..255 из source и ~22 раза в секунду обновляет вибромотор.
 */
class Rumble(ctx: Context) {
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= 31) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

    @Volatile var enabled = true
    @Volatile var strength = 1f           // множитель силы 0.1..1
    @Volatile var source: (() -> Int)? = null

    @Volatile private var run = false

    fun start() {
        if (run) return
        run = true
        thread(isDaemon = true, name = "sw-rumble") {
            var active = false
            while (run) {
                val raw = try { source?.invoke() ?: 0 } catch (_: Exception) { 0 }
                val amp = if (enabled) (raw * strength).toInt().coerceIn(0, 255) else 0
                try {
                    if (amp > 12) {
                        val effect = if (vibrator.hasAmplitudeControl())
                            VibrationEffect.createOneShot(70, amp)
                        else
                            VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE)
                        vibrator.vibrate(effect)
                        active = true
                    } else if (active) {
                        vibrator.cancel()
                        active = false
                    }
                } catch (_: Exception) {}
                try { Thread.sleep(45) } catch (_: InterruptedException) { break }
            }
            try { vibrator.cancel() } catch (_: Exception) {}
        }
    }

    fun stop() {
        run = false
        try { vibrator.cancel() } catch (_: Exception) {}
    }

    /** Короткая проверка мотора. */
    fun test() {
        try {
            val amp = (255 * strength).toInt().coerceIn(30, 255)
            vibrator.vibrate(VibrationEffect.createOneShot(350, amp))
        } catch (_: Exception) {}
    }
}
