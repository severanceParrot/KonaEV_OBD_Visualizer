package com.akki.konatrip

import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.concurrent.thread
import kotlin.math.abs

/** Android Auto entry of the internal testing build: a screen we draw ourselves, moving ([CarArt]). */
class DrawnCarService : CarAppService() {
    override fun createHostValidator() =
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
    override fun onCreateSession() = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = if (Cars.now.drawn(carContext)) DrawnScreen(carContext) else CarScreen(carContext)
    }
}

/**
 * Power and speed, Drive, This trip, Since last charge, Battery health and Tyres, changed by swiping or the ‹ › buttons (they hide after a
 * few seconds); the last one is remembered. Charging joins them, and comes up by itself, while the car charges.
 */
class DrawnScreen(c: CarContext) : Screen(c), SurfaceCallback {
    private var surface: SurfaceContainer? = null
    private var visible = Rect()
    private var card = Rect() // split screen: our half, widest seen (the buttons may take a bite out of it while they show)
    private var art = CarArt(c.assets); private var model = Cars.now; private var coat = Coat.of()
    private var start = 0L
    private var pages = Prefs.screens(c) // the ones chosen on the phone, in that order
    private var page = Prefs.aaPage(c).takeIf { it in pages } ?: pages[0]
    private var from = page
    private var dir = 1
    private var movedAt = -9f
    private var t = 0f
    private var scrollX = 0f
    private var scrollAt = 0L
    private var charging = false

    private var data = CarFacts()
    private val speedo = Speedo()
    private var look = Prefs.look(c)
    private var dataAt = 0L
    private var readyAt = 0L // when the car was first seen ready; 0 while not
    @Volatile private var tally: Tally? = null
    @Volatile private var aux: Double? = null
    @Volatile private var bars: List<Double?> = emptyList()
    @Volatile private var log = CarFacts.Log()
    @Volatile private var loading = false
    private var past: CarFacts.Log? = null // from the last trips and charges, read when the screen opens
    private var home: Sample? = null; private var roads: Pair<Sample, List<FloatArray>>? = null // driven lately, measured from home (or the last place)
    private var barsAt = 0L
    private var tallyAt = 0L

    // ~60 draws a second off a plain timer. Not Choreographer: that follows the PHONE's display, which stops when the
    // phone screen is off or the app is in the background, and the car screen froze with it.
    private val loop = Handler(Looper.getMainLooper())
    private val frame = object : Runnable {
        override fun run() { draw(); loop.postAtTime(this, SystemClock.uptimeMillis() + 16) }
    }

