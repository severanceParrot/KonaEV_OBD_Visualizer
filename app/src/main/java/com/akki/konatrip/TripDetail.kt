package com.akki.konatrip

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private fun List<Sample>.vals(f: (Sample) -> Double) = map(f).filter { !it.isNaN() }
private fun List<Double>.firstOr() = firstOrNull() ?: Double.NaN
private fun List<Double>.lastOr() = lastOrNull() ?: Double.NaN

/** kWh/100km around sample [i], smoothed over ~10 s. */
private fun instPer100(s: List<Sample>, i: Int): Double {
    val w = s.subList(max(0, i - 5), min(s.size, i + 5))
    val kw = w.vals { it.kw }.average(); val kmh = w.vals { it.kmh }.average()
    return if (kmh > 5) kw / kmh * 100 else Double.NaN
}

/** Per-sample distance (km) and energy (kWh) from the start, used as the x axis and for running averages. */
internal class TripSeries(val s: List<Sample>) {
    val km: DoubleArray
    val kwh: DoubleArray
    init {
        km = DoubleArray(s.size); kwh = DoubleArray(s.size)
        var d = 0.0; var e = 0.0; var prev: Sample? = null
        for (i in s.indices) {
            val x = s[i]
            if (i > 0) {
                val dt = (x.t - s[i - 1].t) / 1000.0
                if (dt in 0.0..10.0 && !x.kw.isNaN()) e += x.kw * dt / 3600
            }
            if (!x.lat.isNaN()) { prev?.let { d += distKm(it, x) }; prev = x }
            km[i] = d; kwh[i] = e
        }
    }
    val totalKm = km.lastOrNull() ?: 0.0
    /** Distance on the x axis when GPS worked, otherwise minutes. */
    val byKm = totalKm >= 0.5
    val x = DoubleArray(s.size) { if (byKm) Units.d(km[it]) else (s[it].t - s.first().t) / 60000.0 }

    private fun idx(v: Double): Int { var lo = 0; var hi = x.size - 1; while (lo < hi) { val m = (lo + hi) / 2; if (x[m] < v) lo = m + 1 else hi = m }; return lo }

    /** [f] averaged over [n] equal slices of the x axis: smooth, and comparable between charts. */
    fun binned(n: Int = 160, f: (Sample) -> Double): List<Double> {
        val end = x.lastOrNull() ?: return emptyList()
        return List(n) { b ->
            val a = idx(end * b / n); val z = max(a + 1, idx(end * (b + 1) / n))
            s.subList(a, min(z, s.size)).map(f).filter { !it.isNaN() }.average()
        }
    }

    /** kWh/100km for each ~1 km stretch. */
    fun efficiencyBars(): List<Double> {
        if (!byKm) return emptyList()
        val n = totalKm.roundToInt().coerceIn(6, 40); val end = x.last()
        return List(n) { b ->
            val a = idx(end * b / n); val z = idx(end * (b + 1) / n)
            val dk = km[z] - km[a]
            if (dk > 0.05) (kwh[z] - kwh[a]) / dk * 100 else Double.NaN
        }
    }

    /** Replay position (0..1 of samples) for a point [frac] along the x axis. */
    fun posAt(frac: Float): Float = if (x.size < 2) 0f else idx((x.last()) * frac).toFloat() / (x.size - 1)
    val xMax get() = x.lastOrNull()?.takeIf { it > 0 } ?: 1.0
    val xUnit get() = if (byKm) Units.dU else "min"

    fun cursor(i: Int) = ((x.getOrNull(i) ?: 0.0) / max(1e-9, x.lastOrNull() ?: 1.0)).toFloat()
}

