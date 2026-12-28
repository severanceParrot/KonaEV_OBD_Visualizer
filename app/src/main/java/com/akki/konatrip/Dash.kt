package com.akki.konatrip

import android.content.Context
import kotlin.math.roundToInt

/** Everything a dashboard reads from: the car (live, or last known), trips and the run since the last full charge. */
class Snap(val car: CarData, val live: LiveState, val trips: List<TripSummary>, val tally: Tally?,
           val now: Long = System.currentTimeMillis(), val tariff: Double = 8.0) {
    val soc get() = car.socDisplay ?: car.socBms
    /** Your recent driving, moved by today's temperature and how this trip is going. Same everywhere range is shown. */
    val prediction = predict(trips, live.trip?.takeIf { live.recording }, car.outdoorC)
    val per100 = prediction.per100
    /** What moved the range most, e.g. "Faster driving −9 km"; null when it's about your usual. */
    val rangeWhy get() = soc?.let { prediction.why(kwhLeft(it, car.soh)) }
    val rangeKm get() = soc?.let { kwhLeft(it, car.soh) / per100 * 100 }
    /** This trip while recording, else the last one. */
    val trip get() = live.trip?.takeIf { live.recording } ?: trips.firstOrNull()
    val ready get() = live.running && live.car.socBms != null
    /** The trip being driven now, the last finished one, and everything driven since the last (full) charge. */
    val current get() = live.trip?.takeIf { live.recording }?.let { Span.of(it, tariff) }
    val last get() = trips.firstOrNull()?.let { Span.of(it, tariff) }
    val sinceFull get() = tally?.let { t -> Span.of(t, trips.filter { it.start >= t.at }) }
}

/** Driving over some stretch (a trip, or since a charge), the same figures whatever the stretch. */
class Span(val km: Double, val minutes: Double, val kwh: Double, val per100: Double, val regen: Double, val used: Double,
           val cost: Double, val maxKmh: Double? = null, val score: Int? = null, val trips: Int = 1) {
    val avgKmh get() = if (minutes > 0.5) km / (minutes / 60) else 0.0
    companion object {
        fun of(t: TripSummary, tariff: Double) = Span(t.km, t.minutes, t.kwh, t.per100, t.regenKwh,
            (t.socStart - t.socEnd).takeIf { !it.isNaN() }?.coerceAtLeast(0.0) ?: 0.0, t.kwh * tariff * 1.1, t.maxKmh, t.score)
        fun of(t: Tally, trips: List<TripSummary>) =
            Span(t.km, trips.sumOf { it.minutes }, t.kwh, t.per100, t.regenKwh, t.pctUsed, t.rupees, trips.maxOfOrNull { it.maxKmh }, trips = trips.size)
    }
}

/** One shown value: "24" "°C", with an optional line under it. [warn] = amber. [bar] 0..1 draws a level line (battery). */
class Reading(val value: String, val unit: String = "", val sub: String? = null, val warn: Boolean = false, val bar: Double? = null)

/**
 * A reading that can go on a dashboard. [big] ones are whole sections (full width only) on the phone. [group] is the
 * category it's listed under; for trip and charge figures it also says which stretch, so [name] reads
 * "Average speed, last trip" and the tile's line under the value starts with the stretch.
 */
class Widget(val id: String, val label: String, val group: String, val big: Boolean = false, val phoneOnly: Boolean = false, val read: (Snap) -> Reading) {
    val name get() = if (group in Widgets.SCOPES) "$label, ${group.lowercase()}" else label
}

/** "2 d 4 h", "5 h 10 min", "12 min". */
fun spanFmt(ms: Long): String {
    val m = ms / 60_000
    return when { m < 60 -> "$m min"; m < 48 * 60 -> "${m / 60} h ${m % 60} min"; else -> "${m / 1440} d ${(m % 1440) / 60} h" }
}

/** Four wheel values as "front front · rear rear". */
private fun pairs(v: List<String>) = "${v[0]} ${v[1]} · ${v[2]} ${v[3]}"

object Widgets {
    const val CURRENT = "Current trip"; const val LAST = "Last trip"; const val FULL = "Since full charge"
    val SCOPES = setOf(CURRENT, LAST, FULL)
    private val TYRES = listOf("Front left", "Front right", "Rear left", "Rear right")
    private fun tyre(i: Int) = Widget("tyre$i", "Tyre ${TYRES[i].lowercase()}", "Tyres") { s ->
        val t = s.car.tyres?.getOrNull(i)
        Reading(Units.pf(t?.first), Units.pU, t?.let { "${Units.deg(it.second.toDouble())} · ${TYRES[i].lowercase()}" }, t != null && t.first < 30)
    }

