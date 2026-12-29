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
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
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
 * Android Auto lays its page buttons over the top right corner, so nothing is drawn there ([CORNER_W] × [CORNER_H]).
 * [draw] is called ~60 times a second; what moves between readings (speed, power, the road) is eased here.
 */
class CarArt(private val assets: AssetManager, private val wait: Boolean = false) {
    private class Look(val bg: Int, val ink: Int, val soft: Int, val line: Int, val lane: Int, val green: Int, val blue: Int, val mid: Int, val amber: Int)
    private val day = Look(0xFFF1F2F3.toInt(), 0xFF1B1C1E.toInt(), 0xFF666A6F.toInt(), 0xFFD5D7D9.toInt(), 0xFFFFFFFF.toInt(), 0xFF1F9D5C.toInt(), 0xFF3B76E0.toInt(), 0xFFA9AEB4.toInt(), 0xFFC9720A.toInt())
    private val night = Look(0xFF141517.toInt(), 0xFFEDEDEE.toInt(), 0xFF9B9EA3.toInt(), 0xFF35373B.toInt(), 0xFF54575C.toInt(), 0xFF3DB575.toInt(), 0xFF5A91F0.toInt(), 0xFF6D7278.toInt(), 0xFFEBA13C.toInt())
    private var k = day

    private val medium = Typeface.createFromAsset(assets, "kona/medium.otf"); private val regular = Typeface.createFromAsset(assets, "kona/regular.otf")
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { fontFeatureSettings = "tnum" }
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dim = ColorMatrixColorFilter(ColorMatrix().apply { setScale(.72f, .72f, .74f, 1f) })
    private val box = RectF(); private val path = Path(); private val clip = Path()

    // ---- the pictures: big ones for where the camera rests, and the flight between them

    private val work = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
    private val stills = ConcurrentHashMap<String, Bitmap>(); private val asked = HashSet<String>()
    private fun still(n: String): Bitmap? {
        if (asked.add(n)) task { stills[n] = assets.open("kona/$n.webp").use { BitmapFactory.decodeStream(it)!! }.apply { setHasMipMap(true) } }
        return stills[n]
    }
    private fun task(f: () -> Unit) { val done = work.submit { runCatching(f) }; if (wait) done.get() }