@Composable
fun TripDetail(t: TripSummary, startTab: Int = 0, back: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember(t.id) { TripStore.samples(ctx, t.id) }
    val ts = remember(s) { TripSeries(s) }
    val usual = remember { allPer100(TripStore.list(ctx)) }
    val places by produceState<Pair<String, String>?>(null, t.id) { value = withContext(Dispatchers.IO) { TripStore.places(ctx, t.id) } }
    var pos by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(false) }
    var speedX by remember { mutableIntStateOf(30) }
    var confirm by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var tab by rememberSaveable(t.id) { mutableIntStateOf(startTab) }

    LaunchedEffect(playing, speedX) {
        if (!playing || s.size < 2) return@LaunchedEffect
        val durMs = max(1L, s.last().t - s.first().t).toFloat()
        if (pos >= 1f) pos = 0f
        var last = withFrameMillis { it }
        while (pos < 1f) {
            val now = withFrameMillis { it }
            pos = min(1f, pos + (now - last) * speedX / durMs)
            last = now
        }
        playing = false
    }

    val i = if (s.isEmpty()) 0 else ((s.size - 1) * pos).roundToInt()
    val cur = s.getOrNull(i)
    val gpsAt = remember(i, s) { (i downTo 0).firstOrNull { !s[it].lat.isNaN() }?.let { s[it] } }
    val c = if (playing || pos > 0f) ts.cursor(i) else null

    Screen(cover = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text("‹ Trips", color = Ink, fontSize = 16.sp) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { export = true }) { Text("Export", color = Ink) }
            TextButton(onClick = { confirm = true }) { Text("Delete", color = Red) }
        }
        Header(places?.let { (a, b) -> if (a == b) "Around $a" else "$a to $b" } ?: partOfDay(t.start),
            "${dayLabel(t.start)}, ${hm(t.start)} to ${hm(t.end)}")
        Segments(listOf("Overview", "Analysis", "Graphs", "Data"), tab) { tab = it }
        val scrub: (Float) -> Unit = { fx -> playing = false; pos = ts.posAt(fx) }
        if (s.size < 2) { Panel { Note("The readings of this trip are missing.") }; return@Screen }
        when (tab) { 1 -> { TripAnalysis(s, ts, t, c, scrub); return@Screen }; 2 -> { Graphs(s, ts, t, cur, c, scrub); return@Screen }; 3 -> { AllData(s, ts, t); return@Screen } }

        // ---- Hero: the one number that matters, with context ----
        Panel {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(Units.ef(t.per100), color = Ink, fontSize = 52.sp, fontWeight = FontWeight.Light)
                Text(" ${Units.eU}", color = Dim, fontSize = 15.sp, modifier = Modifier.padding(bottom = 8.dp))
            }
            vsUsual(t.per100, usual)?.let { (txt, _) -> Note(txt) }
            Row {
                Stat("Distance", f(Units.d(t.km)), Units.dU, Modifier.weight(1f))
                Stat("Time", durFmt(t.minutes), "", Modifier.weight(1f))
                Stat("Energy", f(t.kwh, 1), "kWh", Modifier.weight(1f))
            }
            Row {
                Stat("Battery used", f(t.socStart - t.socEnd, 0), "%", Modifier.weight(1f))
                Stat("Avg speed", f(Units.spd(t.avgKmh), 0), Units.sU, Modifier.weight(1f))
                // what this trip cost at home, with ~10% charging losses
                Stat("Cost", "₹" + f(t.kwh * Prefs.tariff(ctx) * 1.1, 0), "", Modifier.weight(1f))
            }
        }

        // ---- Map + replay ----
        TripMap(s, gpsAt, Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(24.dp)))
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(Ink).clickable { playing = !playing }, contentAlignment = Alignment.Center) {
                    Text(if (playing) "❚❚" else "▶", color = Bg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(cur?.let { SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(it.t)) } ?: "–", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Note(if (cur == null) "" else "Replay the trip · ${durFmt((cur.t - s.first().t) / 60000.0)} in")
                }
            }
            Slider(value = pos, onValueChange = { playing = false; pos = it },
                colors = SliderDefaults.colors(thumbColor = Ink, activeTrackColor = Ink, inactiveTrackColor = Edge))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Note("Replay speed  ")
                listOf(10, 30, 60, 120).forEach { x -> Chip("${x}×", if (x == speedX) Ink else Dim, Modifier.clickable { speedX = x }) }
            }
            if (cur != null) {
                val km = ts.km[i]; val kwh = ts.kwh[i]
                val avg = if (km >= 1) kwh / km * 100 else Double.NaN
                val kmh = s.subList(max(0, i - 5), min(s.size, i + 6)).vals { it.kmh }.average()
                Row {
                    Stat("Speed", f(Units.spd(kmh), 0), Units.sU, Modifier.weight(1f))
                    Stat("Battery", f(cur.soc, 0), "%", Modifier.weight(1f))
                    Stat("Energy so far", f(kwh, 2), "kWh", Modifier.weight(1f))
                }
            }
        }

        Panel("Conditions") {
            val v = remember(s) { listOf<(Sample) -> Double>({ it.outC }, { it.inC }, { it.battC }, { it.psi }).map { g -> s.vals(g).let { if (it.isEmpty()) null else Triple(it.first(), it.average(), it.last()) } } }
            fun span(i: Int, show: (Double) -> String) = v[i]?.let { (a, _, b) -> if (show(a) == show(b)) show(a) else "${show(a)} to ${show(b)}" } ?: "–"
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Stat("Outside", span(0) { Units.deg(it) }, "", Modifier.weight(1f), tempColor(v[0]?.second)); Stat("Inside", span(1) { Units.deg(it) }, "", Modifier.weight(1f), tempColor(v[1]?.second)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Stat("Battery", span(2) { Units.deg(it) }, "", Modifier.weight(1f), tempColor(v[2]?.second)); Stat("Tyres", span(3) { Units.pf(it) }, Units.pU, Modifier.weight(1f)) }
            Text("See them through the trip", color = Blue, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { tab = 1 }.padding(vertical = 4.dp))
        }

        // ---- Driving style ----
        Panel("Driving style") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StyleGauge(t.score, Modifier.size(140.dp, 84.dp))
                Column(Modifier.padding(start = 16.dp)) {
                    Text(styleLabel(t.score), color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Note("${t.score} of 100")
                }
            }
            Note("100 means very gentle. The score drops with hard acceleration (${t.hardAccel} this trip), hard braking (${t.hardBrake}), time spent pushing hard on the pedal or brakes, and time above 110 km/h (${(t.fastShare * 100).roundToInt()}%).")
            val notes = tips(t).map { Ink to it } + insights(t, s)
            if (notes.isNotEmpty()) Text("What affected this trip", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            notes.forEach { (dot, text) ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 8.dp).size(8.dp).clip(CircleShape).background(dot))
                    Text(text, color = Ink, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }

        // ---- Graphs that tell a story (tap or drag on any graph to move the replay) ----
        val bars = remember(ts) { ts.efficiencyBars() }
        if (bars.isNotEmpty()) Panel("Energy use along the way") {
            Note("kWh/100km for each stretch of road (bars stay in kWh/100km so regen can go below zero).")
            EnergyBars(bars, t.per100, Units.d(ts.totalKm), c, scrub)
            val ok = bars.filter { !it.isNaN() }
            StatLine("Worst stretch" to "${f(ok.maxOrNull())} kWh/100", "Regen" to "${f(t.regenKwh, 2)} kWh",
                "Regen as range" to Units.df(t.regenKwh / t.per100 * 100))
        }
    }
    if (export) AlertDialog(
        onDismissRequest = { export = false }, containerColor = CardC,
        title = { Text("Export this trip") },
        text = { Text("Spreadsheet: one table with a row a second, for Excel, Google Sheets or another app.\n\nFull data: every reading as it was logged, about three a second, as JSON with each column explained.", color = Soft) },
        confirmButton = { TextButton({ export = false; runCatching { TripExport.shareTripCsv(ctx, t) } }) { Text("Spreadsheet") } },
        dismissButton = { TextButton({ export = false; runCatching { TripExport.shareTrip(ctx, t) } }) { Text("Full data") } },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete this trip?") },
        confirmButton = { TextButton(onClick = { TripStore.delete(ctx, t.id); confirm = false; back() }) { Text("Delete", color = Red) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep") } },
    )
}

/** Plain-language observations about the trip. */
private fun insights(t: TripSummary, s: List<Sample>): List<Pair<Color, String>> = buildList {
    if (t.climbM + t.descentM > 20) add(Dim to "You climbed ${t.climbM.roundToInt()} m and came down ${t.descentM.roundToInt()} m. Climbs cost energy; descents give some back through regen.")
    val temp = s.vals { it.battC }
    if (temp.isNotEmpty()) {
        val lo = temp.min().roundToInt(); val hi = temp.max().roundToInt()
        if (hi > 40) add(Amber to "The battery reached ${Units.deg(hi.toDouble())}, which is warm; the car may limit power to protect it.")
    }
}


@Composable
fun StyleGauge(score: Int, modifier: Modifier) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(score) { a.animateTo(score / 100f, tween(1000)) }
    Canvas(modifier) {
        val sw = 14.dp.toPx(); val d = min(size.width, size.height * 2) - sw
        val tl = Offset((size.width - d) / 2, sw / 2)
        listOf(0f to Edge, 65f to Edge, 85f to Edge).forEachIndexed { k, (from, col) ->
            val to = listOf(65f, 85f, 100f)[k]
            drawArc(col.copy(alpha = .25f), 180f + from * 1.8f, (to - from) * 1.8f, false, tl, Size(d, d), style = Stroke(sw))
        }
        drawArc(Blue, 180f, 180f * a.value, false, tl, Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
    }
}

@Composable
fun TripMap(s: List<Sample>, at: Sample?, modifier: Modifier) {
    val pts = remember(s) { s.filter { !it.lat.isNaN() } }
    if (pts.size < 2) { Box(modifier.background(CardC), contentAlignment = Alignment.Center) { Note("No GPS track for this trip") }; return }
    AndroidView(modifier = modifier, onRelease = { it.onDetach() }, factory = { c ->
        MapView(c).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            // dark grey map: greyscale, then invert and dim
            overlayManager.tilesOverlay.setColorFilter(android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(floatArrayOf(
                -.21f, -.72f, -.07f, 0f, 255f,
                -.21f, -.72f, -.07f, 0f, 255f,
                -.21f, -.72f, -.07f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f,
            )).apply { postConcat(android.graphics.ColorMatrix().apply { setScale(.7f, .7f, .7f, 1f) }) }))
            // Colour each stretch by smoothed consumption, in 2 kWh/100km steps
            var line: Polyline? = null
            var lineColor = 0
            for (i in 1 until pts.size) {
                val per100 = instPer100(pts, i)
                val col = consColor(if (per100.isNaN()) per100 else (per100 / 2).roundToInt() * 2.0).toArgb()
                val l = line?.takeIf { lineColor == col } ?: Polyline(this).also { p ->
                    p.outlinePaint.color = col
                    p.outlinePaint.strokeWidth = 12f
                    p.outlinePaint.strokeCap = Paint.Cap.ROUND
                    p.addPoint(GeoPoint(pts[i - 1].lat, pts[i - 1].lon))
                    overlays.add(p); line = p; lineColor = col
                }
                l.addPoint(GeoPoint(pts[i].lat, pts[i].lon))
            }
            // Start / end pins and the replay car
            fun dot(fill: Int, ring: Int, px: Int) = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(fill); setStroke(px / 6, ring); setSize(px, px)
            }
            listOf(pts.first() to Dim, pts.last() to Ink).forEach { (p, col) ->
                overlays.add(Marker(this).apply {
                    position = GeoPoint(p.lat, p.lon); icon = dot(col.toArgb(), Bg.toArgb(), 36)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); setInfoWindow(null)
                })
            }
            val car = Marker(this).apply {
                icon = dot(Ink.toArgb(), Bg.toArgb(), 52)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); setInfoWindow(null)
                position = GeoPoint(pts.first().lat, pts.first().lon)
            }
            overlays.add(car)
            tag = car
            val box = BoundingBox.fromGeoPoints(pts.map { GeoPoint(it.lat, it.lon) }).increaseByScale(1.25f)
            addOnFirstLayoutListener { _, _, _, _, _ -> zoomToBoundingBox(box, false) }
        }
    }, update = { map ->
        if (at != null) { (map.tag as Marker).position = GeoPoint(at.lat, at.lon); map.invalidate() }
    })
}

