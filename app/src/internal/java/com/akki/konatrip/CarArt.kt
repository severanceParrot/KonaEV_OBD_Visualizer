package com.akki.konatrip

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The drawn car screen, plain and matte like a Tesla's dash: a rendered Kona on a flat background, small text, little colour.
 * One camera path around the car (front, behind, above) joins the pages: changing page flies the camera along it.
 * On the Kona's wide screen the figures stand in a column on the right; a split screen puts them underneath.
 * Android Auto's bar floats over the bottom of the surface, below the area we are given, so backgrounds carry on down to [foot].
 * Android Auto lays its page buttons over the top right corner, so nothing is drawn there ([CORNER_W] × [CORNER_H]).
 * [draw] is called ~60 times a second; what moves between readings (speed, power, the road) is eased here.
 */
class CarArt(internal val assets: AssetManager, internal val wait: Boolean = false) {
    internal class Look(val bg: Int, val ink: Int, val soft: Int, val line: Int, val lane: Int, val green: Int, val blue: Int, val mid: Int, val amber: Int, val card: Int)
    internal val day = Look(0xFFF1F2F3.toInt(), 0xFF1B1C1E.toInt(), 0xFF666A6F.toInt(), 0xFFD5D7D9.toInt(), 0xFFFFFFFF.toInt(), 0xFF1F9D5C.toInt(), 0xFF3B76E0.toInt(), 0xFFA9AEB4.toInt(), 0xFFC9720A.toInt(), 0xFFFFFFFF.toInt())
    internal val night = Look(0xFF141517.toInt(), 0xFFEDEDEE.toInt(), 0xFF9B9EA3.toInt(), 0xFF35373B.toInt(), 0xFF54575C.toInt(), 0xFF3DB575.toInt(), 0xFF5A91F0.toInt(), 0xFF6D7278.toInt(), 0xFFEBA13C.toInt(), 0xFF202225.toInt())
    internal var k = day

    private val medium = Typeface.createFromAsset(assets, "kona/medium.otf"); private val regular = Typeface.createFromAsset(assets, "kona/regular.otf"); private val dial = Typeface.createFromAsset(assets, "kona/dial.ttf")
    internal val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { fontFeatureSettings = "tnum" }
    internal val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    internal val dim = ColorMatrixColorFilter(ColorMatrix().apply { setScale(.72f, .72f, .74f, 1f) })
    internal val box = RectF(); internal val path = Path(); internal val clip = Path()

    // ---- the pictures: big ones for where the camera rests, and the flight between them

    private val work = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
    private val stills = ConcurrentHashMap<String, Bitmap>(); private val asked = HashSet<String>()
    internal val dir = Cars.now.art
    internal fun open(n: String) = try { assets.open("$dir/$n") } catch (_: java.io.FileNotFoundException) { assets.open("kona/$n") } // what isn't of the car is kept once
    internal fun still(n: String): Bitmap? {
        if (asked.add(n)) task { stills[n] = open("$n.webp").use { BitmapFactory.decodeStream(it)!! }.let { Coat.on(assets, dir, n, it) }.apply { setHasMipMap(true) } }
        return stills[n]
    }
    internal fun task(f: () -> Unit) { val done = work.submit { runCatching(f) }; if (wait) done.get() }

