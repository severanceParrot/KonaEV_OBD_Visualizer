package com.akki.konatrip

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * What the drawn car screen shows: not what the dash already does (speed, charge, range), but what it means for you.
 * Worked out from the car's readings and your own trips; null = can't be said yet. Distances km, use kWh/100 km.
 */
class RetroData(
    val linked: Boolean = false, val kmh: Double? = null, val kw: Double? = null, val soc: Double? = null,
    val usual: Double? = null, val kwh: Double? = null, val aux: Double = Insights.AUX_GUESS,
    /** Predicted range against what your usual driving would give, and the main reason. */
    val vsKm: Double? = null, val why: String? = null,
    /** The last drive is over: [vsKm] is what it saved or cost against your usual. */
    val done: Boolean = false,
    /** Charge left if you headed home now, or (home not known yet) back to where this drive began. */
    val backSoc: Double? = null, val toHome: Boolean = false, val days: Double? = null,
    val bars: List<Double?> = emptyList(), val moves: List<Pair<String, Double?>> = emptyList(),
    val tyres: List<Tyre>? = null, val settling: Boolean = false,
    val softKm: Double? = null,
    val cells: List<Double> = emptyList(), val fastKw: Double? = null, val log: Log = Log(),
    val homeCost: Double? = null, val fastCost: Double? = null, // ₹ a km
    val charge: Charge? = null,
    /** Launches and stops of this drive, newest last, and your quickest to 50 and 100 (km/h; 30 and 60 in mph). */
    val runs: List<Move> = emptyList(), val best: Pair<Double?, Double?> = null to null,
) {
    /** [week] = psi lost a week against the other three (so weather cancels out); null = not enough trips yet. */
    class Tyre(val psi: Double, val low: Boolean, val week: Double?) {
        val leaking get() = week != null && week >= LEAK
        val days get() = if (leaking) ((psi - Insights.LOW_PSI) / week!! * 7).coerceAtLeast(0.0) else null
    }
    /** [stop] = where charging on stops being worth the wait; [vsKw] = power against your past charges at this level. */
    class Charge(val dc: Boolean, val days: Double?, val perHour: Double?, val cost: Double?, val stop: Int, val ready: String?, val rest: Int?, val vsKw: Double?, val limit: String)
    /** What needs the trip and charge files: read off the main thread, now and then. */
    class Log(val backKm: Double? = null, val toHome: Boolean = false, val sagMv: Double? = null, val leaks: List<Double?> = emptyList(), val bestPsi: Double? = null,
        val capacity: Double? = null, val parkedPct: Double? = null, val fastRate: Double? = null, val curves: Map<Boolean, Map<Int, Double>> = emptyMap())

    /** Range left (km) if you held [kmh]; an estimate from air, tyres and climate. */
    fun rangeAt(kmh: Double) = kwh?.let { it / Insights.steadyPer100(kmh, aux) * 100 }

    companion object {
        const val BARS = 32
        const val LEAK = .3 // psi a week; less than this is within what the sensors wander (0.2 psi steps)
        const val DC_KW = 44.0 // the most this battery takes from a fast charger (ev-database.org)
        /** How much road the consumption graph covers: 10 km, or 6 miles. */
        val window get() = if (Units.mi) 6 * Units.MI else 10.0

        fun of(s: Snap, aux: Double?, bars: List<Double?>, settling: Boolean, log: Log = Log(), runs: List<Move> = emptyList(), best: Pair<Double?, Double?> = null to null): RetroData {
            val car = s.car; val now = s.live.trip?.takeIf { s.live.recording }; val soc = s.soc
            val p = s.prediction; val known = s.trips.any { it.km >= 1 }
            val kwh = soc?.let { kwhLeft(it, car.soh) }
            fun km(kwh: Double) = kwh / p.usual * 100
            // what one reason adds to the range, the way Prediction.why counts it
            fun reason(r: RangeReason?) = if (r == null || kwh == null) null else kwh / p.per100 * 100 - kwh / (p.per100 - r.per100) * 100
            val weather = p.reasons.firstOrNull { it.name.startsWith("At ") }; val drive = p.reasons.firstOrNull { it !== weather }
            val last = s.trips.firstOrNull().takeIf { now == null && it != null && it.km >= 1 }; val others = s.trips.filter { it.id != last?.id && it.km >= 1 }
            val vs = if (last != null) allPer100(others).takeIf { !it.isNaN() }?.let { (1 - last.per100 / it) * last.km } else kwh?.takeIf { known }?.let { it / p.per100 * 100 - km(it) }
            fun rate(perKwh: Double) = perKwh * p.usual / 100
            val day = perDay(s.trips, s.now)
            val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
            return RetroData(s.ready, s.live.kmh.takeIf { s.ready }, s.live.car.powerKw, soc, p.usual.takeIf { known }, kwh, aux ?: Insights.AUX_GUESS,
                vs, if (last != null) causeOf(last, others, (vs ?: 0.0) < 0) else p.reasons.maxByOrNull { abs(it.per100) }?.name?.takeIf { vs != null && abs(vs) >= 2 }, last != null,
                log.backKm?.takeIf { now != null && soc != null }?.let { (soc!! - it * p.per100 / kwhLeft(100.0, car.soh)).coerceAtLeast(0.0) }, log.toHome,
                if (kwh == null || day == null || soc == null) null else (kwhLeft(soc - 20, car.soh) / p.per100 * 100 / day).coerceAtLeast(0.0),
                bars, listOf(
                    "How you're driving" to reason(drive),
                    "Weather" to reason(weather),
                    "Hills so far" to now?.let { -km(hillKwh(it.climbM - it.descentM)) }?.takeIf { it.isFinite() },
                    "Braking gave back" to now?.let { km(it.regenKwh) },
                    "Climate, each hour" to aux?.let { -km(it) },
                ),
                car.tyres?.takeIf { it.size >= 4 }?.let { t -> t.take(4).mapIndexed { i, (psi, _) ->
                    val rest = t.take(4).filterIndexed { j, _ -> j != i }.map { it.first }.average()
                    Tyre(psi, psi < Insights.LOW_PSI || rest - psi >= 3, log.leaks.getOrNull(i)) } },
                settling, log.bestPsi?.let { best -> car.tyres?.map { it.first }?.average()?.let { reason(RangeReason("", pressureKwh(Insights.ROLL, it, best))) } }?.takeIf { !it.isNaN() },
                car.cells.filterNotNull(), car.maxRegenKw?.takeIf { it > 0 }?.coerceAtMost(DC_KW), log, rate(s.tariff * 1.1), log.fastRate?.let(::rate),
                s.live.charge?.let { c ->
                    val kw = -(s.live.car.powerKw ?: 0.0); val at = soc ?: c.socTo; val curve = log.curves[c.dc]
                    val stop = if (c.dc && curve != null) stopAt(curve) else 80
                    val first = Insights.minutesToCharge(at, kw, c.dc, stop.toDouble()); val full = Insights.minutesToCharge(at, kw, c.dc, 100.0)
                    val most = car.maxRegenKw?.takeIf { it > 0 }
                    Charge(c.dc, day?.let { km(c.kwh) / it }, km(kw).takeIf { kw > .5 }, if (c.dc) log.fastRate?.let { c.kwh * it } else c.kwh * s.tariff * 1.1,
                        stop, (first ?: full)?.let { clock.format(java.util.Date(s.now + it * 60_000L)) }, full?.minus(first ?: 0),
                        curve?.get((at / 5).toInt())?.let { kw - it }.takeIf { kw > .5 },
                        if (!c.dc) (if (kw > 6.3) "Car's own charger is flat out" else "The plug is the limit")
                        else if (most == null) "Fast charging" else if (most > maxOf(kw, 1.0) * 1.25 && kw < DC_KW - 2) "The charger is the limit" else "The battery is the limit")
                }, runs.filter { it.at >= (s.trip?.start ?: 0) }, best)
        }

        /** Usual charging power by battery level, in steps of 5 %: the middle value of what past charges showed. */
        fun curve(r: List<ChargeLog.Reading>): Map<Int, Double> = r.filter { it.kw > .5 && !it.soc.isNaN() }.groupBy { (it.soc / 5).toInt() }
            .filterValues { it.size >= 3 }.mapValues { (_, v) -> v.map { it.kw }.sorted()[v.size / 2] }

        /** The level where your fast charges have dropped to under half their best power; 80 % until one has been seen that far. */
        fun stopAt(curve: Map<Int, Double>): Int { val best = curve.values.maxOrNull() ?: return 80; return curve.keys.sorted().firstOrNull { it >= 8 && curve[it]!! < best / 2 }?.times(5)?.coerceIn(50, 90) ?: 80 }

        /**
         * What the battery really holds (kWh): energy that went in over the % it rose, for one charge of 30 % or more
         * watched without a break. Null when it wasn't. A little high, as some of it turns to heat.
         */
        fun capacity(r: List<ChargeLog.Reading>): Double? {
            if (r.size < 2 || r.last().soc - r.first().soc < 30 || r.zipWithNext().any { (a, b) -> b.t - a.t > 120_000 }) return null
            return r.zipWithNext().sumOf { (a, b) -> (a.kw + b.kw) / 2 * (b.t - a.t) / 3_600_000.0 } / (r.last().soc - r.first().soc) * 100
        }

        /** % a day lost standing, from the level one trip ended at and the next began, with no charge between; null under three days. */
        fun parkedPct(trips: List<TripSummary>, charges: List<ChargeSession>): Double? {
            var pct = 0.0; var days = 0.0
            trips.sortedBy { it.start }.zipWithNext { a, b ->
                val d = (b.start - a.end) / 86_400_000.0; val lost = a.socEnd - b.socStart
                if (d < .25 || lost.isNaN() || lost < -.5 || charges.any { it.end > a.end - 600_000 && it.start < b.start }) return@zipWithNext
                pct += lost; days += d
            }
            return if (days < 3) null else (pct / days).coerceAtLeast(0.0)
        }

        /** Where most drives begin or end: the place with the most of [ends] within 200 m; null when nothing stands out. */
        fun home(ends: List<Sample>): Sample? {
            val (at, n) = ends.map { a -> a to ends.count { distKm(a, it) < .2 } }.maxByOrNull { it.second } ?: return null
            return at.takeIf { n >= 4 && n >= ends.size * .3 }
        }

        /** Your km a day over the last four weeks; null until trips span three days. */
        fun perDay(trips: List<TripSummary>, now: Long): Double? {
            val t = trips.filter { now - it.start < 28 * 86_400_000L }
            val days = (now - (t.minOfOrNull { it.start } ?: return null)) / 86_400_000.0
            return if (days < 3) null else (t.sumOf { it.km } / days).takeIf { it > 1 }
        }

        /** By road to [home], or without one back to where the drive began: roads are ~1.4 × the straight line, and going back is never longer than the way you came. */
        fun backKm(s: List<Sample>, km: Double, home: Sample? = null): Double? {
            val a = s.firstOrNull { !it.lat.isNaN() } ?: return null; val b = s.last { !it.lat.isNaN() }
            return if (home != null) distKm(b, home) * 1.4 else minOf(km, distKm(a, b) * 1.4)
        }

        /** The widest gap between cells (mV) under 30 kW or more: a weak cell drops furthest when it works hardest. */
        fun sagMv(s: List<Sample>) = s.filter { it.kw >= 30 && !it.cellMin.isNaN() && !it.cellMax.isNaN() }.takeIf { it.size >= 5 }?.maxOf { (it.cellMax - it.cellMin) * 1000 }

        /** Per wheel, psi lost a week against the mean of the other three: straight line through (time, pressures) over a week or more. */
        fun leaks(p: List<Pair<Long, List<Double>>>): List<Double?> = List(4) { w ->
            val pts = p.filter { it.second.size == 4 && it.second.none { v -> v.isNaN() || v < 5 } }
                .map { (t, v) -> t / (7 * 86_400_000.0) to v[w] - (v.sum() - v[w]) / 3 }
            if (pts.size < 4 || pts.maxOf { it.first } - pts.minOf { it.first } < 1) return@List null
            val mx = pts.map { it.first }.average(); val my = pts.map { it.second }.average()
            -pts.sumOf { (it.first - mx) * (it.second - my) } / pts.sumOf { (it.first - mx).pow(2) }
        }

        /** Consumption over the last [km] of a drive in [n] equal stretches, newest last; null where it hadn't started yet. */
        fun bars(s: List<Sample>, km: Double, n: Int = BARS): List<Double?> {
            val d = DoubleArray(n); val e = DoubleArray(n); var back = 0.0
            for (i in s.size - 1 downTo 1) {
                val h = (s[i].t - s[i - 1].t) / 3_600_000.0
                if (h <= 0 || h > 10.0 / 3600 || s[i].kmh.isNaN() || s[i].kw.isNaN()) continue
                val b = n - 1 - (back / km * n).toInt()
                if (b < 0) break
                d[b] += s[i].kmh * h; e[b] += s[i].kw * h; back += s[i].kmh * h
            }
            return List(n) { if (d[it] > km / n * .2) e[it] / d[it] * 100 else null }
        }
    }
}

