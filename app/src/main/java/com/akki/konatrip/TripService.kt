package com.akki.konatrip

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.concurrent.thread
import kotlin.math.abs

data class LiveState(
    val running: Boolean = false,
    val status: String = "Not watching",
    val recording: Boolean = false,
    val car: CarData = CarData(),
    val trip: TripSummary? = null,
    val kmh: Double? = null,
    val at: Pair<Double, Double>? = null, // where the car is, lat and lon
    val charge: ChargeSession? = null, // set while the car is charging and the phone is watching
)

/**
 * Keeps a Bluetooth link to the dongle while running. Whenever the car answers, a trip is recorded;
 * when it stops answering for a minute (car off), the trip is closed and saved.
 */
class TripService : Service() {
    companion object {
        val live = MutableStateFlow(LiveState())
        /** Still reading or saving, for a moment after [stop] too. */
        private val working = java.util.concurrent.atomic.AtomicInteger()
        val busy get() = working.get() > 0
        fun start(c: Context) { c.startForegroundService(Intent(c, TripService::class.java)) }
        fun stop(c: Context) { c.stopService(Intent(c, TripService::class.java)) }
    }

    @Volatile private var running = false
    @Volatile private var loc: Location? = null
    private val locListener = LocationListener { loc = it }
    private var worker: Thread? = null

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (running) return START_STICKY
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("trip", "Trip recording", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "trip")
            .setContentTitle("Kona Trips")
            .setContentText("Watching for your ${Cars.now.short}")
            .setSmallIcon(R.drawable.ic_bolt)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        // Started in the background (car connected) without "Allow all the time" location: record without GPS rather than fail
        try { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
        catch (_: SecurityException) { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
        try {
            getSystemService(LocationManager::class.java)
                .requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
        } catch (_: SecurityException) { }
        running = true
        live.value = LiveState(running = true, status = "Starting…")
        working.incrementAndGet()
        worker = thread(name = "obd") { try { loop() } finally { if (working.decrementAndGet() == 0) live.value = LiveState() } }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
        getSystemService(LocationManager::class.java).removeUpdates(locListener)
        live.value = LiveState()
        super.onDestroy()
    }

    private fun n(v: Number?) = v?.toDouble() ?: Double.NaN

    private val altConv by lazy { if (android.os.Build.VERSION.SDK_INT >= 34) android.location.altitude.AltitudeConverter() else null }

    /** Height above sea level. Raw GPS altitude is above the WGS84 ellipsoid, which is ~90 m off in Bengaluru. */
    private fun mslAltitude(l: Location): Double {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            if (!l.hasMslAltitude()) runCatching { altConv?.addMslAltitudeToLocation(this, l) }
            if (l.hasMslAltitude()) return l.mslAltitudeMeters
        }
        return if (l.hasAltitude()) l.altitude else Double.NaN
    }

    private fun nap(ms: Long) = try { Thread.sleep(ms) } catch (_: InterruptedException) { }

    private fun chargeAlert(soc: Double) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("charge", "Charge alert", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(90, Notification.Builder(this, "charge").setContentTitle("${Cars.now.short} at ${soc.toInt()}%")
            .setContentText("Your charge reached the level you set.").setSmallIcon(R.drawable.ic_bolt).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build())
    }

