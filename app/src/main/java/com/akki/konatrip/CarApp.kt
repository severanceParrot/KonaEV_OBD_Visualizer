package com.akki.konatrip

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Android Auto entry. An IOT category app: it shows the car's state as still text, in Android Auto's own templates. */
class KonaCarService : CarAppService() {
    // Only Google's Android Auto / Automotive hosts, except in debug builds (the desktop head unit)
    override fun createHostValidator() =
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
    override fun onCreateSession() = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = CarScreen(carContext)
    }
}

/**
 * Your car pages (from the phone's dashboard designer) as tabs of icon tiles: a state icon, one value, a short label.
 * Tapping a tile opens the page's detail: what the values mean, in a few still rows; Back returns. No drawing and no
 * motion: Play's Android Auto review allows a custom drawn screen only for turn-by-turn navigation apps, and no
 * animation at all. While the car charges, the first tab becomes Charge (same template, so it never uses up Android
 * Auto's five-template limit). Before the car has ever been read, a message says to set up the adapter when parked.
 */
class CarScreen(c: CarContext) : Screen(c) {
    private var tab = Prefs.aaPage(c)
    @Volatile private var tally: Tally? = null
    @Volatile private var aux: Double? = null
    private var readyAt = 0L // when the car was first seen ready; 0 while not
    private var tallyAt = 0L
    private var shown = "" // what the car shows now; refresh only when it changes
    private var charging = false
    private val loop = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { if (content().toString() != shown) invalidate(); loop.postDelayed(this, 3_000) }
    }

    init {
        Units.load(c)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                // Start recording when the car screen opens, if a dongle is set and it's not running yet
                if (!TripService.live.value.running && Prefs.dongle(carContext) != null) runCatching { TripService.start(carContext) }
            }
            override fun onStart(owner: LifecycleOwner) { Units.load(carContext); loop.post(tick) }
            override fun onStop(owner: LifecycleOwner) { loop.removeCallbacks(tick) }
        })
    }

    private fun snap(): Snap {
        val live = TripService.live.value
        val car = live.car.or(CarStore.load(carContext))
        if (System.currentTimeMillis() - tallyAt > 60_000) {
            tallyAt = System.currentTimeMillis()
            thread { sinceCharge(carContext, car)?.let { (t, a) -> tally = t; aux = a } }
        }
        return Snap(car, live, TripStore.listCached(carContext), tally, tariff = Prefs.tariff(carContext))
    }

    private class Content(val pages: List<CarPage>?, val tiles: List<Tile>, val snap: Snap?, val settling: Boolean) {
        override fun toString() = "$pages $tiles"
    }

    /** The pages (null before any car data) and the open page's tiles. While charging, the first page is [CHARGING]. */
    private fun content(): Content {
        val s = snap()
        if (s.soc == null && s.trips.isEmpty()) return Content(null, emptyList(), null, false)
        var pages = Dash.car(carContext).take(Dash.MAX_PAGES)
        val now = s.live.charge != null
        if (now != charging) { charging = now; if (now) tab = 0 } // jump to Charge as it starts
        if (now) pages = listOf(CHARGING) + pages.drop(1)
        tab = tab.coerceIn(0, pages.size - 1)
        val t = System.currentTimeMillis()
        readyAt = if (!s.ready) 0L else readyAt.takeIf { it > 0 } ?: t
        // tyre sensors and temperatures read oddly for the first couple of minutes after the car starts
        val settling = readyAt > 0 && t - readyAt < 120_000
        return Content(pages, pages[tab].tiles(s, aux, settling), s, settling)
    }

    private fun limit(type: Int, default: Int) = runCatching { carContext.getCarService(ConstraintManager::class.java).getContentLimit(type) }.getOrDefault(default)

    override fun onGetTemplate(): Template {
        val c = content()
        shown = c.toString()
        val pages = c.pages ?: return MessageTemplate.Builder("No readings from your Kona yet. When you're parked, open Kona Trips on " +
            "your phone and choose your OBD adapter in Setup. Only look at your phone when it's safe.")
            .setTitle("Kona Trips").setHeaderAction(Action.APP_ICON).build()
        val page = pages[tab]
        val open = { screenManager.push(DetailScreen(carContext, page.carName, page.rows(c.snap!!, aux, c.settling))) }
        val grid = ItemList.Builder().apply {
            c.tiles.take(limit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID, 6)).forEach { t ->
                addItem(GridItem.Builder().setTitle(t.value).setText(t.label)
                    .setImage(CarIcon.Builder(IconCompat.createWithBitmap(Glyphs.bitmap(t.glyph))).build(), GridItem.IMAGE_TYPE_LARGE)
                    .setOnClickListener(open).build())
            }
        }.build()
        if (pages.size < 2) return GridTemplate.Builder().setTitle(page.carName).setHeaderAction(Action.APP_ICON).setSingleList(grid).build()
        return TabTemplate.Builder(object : TabTemplate.TabCallback {
            override fun onTabSelected(id: String) { tab = id.toInt(); Prefs.setAaPage(carContext, tab); invalidate() }
        }).setHeaderAction(Action.APP_ICON).apply {
            pages.forEachIndexed { i, p ->
                addTab(Tab.Builder().setTitle(p.carName).setContentId("$i")
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, p.icon)).setTint(CarColor.DEFAULT).build()).build())
            }
        }.setTabContents(TabContents.Builder(GridTemplate.Builder().setSingleList(grid).build()).build())
            .setActiveTabContentId("$tab").build()
    }
}

