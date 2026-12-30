package com.akki.konatrip

import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.runtime.saveable.rememberSaveable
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
    private fun p(c: Context) = Cars.prefs(c, "car")

    fun save(c: Context, d: CarData) = p(c).edit().apply {
        putLong("t", System.currentTimeMillis())
        fun put(k: String, v: Number?) { if (v != null) putFloat(k, v.toFloat()) }
        put("socD", d.socDisplay); put("socB", d.socBms); put("soh", d.soh); put("v", d.voltage); put("aux", d.auxV)
        put("bmin", d.battMinC); put("bmax", d.battMaxC); put("inlet", d.inletC); put("cec", d.cecKwh); put("ced", d.cedKwh)
        put("op", d.opHours); put("odo", d.odoKm); put("in", d.indoorC); put("out", d.outdoorC)
        put("maxP", d.maxPowerKw); put("maxR", d.maxRegenKw); put("cmax", d.cellMaxV); put("cmin", d.cellMinV); put("cmaxN", d.cellMaxNo); put("cminN", d.cellMinNo)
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
            opHours = d("op"), odoKm = i("odo"), indoorC = d("in"), outdoorC = d("out"), maxPowerKw = d("maxP"), maxRegenKw = d("maxR"), cellMaxV = d("cmax"), cellMinV = d("cmin"), cellMaxNo = i("cmaxN"), cellMinNo = i("cminN"),
            cells = p.getString("cells", null)?.split(",")?.map { it.toDoubleOrNull() }?.takeIf { it.size == 96 } ?: List(96) { null },
            moduleTemps = p.getString("mods", "")!!.split(",").mapNotNull { it.toIntOrNull() },
            tyres = p.getString("tyres", null)?.split(",")?.mapNotNull { e ->
                e.split(":").takeIf { it.size == 2 }?.let { it[0].toDouble() to it[1].toInt() }
            }?.takeIf { it.size == 4 },
        )
    }
}

/** Below this a tyre is called low, psi. */
const val LOW_PSI = 30.0
val WHEELS = listOf("Front left", "Front right", "Rear left", "Rear right")

fun agoFmt(t: Long): String {
    if (t == 0L) return "never connected"
    val m = (System.currentTimeMillis() - t) / 60000
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
}

fun sohVerdict(soh: Double?) = when { soh == null -> "–"; soh >= 95 -> "Excellent"; soh >= 88 -> "Good"; soh >= 80 -> "Fair"; else -> "Worn" }

/**
 * Home: the car, how far it goes, anything that needs you, the last drive and charge, and the readings you pinned. The rest is a tap away.
 */
