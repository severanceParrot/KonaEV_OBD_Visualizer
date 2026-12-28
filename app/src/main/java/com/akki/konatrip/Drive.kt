package com.akki.konatrip

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role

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

const val PAST = 300_000L // how much the live graph shows, ms

/** The drive happening now, over the car seen from behind: speed, power and where it goes, and this trip so far. */
@Composable
fun DriveScreen(s: LiveState, car: CarData, past: List<Pair<Long, LiveState>> = emptyList()) = Screen(hero = 56) {
    val ctx = LocalContext.current
    val kw = s.car.powerKw
    val trips = remember { TripStore.list(ctx) }
    val snap = Snap(car, s, trips, null)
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
    Row(Modifier.padding(top = 8.dp)) {
        Stat("This trip", s.trip?.let { f(Units.d(it.km)) } ?: "–", Units.dU, Modifier.weight(1f))
        Stat("Average", Units.ef(s.trip?.per100?.takeIf { !it.isNaN() }), Units.eShort, Modifier.weight(1.2f))
        Stat("Range left", snap.rangeKm?.let { "${Units.d(it).roundToInt()}" } ?: "–", Units.dU, Modifier.weight(1f))
    }
    snap.rangeWhy?.let { Chip(it, if ("−" in it) Amber else Green, big = true) }
    LiveGraph(past)
    AllReadings(car)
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

private class Live(val name: String, val unit: String, val f: (LiveState) -> Double?)
private val LIVE = listOf(Live("Power", "kW") { it.car.powerKw }, Live("Speed", "") { it.kmh?.let(Units::spd) }, Live("Current", "A") { it.car.current }, Live("Voltage", "V") { it.car.voltage },
    Live("Cells apart", "mV") { s -> s.car.cellMaxV?.let { a -> s.car.cellMinV?.let { (a - it) * 1000 } } }, Live("Level", "%") { it.car.socDisplay }, Live("Battery temperature", "") { it.car.battMaxC?.let { c -> Units.t(c.toDouble()) } })

/** The last five minutes of one reading, picked from the chips. */
@Composable
fun LiveGraph(past: List<Pair<Long, LiveState>>) = Panel("Last 5 minutes") {
    var pick by rememberSaveable { mutableIntStateOf(0) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LIVE.forEachIndexed { i, m -> Chip(m.name, if (i == pick) Blue else Soft, Modifier.selectable(i == pick, role = Role.RadioButton) { pick = i }, big = true) }
    }
    val m = LIVE[pick]; val p = past.mapNotNull { (t, s) -> m.f(s)?.let { t to it } }
    if (p.size < 2) Note(if (pick == 1) "Appears once the phone has a GPS speed." else "Drawing starts with the next readings.")
    else PastGraph(p, m.unit.ifEmpty { if (pick == 1) Units.sU else Units.tU })
}

@Composable
private fun PastGraph(p: List<Pair<Long, Double>>, unit: String) {
    val text = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    Row(verticalAlignment = Alignment.Bottom) { Text(f(p.last().second), color = Ink, fontSize = 32.sp, lineHeight = 40.sp); Text(" $unit", color = Soft, fontSize = 15.sp, modifier = Modifier.padding(bottom = 4.dp)) }
    Canvas(Modifier.fillMaxWidth().height(144.dp)) {
        text.textSize = 12.sp.toPx()
        val yt = ticks(p.minOf { it.second }, p.maxOf { it.second } + 1e-3); val lo = yt.first(); val hi = yt.last(); val digits = if (yt[1] - yt[0] < 1) 1 else 0
        val left = 40.dp.toPx(); val foot = size.height - 20.dp.toPx(); val end = p.last().first
        fun y(v: Double) = (4.dp.toPx() + (hi - v) / (hi - lo) * (foot - 4.dp.toPx())).toFloat()
        fun x(t: Long) = left + (size.width - left) * (1 - (end - t).toFloat() / PAST)
        yt.forEach { v ->
            drawLine(if (v == 0.0) Dim else Edge, Offset(left, y(v)), Offset(size.width, y(v)), 1.5f)
            drawContext.canvas.nativeCanvas.drawText(f(v, digits), 0f, y(v) + 4.dp.toPx(), text)
        }
        // a break in the readings stays a break
        p.zipWithNext { a, b -> if (b.first - a.first < 10_000) drawLine(if (b.second < 0) Green else Blue, Offset(x(a.first), y(a.second)), Offset(x(b.first), y(b.second)), 2.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round) }
        drawContext.canvas.nativeCanvas.drawText("5 min ago", left, size.height, text)
        drawContext.canvas.nativeCanvas.drawText("now", size.width - text.measureText("now"), size.height, text)
    }
}