/** A tile's detail: the page's readings explained, in still rows. Back returns to the tiles. */
class DetailScreen(c: CarContext, private val title: String, private val rows: List<CarRow>) : Screen(c) {
    override fun onGetTemplate(): Template {
        val max = runCatching { carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PANE) }.getOrDefault(4)
        val pane = Pane.Builder().apply { rows.take(max).forEach { r -> addRow(Row.Builder().setTitle(r.value).addText(r.label).build()) } }.build()
        return PaneTemplate.Builder(pane).setTitle(title).setHeaderAction(Action.BACK).build()
    }
}

/** Short names for the car's tabs, which cut off long ones; the phone keeps the full names. */
val CarPage.carName get() = when (builtin) {
    "p.car" -> "Car"; "p.trip" -> "Trip"; "p.range" -> "Since charge"; "p.tyres" -> "Tyres"; "p.charging" -> "Charge"; else -> name
}

/** One line on the car screen: "72 %" over "Battery level". */
data class CarRow(val value: String, val label: String)

/** The charging list that becomes the first tab while the car charges. */
val CHARGING = CarPage(builtin = "p.charging", title = "Charging")

/**
 * What a page shows on the car screen. Your own pages list their readings as they are. Built-in pages say what the
 * readings mean ([Insights]); [aux] = climate + electronics kW measured while standing (null until measured),
 * [settling] = the car started under 2 minutes ago, so tyre and temperature readings aren't steady yet.
 */
fun CarPage.rows(s: Snap, aux: Double? = null, settling: Boolean = false): List<CarRow> =
    if (builtin != null) Insights(s, aux).page(builtin, settling)
    else tiles.mapNotNull { Widgets.get(it) }.map { w ->
        val r = w.read(s)
        CarRow("${r.value} ${r.unit}".trim(), listOfNotNull(w.label, r.sub).joinToString(" · "))
    }

/** Rows that interpret the readings: what they mean for you, not just what the car reports. */
class Insights(val snap: Snap, private val aux: Double?) {
    private val s = snap
    private val car = s.car
    private val soc = s.soc
    private val per100 = s.per100
    private val usual = allPer100(s.trips)
    private fun km(v: Double) = "${Units.d(v).roundToInt()} ${Units.dU}"
    private fun pct(v: Double) = "${v.roundToInt()} %"

    fun page(id: String, settling: Boolean): List<CarRow> = when (id) {
        "p.car" -> car()
        "p.trip" -> trip()
        "p.range" -> sinceCharge()
        "p.tyres" -> if (settling) listOf(CarRow("Settling", "Tyre and temperature readings show 2 min after the car starts")) else tyres()
        "p.charging" -> charging()
        else -> emptyList()
    }

