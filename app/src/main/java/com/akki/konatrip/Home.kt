package com.akki.konatrip

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer

import kotlinx.coroutines.delay
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.FastOutSlowInEasing
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.layout.width
import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.TextButton
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Last known car state, so the app still shows the car when it's parked and the dongle is asleep. */
object CarStore {
    private fun p(c: Context) = c.getSharedPreferences("car", Context.MODE_PRIVATE)

    fun save(c: Context, d: CarData) = p(c).edit().apply {
        putLong("t", System.currentTimeMillis())
        fun put(k: String, v: Number?) { if (v != null) putFloat(k, v.toFloat()) }
        put("socD", d.socDisplay); put("socB", d.socBms); put("soh", d.soh); put("v", d.voltage); put("aux", d.auxV)
        put("bmin", d.battMinC); put("bmax", d.battMaxC); put("inlet", d.inletC); put("cec", d.cecKwh); put("ced", d.cedKwh)
        put("op", d.opHours); put("odo", d.odoKm); put("in", d.indoorC); put("out", d.outdoorC)
        put("maxP", d.maxPowerKw); put("maxR", d.maxRegenKw); put("cmax", d.cellMaxV); put("cmin", d.cellMinV)
        if (d.cells.any { it != null }) putString("cells", d.cells.joinToString(",") { it?.toString() ?: "" })
        if (d.moduleTemps.isNotEmpty()) putString("mods", d.moduleTemps.joinToString(","))
        d.tyres?.let { t -> putString("tyres", t.joinToString(",") { "${it.first}:${it.second}" }) }
    }.apply()

    /** When the battery was last seen charging, and the % it reached; null until a charge was noticed. */
    fun lastCharge(c: Context): Pair<Long, Double>? = ChargeLog.last(c)?.let { it.end to it.socTo }
        ?: p(c).takeIf { it.contains("chgT") }?.let { it.getLong("chgT", 0) to it.getFloat("chgSoc", 0f).toDouble() } // noticed before 0.21

    fun savedAt(c: Context) = p(c).getLong("t", 0L)

    fun load(c: Context): CarData {
        val p = p(c)
        fun d(k: String) = if (p.contains(k)) p.getFloat(k, 0f).toDouble() else null
        fun i(k: String) = d(k)?.roundToInt()
        return CarData(
            socBms = d("socB"), socDisplay = d("socD"), soh = d("soh"), voltage = d("v"), auxV = d("aux"),
            battMinC = i("bmin"), battMaxC = i("bmax"), inletC = i("inlet"), cecKwh = d("cec"), cedKwh = d("ced"),
            opHours = d("op"), odoKm = i("odo"), indoorC = d("in"), outdoorC = d("out"), maxPowerKw = d("maxP"), maxRegenKw = d("maxR"), cellMaxV = d("cmax"), cellMinV = d("cmin"),
            cells = p.getString("cells", null)?.split(",")?.map { it.toDoubleOrNull() }?.takeIf { it.size == 96 } ?: List(96) { null },
            moduleTemps = p.getString("mods", "")!!.split(",").mapNotNull { it.toIntOrNull() },
            tyres = p.getString("tyres", null)?.split(",")?.mapNotNull { e ->
                e.split(":").takeIf { it.size == 2 }?.let { it[0].toDouble() to it[1].toInt() }
            }?.takeIf { it.size == 4 },
        )
    }
}

fun agoFmt(t: Long): String {
    if (t == 0L) return "never connected"
    val m = (System.currentTimeMillis() - t) / 60000
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
}

fun sohVerdict(soh: Double?) = when { soh == null -> "–"; soh >= 95 -> "Excellent"; soh >= 88 -> "Good"; soh >= 80 -> "Fair"; else -> "Worn" }

/**
 * The car at a glance, laid out as your phone dashboard ([Dash.phone]): by default the silver Kona with its tyre
 * pressures, charge, battery health and odometer, as it always was. Big items are whole sections; readings sit
 * two to a row. Everything animates once when the page opens, then stays still. Trips live on the Trips tab.
 */