@Composable
fun HomeScreen(s: LiveState, car: CarData, savedAt: Long, open: (TripSummary) -> Unit = {}, go: (Page) -> Unit) {
    val ctx = LocalContext.current
    val trips = remember(s.recording) { TripStore.list(ctx) }
    val log = remember { Logbook.list(ctx) }
    val tally by produceState<Tally?>(null, s.recording, savedAt) { value = withContext(Dispatchers.IO) { sinceCharge(ctx, car)?.first } }
    val snap = Snap(car, s, trips, tally, tariff = Prefs.tariff(ctx))
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Without precise location the trip only misses its route; without Bluetooth nothing works, and Settings says so
        if (it[Manifest.permission.BLUETOOTH_CONNECT] == true) TripService.start(ctx) else go(Page.SETUP)
    }
    val connect = {
        when {
            s.running -> TripService.stop(ctx)
            Prefs.dongle(ctx) == null -> go(Page.SETUP)
            else -> launcher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS))
        }
    }
    val scroll = rememberScrollState()
    var every by rememberSaveable { mutableStateOf(false) }
    ScrollsCar(scroll)
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(pagePadding(8)), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Change car", role = Role.Button) { go(Page.CARS) }, verticalAlignment = Alignment.CenterVertically) {
                    Text(Cars.now.short, fontSize = 32.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold, color = Ink, letterSpacing = (-0.8).sp)
                    Spacer(Modifier.width(8.dp)); Ico(Icons24.DOWN, Dim, 20.dp); Spacer(Modifier.width(8.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BatteryIcon(snap.soc, s.charge != null)
                    Text(snap.soc?.let { "${it.roundToInt()}%" } ?: "Not read yet", color = Soft, fontSize = 16.sp, modifier = Modifier.padding(start = 8.dp))
                }
                val (state, colour) = when {
                    s.charge != null -> ("Charging" + minutesTo(s)?.let { ", ${durFmt(it.first.toDouble())} to ${it.second}%" }.orEmpty()) to if (s.charge.dc) Blue else Green
                    s.recording -> ("Driving" + s.trip?.let { ", ${Units.df(it.km)} so far" }.orEmpty()) to Blue
                    s.running && s.car.socBms != null && s.status in listOf("", "Car parked") -> "Connected" to Green
                    s.running -> s.status.ifEmpty { "Looking for the car" } to Soft
                    savedAt == 0L -> "Not connected yet" to Dim
                    else -> "Parked, seen ${agoFmt(savedAt)}" to Dim
                }
                Text(state, color = colour, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
            }
            RoundButton(Icons24.PLUG, when { !s.running -> "Connect to the car"; else -> "Disconnect from the car" }, if (!s.running) null else if (s.car.socBms != null) Green else Amber, connect)
            Spacer(Modifier.width(56.dp)) // the settings button, which every tab has, sits here
        }
        Spacer(Modifier.height(238.dp)) // the car stands here
        RangeCard(snap, s.charge != null)
        s.charge?.let { NowCard(Icons24.BOLT, if (it.dc) Blue else Green, "${f(-(s.car.powerKw ?: 0.0))} kW", "${f(it.kwh)} kWh added") { go(Page.CHARGE) } }
        alerts(ctx, car, log, trips.isEmpty()).forEach { (title, sub, to) -> AlertCard(title, sub, setup = to == Page.SETUP) { go(to) } }

        trips.firstOrNull()?.let { t -> Section("Last trip"); LastDrive(t) { open(t) } }
        if (s.charge == null) LastCharge { go(Page.CHARGE) }

        if (savedAt == 0L && !s.running) return@Column
        val pins = remember { Dash.phone(ctx) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) { Box(Modifier.weight(1f)) { Section("Your car") }; TextButton({ go(Page.DESIGNER) }) { Text("Change", color = Soft) } }
        MyReadings(pins, snap)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardC).clickable(role = Role.Button) { every = !every }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (every) "Hide the other readings" else "Every reading the car sends", color = Soft, fontSize = 15.sp, modifier = Modifier.weight(1f)); Ico(if (every) Icons24.UP else Icons24.DOWN, Soft, 18.dp)
        }
        if (every) AllReadings(car, pins.map(Dash::id).toSet())
    }
}