/**
 * The retro future car screen: 80s digital dash figures, bars and pixels, and the Kona as a line drawing, for the 7 inch
 * screen. Laid out on 1280 × 620 (775 × 620 in split screen) and scaled to fit. Always dark, like the dashes it copies.
 * [draw] is called ~60 times a second; what moves between readings (speed, power, the road) is eased here.
 */
class RetroArt(private val assets: AssetManager) {
    private val face = Typeface.createFromAsset(assets, "retro/michroma.ttf")
    private val rear = load("rear"); private val top = load("top")
    @Volatile private var flow: List<Bitmap>? = null; @Volatile private var flowLoading = false; @Volatile private var flowWanted = false
    private fun load(n: String) = assets.open("retro/$n.webp").use { BitmapFactory.decodeStream(it)!! }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val seg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND }
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG)
    private val blue = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))) // green and blue swapped
    private val lines = Paint().apply { color = 0x29000000; strokeWidth = 1.4f }
    private val scan = FloatArray(155 * 4) { i -> when (i % 4) { 0 -> 0f; 2 -> WIDE; else -> i / 4 * 4f + .7f } }
    private val roadSides = Paint().apply { shader = LinearGradient(260f, 0f, 1020f, 0f, intArrayOf(BG, BG and 0xFFFFFF, BG and 0xFFFFFF, BG), floatArrayOf(0f, .25f, .75f, 1f), Shader.TileMode.CLAMP) }
    private val roadFar = Paint().apply { shader = LinearGradient(0f, 402f, 0f, 452f, BG, BG and 0xFFFFFF, Shader.TileMode.CLAMP) }
    private val box = RectF()

    /** The seven segments (a–g) of a figure 100 high and 56 wide, leaning like the real ones. */
    private val segs = run {
        val w = 56f; val th = 16.5f; val q = th / 2; val e = 1.8f
        fun path(vararg v: Float) = Path().apply {
            for (i in v.indices step 2) { val x = v[i] + (50 - v[i + 1]) * .09f; if (i == 0) moveTo(x, v[1]) else lineTo(x, v[i + 1]) }
            close()
        }
        fun h(y: Float) = path(q + e, y, th + e, y - q, w - th - e, y - q, w - q - e, y, w - th - e, y + q, th + e, y + q)
        fun v(x: Float, a: Float, b: Float) = path(x, a + e, x + q, a + q + e, x + q, b - q - e, x, b - e, x - q, b - q - e, x - q, a + q + e)
        listOf(h(q), v(w - q, q, 50f), v(w - q, 50f, 100 - q), h(100 - q), v(q, 50f, 100 - q), v(q, q, 50f), h(50f))
    }
    private val lit = mapOf('0' to 0x3F, '1' to 0x06, '2' to 0x5B, '3' to 0x4F, '4' to 0x66, '5' to 0x6D, '6' to 0x7D, '7' to 0x07, '8' to 0x7F, '9' to 0x6F, '-' to 0x40)

    private var last = -1f; private var speed = 0f; private var power = 0f; private var road = 0f // road in metres
    private var gain = 0f // km of range won or lost against your usual, fading over about two minutes
    private var test = false // every segment on, as the screen starts

    // the glow: the picture again, small and soft, added on top
    private val small = Bitmap.createBitmap(214, 104, Bitmap.Config.ARGB_8888); private val smallC = Canvas(small)
    private val glow = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.PLUS; alpha = 82 }
    private val smallR = Rect()

    fun freeCharge() { flowWanted = false; flow = null }
    private fun flowFrames(): List<Bitmap>? {
        flowWanted = true
        if (flow == null && !flowLoading) { flowLoading = true; thread { runCatching { List(24) { load("%02d".format(java.util.Locale.US, it)) } }.getOrNull()?.let { if (flowWanted) flow = it }; flowLoading = false } }
        return flow
    }

    /** One frame: [page], sliding in from [from] for [since] seconds; [t] = seconds since the screen opened. */
    fun draw(c: Canvas, area: Rect, t: Float, page: Int, from: Int, since: Float, dir: Int, pages: Int, d: RetroData) {
        val dt = if (t < last || last < 0) 0f else (t - last).coerceAtMost(.2f)
        last = t
        val v = (d.kmh ?: 0.0).toFloat(); val kw = (d.kw ?: 0.0).toFloat()
        speed += (v - speed) * (1 - exp(-dt / .35f)); power += (kw - power) * (1 - exp(-dt / .25f))
        if (abs(v - speed) < .05f) speed = v
        road += speed / 3.6f * dt
        if (d.kw != null && d.usual != null) gain = gain * exp(-dt / 120) + ((speed - power / d.usual.toFloat() * 100) * dt / 3600)
        test = t in .3f..1.2f

        val split = area.width() < area.height() * 1.5f
        val w = if (split) SPLIT else WIDE
        val s = min(area.width() / w, area.height() / HIGH)
        c.drawColor(BG)
        c.save(); c.translate(area.left + (area.width() - w * s) / 2, area.top + (area.height() - HIGH * s) / 2); c.scale(s, s); c.clipRect(0f, 0f, w, HIGH)
        if (t > .3f) scene(c, split, w, t, page, from, since, dir, pages, d)
        smallC.drawColor(BG); smallC.save(); smallC.scale(1 / 6f, 1 / 6f); if (t > .3f) scene(smallC, split, w, t, page, from, since, dir, pages, d); smallC.restore()
        smallR.set(0, 0, (w / 6).roundToInt(), (HIGH / 6).roundToInt()); box.set(0f, 0f, w, HIGH); c.drawBitmap(small, smallR, box, glow)
        c.drawLines(scan, lines)
        c.restore()
    }

    private fun scene(c: Canvas, split: Boolean, w: Float, t: Float, page: Int, from: Int, since: Float, dir: Int, pages: Int, d: RetroData) {
        if (split) { if (page == CHARGE && d.charge != null) splitCharge(c, w, t, d) else splitDrive(c, w, d); return }
        val k = (since / SLIDE).coerceIn(0f, 1f); val e = if (k < .5f) 16 * k.pow(5) else 1 - (-2 * k + 2).pow(5) / 2
        if (k < 1 && from != page) { // the old page drifts a third as far and dims; the new one slides over it
            c.save(); c.translate(-dir * w * e / 3, 0f); page(c, from, 9f, t, d); c.restore()
            c.drawColor(((190 * e).toInt() shl 24) or (BG and 0xFFFFFF))
            c.save(); c.translate(dir * w * (1 - e), 0f); c.clipRect(0f, 0f, w, HIGH); c.drawColor(BG); page(c, page, since, t, d); c.restore()
        } else page(c, page, since, t, d)
        if (page in ENERGY..REPLAY) for (i in 0 until pages) box(c, 640f - pages * 11 + i * 22, 610f, 16f, 6f, if (i == page) CREAM else 0xFF33504C.toInt())
    }

    private fun page(c: Canvas, page: Int, since: Float, t: Float, d: RetroData) = when (page) {
        ENERGY -> energy(c, d); CAR -> car(c, t, d); BATTERY -> battery(c, t, d); REPLAY -> replay(c, t, d); CHARGE -> charge(c, since, t, d); else -> drive(c, d)
    }

    // ---- pieces

    private fun box(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int, a: Float = 1f) {
        p.color = color; p.alpha = (255 * a).toInt(); c.drawRect(x, y, x + w, y + h, p)
    }

    /** Words in the wide 70s type; returns their width. [y] = baseline. */
    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = DIM, right: Boolean = false, max: Float = 9999f): Float {
        txt.textSize = size; txt.strokeWidth = size * .045f; txt.color = color
        var w = txt.measureText(s); if (w > max) { txt.textSize = size * max / w; w = max }
        c.drawText(s, if (right) x - w else x, y, txt); return w
    }
    private fun label(c: Canvas, s: String, x: Float, y: Float, color: Int = DIM, right: Boolean = false, max: Float = 9999f) = text(c, s.uppercase(java.util.Locale.US), x, y, 23f, color, right, max)

    private fun width(s: String, h: Float): Float { var w = 0f; for (ch in s) w += h * when (ch) { '.' -> .2f; ':' -> .28f; else -> .72f }; return w - h * .16f }

    /** Seven segment figures, [y] = their top; unlit segments show faintly. [align] −1 from x, 0 centred, 1 up to x. */
    private fun figure(c: Canvas, value: String, x: Float, y: Float, h: Float, color: Int, align: Int = -1): Float {
        val s = value.replace('–', '-').replace('−', '-').replace(',', '.'); val w = width(s, h); val k = h / 100
        var px = when (align) { -1 -> x; 0 -> x - w / 2; else -> x - w }
        for (ch in s) {
            c.save(); c.translate(px, y); c.scale(k, k); seg.color = color
            when (ch) {
                '.' -> { c.drawRect(-13f, 84f, 3f, 100f, seg); px += h * .2f }
                ':' -> { c.drawRect(2f, 28f, 18f, 44f, seg); c.drawRect(0f, 62f, 16f, 78f, seg); px += h * .28f }
                else -> {
                    val on = if (test) 0x7F else lit[ch] ?: 0
                    segs.forEachIndexed { i, path -> if (on shr i and 1 == 1) seg.color = color else { seg.color = 0x0E9FD8CC }; c.drawPath(path, seg) }
                    if (ch == '+') { seg.color = color; c.drawRect(4f, 43f, 52f, 57f, seg); c.drawRect(21f, 26f, 35f, 74f, seg) }
                    px += h * .72f
                }
            }
            c.restore()
        }
        return w
    }
    private fun value(c: Canvas, s: String, unit: String, x: Float, y: Float, h: Float, color: Int, right: Boolean = false) {
        if (!right) { val w = figure(c, s, x, y, h, color); text(c, unit, x + w + 16, y + h, h * .32f) }
        else { val w = text(c, unit, x, y + h, h * .32f, right = true); figure(c, s, x - w - 16, y, h, color, 1) }
    }
    private fun whole(v: Double?) = v?.takeIf { !it.isNaN() }?.roundToInt()?.toString() ?: "--"
    private fun dist(km: Double?) = whole(km?.let(Units::d))
    private fun one(v: Double?) = v?.takeIf { !it.isNaN() }?.let { f(it) } ?: "--"
    private fun signed(km: Double?) = km?.takeIf { !it.isNaN() }?.let { Units.d(it).roundToInt() }?.let { if (it > 0) "+$it" else "$it" } ?: "--"
    private fun signed1(km: Double) = f(Units.d(abs(km))).let { if (it == "0.0") it else if (km > 0) "+$it" else "-$it" }
    private fun good(km: Double?) = if (km == null || abs(km) < .5) CREAM else if (km > 0) MINT else AMBER
    private fun mid(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = DIM) { txt.textSize = size; text(c, s, x - txt.measureText(s) / 2, y, size, color) }

    /** The battery as this car's 90 cells, 15 × 6, filled to the charge; the mark under them is 20 %. */
    private fun cells(c: Canvas, x: Float, y: Float, s: Float, soc: Double?, t: Float = 0f, charge: Int? = null, keep: Double? = null) {
        val stay = keep?.let { floor(90 * it / 100).toInt() } ?: 90 // the rest of the charge is what the way back takes
        val on = floor(90 * (soc ?: 0.0) / 100).toInt(); val wave = (t * 14) % 26
        for (i in 0 until 90) {
            val col = i / 6; val row = 5 - i % 6
            val a = if (test || i < on) 1f else if (charge != null && i == on) (if (sin(t * 6) > 0) 1f else .35f) else .1f
            box(c, x + col * s, y + row * s, s - 4, s - 4, if (charge != null && i < on && wave - col > 0 && wave - col < 3) CREAM else charge ?: if (i >= stay) AMBER else MINT, a)
        }
        box(c, x + 3 * s - 3, y + 6 * s, 2f, 8f, AMBER)
    }

    /** The last two minutes against your usual: left = range won (easing off, braking), right = range spent; ends at 1.5 km. */
    private fun meter(c: Canvas, w: Float, n: Int, d: RetroData, base: Float = 146f, h: Float = 54f) {
        val mid = w / 2; val step = (mid - 46) / n; val g = if (d.kw == null || d.usual == null) 0f else gain
        fun h(i: Int) = 26 + 92 * ((i + 1f) / n).pow(1.5f)
        for (i in 0 until n) {
            val at = (i + .5f) / n
            box(c, mid + 12 + i * step, base - h(i), step - 5, h(i), if (at > .6f) HOT else AMBER, if (test || -g / 1.5f >= at) 1f else .13f)
            box(c, mid - 12 - (i + 1) * step + 5, base - h(i), step - 5, h(i), MINT, if (test || g / 1.5f >= at) 1f else .13f)
        }
        box(c, mid - 2, base - 34, 4f, 34f, CREAM)
        figure(c, if (test) "8.8" else if (d.kw == null || d.usual == null) "--" else signed1(g.toDouble()), mid + 20, 24f, h, if (g > .05f) MINT else if (g < -.05f) AMBER else CREAM, 1); text(c, Units.dU, mid + 32, 24 + h, 24f)
        label(c, "Range won", 42f, base + 36, MINT); label(c, "Range spent", w - 42, base + 36, AMBER, true)
        mid(c, "LAST 2 MIN", mid, base + 30, 18f)
    }

    private fun roadAndCar(c: Canvas, d: RetroData) {
        c.save(); c.clipRect(260f, 402f, 1020f, 620f)
        p.strokeWidth = 2f; p.color = MINT; p.alpha = 77
        for (i in -9..9) c.drawLine(640f + i * 16, 402f, 640f + i * 165, 620f, p)
        for (i in 0 until 16) {
            val z = 1 + (i - (road / 2.2f) % 1) * .55f
            if (z <= .55f) continue
            val y = 402 + 218 / z * .98f
            if (y <= 620) { p.alpha = (140 * min(1f, 1.5f / z)).toInt(); c.drawLine(260f, y, 1020f, y, p) }
        }
        c.drawRect(260f, 402f, 1020f, 620f, roadSides); c.drawRect(260f, 401f, 1020f, 453f, roadFar); c.restore()
        // the line-drawn Kona from behind: 304 of the picture's 680 px wide, wheels at 535 of 697
        val w = 196f; val k = w / 304; val by = 606f
        p.color = BG; box.set(640 - w * .47f, by - w * .8f, 640 + w * .47f, by - w * .02f); c.drawRoundRect(box, 31f, 31f, p)
        box.set(640 - 340 * k, by - 535 * k, 640 + 340 * k, by + 162 * k); c.drawBitmap(rear, null, box, pic)
        // brake lights with strong regen, and while standing still
        if (d.linked && (power < -12 || speed < 1)) for (s in listOf(-1, 1)) { p.color = HOT; box.set(640 + s * w * .385f - w * .075f, by - w * .325f, 640 + s * w * .385f + w * .075f, by - w * .25f); c.drawRoundRect(box, 4f, 4f, p) }
    }

    // ---- pages

    private fun hero(c: Canvas, d: RetroData, x: Float, y: Float, h: Float) {
        val s = if (test) "188" else if (d.done && d.vsKm != null) signed1(d.vsKm) else signed(d.vsKm); val col = good(d.vsKm); val w = width(s, h)
        figure(c, s, x, y, h, col, 0); text(c, Units.dU, x + w / 2 + 14, y + h, 24f)
    }
    private fun title(d: RetroData) = if (d.done) "LAST DRIVE VS USUAL" else "RANGE VS YOUR USUAL"
    private fun back(d: RetroData) = if (d.toHome) "Home with" else "Back to start with"
    /** "10 km/h slower": km gained by easing off, or below 60 what 80 instead of 100 would give. */
    private fun slower(d: RetroData): Pair<String, Double?> {
        val v = Units.spd(speed.toDouble()); val step = if (Units.mi) 40 to 60 else 80 to 100; fun at(v: Double) = d.rangeAt(if (Units.mi) v * Units.MI else v)
        val (n, a, b) = if (v >= step.first - 20) Triple("10 ${Units.sU} slower", v - 10, v) else Triple("${step.first} instead of ${step.second}", step.first.toDouble(), step.second.toDouble())
        return n to at(a)?.let { it - at(b)!! }
    }

    private fun drive(c: Canvas, d: RetroData) {
        meter(c, WIDE, 26, d)
        roadAndCar(c, d)
        mid(c, title(d), 640f, 226f, 23f); hero(c, d, 640f, 242f, 120f)
        mid(c, (d.why ?: if (d.vsKm == null) "Learning your usual" else "About your usual").uppercase(java.util.Locale.US), 640f, 394f, 21f, if (d.why == null) DIM else good(d.vsKm))
        label(c, back(d), 42f, 246f); value(c, if (test) "188" else whole(d.backSoc), "%", 42f, 264f, 92f, if ((d.backSoc ?: 99.0) < 20) AMBER else MINT)
        cells(c, 42f, 376f, 20f, d.soc, keep = d.backSoc)
        label(c, "Charge in", 42f, 580f); value(c, if (test) "88" else whole(d.days), if (d.days?.roundToInt() == 1) "day" else "days", 236f, 532f, 60f, CREAM)
        value(c, if (test) "188" else if (d.kmh == null) "--" else Units.spd(speed.toDouble()).roundToInt().toString(), Units.sU, 762f, 556f, 44f, DIM)
        val (n, gain) = slower(d)
        label(c, n, 1238f, 246f, right = true); value(c, if (test) "188" else signed(gain), Units.dU, 1238f, 264f, 92f, MINT, true)
        // range by speed, 30 to 120 km/h: the column you're in is lit
        val top = d.rangeAt(30.0); val here = ((speed - 27) / 6).toInt()
        for (i in 0 until 16) {
            val h = top?.let { (d.rangeAt(30.0 + i * 6)!! / it * 14).roundToInt() } ?: 0; val on = speed > 27 && i == here.coerceIn(0, 15)
            for (r in 0 until h) box(c, 918f + i * 20, 516f - (r + 1) * 10, 16f, 7f, if (on) CREAM else MINT, if (on || test) 1f else .38f)
        }
        text(c, "${Units.spd(30.0).roundToInt()}", 918f, 544f, 19f); text(c, "${Units.spd(120.0).roundToInt()} ${Units.sU}", 1238f, 544f, 19f, right = true)
        text(c, "Range by speed, estimate", 1238f, 580f, 19f, right = true)
    }

    private fun energy(c: Canvas, d: RetroData) {
        val far = Units.d(RetroData.window).roundToInt(); val u = d.usual
        label(c, "Last $far ${Units.dU} against your usual", 42f, 50f, CREAM)
        val x0 = 42f; val zero = 330f; val st = 24.4f; val row = 17.5f; val end = x0 + BARS * st; val each = RetroData.window / BARS
        var sum = 0.0
        d.bars.takeLast(BARS).forEachIndexed { i, v ->
            val off = 1 - (v ?: return@forEachIndexed) / (u ?: return@forEachIndexed); sum += off * each // + = this stretch took less than usual
            val h = (off * 10).roundToInt().coerceIn(-10, 10)
            for (r in 0 until abs(h)) box(c, x0 + i * st, if (h > 0) zero - 6 - (r + 1) * row else zero + 8 + r * row, st - 6, row - 4, if (h > 0) MINT else AMBER)
        }
        box(c, x0, zero - 1, BARS * st - 6, 3f, CREAM)
        label(c, "Used less", x0, 100f, MINT); label(c, "Used more", x0, 548f, AMBER)
        if (u == null || d.bars.all { it == null }) text(c, "Shows as you drive", x0 + 200, 300f, 24f)
        else { val s = (if (sum >= 0) "+" else "-") + f(Units.d(abs(sum))); value(c, s, Units.dU, end, 66f, 60f, good(sum * 10), true) }
        label(c, "Moving your range", 890f, 50f, CREAM, max = 348f); text(c, "${Units.dU}, estimate", 890f, 80f, 18f)
        (d.moves.ifEmpty { MOVES.map { it to null } }).forEachIndexed { i, (n, v) ->
            val y = 128f + i * 96; val shown = (v?.takeIf { !it.isNaN() }?.let(Units::d) ?: 0.0).roundToInt(); val col = good(shown.toDouble()); val mid = 1064f; val k = (shown / 2.0).let { if (it > 0) ceil(it) else floor(it) }.toInt().coerceIn(-8, 8)
            label(c, n, 890f, y, max = 250f); figure(c, signed(v), 1238f, y - 32, 40f, col, 1)
            for (j in 0 until 8) { box(c, mid + 4 + j * 21.5f, y + 18, 17f, 18f, MINT, if (j < k) 1f else .12f); box(c, mid - 21 - j * 21.5f, y + 18, 17f, 18f, AMBER, if (j < -k) 1f else .12f) }
        }
    }

    private fun car(c: Canvas, t: Float, d: RetroData) {
        val k = 560f / 527; val cx = 440f; val cy = 310f
        box.set(cx - 340 * k, cy - 348 * k, cx + 340 * k, cy + 349 * k); c.drawBitmap(top, null, box, pic)
        val blink = sin(t * 5) > 0
        for (i in 0 until 4) {
            val left = i % 2 == 0; val x = if (left) 250f else 630f; val y = if (i < 2) 150f else 420f
            val w = d.tyres?.getOrNull(i)?.takeIf { !d.settling }; val bad = w != null && (w.low || w.leaking); val col = if (bad) AMBER else MINT
            val days = w?.days?.takeIf { !w.low }
            if (days != null) {
                value(c, whole(days), if (days.roundToInt() == 1) "day" else "days", x, y - 40, 76f, AMBER, left)
                text(c, "to ${Units.pf(Insights.LOW_PSI)} ${Units.pU}", x, y + 66, 21f, AMBER, left); text(c, "Slow leak", x, y + 94, 21f, AMBER, left)
            } else {
                text(c, if (d.settling) "Settling" else if (w == null) "Not read" else if (w.low) "Pump up" else if (w.week == null) "Learning" else "Holding", x, y + 20, 34f, if (w == null) DIM else col, left, max = 215f)
                w?.let { text(c, "${Units.pf(it.psi)} ${Units.pU}", x, y + 54, 21f, right = left) }
            }
            for (r in 0 until 4) box(c, if (left) cx - 150 else cx + 126, (if (i < 2) 150f else 400f) + r * 20, 24f, 16f, if (bad) AMBER else MINT, if (w == null) .12f else if (bad && !blink) .35f else 1f)
        }
        row(c, 0, "Home charging", rupees(d.homeCost), "₹ a ${Units.dU}", "What driving costs you", CREAM)
        row(c, 1, "Fast charging", rupees(d.fastCost), "₹ a ${Units.dU}", if (d.fastCost == null) "Add a price to a fast charge" else "At prices you've paid", if (d.fastCost == null) DIM else BLUE)
        val soft = (d.softKm ?: 0.0) <= -1
        row(c, 2, "Tyre pressure", signed(d.softKm?.coerceAtMost(0.0)), Units.dU, if (d.softKm == null) "Learning" else if (soft) "Range lost, estimate" else "Costs you nothing", if (soft) AMBER else MINT)
    }
    private fun rupees(perKm: Double?) = perKm?.let { f(if (Units.mi) it * Units.MI else it) } ?: "--"
    private fun row(c: Canvas, i: Int, n: String, v: String, unit: String, say: String, col: Int) {
        val y = 60f + i * 184; label(c, n, 930f, y, max = 308f); value(c, v, unit, 930f, y + 18, 84f, col); text(c, say, 930f, y + 134, 21f, col, max = 308f)
    }

    private fun battery(c: Canvas, t: Float, d: RetroData) {
        label(c, "Every cell against the rest", 42f, 50f, CREAM)
        val st = 54f; val mean = d.cells.average(); val blink = sin(t * 5) > 0
        for (i in 0 until 90) { // the car reads cells in 20 mV steps, so one step apart is the same
            val off = d.cells.getOrNull(i)?.let { (it - mean) * 1000 }; val weak = off != null && off < -30
            box(c, 42 + i % 15 * st, 76 + i / 15 * st, st - 6, st - 6, if (weak) HOT else if (off != null && off < -15) AMBER else MINT, if (off == null) .1f else if (weak && !blink) .4f else if (off > 5) 1f else .72f)
        }
        val mv = d.log.sagMv; val even = (mv ?: 0.0) <= 60 && d.cells.none { (it - mean) * 1000 < -30 }
        label(c, "Under load", 42f, 456f); value(c, whole(mv), "mV", 42f, 474f, 84f, if (even) MINT else AMBER)
        text(c, if (mv == null) "After a hard pull" else if (even) "Pulling together" else "One is falling behind", 42f, 594f, 21f, if (mv == null) DIM else if (even) MINT else AMBER)
        label(c, "Really holds", 440f, 456f); value(c, one(d.log.capacity), "kWh", 440f, 474f, 84f, CREAM)
        text(c, if (d.log.capacity == null) "After a charge of 30 % or more" else "${f(CAPACITY_KWH)} when new, estimate", 440f, 594f, 21f, max = 440f)
        val full = (d.fastKw ?: 0.0) >= RetroData.DC_KW - 1
        row(c, 0, "Fast charge now", whole(d.fastKw), "kW", if (d.fastKw == null) "Not read" else if (full) "Battery is ready, estimate" else "Battery is holding back", if (d.fastKw == null) DIM else if (full) MINT else AMBER)
        row(c, 1, "Lost while parked", one(d.log.parkedPct), "% a day", if (d.log.parkedPct == null) "Learning" else if (d.log.parkedPct < 1) "Sleeping well" else "Something stays awake", if ((d.log.parkedPct ?: 0.0) < 1) MINT else AMBER)
        row(c, 2, "Charge in", whole(d.days), if (d.days?.roundToInt() == 1) "day" else "days", "To 20 %, at your pace", CREAM)
    }

    /** Moving: how well braking filled the battery, one figure and a bar a stop. Standing: the last stop and launch play back at real speed. */
    private fun replay(c: Canvas, t: Float, d: RetroData) {
        val stops = d.runs.filter { !it.launch }; val launch = d.runs.lastOrNull { it.launch }; val stop = stops.lastOrNull()
        val plays = listOfNotNull(stop, launch)
        if (speed < 2 && plays.isNotEmpty()) { // each plays, then holds its end for 3 s
            var at = t.toDouble() % plays.sumOf { it.seconds + 3 }; var m = plays[0]
            for (x in plays) { m = x; if (at < x.seconds + 3) break; at -= x.seconds + 3 }
            play(c, m, at.coerceAtMost(m.seconds), d); return
        }
        val all = stops.takeIf { it.isNotEmpty() }?.let { l -> l.sumOf { it.back } / l.sumOf { it.motion } * 100 }?.coerceAtMost(100.0)
        fun col(s: Double?) = if (s == null) DIM else if (s < 40) AMBER else MINT
        label(c, "Last stop saved", 42f, 50f, CREAM); value(c, whole(stop?.score), "%", 42f, 76f, 200f, col(stop?.score))
        text(c, stop?.let { say(it) } ?: "Shows after your next stop", 42f, 318f, 24f, col(stop?.score), max = 740f)
        for (i in 0 until 16) { // one column a stop, newest right, a box per 10 %
            val s = stops.getOrNull(stops.size - 16 + i)?.score
            for (r in 0 until 10) box(c, 42f + i * 47, 544f - r * 21, 41f, 16f, col(s), if (s != null && r < (s / 10).roundToInt().coerceAtLeast(1)) 1f else .1f)
        }
        text(c, "Your last 16 stops", 42f, 590f, 21f)
        row(c, 0, "This drive", whole(all), "%", "Of braking saved, estimate", col(all))
        row(c, 1, "Came back", d.usual?.let { one(Units.d(stops.sumOf { s -> s.back } / it * 100)) } ?: "--", Units.dU, "Range from ${stops.size} ${if (stops.size == 1) "stop" else "stops"}", MINT)
        timed(c, 2, launch, true, d)
    }
    private fun say(m: Move) = if (m.score >= 60) "Great, mostly regen" else if (m.score >= 40) "Lift off a little earlier for more" else "The brake pads took most of it"
    private fun timed(c: Canvas, i: Int, m: Move?, half: Boolean, d: RetroData) {
        val to = if (half) (if (Units.mi) 30 else 50) else if (Units.mi) 60 else 100; val s = m?.to(if (Units.mi) to * Units.MI else to.toDouble()); val best = if (half) d.best.first else d.best.second
        row(c, i, "0 to $to", one(s), "s", if (best == null) "No time yet" else if (s != null && s < best + .05) "Your best so far" else "Your best is ${f(best)} s", if (s == null) DIM else CREAM)
    }
    private fun play(c: Canvas, m: Move, at: Double, d: RetroData) {
        val now = m.at(at); val col = if (m.launch) AMBER else MINT; val n = 38; val top = maxOf(m.p.maxOf { it.kmh }, 40.0); val most = m.p.maxOf { abs(it.kw) }
        label(c, if (m.launch) "Last launch" else "Last stop", 42f, 50f, CREAM); text(c, "Replay", 800f, 50f, 21f, right = true)
        value(c, whole(Units.spd(now.kmh)), Units.sU, 42f, 76f, 150f, CREAM); value(c, whole(abs(now.kw)), "kW", 800f, 126f, 100f, col, true)
        for (i in 0 until n) { // columns = speed, bright boxes = power
            val s = m.seconds * i / (n - 1); val q = m.at(s); val on = s <= at; val x = 42f + i * 20
            for (r in 0 until (q.kmh / top * 14).roundToInt()) box(c, x, 540f - r * 20, 16f, 16f, col, if (on) .75f else .13f)
            if (on) box(c, x, 540f - (abs(q.kw) / 100 * 13).roundToInt().coerceAtMost(13) * 20, 16f, 16f, CREAM)
        }
        text(c, "0 s", 42f, 590f, 21f); text(c, "${f(m.seconds)} s", 798f, 590f, 21f, right = true)
        box(c, 250f, 575f, 16f, 16f, col, .75f); text(c, "Speed", 276f, 590f, 21f); box(c, 430f, 575f, 16f, 16f, CREAM); text(c, "Power", 456f, 590f, 21f)
        if (m.launch) { timed(c, 0, m, true, d); timed(c, 1, m, false, d); row(c, 2, "Most power", whole(most), "kW", "The motor gives 100", AMBER) }
        else {
            row(c, 0, "Saved", whole(m.score), "%", say(m), if (m.score < 40) AMBER else MINT)
            row(c, 1, "Came back", d.usual?.let { "%.2f".format(java.util.Locale.US, Units.d(m.back / it * 100)) } ?: "--", Units.dU, "Range from this stop", MINT)
            row(c, 2, "Strongest", whole(m.p.maxOf { -it.kw }), "kW", "Into the battery", CREAM)
        }
    }

    private fun time(m: Int?) = if (m == null) "--" to "" else if (m < 60) "$m" to "min" else "${m / 60}:%02d".format(java.util.Locale.US, m % 60) to "h"

    private fun charge(c: Canvas, since: Float, t: Float, d: RetroData) {
        val ch = d.charge; val col = if (ch?.dc == true) BLUE else MINT
        val seen = ((since - SLIDE * .6f) / 1.1f).coerceIn(0f, 1f)
        flowFrames()?.let { fr ->
            c.save(); c.clipRect(0f, 0f, 680 * seen, HIGH); pic.colorFilter = if (ch?.dc == true) blue else null
            box.set(-10f, -58f, 656f, 625f); c.drawBitmap(fr[(t * 14).toInt() % fr.size], null, box, pic); pic.colorFilter = null; c.restore()
            if (seen < 1) box(c, 680 * seen - 3, 30f, 4f, 540f, CREAM)
        }
        label(c, if (ch == null) "Not charging" else "Your driving, added", 716f, 50f, col)
        value(c, ch?.days?.let { f(it) } ?: "--", "days", 716f, 72f, 150f, col); cells(c, 716f, 266f, 34.8f, d.soc, t, col)
        val stop = ch?.stop ?: 80
        ch?.let { label(c, it.limit, 42f, 50f, CREAM, max = 610f)
            it.vsKw?.let { k -> text(c, if (abs(k) < .5) "As fast as usual at this level" else "${f(abs(k))} kW ${if (k > 0) "faster" else "slower"} than usual at this level", 42f, 84f, 21f, if (k < -.5) AMBER else MINT) } }
        label(c, if ((d.soc ?: 0.0) < stop) "$stop % at" else "Full at", 716f, 518f); figure(c, ch?.ready ?: "--", 716f, 532f, 60f, CREAM)
        val (b, bu) = time(ch?.rest); label(c, "Last ${100 - maxOf(stop, d.soc?.toInt() ?: 0)} % takes", 970f, 518f, max = 268f); value(c, b, bu, 970f, 532f, 60f, if (ch?.dc == true) AMBER else CREAM)
        label(c, "Each hour adds", 42f, 526f); value(c, dist(ch?.perHour), Units.dU, 42f, 540f, 60f, CREAM)
        label(c, "Cost so far", 384f, 526f); value(c, whole(ch?.cost), "₹", 384f, 540f, 60f, CREAM)
    }

    private fun splitDrive(c: Canvas, w: Float, d: RetroData) {
        meter(c, w, 18, d, 142f, 50f)
        mid(c, title(d), w / 2, 222f, 23f); hero(c, d, w / 2, 240f, 130f)
        mid(c, (d.why ?: if (d.vsKm == null) "Learning your usual" else "About your usual").uppercase(java.util.Locale.US), w / 2, 406f, 21f, if (d.why == null) DIM else good(d.vsKm))
        label(c, back(d), 36f, 456f, max = 330f); value(c, whole(d.backSoc), "%", 36f, 474f, 80f, MINT)
        val (n, gain) = slower(d); label(c, n, w / 2 + 14, 456f, max = 330f); value(c, signed(gain), Units.dU, w / 2 + 14, 474f, 80f, MINT)
        strip(c, w, d.soc, MINT)
    }
    private fun splitCharge(c: Canvas, w: Float, t: Float, d: RetroData) {
        val ch = d.charge!!; val col = if (ch.dc) BLUE else MINT
        label(c, "Your driving, added", 36f, 50f, col); value(c, ch.days?.let { f(it) } ?: "--", "days", 36f, 72f, 150f, col); cells(c, 36f, 246f, 47f, d.soc, t, col)
        label(c, if ((d.soc ?: 0.0) < ch.stop) "${ch.stop} % at" else "Full at", 36f, 584f); figure(c, ch.ready ?: "--", 190f, 550f, 48f, CREAM)
        val (b, bu) = time(ch.rest); label(c, "Last ${100 - maxOf(ch.stop, d.soc?.toInt() ?: 0)} %", w / 2 + 14, 584f); value(c, b, bu, w / 2 + 204, 550f, 48f, CREAM)
    }
    private fun strip(c: Canvas, w: Float, soc: Double?, col: Int) { val s = (w - 72) / 30; for (i in 0 until 30) box(c, 36 + i * s, 578f, s - 4, 20f, col, if (test || i < ((soc ?: 0.0) * .3).roundToInt()) 1f else .12f) }

    companion object {
        const val DRIVE = 0; const val ENERGY = 1; const val CAR = 2; const val BATTERY = 3; const val REPLAY = 4; const val CHARGE = 5
        const val WIDE = 1280f; const val SPLIT = 775f; const val HIGH = 620f
        private const val BARS = RetroData.BARS
        private const val SLIDE = .9f // seconds
        private val MOVES = listOf("How you're driving", "Weather", "Hills so far", "Braking gave back", "Climate, each hour")
        const val BG = 0xFF05080C.toInt(); const val MINT = 0xFF6BF7CF.toInt(); const val AMBER = 0xFFFFB23E.toInt(); const val HOT = 0xFFFF5A3C.toInt()
        const val CREAM = 0xFFF6EBD2.toInt(); const val DIM = 0xFFA9C4C0.toInt(); const val BLUE = 0xFF4FA8FF.toInt()
    }
}
