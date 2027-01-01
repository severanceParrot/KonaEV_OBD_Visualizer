package com.akki.konatrip

import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where you are going, and the way there. [pts] = points the same distance apart along the road, lat and lon; [high] = metres above sea at each,
 * empty when that couldn't be read. Maps give the distance and the hills; the battery sum is the app's own, from how this car has driven.
 */
class Goal(val name: String, val km: Double, val minutes: Double, val pts: List<Pair<Double, Double>>, val high: List<Double>) {
    val to get() = pts.last()
    fun json() = JSONObject().put("name", name).put("km", km).put("min", minutes).put("pts", JSONArray(pts.flatMap { listOf(it.first, it.second) })).put("high", JSONArray(high)).toString()

    /** How far along (0..1) and how far off the road (km) a place is. ponytail: nearest stretch wins, so a road that passes the same spot twice can jump ahead. */
    fun along(lat: Double, lon: Double): Pair<Double, Double> {
        val kx = 111.32 * cos(Math.toRadians(lat))
        fun x(p: Pair<Double, Double>) = (p.second - lon) * kx
        fun y(p: Pair<Double, Double>) = (p.first - lat) * 110.57
        var best = 0.0; var off = Double.MAX_VALUE
        for (i in 0 until pts.size - 1) { val ax = x(pts[i]); val ay = y(pts[i]); val dx = x(pts[i + 1]) - ax; val dy = y(pts[i + 1]) - ay; val l = dx * dx + dy * dy
            val t = if (l == 0.0) 0.0 else (-(ax * dx + ay * dy) / l).coerceIn(0.0, 1.0); val d = hypot(ax + t * dx, ay + t * dy); if (d < off) { off = d; best = (i + t) / (pts.size - 1) } }
        return best to off
    }
    /** Metres up and down from [from] (0..1) to the end. Heights are good to several metres, so wiggles under 8 m aren't hills. */
    fun climb(from: Double = 0.0): Pair<Double, Double> {
        if (high.size < 2) return 0.0 to 0.0
        var up = 0.0; var down = 0.0; var at = high(from); for (i in high.indices) { if (i <= from * (high.size - 1)) continue; val h = high[i]; if (abs(h - at) >= 8 || i == high.size - 1) { if (h > at) up += h - at else down += at - h; at = h } }
        return up to down
    }
    fun high(at: Double): Double { val q = at.coerceIn(0.0, 1.0) * (high.size - 1); val i = q.toInt().coerceAtMost(high.size - 2); return high[i] + (high[i + 1] - high[i]) * (q - i) }

    companion object {
        fun of(s: String): Goal { val o = JSONObject(s); val p = o.getJSONArray("pts"); val h = o.getJSONArray("high"); return Goal(o.getString("name"), o.getDouble("km"), o.getDouble("min"), List(p.length() / 2) { p.getDouble(2 * it) to p.getDouble(2 * it + 1) }, List(h.length()) { h.getDouble(it) }) }
        /** [line] cut into [n] points the same distance apart. */
        fun even(line: List<Pair<Double, Double>>, n: Int): List<Pair<Double, Double>> {
            fun d(a: Pair<Double, Double>, b: Pair<Double, Double>) = hypot((a.first - b.first) * 110.57, (a.second - b.second) * 111.32 * cos(Math.toRadians(a.first)))
            val at = line.zipWithNext(::d).runningFold(0.0, Double::plus); var i = 0
            return List(n) { k -> val want = at.last() * k / (n - 1); while (i < line.size - 2 && at[i + 1] < want) i++; val t = (at[i + 1] - at[i]).let { l -> if (l == 0.0) 0.0 else ((want - at[i]) / l).coerceIn(0.0, 1.0) }
                line[i].first + (line[i + 1].first - line[i].first) * t to line[i].second + (line[i + 1].second - line[i].second) * t }
        }
    }
}

/** What is left when you get there. [soc] = the likely %, below 0 = it doesn't reach; [low] = after a drive as thirsty as your worse ones. [back] = after driving home again too. */
class Arrival(val goal: Goal, val km: Double, val minutes: Double, val soc: Double, val low: Double, val back: Double, val at: Double, val from: Double)

/** kWh/100 km to expect on a road driven at [kmh] on average: your usual, or on a fast road what your own fast drives took; without those, physics. */
fun roadPer100(usual: Double, kmh: Double, trips: List<TripSummary>): Double {
    if (kmh < 60) return usual
    val known = trips.filter { it.km >= 1 && it.kwh > 0 }; val fast = known.filter { it.avgKmh >= 50 }; val km = fast.sumOf { it.km }
    return if (km >= 30) usual + (allPer100(fast) / allPer100(known) - 1) * usual * km / (km + 30) else maxOf(usual, Insights.steadyPer100(minOf(kmh * 1.1, 110.0), Insights.AUX_GUESS))
}