    /** Range at a steady speed (km/h), from [kwhLeft] and the same model the README's range section describes. */
    fun rangeAt(kmh: Double): Double? = soc?.let { kwhLeft(it, car.soh) / steadyPer100(kmh, aux ?: AUX_GUESS) * 100 }

    private fun car(): List<CarRow> {
        val r = s.rangeKm
        val (lo, hi) = if (Units.mi) 50.0 * Units.MI to 65.0 * Units.MI else 80.0 to 100.0
        return listOfNotNull(
            CarRow(soc?.let { pct(it) } ?: "––", "Battery · " + when { s.live.charge != null -> "charging"; s.ready -> "ready"; else -> "parked" }),
            CarRow(r?.let { km(it) } ?: "––", "Range at ${Units.ef(per100)} ${Units.eU}" +
                (soc?.takeIf { it > 20 }?.let { " · ${km(kwhLeft(it - 20, car.soh) / per100 * 100)} before 20 %" } ?: "")),
            rangeAt(lo)?.let { a -> rangeAt(hi)?.let { b ->
                CarRow("+${km(a - b)} at ${Units.spd(lo).roundToInt()}", "${km(a)} at a steady ${Units.spd(lo).roundToInt()}, ${km(b)} at ${Units.spd(hi).roundToInt()} ${Units.sU}") } },
            aux?.let { CarRow("${km(it / per100 * 100)} an hour", "Climate and electronics while standing (${f(it)} kW)") },
            car.outdoorC?.let { CarRow("${Units.deg(it)} outside", car.indoorC?.let { c -> "Cabin ${Units.deg(c)}" } ?: "Outside temperature") },
        )
    }

    private fun trip(): List<CarRow> {
        val t = s.trip ?: return listOf(CarRow("No trips yet", "Your trips show here once you've driven"))
        val now = s.live.recording && s.live.trip != null
        val used = (t.socStart - t.socEnd).takeIf { !it.isNaN() && it > 0 }
        return listOfNotNull(
            CarRow("${km(t.km)} · ${durFmt(t.minutes)}", if (now) "This trip" else "Last trip · ${agoFmt(t.end)}"),
            vsUsual(t),
            CarRow("${km(if (usual > 0) t.regenKwh / usual * 100 else 0.0)} from regen", "${f(t.regenKwh)} kWh given back on the way"),
            if (soc != null && used != null && t.km >= 2) CarRow("Back with ~${pct((soc - used).coerceAtLeast(0.0))}", "If you drive the same ${km(t.km)} back") else null,
        )
    }

    /** "9 % better than usual" and the likeliest reason, against your other trips. */
    fun vsUsual(t: TripSummary): CarRow? {
        val others = s.trips.filter { it.id != t.id && it.km >= 1 }
        val base = allPer100(others)
        if (t.km < 2 || base.isNaN() || t.per100.isNaN()) return null
        val d = (t.per100 / base - 1) * 100
        if (kotlin.math.abs(d) < 3) return CarRow("About usual", "${Units.ef(t.per100)} ${Units.eU}, your usual is ${Units.ef(base)}")
        val worse = d > 0
        fun avg(f: (TripSummary) -> Double) = others.sumOf { f(it) * it.km } / others.sumOf { it.km }
        // each cause as how far this trip is from your usual, in rough "share of the difference" terms
        val causes = listOf(
            (if (worse) "faster driving" else "gentler speeds") to (t.fastShare - avg { it.fastShare }) * 2,
            (if (worse) "hard accelerating and braking" else "smooth driving") to ((t.hardAccel + t.hardBrake) / t.km - avg { (it.hardAccel + it.hardBrake) / it.km }) * 3,
            (if (worse) "climbing" else "downhill") to ((t.climbM - t.descentM) / t.km - avg { (it.climbM - it.descentM) / it.km }) / 10,
            (if (worse) "slow traffic" else "free-flowing traffic") to (avg { it.avgKmh } - t.avgKmh) / 30,
        ).map { (n, v) -> n to if (worse) v else -v }.maxByOrNull { it.second }
        val why = causes?.takeIf { it.second > 0.1 }?.first
        return CarRow("${d.let { kotlin.math.abs(it) }.roundToInt()} % ${if (worse) "worse" else "better"} than usual",
            "${Units.ef(t.per100)} vs ${Units.ef(base)} ${Units.eU}" + (why?.let { " · mostly $it" } ?: ""))
    }