/** Every reading over the trip, one graph each on the same axis. Touch any graph and all of them show that moment. */
@Composable
private fun Graphs(s: List<Sample>, ts: TripSeries, t: TripSummary, cur: Sample?, c: Float?, scrub: (Float) -> Unit) {
    @Composable fun line(f: (Sample) -> Double) = remember(ts) { ts.binned(f = f) }
    @Composable fun graph(title: String, unit: String, vararg series: Series, digits: Int = 0, floor: Double? = null, band: Pair<List<Double>, List<Double>>? = null, note: String? = null) {
        if (series.all { x -> x.v.count { !it.isNaN() } < 2 }) return // the car didn't send it on this trip
        Panel(title) { TripChart(series.toList(), unit, ts.xMax, ts.xUnit, c, scrub, digits = digits, band = band, yFloor = floor, height = 140.dp); note?.let { Note(it) } }
    }
    val temp = { v: Double -> Units.t(v) }
    val wheels = listOf("FL" to Blue, "FR" to Green, "RL" to Amber, "RR" to Violet) // short, so four values fit beside the unit
    Note(if (c == null || cur == null) "Touch any graph to see that moment on all of them." else "At ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(cur.t))}. Drag along any graph to move.")
    Section("Driving")
    graph("Speed", Units.sU, Series(line { Units.spd(it.kmh) }, Blue), floor = 0.0)
    graph("Power", "kW", Series(line { it.kw }, Blue), digits = 1, note = "Below zero, braking is charging the battery.")
    graph("Height above sea level", "m", Series(line { it.alt }, Soft), note = "${t.climbM.roundToInt()} m up and ${t.descentM.roundToInt()} m down, from the phone's GPS.")
    Section("Temperatures")
    graph("Outside and cabin temperature", Units.tU, Series(line { temp(it.outC) }, Amber, "Outside"), Series(line { temp(it.inC) }, Blue, "Cabin"), digits = 1)
    graph("Battery temperature", Units.tU, Series(line { temp((it.battC + it.battMinC) / 2) }, Green, "Battery"), Series(line { temp(it.inletC) }, Dim, "Coolant", dashed = true),
        band = line { temp(it.battMinC) } to line { temp(it.battC) }, digits = 1, note = "The band runs from the coolest to the warmest module.")
    Section("Battery")
    graph("Battery level", "%", Series(line { it.soc }, Green, "On the dash"), Series(line { it.socBms }, Soft, "Real", dashed = true), digits = 1)
    graph("Lowest and highest cell", "V", Series(line { it.cellMax }, Green, "Highest"), Series(line { it.cellMin }, Amber, "Lowest"), digits = 2)
    graph("Gap between cells", "mV", Series(line { (it.cellMax - it.cellMin) * 1000 }, Green), floor = 0.0, note = "Widens under hard acceleration and closes again when you ease off.")
    graph("Pack voltage", "V", Series(line { it.volt }, Green))
    graph("Pack current", "A", Series(line { it.amp }, Green))
    graph("Allowed power", "kW", Series(line { it.maxPowerKw }, Blue, "Out"), Series(line { it.maxRegenKw }, Green, "Back in"), note = "The most the battery lets the car draw and take back. Falls when it is cold, hot, nearly full or nearly empty.")
    Section("Tyres and 12 V")
    graph("Tyre pressure", Units.pU, *wheels.mapIndexed { i, (w, col) -> Series(line { Units.p(it.tp[i]) }, col, w) }.toTypedArray(), digits = 1)
    graph("Tyre temperature", Units.tU, *wheels.mapIndexed { i, (w, col) -> Series(line { temp(it.tt[i]) }, col, w) }.toTypedArray(),
        note = "FL is front left, RR rear right. Tyres gain about 1 psi for every 5 to 6 °C.")
    graph("12 V battery", "V", Series(line { it.auxV }, Soft), digits = 1)
}