    /** Flight frames are unpacked one at a time, as the camera gets there, into three bitmaps taking turns. */
    private val flight = arrayOfNulls<ByteArray>(FRAMES); private val slots = arrayOfNulls<Bitmap>(3)
    @Volatile private var ready = -1; @Volatile private var busy = false; private var shown = -1
    @Volatile private var readyAt = -1; private var asking = -1
    private fun fly(i: Int): Bitmap? {
        if (!busy && i != asking) {
            asking = i; busy = true; val into = (0..2).first { it != ready && it != shown }
            task {
                try {
                    val b = flight[i] ?: assets.open("kona/f%03d.webp".format(Locale.US, i)).use { it.readBytes() }.also { flight[i] = it }
                    slots[into] = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inMutable = true; inBitmap = slots[into] }); ready = into; readyAt = i
                } finally { busy = false }
            }
        }
        shown = ready; return slots.getOrNull(shown)
    }

    /** Where things are in the front picture, as parts of its width and height: the cable, and the top of each cell (row by row from the back). */
    private val points by lazy { org.json.JSONObject(assets.open("kona/points.json").use { it.reader().readText() }) }
    private val cable by lazy { points.getJSONArray("cable").let { a -> List(a.length()) { a.getJSONArray(it).let { p -> p.getDouble(0).toFloat() to p.getDouble(1).toFloat() } } } }
    private val cells by lazy { points.getJSONArray("cells").let { a -> List(a.length()) { a.getJSONArray(it).let { q -> FloatArray(8) { i -> q.getJSONArray(i / 2).getDouble(i % 2).toFloat() } } } } }

    // ---- state

    private var last = -1f; private var speed = 0f; private var power = 0f; private var road = 0f; private var flow = 0f; private var brake = 0f
    private var w = 800f; private var h = 720f; private var wide = false; private var m = 800f // [m] = width of the main part; the figures' column is right of it
    private var fade = 1f; private var grow = 1f // of the page being drawn: how visible, and how far its figures and bars have come up

    /** One frame: [page], arriving from [from] for [since] seconds; [t] = seconds since the screen opened. */
    fun draw(c: Canvas, area: Rect, t: Float, page: Int, from: Int, since: Float, dir: Int, pages: Int, d: CarFacts, dark: Boolean = false) {
        val dt = if (t < last || last < 0) 0f else (t - last).coerceAtMost(.2f)
        last = t; k = if (dark) night else day; pic.colorFilter = if (dark) dim else null
        val play = if (page == REPLAY || from == REPLAY && since < 1) playing(d, t) else null; val now = play?.takeIf { page == REPLAY }?.let { (m, at) -> m.at(at) }
        val v = (now?.kmh ?: d.kmh ?: 0.0).toFloat(); val kw = (now?.kw ?: d.kw ?: 0.0).toFloat()
        speed += (v - speed) * (1 - exp(-dt / .35f)); power += (kw - power) * (1 - exp(-dt / .25f))
        if (abs(v - speed) < .05f) speed = v
        road += speed / 3.6f * dt; flow += power * dt * .09f
        brake += ((if (d.linked && (power < -12 || speed < 1)) 1f else 0f) - brake) * (1 - exp(-dt / .12f))

        val s = min(area.width() / 760f, area.height() / 720f)
        w = area.width() / s; h = area.height() / s; wide = w > h * 1.45f; m = if (wide) w * .6f else w
        c.drawColor(k.bg)
        c.save(); c.translate(area.left.toFloat(), area.top.toFloat()); c.scale(s, s); c.clipRect(0f, 0f, w, h)
        val opening = page == from || since > t
        scene(c, page, if (opening) page else from, if (opening) t - .1f else since, opening, t, d, play)
        if (!wide) { fun two(n: Int) = if (n == SINCE || n == TRIP) 2 else 1
            val y = if (opening || spot(from, play != null) == null) rows(two(page)) else if (spot(page, play != null) == null) rows(two(from)) else mix(rows(two(from)), rows(two(page)), ease(since / 1.35f)); p.shader = LinearGradient(0f, y - 24, 0f, y - 2, k.bg and 0xFFFFFF, k.bg, Shader.TileMode.CLAMP); p.alpha = 255; c.drawRect(0f, y - 24, w, h, p); p.shader = null }
        val since2 = if (opening) t - .5f else since
        if (!opening && since < .24f) page(c, from, 1 - since / .24f, 1f, -dir * 40f * since / .24f, t, d, play)
        val a = ((since2 - .24f) / .4f).coerceIn(0f, 1f)
        if (a > 0) page(c, page, a, out((since2 - .24f) / 1.1f), if (opening) 0f else dir * 44f * (1 - out((since2 - .24f) / .6f)), t, d, play)
        fade = 1f; dots(c, page, pages, if (opening) t else since)
        c.restore()
    }
    private fun ease(x: Float) = x.coerceIn(0f, 1f).let { if (it < .5f) 4 * it * it * it else 1 - (-2 * it + 2).pow(3) / 2 }
    private fun out(x: Float) = 1 - (1 - x.coerceIn(0f, 1f)).pow(3)
    private fun mix(a: Float, b: Float, x: Float) = a + (b - a) * x

    private fun page(c: Canvas, page: Int, a: Float, g: Float, dx: Float, t: Float, d: CarFacts, play: Pair<Move, Double>?) {
        fade = a; grow = g; c.save(); c.translate(dx, 0f)
        when (page) { TRIP -> trip(c, d); SINCE -> since(c, d); ENERGY -> energy(c, d); REPLAY -> if (play != null) play(c, play.first, play.second, d) else stops(c, d)
            BATTERY -> battery(c, d); CAR -> car(c, t, d); CHARGE -> charge(c, d); else -> drive(c, d) }
        c.restore()
    }

    // ---- the car and the camera

    /** Where the camera rests for a page: frame of the flight, and the picture's middle and width on the screen. Null = no car on it. */
    private class Spot(val f: Float, val x: Float, val y: Float, val w: Float)
    private fun spot(page: Int, play: Boolean): Spot? = when (page) {
        DRIVE -> behind(meter() - if (wide) 80 else 62, if (wide) 250f else 215f, m * .98f, if (wide) m * .61f else m / 2)
        REPLAY -> if (play) behind(rows(if (wide) 0 else 1) - 176, 170f, m * .8f) else null
        CHARGE -> front(190f, if (wide) h - 116 else rows(1) - 98)
        BATTERY -> front(if (wide) 190f else 168f, if (wide) h - 30 else rows(1) - 18)
        SINCE -> front(206f, if (wide) h - 90 else rows(2) - 52)
        CAR -> { val top = 34f; val b = if (wide) h - 34 else rows(1) - 24; Spot(TOP, m / 2, (top + b) / 2, (b - top) / .64f) }
        else -> null
    }
    private fun behind(bottom: Float, top: Float, most: Float, x: Float = m / 2) = min((bottom - top) / .47f, most).let { Spot(BEHIND, x, bottom - it * .8f * .365f, it) }
    private fun front(top: Float, bottom: Float) = min((bottom - top) / .47f, (m - 40) / .74f).let { Spot(FRONT, m / 2 + it * .02f, (top + bottom) / 2, it) }

    private fun scene(c: Canvas, page: Int, from: Int, since: Float, opening: Boolean, t: Float, d: CarFacts, play: Pair<Move, Double>?) {
        val b = spot(page, play != null); val a = if (opening) b?.let { Spot(if (it.f == BEHIND) FRONT + 14 else (it.f + 60).coerceAtMost(TOP), it.x, it.y, it.w * .94f) } else spot(from, play != null)
        if (a == null && b == null) return
        val e = ease(since / if (opening) 2.1f else 1.35f)
        // a page without a car: the camera flies on a little and the car fades; coming back it does the opposite
        val p0 = a ?: Spot(if (b!!.f > 100) b.f - 34 else b.f + 34, b.x, b.y, b.w * .9f); val p1 = b ?: Spot(if (a!!.f > 100) a.f - 34 else a.f + 34, a.x, a.y, a.w * .9f)
        fade = (if (b == null) 1 - since / .4f else if (a == null || opening) (since + .05f) / .45f else 1f).coerceIn(0f, 1f)
        if (fade <= 0) return
        val f = mix(p0.f, p1.f, e); val cw = mix(p0.w, p1.w, e) * (1 - .14f * sin(e * 3.1416f) * (abs(p1.f - p0.f) / 90).coerceAtMost(1f)) * (1 - .05f * (speed / 120).coerceAtMost(1f) * (if (b?.f == BEHIND) e else 0f)); val x = mix(p0.x, p1.x, e); val y = mix(p0.y, p1.y, e)
        box.set(x - cw / 2, y - cw * .4f, x + cw / 2, y + cw * .4f); val at = RectF(box)
        val near = (1 - abs(f - BEHIND) / 9).coerceIn(0f, 1f); if (near > 0 && (page == DRIVE || page == REPLAY || from == DRIVE)) lanes(c, at, near)

        val rest = e >= 1f; val name = when (f) { FRONT -> "front"; BEHIND -> "behind"; else -> "top" }
        // the body turns to glass once the camera has stopped in front, and back before it leaves
        if (b?.f == FRONT && page in GLASS) LAYERS.forEach(::still) // unpacked while the camera is on its way
        val glassy = b?.f == FRONT && page in GLASS && LAYERS.all(stills::containsKey); val was = from in GLASS && !opening && from != page
        val settled = since - if (opening) 2.1f else 1.35f; val x1 = if (glassy) ease(settled / 1.1f) else 0f; val x0 = if (was) 1 - since / .3f else 0f
        if (glassy && was && a?.f == FRONT) glass(c, at, 1f, fill(page, d, since / 1.2f), page, t, d)
        else {
            val still = if (rest || f == FRONT || was && since < .3f) still(if (was && since < .3f) "front" else name) else { b?.let { still(when (it.f) { FRONT -> "front"; BEHIND -> "behind"; else -> "top" }) }; null }
            if (x1 < 1) { c.save(); if (x1 > 0) c.clipRect(at.left, at.top, at.right - at.width() * x1, at.bottom); image(c, still ?: fly(f.roundToInt().coerceIn(0, FRAMES - 1)), at, 1f); c.restore() }
            if (x1 > 0) { c.save(); c.clipRect(at.right - at.width() * x1, at.top - 60, at.right, at.bottom + 60); glass(c, at, 1f, fill(page, d, (settled - .5f) / 1.5f), page, t, d); c.restore() }
            if (x0 > 0) glass(c, at, x0, fill(from, d, 9f), from, t, d)
            if (x1 > 0 && x1 < 1) { val lx = at.right - at.width() * x1; c.drawRect(lx - 1.5f, at.top + at.height() * .2f, lx + 1.5f, at.bottom - at.height() * .2f, ink(k.green, .7f * min(1f, 6 * x1 * (1 - x1)))) }
        }
        if (near > .99f) image(c, still("brake"), at, brake)
        val plug = if (page == CHARGE && d.charge != null && b != null) ease((settled + .35f) / .5f) else if (from == CHARGE && !opening) 1 - since / .25f else 0f
        if (plug > 0) { image(c, still("cable"), at, plug); if (page == CHARGE) pulses(c, at, plug, t, d) }
    }
    private fun image(c: Canvas, b: Bitmap?, at: RectF, a: Float) { if (b == null || a <= 0) return; pic.alpha = (255 * fade * a.coerceIn(0f, 1f)).roundToInt(); c.drawBitmap(b, null, at, pic) }

    /** % in the battery as drawn: on Since last charge it runs down from where the charge ended. */
    private fun fill(page: Int, d: CarFacts, x: Float) = (d.soc ?: 0.0).toFloat().let { if (page == SINCE) mix((d.since?.to ?: d.soc ?: 0.0).toFloat(), it, ease(x)) else it * ease(x) }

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
    private fun lanes(c: Canvas, at: RectF, a: Float) {
        // the camera the behind picture was rendered with: 21° down, 10 m from a point .72 m up, 26° wide
        fun pt(x: Float, y: Float): Pair<Float, Float> { val ry = 9.336f + y; val dep = ry * .9336f + 4.304f * .3584f; val up = ry * .3584f - 4.304f * .9336f
            return at.left + at.width() * (.5f + x / dep / .4617f) to at.top + at.height() * (.5f - up / dep / .4617f * 1.25f) }
        fun quad(x: Float, hw: Float, y0: Float, y1: Float, paint: Paint) { path.rewind(); val q = listOf(pt(x - hw, y0), pt(x - hw, y1), pt(x + hw, y1), pt(x + hw, y0)); q.forEachIndexed { i, (px, py) -> if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }; path.close(); c.drawPath(path, paint) }
        c.save(); val floor = min(at.bottom, meter() - 26); c.clipRect(0f, 0f, m, floor)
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
        p.reset(); p.shader = LinearGradient(0f, floor - 60, 0f, floor, k.bg and 0xFFFFFF, k.bg, Shader.TileMode.CLAMP); c.drawRect(0f, floor - 60, m, floor + 1, p); p.reset()
        val top = at.top.coerceAtLeast(0f); val far = pt(0f, 13f).second; p.reset(); p.shader = LinearGradient(0f, max(far, top) - 4, 0f, max(far, top) + 120, k.bg, k.bg and 0xFFFFFF, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, m, max(far, top) + 120, p); p.reset(); p.isAntiAlias = true
    }

    // ---- pieces

    private fun ink(color: Int, a: Float = 1f): Paint { p.color = color; p.alpha = (255 * a.coerceIn(0f, 1f) * fade).roundToInt(); return p }
    private fun bar(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int, a: Float = 1f) { if (w > 0 && h > 0) c.drawRect(x, y, x + w, y + h, ink(color, a)) }

    /** Words with their baseline at [y], squeezed to fit [max]; returns their width. [align] −1 from x, 0 centred, 1 up to x. */
    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = k.soft, align: Int = -1, bold: Boolean = false, max: Float = 9999f): Float {
        txt.typeface = if (bold) medium else regular; txt.textSize = size; txt.letterSpacing = if (size > 60) -.035f else if (bold && size > 34) -.02f else 0f
        var w = txt.measureText(s); if (w > max) { txt.textSize = size * max / w; w = max }
        txt.color = color; txt.alpha = (255 * fade).roundToInt()
        c.drawText(s, when (align) { -1 -> x; 0 -> x - w / 2; else -> x - w }, y, txt); return w
    }
    private fun figure(c: Canvas, v: String, of: String, x: Float, y: Float, size: Float, align: Int = -1, color: Int = k.ink, max: Float = 9999f) {
        val unit = if (v == "–") "" else of
        val u = (size * .4f).coerceAtLeast(22f)
        fun both() = run { txt.typeface = medium; txt.textSize = size; txt.letterSpacing = if (size > 60) -.035f else -.02f; val a = txt.measureText(v); txt.typeface = regular; txt.textSize = u; txt.letterSpacing = 0f; a to (if (unit.isEmpty()) 0f else txt.measureText(unit) + size * .12f) }
        val (a, b) = both(); val z = min(1f, max / (a + b)); val x0 = if (align > 0) x - (a + b) * z else x
        text(c, v, x0, y, size * z, color, bold = true); if (unit.isNotEmpty()) text(c, unit, x0 + (a + size * .12f) * z, y, u * z)
    }
    private fun head(c: Canvas, v: String, unit: String, line: String, under: String? = null, y: Float = 100f, color: Int = k.ink) {
        val max = if (y > CORNER_H - 20) m - 64 else free
        figure(c, v, unit, 32f, y, 78f, color = color, max = min(max, free)); text(c, line, 32f, y + 42, 28f, k.ink, bold = true, max = max); under?.let { text(c, it, 32f, y + 77, 25f, max = max) }
    }
    private fun title(c: Canvas, a: String, b: String) { val x = 32 + text(c, a, 32f, 62f, 28f, k.ink, bold = true, max = free * .6f); text(c, b, x + 14, 62f, 25f, max = free - x + 18) }
    /** How wide words at the very top may run. */
    private val free get() = min(m - 64, w - CORNER_W - 48)

    /** [note] says what the figure means; there is room for it beside the car, not under it. */
    private class Fact(val name: String, val v: String, val unit: String = "", val warn: Boolean = false, val note: String = "")
    /** Top of the figures under the main part when they take [n] rows of three. */
    private fun rows(n: Int) = h - 122 - (n - 1) * 122
    private fun facts(c: Canvas, vararg f: Fact) {
        val cols = if (wide) (if (f.size > 3) 2 else 1) else 3; val x0 = if (wide) m + 24 else 32f; val gap = 28f; val cw = (w - 32 - x0 + gap) / cols - gap
        val y0 = if (wide) CORNER_H + 12 else rows((f.size + 2) / 3); val high = if (wide) (h - y0) / 3 else 122f
        f.forEachIndexed { i, a -> val x = x0 + i % cols * (cw + gap); val y = y0 + i / cols * high; val big = if (f.size > 3) 52f else 58f
            bar(c, x, y, cw, 2f, k.line); val col = if (a.warn) k.amber else k.ink
            if (wide) { text(c, a.name, x, y + 42, 27f, k.ink, bold = a.note.isNotEmpty(), max = cw); figure(c, a.v, a.unit, x, y + 104, big, color = col, max = cw); text(c, a.note, x, y + 140, 24f, max = cw) }
            else { figure(c, a.v, a.unit, x, y + 50, 42f, color = col, max = cw); wrap(a.name, cw).forEachIndexed { n, l -> text(c, l, x, y + 80 + n * 26, 22f, max = cw) } } }
    }
    /** [s] in at most two lines of [max]. */
    private fun wrap(s: String, max: Float): List<String> {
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
    private fun whole(v: Double?) = up(v)?.roundToInt()?.toString() ?: "–"
    private fun one(v: Double?) = up(v)?.let { f(it) } ?: "–"
    private fun signed(km: Double?) = up(km)?.let { Units.d(it).roundToInt() }?.let { if (it > 0) "+$it" else if (it < 0) "−${-it}" else "0" } ?: "–"
    private fun signed1(km: Double) = f(Units.d(abs(km))).let { if (it == "0.0") it else if (km > 0) "+$it" else "−$it" }
    private fun rupees(perKm: Double?) = up(perKm)?.let { f(if (Units.mi) it * Units.MI else it) } ?: "–"
    private fun money(v: Double?) = up(v)?.let { "₹${it.roundToInt()}" } ?: "–"
    private fun away(km: Double) = up(km)!!.let(Units::d).let { if (km < 100) f(it) else "${it.roundToInt()}" }
    private fun use(per100: Double?) = per100?.let { Fact("Average use", Units.ef(it), Units.eU) } ?: Fact("Average use", "–", Units.eU)
    private fun time(m: Int?) = if (m == null) "–" to "" else if (m < 60) "$m" to "min" else "${m / 60}:%02d".format(Locale.US, m % 60) to "h"
    private fun caps(s: String) = s.replaceFirstChar(Char::uppercase)
    private fun clock(t: Long, f: String = "HH:mm") = SimpleDateFormat(f, Locale.US).format(java.util.Date(t))

    // ---- pages

    /** Kilometres gained by easing off, or below 60 what 80 instead of 100 would give. */
    private fun slower(d: CarFacts): Pair<String, Double?> {
        val v = Units.spd(speed.toDouble()); val step = if (Units.mi) 40 to 60 else 80 to 100; fun at(v: Double) = d.rangeAt(if (Units.mi) v * Units.MI else v)
        val (n, a, b) = if (v >= step.first - 20) Triple("If you slow down by 10 ${Units.sU}", v - 10, v) else Triple("At ${step.first} instead of ${step.second} ${Units.sU}", step.first.toDouble(), step.second.toDouble())
        return n to at(a)?.let { it - at(b)!! }
    }

    private fun drive(c: Canvas, d: CarFacts) {
        val v = d.vsKm; val near = v != null && !d.done && abs(Units.d(v)) < 1.5
        head(c, if (near) "Same range" else v?.let { if (d.done) f(Units.d(abs(up(it)!!))) else whole(Units.d(abs(it))) } ?: "–", if (near) "" else Units.dU,
            if (v == null) "Learning your usual range" else if (near) "as with your usual driving" else if (d.done) (if (v >= 0) "of range saved on your last drive" else "of range lost on your last drive") else if (v > 0) "more range than you usually get" else "less range than you usually get",
            if (v == null) "Shows after a few drives" else if (near) null else d.why?.takeIf { it != "This trip" }?.let { if (it.startsWith("At ")) "Because it's ${it.drop(3)}" else "Because of ${it.replaceFirstChar(Char::lowercase)}" } ?: "Because of how you're driving")
        meter(c, meter())
        val (n, gain) = slower(d); val stop = d.runs.lastOrNull { !it.launch }
        facts(c, Fact(if (d.toHome) "Battery when you get home" else "Battery if you turn back", whole(d.backSoc), "%", (d.backSoc ?: 99.0) < 20, if (d.backSoc == null) "Shows while you drive" else if (d.toHome) "If you head home from here" else "Once you're back where you set off"),
            Fact(if (wide) n else "range $n".replace("range If", "if").replace("range At", "at"), signed(gain), Units.dU, note = "Extra range on this charge"),
            Fact(if (wide) "Energy saved by your last braking" else "of your last braking saved", whole(stop?.score), "%", note = if (stop == null) "Shows after you brake from speed" else "Went back into the battery, not the brakes"))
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

    private fun trip(c: Canvas, d: CarFacts) {
        val t = d.trip; title(c, if (t?.done == true) "Last trip" else "Current trip", t?.let { (if (it.done) clock(it.start, "EEE HH:mm") else "since ${clock(it.start)}") } ?: "")
        val l = t?.less; val same = l != null && abs(l) < 1
        head(c, if (same) "Same" else l?.let { "${whole(abs(it))} %" } ?: "–", if (t == null) "" else if (same) "energy as usual" else if (l == null) "" else if (l > 0) "less energy than usual" else "more energy than usual",
            if (t == null) "Starts with your next drive" else if (l == null) "Compares after the first ${Units.dU}" else t.why?.let { "Mostly because of $it" } ?: "No single reason stands out", y = 158f, color = if (l != null && l < -5) k.amber else k.ink)
        val y = if (wide) 316f else 250f + (rows(2) - 468f) / 2; val full = m - 64; val tint = listOf(k.ink, k.blue, k.mid, if (k === day) 0xFFA9C4F2.toInt() else 0xFF3A5688.toInt(), k.line)
        text(c, "Where the energy went (estimate)", 32f, y + 10, 25f)
        if (t == null || t.uses.isEmpty()) { bar(c, 32f, y + 32, full, 26f, k.line); text(c, "Fills in after the first ${Units.dU}", 32f, y + 96, 25f) }
        else { var x = 32f; val n = t.uses.size
            t.uses.forEachIndexed { i, (name, pct) -> val wd = (full * pct / 100).toFloat(); val on = ((grow * 1.6f) - i * .12f).coerceIn(0f, 1f); bar(c, x, y + 32, (wd - 4) * on, 26f, tint[i.coerceAtMost(4)])
                // the names keep even places, so a small share can still be read
                val lx = 32 + full / n * i; bar(c, lx, y + 82, 12f, 12f, tint[i.coerceAtMost(4)]); text(c, "${whole(pct)} %", lx + 20, y + 95, 27f, k.ink, bold = true, max = full / n - 26); text(c, name, lx, y + 128, 24f, max = full / n - 12); x += wd } }
        if (wide) bars(c, d, 32f, y + 172, m - 64, h - y - 206, small = true)
        facts(c, Fact("Distance", t?.let { away(it.km) } ?: "–", Units.dU), Fact("Time", time(t?.minutes?.roundToInt()).first, time(t?.minutes?.roundToInt()).second), use(t?.per100),
            Fact("Battery used", whole(t?.pct), "%"), Fact("Range from braking", t?.backKm?.takeIf { !it.isNaN() }?.let(::away) ?: "–", Units.dU), Fact("Cost", money(t?.cost)))
    }

    private fun since(c: Canvas, d: CarFacts) {
        val s = d.since; val now = System.currentTimeMillis()
        title(c, "Since last charge", s?.let { "${if (now - it.at < 86_400_000 && clock(now, "d") == clock(it.at, "d")) "Today" else clock(it.at, if (now - it.at < 6 * 86_400_000L) "EEEE" else "d MMM")}, to ${it.to.roundToInt()} %" } ?: "")
        val n = d.days?.roundToInt()
        head(c, if ((n ?: 0) > 30) "30+" else whole(d.days), if (n == 1) "day until you need to charge" else "days until you need to charge", if (d.days == null) (if (s == null) "Shows after your next charge" else "Learning how far you drive a day") else "At your ${s?.perDay?.let { "${Units.d(it).roundToInt()} ${Units.dU}" } ?: "distance"} a day, down to 20 %", y = 158f)
        val y = if (wide) h - 44 else rows(2) - 22
        d.soc?.let { text(c, " left", 32 + text(c, "${it.roundToInt()} %", 32f, y, 27f, k.green, bold = true), y, 25f) }
        s?.let { text(c, "${whole(it.used)} % used", m - 32, y, 25f, align = 1) }
        val l = s?.less
        facts(c, Fact("Distance", s?.let { away(it.km) } ?: "–", Units.dU), Fact("Drives", s?.drives?.toString() ?: "–"), use(s?.per100),
            Fact("Energy against usual", l?.let { "${whole(abs(it))} %" } ?: "–", if (l == null) "" else if (l >= 0) "less" else "more", (l ?: 0.0) < -5), Fact("Lost while parked", whole(s?.parked), "%", (s?.parked ?: 0.0) > 5), Fact("Cost", money(s?.cost)))
    }

    /** Each stretch of road against your usual: up = took less, down = took more. */
    private fun bars(c: Canvas, d: CarFacts, x: Float, y: Float, w: Float, h: Float, small: Boolean = false) {
        val mid = y + h * .52f; val st = w / BARS; val u = d.usual; val each = CarFacts.window / BARS
        d.bars.takeLast(BARS).forEachIndexed { i, v -> val off = 1 - (v ?: return@forEachIndexed) / (u ?: return@forEachIndexed); val on = out(grow * 2.2f - i * .04f)
            val b = (off * h * .5).toFloat().coerceIn(-h * .36f, h * .5f) * on; bar(c, x + i * st, if (b > 0) mid - 3 - b else mid + 3, st - 5, abs(b), if (b > 0) k.green else k.mid) }
        bar(c, x, mid - 1, w - 5, 2f, k.ink, .6f)
        if (u == null || d.bars.all { it == null }) text(c, "Shows as you drive", x + w / 2, mid - 24, 25f, align = 0)
        else text(c, "Green: less energy than usual", x + w / 2, y + h + if (small) 8 else 12, 22f, align = 0)
        text(c, "${Units.d(each * BARS).roundToInt()} ${Units.dU} ago", x, y + h + if (small) 8 else 12, 22f); text(c, "now", x + w - 5, y + h + if (small) 8 else 12, 22f, align = 1)
    }
    private fun energy(c: Canvas, d: CarFacts) {
        val each = CarFacts.window / BARS; val u = d.usual; val sum = if (u == null || d.bars.all { it == null }) null else d.bars.filterNotNull().sumOf { (1 - it / u) * each }
        val over = "in the last ${Units.d(CarFacts.window).roundToInt()} ${Units.dU}"
        head(c, sum?.let { f(Units.d(abs(up(it)!!))) } ?: "–", Units.dU, if (sum == null) "Compares your driving with your usual" else if (sum >= 0) "of range gained $over" else "of range lost $over", if (sum == null) "Shows as you drive" else "Compared with your usual driving")
        val x0 = if (wide) m + 24 else 32f; val right = w - 32; val y0 = if (wide) CORNER_H + 60 else h * .56f; val list = d.moves.ifEmpty { MOVES.map { it to null } }; val rh = (h - 26 - y0) / list.size
        bars(c, d, 32f, 200f, m - 64, (if (wide) h - 50 else y0 - 78) - 200)
        text(c, "What changes your range now, in ${Units.dU} (estimate)", x0, y0 - 14, 25f, max = right - x0)
        val mid = mix(x0, right, .68f); val half = (right - x0) * .19f; val most = max(10.0, list.maxOf { abs(it.second?.takeIf { v -> !v.isNaN() } ?: 0.0) })
        list.forEachIndexed { i, (n, v) -> val y = y0 + i * rh; bar(c, x0, y, right - x0, 2f, k.line); val b = y + rh / 2 + 10; text(c, n, x0, b, 27f, k.ink, max = (right - x0) * .46f)
            val l = ((v?.takeIf { !it.isNaN() } ?: 0.0) / most * half).toFloat() * out(grow * 1.8f - i * .15f); bar(c, if (l > 0) mid else mid + l, y + rh / 2 - 7, abs(l), 16f, if (l > 0) k.green else k.mid); bar(c, mid - 1, y + rh / 2 - 13, 2f, 28f, k.ink, .6f)
            text(c, signed(v), right, b + 2, 32f, k.ink, 1, true) }
    }

    private fun battery(c: Canvas, d: CarFacts) {
        val mean = d.cells.average(); val low = d.cells.indices.filter { (d.cells[it] - mean) * 1000 < -30 }; val mv = d.log.sagMv
        val state = if (d.cells.isEmpty()) "Cells not read yet" else if (low.isEmpty() && (mv ?: 0.0) <= 60) "All 90 cells pulling together" else if (low.size == 1) "Cell ${low[0] + 1} is falling behind" else if (low.isEmpty()) "One cell drops under load" else "${low.size} cells falling behind"
        head(c, one(d.log.capacity), "kWh", if (d.log.capacity == null) "Battery size shows after a charge of 30 %" else "is what your battery holds, ${f(CAPACITY_KWH)} when new", state)
        facts(c, Fact("Cell gap on hard pulls", whole(mv), "mV", (mv ?: 0.0) > 60, if (mv == null) "Shows after a hard pull" else "Best cell against the weakest"), Fact("Fastest charge right now", whole(d.fastKw), "kW", note = "If you plugged into a fast charger"), Fact("Lost while parked", one(d.log.parkedPct), "% a day", (d.log.parkedPct ?: 0.0) >= 1, if (d.log.parkedPct == null) "Shows after three days parked" else "Your average between drives"))
    }

    private fun car(c: Canvas, t: Float, d: CarFacts) {
        val s = spot(CAR, false)!!; val half = s.w * .165f; val full = fade; fade *= ((grow - .95f) / .05f).coerceIn(0f, 1f) // once the camera is overhead
        val beat = .5f + .5f * sin(t * 4)
        for (i in 0 until 4) { val left = i % 2 == 0; val y = s.y + s.w * (if (i < 2) -.185f else .2f); val x = if (left) m / 2 - half - 26 else m / 2 + half + 26; val a = if (left) 1 else -1; val room = m / 2 - half - 26 - 30
            val w = d.tyres?.getOrNull(i)?.takeIf { !d.settling }; val bad = w != null && (w.low || w.leaking); val days = w?.days?.takeIf { !w.low }; val col = if (bad) k.amber else k.ink
            if (w != null) { val on = out(grow * 2 - i * .2f); bar(c, if (left) m / 2 - half - 10 else m / 2 + half + 4, y - 44 * on, 6f, 88 * on, if (bad) k.amber else k.green, if (bad) .4f + .6f * beat else 1f) }
            if (days != null) { figure(c, whole(days), if (days.roundToInt() == 1) "day" else "days", x, y, 50f, a, col, room); text(c, "to ${Units.pf(Insights.LOW_PSI)} ${Units.pU}", x, y + 36, 25f, k.ink, a, max = room); text(c, "Slow leak", x, y + 68, 24f, align = a, max = room) }
            else { text(c, if (d.settling) "Settling" else if (w == null) "Not read" else if (w.low) "Pump up" else "Good", x, y + 4, 32f, if (w == null) k.soft else col, a, true, room); w?.let { text(c, "${Units.pf(it.psi)} ${Units.pU}", x, y + 38, 25f, align = a, max = room) } } }
        fade = full; val soft = d.softKm?.coerceAtMost(0.0)
        facts(c, Fact("Range lost to soft tyres", if (soft != null && soft > -.5) "None" else soft?.let { whole(-Units.d(it)) } ?: "–", if (soft != null && soft > -.5) "" else Units.dU, (soft ?: 0.0) <= -3, if (soft == null) "Learning your best pressure" else if (soft > -.5) "Your pressures are good" else "Pump them up to win it back"),
            Fact("Cost when charged at home", d.homeCost?.let { "₹${rupees(it)}" } ?: "–", "a ${Units.dU}", note = "At your home rate"),
            Fact("Cost when fast charged", d.fastCost?.let { "₹${rupees(it)}" } ?: "–", "a ${Units.dU}", note = if (d.fastCost == null) "Add a fast charge's cost in the app" else "From the costs you entered"))
    }

    private fun charge(c: Canvas, d: CarFacts) {
        val ch = d.charge; val col = if (ch?.dc == true) k.blue else k.green; val stop = ch?.stop ?: 80
        head(c, one(ch?.days), "days", if (ch == null) "Not charging" else "of your driving added", ch?.vsKw?.let { if (abs(it) < .5) "as fast as usual here" else "${f(abs(it))} kW ${if (it > 0) "faster" else "slower"} than usual here" })
        val at = if ((d.soc ?: 0.0) < stop) "Reaches $stop % at" else "Full at"; if (wide) { figure(c, ch?.ready ?: "–", "", m - 32, 100f, 78f, 1); text(c, at, m - 32, 142f, 25f, align = 1) }
        val y = (if (wide) h - 90 else rows(1) - 66); val full = m - 64; bar(c, 32f, y, full, 16f, k.line); bar(c, 32f, y, (full * (d.soc ?: 0.0) / 100).toFloat() * grow, 16f, col); bar(c, 32 + full * stop / 100 - 1.5f, y - 8, 3f, 32f, k.ink)
        text(c, d.soc?.let { "${it.roundToInt()} %" } ?: "–", 32f, y + 48, 27f, k.ink, bold = true); ch?.let { text(c, it.limit, m - 32, y + 48, 25f, align = 1) }
        val (b, bu) = time(ch?.rest); facts(c, if (wide) Fact("Each hour adds", ch?.perHour?.let { whole(Units.d(it)) } ?: "–", Units.dU, note = "Of range, at the speed now") else Fact(at, ch?.ready ?: "–"), Fact("Last ${100 - max(stop, d.soc?.toInt() ?: 0)} % takes", b, bu, note = "It slows down as it fills"), Fact("Cost so far", money(ch?.cost), note = "Set the real cost in the app after"))
    }

    /** Standing still: the last stop and the last launch play in turn at real speed, each holding its end for 3 s. */
    private fun playing(d: CarFacts, t: Float): Pair<Move, Double>? {
        val plays = listOfNotNull(d.runs.lastOrNull { !it.launch }, d.runs.lastOrNull { it.launch }); if ((d.kmh ?: 0.0) >= 2 || plays.isEmpty()) return null
        var at = t.toDouble() % plays.sumOf { it.seconds + 3 }
        for (x in plays) { if (at < x.seconds + 3) return x to at.coerceAtMost(x.seconds); at -= x.seconds + 3 }
        return plays[0] to 0.0
    }
    private fun say(m: Move) = if (m.score >= 60) "Great, mostly regen" else if (m.score >= 40) "Lift off a little earlier for more" else "The brake pads took most of it"
    private fun timed(m: Move?, half: Boolean): Fact { val to = if (half) (if (Units.mi) 30 else 50) else if (Units.mi) 60 else 100; return Fact("0 to $to ${Units.sU}", m?.to(if (Units.mi) to * Units.MI else to.toDouble())?.let { f(it) } ?: "–", "s", note = "Your last launch") }

    /** Moving: how well braking fills the battery, a bar a stop. */
    private fun stops(c: Canvas, d: CarFacts) {
        val stops = d.runs.filter { !it.launch }; val stop = stops.lastOrNull(); val all = stops.takeIf { it.isNotEmpty() }?.let { l -> l.sumOf { it.back } / l.sumOf { it.motion } * 100 }?.coerceAtMost(100.0)
        head(c, whole(stop?.score), "%", if (stop == null) "How much your braking saves" else "of your last braking went into the battery", stop?.let(::say) ?: "Shows after your next stop")
        val y0 = 206f; val y1 = (if (wide) h else rows(1)) - 70; val st = (m - 64 + 10) / 16
        for (i in 0 until 16) { val s = stops.getOrNull(stops.size - 16 + i)?.score; val x = 32 + i * st; bar(c, x, y0, st - 10, y1 - y0, k.line, .45f)
            if (s != null) ((y1 - y0) * s / 100).toFloat().times(out(grow * 2 - i * .05f)).let { bar(c, x, y1 - it, st - 10, it, if (s < 40) k.mid else k.green) } }
        text(c, "Your last 16 stops, newest right. Estimate", 32f, y1 + 36, 25f, max = m - 64)
        facts(c, Fact("Braking saved, this drive", whole(all), "%", note = "Average over all your stops"), Fact("Range won by braking", d.usual?.let { u -> away(stops.sumOf { s -> s.back } / u * 100) } ?: "–", Units.dU, note = "So far on this drive"), timed(d.runs.lastOrNull { it.launch }, true))
    }
    private fun play(c: Canvas, m: Move, at: Double, d: CarFacts) {
        val now = m.at(at); val col = if (m.launch) k.blue else k.green; val wd = this.m
        figure(c, "${Units.spd(now.kmh).roundToInt()}", Units.sU, 32f, 100f, 78f); text(c, if (m.launch) "Last launch, replay" else "Last stop, replay", 32f, 142f, 27f, k.ink, bold = true)
        if (wide) figure(c, "${abs(now.kw).roundToInt()}", "kW", wd - 32, 100f, 78f, 1, col); if (wide) text(c, if (now.kw < 0) "into the battery" else "from the battery", wd - 32, 142f, 25f, align = 1)
        // speed as a line, power as the shape under it; both draw themselves as it plays
        val y1 = (if (wide) h else rows(1)) - 46; val y0 = y1 - 100; val top = max(m.p.maxOf { it.kmh }, 40.0); val most = max(m.p.maxOf { abs(it.kw) }, 20.0); val n = 90; val full = wd - 64
        fun x(i: Int) = 32 + full * i / n
        bar(c, 32f, y1, full, 2f, k.line)
        for ((end, a) in listOf(n to .22f, (at / m.seconds * n).toInt() to 1f)) if (end > 0) {
            path.rewind(); path.moveTo(32f, y1); for (i in 0..end) path.lineTo(x(i), (y1 - abs(m.at(m.seconds * i / n).kw) / most * 88).toFloat()); path.lineTo(x(end), y1); path.close(); c.drawPath(path, ink(col, .35f * a))
            path.rewind(); for (i in 0..end) (y1 - m.at(m.seconds * i / n).kmh / top * 100).toFloat().let { if (i == 0) path.moveTo(x(0), it) else path.lineTo(x(i), it) }
            p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.strokeJoin = Paint.Join.ROUND; c.drawPath(path, ink(k.ink, a)); p.style = Paint.Style.FILL
        }
        val px = (32 + full * at / m.seconds).toFloat(); c.drawCircle(px, (y1 - now.kmh / top * 100).toFloat(), 8f, ink(k.ink)); bar(c, px - 1, y0 - 10, 2f, 110f, k.ink, .25f)
        text(c, "Speed, and power below it", 32f, y1 + 32, 23f); text(c, "${f(at)} s", wd - 32, y1 + 32, 23f, align = 1)
        if (m.launch) { val best = d.best.first; facts(c, timed(m, true), timed(m, false), Fact("Your best to ${if (Units.mi) 30 else 50}", best?.let { f(it) } ?: "–", "s", note = "Of all your recorded drives")) }
        else facts(c, Fact("Braking energy saved", "${m.score.roundToInt()}", "%", note = "Went back into the battery (estimate)"), Fact("Range won back", d.usual?.let { "%.2f".format(Locale.US, Units.d(m.back / it * 100)) } ?: "–", Units.dU, note = "From this one stop"), Fact("Strongest regen", "${m.p.maxOf { -it.kw }.roundToInt()}", "kW", note = "The most it took back at once"))
    }

    companion object {
        const val DRIVE = 0; const val TRIP = 1; const val SINCE = 2; const val ENERGY = 3; const val REPLAY = 4; const val BATTERY = 5; const val CAR = 6; const val CHARGE = 7
        private const val CORNER_W = 300f; private const val CORNER_H = 165f
        private val LAYERS = listOf("shadow", "pack0", "pack1", "ghost")
        private val GLASS = setOf(SINCE, BATTERY, CHARGE)
        private const val FRONT = 0f; private const val BEHIND = 96f; private const val TOP = 132f; private const val FRAMES = 133
        private const val BARS = CarFacts.BARS
        private val MOVES = listOf("How you're driving", "Weather", "Hills so far", "Braking gave back", "Climate, each hour")
    }
}