/** [per100] = what this car uses now (see [predict]), which already holds the hills of your usual roads: only what this road has more is added. */
fun arrive(g: Goal, at: Double, soc: Double, soh: Double?, per100: Double, trips: List<TripSummary>): Arrival {
    val km = g.km * (1 - at); val full = kwhLeft(100.0, soh); val long = trips.filter { it.km >= 3 && it.kwh > 0 }
    val use = roadPer100(per100, if (g.minutes > 0) g.km / g.minutes * 60 else 0.0, trips) * km / 100
    val own = if (long.isEmpty()) 0.0 else long.sumOf { (hillKwh(it.climbM) + hillKwh(-it.descentM)).coerceAtLeast(0.0) } / long.sumOf { it.km }
    fun hills(up: Double, down: Double) = maxOf(hillKwh(up) + hillKwh(-down) - own * km, hillKwh(up - down)) // never less than the height itself
    val (up, down) = g.climb(at); val there = use + hills(up, down); val home = use + hills(down, up)
    // how far your drives stray from their average, more for short ones, so over this distance a little less than that
    val mean = allPer100(long); val spread = if (long.size < 5) .15 else sqrt(long.sumOf { (it.per100 / mean - 1).let { d -> d * d } * it.km } / long.sumOf { it.km }).coerceIn(.06, .25)
    fun pct(kwh: Double) = kwh / full * 100
    return Arrival(g, km, g.minutes * (1 - at), soc - pct(there), soc - pct(there + use * spread), soc - pct(there + home), at, soc)
}

/** The destination, kept until you get there or clear it. Distances and hills come from services that need no account; only the two places are sent. */
object Goals {
    private var loaded: String? = null; private var g by mutableStateOf<Goal?>(null)
    private fun f(c: Context) = File(Cars.dir(c), "goal.json")
    fun now(c: Context): Goal? { if (loaded != Cars.now.folder) { loaded = Cars.now.folder; g = runCatching { Goal.of(f(c).readText()) }.getOrNull() }; return g }
    fun set(c: Context, n: Goal?) { loaded = Cars.now.folder; g = n; if (n == null) f(c).delete() else f(c).writeText(n.json()) }

    /** The last six places, newest first: name, lat, lon. */
    fun recent(c: Context) = Cars.prefs(c, "places").getString("v", null)?.let { s -> runCatching { JSONArray(s).let { a -> List(a.length()) { i -> a.getJSONArray(i).let { Triple(it.getString(0), it.getDouble(1), it.getDouble(2)) } } } }.getOrNull() }.orEmpty()
    fun remember(c: Context, p: Triple<String, Double, Double>) = Cars.prefs(c, "places").edit().putString("v", JSONArray((listOf(p) + recent(c).filter { it.first != p.first }).take(6).map { JSONArray(listOf(it.first, it.second, it.third)) }).toString()).apply()

    /** Places called [text], nearest to you first when the phone knows where that is. "12.97, 77.59" works too. Empty = none found; throws without internet. */
    @Suppress("DEPRECATION") // the newer one needs Android 13
    fun find(c: Context, text: String, near: Pair<Double, Double>?): List<Triple<String, Double, Double>> {
        Regex("""^\s*(-?\d{1,2}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)\s*$""").find(text)?.let { return listOf(Triple(text.trim(), it.groupValues[1].toDouble(), it.groupValues[2].toDouble())) }
        val g = android.location.Geocoder(c)
        // around you first, then anywhere: "City Centre" is in every town
        val l = near?.let { (a, b) -> g.getFromLocationName(text, 4, a - 1.5, b - 1.5, a + 1.5, b + 1.5) }.orEmpty().ifEmpty { g.getFromLocationName(text, 4).orEmpty() }
        return l.map { Triple(it.getAddressLine(0) ?: it.featureName ?: text, it.latitude, it.longitude) }.distinctBy { it.first }
    }

