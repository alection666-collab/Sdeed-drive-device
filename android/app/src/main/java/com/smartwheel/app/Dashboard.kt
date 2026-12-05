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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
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
            .size(44.dp)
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
    Box(Modifier.size(136.dp)) {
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

/** Виртуальный стик: ведите пальцем влево-вправо, после отпускания возвращается в центр. Значение -1..1. */
@Composable
fun VirtualStick(modifier: Modifier, onValue: (Float) -> Unit) {
    var x by remember { mutableFloatStateOf(0f) }
    var active by remember { mutableStateOf(false) }
    val shown by animateFloatAsState(
        x,
        animationSpec = if (active) snap() else spring(dampingRatio = 0.55f, stiffness = 600f),
        label = "stick"
    )
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF13131A))
            .border(2.dp, if (active) Orange else Color(0xFF3A3A45), RoundedCornerShape(50))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.pressed }
                        if (ch != null) {
                            active = true
                            val half = size.width / 2f
                            val travel = (half - size.height / 2f).coerceAtLeast(1f)
                            val f = ((ch.position.x - half) / travel).coerceIn(-1f, 1f)
                            x = f
                            onValue(f)
                        } else if (active || x != 0f) {
                            active = false
                            x = 0f
                            onValue(0f)
                        }
                        ev.changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val travel = w / 2f - h / 2f
            for (i in -4..4) {
                val xx = w / 2f + i / 4f * travel
                val c = if (i == 0) Color(0xFFE8E8F0) else Color(0xFF55555F)
                val sw = if (i == 0) 3f else 2f
                drawLine(c, Offset(xx, h * 0.14f), Offset(xx, h * 0.26f), strokeWidth = sw)
                drawLine(c, Offset(xx, h * 0.74f), Offset(xx, h * 0.86f), strokeWidth = sw)
            }
            val kx = w / 2f + shown * travel
            val kr = h / 2f - 8f
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0xFF4F4F5C), Color(0xFF1B1B22)),
                    center = Offset(kx - kr * 0.3f, h / 2f - kr * 0.3f), radius = kr * 1.4f
                ),
                radius = kr, center = Offset(kx, h / 2f)
            )
            drawCircle(if (active) Orange else Color(0xFF6A6A78), radius = kr, center = Offset(kx, h / 2f), style = Stroke(width = 4f))
            drawCircle(Color(0x22FFFFFF), radius = kr * 0.45f, center = Offset(kx - kr * 0.25f, h / 2f - kr * 0.25f))
        }
        Text(
            "СТИК", color = Color(0xFF5A5A68), fontSize = 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 1.dp)
        )
    }
}
