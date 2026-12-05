package com.smartwheel.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

val Orange = Color(0xFFFF5A1F)
private val Panel = Color(0xFF0E0E12)

/** Металлическая педаль с резиновыми рёбрами. press: 0..1 (утоплена). */
private fun DrawScope.drawPedal(press: Float, accent: Color, grooves: Int, padFracW: Float, padFracH: Float) {
    val w = size.width
    val h = size.height
    val padW = w * padFracW
    val padH = h * padFracH
    val left = (w - padW) / 2f
    val top = (h - padH) / 2f + press * h * 0.04f
    val corner = CornerRadius(26f, 26f)

    // тень под педалью
    drawRoundRect(Color(0x88000000), topLeft = Offset(left + 4f, top + 12f), size = Size(padW, padH), cornerRadius = corner)
    // металл
    drawRoundRect(
        brush = Brush.horizontalGradient(
            listOf(Color(0xFF34343A), Color(0xFF9C9CA5), Color(0xFF55555B), Color(0xFFAEAEB7), Color(0xFF34343A)),
            startX = left, endX = left + padW
        ),
        topLeft = Offset(left, top), size = Size(padW, padH), cornerRadius = corner
    )
    // резиновые рёбра
    for (i in 1..grooves) {
        val y = top + padH * i / (grooves + 1)
        drawRoundRect(
            Color(0xFF111114), topLeft = Offset(left + padW * 0.10f, y - 7f),
            size = Size(padW * 0.80f, 14f), cornerRadius = CornerRadius(7f, 7f)
        )
        drawLine(Color(0x44FFFFFF), Offset(left + padW * 0.12f, y + 9f), Offset(left + padW * 0.88f, y + 9f), strokeWidth = 2f)
    }
    // подсветка рамки при нажатии
    drawRoundRect(
        accent.copy(alpha = 0.18f + 0.82f * press), topLeft = Offset(left, top), size = Size(padW, padH),
        cornerRadius = corner, style = Stroke(width = 6f)
    )
}

/** Тормоз: любое касание = сразу 100%. */
@Composable
fun BrakePedal(modifier: Modifier, onValue: (Float) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (pressed) 1f else 0f, tween(40), label = "brake")
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Panel)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val down = ev.changes.any { it.pressed }
                        if (down != pressed) {
                            pressed = down
                            onValue(if (down) 1f else 0f)
                        }
                        ev.changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) { drawPedal(press, Color(0xFFFF3B30), 7, 0.84f, 0.80f) }
        Text(
            "ТОРМОЗ", color = Color(0xFFFF6B60), fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
        )
    }
}

/** Газ: чем выше палец, тем сильнее нажатие. Слева светодиодная шкала. */
@Composable
fun GasPedal(modifier: Modifier, onValue: (Float) -> Unit) {
    var v by remember { mutableFloatStateOf(0f) }
    val shown by animateFloatAsState(v, tween(30), label = "gas")
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Panel)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.pressed }
                        if (ch != null) {
                            val f = (1.12f * (1f - ch.position.y / size.height) - 0.04f).coerceIn(0f, 1f)
                            v = f
                            onValue(f)
                        } else if (v != 0f) {
                            v = 0f
                            onValue(0f)
                        }
                        ev.changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawPedal(shown, Color(0xFF34C759), 9, 0.60f, 0.84f)
            val segs = 10
            val segH = size.height * 0.84f / segs
            val x = size.width * 0.05f
            val bw = size.width * 0.08f
            for (i in 0 until segs) {
                val lit = shown * segs > i
                val c = when {
                    i < 6 -> Color(0xFF34C759)
                    i < 8 -> Color(0xFFFFCC00)
                    else -> Color(0xFFFF3B30)
                }
                val y = size.height * 0.08f + (segs - 1 - i) * segH
                drawRoundRect(
                    c.copy(alpha = if (lit) 1f else 0.16f), topLeft = Offset(x, y),
                    size = Size(bw, segH * 0.7f), cornerRadius = CornerRadius(5f, 5f)
                )
            }
        }
        Text(
            "ГАЗ", color = Color(0xFF6FE08A), fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
        )
    }
}