/** Everything the car sends, by part of the car. What it hasn't sent yet, and temperatures in [pinned], are left out. */
@Composable
fun AllReadings(car: CarData, pinned: Set<String> = emptySet()) {
    @Composable fun group(title: String, vararg items: Triple<String, String?, String>) {
        val have = items.mapNotNull { (n, v, u) -> v?.let { Triple(n, it, u) } }
        if (have.isNotEmpty()) Panel(title) { Cells(have) }
    }
    fun n(v: Number?, d: Int = 0) = v?.let { f(it.toDouble(), d) }
    fun big(v: Double?) = v?.let { "%,d".format(it.roundToInt()) }
    fun t(v: Number?) = v?.let { f(Units.t(it.toDouble()), 0) }
    group("Power", Triple("Now", n(car.powerKw, 1), "kW"), Triple("Voltage", n(car.voltage, 1), "V"), Triple("Current", n(car.current, 1), "A"),
        Triple("Can give", n(car.maxPowerKw), "kW"), Triple("Can take back", n(car.maxRegenKw), "kW"))
    group("Battery", Triple("On the dash", n(car.socDisplay, 1), "%"), Triple("Real level", n(car.socBms, 1), "%"), Triple("Energy left", (car.socDisplay ?: car.socBms)?.let { f(kwhLeft(it, car.soh)) }, "kWh"),
        Triple("Lowest cell", n(car.cellMinV, 2), "V"), Triple("Highest cell", n(car.cellMaxV, 2), "V"), Triple("Cells apart", car.cellMaxV?.let { a -> car.cellMinV?.let { f((a - it) * 1000, 0) } }, "mV"))
    group("Temperatures", *listOf("outside" to Triple("Outside", t(car.outdoorC), Units.tU), "cabin" to Triple("Cabin", t(car.indoorC), Units.tU), "coolant" to Triple("Coolant", t(car.inletC), Units.tU)).filter { it.first !in pinned }.map { it.second }.toTypedArray(),
        *(if (car.moduleTemps.isNotEmpty()) car.moduleTemps.mapIndexed { i, c -> Triple("Module ${i + 1}", t(c), Units.tU) } else listOf(Triple("Battery", t(car.battMaxC), Units.tU))).toTypedArray())
    car.tyres?.let { w -> Panel("Tyres") { w.indices.chunked(2).forEach { r -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { r.forEach { i ->
        Stat(WHEELS[i], if (w[i].first.isNaN()) "Waiting" else Units.pf(w[i].first), if (w[i].first.isNaN()) "" else "${Units.pU}, ${Units.deg(w[i].second.toDouble())}", Modifier.weight(1f), color = if (w[i].first < LOW_PSI) Amber else Ink) } } } } }
    group("Car", Triple("Odometer", big(car.odoKm?.let { Units.d(it.toDouble()) }), Units.dU), Triple("12 V battery", n(car.auxV, 1), "V"), Triple("Switched on", big(car.opHours), "h"),
        Triple("Energy out", n(car.cedKwh?.div(1000), 2), "MWh"), Triple("Energy in", n(car.cecKwh?.div(1000), 2), "MWh"), Triple("Full cycles", big(car.cedKwh?.div(CAPACITY_KWH)), ""))
}

/** Minutes to the next stop, 80% or full, and which. */
private fun minutesTo(s: LiveState): Pair<Int, Int>? {
    val c = s.charge ?: return null; val kw = -(s.car.powerKw ?: return null); if (kw <= 0) return null
    val goal = if (c.socTo < 80) 80 else 100
    return Insights.minutesToCharge(c.socTo, kw, c.dc, goal.toDouble())?.let { it to goal }
}

/** What needs you, from real readings only: a low tyre, a job coming due, or no adapter chosen yet. */
fun alerts(ctx: Context, car: CarData, log: List<LogEntry>, noTrips: Boolean = false, now: Long = System.currentTimeMillis()): List<Triple<String, String, Page>> = buildList {
    if (Prefs.dongle(ctx) == null) add(Triple("Choose your adapter", "Then the car's own figures fill this page", Page.SETUP))
    if (noTrips) add(Triple("Have trips in another copy?", "Save a backup there, then restore it in Settings", Page.SETUP))
    car.tyres?.forEachIndexed { i, (psi, _) -> if (psi < LOW_PSI) add(Triple("${WHEELS[i]} tyre is low", "${Units.pf(psi)} ${Units.pU} when last read", Page.TYRES)) }
    Logbook.reminders(log).filter { it.soon(car.odoKm, now) }.forEach { add(Triple("${it.name} is coming up", it.leftText(car.odoKm, now).replaceFirstChar(Char::uppercase), Page.CARE)) }
}

@Composable
fun RoundButton(icon: String, label: String, dot: Color? = null, onClick: () -> Unit) = Box {
    Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = .08f)).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { Ico(icon, size = 22.dp, label = label) }
    if (dot != null) Box(Modifier.align(Alignment.TopEnd).size(12.dp).clip(CircleShape).background(Bg).padding(1.5.dp).clip(CircleShape).background(dot))
}

/** The battery as a small cell filled to its level. */
@Composable
private fun BatteryIcon(soc: Double?, charging: Boolean) {
    val fill by animateFloatAsState(((soc ?: 0.0) / 100).toFloat().coerceIn(0f, 1f), tween(1200), label = "level")
    Canvas(Modifier.size(35.dp, 15.dp)) {
        val w = size.width - 4.dp.toPx(); val g = 3.2.dp.toPx(); val line = Color(0xFF7D8590)
        drawRoundRect(line, size = Size(w, size.height), cornerRadius = CornerRadius(4.5.dp.toPx()), style = Stroke(1.6.dp.toPx()))
        drawRoundRect(line, Offset(w + 1.6.dp.toPx(), size.height * .3f), Size(2.4.dp.toPx(), size.height * .4f), CornerRadius(1.2.dp.toPx()))
        if (fill > 0) drawRoundRect(levelColor(soc, charging), Offset(g, g), Size((w - 2 * g) * fill, size.height - 2 * g), CornerRadius(1.8.dp.toPx()))
    }
}