    /** The same figures for each stretch: ids "cur.km", "last.km", "full.km" and so on. */
    private fun stretch(key: String, group: String): List<Widget> {
        fun pick(s: Snap) = when (key) { "cur" -> s.current; "last" -> s.last; else -> s.sinceFull }
        fun sub(s: Snap) = when (key) {
            "cur" -> "This trip"
            "last" -> s.trips.firstOrNull()?.let { "Last trip · ${agoFmt(it.end)}" } ?: "Last trip"
            else -> s.tally?.let { if (it.full) "Since full charge" else "Since ${it.fromPct.roundToInt()}% charge" } ?: ""
        }
        val none = when (key) { "cur" -> "This trip · when driving"; "last" -> "Last trip · none yet"; else -> "Since full charge · after one" }
        fun w(id: String, label: String, v: (Span) -> Reading?) = Widget("$key.$id", label, group) { s ->
            val r = pick(s)?.let(v)
            if (r == null) Reading("––", "", none) else Reading(r.value, r.unit, r.sub ?: sub(s), r.warn)
        }
        return listOfNotNull(
            w("km", "Distance") { Reading(f(Units.d(it.km), if (key == "full") 0 else 1), Units.dU) },
            w("drive", "Driving time") { Reading(durFmt(it.minutes)) },
            w("kwh", "Energy used") { Reading(f(it.kwh), "kWh") },
            w("eff", "Efficiency") { Reading(Units.ef(it.per100.takeIf { p -> !p.isNaN() }), Units.eU) },
            w("speed", "Average speed") { Reading(f(Units.spd(it.avgKmh), 0), Units.sU) },
            w("max", "Top speed") { it.maxKmh?.let { m -> Reading(f(Units.spd(m), 0), Units.sU) } },
            w("regen", "Regenerated") { Reading(f(it.regen), "kWh") },
            w("used", "Battery used") { Reading("${it.used.roundToInt()}", "%") },
            w("cost", "Cost") { Reading("₹${rupees(it.cost)}") },
            if (key != "full") w("score", "Driving score") { it.score?.let { sc -> Reading("$sc", "/ 100") } } else null,
            if (key == "full") w("trips", "Trips") { Reading("${it.trips}") } else null,
            if (key == "full") Widget("full.time", "Time elapsed", group) { s ->
                s.tally?.let { Reading(spanFmt(s.now - it.at), "", sub(s)) } ?: Reading("––", "", none) } else null,
        )
    }