@Composable
fun HomeScreen(s: LiveState, car: CarData, savedAt: Long, dash: List<String>? = null, onCustomise: (() -> Unit)? = null, preview: Boolean = false, goTab: (Int) -> Unit) = Column(
    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF161616), Bg), endY = 1400f)).verticalScroll(rememberScrollState()),
) {
    val ctx = LocalContext.current
    val items = dash ?: remember { Dash.phone(ctx) }
    val trips = remember(s.recording) { TripStore.list(ctx) }
    val tally by produceState<Tally?>(null, s.recording, savedAt) { value = withContext(Dispatchers.IO) { sinceCharge(ctx, car)?.first } }
    val snap = Snap(car, s, trips, tally, tariff = Prefs.tariff(ctx))
    val charging = s.charge != null
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == true && it[Manifest.permission.BLUETOOTH_CONNECT] == true) TripService.start(ctx)
    }
    val connect = {
        when {
            s.running -> TripService.stop(ctx)
            Prefs.dongle(ctx) == null -> goTab(5)
            else -> launcher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Kona", fontSize = 34.sp, fontWeight = FontWeight.Medium, color = Ink, letterSpacing = (-0.5).sp)
            Text(when {
                s.recording -> "Recording trip" + (s.trip?.let { " · ${Units.df(it.km)}" } ?: "")
                charging -> "Charging"
                !s.running && ChargeLog.last(ctx)?.let { it.live && it.end >= savedAt - 60_000 } == true -> "Was charging · ${agoFmt(savedAt)}"
                s.running && s.car.socBms != null -> "Connected"
                s.running -> "Looking for the car…"
                savedAt == 0L -> "Not connected yet"
                else -> "Parked · ${agoFmt(savedAt)}"
            }, color = Dim, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
        }
        // the dashboard designer, where it's seen: top of the Car tab
        onCustomise?.let { Text("Edit", color = Ink, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(CardC).clickable(onClick = it).padding(horizontal = 14.dp, vertical = 8.dp)) }
        BtChip(s.running, s.car.socBms != null, if (preview) ({}) else connect)
    }

    // Big items full width; readings in halves, left or right as placed
    val rows = remember(items) { Dash.rows(items) }
    rows.forEach { row -> DashRow(row, snap, trips) { goTab(3) } }
    onCustomise?.let { TextButton(onClick = it, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)) { Text("Customise dashboards", color = Dim) } }
    Spacer(Modifier.height(24.dp))
}

/** One row of a phone dashboard: a big section, a full width reading, or two halves. [still] draws the car as a plain picture (thumbnails). */
@Composable
fun DashRow(row: Dash.Line, snap: Snap, trips: List<TripSummary>, still: Boolean = false, openHealth: () -> Unit = {}) {
    val car = snap.car
    val full = row.full?.let { Widgets.get(it) }
    when (full?.id) {
        null -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(row.left, row.right).forEach { id -> Widgets.get(id ?: "")?.let { WidgetCell(it, snap, false, still, Modifier.weight(1f)) } ?: Spacer(Modifier.weight(1f)) }
        }
        "car" -> if (still) CarStill(Modifier.fillMaxWidth().height(290.dp).padding(horizontal = 8.dp))
            else CarTurntable(car.tyres, Modifier.fillMaxWidth().height(290.dp).padding(horizontal = 8.dp))
        "s.charge" -> ChargeSection(snap, trips, snap.live.charge != null)
        "s.health" -> Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = openHealth)) { HealthSection(car) }
        "s.odo" -> OdoSection(car)
        "cellmap" -> Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardC).clickable(onClick = openHealth).padding(16.dp)) {
            Text("Cell map", color = Dim, fontSize = 12.sp)
            if (car.cells.count { it != null } >= 10) { Spacer(Modifier.height(10.dp)); CellMap(car.cells, ripple = !still) }
            else Text("Shows after connecting", color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        else -> WidgetCell(full, snap, true, still, Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth())
    }
}

/** One reading on its own: a tile, or the car's picture. [wide] = full width, bigger type. */
@Composable
fun WidgetCell(w: Widget, snap: Snap, wide: Boolean, still: Boolean = false, modifier: Modifier = Modifier) {
    if (w.id != "carpic") return DashTile(w, w.read(snap), modifier, wide)
    val r = w.read(snap)
    Column(modifier.height(if (wide) 220.dp else TILE_H).clip(RoundedCornerShape(16.dp)).background(CardC).padding(top = 10.dp, bottom = 6.dp)) {
        Text(if (snap.ready) "READY" else r.value, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
        CarStill(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 6.dp))
    }
}

private val TILE_H = 112.dp

/** The car's first turntable frame, without the 120-frame turntable: for small previews. */
@Composable
fun CarStill(modifier: Modifier) {
    val ctx = LocalContext.current
    val img = remember { ctx.assets.list("car")!!.sorted().first().let { n -> ctx.assets.open("car/$n").use { BitmapFactory.decodeStream(it) }.asImageBitmap() } }
    Image(img, "Kona", modifier, contentScale = ContentScale.Fit)
}

