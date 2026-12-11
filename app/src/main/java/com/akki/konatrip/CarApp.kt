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
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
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
 * Your car pages (from the phone's dashboard designer) as tabs of plain rows, value first. No drawing and no motion:
 * Play's Android Auto review allows a custom drawn screen only for turn-by-turn navigation apps, and no animation at all.
 * While the car charges, the first tab becomes the charging list (same template, so it never uses up Android Auto's
 * five-template limit). Before the car has ever been read, a message says to set up the adapter on the phone when parked.
 */
class CarScreen(c: CarContext) : Screen(c) {
    private var tab = Prefs.aaPage(c)
    @Volatile private var tally: Tally? = null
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
            thread { tally = sinceCharge(carContext, car)?.first }
        }
        return Snap(car, live, TripStore.listCached(carContext), tally, tariff = Prefs.tariff(carContext))
    }

    /** The pages (null before any car data) and the open page's rows. While charging, the first page is [CHARGING]. */
    private fun content(): Pair<List<CarPage>?, List<CarRow>> {
        val s = snap()
        if (s.soc == null && s.trips.isEmpty()) return null to emptyList()
        var pages = Dash.car(carContext).take(Dash.MAX_PAGES)
        val now = s.live.charge != null
        if (now != charging) { charging = now; if (now) tab = 0 } // jump to the charging list as it starts
        if (now) pages = listOf(CHARGING) + pages.drop(1)
        tab = tab.coerceIn(0, pages.size - 1)
        return pages to pages[tab].rows(s)
    }

    override fun onGetTemplate(): Template {
        val (pages, rows) = content()
        shown = (pages to rows).toString()
        val limit = runCatching { carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST) }.getOrDefault(6)
        val list = ItemList.Builder().apply {
            rows.take(limit).forEach { r -> addItem(Row.Builder().setTitle(r.value).addText(r.label).build()) }
        }.build()
        if (pages == null) return MessageTemplate.Builder("No readings from your Kona yet. When you're parked, open Kona Trips on " +
            "your phone and choose your OBD adapter in Setup. Only look at your phone when it's safe.")
            .setTitle("Kona Trips").setHeaderAction(Action.APP_ICON).build()
        if (pages.size < 2) return ListTemplate.Builder().setTitle(pages[0].name).setHeaderAction(Action.APP_ICON).setSingleList(list).build()
        return TabTemplate.Builder(object : TabTemplate.TabCallback {
            override fun onTabSelected(id: String) { tab = id.toInt(); Prefs.setAaPage(carContext, tab); invalidate() }
        }).setHeaderAction(Action.APP_ICON).apply {
            pages.forEachIndexed { i, p ->
                addTab(Tab.Builder().setTitle(p.name).setContentId("$i")
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, p.icon)).setTint(CarColor.DEFAULT).build()).build())
            }
        }.setTabContents(TabContents.Builder(ListTemplate.Builder().setSingleList(list).build()).build())
            .setActiveTabContentId("$tab").build()
    }
}

/** One line on the car screen: "72 %" over "Battery level". */
data class CarRow(val value: String, val label: String)

/** The charging list that replaces the pages while the car charges. */
val CHARGING = CarPage(title = "Charging", tiles = listOf("chg.kw", "soc", "chg.added", "range"))

/** The readings on a page. Built-in pages are fixed; the trip page follows the trip being driven, else the last one. */
fun CarPage.ids(s: Snap): List<String> = when (builtin) {
    "p.car" -> listOf("status", "soc", "range", "outside")
    "p.trip" -> (if (s.current != null) "cur" else "last").let { k -> listOf("$k.km", "$k.drive", "$k.eff", "$k.used", "$k.kwh") }
    "p.range" -> listOf("range", "full.km", "full.used", "full.eff", "full.regen")
    "p.tyres" -> listOf("tyres", "tyretemps", "batt", "outside", "cabin")
    else -> tiles
}

fun CarPage.rows(s: Snap): List<CarRow> = ids(s).mapNotNull { Widgets.get(it) }.map { w ->
    val r = w.read(s)
    CarRow("${r.value} ${r.unit}".trim(), listOfNotNull(w.label, r.sub).joinToString(" · "))
}

val CarPage.icon get() = if (this === CHARGING) R.drawable.ic_bolt else when (builtin) {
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
