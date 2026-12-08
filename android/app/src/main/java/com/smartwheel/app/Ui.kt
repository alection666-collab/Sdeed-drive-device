package com.smartwheel.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Индикатор руля: дуга из 37 светодиодных сегментов. От центра загораются сегменты в сторону поворота
 * (белый -> оранжевый -> красный), снизу крупно угол в градусах и название режима.
 */
@Composable
fun SteeringDisplay(angle: Float, warning: Boolean, modeLabel: String, modifier: Modifier = Modifier) {
    val v = (angle / 90f).coerceIn(-1f, 1f)
    val n = 37
    val mid = 18
    val target = mid + (v * mid).roundToInt()
    val lo = minOf(mid, target)
    val hi = maxOf(mid, target)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(2.15f)) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h * 0.97f
            val rr = minOf(w / 2f - 8f, cy - 8f)
            for (i in 0 until n) {
                val a = Math.toRadians(180.0 + i * 5.0)
                val isMid = i == mid
                val r1 = rr * (if (isMid) 0.66f else 0.78f)
                val lit = i in lo..hi
                val d = abs(i - mid) / mid.toFloat()
                val col = when {
                    !lit -> Color(0xFF2E2E38)
                    d < 0.5f -> lerp(Color.White, Orange, d * 2f)
                    else -> lerp(Orange, Color(0xFFFF3B30), (d - 0.5f) * 2f)
                }
                drawLine(
                    col,
                    Offset(cx + (cos(a) * r1).toFloat(), cy + (sin(a) * r1).toFloat()),
                    Offset(cx + (cos(a) * rr).toFloat(), cy + (sin(a) * rr).toFloat()),
                    strokeWidth = (if (isMid) 5.dp else 4.dp).toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
        val a = angle.roundToInt()
        Text(
            (if (a > 0) "+" else "") + a + "°", fontSize = 34.sp, fontWeight = FontWeight.Bold,
            color = if (abs(angle) > 5f) Orange else Color(0xFFEDEDF5)
        )
        Text(modeLabel, fontSize = 11.sp, color = Color(0xFF8A8A98), fontWeight = FontWeight.Bold)
        if (warning) Text("⚠ держите телефон вертикально", color = Color(0xFFFFCC00), fontSize = 11.sp)
    }
}

/** Переключатель из нескольких вариантов (сегментный). */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1A1A22))
            .border(1.dp, Color(0xFF3A3A45), RoundedCornerShape(14.dp))
            .padding(3.dp)
    ) {
        options.forEachIndexed { i, label ->
            Box(
                Modifier
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (i == selected) Orange else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    color = if (i == selected) Color.Black else Color(0xFFDDDDE6)
                )
            }
        }
    }
}

/** Строка настройки с выключателем. */
@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Orange)
        )
    }
}

/** Вкладка в левой рейке настроек. */
@Composable
fun SettingsTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color(0x33FF5A1F) else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (selected) Orange else Color.Transparent)
        )
        Text(
            label, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            color = if (selected) Orange else Color(0xFFC8C8D2), modifier = Modifier.padding(start = 10.dp)
        )
    }
}