    private fun loop() {
        TripStore.recover(this)
        var car = CarData(); val obd = Cars.now.obd
        var trip: TripWriter? = null
        var lastOk = 0L
        var lastDump = 0L
        var lastSave = 0L
        var n = 0; var e = 0; val mute = HashMap<String, Int>()
        val raws = linkedMapOf<String, String>()
        var notes = "" // how connecting went, for the shared debug data
        fun dump() = TripStore.dumpRaw(this, mapOf("connection" to notes) + raws)
        fun status(s: String) { live.value = live.value.copy(running = true, status = s, recording = trip != null) }
        var slowAt = 0L; var sampleAt = 0L
        var pairAt = 0L; var pairKw = 0.0 // a Tata's two ends of the cells: when they were read, and under what power
        var lastMove = 0L
        var parked = false // trip closed because the car stood still; wait for it to move before a new one
        var prevSample: Sample? = null
        var chg: ChargeSession? = null; var lastChg = 0L
        var seenAt = 0L
        var alerted = 0L // start of the charge whose alert has gone out
        var inflowSince = 0L // since when power has been flowing into the battery without a break
        fun endChargeIfStale(now: Long) { if (chg != null && now - lastChg > 60_000) { ChargeLog.add(this, chg!!); chg = null } }
        fun closeTripIfStale(now: Long) {
            if (trip != null && now - lastOk > 60_000) { trip?.finish(); trip = null }
        }

        while (running) {
            val addr = Prefs.dongle(this)
            if (addr == null) { status("Pick your OBD adapter in Settings"); nap(3000); continue }
            try {
                status("Connecting to the adapter…")
                ElmLink.open(this, addr).use { elm ->
                    notes = "connected ${java.util.Date()}; ${elm.setup}"; var probed = false
                    car = car.copy(socDisplay = null) // stale from before the gap; the charge check needs a fresh one
                    status("Adapter connected, asking the car…")
                    while (running) {
                        val now = System.currentTimeMillis()
                        endChargeIfStale(now)
                        var ok = false; var refused = false; var some = false
                        fun slow(q: Req): Boolean {
                            fun ask(q: Req): ByteArray? { val (raw, r) = elm.query(q); raws["${q.hdr} ${q.pid}"] = raw.trim(); if (r == null && Elm.parse(raw)?.firstOrNull() == 0x7F.toByte()) refused = true; return r }
                            if (q.pid == "223415") { val p = Tata.cells(::ask) ?: return false
                                car = car.copy(cellMinV = p.first, cellMaxV = p.second); pairAt = System.currentTimeMillis(); pairKw = n(car.powerKw); Cars.paired(this); return true }
                            val r = ask(q) ?: return false; return runCatching { car = obd.apply(car, q.pid, r) }.isSuccess
                        }
                        car = car.copy(current = null) // never pair a fresh voltage with an old current
                        for (q in obd.fast) {
                            val (raw, r) = elm.query(q)
                            raws["${q.hdr} ${q.pid}"] = raw.trim()
                            if (r != null && runCatching { car = obd.apply(car, q.pid, r) }.isSuccess) ok = true
                            else if (Elm.parse(raw)?.firstOrNull() == 0x7F.toByte()) refused = true
                        }
                        if (!ok && !Cars.now.sendsAll) {
                            // Ids differ between Tatas: before calling the car off, see whether any other reading comes back
                            for (q in obd.slow) {
                                if (!running) break
                                if (slow(q)) some = true
                            }
                            if (!some && !refused && !probed) { probed = true; notes += "\n" + elm.probe(); lastDump = 0 }
                            live.value = live.value.copy(car = car)
                        }
                        if (ok) {
                            // Power is what moves; temperatures, tyres and cells can wait, longer still in a launch or hard stop
                            if (now - slowAt >= if (abs(n(car.powerKw)) > 25) 2_000 else 400) {
                                slowAt = now
                                val more = obd.extra.filter { (mute[it.pid] ?: 0) < 3 }
                                if (e++ % 3 == 2 && more.isNotEmpty()) { val q = obd.extra[e / 3 % obd.extra.size]; if (q in more) mute[q.pid] = if (slow(q)) 0 else (mute[q.pid] ?: 0) + 1 }
                                else { slow(if (obd.rare.isNotEmpty() && n % 20 == 19) obd.rare[n / 20 % obd.rare.size] else obd.slow[n % obd.slow.size]); n++ }
                            }
                            lastOk = now
                            val l = loc?.takeIf { now - it.time < 5000 && it.accuracy < 30 }
                            val here = l?.let { it.latitude to it.longitude }
                            val kmh = l?.takeIf { it.hasSpeed() }?.speed?.times(3.6)?.toDouble()
                            // The trip log keeps its three or four rows a second, however fast the car answers
                            if (now - sampleAt < 250) { live.value = live.value.copy(car = car); continue }
                            sampleAt = now
                            val cells = car.cells.filterNotNull()
                            // a Tata's pair stands for as long as the power stays near what it was read under
                            val both = Cars.now.sendsAll || (now - pairAt < 30_000 && abs(n(car.powerKw) - pairKw) < 5)
                            val sample = Sample(
                                now, l?.latitude ?: Double.NaN, l?.longitude ?: Double.NaN,
                                l?.let { mslAltitude(it) } ?: Double.NaN, kmh ?: Double.NaN,
                                n(car.socDisplay ?: car.socBms), n(car.powerKw), n(car.battMaxC), n(car.cedKwh),
                                n(car.cecKwh), n(car.outdoorC), n(car.voltage), n(car.current), n(car.battMinC),
                                // live per-cell min/max from 220101; fall back to the last full cell scan
                                n((car.cellMinV ?: cells.minOrNull()).takeIf { both }), n((car.cellMaxV ?: cells.maxOrNull()).takeIf { both }),
                                n(car.inletC), n(car.auxV), n(car.socBms), n(car.maxRegenKw), n(car.maxPowerKw),
                                n(car.indoorC), n(car.odoKm),
                                car.tyres?.map { it.first } ?: Sample.NAN4, car.tyres?.map { if (it.first.isNaN()) Double.NaN else it.second.toDouble() } ?: Sample.NAN4, n(car.soh),
                            )
                            val moved = moving(sample, prevSample)
                            if (here != null) Goals.follow(this, here)
                            prevSample = sample
                            if (moved) { lastMove = now; parked = false }
                            // Car switched off but the battery computer keeps answering: nothing draws power and
                            // nothing moves. Close after 2 min of that, or 10 min of standing still at all.
                            val still = now - lastMove
                            // Charging: power flowing into the battery while standing still. Never within a minute of
                            // moving, so regen (current flowing in while braking) can't count.
                            val inKw = -n(car.powerKw)
                            if (!(inKw > 0.3)) inflowSince = now else if (inflowSince == 0L) inflowSince = now
                            // Without GPS (garage) or the flag, 3 min of unbroken inflow with the odometer still: regen
                            // never lasts that long without the car moving.
                            val charging = still > 60_000 && car.socDisplay != null && !(kmh != null && kmh > 1) && inKw > 0.3 &&
                                (chg != null || (kmh != null && inKw > 1) || now - inflowSince > 180_000) // once started, a lost GPS fix doesn't end it
                            if (charging) {
                                if (trip != null) { trip?.finish(); trip = null }
                                parked = true
                                chg = ChargeLog.track(chg, car.socDisplay!!, inKw, now)
                                ChargeLog.record(this, chg!!.start, now, car.socDisplay!!, inKw, car.battMinC, car.battMaxC)
                                lastChg = now
                                val at = Prefs.chargeAlert(this)
                                if (chg!!.socFrom < at && chg!!.socTo >= at && alerted != chg!!.start) { alerted = chg!!.start; chargeAlert(chg!!.socTo) }
                            }
                            if (trip != null && (still > 600_000 || (still > 120_000 && abs(n(car.powerKw)) < 0.15))) {
                                trip?.finish(); trip = null; parked = true
                            }
                            if (parked) {
                                live.value = LiveState(true, if (chg != null) "Charging" else "Car parked", false, car, null, kmh, here, chg)
                            } else {
                                if (trip == null) lastMove = now
                                val t = trip ?: TripWriter(this, now).also { trip = it }
                                t.add(sample)
                                live.value = LiveState(true, "Recording trip", true, car, t.summary(), kmh, here)
                            }
                        } else {
                            closeTripIfStale(now); car = car.copy(regenLevel = null, doors = null); live.value = live.value.copy(car = car)
                            status(if (trip != null) "Car not answering…" else if (some) "Connected, but the car doesn't send its power. Share debug data in Settings" else if (refused) "The car answers but keeps its readings back. Share debug data in Settings" else "Adapter connected, but the car doesn't answer. Is it switched on?")
                            nap(2000)
                        }
                        if (ok && now - lastSave > 5_000) { CarStore.save(this, car); lastSave = now }
                        if (ok && now - seenAt > 5_000) car.socDisplay?.let { ChargeLog.seen(this, it, now, chg != null); seenAt = now }
                        if (now - lastDump > 30_000) {
                            dump(); trip?.let { TripStore.logRaw(this, it.id, raws) }; lastDump = now
                        }
                    }
                }
            } catch (e: Exception) {
                if (!running) break
                car = car.copy(regenLevel = null, doors = null); live.value = live.value.copy(car = car)
                closeTripIfStale(System.currentTimeMillis())
                endChargeIfStale(System.currentTimeMillis())
                val bt = getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
                val why = whyNot(e, bt?.isEnabled == true, runCatching { bt.bondedDevices.any { it.address == addr } }.getOrDefault(true))
                notes = "failed ${java.util.Date()}: $why\n$e\nbefore that: ${notes.take(1500)}"; runCatching { dump() }
                status(why)
                nap(10_000)
            }
        }
        trip?.finish()
        chg?.let { ChargeLog.add(this, it) }
        CarStore.save(this, car)
    }
}
