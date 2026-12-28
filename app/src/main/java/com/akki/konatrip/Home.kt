package com.akki.konatrip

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
 * Home: the car, how far it goes and why, anything that needs you, and a picture of every part of it. Each card opens
 * its page. The car itself is drawn by [Stage] behind this.
 */
@Composable
fun HomeScreen(s: LiveState, car: CarData, savedAt: Long, go: (Page) -> Unit) {
    val ctx = LocalContext.current
    val trips = remember(s.recording) { TripStore.list(ctx) }
    val charges = remember(s.charge == null) { ChargeLog.list(ctx) }
    var edits by remember { mutableStateOf(0) }
    val log = remember(edits) { Logbook.list(ctx) }
    var logging by remember { mutableStateOf<LogEntry?>(null) }
    val tally by produceState<Tally?>(null, s.recording, savedAt) { value = withContext(Dispatchers.IO) { sinceCharge(ctx, car)?.first } }
    val snap = Snap(car, s, trips, tally, tariff = Prefs.tariff(ctx))
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == true && it[Manifest.permission.BLUETOOTH_CONNECT] == true) TripService.start(ctx)
    }
    val connect = {
        when {
            s.running -> TripService.stop(ctx)
            Prefs.dongle(ctx) == null -> go(Page.SETUP)
            else -> launcher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS))
        }
    }
    val scroll = rememberScrollState()
    ScrollsCar(scroll)
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(pagePadding(12)), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("Kona", fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold, color = Ink, letterSpacing = (-0.8).sp)
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BatteryIcon(snap.soc, s.charge != null)
                    Text(snap.soc?.let { "${it.roundToInt()}%" } ?: "Not read yet", color = Soft, fontSize = 16.sp, modifier = Modifier.padding(start = 9.dp))
                }
                val (state, colour) = when {
                    s.charge != null -> ("Charging" + minutesTo(s)?.let { ", ${durFmt(it.first.toDouble())} to ${it.second}%" }.orEmpty()) to if (s.charge.dc) Blue else Green
                    s.recording -> ("Driving" + s.trip?.let { ", ${Units.df(it.km)} so far" }.orEmpty()) to Blue
                    s.running && s.car.socBms != null -> "Connected" to Green
                    s.running -> "Looking for the car" to Soft
                    savedAt == 0L -> "Not connected yet" to Dim
                    else -> "Parked, seen ${agoFmt(savedAt)}" to Dim
                }
                Text(state, color = colour, fontSize = 15.sp, modifier = Modifier.padding(top = 3.dp))
            }
            RoundButton(Icons24.PLUG, when { !s.running -> "Connect to the car"; else -> "Disconnect from the car" }, if (!s.running) null else if (s.car.socBms != null) Green else Amber, connect)
            Spacer(Modifier.width(10.dp))
            RoundButton(Icons24.TUNE, "Setup") { go(Page.SETUP) }
        }
        Spacer(Modifier.fillMaxWidth().height(254.dp).turnsCar(LocalStage.current).semantics { contentDescription = "Your Kona. Drag to turn it" })

        RangeCard(snap, s.charge != null)
        s.charge?.let { NowCard(Icons24.BOLT, if (it.dc) Blue else Green, "${f(-(s.car.powerKw ?: 0.0))} kW", "${f(it.kwh)} kWh added") { go(Page.CHARGE) } }
        if (s.recording) NowCard(Icons24.DRIVE, Blue, "${f(Units.spd(s.kmh ?: 0.0), 0)} ${Units.sU}", "Open the live drive") { go(Page.DRIVE) }
        alerts(ctx, car, log, trips.isEmpty()).forEach { (title, sub, to) -> AlertCard(title, sub) { go(to) } }

        Row(Modifier.fillMaxWidth()) {
            listOf(Triple("Tyre change", Icons24.TYRE, "tyres"), Triple("Service", Icons24.TOOL, "service"), Triple("12 V battery", Icons24.CELL, "battery12v"), Triple("Expense", Icons24.RUPEE, "other")).forEach { (name, icon, kind) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = "Log it", role = Role.Button) { logging = newEntry(kind, car.odoKm, log) }.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Ico(icon, size = 27.dp); Text(name, color = Soft, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }

        TripsCard(trips) { go(Page.TRIPS) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeCard("Charging", Green, Modifier.weight(1f), { go(Page.CHARGE) }) {
                val c = charges.firstOrNull()
                Figure(c?.let { "+${(it.socTo - it.socFrom).roundToInt()}" } ?: "–", if (c == null) "" else "%", c?.let { "${f(it.kwh)} kWh, ${agoFmt(it.end)}" } ?: "None logged yet")
                Spacer(Modifier.weight(1f))
                Canvas(Modifier.fillMaxWidth().height(26.dp)) {
                    val r = CornerRadius(8.dp.toPx()); drawRoundRect(Color.White.copy(alpha = .07f), cornerRadius = r)
                    if (c != null) { val x = size.width * (c.socFrom / 100).toFloat(); val w = size.width * ((c.socTo - c.socFrom) / 100).toFloat()
                        drawRoundRect(c.tint.copy(alpha = .28f), size = Size(x + w, size.height), cornerRadius = r)
                        drawRoundRect(c.tint, Offset(x, 0f), Size(w, size.height), r) }
                }
            }
            HomeCard("Battery", Green, Modifier.weight(1f), { go(Page.BATTERY) }) {
                Figure(car.soh?.let { f(it, if (it % 1 == 0.0) 0 else 1) } ?: "–", if (car.soh == null) "" else "%", if (car.soh == null) "Not read yet" else "of new, ${sohVerdict(car.soh).lowercase()}")
                Spacer(Modifier.weight(1f))
                if (car.cells.count { it != null } >= 10) CellMap(car.cells, ripple = true, aspect = 3.6f)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeCard("Tyres", Amber, Modifier.weight(1f), { go(Page.TYRES) }) {
                val t = car.tyres
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    @Composable fun side(a: Int, b: Int, end: Boolean) = Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(26.dp), horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
                        listOf(a, b).forEach { i -> Text(Units.pf(t?.get(i)?.first), color = if ((t?.get(i)?.first ?: 99.0) < LOW_PSI) Amber else Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    side(0, 2, false)
                    val top = remember { ctx.assets.open("stage/top.webp").use { BitmapFactory.decodeStream(it) }.asImageBitmap() }
                    Image(top, null, Modifier.height(108.dp))
                    side(1, 3, true)
                }
            }
            val now = System.currentTimeMillis()
            val next = Logbook.reminders(log).maxByOrNull { it.used(car.odoKm, now) }
            HomeCard("Service", Amber, Modifier.weight(1f), { go(Page.SERVICE) }) {
                if (next == null) { Figure("–", "", "Log a job to get reminders"); return@HomeCard }
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    DueRing(next.used(car.odoKm, now), next.soon(car.odoKm, now), Modifier.size(58.dp))
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(next.name, color = Ink, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 2)
                        Text(next.leftText(car.odoKm, now), color = if (next.soon(car.odoKm, now)) Amber else Soft, fontSize = 14.sp)
                    }
                }
            }
        }
        EfficiencyCard(trips) { go(Page.TRIPS) }
        MonthCard(trips, car, snap.tariff) { go(Page.TRIPS) }

        Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Your readings", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton({ go(Page.DESIGNER) }) { Text("Change", color = Soft) }
        }
        MyReadings(remember { Dash.phone(ctx) }, snap, trips, Modifier.padding(bottom = 8.dp))
    }
    logging?.let { e -> LogEditor(e, exists = false, dismiss = { logging = null }) { logging = null; edits++ } }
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
    if (noTrips) add(Triple("Have trips in another copy?", "Save a backup there, then restore it in Setup", Page.SETUP))
    car.tyres?.forEachIndexed { i, (psi, _) -> if (psi < LOW_PSI) add(Triple("${WHEELS[i]} tyre is low", "${Units.pf(psi)} ${Units.pU} when last read", Page.TYRES)) }
    Logbook.reminders(log).filter { it.soon(car.odoKm, now) }.forEach { add(Triple("${it.name} is coming up", it.leftText(car.odoKm, now).replaceFirstChar(Char::uppercase), if (it.key == "rotation") Page.TYRES else Page.SERVICE)) }
}

