package com.akki.konatrip

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SPAN = 60_000L // how much of the drive the power graph shows

/** The drive happening now, over the car seen from behind: speed, power and where it goes, and this trip so far. */
@Composable
fun DriveScreen(s: LiveState, car: CarData) = Screen(hero = 54) {
    val ctx = LocalContext.current
    val kw = s.car.powerKw
    val trips = remember { TripStore.list(ctx) }
    val snap = Snap(car, s, trips, null)
    val past = remember { mutableStateListOf<Pair<Long, Double>>() }
    LaunchedEffect(s) { val now = System.currentTimeMillis(); if (kw != null) past += now to kw; past.removeAll { it.first < now - SPAN } }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(f(s.kmh?.let { Units.spd(it) } ?: 0.0, 0), color = Ink, fontSize = 92.sp, lineHeight = 88.sp, letterSpacing = (-4).sp, fontWeight = FontWeight.Medium)
        Text(Units.sU, color = Soft, fontSize = 16.sp)
    }
    Spacer(Modifier.height(256.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(kw?.let { "${abs(it).roundToInt()} kW" } ?: "– kW", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(when { kw == null -> ""; kw < -1 -> "going back into the battery"; kw < 1 -> "coasting"; else -> "from the battery" }, color = Soft, fontSize = 14.sp)
    }
    PowerBar(kw ?: 0.0, car.maxPowerKw ?: 100.0, car.maxRegenKw ?: 50.0)
    Row(Modifier.padding(top = 6.dp)) {
        Stat("This trip", s.trip?.let { f(Units.d(it.km)) } ?: "–", Units.dU, Modifier.weight(1f))
        Stat("Average", Units.ef(s.trip?.per100?.takeIf { !it.isNaN() }), Units.eShort, Modifier.weight(1.2f))
        Stat("Range left", snap.rangeKm?.let { "${Units.d(it).roundToInt()}" } ?: "–", Units.dU, Modifier.weight(1f))
    }
    snap.rangeWhy?.let { Chip(it, if ("−" in it) Amber else Green, big = true) }
    Panel("Power, last minute") { if (past.size < 2) Note("Drawing starts with the next readings.") else PowerGraph(past) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("Outside" to car.outdoorC, "Inside" to car.indoorC, "Battery" to car.battMaxC?.toDouble()).forEach { (n, c) -> Stat(n, Units.deg(c), "", Modifier.weight(1f), color = tempColor(c)) }
    }
}

/** Left of the mark: braking back into the battery, green. Right: driving out of it, blue to orange. */
@Composable
private fun PowerBar(kw: Double, maxOut: Double, maxIn: Double) = Canvas(Modifier.fillMaxWidth().height(20.dp)) {
    val h = 10.dp.toPx(); val y = (size.height - h) / 2; val zero = size.width * .35f; val r = CornerRadius(h / 2)
    drawRoundRect(Color.White.copy(alpha = .11f), Offset(0f, y), Size(size.width, h), r)
    val w = if (kw < 0) zero * min(1.0, -kw / maxIn.coerceAtLeast(1.0)).toFloat() else (size.width - zero) * min(1.0, kw / maxOut.coerceAtLeast(1.0)).toFloat()
    drawRoundRect(if (kw < 0) Green else consColor(9 + kw / 60 * 9), Offset(if (kw < 0) zero - w else zero, y), Size(w, h), r)
    drawRect(Color.White, Offset(zero - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
}

@Composable
private fun PowerGraph(p: List<Pair<Long, Double>>) {
    val text = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    Canvas(Modifier.fillMaxWidth().height(130.dp)) {
        text.textSize = 12.sp.toPx()
        val hi = max(30.0, p.maxOf { it.second }).let { kotlin.math.ceil(it / 30) * 30 }; val lo = min(-30.0, p.minOf { it.second }).let { kotlin.math.floor(it / 30) * 30 }
        val left = 34.dp.toPx(); val foot = size.height - 20.dp.toPx(); val end = p.last().first
        fun y(v: Double) = (4.dp.toPx() + (hi - v) / (hi - lo) * (foot - 4.dp.toPx())).toFloat()
        fun x(t: Long) = left + (size.width - left) * (1 - (end - t).toFloat() / SPAN)
        listOf(hi, 0.0, lo).forEach { v ->
            drawLine(if (v == 0.0) Dim else Edge, Offset(left, y(v)), Offset(size.width, y(v)), 1.5f)
            drawContext.canvas.nativeCanvas.drawText("${v.roundToInt()}", 0f, y(v) + 4.dp.toPx(), text)
        }
        p.zipWithNext { a, b -> drawLine(if (b.second < 0) Green else Blue, Offset(x(a.first), y(a.second)), Offset(x(b.first), y(b.second)), 2.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round) }
        drawContext.canvas.nativeCanvas.drawText("kW, a minute ago", left, size.height, text)
        drawContext.canvas.nativeCanvas.drawText("now", size.width - text.measureText("now"), size.height, text)
    }
}