fun levelColor(soc: Double?, charging: Boolean = false) = if (charging) Green else when { soc == null -> Dim; soc <= 10 -> Red; soc <= 20 -> Amber; else -> Green }

/** How far it goes now, what moved that, and the battery as a bar of light. */
@Composable
private fun RangeCard(snap: Snap, charging: Boolean) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(levelColor(snap.soc), .16f)).padding(16.dp)) {
    if (snap.soc == null) { Text("Range", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Text("Appears after the first connection to the car.", color = Soft, fontSize = 14.sp); return@Column }
    val range by animateIntAsState(snap.rangeKm?.let { Units.d(it) }?.roundToInt() ?: 0, tween(1200), label = "range")
    Row(verticalAlignment = Alignment.Bottom) {
        Text(if (snap.rangeKm == null) "––" else "$range", fontSize = 60.sp, lineHeight = 60.sp, color = Ink, letterSpacing = (-2).sp, fontWeight = FontWeight.Medium)
        Text(" ${Units.dU}", fontSize = 20.sp, color = Soft, modifier = Modifier.padding(bottom = 8.dp))
        Spacer(Modifier.weight(1f))
        snap.rangeWhy?.let { Chip(it, if ("−" in it) Amber else Green, Modifier.padding(bottom = 8.dp)) }
    }
    val fill by animateFloatAsState(((snap.soc ?: 0.0) / 100).toFloat().coerceIn(0f, 1f), tween(1400, easing = FastOutSlowInEasing), label = "bar")
    val c = levelColor(snap.soc, charging)
    Canvas(Modifier.fillMaxWidth().padding(top = 12.dp).height(14.dp)) {
        val r = CornerRadius(size.height / 2); drawRoundRect(Color.White.copy(alpha = .08f), cornerRadius = r)
        if (fill > 0) drawRoundRect(Brush.horizontalGradient(listOf(c.copy(alpha = .55f), c), endX = size.width * fill), size = Size((size.width * fill).coerceAtLeast(size.height), size.height), cornerRadius = r)
    }
    Text("Predicted range at ${Units.ef(snap.per100)} ${Units.eU}", color = Soft, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun NowCard(icon: String, tint: Color, big: String, sub: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(tint.copy(alpha = .2f)).clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Ico(icon, tint, 30.dp)
    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { Text(big, color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold); Text(sub, color = Soft, fontSize = 14.sp) }
    Ico(Icons24.GO, Soft, 20.dp)
}

@Composable
private fun AlertCard(title: String, sub: String, setup: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(androidx.compose.ui.graphics.lerp(Color(0xFF14161A), if (setup) Blue else Amber, .17f)).clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Ico(if (setup) Icons24.PLUS else Icons24.WARN, if (setup) Blue else Amber, 24.dp)
    Column(Modifier.padding(start = 16.dp)) { Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); Text(sub, color = Soft, fontSize = 14.sp) }
}

/** Half a row: a name and one picture of that part of the car, in its own light. */
@Composable
fun HomeCard(title: String, tint: Color, modifier: Modifier, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.height(186.dp).clip(RoundedCornerShape(24.dp)).background(lit(tint, .24f)).clickable(onClickLabel = "Open", onClick = onClick).padding(16.dp)) {
    CardTitle(title); Spacer(Modifier.height(8.dp)); content()
}

@Composable
private fun CardTitle(title: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Ico(Icons24.GO, Soft.copy(alpha = .7f), 16.dp)
}

@Composable
fun Figure(value: String, unit: String, sub: String) = Column {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, color = Ink, fontSize = 38.sp, lineHeight = 40.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Medium)
        Text(unit, color = Soft, fontSize = 18.sp, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
    }
    Text(sub, color = Soft, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2)
}

/** The last charge and what it cost, or a button to say so. */
@Composable
private fun LastCharge(onClick: () -> Unit) {
    val ctx = LocalContext.current
    var edits by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val c = remember(edits) { ChargeLog.last(ctx) } ?: return
    if (editing) EditCharge(c, { editing = false }) { ChargeLog.update(ctx, it); editing = false; edits++ }
    Section("Last charge")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(c.tint, .22f)).clickable(onClickLabel = "All charges", onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Ico(Icons24.BOLT, c.tint, 28.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text("${c.socFrom.roundToInt()}% to ${c.socTo.roundToInt()}%", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("${f(c.kwh)} kWh, ${agoFmt(c.end)}", color = Soft, fontSize = 14.sp)
        }
        CostChip(c) { editing = true }
    }
}

/** The last drive with its route. */
@Composable
private fun LastDrive(t: TripSummary, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val route by produceState<List<Pair<Double, Double>>>(emptyList(), t.id) { value = withContext(Dispatchers.IO) { runCatching { TripStore.route(ctx, t.id) }.getOrDefault(emptyList()) } }
    val places by produceState<Pair<String, String>?>(null, t.id) { value = withContext(Dispatchers.IO) { TripStore.places(ctx, t.id) } }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(Blue, .26f)).clickable(onClickLabel = "Open", onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        RouteThumb(route, consColor(t.per100), Modifier.size(88.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF15202F)))
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(places?.let { (a, b) -> if (a == b) "Around $a" else "$a to $b" } ?: partOfDay(t.start), color = Ink, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${Units.df(t.km)}, ${agoFmt(t.end)}", color = Soft, fontSize = 14.sp)
            if (!t.per100.isNaN()) Text("${Units.ef(t.per100)} ${Units.eU}", color = consColor(t.per100), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Ico(Icons24.GO, Soft.copy(alpha = .7f), 16.dp)
    }
}

/** Plain bars with a letter under each. */
@Composable
internal fun Bars(v: List<Double>, names: List<String>?, height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, color: (Double) -> Color) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, tween(800, easing = FastOutSlowInEasing)) }
    val top = maxOf(1.0, v.maxOrNull() ?: 1.0)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        v.forEachIndexed { i, x -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().height(height)) {
                val h = maxOf(3.dp.toPx(), (size.height * x / top).toFloat() * grow.value)
                drawRoundRect(if (x <= 0) Color.White.copy(alpha = .1f) else color(x), Offset(0f, size.height - h), Size(size.width, h), CornerRadius(5.dp.toPx().coerceAtMost(h / 2)))
            }
            names?.let { Text(it[i], color = Soft, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
        } }
    }
}