    private fun sinceCharge(): List<CarRow> {
        val t = s.tally ?: return listOf(CarRow("After your next full charge", "What you've used since then shows here"))
        val days = (s.now - t.at) / 86_400_000.0
        val pace = if (days >= 0.5 && t.pctUsed >= 2) t.pctUsed / days else null // % a day
        return listOfNotNull(
            CarRow("${km(t.km)} · ${pct(t.pctUsed)} used", (if (t.full) "Since full charge" else "Since ${pct(t.fromPct)} charge") + " · ${agoFmt(t.at)}"),
            CarRow("${Units.ef(t.per100)} ${Units.eU}", "Average since the charge" + if (!usual.isNaN()) ", usual ${Units.ef(usual)}" else ""),
            soc?.let { sc -> pace?.let { p ->
                val d = ((sc - 20) / p).coerceAtLeast(0.0)
                CarRow(if (d < 1) "Charge today" else "Next charge in ~${d.roundToInt()} ${if (d.roundToInt() == 1) "day" else "days"}", "At your pace (${f(p, 0)} % a day), down to 20 %") } },
            CarRow("₹${rupees(t.rupees)}", "Driving since the charge, at ₹${f(s.tariff)}/kWh"),
        )
    }

    private fun charging(): List<CarRow> {
        val c = s.live.charge ?: return listOf(CarRow("Not charging", "Plug in to see the charge"))
        val kw = -(s.live.car.powerKw ?: 0.0)
        val now = soc ?: c.socTo
        val left = minutesToCharge(now, kw, c.dc)
        return listOfNotNull(
            CarRow("${f(kw)} kW", "${if (c.dc) "DC fast" else "AC"} charging · ${pct(now)}"),
            left?.let { CarRow("${if (c.dc) "80 %" else "Full"} in ${durFmt(it.toDouble())}", "At the current power") },
            CarRow("+${km(c.rangeKm(if (usual.isNaN()) per100 else usual))}", "Range added · ${f(c.kwh)} kWh, from ${pct(c.socFrom)}"),
            CarRow("₹${rupees(c.kwh * s.tariff * 1.1)}", "This charge so far, at your home rate"),
        )
    }

    private fun tyres(): List<CarRow> = listOfNotNull(tyreRow(car.tyres),
        CarRow(battRange(car.battMinC, car.battMaxC), "Battery · " + when {
            car.battMaxC == null -> "not read yet"
            car.battMaxC >= 40 -> "warm, fast charging will slow"
            (car.battMinC ?: 99) < 15 -> "cool, range down a little"
            else -> "a good temperature"
        }),
        if (car.cellMaxV != null && car.cellMinV != null) ((car.cellMaxV - car.cellMinV) * 1000).let { mv ->
            CarRow(if (mv > 40) "Cells drifting apart" else "Cells balanced", "${mv.roundToInt()} mV between highest and lowest" + if (mv > 40) " · worth a full charge" else "")
        } else null,
        car.outdoorC?.let { CarRow("${Units.deg(it)} outside", car.indoorC?.let { c -> "Cabin ${Units.deg(c)}" } ?: "") },
    )