    /** Places that could be meant while [text] is still being typed, from Photon's free search. Only roughly where you are goes along. ponytail: meant for occasional use, so run our own Photon or pay for a service before the app goes public. */
    fun suggest(text: String, near: Pair<Double, Double>?) = parsePlaces(get("https://photon.komoot.io/api?q=${java.net.URLEncoder.encode(text, "UTF-8")}&limit=5&lang=en" + near?.let { (a, b) -> "&lat=%.1f&lon=%.1f".format(Locale.US, a, b) }.orEmpty()))
    /** Photon's answer as (name, then area and town; lat; lon). */
    fun parsePlaces(o: JSONObject): List<Triple<String, Double, Double>> { val a = o.getJSONArray("features")
        return List(a.length()) { a.getJSONObject(it) }.mapNotNull { f -> val p = f.getJSONObject("properties"); val at = f.getJSONObject("geometry").getJSONArray("coordinates"); fun s(k: String) = p.optString(k).ifBlank { null }
            val street = s("street")?.let { listOfNotNull(s("housenumber"), it).joinToString(" ") }; val name = (s("name") ?: street)?.replace(',', ' ') ?: return@mapNotNull null
            Triple((listOf(name) + listOfNotNull(street, s("district") ?: s("locality"), s("city") ?: s("county"), s("state")).filter { it != name }.distinct()).joinToString(", "), at.getDouble(1), at.getDouble(0)) }.distinctBy { it.first } }

    private fun get(u: String): JSONObject { val h = URL(u).openConnection() as HttpURLConnection; h.connectTimeout = 10_000; h.readTimeout = 15_000; h.setRequestProperty("User-Agent", "Voltbook/Android")
        try { if (h.responseCode != 200) throw IOException("${h.responseCode}"); return JSONObject(h.inputStream.use { it.readBytes().decodeToString() }) } finally { h.disconnect() } }
    private fun n(v: Double) = "%.5f".format(Locale.US, v)

    fun route(name: String, from: Pair<Double, Double>, to: Pair<Double, Double>): Goal {
        val r = parseRoute(get("https://routing.openstreetmap.de/routed-car/route/v1/driving/${n(from.second)},${n(from.first)};${n(to.second)},${n(to.first)}?overview=full&geometries=geojson")) ?: throw IOException("no road")
        // without heights it is still worth having: the page says hills aren't counted
        val high = runCatching { val a = get("https://api.open-meteo.com/v1/elevation?latitude=${r.third.joinToString(",") { n(it.first) }}&longitude=${r.third.joinToString(",") { n(it.second) }}").getJSONArray("elevation"); List(a.length()) { a.getDouble(it) } }.getOrNull()?.takeIf { it.size == r.third.size && it.none(Double::isNaN) }.orEmpty()
        return Goal(name, r.first, r.second, r.third, high)
    }
    /** (km, minutes, a hundred points along it) from OSRM's answer; null when it found no road. */
    fun parseRoute(o: JSONObject): Triple<Double, Double, List<Pair<Double, Double>>>? {
        if (o.optString("code") != "Ok") return null
        val r = o.getJSONArray("routes").getJSONObject(0); val p = r.getJSONObject("geometry").getJSONArray("coordinates"); if (p.length() < 2) return null
        return Triple(r.getDouble("distance") / 1000, r.getDouble("duration") / 60, Goal.even(List(p.length()) { p.getJSONArray(it).let { q -> q.getDouble(1) to q.getDouble(0) } }, 100))
    }

    /** Where the phone last was, however long ago: near enough to put places around you first. */
    fun near(c: Context): Pair<Double, Double>? = TripService.live.value.at ?: try { c.getSystemService(LocationManager::class.java).let { m -> m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) } }.maxByOrNull { it.time }?.let { it.latitude to it.longitude } } catch (_: SecurityException) { null }

    /** Where the phone is: what it last knew if that is fresh, or else a new fix within 12 s. Null without permission or signal. */
    suspend fun here(c: Context): Pair<Double, Double>? {
        TripService.live.value.at?.let { return it }
        val m = c.getSystemService(LocationManager::class.java)
        return try {
            val old = m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) }.maxByOrNull { it.time }?.takeIf { System.currentTimeMillis() - it.time < 600_000 }
            (old ?: kotlinx.coroutines.withTimeoutOrNull(12_000) { kotlinx.coroutines.suspendCancellableCoroutine<Location?> { k ->
                val stop = android.os.CancellationSignal(); k.invokeOnCancellation { stop.cancel() }
                m.getCurrentLocation(if (m.isProviderEnabled(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER, stop, c.mainExecutor) { if (k.isActive) k.resumeWith(Result.success(it)) } } })?.let { it.latitude to it.longitude }
        } catch (_: SecurityException) { null }
    }

    @Volatile private var askedAt = 0L
    /** While driving: ends it on arrival, and asks for a new way when you have left this one, at most once every two minutes. */
    fun follow(c: Context, at: Pair<Double, Double>) {
        val g = now(c) ?: return; val (t, off) = g.along(at.first, at.second); val t0 = System.currentTimeMillis()
        if (g.km * (1 - t) < .25 && off < .3) return set(c, null)
        if (off < maxOf(1.0, g.km / 150) || t0 - askedAt < 120_000) return
        askedAt = t0; kotlin.concurrent.thread { runCatching { route(g.name, at, g.to) }.onSuccess { if (now(c) === g) set(c, it) } }
    }
}