/** Your last drives by how much they used, green frugal to orange heavy. */
@Composable
fun EfficiencyCard(trips: List<TripSummary>) {
    val last = trips.filter { it.km >= 1 && !it.per100.isNaN() }.take(14).reversed(); if (last.size < 3) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(Blue, .24f)).padding(20.dp)) {
        Text("How you've been driving", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
            Text(Units.ef(allPer100(last)), color = Ink, fontSize = 38.sp, lineHeight = 40.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Medium)
            Text(" ${Units.eU}", color = Soft, fontSize = 15.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
        Bars(last.map { it.per100 }, null, 60.dp, Modifier.padding(top = 8.dp), ::consColor)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Last ${last.size} drives" + (if (last.size < 6) null else vsUsual(allPer100(last.takeLast(3)), allPer100(last.dropLast(3)))?.let { (t, _) -> ". Lately " + t.replaceFirstChar(Char::lowercase) }).orEmpty(), color = Soft, fontSize = 13.sp, modifier = Modifier.weight(1f)); Text("Latest", color = Soft, fontSize = 13.sp) }
    }
}

/** The readings you picked in the designer, evenly spaced, two to a row unless full width. */
@Composable
fun MyReadings(ids: List<String>, snap: Snap, modifier: Modifier = Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(GAP)) {
    val flow = remember(ids) { Dash.flow(ids) }; var i = 0
    while (i < flow.size) { val n = if (flow[i].second) 1 else 2
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) { flow.subList(i, i + n).forEach { (id, wide) -> WidgetCell(Widgets.get(id)!!, snap, wide, modifier = Modifier.weight(1f)) } }; i += n }
}

