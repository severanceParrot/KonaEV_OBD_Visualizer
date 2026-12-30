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

/** Always on top while driving; what you pinned on Live follows. */
private val DRIVING = listOf("range", "soc", "cur.km", "cur.drive", "cur.eff", "cur.regen")

/** The drive happening now, in widgets: speed, power and which way it goes, then this trip, the car and your own readings. */
@Composable
fun DriveScreen(s: LiveState, car: CarData, past: List<Pair<Long, LiveState>> = emptyList()) = Screen(hero = 8) {
    val ctx = LocalContext.current
    val trips = remember { TripStore.list(ctx) }
    val pins = remember { Dash.phone(ctx) }
    val snap = Snap(car, s, trips, null, tariff = Prefs.tariff(ctx))
    Text("Driving", fontSize = 32.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold, color = Ink, letterSpacing = (-0.8).sp)
    Panel {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(s.kmh?.let { f(Units.spd(it), 0) } ?: "–", color = Ink, fontSize = 104.sp, lineHeight = 96.sp, letterSpacing = (-4).sp, fontWeight = FontWeight.Medium)
            Text(Units.sU, color = Soft, fontSize = 20.sp, modifier = Modifier.padding(start = 8.dp, bottom = 12.dp))
        }
    }
    PowerPanel(s.car.powerKw)
    snap.rangeWhy?.let { Chip(it, if ("−" in it) Amber else Green, big = true) }
    MyReadings((DRIVING + pins).distinctBy(Dash::id), snap, trips)
    LiveGraph(past)
    AllReadings(car, pins.map(Dash::id).toSet())
}

private val OUT_KW get() = Cars.now.motorKw // a fixed scale: the car's own limits move with speed and temperature, so a bar scaled to them says nothing
private val IN_KW get() = OUT_KW * .6

/** Power now, in words and as a bar: left of the mark braking fills the battery, right of it driving empties it. */
@Composable
private fun PowerPanel(kw: Double?) = Panel {
    val back = kw != null && kw <= -1
    Row(verticalAlignment = Alignment.Bottom) {
        Text(kw?.let { "${abs(it).roundToInt()}" } ?: "–", color = if (back) Green else Ink, fontSize = 56.sp, lineHeight = 56.sp, letterSpacing = (-2).sp, fontWeight = FontWeight.Medium)
        Text("kW", color = Soft, fontSize = 20.sp, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp).weight(1f))
        Text(when { kw == null -> "Not read yet"; back -> "Charging the battery"; kw < 1 -> "Coasting"; else -> "Using the battery" }, color = if (back) Green else Soft, fontSize = 16.sp, modifier = Modifier.padding(bottom = 6.dp))
    }
    Column {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val r = CornerRadius(8.dp.toPx()); val zero = size.width * (IN_KW / (IN_KW + OUT_KW)).toFloat()
            drawRoundRect(Color.White.copy(alpha = .11f), cornerRadius = r)
            val w = (abs(kw ?: 0.0) / (IN_KW + OUT_KW) * size.width).toFloat()
            if (back) { val x = max(0f, zero - w); drawRoundRect(Green, Offset(x, 0f), Size(zero - x, size.height), r) }
            else if (kw != null && kw >= 1) drawRoundRect(Blue, Offset(zero, 0f), Size(min(w, size.width - zero), size.height), r)
            drawRect(Color.White, Offset(zero - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
        }
        Row(Modifier.padding(top = 6.dp)) {
            Text("Regen", color = Green, fontSize = 13.sp, modifier = Modifier.weight(1f)); Text("Power", color = Blue, fontSize = 13.sp)
        }
    }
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