/** Every reading on a line of its own: its average, its low and high, where it began and ended, and its shape over the trip. */
@Composable
private fun AllData(s: List<Sample>, ts: TripSeries, t: TripSummary) {
    val groups = remember(ts) {
        listOf(
            Group("Drive", Icons24.ROUTE, Blue, listOf(Reading5("Speed", Units.sU, 0) { Units.spd(it.kmh) }, Reading5("Power", "kW", 1) { it.kw }, Reading5("Height", "m", 0) { it.alt })),
            Group("Battery", Icons24.CELL, Green, listOf(Reading5("Level on the dash", "%", 1) { it.soc }, Reading5("Real level", "%", 1) { it.socBms }, Reading5("Voltage", "V", 0) { it.volt }, Reading5("Current", "A", 0) { it.amp },
                Reading5("Lowest cell", "V", 2) { it.cellMin }, Reading5("Highest cell", "V", 2) { it.cellMax }, Reading5("12 V battery", "V", 1) { it.auxV }, Reading5("Can give", "kW", 0) { it.maxPowerKw }, Reading5("Can take back", "kW", 0) { it.maxRegenKw })),
            Group("Temperatures", Icons24.TEMP, Amber, listOf(Reading5("Outside", Units.tU, 0) { Units.t(it.outC) }, Reading5("Cabin", Units.tU, 0) { Units.t(it.inC) }, Reading5("Battery, coolest", Units.tU, 0) { Units.t(it.battMinC) },
                Reading5("Battery, warmest", Units.tU, 0) { Units.t(it.battC) }, Reading5("Battery coolant", Units.tU, 0) { Units.t(it.inletC) })),
            Group("Tyre pressure", Icons24.TYRE, Violet, WHEELS.mapIndexed { i, w -> Reading5(w, Units.pU, 1) { x -> Units.p(x.tp[i]) } }),
            Group("Tyre temperature", Icons24.TYRE, Violet, WHEELS.mapIndexed { i, w -> Reading5(w, Units.tU, 0) { x -> Units.t(x.tt[i]) } }),
        ).map { g -> g to g.of.map { Triple(it, s.vals(it.f), ts.binned(48, it.f)) } }
    }
    groups.forEach { (g, l) ->
        val have = l.filter { it.second.isNotEmpty() }; if (have.isEmpty()) return@forEach
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(g.tint, .2f)).padding(20.dp)) {
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ico(g.icon, g.tint, 22.dp); Text(g.name, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp)) }
            have.forEachIndexed { i, (r, v, line) ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .07f)))
                fun n(x: Double) = f(x, r.digits)
                Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, color = Ink, fontSize = 15.sp, lineHeight = 20.sp)
                        if (n(v.min()) == n(v.max())) Text("Steady all trip", color = Dim, fontSize = 13.sp, lineHeight = 18.sp)
                        else { Text("Low ${n(v.min())}, high ${n(v.max())}", color = Soft, fontSize = 13.sp, lineHeight = 18.sp); Text("Start ${n(v.first())}, end ${n(v.last())}", color = Dim, fontSize = 13.sp, lineHeight = 18.sp) }
                    }
                    Spark(line, g.tint, Modifier.size(84.dp, 36.dp))
                    Row(Modifier.width(88.dp), Arrangement.End, Alignment.Bottom) {
                        Text(n(v.average()), color = Ink, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                        Text(" ${r.unit}", color = Dim, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                    }
                }
            }
        }
    }
    val none = groups.flatMap { (g, l) -> if (l.all { it.second.isEmpty() }) listOf(g.name) else l.filter { it.second.isEmpty() }.map { it.first.name } }
    if (none.isNotEmpty()) Note("Not read on this trip: ${none.joinToString().lowercase()}.")
    Note("The big figure is the average, the line is the whole trip. ${s.size} readings over ${durFmt(t.minutes)}; Export gives you every one of them.")
}
private class Group(val name: String, val icon: String, val tint: Color, val of: List<Reading5>)
private class Reading5(val name: String, val unit: String, val digits: Int, val f: (Sample) -> Double)