/** Battery on arrival, from where the car is now; null without a destination or a battery reading. */
fun Snap.arrival(g: Goal?): Arrival? = if (g == null || soc == null) null else arrive(g, live.at?.let { g.along(it.first, it.second).first } ?: 0.0, soc!!, car.soh, per100, trips)

/** Where to, and what is left when you get there. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Destination(s: Snap, facts: Facts?) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val g = Goals.now(ctx); val a = s.arrival
    var text by rememberSaveable { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var wrong by remember { mutableStateOf<String?>(null) }; var found by remember { mutableStateOf<List<Triple<String, Double, Double>>>(emptyList()) }
    fun run(f: suspend () -> Unit) { if (busy) return; busy = true; wrong = null; scope.launch { try { f() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; wrong = if (e.message == "no road") "No road found to there." else "Couldn't reach the map service. Check the internet and try again." } finally { busy = false } } }
    fun go(p: Triple<String, Double, Double>) = run {
        val me = withContext(Dispatchers.IO) { Goals.here(ctx) }; if (me == null) { wrong = "The phone doesn't know where it is yet. Turn on location, allow it for Voltbook, and try again."; return@run }
        val n = withContext(Dispatchers.IO) { Goals.route(p.first.substringBefore(',').ifBlank { p.first }, me, p.second to p.third) }
        if (n.km < .3) { wrong = "You are already there."; return@run }; Goals.remember(ctx, p); Goals.set(ctx, n); found = emptyList(); text = ""
    }
    if (g != null) { val km = a?.km ?: g.km; val min = a?.minutes ?: g.minutes
        Sec(if (a == null) "To ${g.name}" else if (a.soc < 1) "Won't reach ${g.name}" else "${a.soc.roundToInt()}% when you reach ${g.name}", "${Units.df(km, if (km < 10) 1 else 0)}, about ${durFmt(min)} without traffic.") {
            if (a == null) Note("Shows once the car's battery has been read.") else {
                Way(a); Spacer(Modifier.height(12.dp))
                Pairs(listOf((if (a.low < 1) "May not reach" else "${a.low.roundToInt()}%") to "if it takes as much as your thirstier drives", (if (a.back < 1) "Not without a charge" else "${a.back.roundToInt()}%") to "after driving back again too"))
                // enough to arrive with 15 %, on a thirsty drive
                val need = a.from - a.low + 15
                listOfNotNull(if (a.low >= 15) null else if (need <= 100) "Leave with at least ${need.roundToInt()}% to be sure of 15% there." else "It takes a charge on the way.",
                    if (a.low < 40 && facts?.fallsAway == true) "Your battery runs out faster at the bottom, so expect less than this." else if (a.low < 30 && !Cars.now.sendsAll && facts?.fallsAway == null) "No drives that low yet, so the app can't tell how your battery behaves down there. Keep a margin." else null,
                    if (g.high.isEmpty()) "The heights couldn't be read, so hills aren't counted." else null).forEach { Spacer(Modifier.height(10.dp)); Note(it) }
            }
            Spacer(Modifier.height(14.dp)); Go("Open in Maps") { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${g.to.first},${g.to.second}"))) }.onFailure { wrong = "No maps app on this phone." } }
            Spacer(Modifier.height(8.dp)); Go("Clear", false) { Goals.set(ctx, null) }; wrong?.let { Spacer(Modifier.height(8.dp)); Note(it) }
            Spacer(Modifier.height(10.dp)); androidx.compose.foundation.layout.Box(Modifier.press("Report a mistake in the map") { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/fixthemap"))) } }) { Note("Road © OpenStreetMap contributors, by FOSSGIS. Heights: Copernicus, by Open-Meteo. The battery sum is this app's, from your own drives.") }
        }
    } else Sec("Where to?", "See what's left in the battery when you get there.") {
        fun search() { if (text.isNotBlank()) run { val l = withContext(Dispatchers.IO) { Goals.find(ctx, text.trim(), Goals.here(ctx)) }; if (l.isEmpty()) wrong = "Nothing found. Add the area or the town." else found = l } }
        var hints by remember { mutableStateOf<List<Triple<String, Double, Double>>>(emptyList()) }; var mute by remember { mutableStateOf(false) }; val view = remember { BringIntoViewRequester() }
        LaunchedEffect(text) { val q = text.trim(); mute = false; if (q.length < 3 || q.none(Char::isLetter)) { hints = emptyList(); return@LaunchedEffect }
            delay(500) // once you pause, not for every letter
            try { hints = withContext(Dispatchers.IO) { Goals.suggest(q, Goals.near(ctx)) } } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; hints = emptyList(); mute = true } }
        LaunchedEffect(hints) { if (hints.isNotEmpty()) { delay(50); view.bringIntoView() } } // out from under the keyboard
        Column(Modifier.bringIntoViewRequester(view)) {
        OutlinedTextField(text, { text = it; found = emptyList(); wrong = null }, Modifier.fillMaxWidth(), label = { androidx.compose.material3.Text("Place or address") }, singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }))
        if (found.isEmpty() && !busy) Places(hints, ::go)
        }
        if (mute && found.isEmpty() && !busy) { Spacer(Modifier.height(8.dp)); Note("Suggestions aren't loading. Type the whole name and press Work it out.") }
        Spacer(Modifier.height(10.dp))
        if (found.isEmpty()) Go(if (busy) "Looking…" else "Work it out") { search() }
        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Note(if (busy) "Working out the way…" else "Which one?"); found.forEach { p -> Go(p.first, false) { go(p) } } }
        wrong?.let { Spacer(Modifier.height(8.dp)); Note(it) }
        val old = remember { Goals.recent(ctx) }; if (old.isNotEmpty() && found.isEmpty()) Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { old.forEach { p -> Chip(p.first.substringBefore(','), Blue, Modifier.press("Go to ${p.first}") { go(p) }, big = true) } }
        Spacer(Modifier.height(10.dp)); Note("Your position and the place go to OpenStreetMap's route service to find the road, points along it to Open-Meteo for the hills, and what you type to Photon for suggestions and to Google's place search.")
    }
}

/** Places to pick from, each with where it is under its name. */
@Composable
fun Places(l: List<Triple<String, Double, Double>>, pick: (Triple<String, Double, Double>) -> Unit) = l.forEach { p ->
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).press("Go to ${p.first}") { pick(p) }.padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.Center) {
        Text(p.first.substringBefore(','), color = Ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        p.first.substringAfter(", ", "").let { if (it.isNotEmpty()) Text(it, color = Dim, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }

/** The battery falling along the way, over the hills it crosses. */
@Composable
private fun Way(a: Arrival) { val m = pen(); val g = LocalGrow.current; val c = levelColor(a.soc.coerceIn(0.0, 100.0))
    Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = "Battery from ${a.from.roundToInt()} to ${a.soc.roundToInt()} percent" }) {
        val top = 30.dp.toPx(); val foot = size.height - 24.dp.toPx(); val w = size.width; val hi = a.goal.high
        fun y(p: Double) = (top + (a.from - p) / a.from.coerceAtLeast(1.0) * (foot - top)).toFloat().coerceAtMost(foot) // from now's level down to empty
        if (hi.size > 1) { val n = 60; val h = List(n + 1) { a.goal.high(a.at + (1 - a.at) * it / n) }; val lo = h.min(); val span = maxOf(h.max() - lo, 60.0)
            drawPath(Path().apply { moveTo(0f, foot); h.forEachIndexed { i, v -> lineTo(w * i / n, (foot - (6.dp.toPx() + (v - lo) / span * (foot - top) * .45f) * g.value).toFloat()) }; lineTo(w, foot); close() }, pal.off.copy(alpha = .6f))
            say(m, "Hills, ${(h.max() - lo).roundToInt()} m from low to high", 0f, foot + 5.dp.toPx(), Dim, 13) }
        // ponytail: a straight fall from start to end; hills move the end, not the shape between
        val x = w * (if (a.soc < 0) (a.from / (a.from - a.soc)).toFloat() else 1f); val ye = y(a.soc)
        drawLine(Edge, Offset(0f, foot), Offset(w, foot), 1.5f)
        drawPath(Path().apply { moveTo(0f, y(a.from)); lineTo(x * g.value, y(a.from) + (ye - y(a.from)) * g.value) }, c, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        say(m, "${a.from.roundToInt()}% now", 0f, 2.dp.toPx(), Ink, 15, FontWeight.SemiBold); say(m, if (a.soc < 1) "Empty here" else "${a.soc.roundToInt()}% there", x, if (ye + 30.dp.toPx() < foot) ye + 8.dp.toPx() else ye - 34.dp.toPx(), c.text, 15, FontWeight.Bold, if (x > w * .7f) 1f else .5f)
    }
}