@Composable
private fun RoundButton(icon: String, label: String, dot: Color? = null, onClick: () -> Unit) = Box {
    Box(Modifier.size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = .08f)).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { Ico(icon, size = 22.dp, label = label) }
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
private fun RangeCard(snap: Snap, charging: Boolean) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(lit(levelColor(snap.soc), .16f)).padding(18.dp)) {
    if (snap.soc == null) { Text("Range", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Text("Appears after the first connection to the car.", color = Soft, fontSize = 14.sp); return@Column }
    val range by animateIntAsState(snap.rangeKm?.let { Units.d(it) }?.roundToInt() ?: 0, tween(1200), label = "range")
    Row(verticalAlignment = Alignment.Bottom) {
        Text(if (snap.rangeKm == null) "––" else "$range", fontSize = 60.sp, lineHeight = 60.sp, color = Ink, letterSpacing = (-2).sp, fontWeight = FontWeight.Medium)
        Text(" ${Units.dU}", fontSize = 20.sp, color = Soft, modifier = Modifier.padding(bottom = 9.dp))
        Spacer(Modifier.weight(1f))
        snap.rangeWhy?.let { Chip(it, if ("−" in it) Amber else Green, Modifier.padding(bottom = 10.dp)) }
    }
    val fill by animateFloatAsState(((snap.soc ?: 0.0) / 100).toFloat().coerceIn(0f, 1f), tween(1400, easing = FastOutSlowInEasing), label = "bar")
    val c = levelColor(snap.soc, charging)
    Canvas(Modifier.fillMaxWidth().padding(top = 12.dp).height(14.dp)) {
        val r = CornerRadius(size.height / 2); drawRoundRect(Color.White.copy(alpha = .08f), cornerRadius = r)
        if (fill > 0) drawRoundRect(Brush.horizontalGradient(listOf(c.copy(alpha = .55f), c), endX = size.width * fill), size = Size((size.width * fill).coerceAtLeast(size.height), size.height), cornerRadius = r)
    }
    Text("Predicted range at ${Units.ef(snap.per100)} ${Units.eU}", color = Soft, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
}

@Composable
private fun NowCard(icon: String, tint: Color, big: String, sub: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(tint.copy(alpha = .2f)).clickable(onClick = onClick).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
    Ico(icon, tint, 30.dp)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(big, color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold); Text(sub, color = Soft, fontSize = 14.sp) }
    Ico(Icons24.GO, Soft, 20.dp)
}

@Composable
private fun AlertCard(title: String, sub: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(androidx.compose.ui.graphics.lerp(Color(0xFF14161A), Amber, .17f)).clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Ico(Icons24.WARN, Amber, 26.dp)
    Column(Modifier.padding(start = 14.dp)) { Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); Text(sub, color = Soft, fontSize = 14.sp) }
}

