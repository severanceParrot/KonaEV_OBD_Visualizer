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

/** Android Auto entry of the internal testing build: a screen we draw ourselves, moving ([RetroArt]). */
class RetroCarService : CarAppService() {
    override fun createHostValidator() =
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
    override fun onCreateSession() = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = RetroScreen(carContext)
    }
}

/**
 * Drive, Energy and Car, changed by swiping or the ‹ › buttons (they hide after a few seconds); the last one is
 * remembered. Charging joins them, and comes up by itself, while the car charges.
 */
class RetroScreen(c: CarContext) : Screen(c), SurfaceCallback {
    private var surface: SurfaceContainer? = null
    private var visible = Rect()
    private var card = Rect() // split screen: our half, widest seen (the buttons may take a bite out of it while they show)
    private val art = RetroArt(c.assets)
    private var start = 0L
    private var page = Prefs.aaPage(c).coerceIn(0, RetroArt.CAR)
    private var from = page
    private var dir = 1
    private var movedAt = -9f
    private var t = 0f
    private var scrollX = 0f
    private var scrollAt = 0L
    private var charging = false

    private var data = RetroData()
    private var dataAt = 0L
    private var readyAt = 0L // when the car was first seen ready; 0 while not
    @Volatile private var tally: Tally? = null
    @Volatile private var aux: Double? = null
    @Volatile private var bars: List<Double?> = emptyList()
    @Volatile private var loading = false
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
        show((page + by).mod(if (charging) RetroArt.CHARGE + 1 else RetroArt.CAR + 1), by)
    }
    private fun show(to: Int, by: Int) {
        if (to == page) return
        from = page; page = to; dir = by; movedAt = t
        if (to <= RetroArt.CAR) Prefs.setAaPage(carContext, to)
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

    override fun onSurfaceAvailable(c: SurfaceContainer) { surface = c; restart() }
    override fun onSurfaceDestroyed(c: SurfaceContainer) { surface = null }
    override fun onVisibleAreaChanged(r: Rect) {
        card = if (isSplit(r) && isSplit(visible)) Rect(card).apply { union(r) } else Rect(r)
        visible = Rect(r)
    }
    // Half screen: the surface stays full width and only our card (the visible area) shows. Wider than 70 % is just the
    // ‹ › buttons narrowing the visible area.
    private fun isSplit(r: Rect) = !r.isEmpty && surface?.let { r.width() < it.width * 0.7f } == true

    /** Readings change about once a second, so four looks a second are plenty; [RetroArt] smooths the needles between them. */
    private fun refresh() {
        val now = System.currentTimeMillis()
        if (now - dataAt < 250) return
        dataAt = now
        val live = TripService.live.value
        val car = live.car.or(CarStore.load(carContext))
        val s = Snap(car, live, TripStore.listCached(carContext), tally, tariff = Prefs.tariff(carContext))
        readyAt = if (!s.ready) 0L else readyAt.takeIf { it > 0 } ?: now
        if (!loading && now - barsAt > 15_000) {
            loading = true; barsAt = now
            val id = s.trip?.id; val slow = now - tallyAt > 60_000
            if (slow) tallyAt = now
            thread {
                try {
                    bars = id?.let { RetroData.bars(TripStore.rawSamples(carContext, it), RetroData.window) } ?: emptyList()
                    if (slow) sinceCharge(carContext, car)?.let { (a, b) -> tally = a; b?.let { aux = it } }
                } catch (_: Exception) { } finally { loading = false } // a trip file being written; try again in 15 s
            }
        }
        data = RetroData.of(s, aux, bars, settling = readyAt > 0 && now - readyAt < 120_000)
        val on = live.charge != null
        if (on != charging) { charging = on; if (on) show(RetroArt.CHARGE, 1) else { art.freeCharge(); if (page == RetroArt.CHARGE) show(RetroArt.DRIVE, -1) } }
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
        val canvas = runCatching { sf.lockHardwareCanvas() }.getOrNull() ?: return
        try { art.draw(canvas, area, t, page, from, t - movedAt, dir, if (charging) 4 else 3, data) } finally { sf.unlockCanvasAndPost(canvas) }
    }
}