/** Круглая кнопка как на геймпаде Xbox: цветное кольцо, при нажатии заливка. */
@Composable
fun RoundBtn(label: String, bit: Int, link: Link, color: Color, diameter: Dp) {
    var down by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(diameter)
            .clip(CircleShape)
            .background(if (down) color else Color(0xFF16161C))
            .border(3.dp, color, CircleShape)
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
    ) {
        Text(label, color = if (down) Color.Black else color, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

/** Плечевые и служебные кнопки (LB, RB, BACK, START, ЛКМ, ПКМ). */
@Composable
fun PillBtn(label: String, bit: Int, link: Link, width: Dp, height: Dp, fontSize: Int = 13) {
    var down by remember { mutableStateOf(false) }
    Box(
        Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(if (down) Orange else Color(0xFF22222A))
            .border(1.5.dp, if (down) Orange else Color(0xFF4A4A56), RoundedCornerShape(50))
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
    ) {
        Text(label, color = if (down) Color.Black else Color(0xFFDDDDE6), fontSize = fontSize.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DPadKey(arrow: String, bit: Int, link: Link, modifier: Modifier) {
    var down by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (down) Orange else Color(0xFF22222A))
            .border(1.5.dp, Color(0xFF4A4A56), RoundedCornerShape(10.dp))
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
    ) { Text(arrow, color = if (down) Color.Black else Color(0xFFDDDDE6), fontSize = 18.sp) }
}

/** Крестовина D-pad (биты 8..11: вверх, вниз, влево, вправо). */
@Composable
fun DPad(link: Link) {
    Box(Modifier.size(124.dp)) {
        DPadKey("▲", 8, link, Modifier.align(Alignment.TopCenter))
        DPadKey("▼", 9, link, Modifier.align(Alignment.BottomCenter))
        DPadKey("◀", 10, link, Modifier.align(Alignment.CenterStart))
        DPadKey("▶", 11, link, Modifier.align(Alignment.CenterEnd))
        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF1A1A20)).align(Alignment.Center))
    }
}

/** Кнопки A B X Y ромбом, как на геймпаде. Биты: A=0, B=1, X=2, Y=3. */
@Composable
fun AbxyCluster(link: Link) {
    val d = 54.dp
    Box(Modifier.size(150.dp)) {
        Box(Modifier.align(Alignment.TopCenter)) { RoundBtn("Y", 3, link, Color(0xFFF2C94C), d) }
        Box(Modifier.align(Alignment.BottomCenter)) { RoundBtn("A", 0, link, Color(0xFF6CC04A), d) }
        Box(Modifier.align(Alignment.CenterStart)) { RoundBtn("X", 2, link, Color(0xFF2F80ED), d) }
        Box(Modifier.align(Alignment.CenterEnd)) { RoundBtn("B", 1, link, Color(0xFFE5383B), d) }
    }
}