/** Charge: a light strip filled to the battery level, range and % beside it. */
@Composable
private fun ChargeSection(snap: Snap, trips: List<TripSummary>, charging: Boolean) = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
    val ctx = LocalContext.current
    val soc = snap.soc; val range = snap.rangeKm; val s = snap.live
    val rangeAnim by animateIntAsState(range?.let { Units.d(it) }?.roundToInt() ?: 0, tween(1200), label = "range")
    Row(verticalAlignment = Alignment.Bottom) {
        Text(if (range == null) "––" else "$rangeAnim", fontSize = 56.sp, fontWeight = FontWeight.Light, color = Ink, letterSpacing = (-1).sp)
        Text(" ${Units.dU}", fontSize = 18.sp, color = Dim, modifier = Modifier.padding(bottom = 11.dp))
        Spacer(Modifier.weight(1f))
        Text(soc?.let { "${it.roundToInt()}%" } ?: "––%", fontSize = 22.sp, color = Ink, fontWeight = FontWeight.Light, modifier = Modifier.padding(bottom = 10.dp))
    }
    LightStrip(soc, charging)
    val since = CarStore.lastCharge(ctx)?.takeIf { !charging }?.let { (t, top) ->
        val after = trips.filter { it.start >= t } + listOfNotNull(s.trip?.takeIf { s.recording })
        if (after.sumOf { it.km } < 0.5) return@let null // nothing driven yet: the plain range line says more
        "Since last charge  ${Units.df(after.sumOf { it.km }, 0)} · ${f(after.sumOf { it.kwh }, 1)} kWh · ${soc?.let { (top - it).coerceAtLeast(0.0).roundToInt() } ?: "–"}% used"
    }
    Text(if (soc == null) "Connect once to read the battery level" else listOfNotNull(snap.rangeWhy, since ?: "At ${Units.ef(snap.per100)} ${Units.eU}").joinToString("\n"),
        color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
}

/** Battery health: ring and the 90 cells. */
@Composable
private fun HealthSection(car: CarData) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Ring(car.soh, if ((car.soh ?: 100.0) >= 88) Accent else Amber, Modifier.size(104.dp), small = true)
        Column(Modifier.padding(start = 18.dp).weight(1f)) {
            Text("Battery ${sohVerdict(car.soh).lowercase()}", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Note(car.soh?.let { "Holds ≈ ${f(it / 100 * CAPACITY_KWH)} of ${f(CAPACITY_KWH)} kWh" } ?: "Health appears after connecting")
            if (car.cells.count { it != null } >= 10) { Spacer(Modifier.height(10.dp)); CellMap(car.cells, ripple = true) }
        }
    }
}

/** Odometer, rolling into place, with cycles and 12 V underneath. */
@Composable
private fun OdoSection(car: CarData) = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
    Note("Odometer")
    Row(verticalAlignment = Alignment.Bottom) {
        RollingNumber(car.odoKm?.let { "%,d".format(Units.d(it.toDouble()).roundToInt()) } ?: "––", 40.sp)
        Text(" ${Units.dU}", fontSize = 16.sp, color = Dim, modifier = Modifier.padding(bottom = 8.dp))
    }
    val cycles = car.cedKwh?.let { "${(it / CAPACITY_KWH).roundToInt()} battery cycles" }
    val aux = car.auxV?.let { "12 V battery ${f(it)} V" }
    Text(listOfNotNull(cycles, aux).joinToString("  ·  "), color = if ((car.auxV ?: 13.0) < 12.2) Amber else Dim, fontSize = 13.sp)
}