    /** Flight frames are unpacked one at a time, as the camera gets there, into three bitmaps taking turns. */
    private val flight = arrayOfNulls<ByteArray>(FRAMES); private val slots = arrayOfNulls<Bitmap>(3)
    @Volatile private var ready = -1; @Volatile private var busy = false; private var shown = -1
    @Volatile private var readyAt = -1; private var asking = -1
    private fun fly(i: Int): Bitmap? {
        if (!busy && i != asking) {
            asking = i; busy = true; val into = (0..2).first { it != ready && it != shown }
            task {
                try {
                    val b = flight[i] ?: open("f%03d.webp".format(Locale.US, i)).use { it.readBytes() }.also { flight[i] = it }
                    slots[into] = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inMutable = true; inBitmap = slots[into] }).let { Coat.on(assets, dir, "f%03d".format(Locale.US, i), it) }; ready = into; readyAt = i
                } finally { busy = false }
            }
        }
        shown = ready; return slots.getOrNull(shown)
    }

    /** Where things are in the front picture, as parts of its width and height: the cable, and the top of each cell (row by row from the back). */
    private val points by lazy { org.json.JSONObject(open("points.json").use { it.reader().readText() }) }
    private val cable by lazy { points.getJSONArray("cable").let { a -> List(a.length()) { a.getJSONArray(it).let { p -> p.getDouble(0).toFloat() to p.getDouble(1).toFloat() } } } }
    private val cells by lazy { points.getJSONArray("cells").let { a -> List(a.length()) { a.getJSONArray(it).let { q -> FloatArray(8) { i -> q.getJSONArray(i / 2).getDouble(i % 2).toFloat() } } } } }

    // ---- state

    private var last = -1f; internal var speed = 0f; internal var power = 0f; internal var road = 0f; internal var flow = 0f; internal var brake = 0f
    private var push = 0f; private var pace = 0f // how fast power and speed are moving on screen
    private var top = 0f; private var topFor = 0f; private var back = 0f // the peak of this pull (kW), and what this slowdown gave back (Wh)
    internal var w = 800f; internal var h = 720f; internal var foot = 720f; internal var wide = false; private var m = 800f // [m] = width of the main part; the figures' column is right of it
    private val themes = Themes(assets, ::still); private val living = Living(this, assets); private var look = Prefs.LOOKS[0]; private var step = 0f; private var restart = true; private var dark = false; private var plain = false // charging without the light show
    internal var fade = 1f; internal var grow = 1f // of the page being drawn: how visible, and how far its figures and bars have come up

    /** One frame: [page], arriving from [from] for [since] seconds; [t] = seconds since the screen opened. */
    fun draw(c: Canvas, area: Rect, t: Float, page: Int, from: Int, since: Float, dir: Int, pages: Int, d: CarFacts, dark: Boolean = false, now: Pair<Double?, Double?> = d.kw to d.kmh, look: String = Prefs.LOOKS[0], dot: Int = page, plain: Boolean = false) {
        this.plain = plain; restart = t < last || last < 0; this.look = look
        val dt = if (t < last || last < 0) 0f else (t - last).coerceAtMost(.2f)
        step = dt; this.dark = dark; last = t; k = if (dark) night else day; pic.colorFilter = if (dark) dim else null
        val v = (now.second ?: 0.0).toFloat(); val kw = (now.first ?: 0.0).toFloat()
        if (restart) speed = v
        glide(speed, pace, v, dt).let { (a, b) -> speed = max(0f, a); pace = b }; glide(power, push, kw, dt).let { (a, b) -> power = a; push = b }
        if (power >= top) { top = power; topFor = 0f } else { topFor += dt; if (topFor > 1.6f) top = max(max(power, 0f), top - 45 * dt) }
        if (power < -2) back -= power * dt / 3.6f else if (power > 12) back = 0f
        road += speed / 3.6f * dt; flow += power * dt * .09f
        brake += ((if (d.linked && (power < -12 || speed < 1)) 1f else 0f) - brake) * (1 - exp(-dt / .12f))

        val s = min(area.width() / 760f, area.height() / 720f)
        w = area.width() / s; h = area.height() / s; foot = max(h, (c.height - area.top) / s); wide = w > h * 1.45f; m = if (wide) w * .6f else w
        c.drawColor(k.bg)
        c.save(); c.translate(area.left.toFloat(), area.top.toFloat()); c.scale(s, s); c.clipRect(0f, 0f, w, foot)
        val opening = page == from || since > t
        if (!plain && (page == CHARGE || from == CHARGE && !opening)) flood(c, t, d, if (page == CHARGE) ease((if (opening) t else since) / .9f) else 1 - ease(since / .4f))
        scene(c, page, if (opening) page else from, if (opening) t - .1f else since, opening, t, d)
        if (!wide) { val y = rows(1); p.shader = LinearGradient(0f, y - 24, 0f, y - 2, k.bg and 0xFFFFFF, k.bg, Shader.TileMode.CLAMP); p.alpha = 255; c.drawRect(0f, y - 24, w, foot, p); p.shader = null }
        val since2 = if (opening) t - .5f else since
        if (!opening && since < .24f) page(c, from, 1 - since / .24f, 1f, -dir * 40f * since / .24f, t, d)
        val a = ((since2 - .24f) / .4f).coerceIn(0f, 1f)
        if (a > 0) page(c, page, a, out((since2 - .24f) / 1.1f), if (opening) 0f else dir * 44f * (1 - out((since2 - .24f) / .6f)), t, d)
        fade = 1f; if (d.open.isNotEmpty()) doors(c, d.open); dots(c, dot, pages, if (opening) t else since)
        c.restore()
    }
    /** Whatever page is showing: the car from above with what stands open. */
    private fun doors(c: Canvas, open: List<Int>) {
        if (asked.add("above")) task { stills["above"] = above(assets) }
        val b = stills["above"]; val cw = 470f; val ch = 168f; val x = (w - cw) / 2; val y = h - ch - 20; card(c, x, y, cw, ch); ink(k.amber).style = Paint.Style.STROKE; p.strokeWidth = 5f; c.drawRoundRect(box, 20f, 20f, p); p.style = Paint.Style.FILL; val bh = ch - 28; val bw = bh * (b?.let { it.width / it.height.toFloat() } ?: .5f); box.set(x + 52, y + 14, x + 52 + bw, y + 14 + bh)
        b?.let { pic.alpha = 255; c.drawBitmap(it, null, box, pic) }; drawOpen(c, RectF(box), open, k.amber); wrap(doorWords(open), (cw - bw - 130) * .68f).take(3).let { l -> l.forEachIndexed { i, s -> text(c, s, x + bw + 104, y + ch / 2 + 11 + (i - (l.size - 1) / 2f) * 36, 30f, k.ink, bold = true, max = cw - bw - 124) } }
    }
    /** A needle at [x] moving at [u], carried to [to] by a spring that doesn't overshoot: smooth however unevenly the car answers. */
    private fun glide(x: Float, u: Float, to: Float, dt: Float): Pair<Float, Float> { val f = 9.75f; val a = x - to; val b = u + f * a; val e = exp(-f * dt); return to + (a + b * dt) * e to (b - f * (a + b * dt)) * e }
    internal fun ease(x: Float) = x.coerceIn(0f, 1f).let { if (it < .5f) 4 * it * it * it else 1 - (-2 * it + 2).pow(3) / 2 }
    internal fun out(x: Float) = 1 - (1 - x.coerceIn(0f, 1f)).pow(3)
    internal fun mix(a: Float, b: Float, x: Float) = a + (b - a) * x

    private fun page(c: Canvas, page: Int, a: Float, g: Float, dx: Float, t: Float, d: CarFacts) {
        fade = a; grow = g; c.save(); c.translate(dx, 0f)
        when (page) { TRIP -> trip(c, d); SINCE -> since(c, d); BATTERY -> battery(c, d); TYRES -> tyres(c, t, d); CHARGE -> charge(c, d); DRIVE -> scene(c, d, a, foot, step, restart); CLASSIC -> drive(c, d); COCKPIT -> when (look) { "Standard" -> standard(c, d); "Cockpit" -> cockpit(c, d); else -> theme(c, d, a) } }
        c.restore()
    }

    // ---- the car and the camera

    /** Where the camera rests for a page: frame of the flight, and the picture's middle and width on the screen. Null = no car on it. */
    private class Spot(val f: Float, val x: Float, val y: Float, val w: Float)
    private fun spot(page: Int): Spot? = when (page) {
        CLASSIC -> behind(meter() - if (wide) 80 else 62, if (wide) 250f else 268f, m * .98f, if (wide) m * .69f else m * .56f)
        CHARGE -> if (wide && plain) front(236f, h - 116) else if (wide) front(196f, h - 40, w / 2 - 20) else front(250f, rows(1) - 98)
        BATTERY -> front(if (wide) 296f else 306f, if (wide) h - 24 else rows(1) - 14)
        TYRES -> { val top = if (wide) 34f else 74f; val b = if (wide) h - 34 else rows(1) - 24; Spot(TOP, m / 2, (top + b) / 2, (b - top) / .64f) }
        else -> null
    }
    private fun behind(bottom: Float, top: Float, most: Float, x: Float = m / 2) = min((bottom - top) / .47f, most).let { Spot(BEHIND, x, bottom - it * .8f * .365f, it) }
    private fun front(top: Float, bottom: Float, x: Float = m / 2) = min((bottom - top) / .47f, (m - 40) / .74f).let { Spot(FRONT, x + it * .02f, (top + bottom) / 2, it) }

    private fun scene(c: Canvas, page: Int, from: Int, since: Float, opening: Boolean, t: Float, d: CarFacts) {
        val b = spot(page); val a = if (opening) b?.let { Spot(if (it.f == BEHIND) FRONT + 14 else (it.f + 60).coerceAtMost(TOP), it.x, it.y, it.w * .94f) } else spot(from)
        if (a == null && b == null) return
        val e = ease(since / if (opening) 2.1f else 1.35f)
        // a page without a car: the camera flies on a little and the car fades; coming back it does the opposite
        val p0 = a ?: Spot(if (b!!.f > 100) b.f - 34 else b.f + 34, b.x, b.y, b.w * .9f); val p1 = b ?: Spot(if (a!!.f > 100) a.f - 34 else a.f + 34, a.x, a.y, a.w * .9f)
        fade = (if (b == null) 1 - since / .4f else if (a == null || opening) (since + .05f) / .45f else 1f).coerceIn(0f, 1f)
        if (fade <= 0) return
        val f = mix(p0.f, p1.f, e); val cw = mix(p0.w, p1.w, e) * (1 - .14f * sin(e * 3.1416f) * (abs(p1.f - p0.f) / 90).coerceAtMost(1f)) * (1 - .05f * (speed / 120).coerceAtMost(1f) * (if (b?.f == BEHIND) e else 0f)); val x = mix(p0.x, p1.x, e); val y = mix(p0.y, p1.y, e)
        box.set(x - cw / 2, y - cw * .4f, x + cw / 2, y + cw * .4f); val at = RectF(box)
        val near = (1 - abs(f - BEHIND) / 9).coerceIn(0f, 1f); if (near > 0 && (page == CLASSIC || from == CLASSIC)) lanes(c, at, near)

        val rest = e >= 1f; val name = when (f) { FRONT -> "front"; BEHIND -> "behind"; else -> "top" }
        // the body turns to glass once the camera has stopped in front, and back before it leaves
        if (b?.f == FRONT && page in GLASS) LAYERS.forEach(::still) // unpacked while the camera is on its way
        val glassy = b?.f == FRONT && page in GLASS && LAYERS.all(stills::containsKey); val was = from in GLASS && !opening && from != page
        val settled = since - if (opening) 2.1f else 1.35f; val x1 = if (glassy) ease(settled / 1.1f) else 0f; val x0 = if (was) 1 - since / .3f else 0f
        if (glassy && was && a?.f == FRONT) glass(c, at, 1f, fill(d, since / 1.2f), page, t, d)
        else {
            val still = if (rest || f == FRONT || was && since < .3f) still(if (was && since < .3f) "front" else name) else { b?.let { still(when (it.f) { FRONT -> "front"; BEHIND -> "behind"; else -> "top" }) }; null }
            if (x1 < 1) { c.save(); if (x1 > 0) c.clipRect(at.left, at.top, at.right - at.width() * x1, at.bottom); image(c, still ?: fly(f.roundToInt().coerceIn(0, FRAMES - 1)), at, 1f); c.restore() }
            if (x1 > 0) { c.save(); c.clipRect(at.right - at.width() * x1, at.top - 60, at.right, at.bottom + 60); glass(c, at, 1f, fill(d, (settled - .5f) / 1.5f), page, t, d); c.restore() }
            if (x0 > 0) glass(c, at, x0, fill(d, 9f), from, t, d)
            if (x1 > 0 && x1 < 1) { val lx = at.right - at.width() * x1; c.drawRect(lx - 1.5f, at.top + at.height() * .2f, lx + 1.5f, at.bottom - at.height() * .2f, ink(k.green, .7f * min(1f, 6 * x1 * (1 - x1)))) }
        }
        if (near > .99f) image(c, still("brake"), at, brake)
        val plug = if (page == CHARGE && d.charge != null && b != null) ease((settled + .35f) / .5f) else if (from == CHARGE && !opening) 1 - since / .25f else 0f
        if (plug > 0) { image(c, still("cable"), at, plug); if (page == CHARGE) pulses(c, at, plug, t, d) }
    }
    private fun image(c: Canvas, b: Bitmap?, at: RectF, a: Float) { if (b == null || a <= 0) return; pic.alpha = (255 * fade * a.coerceIn(0f, 1f)).roundToInt(); c.drawBitmap(b, null, at, pic) }

    /** % in the battery as drawn, while it fills up. */
    internal fun fill(d: CarFacts, x: Float) = (d.soc ?: 0.0).toFloat() * ease(x)

    /** The Kona as glass over its battery, filled to [pct] from the back. */
    private fun glass(c: Canvas, at: RectF, a: Float, pct: Float, page: Int, t: Float, d: CarFacts) {
        image(c, still("shadow"), at, a); image(c, still("pack0"), at, a)
        fun q(cell: Int, i: Int) = at.left + cells[cell][i * 2] * at.width() to at.top + cells[cell][i * 2 + 1] * at.height()
        if (pct > 0) { // everything behind a line across the pack
            val f = (pct / 100 * 15).coerceIn(0f, 15f); val row = f.toInt().coerceAtMost(14); val u = f - row
            fun lerp(a: Pair<Float, Float>, b: Pair<Float, Float>) = mix(a.first, b.first, u) to mix(a.second, b.second, u)
            val l = lerp(q(row * 6, 0), q(row * 6, 3)); val r = lerp(q(row * 6 + 5, 1), q(row * 6 + 5, 2)); val dx = r.first - l.first; val dy = r.second - l.second
            val bx = (q(0, 0).first - q(84, 3).first) * 2; val by = (q(0, 0).second - q(84, 3).second) * 2
            path.rewind(); path.moveTo(l.first - dx, l.second - dy); path.lineTo(r.first + dx, r.second + dy); path.lineTo(r.first + dx + bx, r.second + dy + by); path.lineTo(l.first - dx + bx, l.second - dy + by); path.close(); clip.set(path)
            c.save(); c.clipPath(clip); image(c, still("pack1"), at, a); c.restore()
        }
        fun mark(cell: Int, color: Int, alpha: Float) { path.rewind(); for (i in 0..3) q(cell, i).let { (x, y) -> if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }; path.close(); c.drawPath(path, ink(color, alpha * a)) }
        if (page == CHARGE && d.charge != null) { // power running into the filled part, faster when it's a lot
            val head = (t * (7 + abs(power) * .12f)) % (pct / 100 * 15 + 6)
            for (i in 0 until min(90, (pct * .9f).toInt())) { val back = head - (14 - i / 6 - (14 - (pct / 100 * 15).toInt())); if (back in 0f..5f) mark(i, k.lane or 0xFFFFFF, .5f * (1 - back / 5)) }
        }
        image(c, still("ghost"), at, a * .85f)
        // the filled cells again, faintly, so the charge reads through the glass
        if (pct > 0) { c.save(); c.clipPath(clip); image(c, still("pack1"), at, a * .38f); c.restore() }
        if (page == BATTERY && d.cells.isNotEmpty()) { // cells the car reports lower than the rest; 20 mV steps, so one step apart is the same
            val mean = d.cells.average(); val beat = .75f + .25f * sin(t * 3.2f)
            for (i in 0 until min(90, d.cells.size)) ((d.cells[i] - mean) * 1000).let { if (it < -15) mark(i, k.amber, if (it < -30) beat else .55f) }
        }
    }

    /** Light running up the cable into the car. */
    private fun pulses(c: Canvas, at: RectF, a: Float, t: Float, d: CarFacts) {
        val n = cable.size - 1; val step = 7f; val go = t * (3f + abs(power) * .05f)
        for (i in 0 until n * 9) {
            val x = i / 9f; val j = x.toInt(); val u = x - j; val px = mix(cable[j].first, cable[j + 1].first, u); val py = mix(cable[j].second, cable[j + 1].second, u)
            val beat = 1 - ((x + go) % step) / 3.2f; if (beat <= 0 || px < .02f) continue
            c.drawCircle(at.left + px * at.width(), at.top + py * at.height(), at.width() * .0052f, ink(if (d.charge?.dc == true) k.blue else k.green, a * beat * .6f * ((px - .02f) / .12f).coerceIn(0f, 1f)))
        }
    }

    /** Lane marks, and the power in use as a path ahead of the car: blue = being spent, running away; green = coming back, running in. */
    private fun lanes(c: Canvas, at: RectF, a: Float, right: Float = m, floor: Float = min(at.bottom, meter() - 26)) {
        // the camera the behind picture was rendered with: 21° down, 10 m from a point .72 m up, 26° wide
        fun pt(x: Float, y: Float): Pair<Float, Float> { val ry = 9.336f + y; val dep = ry * .9336f + 4.304f * .3584f; val up = ry * .3584f - 4.304f * .9336f
            return at.left + at.width() * (.5f + x / dep / .4617f) to at.top + at.height() * (.5f - up / dep / .4617f * 1.25f) }
        fun quad(x: Float, hw: Float, y0: Float, y1: Float, paint: Paint) { path.rewind(); val q = listOf(pt(x - hw, y0), pt(x - hw, y1), pt(x + hw, y1), pt(x + hw, y0)); q.forEachIndexed { i, (px, py) -> if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }; path.close(); c.drawPath(path, paint) }
        c.save(); c.clipRect(0f, 0f, right, floor)
        val edge = ink(if (k === day) 0xFFDFE1E3.toInt() else 0xFF1D1F22.toInt(), a); quad(0f, 1.78f, -4.5f, 14f, edge)
        for (x in listOf(-1.78f, 1.78f)) { var y = -4.5f - road % 6; while (y < 14) { quad(x, .055f, max(y, -4.5f), y + 3, ink(k.lane, a)); y += 6 } }
        val reach = (abs(power) / 100).coerceAtMost(1f).pow(.6f) * 10.5f
        if (abs(power) > 1) { val col = if (power > 0) k.blue else k.green
            quad(0f, .92f, 1.6f, 2.2f + reach, ink(col, .3f * a))
            var y = 1.6f + (flow % 1.5f + 1.5f) % 1.5f
            while (y < 2.2f + reach) { val end = ((2.2f + reach - y) / 1.2f).coerceIn(0f, 1f); path.rewind()
                listOf(-.7f to 0f, 0f to .55f, .7f to 0f, .7f to .28f, 0f to .83f, -.7f to .28f).forEachIndexed { i, (x, o) -> pt(x, y + if (power > 0) o else .83f - o).let { (px, py) -> if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) } }
                path.close(); c.drawPath(path, ink(col, .75f * a * end)); y += 1.5f } }
        c.restore()
        p.reset(); p.shader = LinearGradient(0f, floor - 60, 0f, floor, k.bg and 0xFFFFFF, k.bg, Shader.TileMode.CLAMP); c.drawRect(0f, floor - 60, right, floor + 1, p); p.reset()
        val top = at.top.coerceAtLeast(0f); val far = pt(0f, 13f).second; p.reset(); p.shader = LinearGradient(0f, max(far, top) - 4, 0f, max(far, top) + 120, k.bg, k.bg and 0xFFFFFF, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, right, max(far, top) + 120, p); p.reset(); p.isAntiAlias = true
    }

    // ---- pieces

    internal fun ink(color: Int, a: Float = 1f): Paint { p.color = color; p.alpha = (255 * a.coerceIn(0f, 1f) * fade).roundToInt(); return p }
    internal fun bar(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int, a: Float = 1f) { if (w > 0 && h > 0) c.drawRect(x, y, x + w, y + h, ink(color, a)) }

    /** Words with their baseline at [y], squeezed to fit [max]; returns their width. [align] −1 from x, 0 centred, 1 up to x. */
    internal fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = k.soft, align: Int = -1, bold: Boolean = false, max: Float = 9999f, face: Typeface = if (bold) medium else regular): Float {
        txt.typeface = face; txt.textSize = size; txt.letterSpacing = if (size > 60) -.035f else if (bold && size > 34) -.02f else 0f
        var w = txt.measureText(s); if (w > max) { txt.textSize = size * max / w; w = max }
        txt.color = color; txt.alpha = (255 * fade).roundToInt()
        c.drawText(s, when (align) { -1 -> x; 0 -> x - w / 2; else -> x - w }, y, txt); return w
    }
    internal fun figure(c: Canvas, v: String, of: String, x: Float, y: Float, size: Float, align: Int = -1, color: Int = k.ink, max: Float = 9999f) {
        val unit = if (v == "–") "" else of
        val u = (size * .4f).coerceAtLeast(22f)
        fun both() = run { txt.typeface = medium; txt.textSize = size; txt.letterSpacing = if (size > 60) -.035f else -.02f; val a = txt.measureText(v); txt.typeface = regular; txt.textSize = u; txt.letterSpacing = 0f; a to (if (unit.isEmpty()) 0f else txt.measureText(unit) + size * .12f) }
        val (a, b) = both(); val z = min(1f, max / (a + b)); val x0 = if (align > 0) x - (a + b) * z else x
        text(c, v, x0, y, size * z, color, bold = true); if (unit.isNotEmpty()) text(c, unit, x0 + (a + size * .12f) * z, y, u * z)
    }
    /** The page's heading, with a few words after it. */
    internal fun title(c: Canvas, a: String, b: String = "") { val x = 32 + text(c, a, 32f, 60f, 34f, k.ink, bold = true, max = free * .7f); text(c, b, x + 18, 60f, 25f, max = w - CORNER_W - 16 - x - 18) }
    /** The page's one big figure and what it says, under the heading. */
    private fun head(c: Canvas, v: String, unit: String, line: String, under: String? = null, color: Int = k.ink, max: Float = m - 64) {
        figure(c, v, unit, 32f, HEAD, 92f, color = color, max = min(max, free)); text(c, line, 32f, HEAD + 44, 29f, k.ink, bold = true, max = max); under?.let { text(c, it, 32f, HEAD + 78, 25f, max = max) }
    }
    /** How wide words beside Android Auto's buttons may run. */
    internal val free get() = min(m - 64, w - CORNER_W - 48)
    /** A raised surface figures stand on. */
    private fun card(c: Canvas, x: Float, y: Float, w: Float, h: Float) { box.set(x, y, x + w, y + h); c.drawRoundRect(box, 20f, 20f, ink(k.card)) }
    internal fun pill(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int, a: Float = 1f) { if (w > 0) { box.set(x, y, x + w.coerceAtLeast(h), y + h); c.drawRoundRect(box, h / 2, h / 2, ink(color, a)) } }

    /** [note] says what the figure means, where there is room for it; [part] 0..1 draws it as a level. */
    internal class Fact(val name: String, val v: String, val unit: String = "", val warn: Boolean = false, val note: String = "", val part: Double? = null)
    /** Top of the figures under the main part when they take [n] rows of three. */
    internal fun rows(n: Int) = h - 126 * n
    internal fun facts(c: Canvas, vararg f: Fact) {
        val cols = if (wide) (if (f.size > 3) 2 else 1) else 3; val x0 = if (wide) m + 8 else 24f; val gap = 14f; val cw = (w - 24 - x0 + gap) / cols - gap
        val y0 = if (wide) CORNER_H + 10 else rows((f.size + 2) / 3); val high = if (wide) (h - 20 - y0 + gap) / 3 else 126f; val pad = if (cols == 1) 26f else if (wide) 20f else 16f; val room = cw - 2 * pad
        f.forEachIndexed { i, a -> val left = x0 + i % cols * (cw + gap); val x = left + pad; val y = y0 + i / cols * high; card(c, left, y, cw, high - gap)
            val col = if (a.warn) k.amber else k.ink; val gauge = if (wide && a.part != null) 200f else 0f
            if (!wide) { figure(c, a.v, a.unit, x, y + 46, 42f, color = col, max = room); wrap(a.name, room).forEachIndexed { n, l -> text(c, l, x, y + 74 + n * 25, 22f, max = room) }; return@forEachIndexed }
            text(c, a.name, x, y + 38, if (cols == 1) 27f else 24f, max = room); val big = if (cols == 1) 70f else 52f
            figure(c, a.v, a.unit, x, y + if (a.note.isEmpty()) 112 else 103, big, color = col, max = room - gauge); text(c, a.note, x, y + 138, if (cols == 1) 24f else 21f, max = room)
            a.part?.let { val gx = left + cw - pad - 180; pill(c, gx, y + 74, 180f, 16f, k.line); pill(c, gx, y + 74, (180 * it.coerceIn(0.0, 1.0) * grow).toFloat(), 16f, if (a.warn) k.amber else k.green) } }
    }
    /** [s] in at most two lines of [max]. */
    internal fun wrap(s: String, max: Float): List<String> {
        txt.typeface = regular; txt.textSize = 22f; txt.letterSpacing = 0f; if (txt.measureText(s) <= max) return listOf(s)
        val cut = s.indices.lastOrNull { s[it] == ' ' && txt.measureText(s, 0, it) <= max } ?: return listOf(s)
        return listOf(s.take(cut), s.drop(cut + 1))
    }
    /** Where the power bar's top is on Drive. */
    private fun meter() = (if (wide) h else rows(1)) - 64
    private fun dots(c: Canvas, page: Int, pages: Int, since: Float) {
        fade = ((3.4f - since) / .6f).coerceIn(0f, 1f); if (fade > 0) for (i in 0 until pages) c.drawCircle(m / 2 + (i - (pages - 1) / 2f) * 18, h - 10, 4f, ink(if (i == page) k.ink else k.mid, if (i == page) 1f else .5f)); fade = 1f
    }

    private fun up(v: Double?) = v?.takeIf { !it.isNaN() }?.times(grow)
    internal fun whole(v: Double?) = up(v)?.roundToInt()?.toString() ?: "–"
    internal fun one(v: Double?) = up(v)?.let { f(it) } ?: "–"
    private fun signed(km: Double?) = up(km)?.let { Units.d(it).roundToInt() }?.let { if (it > 0) "+$it" else if (it < 0) "−${-it}" else "0" } ?: "–"
    private fun rupees(perKm: Double?) = up(perKm)?.let { f(if (Units.mi) it * Units.MI else it) } ?: "–"
    internal fun money(v: Double?) = up(v)?.let { "₹${it.roundToInt()}" } ?: "–"
    internal fun away(km: Double) = up(km)!!.let(Units::d).let { if (km < 100) f(it) else "${it.roundToInt()}" }
    private fun use(per100: Double?) = per100?.let { Fact("Average use", Units.ef(it), Units.eU) } ?: Fact("Average use", "–", Units.eU)
    internal fun time(m: Int?) = if (m == null) "–" to "" else if (m < 60) "$m" to "min" else "${m / 60}:%02d".format(Locale.US, m % 60) to "h"
    private fun caps(s: String) = s.replaceFirstChar(Char::uppercase)
    private fun clock(t: Long, f: String = "HH:mm") = SimpleDateFormat(f, Locale.US).format(java.util.Date(t))

    // ---- pages

    /** Kilometres gained by easing off, or below 60 what 80 instead of 100 would give. */
    internal fun slower(d: CarFacts): Pair<String, Double?> {
        val v = Units.spd(speed.toDouble()); val step = if (Units.mi) 40 to 60 else 80 to 100; fun at(v: Double) = d.rangeAt(if (Units.mi) v * Units.MI else v)
        val (n, a, b) = if (v >= step.first - 20) Triple("If you slow down by 10 ${Units.sU}", v - 10, v) else Triple("At ${step.first} instead of ${step.second} ${Units.sU}", step.first.toDouble(), step.second.toDouble())
        return n to at(a)?.let { it - at(b)!! }
    }

    /** The living scene ([Living]) fills the screen too. */
    private fun scene(c: Canvas, d: CarFacts, a: Float, foot: Float, dt: Float, restart: Boolean) {
        if (a < 1) c.saveLayerAlpha(0f, 0f, w, foot, (255 * a).roundToInt()); fade = 1f; living.draw(c, d, dt, restart); if (a < 1) c.restore()
    }
    /** A tap on the scene: the next view of it. */
    fun tap() = living.tap()

    /** The other looks of this page; they fill the screen, so a page change fades them as one. */
    private fun theme(c: Canvas, d: CarFacts, a: Float) {
        if (a < 1) c.saveLayerAlpha(0f, 0f, w, foot, (255 * a).roundToInt())
        themes.draw(c, w, h, look, Themes.Now(d.linked, power, Units.spd(speed.toDouble()).toFloat(), top, back, d.soc, d.range?.let { "${Units.d(it).roundToInt()} ${Units.dU}" }, d.trip?.let { Units.d(it.km) } ?: 0.0, dark, d.battC?.second), step, restart); if (a < 1) c.restore()
    }

    /**
     * The look the page has unless you pick another, laid out like a Tesla's driver display: one open dial with the speed over the car on its road,
     * the speed's arc up the left side and the power's down the right (blue out, green back in), the energy beside it and the car's figures opposite.
     */
    private fun standard(c: Canvas, d: CarFacts) {
        title(c, "Power and speed"); val on = d.linked; val home = power < -2; val low = if (wide) h - 14 else rows(1) - 10
        val r = min(if (wide) 340f else w / 2 - 28, (low - if (wide) 22f else 118f) / 2); val x = w / 2; val y = low - r
        // the car on its road, fading out at the dial's edge and under the speed
        c.save(); path.rewind(); path.addCircle(x, y, r - 30, Path.Direction.CW); c.clipPath(path)
        val cw = r * 1.24f; val floor = y + r * .7f; val at = RectF(x - cw / 2, floor - cw * .69f, x + cw / 2, floor + cw * .11f); lanes(c, at, 1f, x + r, floor); image(c, still("behind"), at, 1f); image(c, still("brake"), at, brake); c.restore()

        val v = Units.spd(speed.toDouble()).toFloat(); val most = if (Units.mi) 100 else 160
        side(c, x, y, r, 140f, 118f, 0, most, v, k.ink, on, if (Units.mi) listOf(0, 50, 100) else listOf(0, 40, 80, 120, 160)); side(c, x, y, r, 40f, -118f, -60, 100, power, if (home) k.green else k.blue, on, listOf(-60, 0, 50, 100))
        text(c, if (on) "${v.roundToInt()}" else "–", x, y - r * .34f, r * .45f, k.ink, 0, bold = true); text(c, Units.sU, x, y - r * .23f, 26f, align = 0)
        text(c, if (on) "${abs(power).roundToInt()} kW" + if (home) " back in" else "" else "– kW", x, y + r * .93f - if (d.regenLevel == null) 0 else 22, 32f, if (!on) k.soft else if (home) k.green else k.blue, 0, bold = true)
        d.regenLevel?.let { text(c, "Regen level $it", x, y + r * .93f + 8, 24f, align = 0) }

        val use = d.trip?.per100?.let { Units.ef(it) } ?: "–"; val peak = if (on) "${(if (home) back else top).roundToInt()}" else "–"
        if (!wide) return facts(c, Fact("Battery", whole(d.soc), "%", (d.soc ?: 99.0) <= 20), Fact("Range", whole(d.range?.let(Units::d)), Units.dU), Fact("Average use", use, Units.eU))
        val side = x - r - 32 - 26; val right = w - 32 - side; val top = CORNER_H + 46
        figure(c, use, Units.eU, 32f, top + 14, 62f, max = side); text(c, if (d.trip?.done == true) "Average on your last trip" else "Average on this trip", 32f, top + 50, 25f, max = side)
        text(c, "Green: less than you usually use", 32f, top + 80, 22f, max = side)
        bars(c, d, 32f, top + 104, side, h - top - 164, short = true)
        figure(c, whole(d.soc), "%", right, top + 14, 62f, color = if ((d.soc ?: 99.0) <= 20) k.amber else k.ink); pill(c, right, top + 34, side, 14f, k.line); pill(c, right, top + 34, side * ((d.soc ?: 0.0) / 100 * grow).toFloat(), 14f, if ((d.soc ?: 99.0) <= 20) k.amber else k.green)
        val list = listOf(Triple("Range", whole(d.range?.let(Units::d)), Units.dU), d.there?.let { Triple(it.name, whole(it.pct), "%") } ?: Triple(if (d.trip?.done == true) "Last trip" else "This trip", d.trip?.let { away(it.km) } ?: "–", Units.dU), Triple(if (home) "Back this slowdown" else "Peak of this pull", peak, if (home) "Wh" else "kW"))
        val y0 = top + 66; val high = (h - 24 - y0) / 3
        list.forEachIndexed { i, (n, a, u) -> val ly = y0 + i * high; if (i > 0) bar(c, right, ly, side, 1.5f, k.line); text(c, n, right, ly + 42, 25f, max = side); figure(c, a, u, right, ly + 98, 50f, max = side) }
    }
    /** One side of the dial: an arc from [from], [turn] degrees long, filled from zero to [v], a soft light behind the filled stretch and figures inside. */
    private fun side(c: Canvas, x: Float, y: Float, r: Float, from: Float, turn: Float, lo: Int, hi: Int, v: Float, color: Int, on: Boolean, named: List<Int>) {
        fun at(q: Float) = from + turn * ((q - lo) / (hi - lo)).coerceIn(0f, 1f)
        fun px(r: Float, a: Float) = x + r * cos(Math.toRadians(a.toDouble())).toFloat()
        fun py(r: Float, a: Float) = y + r * sin(Math.toRadians(a.toDouble())).toFloat()
        val wide = 18f; val mid = r - wide / 2; ring(c, x, y, mid, min(from, from + turn), abs(turn), wide, k.line)
        val zero = at(0f); val a = mix(zero, at(v), grow)
        if (on) { val glow = r * .22f; val edge = r - wide; val soft = color and 0xFFFFFF; p.shader = RadialGradient(x, y, edge, intArrayOf(soft, soft, color), floatArrayOf(0f, 1 - glow / edge, 1f), Shader.TileMode.CLAMP)
            ring(c, x, y, edge - glow / 2, min(zero, a), abs(a - zero), glow, color, .22f); p.shader = null; ring(c, x, y, mid, min(zero, a), abs(a - zero), wide, color); stroke(c, 6f, color, 1f, px(r - 52, a), py(r - 52, a), px(r, a), py(r, a)) }
        for (q in named) { val g = at(q.toFloat()); val f = fade; if (on) fade *= ((abs(g - a) - 5) / 5).coerceIn(0f, 1f); text(c, "${abs(q)}", px(r - 46, g), py(r - 46, g) + 9, 24f, if (q < 0) k.green else k.soft, 0); fade = f }
        if (lo < 0) stroke(c, 4f, k.ink, 1f, px(r - wide - 4, zero), py(r - wide - 4, zero), px(r + 2, zero), py(r + 2, zero))
    }

    /** Two round instruments, dark on a pale ground by day: power on the left (green side = going back in), speed on the right, the battery between them. */
    private fun cockpit(c: Canvas, d: CarFacts) {
        text(c, "Power and speed", 32f, 60f, 34f, k.ink, bold = true); val home = power < -2; val red = 0xFFE8112D.toInt(); val r = if (wide) min(252f, (w - 460) / 4) else min((w - 90) / 4, 200f); val y = if (wide) h - 34 - r else CORNER_H + 24 + r
        val left = 34 + r; val right = w - 34 - r; val on = d.linked; fun say(s: String, x: Float, y: Float, size: Float, color: Int = k.soft) = text(c, s, x, y, size, color, 0, face = dial)
        val ground = k; k = night // the faces are dark at any hour
        instrument(c, left, y, r, -60, 100, 20, 4, power, if (home) k.green else red, if (home) "Going back in" else "Power used", "kW", on)
        val mph = Units.mi; instrument(c, right, y, r, 0, if (mph) 100 else 160, 20, 4, Units.spd(speed.toDouble()).toFloat(), red, "Speed", Units.sU, on)

        // the battery: fifty marks, 2 % each; the arrows show which way energy is going
        val soc = d.soc; val br = if (wide) min(112f, (right - left - 2 * r) / 2 - 62) else min(100f, (h - y - r) / 2 - 24); val bx = w / 2; val by = if (wide) h - 86 - br else y + r + 30 + br; val u = br / 112
        c.drawCircle(bx, by, br + 6, ink(0xFF08090B.toInt())); ring(c, bx, by, br + 7, 135f, 270f, 2f, k.line)
        val low = (soc ?: 99.0) <= 20; for (q in 0 until 50) ring(c, bx, by, br - 14 * u, 135 + q * 5.4f + .9f, 3.6f, 16 * u, if (q * 2 < (soc ?: 0.0) * grow) (if (low) k.amber else k.ink) else k.line)
        val n = whole(soc); val nw = say(n, bx - if (soc == null) 0f else 11 * u, by + 14 * u, 58 * u, k.ink); if (soc != null) text(c, "%", bx - 11 * u + nw / 2 + 5, by + 14 * u, 25 * u, face = dial)
        d.range?.let { say("${whole(Units.d(it))} ${Units.dU}", bx, by + 50 * u, 25 * u) }; say("Battery", bx, by + br - 8 * u, 22 * u, k.ink); k = ground
        val sx = if (wide) (left + r + bx - br) / 2 else bx; for (i in 0 until 3) { val a = if (abs(power) < 4) .16f else .25f + .75f * cos((flow * .6f - i / 3f) * 6.2832f).coerceAtLeast(0f).pow(2); val s = if (home) -7f else 7f; val o = (1 - i) * 17f
            if (wide) stroke(c, 5f, if (home) k.green else red, a, sx + o + s / 2, by - 13, sx + o - s / 2, by, sx + o + s / 2, by + 13) }

        val v = if (home) back else top; val name = if (home) "This slowdown" else "Peak of this pull"; val unit = if (home) "Wh back in the battery" else "kW"
        if (wide) { val my = by - br - 270 * u; say(name, bx, my, 27 * u); say(if (on) "${v.roundToInt()}" else "–", bx, my + 100 * u, 92 * u, k.ink); say(unit, bx, my + 144 * u, 27 * u) }
        else { say(name, left - 34, by - 34, 24f); say(if (on) "${v.roundToInt()}" else "–", left - 34, by + 32, 62f, k.ink); text(c, if (home) "Wh back" else "kW", left - 34, by + 66, 24f, align = 0, face = dial) }
    }
    internal fun ring(c: Canvas, x: Float, y: Float, r: Float, from: Float, sweep: Float, wide: Float, color: Int, a: Float = 1f) { box.set(x - r, y - r, x + r, y + r); ink(color, a).style = Paint.Style.STROKE; p.strokeWidth = wide; c.drawArc(box, from, sweep, false, p); p.style = Paint.Style.FILL }
    private fun stroke(c: Canvas, wide: Float, color: Int, a: Float, vararg q: Float) { path.rewind(); path.moveTo(q[0], q[1]); for (i in 2 until q.size step 2) path.lineTo(q[i], q[i + 1]); ink(color, a).style = Paint.Style.STROKE; p.strokeWidth = wide; c.drawPath(path, p); p.style = Paint.Style.FILL }

    /** One round dial from [lo] to [hi], a figure every [step] and a mark every [fine]; the stretch from zero to [v] glows. */
    private fun instrument(c: Canvas, x: Float, y: Float, r: Float, lo: Int, hi: Int, step: Int, fine: Int, v: Float, color: Int, name: String, unit: String, on: Boolean) {
        val z = r / 252
        fun at(q: Float) = 135 + 270 * ((q - lo) / (hi - lo)).coerceIn(0f, 1f)
        fun px(r: Float, a: Float) = x + r * cos(Math.toRadians(a.toDouble())).toFloat()
        fun py(r: Float, a: Float) = y + r * sin(Math.toRadians(a.toDouble())).toFloat()
        c.drawCircle(x, y, r + 14 * z, ink(0xFF24272B.toInt())); c.drawCircle(x, y, r + 11 * z, ink(0xFF08090B.toInt()))
        val zero = at(max(lo, 0).toFloat()); val a = mix(zero, at(v), grow); val sweep = a - zero
        if (on && abs(sweep) > .5f) { val part = abs(sweep) / 360; val clear = color and 0xFFFFFF
            p.reset(); p.isAntiAlias = true; p.shader = SweepGradient(x, y, if (sweep > 0) intArrayOf(clear, color) else intArrayOf(color, clear), floatArrayOf(0f, part)).apply { setLocalMatrix(android.graphics.Matrix().apply { setRotate(min(zero, a), x, y) }) }
            p.alpha = (176 * fade).roundToInt(); p.style = Paint.Style.STROKE; p.strokeWidth = r * .38f; val m = r * .81f; box.set(x - m, y - m, x + m, y + m); c.drawArc(box, min(zero, a), abs(sweep), false, p); p.reset(); p.isAntiAlias = true }
        for (q in lo..hi step fine) { val big = q % step == 0; val g = at(q.toFloat()); val col = if (q < 0) k.green else k.ink; val r0 = r - (if (big) 30 else 15) * z
            stroke(c, (if (big) 4 else 2) * z, col, if (big) 1f else .55f, px(r0, g), py(r0, g), px(r - 2, g), py(r - 2, g)); if (big) text(c, "${abs(q)}", px(r - 58 * z, g), py(r - 58 * z, g) + 9 * z, 25 * z, col, 0, face = dial) }
        if (on) stroke(c, 6 * z, color, 1f, px(r * .56f, a), py(r * .56f, a), px(r - 4 * z, a), py(r - 4 * z, a)); c.drawCircle(x, y, r * .56f, ink(0xFF0C0E10.toInt())); ring(c, x, y, r * .56f, 0f, 360f, 2f, k.line)
        text(c, if (on) "${abs(v).roundToInt()}" else "–", x, y + 36 * z, 104 * z, k.ink, 0, face = dial); text(c, unit, x, y + 78 * z, 25 * z, align = 0, face = dial); text(c, name, x, y + r - 14 * z, 25 * z, k.ink, 0, face = dial)
    }

    /** Drive as it was before the living scene: range against usual, the power bar and the car on its road. */
    private fun drive(c: Canvas, d: CarFacts) {
        title(c, "Drive"); val v = d.vsKm; val near = v != null && !d.done && abs(Units.d(v)) < 1.5
        head(c, if (near) "Same range" else v?.let { if (d.done) f(Units.d(abs(up(it)!!))) else whole(Units.d(abs(it))) } ?: "–", if (near) "" else Units.dU,
            if (v == null) "Learning your usual range" else if (near) "as with your usual driving" else if (d.done) (if (v >= 0) "of range saved on your last drive" else "of range lost on your last drive") else if (v > 0) "more range than you usually get" else "less range than you usually get",
            if (v == null) "Shows after a few drives" else if (near) null else d.why?.takeIf { it != "This trip" }?.let { if (it.startsWith("At ")) "Because it's ${it.drop(3)}" else "Because of ${it.replaceFirstChar(Char::lowercase)}" } ?: "Because of how you're driving")
        meter(c, meter())
        val (n, gain) = slower(d)
        facts(c, d.there?.let { Fact(it.name, whole(it.pct), "%", it.low, it.note) } ?: Fact(if (d.toHome) "Battery when you get home" else "Battery if you turn back", whole(d.backSoc), "%", (d.backSoc ?: 99.0) < 20, if (d.backSoc == null) "Shows while you drive" else if (d.toHome) "If you head home from here" else "Once you're back where you set off"),
            Fact(if (wide) n else "range $n".replace("range If", "if").replace("range At", "at"), signed(gain), Units.dU, note = "Extra range on this charge"),
            Fact(if (wide) "Range the climate uses" else "climate uses each hour", d.climateKm?.let { whole(Units.d(it)) } ?: "–", Units.dU, note = if (d.climateKm == null) "Shows after you stop for a while" else "Each hour, with the electronics"))
    }

    /** Power now as a thick bar: left of the mark braking fills the battery, right of it driving empties it. */
    private fun meter(c: Canvas, y: Float) {
        val full = m - 64; val zero = 32 + full * .375f; val back = power <= -1; val high = 36f // 60 kW in, 100 out
        bar(c, 32f, y, full, high, k.line)
        val x = min(abs(power) / 160 * full, if (back) zero - 32 else 32 + full - zero); if (abs(power) >= 1) bar(c, if (back) zero - x else zero, y, x, high, if (back) k.green else k.blue)
        bar(c, zero - 2, y - 8, 4f, high + 16, k.ink)
        // the figure stands at the end the bar runs to, clear of the car's shadow
        val now = " ${abs(power).roundToInt()} kW"; val out = power >= 1
        text(c, if (back) "Regen$now" else "Regen", 32f, y - 16, if (back) 34f else 25f, if (back) k.green else k.soft, bold = back)
        text(c, if (out) "Power$now" else "Power", 32 + full, y - 16, if (out) 34f else 25f, if (out) k.blue else k.soft, 1, out)
    }

    /** One bar cut into parts, each with its name and share under it. */
    private fun split(c: Canvas, y: Float, parts: List<Triple<String, Double, Int>>, of: Double, names: List<String> = parts.map { "${whole(it.second)} %" }) {
        val full = m - 64; box.set(32f, y, 32 + full, y + 34); clip.rewind(); clip.addRoundRect(box, 10f, 10f, Path.Direction.CW); c.save(); c.clipPath(clip); bar(c, 32f, y, full, 34f, k.line)
        var x = 32f; parts.forEach { (_, v, col) -> val wd = (full * v / of).toFloat(); bar(c, x, y, (wd - 3) * grow, 34f, col); x += wd }; c.restore()
        // the names keep even places, so a small share can still be read
        parts.forEachIndexed { i, (n, _, col) -> val st = full / parts.size; val lx = 32 + st * i; pill(c, lx, y + 52, 14f, 14f, col); text(c, names[i], lx + 22, y + 69, 30f, k.ink, bold = true, max = st - 30); text(c, n, lx, y + 99, 24f, max = st - 12) }
    }

    /** What this drive uses and why: against your usual, where the energy goes, and what moves the range. */
    private fun trip(c: Canvas, d: CarFacts) {
        val t = d.trip; val (tm, tu) = time(t?.minutes?.roundToInt())
        title(c, if (t?.done == true) "Last trip" else "This trip", t?.let { "${away(it.km)} ${Units.dU}   $tm $tu" + it.pct?.let { p -> "   ${p.roundToInt()} % used" }.orEmpty() + "   ₹${it.cost.roundToInt()}" }.orEmpty())
        val l = t?.less; val same = l != null && abs(l) < 1
        head(c, if (same) "Same" else whole(l?.let(::abs)), if (same) "" else "%", if (t == null) "Starts with your next drive" else if (same) "energy as on your usual drives" else if (l == null) "Compares after the first ${Units.dU}" else if (l > 0) "less energy than you usually use" else "more energy than you usually use",
            if (l == null) null else t.why?.let { "Mostly because of $it" } ?: "No single reason stands out", if (l != null && l < -5) k.amber else k.ink)
        val tint = listOf(k.blue, k.green, k.amber, k.mid, k.line)
        text(c, "Where the energy went (estimate)", 32f, 278f, 25f)
        if (t == null || t.uses.isEmpty()) { pill(c, 32f, 292f, m - 64, 34f, k.line); text(c, "Fills in after the first ${Units.dU}", 32f, 361f, 25f) }
        else split(c, 292f, t.uses.mapIndexed { i, (n, pct) -> Triple(n, pct, tint[i.coerceAtMost(4)]) }, 100.0)
        if (wide) bars(c, d, 32f, 424f, m - 64, h - 424 - 40)

        val list = d.moves.ifEmpty { MOVES.map { it to null } }; val top = if (wide) CORNER_H + 10 else 412f; val left = if (wide) m + 8 else 24f; card(c, left, top, w - 24 - left, h - 20 - top)
        val x0 = left + 24; val right = w - 48; val y0 = top + if (wide) 58 else 46; val rh = (h - 28 - y0) / list.size
        text(c, "What changes your range now, ${Units.dU} (estimate)", x0, top + if (wide) 40 else 32, 24f, max = right - x0)
        val mid = mix(x0, right, .66f); val half = (right - x0) * .19f; val most = max(10.0, list.maxOf { abs(it.second?.takeIf { v -> !v.isNaN() } ?: 0.0) })
        list.forEachIndexed { i, (n, v) -> val y = y0 + i * rh + rh / 2; if (i > 0) bar(c, x0, y - rh / 2, right - x0, 1.5f, k.line); text(c, n, x0, y + 10, 27f, k.ink, max = (right - x0) * .44f)
            val on = ((v?.takeIf { !it.isNaN() } ?: 0.0) / most * half).toFloat() * out(grow * 1.8f - i * .15f); bar(c, if (on > 0) mid else mid + on, y - 9, abs(on), 18f, if (on > 0) k.green else k.amber); bar(c, mid - 1, y - 15, 2f, 30f, k.soft)
            text(c, signed(v), right, y + 13, 36f, k.ink, 1, true) }
    }

    /** Where the battery went since the last charge, drive by drive. */
    private fun since(c: Canvas, d: CarFacts) {
        val s = d.since; val now = System.currentTimeMillis()
        fun day(t: Long) = if (now - t < 86_400_000 && clock(now, "d") == clock(t, "d")) "Today" else clock(t, if (now - t < 6 * 86_400_000L) "EEE" else "d MMM")
        title(c, "Since last charge", s?.let { "${day(it.at)}, to ${it.to.roundToInt()} %" }.orEmpty())
        val n = d.days?.roundToInt()
        head(c, if ((n ?: 0) > 30) "30+" else whole(d.days), if (n == 1) "day" else "days", if (d.days == null) (if (s == null) "Shows after your next charge" else "Learning how far you drive a day") else "until you need to charge", if (d.days == null) null else "At your ${s?.perDay?.let { "${Units.d(it).roundToInt()} ${Units.dU}" } ?: "distance"} a day, down to 20 %")
        text(c, "Where your battery went", 32f, 278f, 25f); val soc = d.soc
        if (s == null || soc == null) { pill(c, 32f, 292f, m - 64, 34f, k.line) } else { val parked = (s.parked ?: 0.0).coerceAtMost(s.used)
            split(c, 292f, listOf(Triple("Left now", soc, k.green), Triple("Used driving", s.used - parked, k.blue), Triple("Lost while parked", parked, k.amber)), 100.0) }
        val end = if (wide) h - 20 else rows(1) - 4; val most = if (wide) 4 else 2; val all = s?.list.orEmpty(); val top = 430f; val rh = (end - top) / most
        // the newest drives, the older ones together in the last row
        val rows = (if (all.size > most) all.take(most - 1).map { "${day(it.start)} ${clock(it.start)}" to it } + all.drop(most - 1).let { o -> "${o.size} earlier" to CarFacts.Drive(0, o.sumOf { it.km }, o.sumOf { it.pct }, o.sumOf { it.cost }) } else all.map { "${day(it.start)} ${clock(it.start)}" to it })
        if (s != null && rows.isEmpty()) text(c, "No drives since", 32f, top + rh / 2 + 9, 27f)
        val big = max(5.0, rows.maxOfOrNull { it.second.pct.takeIf { p -> !p.isNaN() } ?: 0.0 } ?: 0.0); val right = m - 32
        rows.forEachIndexed { i, (name, r) -> val y = top + i * rh + rh / 2; bar(c, 32f, y - rh / 2, m - 64, 1.5f, k.line); text(c, name, 32f, y + 9, 27f, k.ink, max = 170f); text(c, "${away(r.km)} ${Units.dU}", 330f, y + 9, 27f, align = 1)
            pill(c, 360f, y - 9, ((right - 210 - 360) * r.pct / big).toFloat().let { if (it.isNaN()) 0f else it } * out(grow * 1.6f - i * .12f), 18f, k.blue); text(c, "${whole(r.pct)} %", right - 110, y + 10, 30f, k.ink, 1, true); text(c, "₹${r.cost.roundToInt()}", right, y + 9, 27f, align = 1) }
        val l = s?.less; val less = Fact("Against your usual", l?.let { "${whole(abs(it))} %" } ?: "–", if (l == null) "" else if (l >= 0) "less" else "more", (l ?: 0.0) < -5); val cost = Fact("Cost so far", money(s?.cost))
        if (wide) facts(c, Fact("Distance", s?.let { away(it.km) } ?: "–", Units.dU), use(s?.per100), less, Fact("Drives", s?.drives?.toString() ?: "–"), cost, Fact("Cost, home charging", d.homeCost?.let { "₹${rupees(it)}" } ?: "–", "a ${Units.dU}"))
        else facts(c, use(s?.per100), less, cost)
    }

    /** Each stretch of road against your usual: up = took less, down = took more. */
    private fun bars(c: Canvas, d: CarFacts, x: Float, y: Float, w: Float, h: Float, short: Boolean = false) {
        val mid = y + h * .52f; val st = w / BARS; val u = d.usual; val each = CarFacts.window / BARS
        d.bars.takeLast(BARS).forEachIndexed { i, v -> val off = 1 - (v ?: return@forEachIndexed) / (u ?: return@forEachIndexed); val on = out(grow * 2.2f - i * .04f)
            val b = (off * h * .5).toFloat().coerceIn(-h * .36f, h * .5f) * on; bar(c, x + i * st, if (b > 0) mid - 3 - b else mid + 3, st - 5, abs(b), if (b > 0) k.green else k.mid) }
        bar(c, x, mid - 1, w - 5, 2f, k.ink, .6f)
        if (u == null || d.bars.all { it == null }) text(c, "Shows as you drive", x + w / 2, mid - 24, 25f, align = 0)
        else if (!short) text(c, "Green: less energy than usual", x + w / 2, y + h + 12, 22f, align = 0)
        text(c, "${Units.d(each * BARS).roundToInt()} ${Units.dU} ago", x, y + h + 12, 22f); text(c, "now", x + w - 5, y + h + 12, 22f, align = 1)
    }
    /** What the battery still holds against new, as big as it gets; the rest is what could wear it down. */
    private fun battery(c: Canvas, d: CarFacts) {
        title(c, "Battery health")
        val mean = d.cells.average(); val low = d.cells.indices.filter { (d.cells[it] - mean) * 1000 < -30 }; val mv = d.log.sagMv; val bad = low.isNotEmpty() || (mv ?: 0.0) > 60
        val state = if (d.cells.isEmpty()) (if (mv != null && mv > 60) "One cell drops under load" else d.gapMv?.let { "Cells are ${it.roundToInt()} mV apart" } ?: "Cells not read yet") else if (!bad) "All ${d.cells.size} cells pulling together" else if (low.size == 1) "Cell ${low[0] + 1} is falling behind" else if (low.isEmpty()) "One cell drops under load" else "${low.size} cells falling behind"
        val cap = d.log.capacity; val part = cap?.let { it / CAPACITY_KWH } ?: d.soh?.let { it / 100 }
        if (cap != null) head(c, one(cap), "kWh", "is what it still holds, of ${f(CAPACITY_KWH)} when new") else head(c, whole(d.soh), "%", if (d.soh == null) "Not read yet" else "healthy, as the car reports it")
        val col = if ((part ?: 1.0) < .8) k.amber else k.green; pill(c, 32f, HEAD + 62, m - 64, 28f, k.line); part?.let { pill(c, 32f, HEAD + 62, ((m - 64) * it.coerceAtMost(1.0) * grow).toFloat(), 28f, col) }
        pill(c, 32f, HEAD + 108, 16f, 16f, if (d.gapMv == null) k.mid else if (bad) k.amber else k.green); text(c, state, 58f, HEAD + 126, 27f, k.ink, bold = true); part?.let { text(c, "${(it * 100).roundToInt()} % of new", m - 32, HEAD + 126, 25f, align = 1) }
        facts(c, Fact("Cell gap on hard pulls", whole(mv), "mV", (mv ?: 0.0) > 60, if (mv == null) "Shows after a hard pull" else if (mv > 60) "The weakest cell is dropping" else "Healthy, under 60", mv?.let { it / 120 }),
            Fact("Fastest charge right now", whole(d.fastKw), "kW", note = "Of ${CarFacts.DC_KW.roundToInt()} at best, if you plugged in", part = d.fastKw?.let { it / CarFacts.DC_KW }),
            Fact("Lost while parked", one(d.log.parkedPct), "% a day", (d.log.parkedPct ?: 0.0) >= 1, if (d.log.parkedPct == null) "Shows after three days parked" else "Your average between drives", d.log.parkedPct?.let { it / 2 }))
    }

    /** Each wheel in words. One that hasn't sent a reading waits, and nothing is worked out from the four until it has. */
    private fun tyres(c: Canvas, t: Float, d: CarFacts) {
        title(c, "Tyres")
        val s = spot(TYRES)!!; val half = s.w * .165f; val full = fade; fade *= ((grow - .95f) / .05f).coerceIn(0f, 1f) // once the camera is overhead
        val beat = .5f + .5f * sin(t * 4)
        for (i in 0 until 4) { val left = i % 2 == 0; val y = s.y + s.w * (if (i < 2) -.185f else .2f); val x = if (left) m / 2 - half - 26 else m / 2 + half + 26; val a = if (left) 1 else -1; val room = m / 2 - half - 26 - 30
            val any = d.tyres?.getOrNull(i); val w = any?.takeIf { !d.settling && !it.waiting }; val bad = w != null && (w.low || w.leaking); val days = w?.days?.takeIf { !w.low }; val col = if (bad) k.amber else k.ink
            val on = if (w == null) 1f else out(grow * 2 - i * .2f); bar(c, if (left) m / 2 - half - 10 else m / 2 + half + 4, y - 44 * on, 6f, 88 * on, if (w == null) k.mid else if (bad) k.amber else k.green, if (bad) .4f + .6f * beat else if (w == null && any != null) .3f + .5f * beat else 1f)
            if (w == null) { text(c, if (any == null) "Not read" else if (d.settling) "Settling" else "Waiting", x, y + 2, 32f, k.soft, a, true, room); any?.psi?.takeIf { !it.isNaN() && !d.settling }?.let { text(c, "${Units.pf(it)} last time", x, y + 36, 24f, align = a, max = room) } }
            else { figure(c, Units.pf(w.psi), Units.pU, x, y + 4, 56f, a, col, room); text(c, if (w.low) "Pump up" else if (days != null) "Slow leak" else "Good", x, y + 40, 27f, if (bad) k.amber else k.soft, a, bad, room); days?.let { text(c, "${it.roundToInt()} days to ${Units.pf(Insights.LOW_PSI)}", x, y + 72, 24f, align = a, max = room) } } }
        fade = full; val soft = d.softKm?.coerceAtMost(0.0); val all = d.tyres?.takeIf { !d.settling && it.none { t -> t.waiting } }; val wait = d.tyres?.count { it.waiting } ?: 0
        val why = if (d.tyres == null) "Shows once the car sends them" else if (d.settling) "Settles 2 min after you start" else if (wait > 0) "Waiting for $wait ${if (wait == 1) "tyre" else "tyres"}" else null
        val gap = all?.let { l -> l.maxOf { it.psi } - l.minOf { it.psi } }; val leak = all?.withIndex()?.filter { it.value.week != null }?.maxByOrNull { it.value.week!! }
        facts(c, Fact("Range lost to soft tyres", if (soft == null) "–" else if (soft > -.5) "None" else whole(-Units.d(soft)), if (soft != null && soft > -.5) "" else Units.dU, (soft ?: 0.0) <= -3, why ?: if (soft == null) "Learning your best pressure" else if (soft > -.5) "Your pressures are good" else "Pump them up to win it back"),
            Fact("Gap between tyres", gap?.let { f(Units.p(it)) } ?: "–", Units.pU, (gap ?: 0.0) >= 3, why ?: "${WHEELS[all!!.indices.minBy { all[it].psi }]} is the softest"),
            Fact("Losing air", if (leak == null) "–" else if (leak.value.leaking) f(Units.p(leak.value.week!!)) else "None", if (leak?.value?.leaking == true) "${Units.pU} a week" else "", leak?.value?.leaking == true, why ?: if (leak == null) "Needs a week of drives" else if (leak.value.leaking) "${WHEELS[leak.index]}, against the others" else "No slow leak seen"))
    }

    /** The screen itself fills with the battery: waves at its level, light rising faster the harder it charges, and rings leaving the car. */
    private fun flood(c: Canvas, t: Float, d: CarFacts, a: Float) {
        val soc = (d.soc ?: return).toFloat() / 100; val col = if (d.charge?.dc == true) k.blue else k.green; val kw = abs(power); val push = (kw / 50).coerceAtMost(1f).pow(.5f); fade = a; val top = mix(foot, foot * (1 - soc), ease(a)); val clear = col and 0xFFFFFF
        fun tone(x: Float) = ((255 * x * a).toInt() shl 24) or clear
        for (i in 0..1) { path.rewind(); path.moveTo(0f, foot); var x = 0f; while (x <= w + 20) { path.lineTo(x, top + sin(x * (.0065f + i * .002f) + t * (.7f + push * 1.3f) * (1 - 2 * i) + i) * (5 + 13 * push) + i * 12); x += 20 }; path.lineTo(w + 20, foot); path.close()
            p.reset(); p.isAntiAlias = true; p.shader = LinearGradient(0f, top - 20, 0f, foot, tone(if (i == 0) .34f else .22f), tone(.05f), Shader.TileMode.CLAMP); c.drawPath(path, p) }; p.reset(); p.isAntiAlias = true
        if (d.charge == null || kw < .5f) return
        for (i in 0 until 26 + (54 * push).toInt()) { val r = { q: Float -> (i * q) - kotlin.math.floor(i * q) }; val u = r(.618f) + t * (.05f + .22f * push) * (.6f + .8f * r(.37f)); val z = u - kotlin.math.floor(u); val y = mix(foot, top, z); c.drawCircle(r(.754f) * w + 14 * sin(t * .8f + i), y, 2.2f + 3.6f * r(.29f), ink(col, .55f * sin(z * 3.1416f))) }
        val y = h * .78f; for (i in 0..3) { val u = (t * (.16f + .3f * push) + i / 4f).let { it - kotlin.math.floor(it) }; box.set(w / 2 - 260 - 620 * u, y - (260 + 620 * u) * .27f, w / 2 + 260 + 620 * u, y + (260 + 620 * u) * .27f); ink(col, .5f * (1 - u).pow(1.6f)).style = Paint.Style.STROKE; p.strokeWidth = 5f; c.drawOval(box, p); p.style = Paint.Style.FILL }
    }

    /** Charging on the whole screen: how full, how long, how fast and what it costs, round the car. */
    private fun show(c: Canvas, d: CarFacts) {
        val ch = d.charge; val col = if (ch?.dc == true) k.blue else k.green; title(c, if (ch?.dc == true) "Fast charging" else "Charging"); val stop = ch?.stop ?: 80; val goal = if ((d.soc ?: 0.0) < stop) "$stop %" else "Full"
        figure(c, whole(d.soc), "%", 32f, 206f, 160f, max = 460f); text(c, ch?.perHour?.let { "+${whole(Units.d(it))} ${Units.dU} each hour" } ?: "Not charging", 32f, 260f, 32f, if (ch == null) k.soft else k.ink, bold = true, max = 400f)
        ch?.days?.let { text(c, "${one(it)} days of your driving added", 32f, 300f, 25f, max = 380f) }; ch?.vsKw?.let { text(c, if (abs(it) < .5) "As fast as usual here" else "${f(abs(it))} kW ${if (it > 0) "faster" else "slower"} than usual here", 32f, 334f, 25f, max = 380f) }
        val side = 330f; val x = w - 32 - side; val (n, u) = time(ch?.mins)
        listOf(Fact("$goal in", n, u, note = ch?.ready?.let { "At $it" } ?: ""), Fact("Power now", if (ch == null) "–" else one(abs(power).toDouble()), "kW", note = ch?.limit ?: ""), Fact("Cost so far", money(ch?.cost), note = "Set the real cost in the app after"))
            .forEachIndexed { i, q -> val y = 186f + i * 172; if (i > 0) bar(c, x, y - 14, side, 1.5f, k.mid, .6f); text(c, q.name, x, y + 26, 25f, k.ink, max = side); figure(c, q.v, q.unit, x, y + 90, 64f, max = side); text(c, q.note, x, y + 122, 22f, max = side) }
    }

    private fun charge(c: Canvas, d: CarFacts) {
        if (wide && !plain) return show(c, d)
        title(c, if (d.charge?.dc == true) "Fast charging" else "Charging"); val ch = d.charge; val col = if (ch?.dc == true) k.blue else k.green; val stop = ch?.stop ?: 80
        head(c, one(ch?.days), "days", if (ch == null) "Not charging" else "of your driving added", ch?.vsKw?.let { if (abs(it) < .5) "as fast as usual here" else "${f(abs(it))} kW ${if (it > 0) "faster" else "slower"} than usual here" }, max = if (wide) m * .6f else m - 64)
        val at = if ((d.soc ?: 0.0) < stop) "Reaches $stop % at" else "Full at"; if (wide) { figure(c, ch?.ready ?: "–", "", m - 32, HEAD, 78f, 1); text(c, at, m - 32, HEAD + 44, 25f, align = 1) }
        val y = (if (wide) h - 90 else rows(1) - 66); val full = m - 64; bar(c, 32f, y, full, 16f, k.line); bar(c, 32f, y, (full * (d.soc ?: 0.0) / 100).toFloat() * grow, 16f, col); bar(c, 32 + full * stop / 100 - 1.5f, y - 8, 3f, 32f, k.ink)
        text(c, d.soc?.let { "${it.roundToInt()} %" } ?: "–", 32f, y + 48, 27f, k.ink, bold = true); ch?.let { text(c, it.limit, m - 32, y + 48, 25f, align = 1) }
        val (b, bu) = time(ch?.rest); facts(c, if (wide) Fact("Each hour adds", ch?.perHour?.let { whole(Units.d(it)) } ?: "–", Units.dU, note = "Of range, at the speed now") else Fact(at, ch?.ready ?: "–"), Fact("Last ${100 - max(stop, d.soc?.toInt() ?: 0)} % takes", b, bu, note = "It slows down as it fills"), Fact("Cost so far", money(ch?.cost), note = "Set the real cost in the app after"))
    }

    companion object {
        const val DRIVE = 0; const val COCKPIT = 1; const val TRIP = 2; const val SINCE = 3; const val BATTERY = 4; const val TYRES = 5; const val CHARGE = 6; const val CLASSIC = 7 // as numbered in Prefs.SCREENS
        private const val CORNER_W = 300f; private const val CORNER_H = 165f; private const val HEAD = 156f
        private val LAYERS = listOf("shadow", "pack0", "pack1", "ghost")
        private val GLASS = setOf(BATTERY, CHARGE)
        private const val FRONT = 0f; private const val BEHIND = 96f; private const val TOP = 132f; private const val FRAMES = 133
        private const val BARS = CarFacts.BARS
        private val MOVES = listOf("How you're driving", "Weather", "Hills so far", "Braking gave back", "Climate, each hour")
    }
}