/** Приборная шкала: стрелка показывает угол руля (±90°). */
@Composable
fun SteeringGauge(angle: Float, warning: Boolean, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = min(cx, cy) - 6f
            drawCircle(Brush.radialGradient(listOf(Color(0xFF1E1E26), Color(0xFF0B0B0F)), center = Offset(cx, cy), radius = r), radius = r, center = Offset(cx, cy))
            drawCircle(Color(0xFF50505C), radius = r, center = Offset(cx, cy), style = Stroke(width = 4f))

            val needleDeg = (angle / 90f).coerceIn(-1.12f, 1.12f) * 135f
            // цветная дуга от верха до стрелки
            drawArc(
                Orange, startAngle = -90f, sweepAngle = needleDeg, useCenter = false,
                topLeft = Offset(cx - r + 12f, cy - r + 12f), size = Size((r - 12f) * 2f, (r - 12f) * 2f),
                style = Stroke(width = 9f, cap = StrokeCap.Round)
            )
            // деления каждые 15° стрелки
            for (i in -9..9) {
                val a = Math.toRadians((i * 15.0 * 1.0) - 90.0)
                val major = i % 3 == 0
                val outer = r - 4f
                val inner = r - (if (major) 20f else 12f)
                drawLine(
                    if (major) Color(0xFFE8E8F0) else Color(0xFF7A7A88),
                    Offset(cx + (cos(a) * inner).toFloat(), cy + (sin(a) * inner).toFloat()),
                    Offset(cx + (cos(a) * outer).toFloat(), cy + (sin(a) * outer).toFloat()),
                    strokeWidth = if (major) 3f else 2f
                )
            }
            // стрелка
            val na = Math.toRadians(needleDeg - 90.0)
            drawLine(
                Color(0xFFFF3B30), Offset(cx, cy),
                Offset(cx + (cos(na) * r * 0.72f).toFloat(), cy + (sin(na) * r * 0.72f).toFloat()),
                strokeWidth = 5f, cap = StrokeCap.Round
            )
            drawCircle(Color(0xFF2A2A33), radius = 11f, center = Offset(cx, cy))
        }
        Text(
            if (warning) "⚠" else "%.0f°".format(angle),
            color = if (warning) Color(0xFFFFCC00) else Color(0xFFEDEDF5),
            fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)
        )
    }
}

/** Сенсорное поле: ведите пальцем, чтобы двигать курсор мыши на ПК; касание = клик левой кнопкой. */
@Composable
fun MousePad(link: Link, modifier: Modifier) {
    var active by remember { mutableStateOf(false) }
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color(0xFF1C1C26) else Color(0xFF13131A))
            .border(1.5.dp, if (active) Orange else Color(0xFF3A3A45), RoundedCornerShape(14.dp))
            .pointerInput(Unit) { detectTapGestures(onTap = { link.pulse(14) }) }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { active = true },
                    onDragEnd = { active = false },
                    onDragCancel = { active = false }
                ) { change, drag ->
                    change.consume()
                    link.addMouse(drag.x, drag.y)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text("МЫШЬ", color = Color(0xFF6A6A78), fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Плавающий стик 360°: зона касания невидимая; стик появляется только под пальцем, как на настоящем джойстике.
 * onValue(x, y): -1..1, вправо и вверх = положительные значения. При отпускании возвращается (0, 0).
 */
@Composable
fun FloatingStick(modifier: Modifier, onValue: (Float, Float) -> Unit) {
    val radiusPx = with(LocalDensity.current) { 54.dp.toPx() }
    var active by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var knob by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.pressed }
                    if (ch != null) {
                        if (!active) {
                            active = true
                            val maxX = (size.width - radiusPx).coerceAtLeast(radiusPx)
                            val maxY = (size.height - radiusPx).coerceAtLeast(radiusPx)
                            origin = Offset(ch.position.x.coerceIn(radiusPx, maxX), ch.position.y.coerceIn(radiusPx, maxY))
                        }
                        var dx = ch.position.x - origin.x
                        var dy = ch.position.y - origin.y
                        val len = hypot(dx, dy)
                        if (len > radiusPx) {
                            dx *= radiusPx / len
                            dy *= radiusPx / len
                        }
                        knob = Offset(dx, dy)
                        onValue(dx / radiusPx, -dy / radiusPx)
                    } else if (active) {
                        active = false
                        knob = Offset.Zero
                        onValue(0f, 0f)
                    }
                    ev.changes.forEach { it.consume() }
                }
            }
        }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (active) {
                drawCircle(Color(0x33FFFFFF), radius = radiusPx, center = origin)
                drawCircle(Orange.copy(alpha = 0.9f), radius = radiusPx, center = origin, style = Stroke(width = 4f))
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    val r1 = radiusPx * 0.80f
                    val r2 = radiusPx * 0.94f
                    drawLine(
                        Color(0x88FFFFFF),
                        Offset(origin.x + (cos(a) * r1).toFloat(), origin.y + (sin(a) * r1).toFloat()),
                        Offset(origin.x + (cos(a) * r2).toFloat(), origin.y + (sin(a) * r2).toFloat()),
                        strokeWidth = 3f
                    )
                }
                val kr = radiusPx * 0.42f
                val kc = origin + knob
                drawCircle(
                    Brush.radialGradient(listOf(Color(0xFF70707E), Color(0xFF20202A)), center = kc - Offset(kr * 0.3f, kr * 0.3f), radius = kr * 1.5f),
                    radius = kr, center = kc
                )
                drawCircle(Orange, radius = kr, center = kc, style = Stroke(width = 4f))
            }
        }
    }
}

