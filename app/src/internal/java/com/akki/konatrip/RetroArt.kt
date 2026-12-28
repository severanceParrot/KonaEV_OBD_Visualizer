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
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the drawn car screen shows, worked out from the car's readings; null = not read. Distances km, use kWh/100 km. */
class RetroData(
    val linked: Boolean = false, val kmh: Double? = null, val kw: Double? = null, val soc: Double? = null,
    val rangeKm: Double? = null, val why: String? = null,
    val tripNow: Boolean = false, val tripKm: Double? = null, val per100: Double? = null, val usual: Double? = null,
    val bars: List<Double?> = emptyList(), val uses: List<Pair<String, Double>> = emptyList(),
    val tyres: List<Tyre>? = null, val settling: Boolean = false, val battC: Double? = null, val outC: Double? = null, val inC: Double? = null,
    val charge: Charge? = null,
) {
    class Tyre(val psi: Double, val c: Double, val low: Boolean)
    class Charge(val dc: Boolean, val kw: Double, val addedKm: Double, val to80: Int?, val to100: Int?, val at80: String, val at100: String)

    companion object {
        const val BARS = 32
        /** How much road the consumption graph covers: 10 km, or 6 miles. */
        val window get() = if (Units.mi) 6 * Units.MI else 10.0

        fun of(s: Snap, aux: Double?, bars: List<Double?>, settling: Boolean): RetroData {
            val car = s.car; val trip = s.trip
            val usual = allPer100(s.trips.filter { it.id != trip?.id && it.km >= 1 })
            val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
            return RetroData(s.ready, s.live.kmh.takeIf { s.ready }, s.live.car.powerKw, s.soc, s.rangeKm, s.rangeWhy,
                s.live.recording && s.live.trip != null, trip?.km, trip?.per100?.takeIf { !it.isNaN() }, usual.takeIf { !it.isNaN() },
                bars, if (s.ready) uses(s.live.kmh ?: 0.0, s.live.car.powerKw, aux ?: Insights.AUX_GUESS) else emptyList(),
                car.tyres?.takeIf { it.size >= 4 }?.let { t -> t.take(4).mapIndexed { i, (psi, c) ->
                    val rest = t.take(4).filterIndexed { j, _ -> j != i }.map { it.first }.average()
                    Tyre(psi, c.toDouble(), psi < Insights.LOW_PSI || rest - psi >= 3) } },
                settling, car.battMaxC?.toDouble(), car.outdoorC, car.indoorC,
                s.live.charge?.let { c ->
                    val kw = -(s.live.car.powerKw ?: 0.0); val now = s.soc ?: c.socTo
                    fun left(to: Double) = Insights.minutesToCharge(now, kw, c.dc, to)
                    fun at(m: Int?) = m?.let { " at " + clock.format(java.util.Date(s.now + it * 60_000L)) } ?: ""
                    Charge(c.dc, kw, c.rangeKm(allPer100(s.trips).takeIf { !it.isNaN() } ?: s.per100), left(80.0), left(100.0), at(left(80.0)), at(left(100.0)))
                })
        }

        /** Shares of what the car needs at this speed, estimated the way trips are split ([energyUses]); [kw] = measured, null = not read. */
        fun uses(kmh: Double, kw: Double?, aux: Double): List<Pair<String, Double>> {
            val v = if (kmh < 3) 0.0 else kmh
            val air = Insights.AERO * v * v * v / 100; val roll = Insights.ROLL * v / 100
            val up = ((kw ?: 0.0) - air - roll - aux).coerceAtLeast(0.0).let { if (v == 0.0) 0.0 else it }
            val all = air + roll + aux + up
            return listOf("Air" to air, "Tyres" to roll, "Climate, systems" to aux, "Speeding up" to up).map { it.first to it.second / all }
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
    private var peak = 0f; private var peakAt = 0f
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
        if (t < peakAt || power >= peak || t - peakAt > 6) { peak = power; peakAt = t }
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
        if (page == ENERGY || page == CAR) for (i in 0 until pages) box(c, 640f - pages * 11 + i * 22, 606f, 16f, 6f, if (i == page) CREAM else 0xFF33504C.toInt())
    }

    private fun page(c: Canvas, page: Int, since: Float, t: Float, d: RetroData) = when (page) {
        ENERGY -> energy(c, d); CAR -> car(c, t, d); CHARGE -> charge(c, since, t, d); else -> drive(c, d)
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
    private fun socColor(soc: Double?) = if (soc != null && soc <= 20) AMBER else MINT

    /** The battery as this car's 90 cells, 15 × 6, filled to the charge; the mark under them is 20 %. */
    private fun cells(c: Canvas, x: Float, y: Float, s: Float, soc: Double?, t: Float = 0f, charge: Int? = null) {
        val on = floor(90 * (soc ?: 0.0) / 100).toInt(); val wave = (t * 14) % 26
        for (i in 0 until 90) {
            val col = i / 6; val row = 5 - i % 6
            val a = if (test || i < on) 1f else if (charge != null && i == on) (if (sin(t * 6) > 0) 1f else .35f) else .1f
            box(c, x + col * s, y + row * s, s - 4, s - 4, if (charge != null && i < on && wave - col > 0 && wave - col < 3) CREAM else charge ?: socColor(soc), a)
        }
        box(c, x + 3 * s - 3, y + 6 * s, 2f, 8f, AMBER)
    }

    /** Regen grows left (to 70 kW), power right (to 100 kW, the motor's most); the cap is the last few seconds' peak. */
    private fun meter(c: Canvas, w: Float, n: Int, base: Float = 146f) {
        val mid = w / 2; val step = (mid - 46) / n
        fun h(i: Int) = 26 + 92 * ((i + 1f) / n).pow(1.5f)
        for (i in 0 until n) {
            val at = (i + .5f) / n; val col = (i + 1f) / n
            box(c, mid + 12 + i * step, base - h(i), step - 5, h(i), if (col > .85f) HOT else if (col > .55f) AMBER else CREAM, if (test || power / 100 >= at) 1f else .13f)
            box(c, mid - 12 - (i + 1) * step + 5, base - h(i), step - 5, h(i), MINT, if (test || -power / 70 >= at) 1f else .13f)
        }
        if (peak > 3 && !test) { val i = ((peak / 100 * n).roundToInt() - 1).coerceIn(0, n - 1); box(c, mid + 12 + i * step, base - h(i) - 10, step - 5, 5f, CREAM) }
        box(c, mid - 2, base - 34, 4f, 34f, CREAM)
    }
    private fun kw(c: Canvas, x: Float, d: RetroData, h: Float) {
        figure(c, if (test) "188" else if (d.kw == null) "--" else abs(power.roundToInt()).toString(), x - 8, 24f, h, if (power < -1) MINT else CREAM, 1); text(c, "kW", x + 6, 24 + h, 24f)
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

    private fun drive(c: Canvas, d: RetroData) {
        meter(c, WIDE, 26); kw(c, 640f, d, 54f)
        label(c, "Regen", 42f, 182f, MINT); label(c, "Power", 1238f, 182f, AMBER, true)
        roadAndCar(c, d)
        figure(c, if (test) "188" else if (d.kmh == null) "--" else Units.spd(speed.toDouble()).roundToInt().toString(), 640f, 180f, 200f, CREAM, 0)
        text(c, Units.sU, 926f, 372f, 24f, right = true)
        label(c, "Battery", 42f, 246f); value(c, if (test) "188" else whole(d.soc), "%", 42f, 264f, 92f, socColor(d.soc)); cells(c, 42f, 376f, 20f, d.soc)
        label(c, "Range", 42f, 540f); value(c, if (test) "888" else dist(d.rangeKm), Units.dU, 176f, 512f, 74f, CREAM)
        text(c, (if (d.tripNow) "Trip " else "Last trip ") + Units.eShort, 1238f, 246f, 23f, right = true, max = 330f)
        figure(c, if (test) "88.8" else Units.ef(d.per100).ifSeg(), 1238f, 264f, 92f, CREAM, 1)
        for (i in 0 until 15) { // the last stretch of road, kWh/100 km in steps of 4; over 16 amber
            val h = d.bars.getOrNull(d.bars.size - 15 + i)?.let { (it / 4).roundToInt().coerceIn(1, 6) } ?: 0
            for (r in 0 until 6) box(c, 940f + i * 20, 376f + (5 - r) * 20, 16f, 16f, if (r >= 4) AMBER else MINT, if (test || r < h) 1f else .1f)
        }
        value(c, if (test) "88.8" else one(d.tripKm?.let(Units::d)), Units.dU, 1238f, 512f, 74f, CREAM, true)
    }

    private fun energy(c: Canvas, d: RetroData) {
        val far = Units.d(RetroData.window).roundToInt()
        // units that count up when you use less (km/kWh) can't be stacked, so the graph keeps kWh/100 km for those
        val plain = Units.e(20.0) < Units.e(10.0); fun show(per100: Double) = if (plain) per100 else Units.e(per100)
        label(c, "${if (d.tripNow) "This trip" else "Last trip"}, last $far ${Units.dU}", 42f, 50f, CREAM); text(c, if (plain) "kWh/100 km" else Units.eU, 42f, 84f, 21f)
        val x0 = 92f; val y0 = 520f; val st = 23f; val row = 17.5f; val end = x0 + BARS * st
        for (v in 0..30 step 10) { val y = y0 - v / 1.5f * row; text(c, "${show(v.toDouble()).roundToInt()}", 78f, y + 7, 19f, right = true); box(c, x0, y, BARS * st, 1f, DIM, .22f) }
        d.bars.takeLast(BARS).forEachIndexed { i, v ->
            val h = ((v ?: return@forEachIndexed) / 1.5).roundToInt().coerceIn(0, 22)
            for (r in 0 until h) box(c, x0 + i * st, y0 - (r + 1) * row + 2, st - 5, row - 4, if ((r + 1) * 1.5 > (d.usual ?: 16.0)) AMBER else MINT)
        }
        if (d.bars.all { it == null }) text(c, "Shows as you drive", x0 + 40, 330f, 24f)
        d.usual?.let { u ->
            val y = y0 - (u / 1.5).toFloat() * row
            for (i in 0 until BARS) box(c, x0 + i * st, y - 1, 12f, 3f, CREAM)
            val w = text(c, "Usual ${f(show(u))}", end, 84f, 21f, CREAM, true); for (i in 0 until 3) box(c, end - w - 70 + i * 20, 75f, 12f, 3f, CREAM)
        }
        text(c, "$far ${Units.dU} ago", x0, 556f, 19f); text(c, "now", end, 556f, 19f, right = true)
        label(c, "Using range now", 890f, 50f, CREAM); text(c, "estimate", 890f, 80f, 18f)
        USE_NAMES.forEachIndexed { i, n ->
            val y = 120f + i * 74; val v = d.uses.getOrNull(i)?.second; val col = listOf(CREAM, MINT, AMBER, HOT)[i]
            label(c, n, 890f, y, max = 262f); text(c, v?.let { "${(it * 100).roundToInt()} %" } ?: "--", 1238f, y, 24f, col, true)
            for (j in 0 until 17) box(c, 890 + j * 20.5f, y + 12, 16f, 22f, col, if (v != null && j < (v * 17).roundToInt()) 1f else .12f)
        }
        label(c, "Range", 890f, 440f); value(c, dist(d.rangeKm), Units.dU, 890f, 458f, 92f, CREAM); d.why?.let { label(c, it, 890f, 586f, MINT, max = 348f) }
    }

    private fun car(c: Canvas, t: Float, d: RetroData) {
        val k = 560f / 527; val cx = 440f; val cy = 310f
        box.set(cx - 340 * k, cy - 348 * k, cx + 340 * k, cy + 349 * k); c.drawBitmap(top, null, box, pic)
        val blink = sin(t * 5) > 0
        for (i in 0 until 4) {
            val left = i % 2 == 0; val x = if (left) 250f else 630f; val y = if (i < 2) 120f else 390f
            val w = d.tyres?.getOrNull(i)?.takeIf { !d.settling }; val low = w?.low == true
            value(c, w?.let { Units.pf(it.psi) } ?: "--", Units.pU, x, y, 88f, if (low) AMBER else CREAM, left)
            label(c, if (d.settling) "Settling" else if (w == null) "Not read" else Units.deg(w.c) + if (low) " low" else "", x, y + 122, if (low) AMBER else DIM, left)
            for (r in 0 until 4) box(c, if (left) cx - 150 else cx + 126, (if (i < 2) 150f else 400f) + r * 20, 24f, 16f, if (low) AMBER else MINT, if (w == null) .12f else if (low && !blink) .35f else 1f)
        }
        listOf(Triple("Battery", d.battC, MINT), Triple("Outside", d.outC, AMBER), Triple("Cabin", d.inC, CREAM)).forEachIndexed { i, (n, v, col) ->
            val y = 70f + i * 180
            label(c, n, 990f, y); value(c, whole(v?.let(Units::t)), Units.tU, 990f, y + 20, 92f, col)
            for (r in 0 until 6) box(c, 1214f, y + 100 - r * 16.5f, 24f, 12f, col, if (v != null && r < (v / 7).roundToInt()) 1f else .12f)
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
        label(c, if (ch == null) "Not charging" else if (ch.dc) "DC fast charging" else "AC charging", 716f, 50f, col)
        value(c, whole(d.soc), "%", 716f, 72f, 170f, col); cells(c, 716f, 266f, 34.8f, d.soc, t, col)
        val (a, au) = time(ch?.to80); val (b, bu) = time(ch?.to100)
        label(c, "80 %" + (ch?.at80 ?: ""), 716f, 518f, max = 236f); value(c, a, au, 716f, 532f, 60f, CREAM)
        label(c, "100 %" + (ch?.at100 ?: ""), 970f, 518f, max = 260f); value(c, b, bu, 970f, 532f, 60f, CREAM)
        label(c, "Power", 42f, 526f); value(c, one(ch?.kw), "kW", 42f, 540f, 60f, CREAM)
        label(c, "Added", 330f, 526f); value(c, dist(ch?.addedKm), Units.dU, 330f, 540f, 60f, CREAM)
    }

    private fun splitDrive(c: Canvas, w: Float, d: RetroData) {
        meter(c, w, 18, 142f); kw(c, w / 2, d, 50f)
        figure(c, if (test) "188" else if (d.kmh == null) "--" else Units.spd(speed.toDouble()).roundToInt().toString(), w / 2, 176f, 200f, CREAM, 0)
        val u = Units.sU; txt.textSize = 24f; text(c, u, w / 2 - txt.measureText(u) / 2, 412f, 24f)
        label(c, "Battery", 36f, 452f); value(c, whole(d.soc), "%", 36f, 470f, 84f, socColor(d.soc))
        label(c, "Range", w / 2 + 4, 452f); value(c, dist(d.rangeKm), Units.dU, w / 2 + 4, 470f, 84f, CREAM)
        strip(c, w, d.soc, socColor(d.soc))
    }
    private fun splitCharge(c: Canvas, w: Float, t: Float, d: RetroData) {
        val ch = d.charge!!; val col = if (ch.dc) BLUE else MINT
        label(c, if (ch.dc) "DC fast charging" else "AC charging", 36f, 50f, col); value(c, whole(d.soc), "%", 36f, 72f, 150f, col); value(c, one(ch.kw), "kW", w - 36, 132f, 90f, CREAM, true)
        cells(c, 36f, 246f, 47f, d.soc, t, col)
        val (a, au) = time(ch.to80); val (b, bu) = time(ch.to100)
        label(c, "80 %", 36f, 566f); value(c, a, au, 130f, 546f, 56f, CREAM); label(c, "100 %", w / 2 + 4, 566f); value(c, b, bu, w / 2 + 120, 546f, 56f, CREAM)
    }
    private fun strip(c: Canvas, w: Float, soc: Double?, col: Int) { val s = (w - 72) / 30; for (i in 0 until 30) box(c, 36 + i * s, 578f, s - 4, 20f, col, if (test || i < ((soc ?: 0.0) * .3).roundToInt()) 1f else .12f) }

    private fun String.ifSeg() = if (any { it.isDigit() }) this else "--"

    companion object {
        const val DRIVE = 0; const val ENERGY = 1; const val CAR = 2; const val CHARGE = 3
        const val WIDE = 1280f; const val SPLIT = 775f; const val HIGH = 620f
        private const val BARS = RetroData.BARS
        private const val SLIDE = .9f // seconds
        private val USE_NAMES = listOf("Air", "Tyres", "Climate, systems", "Speeding up")
        const val BG = 0xFF05080C.toInt(); const val MINT = 0xFF6BF7CF.toInt(); const val AMBER = 0xFFFFB23E.toInt(); const val HOT = 0xFFFF5A3C.toInt()
        const val CREAM = 0xFFF6EBD2.toInt(); const val DIM = 0xFFA9C4C0.toInt(); const val BLUE = 0xFF4FA8FF.toInt()
    }
}
