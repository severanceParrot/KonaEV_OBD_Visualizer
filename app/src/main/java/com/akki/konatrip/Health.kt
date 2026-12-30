package com.akki.konatrip

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.roundToInt

private data class Check(val name: String, val value: String, val verdict: String, val color: Color)

/** How the car is: the battery, tyres, charging, the 90 cells and how they drift, temperatures and the 12 V battery. */
@Composable
fun HealthScreen(s: LiveState, car: CarData, savedAt: Long, go: (Page) -> Unit = {}) = Screen(hero = 312, title = "Health") {
    val read = if (s.running && s.car.socBms != null) "Live from your car" else if (savedAt == 0L) "" else "Read ${agoFmt(savedAt)}"
    if (car.socBms == null && car.soh == null) {
        Lead("Nothing read yet.", "Connect to the car once, and its health, cells and temperatures appear here and stay.")
        HealthCards(s, car, go)
        return@Screen
    }
    Lead(car.soh?.let { "${f(it)}% of new. ${sohVerdict(it)}." } ?: "Health not read yet.", car.soh?.let { "Holds about ${f(it / 100 * CAPACITY_KWH)} of ${f(CAPACITY_KWH)} kWh. $read." } ?: read)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val per100 = remember { recentPer100(TripStore.listCached(ctx)) }
    Row(Modifier.padding(start = 4.dp)) {
        Stat("Full range", "${Units.d(kwhLeft(100.0, car.soh) / per100 * 100).roundToInt()}", Units.dU, Modifier.weight(1f))
        Stat("Pack", battRange(car.battMinC, car.battMaxC), "", Modifier.weight(1f))
        Stat("12 V battery", f(car.auxV), "V", Modifier.weight(1f))
    }

    HealthCards(s, car, go)

    Section("Battery")
    val cells = car.cells.filterNotNull()
    val gap = car.cellMaxV?.let { a -> car.cellMinV?.let { ((a - it) * 1000).roundToInt() } }
    if (!Cars.now.sendsAll) Panel("Cells") {
        Row {
            Stat("Lowest" + (car.cellMinNo?.let { ", #$it" } ?: ""), car.cellMinV?.let { "%.3f".format(it) } ?: "–", "V", Modifier.weight(1f))
            Stat("Highest" + (car.cellMaxNo?.let { ", #$it" } ?: ""), car.cellMaxV?.let { "%.3f".format(it) } ?: "–", "V", Modifier.weight(1f))
            Stat("Apart", gap?.toString() ?: "–", "mV", Modifier.weight(1f), color = if ((gap ?: 0) > 40) Amber else Ink)
        }
        Note("The ${Cars.now.short} sends only its lowest and highest cell. The gap means most near 100%, where this kind of battery shows its differences.")
    }
    else Panel(if (cells.size < 10) "Cells" else "All ${cells.size} cells") {
        if (cells.size < 10) Note("They appear about 30 seconds after connecting.")
        else {
            CellMap(car.cells, ripple = true)
            val lo = car.cells.indexOfFirst { it == cells.min() } + 1; val hi = car.cells.indexOfFirst { it == cells.max() } + 1
            if (cells.min() == cells.max()) Stat("Every cell", "%.2f".format(cells.min()), "V", Modifier.fillMaxWidth())
            else Row {
                Stat("Lowest, #$lo", "%.2f".format(cells.min()), "V", Modifier.weight(1f))
                Stat("Highest, #$hi", "%.2f".format(cells.max()), "V", Modifier.weight(1f))
                Stat("Apart", "${((cells.max() - cells.min()) * 1000).roundToInt()}", "mV", Modifier.weight(1f), color = if (cells.max() - cells.min() > .0405) Amber else Ink)
            }
            Note("Brighter green is above the average, orange well below it.")
        }
    }
    Panel("Checks") {
        checks(car).forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(c.color))
                Column(Modifier.padding(start = 12.dp).weight(1f)) { Text(c.name, color = Ink, fontSize = 15.sp); Note(c.value) }
                Text(c.verdict, color = c.color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    BatteryTrends(car)

    // Temperatures
    Panel("Temperatures") { InsideOutside(car) }

    // Lifetime. CED/CEC count everything the battery ever gave out / took in (plug and regen alike), so
    // CED − CEC is just the charge level change. They count from when the pack was new, which may not match the odometer.
    if (car.cedKwh != null || Cars.now.sendsAll) Panel("Lifetime") {
        val out = car.cedKwh
        Row {
            Stat("Battery cycles", out?.let { "%,d".format((it / CAPACITY_KWH).roundToInt()) } ?: "–", "full", Modifier.weight(1f))
            Stat("Time switched on", car.opHours?.let { "%,d".format(it.roundToInt()) } ?: "–", "h", Modifier.weight(1f))
        }
        Row {
            Stat("Energy out", out?.let { f(it / 1000, 1) } ?: "–", "MWh", Modifier.weight(1f))
            Stat("Energy in", car.cecKwh?.let { f(it / 1000, 1) } ?: "–", "MWh", Modifier.weight(1f))
        }
    }

    Spacer(Modifier.height(4.dp))
}

/** The tyres' pressures and the last charge, each opening its own page. */
@Composable
private fun HealthCards(s: LiveState, car: CarData, go: (Page) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (Cars.now.sendsAll) HomeCard("Tyres", if (car.tyres?.any { it.first < LOW_PSI } == true) Amber else Green, Modifier.weight(1f), { go(Page.TYRES) }) {
        val t = car.tyres
        Row(Modifier.fillMaxWidth().height(120.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun side(a: Int, b: Int, end: Boolean) = Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(24.dp), horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
                listOf(a, b).forEach { i -> Text(Units.pf(t?.get(i)?.first), color = if ((t?.get(i)?.first ?: 99.0) < LOW_PSI) Amber else Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }
            }
            side(0, 2, false)
            val top = remember { ctx.assets.open("${Cars.now.stage}/top.webp").use { android.graphics.BitmapFactory.decodeStream(it) }.asImageBitmap() }
            androidx.compose.foundation.Image(top, null, Modifier.height(112.dp))
            side(1, 3, true)
        }
    }
    HomeCard("Charging", Green, Modifier.weight(1f), { go(Page.CHARGE) }) {
        val c = remember(s.charge == null) { ChargeLog.list(ctx) }.firstOrNull()
        Figure(c?.let { "+${(it.socTo - it.socFrom).roundToInt()}" } ?: "–", if (c == null) "" else "%", c?.let { "${f(it.kwh)} kWh, ${agoFmt(it.end)}" } ?: "None logged yet")
        Spacer(Modifier.weight(1f))
        if (c != null) Canvas(Modifier.fillMaxWidth().height(24.dp)) {
            val r = CornerRadius(8.dp.toPx()); drawRoundRect(Color.White.copy(alpha = .07f), cornerRadius = r)
            run { val x = size.width * (c.socFrom / 100).toFloat(); val w = size.width * ((c.socTo - c.socFrom) / 100).toFloat()
                drawRoundRect(c.tint.copy(alpha = .28f), size = Size(x + w, size.height), cornerRadius = r)
                drawRoundRect(c.tint, Offset(x, 0f), Size(w, size.height), r) }
        }
    }
}

private fun checks(c: CarData): List<Check> {
    val cells = c.cells.filterNotNull()
    val spread = if (cells.size > 10) (cells.max() - cells.min()) * 1000 else c.cellMaxV?.let { a -> c.cellMinV?.let { (a - it) * 1000 } }
    val aux = c.auxV
    return listOf(
        Check("Cell balance", spread?.let { "${it.roundToInt()} mV between highest and lowest cell" } ?: "–",
            when { spread == null -> "–"; spread < 20 -> "Excellent"; spread < 40 -> "Good"; spread < 80 -> "Fair"; else -> "Check" },
            when { spread == null -> Dim; spread < 40 -> Accent; spread < 80 -> Amber; else -> Red }),
        Check("Battery temperature", battRange(c.battMinC, c.battMaxC),
            when { c.battMaxC == null -> "–"; c.battMaxC > 40 -> "Warm"; (c.battMinC ?: 20) < 10 -> "Cold"; else -> "Optimal" },
            when { c.battMaxC == null -> Dim; c.battMaxC > 40 || (c.battMinC ?: 20) < 10 -> Amber; else -> Accent }),
        Check("12 V battery", aux?.let { "${f(it)} V" } ?: "–",
            when { aux == null -> "–"; aux >= 13.2 -> "Charging"; aux >= 12.4 -> "Healthy"; aux >= 12.0 -> "Low-ish"; else -> "Low" },
            when { aux == null -> Dim; aux >= 12.4 -> Accent; aux >= 12.0 -> Amber; else -> Red }),
    )
}

@Composable
fun CellMap(cells: List<Double?>, ripple: Boolean = false, aspect: Float? = null) {
    val v = cells.filterNotNull(); val mean = v.average()
    val lo = v.min(); val hi = v.max()
    val cols = 15; val rows = ceil(v.size / cols.toDouble()).toInt()
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(if (ripple) 1600 else 900)) }
    Canvas(Modifier.fillMaxWidth().aspectRatio(aspect ?: (cols / rows.toFloat() * 0.9f))) {
        val w = size.width / cols; val h = size.height / rows
        v.forEachIndexed { i, x ->
            val dev = ((x - mean) * 1000 / 25).toFloat().coerceIn(-1f, 1f) // ±25 mV = full colour
            // the pack's own green: bright above the average, deep below it, orange when well below
            val col = if (dev < -.8f) Amber else lerp(Color(0xFF16815B), Color(0xFF5CFFC0), (dev + .8f) / 1.8f)
            val tl = Offset((i % cols) * w + w * .1f, (i / cols) * h + h * .1f)
            val shown = ripple || (a.value * v.size) > i
            // ripple: a bright wave sweeps across the columns once, then settles to the real colours
            val wave = if (ripple) (1f - kotlin.math.abs(a.value * (cols + 4) - 2 - i % cols) / 2f).coerceIn(0f, 1f) else 0f
            drawRoundRect(if (!shown) Edge else lerp(col, Color.White, wave), tl, Size(w * .8f, h * .8f), CornerRadius(if (ripple) 3f else 6f))
            if (lo != hi && x == lo && aspect == null) drawRoundRect(Ink, tl, Size(w * .8f, h * .8f), CornerRadius(6f), style = Stroke(3f))
        }
    }
}