    val all: List<Widget> = listOf(
        // ---- Car ----
        Widget("carpic", "Car picture", "Car") { s -> Reading("Kona Electric", "", if (s.ready) "Ready" else null) },
        Widget("model", "Car model", "Car") { Reading("Kona Electric", "", "${f(CAPACITY_KWH)} kWh battery") },
        Widget("status", "Status", "Car") { s ->
            Reading(when { s.live.charge != null -> "Charging"; s.live.recording -> "Driving"; s.ready -> "Ready"; else -> "Parked" })
        },
        Widget("odo", "Odometer", "Car") { s -> Reading(s.car.odoKm?.let { "%,d".format(Units.d(it.toDouble()).roundToInt()) } ?: "––", Units.dU) },
        Widget("speed", "Speed", "Car") { s -> Reading(f(s.live.kmh?.takeIf { s.live.recording }?.let { Units.spd(it) } ?: 0.0, 0), Units.sU) },
        Widget("power", "Power", "Car") { s -> Reading(f(s.live.car.powerKw, 0), "kW", "Live, minus = regen") },
        Widget("aux", "12 V battery", "Car") { s -> Reading(f(s.car.auxV), "V", null, (s.car.auxV ?: 13.0) < 12.2) },
        Widget("car", "Car with tyre pressures", "Car", big = true) { s -> Reading(if (s.ready) "READY" else "OFF") },
        // ---- Battery ----
        Widget("soc", "Battery level", "Battery") { s -> Reading(s.soc?.let { "${it.roundToInt()}" } ?: "––", "%", null, (s.soc ?: 100.0) <= 15, s.soc?.let { it / 100 }) },
        Widget("range", "Range", "Battery") { s -> Reading(s.rangeKm?.let { "${Units.d(it).roundToInt()}" } ?: "––", Units.dU, "At ${Units.ef(s.per100)} ${Units.eU}") },
        Widget("kwhleft", "Energy left", "Battery") { s -> Reading(f(s.soc?.let { kwhLeft(it, s.car.soh) }), "kWh", "Of ${f(CAPACITY_KWH)} kWh") },
        Widget("eff", "Your efficiency", "Battery") { s -> Reading(Units.ef(s.per100), Units.eU, "Recent driving") },
        Widget("soh", "Battery health", "Battery") { s -> Reading(f(s.car.soh), "%", sohVerdict(s.car.soh), (s.car.soh ?: 100.0) < 88) },
        Widget("cycles", "Battery cycles", "Battery") { s -> Reading(s.car.cedKwh?.let { "${(it / CAPACITY_KWH).roundToInt()}" } ?: "––") },
        Widget("cells", "Cell spread", "Battery") { s ->
            val mv = if (s.car.cellMaxV != null && s.car.cellMinV != null) (s.car.cellMaxV - s.car.cellMinV) * 1000 else null
            Reading(f(mv, 0), "mV", "Highest to lowest cell", (mv ?: 0.0) > 40)
        },
        Widget("cellmap", "Cell map", "Battery", big = true, phoneOnly = true) { s -> Reading("${s.car.cells.count { it != null }}", "cells") },
        // ---- Charging ----
        Widget("chg.kw", "Charging power", "Charging") { s ->
            Reading(if (s.live.charge != null) f(s.live.car.powerKw?.let { -it }, 1) else "––", "kW", if (s.live.charge != null) "Charging now" else "Not charging")
        },
        Widget("chg.added", "Charge added", "Charging") { s ->
            s.live.charge?.let { Reading(f(it.kwh), "kWh", "${it.socFrom.roundToInt()}% to ${(s.soc ?: it.socTo).roundToInt()}%") } ?: Reading("––", "kWh", "Not charging")
        },
        Widget("lastcharge", "Last charge", "Charging") { s ->
            s.tally?.let { Reading("${it.fromPct.roundToInt()}%", "", agoFmt(it.at).replaceFirstChar { c -> c.uppercase() }) } ?: Reading("––", "", "None logged yet")
        },
    ) + stretch("cur", CURRENT) + stretch("last", LAST) + stretch("full", FULL) + listOf(
        // ---- Temperatures ----
        Widget("outside", "Outside", "Temperatures") { s -> Reading(Units.deg(s.car.outdoorC), "") },
        Widget("cabin", "Cabin", "Temperatures") { s -> Reading(Units.deg(s.car.indoorC), "") },
        Widget("batt", "Battery temperature", "Temperatures") { s ->
            val hi = s.car.battMaxC
            Reading(battRange(s.car.battMinC, hi), "", if ((hi ?: 0) >= 40) "Warm" else null, (hi ?: 0) >= 40)
        },
        Widget("coolant", "Coolant", "Temperatures") { s -> Reading(Units.deg(s.car.inletC?.toDouble()), "") },
        // ---- Tyres ----
        Widget("tyres", "Tyre pressures", "Tyres") { s ->
            val t = s.car.tyres
            Reading(t?.let { pairs(it.map { x -> Units.pf(x.first) }) } ?: "––", Units.pU, "Front L R · rear L R", t?.any { it.first < 30 } == true)
        },
        Widget("tyretemps", "Tyre temperatures", "Tyres") { s ->
            Reading(s.car.tyres?.let { t -> pairs(t.map { Units.deg(it.second.toDouble()) }) } ?: "––", "", "Front L R · rear L R")
        },
        tyre(0), tyre(1), tyre(2), tyre(3),
        // ---- The original Car tab, as whole sections ----
        Widget("s.charge", "Range and charge", "Original sections", big = true, phoneOnly = true) { s -> Reading(s.rangeKm?.let { "${Units.d(it).roundToInt()}" } ?: "––", Units.dU) },
        Widget("s.health", "Battery health and cells", "Original sections", big = true, phoneOnly = true) { s -> Reading(f(s.car.soh), "%") },
        Widget("s.odo", "Odometer, cycles and 12 V", "Original sections", big = true, phoneOnly = true) { s -> Reading(s.car.odoKm?.let { "%,d".format(Units.d(it.toDouble()).roundToInt()) } ?: "––", Units.dU) },
    )
    private val byId = all.associateBy { it.id }
    /** Ids from 0.31, when trip readings followed the trip being driven, else the last one. */
    private val OLD = mapOf("trip.km" to "last.km", "trip.eff" to "last.eff", "trip.time" to "last.drive", "trip.energy" to "last.kwh",
        "trip.speed" to "last.speed", "trip.score" to "last.score")
    fun alias(id: String) = OLD[id] ?: id
    fun get(id: String) = byId[id]
    val groups get() = all.map { it.group }.distinct()
}