/** Half a row: a name and one picture of that part of the car, in its own light. */
@Composable
private fun HomeCard(title: String, tint: Color, modifier: Modifier, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.height(186.dp).clip(RoundedCornerShape(22.dp)).background(lit(tint, .24f)).clickable(onClickLabel = "Open", onClick = onClick).padding(16.dp)) {
    CardTitle(title); Spacer(Modifier.height(10.dp)); content()
}

@Composable
private fun CardTitle(title: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Ico(Icons24.GO, Soft.copy(alpha = .7f), 16.dp)
}

@Composable
private fun Figure(value: String, unit: String, sub: String) = Column {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, color = Ink, fontSize = 38.sp, lineHeight = 40.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Medium)
        Text(unit, color = Soft, fontSize = 18.sp, modifier = Modifier.padding(start = 2.dp, bottom = 5.dp))
    }
    Text(sub, color = Soft, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2)
}

/** The last drive with its route, and this week by day. */
@Composable
private fun TripsCard(trips: List<TripSummary>, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(lit(Blue, .26f)).clickable(onClickLabel = "Open", onClick = onClick).padding(16.dp)) {
    val ctx = LocalContext.current; val t = trips.firstOrNull()
    CardTitle("Trip log")
    if (t == null) { Text("Your next drive appears here by itself.", color = Soft, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp)); return@Column }
    val route by produceState<List<Pair<Double, Double>>>(emptyList(), t.id) { value = withContext(Dispatchers.IO) { runCatching { TripStore.route(ctx, t.id) }.getOrDefault(emptyList()) } }
    val places by produceState<Pair<String, String>?>(null, t.id) { value = withContext(Dispatchers.IO) { TripStore.places(ctx, t.id) } }
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        RouteThumb(route, consColor(t.per100), Modifier.size(84.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF15202F)))
        Column(Modifier.padding(start = 14.dp)) {
            Text(places?.let { (a, b) -> if (a == b) "Around $a" else "$a to $b" } ?: partOfDay(t.start), color = Ink, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${Units.df(t.km)}, ${agoFmt(t.end)}", color = Soft, fontSize = 14.sp)
            if (!t.per100.isNaN()) Text("${Units.ef(t.per100)} ${Units.eU}", color = consColor(t.per100), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    val week = remember(trips) { period(1, 0) }
    val km = week.parts.map { (_, a, b) -> trips.filter { it.start in a until b }.sumOf { it.km } }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.Bottom) {
        Text("This week", color = Soft, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(Units.df(km.sum(), 0), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
    Bars(km, week.parts.map { it.first.take(1) }, 54.dp, Modifier.padding(top = 8.dp)) { Blue }
}

/** Plain bars with a letter under each. */
@Composable
private fun Bars(v: List<Double>, names: List<String>?, height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, color: (Double) -> Color) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, tween(800, easing = FastOutSlowInEasing)) }
    val top = maxOf(1.0, v.maxOrNull() ?: 1.0)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        v.forEachIndexed { i, x -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().height(height)) {
                val h = maxOf(3.dp.toPx(), (size.height * x / top).toFloat() * grow.value)
                drawRoundRect(if (x <= 0) Color.White.copy(alpha = .1f) else color(x), Offset(0f, size.height - h), Size(size.width, h), CornerRadius(5.dp.toPx().coerceAtMost(h / 2)))
            }
            names?.let { Text(it[i], color = Soft, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp)) }
        } }
    }
}