    companion object {
        const val ROLL = 6.5 // GUESS: kWh/100km at steady speed before aero and AC; fit against real highway logs later
        const val AERO = 0.000972 // kWh/100km per (km/h)²: ½·1.2·0.68 m² CdA, 90% drivetrain
        const val AUX_GUESS = 0.67 // kW for AC + electronics until measured
        fun steadyPer100(kmh: Double, auxKw: Double) = ROLL + AERO * kmh * kmh + auxKw * 100 / kmh
        private val WHEELS = listOf("Front left", "Front right", "Rear left", "Rear right")
        const val LOW_PSI = 30.0

        /** Minutes to 80 % (DC, which slows above it) or full (AC) at [kw]; ~10 % charging losses. */
        fun minutesToCharge(soc: Double, kw: Double, dc: Boolean): Int? {
            val target = if (dc) 80.0 else 100.0
            if (kw < 0.5 || soc >= target) return null
            return ((target - soc) / 100 * CAPACITY_KWH / (kw * 0.9) * 60).roundToInt()
        }

        /** "All tyres OK", or the tyre that is low or well below the others. */
        fun tyreRow(t: List<Pair<Double, Int>>?): CarRow {
            if (t == null || t.size < 4) return CarRow("––", "Tyre pressures not read yet")
            val all = t.joinToString(" ") { Units.pf(it.first) } + " ${Units.pU}"
            val i = t.indices.minBy { t[it].first }
            val others = t.filterIndexed { j, _ -> j != i }.map { it.first }.average()
            val gap = others - t[i].first
            return if (t[i].first >= LOW_PSI && gap < 3) CarRow("All tyres OK", "$all · front left, right, rear left, right")
            else CarRow("${WHEELS[i]} ${Units.pf(t[i].first)} ${Units.pU}", "${Units.pf(gap)} below the others · $all")
        }
    }
}

val CarPage.icon get() = when (builtin) {
    "p.charging" -> R.drawable.ic_bolt
    "p.car" -> R.drawable.ic_car; "p.trip" -> R.drawable.ic_trip; "p.range" -> R.drawable.ic_battery
    "p.tyres" -> R.drawable.ic_tyre; else -> R.drawable.ic_page
}

/** Driving since the last full (or, before one is logged, any) charge. */
class Tally(val sinceLabel: String, val km: Double, val pctUsed: Double, val kwh: Double, val per100: Double,
            val regenKwh: Double, val rupees: Double, val at: Long = 0, val full: Boolean = true, val fromPct: Double = 100.0)

/** Battery temperature as "24°" or "22–26°", in the chosen scale. */
fun battRange(lo: Int?, hi: Int?) = when {
    lo == null || hi == null -> "––"
    lo == hi -> Units.deg(lo.toDouble())
    else -> "${Units.t(lo.toDouble()).roundToInt()}–${Units.deg(hi.toDouble())}"
}

/**
 * Since the last charge that reached (near) full, or before one is logged, the last charge of any size: trips after
 * it, plus the AC and electronics draw while standing (kW) from those trips. Reads trip logs, so call it off the main thread.
 */
fun sinceCharge(c: Context, car: CarData): Pair<Tally, Double?>? = runCatching {
    val full = ChargeLog.list(c).firstOrNull { it.socTo >= 95 }
    val (chgT, chgSoc) = full?.let { it.end to it.socTo } ?: CarStore.lastCharge(c) ?: return@runCatching null
    val trips = TripStore.list(c).filter { it.start >= chgT }
    val soc = car.socDisplay ?: car.socBms ?: return@runCatching null
    val km = trips.sumOf { it.km }; val kwh = trips.sumOf { it.kwh }
    var standKwh = 0.0; var standH = 0.0
    trips.forEach { tr -> standingDraw(TripStore.samples(c, tr.id)).let { (e, h) -> standKwh += e; standH += h } }
    val n = "${trips.size} ${if (trips.size == 1) "TRIP" else "TRIPS"}"
    Tally(if (full != null) "SINCE FULL CHARGE  ·  $n" else "SINCE ${chgSoc.roundToInt()}% CHARGE  ·  $n", km,
        (chgSoc - soc).coerceAtLeast(0.0), kwh, if (km >= 1) kwh / km * 100 else Double.NaN, trips.sumOf { it.regenKwh },
        kwh * Prefs.tariff(c) * 1.1, chgT, full != null, chgSoc) to (if (standH > 0.05) (standKwh / standH).coerceIn(0.2, 3.0) else null)
}.getOrNull()