/** One page of the car screen: one of the four built-in pages, or your own page of readings. */
data class CarPage(val builtin: String? = null, val title: String = "", val tiles: List<String> = emptyList()) {
    val name get() = builtin?.let { Dash.BUILTIN[it] } ?: title.ifBlank { "My page" }
}

/**
 * Which readings each dashboard shows, in order. The defaults are the layouts the app always had.
 * Stored as plain text: the phone as "id,id,…", the car as one page per line ("p.car", or "c|Title|id,id,…").
 */
object Dash {
    /**
     * Phone dashboard entries are "id", or "id:l" / "id:r" / "id:w" to pin it to the left or right half, or full width.
     * Plain ids fill the next free half. Big sections are always full width.
     */
    fun id(t: String) = t.substringBefore(':')
    fun place(t: String) = t.substringAfter(':', "")
    fun placed(t: String, p: String) = if (p.isEmpty()) id(t) else "${id(t)}:$p"

    /** One row of the phone dashboard: a full width item, or a left and a right half (either may be empty). */
    data class Line(val left: String? = null, val right: String? = null, val full: String? = null)

    fun rows(tokens: List<String>): List<Line> {
        val out = mutableListOf<Line>(); var open: String? = null // a left half waiting for its right
        fun flush() { open?.let { out += Line(left = it) }; open = null }
        tokens.forEach { t ->
            val i = id(t); val w = Widgets.get(i) ?: return@forEach
            when {
                w.big || place(t) == "w" -> { flush(); out += Line(full = i) }
                place(t) == "l" -> { flush(); open = i }
                open != null -> { out += Line(open, i); open = null }
                place(t) == "r" -> out += Line(right = i)
                else -> open = i
            }
        }
        flush(); return out
    }
    /** Where each id ends up: "l", "r" or "w". */
    fun sides(tokens: List<String>) = rows(tokens).flatMap { l -> listOfNotNull(l.left?.to("l"), l.right?.to("r"), l.full?.to("w")) }.toMap()

    val PHONE_DEFAULT = listOf("car", "s.charge", "s.health", "s.odo")
    val BUILTIN = linkedMapOf("p.car" to "Car", "p.trip" to "Current trip", "p.range" to "Range since full charge", "p.tyres" to "Tyres and temperatures")
    val CAR_DEFAULT = BUILTIN.keys.map { CarPage(it) }
    /** Readings on one of your car pages; more gets too small to read on a 7 inch screen. */
    const val MAX_TILES = 6
    /** Android Auto shows at most 4 tabs. */
    const val MAX_PAGES = 4

    fun encodePhone(ids: List<String>) = ids.joinToString(",")
    fun decodePhone(s: String?) = s?.split(',')?.map { placed(Widgets.alias(id(it)), place(it)) }?.filter { Widgets.get(id(it)) != null }
        ?.distinctBy { id(it) }?.takeIf { it.isNotEmpty() } ?: PHONE_DEFAULT

    fun encodeCar(pages: List<CarPage>) = pages.joinToString("\n") { p ->
        p.builtin ?: "c|${p.title.replace(Regex("[|\\n\\r,]"), " ").trim()}|${p.tiles.joinToString(",")}"
    }
    fun decodeCar(s: String?): List<CarPage> = s?.lines()?.mapNotNull { l ->
        when {
            l in BUILTIN -> CarPage(l)
            l.startsWith("c|") -> l.split('|').let { v -> CarPage(title = v.getOrElse(1) { "" }, tiles = v.getOrElse(2) { "" }.split(',').map(Widgets::alias).filter { id -> Widgets.get(id)?.phoneOnly == false }.distinct().take(MAX_TILES)) }
            else -> null
        }
    }?.takeIf { it.isNotEmpty() } ?: CAR_DEFAULT

    private fun p(c: Context) = c.getSharedPreferences("dash", Context.MODE_PRIVATE)
    fun phone(c: Context) = decodePhone(p(c).getString("phone", null))
    fun setPhone(c: Context, ids: List<String>) = p(c).edit().putString("phone", encodePhone(ids)).apply()

    private var lastRaw: String? = null; private var lastPages = CAR_DEFAULT
    /** Cached on the stored text, so the car screen can ask every frame. */
    fun car(c: Context): List<CarPage> {
        val raw = p(c).getString("car", null)
        if (raw != lastRaw) { lastPages = decodeCar(raw); lastRaw = raw }
        return lastPages
    }
    fun setCar(c: Context, pages: List<CarPage>) = p(c).edit().putString("car", encodeCar(pages)).apply()
}