/** Between widgets, across and down. */
val GAP = 12.dp

/** One reading on its own: a tile, or the car's picture. [wide] = full width, bigger type. */
@Composable
fun WidgetCell(w: Widget, snap: Snap, wide: Boolean, still: Boolean = false, modifier: Modifier = Modifier) {
    if (w.id == "cellmap") return Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(Green)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(w.label, color = Dim, fontSize = 13.sp)
        if (snap.car.cells.count { it != null } >= 10) { Spacer(Modifier.height(12.dp)); CellMap(snap.car.cells, ripple = !still) }
        else Text("Shows after connecting", color = Dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 24.dp))
    }
    if (w.id != "carpic") return DashTile(w, w.read(snap), modifier, wide)
    val r = w.read(snap)
    Column(modifier.height(if (wide) 220.dp else TILE_H).clip(RoundedCornerShape(24.dp)).background(lit(groupTint(w.group), .18f)).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (snap.ready) "Ready" else r.value, color = Dim, fontSize = 13.sp, maxLines = 1)
        CarStill(Modifier.fillMaxWidth().weight(1f).graphicsLayer { scaleX = 1.8f; scaleY = 1.8f }) // the picture has room round the car
    }
}

private val TILE_H = 112.dp

/** The car standing still: for tiles and small previews. */
@Composable
fun CarStill(modifier: Modifier, car: CarModel = Cars.now) {
    val ctx = LocalContext.current
    val img = remember(car) { try { ctx.assets.open("${car.stage}/turn00.webp").use { BitmapFactory.decodeStream(it) }.asImageBitmap() } catch (_: java.io.FileNotFoundException) { null } }
    if (img != null) Image(img, car.short, modifier, contentScale = ContentScale.Fit)
    else Image(painterResource(R.drawable.ic_car), car.short, modifier, contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(Dim)) // no pictures of it yet
}

private fun groupTint(g: String) = when (g) { "Battery", "Charging" -> Green; "Tyres", "Temperatures" -> Amber; in Widgets.SCOPES -> Blue; else -> Page.HOME.tint }

/** One reading as a phone tile, everything centred: what it is on top, the value in the very middle, and a level line or a few words at the foot. */
@Composable
fun DashTile(w: Widget, r: Reading, modifier: Modifier = Modifier, wide: Boolean = false) = Box(
    modifier.height(if (wide) 132.dp else TILE_H).clip(RoundedCornerShape(24.dp)).background(lit(groupTint(w.group), .18f)).padding(horizontal = 14.dp, vertical = 12.dp),
) {
    Text(w.label, color = Dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.TopCenter))
    val none = r.value.all { it == '–' }; val size = (if (wide) 44.sp else 32.sp) * (if (r.value.length > 9) .62f else if (r.value.length > 6) .8f else 1f)
    Text(buildAnnotatedString { append(if (none) "–" else r.value); if (r.unit.isNotEmpty() && !none) withStyle(SpanStyle(color = Dim, fontSize = if (wide) 16.sp else 13.sp, fontWeight = FontWeight.Normal)) { append("\u00A0" + r.unit) } },
        color = if (r.warn) Amber else Ink, fontSize = size, fontWeight = FontWeight.Medium, letterSpacing = (-.5).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center))
    if (r.bar != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth(if (wide) .7f else .85f)) { LightStrip(r.bar * 100, false) }
    else (if (none && w.group in listOf("Car", "Battery", "Temperatures", "Tyres")) "Not read yet" else r.sub)?.let { Text(it, color = Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomCenter)) }
}

/** Battery level as a thin line of light; a slow shimmer runs along it while charging. */
@Composable
fun LightStrip(soc: Double?, charging: Boolean) {
    val fill by animateFloatAsState(((soc ?: 0.0) / 100).toFloat().coerceIn(0f, 1f), tween(1400, easing = FastOutSlowInEasing), label = "soc")
    // only animates while charging, so a parked car's page goes fully still
    val shimmer = if (charging) rememberInfiniteTransition(label = "chg").animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "s").value else 0f
    val c = levelColor(soc)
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