    init {
        Units.load(c)
        c.getCarService(AppManager::class.java).setSurfaceCallback(this)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                // Start recording when the car screen opens, if an adapter is set and it's not running yet
                if (!TripService.live.value.running && Prefs.dongle(carContext) != null) runCatching { TripService.start(carContext) }
            }
            override fun onStart(owner: LifecycleOwner) { Units.load(carContext); restart(); loop.removeCallbacks(frame); loop.post(frame) }
            override fun onStop(owner: LifecycleOwner) { loop.removeCallbacks(frame) }
        })
    }

    private fun restart() { start = SystemClock.uptimeMillis(); t = 0f; movedAt = -9f; from = page }

    override fun onGetTemplate(): Template = NavigationTemplate.Builder()
        .setBackgroundColor(CarColor.createCustom(Color.BLACK, Color.BLACK))
        .setActionStrip(ActionStrip.Builder().addAction(arrow(R.drawable.ic_prev, -1)).addAction(arrow(R.drawable.ic_next, 1)).build())
        .build()

    private fun arrow(icon: Int, by: Int) = Action.Builder()
        .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).build()).setOnClickListener { go(by) }.build()

    private fun go(by: Int) {
        if (t - movedAt < 0.35f) return // one swipe gives scroll and fling events; take the first
        show(open.let { it[(it.indexOf(page) + by).mod(it.size)] }, by)
    }
    private val open get() = if (charging) pages + CarArt.CHARGE else pages
    private fun show(to: Int, by: Int) {
        if (to == page) return
        from = page; page = to; dir = by; movedAt = t
        if (to != CarArt.CHARGE) Prefs.setAaPage(carContext, to)
    }

    // Hosts send drags as scrolls (positive = finger going left) and quick flicks as flings; either turns the page.
    override fun onScroll(distanceX: Float, distanceY: Float) {
        val now = SystemClock.uptimeMillis()
        if (now - scrollAt > 400) scrollX = 0f
        scrollAt = now; scrollX += distanceX
        if (abs(scrollX) > (surface?.width ?: 800) * 0.12f && abs(scrollX) > abs(distanceY) * 2) { go(if (scrollX > 0) 1 else -1); scrollX = 0f }
    }
    override fun onFling(velocityX: Float, velocityY: Float) {
        if (abs(velocityX) > 600 && abs(velocityX) > abs(velocityY)) go(if (velocityX < 0) 1 else -1)
    }

    /** A tap on Power and speed goes to its next look, one on Drive to the next view of the scene. */
    override fun onClick(x: Float, y: Float) {
        if (t - movedAt < 1f) return
        if (page == CarArt.DRIVE) return art.tap()
        if (page != CarArt.COCKPIT) return
        look = (look + 1).mod(Prefs.LOOKS.size); Prefs.setLook(carContext, look)
    }

    override fun onSurfaceAvailable(c: SurfaceContainer) { surface = c; restart() }
    override fun onSurfaceDestroyed(c: SurfaceContainer) { surface = null }
    override fun onVisibleAreaChanged(r: Rect) {
        card = if (isSplit(r) && isSplit(visible)) Rect(card).apply { union(r) } else Rect(r)
        visible = Rect(r)
    }
    // Half screen: the surface stays full width and only our card (the visible area) shows. Wider than 70 % is just the
    // ‹ › buttons narrowing the visible area.
    private fun isSplit(r: Rect) = !r.isEmpty && surface?.let { r.width() < it.width * 0.7f } == true

    /** What is worked out from the readings, four times a second; power and speed go to [CarArt] straight away. */
    private fun refresh() {
        val now = System.currentTimeMillis()
        if (now - dataAt < 250) return
        dataAt = now
        val live = TripService.live.value
        val car = live.car.or(CarStore.load(carContext))
        val s = Snap(car, live, TripStore.listCached(carContext), tally, tariff = Prefs.tariff(carContext), goal = Goals.now(carContext))
        readyAt = if (!s.ready) 0L else readyAt.takeIf { it > 0 } ?: now
        if (!loading && now - barsAt > 15_000) {
            loading = true; barsAt = now
            val trip = s.trip; val slow = now - tallyAt > 60_000
            if (slow) tallyAt = now
            thread {
                try {
                    val now = trip?.let { TripStore.rawSamples(carContext, it.id) } ?: emptyList()
                    bars = CarFacts.bars(now, CarFacts.window)
                    val old = past ?: history(s.trips).also { past = it }
                    log = CarFacts.Log(trip?.let { CarFacts.backKm(now, it.km, home) }, home != null, CarFacts.sagMv(now) ?: old.sagMv, old.leaks, old.bestPsi, old.capacity, old.parkedPct, old.fastRate, old.curves,
                        CarStore.lastCharge(carContext), trip?.let { energyUses(now, it) }, world(now, trip?.km ?: 0.0))
                    if (slow) sinceCharge(carContext, car)?.let { (a, b) -> tally = a; b?.let { aux = it } }
                } catch (_: Exception) { } finally { loading = false } // a trip file being written; try again in 15 s
            }
        }
        if (model != Cars.now) { model = Cars.now; art = CarArt(carContext.assets); past = null; roads = null; home = null; tally = null; log = CarFacts.Log() } else if (coat != Coat.of()) art = CarArt(carContext.assets)
        coat = Coat.of() // another one picked on the phone
        look = Prefs.look(carContext) // it can be changed on the phone too
        data = CarFacts.of(s, aux, bars, settling = readyAt > 0 && now - readyAt < 120_000, log)
        val on = live.charge != null
        if (on != charging) { charging = on; if (on) show(CarArt.CHARGE, 1) else if (page == CarArt.CHARGE) show(pages[0], -1) }
        pages = Prefs.screens(carContext); if (page !in open) show(pages[0], -1) // the choice can change while this is open
    }

    /** What the last 25 trips and 20 charges say; a second or two of reading. */
    private fun history(trips: List<TripSummary>): CarFacts.Log {
        val seen = ArrayList<List<Sample>>(); val psi = ArrayList<Pair<Long, List<Double>>>(); val ends = ArrayList<Sample>(); var sag: Double? = null
        for (t in trips.take(25)) runCatching {
            val all = TripStore.rawSamples(carContext, t.id); seen += all.filter { !it.lat.isNaN() }
            startPsi(all)?.let { psi += t.start to it }
            all.filter { !it.lat.isNaN() }.let { if (it.isNotEmpty()) { ends += it.first(); ends += it.last() } }
            if (sag == null) sag = CarFacts.sagMv(all)
        }
        home = CarFacts.home(ends); (home ?: ends.firstOrNull())?.let { o -> roads = o to seen.map { CarFacts.line(it, o) } }
        val charges = ChargeLog.list(carContext); val filled = charges.filter { !it.live }.take(20).map { it to ChargeLog.readings(carContext, it) }
        val caps = filled.mapNotNull { CarFacts.capacity(it.second) }.take(3).sorted()
        val fast = charges.filter { it.dc && it.price != null && it.kwh > 1 }
        return CarFacts.Log(null, home != null, sag, CarFacts.leaks(psi), psi.maxOfOrNull { it.second.average() }, caps.getOrNull(caps.size / 2), CarFacts.parkedPct(trips, charges),
            if (fast.isEmpty()) null else fast.sumOf { it.price!! } / fast.sumOf { it.kwh },
            filled.groupBy { it.first.dc }.mapValues { (_, l) -> CarFacts.curve(l.flatMap { it.second }) })
    }

    private fun world(s: List<Sample>, km: Double): CarFacts.World? {
        val me = s.lastOrNull { !it.lat.isNaN() } ?: return null; val o = home ?: s.first { !it.lat.isNaN() }; val (x, y) = CarFacts.xy(me, o)
        val lines = roads?.let { (from, l) -> val (dx, dy) = CarFacts.xy(from, o); if (from === o) l else l.map { a -> FloatArray(a.size) { i -> a[i] + if (i % 2 == 0) dx else dy } } }.orEmpty()
        return CarFacts.World(x, y, home != null, lines, CarFacts.legs(s, o, km), CarFacts.sun(me.lat, me.lon, System.currentTimeMillis()).toFloat())
    }

    private fun draw() {
        val sc = surface ?: return
        val sf = sc.surface ?: return
        if (sc.width == 0 || sc.height == 0 || !sf.isValid) return
        refresh()
        t = (SystemClock.uptimeMillis() - start) / 1000f
        // The visible area keeps clear of the buttons, which hide themselves; using it left empty bands. Use the whole
        // width, and stop above the host's bottom bar.
        val area = if (isSplit(visible)) card else Rect(0, 0, sc.width, if (visible.isEmpty) sc.height else visible.bottom)
        val live = TripService.live.value; val on = data.linked // every reading as it comes in, not four times a second
        val now = (if (on) live.car.powerKw else null) to if (on) speedo.of(live.kmh, live.car.rpm) else null
        val canvas = runCatching { sf.lockHardwareCanvas() }.getOrNull() ?: return
        try { art.draw(canvas, area, t, page, from, t - movedAt, dir, open.size, data, carContext.isDarkMode, now, Prefs.LOOKS[look.mod(Prefs.LOOKS.size)], open.indexOf(page), Prefs.plainCharge(carContext)) } finally { sf.unlockCanvasAndPost(canvas) }
    }
}