/** One reading as a phone tile: label, value with unit, a level line if it has one, and a line under it. */
@Composable
fun DashTile(w: Widget, r: Reading, modifier: Modifier = Modifier, wide: Boolean = false) = Column(
    modifier.height(if (wide) 132.dp else TILE_H).clip(RoundedCornerShape(16.dp)).background(CardC).padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.SpaceBetween,
) {
    Text(w.label, color = Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row(verticalAlignment = Alignment.Bottom) {
        val big = if (wide) 44.sp else 30.sp
        Text(r.value, color = if (r.warn) Amber else Ink, fontSize = if (r.value.length > 9) big * 0.66f else if (r.value.length > 6) big * 0.8f else big,
            fontWeight = FontWeight.Light, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
        if (r.unit.isNotEmpty()) Text(" ${r.unit}", color = Dim, fontSize = if (wide) 15.sp else 13.sp, maxLines = 1, modifier = Modifier.padding(bottom = if (wide) 8.dp else 5.dp))
    }
    r.bar?.let { LightStrip(it * 100, false) }
    Text(r.sub ?: " ", color = Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Battery level as a thin line of light; a slow shimmer runs along it while charging. */
@Composable
fun LightStrip(soc: Double?, charging: Boolean) {
    val fill by animateFloatAsState(((soc ?: 0.0) / 100).toFloat().coerceIn(0f, 1f), tween(1400, easing = FastOutSlowInEasing), label = "soc")
    // only animates while charging, so a parked car's page goes fully still
    val shimmer = if (charging) rememberInfiniteTransition(label = "chg").animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "s").value else 0f
    val c = if ((soc ?: 100.0) > 15) Ink else Red
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val y = size.height / 2; val x = size.width * fill
        drawLine(Edge, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round)
        if (fill <= 0f) return@Canvas
        drawLine(c.copy(alpha = .12f), Offset(0f, y), Offset(x, y), 12.dp.toPx(), StrokeCap.Round) // glow
        drawLine(c.copy(alpha = .25f), Offset(0f, y), Offset(x, y), 6.dp.toPx(), StrokeCap.Round)
        drawLine(c, Offset(0f, y), Offset(x, y), 2.dp.toPx(), StrokeCap.Round)
        if (charging) {
            val sx = shimmer * x
            drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent), sx - 40.dp.toPx(), sx),
                Offset(maxOf(0f, sx - 40.dp.toPx()), y), Offset(sx, y), 6.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** Odometer-style number: each digit rolls up from 0 into place, left to right. */
@Composable
fun RollingNumber(text: String, size: androidx.compose.ui.unit.TextUnit) = Row {
    text.forEachIndexed { i, ch ->
        val d = ch.digitToIntOrNull()
        if (d == null) Text("$ch", fontSize = size, color = Ink, fontWeight = FontWeight.Light)
        else {
            val a = remember { Animatable(0f) }
            LaunchedEffect(d) { delay(i * 70L); a.animateTo(d.toFloat(), tween(900 + i * 60, easing = FastOutSlowInEasing)) }
            val lo = a.value.toInt(); val fr = a.value - lo
            Box(Modifier.clipToBounds()) {
                Text("8", fontSize = size, color = Color.Transparent, fontWeight = FontWeight.Light) // fixes the box size
                Text("$lo", fontSize = size, color = Ink, fontWeight = FontWeight.Light, modifier = Modifier.graphicsLayer { translationY = -fr * this.size.height })
                if (fr > 0f) Text("${(lo + 1) % 10}", fontSize = size, color = Ink, fontWeight = FontWeight.Light, modifier = Modifier.graphicsLayer { translationY = (1 - fr) * this.size.height })
            }
        }
    }
}


/** Small monochrome Bluetooth status: white when talking to the car, grey otherwise. Tap to connect or disconnect. */
@Composable
fun BtChip(running: Boolean, carAnswering: Boolean, onClick: () -> Unit) {
    val c = if (running) Ink else Dim
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(CardC).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(14.dp, 18.dp)) {
            val w = size.width; val h = size.height
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * .1f, h * .28f); lineTo(w * .9f, h * .72f); lineTo(w * .5f, h * .95f); lineTo(w * .5f, h * .05f)
                lineTo(w * .9f, h * .28f); lineTo(w * .1f, h * .72f)
            }
            drawPath(p, c, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        if (running && !carAnswering) { Spacer(Modifier.width(6.dp)); PulseDot(Dim, pulse = true) }
        Text(if (!running) "  Off" else if (carAnswering) "  On" else "  Searching", color = c, fontSize = 13.sp)
    }
}

@Composable
fun PulseDot(color: Color, pulse: Boolean) {
    val a by rememberInfiniteTransition(label = "pulse").animateFloat(1f, if (pulse) .25f else 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(8.dp).clip(CircleShape).background(color.copy(alpha = a)))
}

/**
 * The silver Kona from 120 frames pre-rendered off the 3D model ("2019 Hyundai Kona EV" by tonielpro520 on Sketchfab, CC BY 4.0).
 * Still until you drag it; then it follows your finger and coasts to a stop. No 3D engine, so nothing to crash.
 */
// Tyres on frame 000 of the turntable (800 × 477 px): the visible side is the car's right, so those two
// wheels get a line to their reading; the hidden left-side ones sit by their corner of the car.
// Order FL, FR, RL, RR, as CarData.tyres.
private val HUBS = listOf(null, Offset(425f, 325f), null, Offset(160f, 215f))
private val TAGS = listOf(Offset(735f, 60f), Offset(600f, 420f), Offset(60f, 20f), Offset(60f, 370f))
private val TAG_NAMES = listOf("FRONT L", "FRONT R", "REAR L", "REAR R")

@Composable
fun CarTurntable(tyres: List<Pair<Double, Int>>?, modifier: Modifier) {
    val ctx = LocalContext.current
    val frames = remember { ctx.assets.list("car")!!.sorted().map { n -> ctx.assets.open("car/$n").use { it.readBytes() } } }
    val n = frames.size
    val pos = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var touched by remember { mutableStateOf(0) } // bumps on each drag, restarting the return-home timer
    val i = ((pos.value.roundToInt() % n) + n) % n
    val img = remember(i) { BitmapFactory.decodeByteArray(frames[i], 0, frames[i].size).asImageBitmap() }
    val k = remember { Animatable(0f) }
    LaunchedEffect(Unit) { k.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    // After you let go, the car settles back to its home pose so the tyre callouts line up again
    LaunchedEffect(touched) {
        if (touched == 0) return@LaunchedEffect
        delay(3000)
        pos.animateTo(Math.round(pos.value / n) * n.toFloat(), tween(1400, easing = FastOutSlowInEasing))
    }
    val home = i == 0 && !pos.isRunning
    val tags by animateFloatAsState(if (home && tyres != null) 1f else 0f, tween(if (home) 900 else 200, delayMillis = if (home) 400 else 0), label = "tags")
    val tm = rememberTextMeasurer()
    Box(modifier
        .graphicsLayer { alpha = k.value; translationX = (1 - k.value) * 40.dp.toPx() }
        .pointerInput(Unit) {
            val pxPerFrame = 6.dp.toPx() // a full-width drag turns the car about half way round
            val vt = VelocityTracker()
            detectHorizontalDragGestures(
                onDragStart = { vt.resetTracking(); scope.launch { pos.stop() } },
                onDragEnd = { val v = vt.calculateVelocity().x; touched++; scope.launch { pos.animateDecay(-v / pxPerFrame, exponentialDecay(frictionMultiplier = 3f)) } },
            ) { ch, dx -> vt.addPosition(ch.uptimeMillis, ch.position); scope.launch { pos.snapTo(pos.value - dx / pxPerFrame) } }
        }) {
        Image(img, "Kona, drag to turn", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (tyres != null && tags > 0f) Canvas(Modifier.fillMaxSize()) {
            val sc = minOf(size.width / 800f, size.height / 477f)
            val ox = (size.width - 800f * sc) / 2; val oy = (size.height - 477f * sc) / 2
            fun at(p: Offset) = Offset(ox + p.x * sc, oy + p.y * sc)
            tyres.forEachIndexed { t, (psi, _) ->
                val tag = at(TAGS[t])
                val low = psi < 30
                val col = if (low) Amber else Ink
                HUBS[t]?.let { at(it) }?.let { hub -> // the line draws out from the wheel
                    drawLine(col.copy(alpha = .6f), hub, hub + (tag - hub) * tags, 1.dp.toPx())
                    drawCircle(col, 3.dp.toPx(), hub)
                }
                val a = ((tags - .6f) / .4f).coerceIn(0f, 1f)
                if (a > 0f) {
                    val big = tm.measure(Units.pf(psi), androidx.compose.ui.text.TextStyle(color = col.copy(alpha = a), fontSize = 20.sp, fontWeight = FontWeight.Light))
                    val unit = tm.measure(" ${Units.pU}", androidx.compose.ui.text.TextStyle(color = Dim.copy(alpha = a), fontSize = 11.sp))
                    val name = tm.measure(TAG_NAMES[t], androidx.compose.ui.text.TextStyle(color = Dim.copy(alpha = a), fontSize = 9.sp, letterSpacing = 1.sp))
                    val w = big.size.width + unit.size.width
                    val x = (tag.x - w / 2).coerceIn(0f, size.width - w)
                    val y = (tag.y + 4.dp.toPx()).coerceIn(0f, size.height - big.size.height - name.size.height) // just below the line's end
                    drawText(name, topLeft = Offset(x, y))
                    drawText(big, topLeft = Offset(x, y + name.size.height))
                    drawText(unit, topLeft = Offset(x + big.size.width, y + name.size.height + big.size.height - unit.size.height - 2.dp.toPx()))
                }
            }
        }
    }
}