/** Рычаг ручного тормоза (это кнопка A): пока палец на рычаге, он поднят и A нажата. */
@Composable
fun HandbrakeLever(link: Link, modifier: Modifier = Modifier) {
    var down by remember { mutableStateOf(false) }
    val pull by animateFloatAsState(if (down) 1f else 0f, tween(70), label = "handbrake")
    Box(
        modifier
            .width(104.dp)
            .height(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF14141A))
            .border(1.5.dp, if (down) Color(0xFFFF3B30) else Color(0xFF3A3A45), RoundedCornerShape(14.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    down = true
                    link.setButton(0, true)
                    try { tryAwaitRelease() } finally {
                        down = false
                        link.setButton(0, false)
                    }
                })
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val pivot = Offset(w * 0.16f, h * 0.74f)
            val len = w * 0.68f
            // основание
            drawRoundRect(
                Color(0xFF2A2A33), topLeft = Offset(w * 0.05f, h * 0.76f),
                size = Size(w * 0.90f, h * 0.17f), cornerRadius = CornerRadius(10f, 10f)
            )
            // зубья храповика по дуге
            for (i in 0..8) {
                val a = Math.toRadians(8.0 + i * 7.0)
                val r1 = len * 0.90f
                val r2 = len * 0.99f
                drawLine(
                    Color(0xFF5A5A66),
                    Offset(pivot.x + (cos(a) * r1).toFloat(), pivot.y - (sin(a) * r1).toFloat()),
                    Offset(pivot.x + (cos(a) * r2).toFloat(), pivot.y - (sin(a) * r2).toFloat()),
                    strokeWidth = 3f
                )
            }
            // рычаг: в покое лежит почти горизонтально, при нажатии поднимается
            val rad = Math.toRadians(10.0 + 52.0 * pull)
            val end = Offset(pivot.x + (cos(rad) * len).toFloat(), pivot.y - (sin(rad) * len).toFloat())
            drawLine(Color(0xFF8E8E9A), pivot, end, strokeWidth = 16f, cap = StrokeCap.Round)
            drawLine(Color(0xFFD0D0DA), Offset(pivot.x, pivot.y - 3f), Offset(end.x, end.y - 3f), strokeWidth = 5f, cap = StrokeCap.Round)
            // резиновая рукоять и кнопка на торце
            val grip = Offset(pivot.x + (cos(rad) * len * 0.58f).toFloat(), pivot.y - (sin(rad) * len * 0.58f).toFloat())
            drawLine(Color(0xFF0B0B0E), grip, end, strokeWidth = 30f, cap = StrokeCap.Round)
            drawCircle(if (down) Color(0xFFFF3B30) else Color(0xFF9A1E18), radius = 10f, center = end)
            // шарнир
            drawCircle(Color(0xFF5A5A66), radius = 14f, center = pivot)
            drawCircle(Color(0xFF18181E), radius = 6f, center = pivot)
        }
        Text(
            "РУЧНИК · A", color = if (down) Color(0xFFFF6B60) else Color(0xFF8A8A98), fontSize = 10.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp)
        )
    }
}
