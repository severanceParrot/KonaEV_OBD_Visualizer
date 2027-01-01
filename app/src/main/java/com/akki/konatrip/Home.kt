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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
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
        d.lowest?.let { no -> // one entry a drive: the newest reading replaces the last one until the car has rested half an hour
            val now = System.currentTimeMillis(); val old = lows(c); val same = old.lastOrNull()?.let { now - it.first < 1_800_000 } == true
            putString("lows", ((if (same) old.dropLast(1) else old) + (now to no)).takeLast(20).joinToString(",") { "${it.first}:${it.second}" })
        }
    }.apply()

    /** Which cell was the lowest at the end of each of the last drives, oldest first. Kept since 0.58. */
    fun lows(c: Context): List<Pair<Long, Int>> = p(c).getString("lows", null).orEmpty().split(",").mapNotNull { e -> e.split(":").takeIf { it.size == 2 }?.let { (it[0].toLongOrNull() ?: return@let null) to (it[1].toIntOrNull() ?: return@let null) } }

    /** When the battery was last seen charging, and the % it reached; null until a charge was noticed. */
    fun lastCharge(c: Context): Pair<Long, Double>? = ChargeLog.last(c)?.let { it.end to it.socTo }
        ?: p(c).takeIf { it.contains("chgT") }?.let { it.getLong("chgT", 0) to it.getFloat("chgSoc", 0f).toDouble() } // noticed before 0.21

    fun savedAt(c: Context) = p(c).getLong("t", 0L)

    fun load(c: Context): CarData {
        val p = p(c)
        fun d(k: String) = if (p.contains(k)) p.getFloat(k, 0f).toDouble() else null
        fun i(k: String) = d(k)?.roundToInt()
        val pair = Cars.pairedSince(c) != Long.MAX_VALUE
        return CarData(
            socBms = d("socB"), socDisplay = d("socD"), soh = d("soh"), voltage = d("v"), auxV = d("aux"),
            battMinC = i("bmin"), battMaxC = i("bmax"), inletC = i("inlet"), cecKwh = d("cec"), cedKwh = d("ced"),
            opHours = d("op"), odoKm = i("odo"), indoorC = d("in"), outdoorC = d("out"), maxPowerKw = d("maxP"), maxRegenKw = d("maxR"), cellMaxV = if (pair) d("cmax") else null, cellMinV = if (pair) d("cmin") else null, cellMaxNo = i("cmaxN"), cellMinNo = i("cminN"),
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
 * Home answers one thing: until when is this charge good. Under it what you can reach, whether the car is all right, how the
 * last drive went, and the readings you pinned. The rest is a tap away.
 */
@Composable
fun HomeScreen(s: LiveState, car: CarData, savedAt: Long, open: (TripSummary) -> Unit = {}, go: (Page) -> Unit) {
    val ctx = LocalContext.current
    val trips = remember(s.recording) { TripStore.list(ctx) }
    val log = remember { Logbook.list(ctx) }
    val tally by produceState<Tally?>(null, s.recording, savedAt) { value = withContext(Dispatchers.IO) { sinceCharge(ctx, car)?.first } }
    val snap = Snap(car, s, trips, tally, tariff = Prefs.tariff(ctx), goal = Goals.now(ctx)); val facts = if (Goals.now(ctx) == null) null else rememberFacts(s.recording)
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
    val now = System.currentTimeMillis()
    val day = remember(trips) { dayKm(trips) }; val today = remember(trips) { trips.filter { dayLabel(it.start) == "Today" }.sumOf { it.km } }
    val range = snap.rangeKm; val plan = if (snap.soc != null && range != null && day != null) plan(snap.soc!!, range, day, today) else null
    var every by rememberSaveable { mutableStateOf(false) }
    val state = when {
        s.recording -> "Driving" + s.trip?.let { ", ${Units.df(it.km)} so far" }.orEmpty()
        s.charge != null -> "Charging now"
        s.running && s.car.socBms != null && s.status in listOf("", "Car parked") -> "Connected"
        s.running -> s.status.ifEmpty { "Looking for the car" }
        savedAt == 0L -> "Not connected yet"
        else -> "Parked, read ${agoFmt(savedAt)}"
    }
    val title = when { snap.soc == null -> "Meet your car"; s.charge != null -> minutesTo(s)?.let { (m, to) -> "${if (to == 100) "Full" else "At 80%"} by ${hm(now + m * 60_000L)}" } ?: "Charging"; plan != null -> plan.title; range != null -> "${Units.df(range, 0)} to go"; else -> "${snap.soc!!.roundToInt()}% charged" }
    val say = when { snap.soc == null -> "Connect once, and this page fills with the car's own readings."; range == null -> null; day != null -> "${Units.df(range, 0)} left. A usual day is ${Units.df(day, 0)}."; else -> "At ${Units.ef(snap.per100)} ${Units.eU}. After a few days of driving, this says how many days that is." }
    HeroPage(Page.HOME, Cars.now.short, state, title, say, onName = { go(Page.CARS) },
        top = { RoundButton(Icons24.PLUG, if (!s.running) "Connect to the car" else "Disconnect from the car", if (!s.running) null else if (s.car.socBms != null) Green else Amber, connect) },
        hero = {
            CarSlot(Page.HOME, 196.dp)
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                DayBattery(snap.soc, plan)
                if (snap.soc != null) Row(Modifier.padding(top = 10.dp)) {
                    Text("Battery ${snap.soc!!.roundToInt()}%", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(s.charge?.let { "${f(-(s.car.powerKw ?: 0.0))} kW going in" } ?: plan?.plugIn ?: "", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                snap.rangeWhy?.let { Text("${it.replace(" −", ", −").replace(" +", ", +")} against your usual", color = (if ("−" in it) Amber else Green).text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        }) {
        val notes = alerts(ctx, car, log, trips.isEmpty())
        if (notes.isNotEmpty() || s.charge != null) Sec { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.charge != null) Go("See the charge") { go(Page.CHARGE) }
            notes.forEach { (t, sub, to) -> AlertCard(t, sub, setup = to == Page.SETUP) { go(to) } } } }

        OpenDoors(snap)
        if (savedAt != 0L || s.running) Destination(snap, facts)

        val far = trips.filter { it.km >= 1 }
        if (range != null && far.size >= 3) { val median = far.map { it.km }.sorted()[far.size / 2]; val longest = far.maxOf { it.km }; val most = maxOf(range, longest)
            Sec("What you can reach", "${(range / median).toInt().let { if (it >= 2) "$it of your usual drives" else if (it == 1) "One of your usual drives" else "Less than your usual drive" }}, " + if (range >= longest) "or your longest with ${Units.df(range - longest, 0)} over." else "but not your longest.") {
                HBar("A usual drive", Units.df(median, 0), median / most, Blue, track = false); HBar("Your longest drive", Units.df(longest, 0), longest / most, Blue, track = false); HBar("The battery takes you", Units.df(range, 0), range / most, if (range >= median) Green else Amber, track = false)
            } }

        Zones(car)

        trips.firstOrNull()?.takeIf { !it.per100.isNaN() }?.let { t -> val usual = remember(trips) { allPer100(trips) }; val load = loadOf(t.per100, usual)
            val places by produceState<Pair<String, String>?>(null, t.id) { value = withContext(Dispatchers.IO) { TripStore.places(ctx, t.id) } }
            Sec("Last drive was ${load.word.lowercase()}", "${tripName(t, places)}, ${Units.df(t.km)}. ${vsUsual(t.per100, usual)?.first ?: ""}.") {
                // three tenths either side of your usual fill the dial
                fun at(v: Double) = ((v / usual - .5) / 1.0).coerceIn(0.0, 1.0)
                Dial(at(t.per100), Units.ef(t.per100), Units.eU, "Light", "Heavy", listOf(Triple(0.0, .43, Green), Triple(.43, .57, Yellow), Triple(.57, 1.0, Amber)), .5)
                Spacer(Modifier.height(12.dp)); Go("See what happened on it") { open(t) }
            } }
        if (s.charge == null) LastCharge { go(Page.CHARGE) }

        if (savedAt != 0L || s.running) { val pins = remember { Dash.phone(ctx) }
            Sec { Row(verticalAlignment = Alignment.CenterVertically) { Text("Your readings", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); TextButton({ go(Page.DESIGNER) }) { Text("Change", color = Blue.text, fontSize = 15.sp) } }
                Spacer(Modifier.height(8.dp)); MyReadings(pins, snap); Spacer(Modifier.height(16.dp))
                Go(if (every) "Hide the other readings" else "Every reading the car sends", false) { every = !every }
                Fold(every) { Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { AllReadings(car, pins.map(Dash::id).toSet()) } } } }
    }
}

fun tripName(t: TripSummary, places: Pair<String, String>?) = places?.let { (a, b) -> if (a == b) "Around $a" else "$a to $b" } ?: partOfDay(t.start)

/** The battery as a battery: each block is a day it covers, what stays back in clay, the rest empty. */
@Composable
private fun DayBattery(soc: Double?, plan: Plan?) {
    val still = LocalStill.current; val a = remember { Animatable(if (still) 1f else 0f) }; val m = pen()
    val opening = LocalOpening.current; val d = LocalDensity.current
    LaunchedEffect(opening?.playing) {
        if (opening?.playing == true) { a.snapTo(0f); snapshotFlow { opening.landed }.first { it }; a.snapTo(1f) } // the opening's cells become this charge
        else a.animateTo(1f, tween(1100, 250, FastOutSlowInEasing))
    }
    Canvas(Modifier.fillMaxWidth().height(64.dp).onGloballyPositioned { c ->
        val p = with(d) { 5.dp.toPx() }; val at = c.positionInRoot()
        opening?.battery = soc?.takeIf { it >= 5 }?.let { Rect(at + Offset(p, p), Size((c.size.width - with(d) { 13.dp.toPx() } - 2 * p) * (it / 100).toFloat(), c.size.height - 2 * p)) }
    }.semantics { contentDescription = plan?.let { p -> "Battery covers ${p.days.joinToString { it.first }}" } ?: "Battery ${soc?.roundToInt() ?: 0} percent" }) {
        val nub = 9.dp.toPx(); val w = size.width - nub - 4.dp.toPx(); val p = 5.dp.toPx(); val inner = w - 2 * p; val h = size.height - 2 * p
        drawRoundRect(if (pal === Night) Color(0xFF0B0E11) else Color(0xFFD3DADF), size = Size(w, size.height), cornerRadius = CornerRadius(16.dp.toPx()))
        drawRoundRect(pal.off, Offset(w + 4.dp.toPx(), size.height * .3f), Size(nub, size.height * .4f), CornerRadius(4.dp.toPx()))
        if (soc == null) { say(m, "Not read yet", w / 2, size.height / 2 - 10.dp.toPx(), Dim, 15, at = .5f); return@Canvas }
        var x = p; val shown = inner * a.value
        fun block(part: Double, c: Color, name: String) { val bw = (inner * part).toFloat(); val seen = (shown - (x - p)).coerceIn(0f, bw)
            if (seen > 2.dp.toPx()) { drawRoundRect(c, Offset(x, p), Size((seen - 2.dp.toPx()).coerceAtLeast(1f), h), CornerRadius(8.dp.toPx().coerceAtMost(seen / 2)))
                val s = if (bw > (if (name.length > 3) 50 else 34).dp.toPx()) name else if (bw > 15.dp.toPx() && name.length == 3) name.take(1) else ""; if (seen >= bw * .9f && s.isNotEmpty()) say(m, s, x + (bw - 2.dp.toPx()) / 2, size.height / 2 - 9.dp.toPx(), OnFill, 14, FontWeight.SemiBold, .5f) }
            x += bw }
        if (plan == null) block(soc / 100, levelColor(soc), "${soc.roundToInt()}%")
        else { if (plan.days.size > 1 && inner * plan.days.minOf { it.second } / plan.full < 20.dp.toPx()) block(plan.days.sumOf { it.second } / plan.full, Green, "${plan.days.size} days") else plan.days.forEach { (n, km) -> block(km / plan.full, Green, n) }; block(plan.spare / plan.full, Amber, if (plan.days.isEmpty()) "Left" else "Spare") }
        if (w - x > 64.dp.toPx()) say(m, "Empty", (x + w) / 2, size.height / 2 - 9.dp.toPx(), Dim.copy(alpha = a.value), 14, at = .5f)
    }
}

/** The tyres, the battery's warmth and the 12 V battery, each in or out of its good zone. */
@Composable
private fun Zones(car: CarData) {
    val psi = car.tyres?.map { it.first }?.filter { !it.isNaN() }?.takeIf { it.isNotEmpty() }; val hot = car.battMaxC; val v = car.auxV
    if (psi == null && hot == null && v == null) return
    val tyres = psi == null || psi.min() >= LOW_PSI; val warm = hot == null || (hot <= 42 && (car.battMinC ?: hot) >= 5); val aux = v == null || v >= 12.2
    val bad = listOf(tyres to "The tyres need a look", warm to if ((hot ?: 0) > 42) "The battery is hot" else "The battery is cold", aux to "The 12 V battery is low").filter { !it.first }
    Sec(if (bad.isEmpty()) "The car is all right" else bad.first().second, if (bad.isEmpty()) "Every dot sits in its green zone." else "A dot outside the green zone needs a look.") {
        if (psi != null) Zone("Tyres", if (Units.pf(psi.min()) == Units.pf(psi.max())) "${Units.pf(psi.min())} ${Units.pU}" else "${Units.pf(psi.min())} to ${Units.pf(psi.max())} ${Units.pU}", ((if (tyres) psi.average() else psi.min()) - 24) / 22, .32..0.68, Triple("Soft", "Right", "Hard"), tyres)
        if (hot != null) Zone("Battery warmth", Units.deg(hot.toDouble()), (hot + 10) / 70.0, .36.. .69, Triple("Cold", "Comfortable", "Hot"), warm)
        if (v != null) Zone("12 V battery", "${f(v)} V" + if (v >= AUX_CHARGING_V) ", charging" else "", (v - 11) / 4, .3..0.95, Triple("Flat", "Charged", ""), aux)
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
    Box(Modifier.size(48.dp).clip(CircleShape).background(Ink.copy(alpha = .08f)).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { Ico(icon, size = 22.dp, label = label) }
    if (dot != null) Box(Modifier.align(Alignment.TopEnd).size(12.dp).clip(CircleShape).background(Bg).padding(1.5.dp).clip(CircleShape).background(dot))
}

fun levelColor(soc: Double?, charging: Boolean = false) = if (charging) Green else when { soc == null -> Dim; soc <= 10 -> Red; soc <= 20 -> Amber; else -> Green }

@Composable
private fun AlertCard(title: String, sub: String, setup: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardC).press(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Ico(if (setup) Icons24.PLUS else Icons24.WARN, (if (setup) Blue else Amber).text, 24.dp)
    Column(Modifier.padding(start = 16.dp)) { Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); Text(sub, color = Soft, fontSize = 14.sp) }
}

/** The last charge and what it cost, or a button to say so. */
@Composable
private fun LastCharge(onClick: () -> Unit) {
    val ctx = LocalContext.current
    var edits by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val c = remember(edits) { ChargeLog.last(ctx) } ?: return
    if (editing) EditCharge(c, { editing = false }) { ChargeLog.update(ctx, it); editing = false; edits++ }
    Sec("Last charge, to ${c.socTo.roundToInt()}%", "From ${c.socFrom.roundToInt()}%, ${f(c.kwh)} kWh, ${agoFmt(c.end)}.") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Go("All charges", false, Modifier.weight(1f), onClick); CostChip(c) { editing = true } }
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
    val img = remember(car, Coat.of(car)) { try { ctx.assets.open("${car.stage}/turn00.webp").use { BitmapFactory.decodeStream(it) }.let { Coat.on(ctx.assets, car.stage, "turn00", it, car) }.asImageBitmap() } catch (_: java.io.FileNotFoundException) { null } }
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