/** Your last drives by how much they used, green frugal to orange heavy. */
@Composable
private fun EfficiencyCard(trips: List<TripSummary>, onClick: () -> Unit) {
    val last = trips.filter { it.km >= 1 && !it.per100.isNaN() }.take(14).reversed(); if (last.size < 3) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(lit(Blue, .16f)).clickable(onClick = onClick).padding(16.dp)) {
        CardTitle("How you've been driving")
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
            Text(Units.ef(allPer100(last)), color = Ink, fontSize = 38.sp, lineHeight = 40.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Medium)
            Text(" ${Units.eU}", color = Soft, fontSize = 15.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        Bars(last.map { it.per100 }, null, 60.dp, Modifier.padding(top = 10.dp), ::consColor)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Last ${last.size} drives" + (if (last.size < 6) null else vsUsual(allPer100(last.takeLast(3)), allPer100(last.dropLast(3)))?.let { (t, _) -> ". Lately " + t.replaceFirstChar(Char::lowercase) }).orEmpty(), color = Soft, fontSize = 13.sp, modifier = Modifier.weight(1f)); Text("Latest", color = Soft, fontSize = 13.sp) }
    }
}

/** This month's distance and cost, and the odometer. */
@Composable
private fun MonthCard(trips: List<TripSummary>, car: CarData, tariff: Double, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(lit(by = .14f)).clickable(onClick = onClick).padding(16.dp)) {
    val m = period(2, 0); val inside = trips.filter { it.start >= m.start }; val km = inside.sumOf { it.km }; val cost = inside.sumOf { it.kwh } * tariff * 1.1
    Stat("This month", f(Units.d(km), 0), Units.dU, Modifier.weight(1f))
    Stat("Electricity", "₹${rupees(cost)}", "", Modifier.weight(1f))
    Stat("Odometer", car.odoKm?.let { "%,d".format(Units.d(it.toDouble()).roundToInt()) } ?: "–", Units.dU, Modifier.weight(1.2f))
}

/** The readings you picked in the designer, two to a row unless placed full width. */
@Composable
fun MyReadings(ids: List<String>, snap: Snap, trips: List<TripSummary>, modifier: Modifier = Modifier) =
    Column(modifier) { remember(ids) { Dash.rows(ids) }.forEach { DashRow(it, snap, trips) } }

/** One row of your readings: a big section, a full width reading, or two halves. [still] skips the opening ripple (thumbnails). */
@Composable
fun DashRow(row: Dash.Line, snap: Snap, trips: List<TripSummary>, still: Boolean = false) {
    val car = snap.car
    val full = row.full?.let { Widgets.get(it) }
    when (full?.id) {
        null -> Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(row.left, row.right).forEach { id -> Widgets.get(id ?: "")?.let { WidgetCell(it, snap, false, still, Modifier.weight(1f)) } ?: Spacer(Modifier.weight(1f)) }
        }
        "cellmap" -> Column(Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(lit(Green)).padding(16.dp)) {
            Text("Cell map", color = Soft, fontSize = 13.sp)
            if (car.cells.count { it != null } >= 10) { Spacer(Modifier.height(10.dp)); CellMap(car.cells, ripple = !still) }
            else Text("Shows after connecting", color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        else -> WidgetCell(full, snap, true, still, Modifier.padding(vertical = 6.dp).fillMaxWidth())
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

/** The car standing still: for tiles and small previews. */
@Composable
fun CarStill(modifier: Modifier) {
    val ctx = LocalContext.current
    val img = remember { ctx.assets.open("stage/turn00.webp").use { BitmapFactory.decodeStream(it) }.asImageBitmap() }
    Image(img, "Kona", modifier, contentScale = ContentScale.Fit)
}

private fun groupTint(g: String) = when (g) { "Battery", "Charging" -> Green; "Tyres", "Temperatures" -> Amber; in Widgets.SCOPES -> Blue; else -> Page.HOME.tint }

/** One reading as a phone tile: label, value with unit, a level line if it has one, and a line under it. */
@Composable
fun DashTile(w: Widget, r: Reading, modifier: Modifier = Modifier, wide: Boolean = false) = Column(
    modifier.height(if (wide) 132.dp else TILE_H).clip(RoundedCornerShape(20.dp)).background(lit(groupTint(w.group), .18f)).padding(horizontal = 16.dp, vertical = 12.dp),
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