/** Four square tiles: inside, outside, battery, coolant. Just the numbers; amber only when the battery is too hot or cold. */
@Composable
private fun InsideOutside(car: CarData) {
    val lo = car.battMinC; val hi = car.battMaxC
    val batt = battRange(lo, hi)
    val battBad = (hi ?: 20) > 40 || (lo ?: 20) < 10
    val d = car.indoorC?.let { i -> car.outdoorC?.let { i - it } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (Cars.now.sendsAll) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TempTile("Inside", Units.deg(car.indoorC),
                d?.let { if (it <= -2) "${Units.dt(-it).roundToInt()}° cooler than out" else if (it >= 2) "${Units.dt(it).roundToInt()}° warmer than out" else "Same as outside" }, Ink, car.indoorC, Modifier.weight(1f))
            TempTile("Outside", Units.deg(car.outdoorC), null, Ink, car.outdoorC, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TempTile("Battery", batt, when { lo == null || hi == null -> null; battBad && (hi ?: 0) > 40 -> "Warm"; battBad -> "Cold"; else -> "Ideal" },
                if (battBad) Amber else Ink, hi?.toDouble(), Modifier.weight(1f))
            TempTile("Coolant", Units.deg(car.inletC?.toDouble()), null, Ink, car.inletC?.toDouble(), Modifier.weight(1f))
        }
    }
    if (car.moduleTemps.distinct().size > 1) Note("Modules  " + car.moduleTemps.joinToString("  ·  ") { Units.deg(it.toDouble()) })
}

@Composable
private fun TempTile(label: String, value: String, sub: String?, color: Color, c: Double?, modifier: Modifier) = Column(
    modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(tempColor(c).copy(alpha = .2f)).padding(16.dp),
) {
    Text(label, color = Soft, fontSize = 13.sp)
    // a range like "27–28°" is too wide for 44 sp in a tile and wrapped onto itself
    Text(value, color = color, fontSize = if (value.length > 4) 30.sp else 38.sp, lineHeight = 44.sp, maxLines = 1, softWrap = false)
    Text(sub ?: " ", color = Soft, fontSize = 13.sp, maxLines = 1)
}

/** Blue when cold, green when mild, orange when hot. */
fun tempColor(c: Double?) = when { c == null -> Dim; c < 24 -> lerp(Blue, Green, ((c - 5) / 19).coerceIn(0.0, 1.0).toFloat()); else -> lerp(Green, Amber, ((c - 24) / 12).coerceIn(0.0, 1.0).toFloat()) }
