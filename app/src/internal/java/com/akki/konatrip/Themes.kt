package com.akki.konatrip

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The looks the Power and speed page can take, besides Cockpit ([CarArt]). Each has its own lettering, colours and way of moving.
 * Drawn on 1500 × 718 units, the shape Android Auto leaves on the Kona; other shapes get it centred, with the background carried on.
 * Android Auto's bar floats over what is drawn below the 718, so every background carries on down there; by day the grounds are pale, as the bar is.
 * Colours are 0xRRGGBB. Nothing is drawn in the top right 300 × 165 that has to be read: the page buttons sit there.
 */
class Themes(private val assets: AssetManager, private val picture: (String) -> Bitmap?) {
    /** What there is to show: [kw] and [v] already smoothed, [v] in the driver's units; [top] = peak of this pull, [back] = Wh this slowdown gave; [warm] = the battery's warmest reading, °C. */
    class Now(val on: Boolean, val kw: Float, val v: Float, val top: Float, val back: Float, val soc: Double?, val range: String?, val trip: Double, val night: Boolean, val warm: Int? = null)

    private val faces = HashMap<String, Typeface>()
    private fun face(n: String) = faces.getOrPut(n) { Typeface.createFromAsset(assets, "kona/$n.ttf") }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val txt = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG); private val pic = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path(); private val box = RectF(); private lateinit var c: Canvas; private lateinit var d: Now; private var roof = 0f // where the screen begins; above 0 when the shape is taller

    // what moves by itself: seconds this look has been up, metres of road, and energy moved (counts back while it returns)
    private var name = ""; private var age = 0f; private var clock = 0.0; private var road = 0.0; private var run = 0.0
    // the last ten seconds, sixty a second
    private val kws = FloatArray(PAST); private val vs = FloatArray(PAST); private var tick = 0
    private fun kwAgo(n: Int) = kws[(tick - n).mod(PAST)]; private fun vAgo(n: Int) = vs[(tick - n).mod(PAST)]

    fun draw(canvas: Canvas, w: Float, h: Float, look: String, now: Now, dt: Float, restart: Boolean) {
        c = canvas; d = now; if (look != name || restart) { name = look; age = 0f }
        age += dt; clock += dt; road += now.v * (if (Units.mi) Units.MI else 1.0) / 3.6 * dt; run += (if (now.kw < 0) -1 else 1) * abs(now.kw).toDouble().pow(.8) * dt
        val to = (clock * 60).toInt(); while (tick < to) { tick++; kws[tick % PAST] = now.kw; vs[tick % PAST] = now.v }
        val s = min(w / W, h / H); roof = (H - h / s) / 2; c.save(); c.translate((w - W * s) / 2, (h - H * s) / 2); c.scale(s, s)
        when (look) { "Arcade" -> arcade(); "Lounge" -> lounge(); "Core" -> core(); "Track" -> track(); "Chrono" -> chrono(); "Roadster" -> roadster(); "Five dials" -> five(); "Hexagon" -> hexagon(); "Twin arcs" -> arcs(); else -> classic() }
        c.restore()
    }

    // ---- pieces

    private fun ink(color: Int, a: Float = 1f): Paint { p.shader = null; p.style = Paint.Style.FILL; p.color = (0xFF shl 24) or color; p.alpha = (255 * a.coerceIn(0f, 1f)).roundToInt(); return p }
    private fun pen(color: Int, w: Float, a: Float = 1f, round: Boolean = false): Paint { ink(color, a).style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT; return p }
    private fun shade(s: Shader, a: Float = 1f): Paint { ink(0, a).shader = s; return p }
    private fun op(color: Int, a: Float = 1f) = ((255 * a).toInt() shl 24) or color
    private fun down(y0: Float, y1: Float, vararg k: Int) = LinearGradient(0f, y0, 0f, y1, IntArray(k.size) { op(k[it]) }, null, Shader.TileMode.CLAMP)
    private fun sweep(x: Float, y: Float, k: IntArray, at: FloatArray?) = SweepGradient(x, y, IntArray(k.size) { op(k[it]) }, at).apply { setLocalMatrix(Matrix().apply { setRotate(-126f, x, y) }) }
    private fun fill(q: Paint) = c.drawRect(-3000f, -3000f, 6000f, 6000f, q)
    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, w: Float, a: Float = 1f, round: Boolean = false) = c.drawLine(x0, y0, x1, y1, pen(color, w, a, round))
    private fun poly(q: Paint, vararg v: Float) { path.rewind(); path.moveTo(v[0], v[1]); for (i in 2 until v.size step 2) path.lineTo(v[i], v[i + 1]); path.close(); c.drawPath(path, q) }
    private fun arc(x: Float, y: Float, r: Float, a: Float, b: Float, q: Paint) { box.set(x - r, y - r, x + r, y + r); c.drawArc(box, deg(a), deg(b - a), false, q) }
    private fun flash(x: Float, y: Float, r: Float, color: Int, a: Float) { if (a > 0) c.drawRect(x - r, y - r, x + r, y + r, shade(RadialGradient(x, y, r, op(color), color, Shader.TileMode.CLAMP), a)) }
    /** Words with their baseline at [y]; [align] −1 from x, 0 centred, 1 up to x. Returns their width. */
    private fun text(s: String, x: Float, y: Float, size: Float, font: String, color: Int, align: Int = -1, gap: Float = 0f, a: Float = 1f): Float {
        txt.typeface = face(font); txt.textSize = size; txt.letterSpacing = gap; txt.color = op(color, a); val w = txt.measureText(s); c.drawText(s, when (align) { -1 -> x; 0 -> x - w / 2; else -> x - w }, y, txt); return w }
    private fun deg(a: Float) = a * 57.29578f
    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun cut(x: Float) = x.coerceIn(0f, 1f)
    private fun ease(x: Float) = cut(x).let { it * it * (3 - 2 * it) }
    private fun blend(a: Int, b: Int, t: Float): Int { val u = cut(t); fun one(s: Int) = mix((a shr s and 255).toFloat(), (b shr s and 255).toFloat(), u).roundToInt() shl s
        return one(16) or one(8) or one(0) }
    private fun turn(x: Double) = (x - floor(x)).toFloat() // where in its round something is, 0..1
    private fun n(x: Float) = abs(x).roundToInt().toString()

    /** A colour by day and by night. */
    private fun by(day: Int, night: Int) = if (d.night) night else day
    private val home get() = d.kw < -2
    private val vNow get() = if (d.on) n(d.v) else "–"
    private val kwNow get() = if (d.on) n(d.kw) else "–"
    private val said get() = if (!d.on) "–" else n(if (home) d.back else d.top)
    private val word get() = if (home) "Going back in" else "Power used"
    private val socNow get() = d.soc?.roundToInt()?.toString() ?: "–"
    /** Top of the speed scale. */
    private val most get() = if (Units.mi) 100 else 160

    // ---- Classic: cream faces in chrome, red needles, an odometer that rolls; black faces at night

    private fun chrome(x: Float, y: Float, r: Float, w: Float) {
        c.drawCircle(x + 4, y + 10, r + 4, ink(0, .35f))
        c.drawCircle(x, y, r, shade(sweep(x, y, intArrayOf(0xFFFFFF, 0x8D9196, 0xE9EBED, 0x5B5F64, 0xC9CCD0, 0xFDFDFD, 0x7B7F84, 0xDFE2E4, 0x4E5256, 0xB9BDC1, 0xFFFFFF), floatArrayOf(0f, .07f, .16f, .25f, .33f, .47f, .56f, .66f, .77f, .88f, 1f))))
        c.drawCircle(x, y, r, pen(0x3A3D40, 2f)); c.drawCircle(x, y, r - w * .62f, shade(down(y - r, y + r, 0x55595E, 0xD8DBDE, 0xFFFFFF))); c.drawCircle(x, y, r - w, ink(0x2A2622))
    }
    private fun gauge(x: Float, y: Float, r: Float, lo: Int, hi: Int, step: Int, fine: Int, words: String, unit: String, back: Boolean, big: Float) {
        val dark = d.night; val col = if (dark) 0xF1E4C6 else 0x15120E; val green = if (dark) 0x6FCB93 else 0x1F6B40; val w = r * .115f; val f = r - w; fun at(q: Float) = mix(A0, A1, (q - lo) / (hi - lo))
        chrome(x, y, r, w); c.drawCircle(x, y, f - 2, shade(RadialGradient(x, y - f * .15f, f * 1.12f, if (dark) intArrayOf(op(0x24211D), op(0x1A1815), op(0x0C0B0A)) else intArrayOf(op(0xEEDCB8), op(0xE6D1AA), op(0xB99F74)), floatArrayOf(.1f, .74f, 1f), Shader.TileMode.CLAMP)))
        val outer = f * .965f; val inner = f * .855f; if (back) arc(x, y, (outer + inner) / 2, A0, at(0f), pen(0x2F8A55, outer - inner))
        arc(x, y, inner, A0, A1, pen(col, r * .008f + 1))
        for (i in 0..(hi - lo) / step * fine) { val q = lo + i * step / fine.toFloat(); val main = i % fine == 0; val half = !main && i * 2 % fine == 0; val a = at(q); val r0 = inner - if (main) f * .035f else if (half) f * .02f else 0f
            line(x + r0 * cos(a), y + r0 * sin(a), x + outer * cos(a), y + outer * sin(a), col, r * (if (main) .02f else if (half) .014f else .006f) + 1)
            if (main) text(n(q), x + f * .685f * cos(a), y + f * .685f * sin(a) + f * .055f, f * .165f, "classic", if (q < 0) green else col, 0, -.01f) }
        // the name, bent round the middle
        val size = f * .085f * big; val ar = f * .33f * if (big > 1) .95f else 1f; txt.typeface = face("classic"); txt.textSize = size; txt.letterSpacing = 0f; val ws = words.map { txt.measureText(it.toString()) + size * .1f }; var a = (-PI / 2).toFloat() - ws.sum() / ar / 2
        words.forEachIndexed { i, ch -> val t = a + ws[i] / ar / 2; c.save(); c.translate(x + ar * cos(t), y + ar * sin(t)); c.rotate(deg(t) + 90); text(ch.toString(), 0f, 0f, size, "classic", col, 0); c.restore(); a += ws[i] / ar }
        if (unit.isNotEmpty()) text(unit, x, y + f * .93f, f * .115f, "classic", col, 0)
    }
    private fun needle(x: Float, y: Float, r: Float, part: Float) {
        val f = r * .885f; val a = mix(A0, A1, cut(part)); val co = cos(a); val si = sin(a)
        fun shape(q: Paint, dx: Float, dy: Float) { val at = floatArrayOf(-.24f, -.034f, -.24f, .034f, .5f, .026f, .93f, .004f, .93f, -.004f, .5f, -.026f); poly(q, *FloatArray(12) { i -> val u = at[i / 2 * 2] * f; val o = at[i / 2 * 2 + 1] * f; if (i % 2 == 0) x + u * co - o * si + dx else y + u * si + o * co + dy }) }
        shape(ink(0x000000, .28f), r * .018f, r * .034f); shape(ink(0xB3161F), 0f, 0f); line(x - f * .2f * co, y - f * .2f * si, x + f * .9f * co, y + f * .9f * si, 0xE2545A, r * .006f + .5f, .7f)
        c.drawCircle(x + 2, y + 5, f * .115f, ink(0, .3f)); c.drawCircle(x, y, f * .11f, shade(sweep(x, y, intArrayOf(0xFFFFFF, 0x85898E, 0xF2F3F4, 0x5F6368, 0xD4D7DA, 0xFFFFFF), null))); c.drawCircle(x, y, f * .07f, shade(down(y - f * .07f, y + f * .07f, 0xFFFFFF, 0x8D9196)))
    }
    /** Number drums: the last turns with [v], and each other one is carried round by its neighbour. */
    private fun drums(x: Float, y: Float, w: Float, h: Float, n: Int, v: Double, last: Boolean) {
        val one = w / n; c.save(); c.clipRect(x, y, x + w, y + h); val at = drumsAt(v, n)
        for (k in 0 until n) { val white = last && k == n - 1; val edge = if (white) 0x8F897D else 0; c.drawRect(x + k * one + 1.5f, y, x + (k + 1) * one - 1.5f, y + h, shade(down(y, y + h, edge, if (white) 0xF4EEDF else 0x2B2A28, edge)))
            for (j in 0..1) text(((at[k].toInt() + j) % 10).toString(), x + (k + .5f) * one, y + h * .8f + (j - at[k] % 1) * h, h * .78f, "drum", if (white) 0x14110D else 0xF4EEDF, 0) }
        c.restore()
    }
    private fun window(x: Float, y: Float, w: Float, h: Float) { box.set(x, y, x + w, y + h); c.drawRoundRect(box, 10f, 10f, ink(0x0D0C0B)); c.drawRoundRect(box, 10f, 10f, pen(0x4A443B, 3f)) }
    private fun classic() {
        fill(shade(if (d.night) down(0f, H, 0x15100E, 0x0B0807) else down(0f, H, 0xE9D9BC, 0xD9C39B))); for (k in -30 until 90) line(-3000f, k * 12 + 3f, 6000f, k * 12 + 3f, by(0x6B4A22, 0), 1.5f, .16f)
        val boot = if (age < 2.1f) sin(PI.toFloat() * age / 2.1f).pow(2) else 0f // the needles swing once to the end and back
        gauge(352f, 359f, 334f, 0, most, 20, 4, if (Units.mi) "MILES PER HOUR" else "KM PER HOUR", Units.sU, false, 1f); gauge(905f, 432f, 262f, -60, 100, 20, 4, "KILOWATTS", "", true, 1f); gauge(1322f, 520f, 166f, 0, 100, 25, 5, "BATTERY %", "", false, 1.6f)
        val pale = 0xF4EEDF; window(240f, 458f, 224f, 104f); text("TRIP", 254f, 490f, 22f, "drum", pale); text(Units.dU, 450f, 490f, 22f, "drum", pale, 1); drums(254f, 502f, 196f, 48f, 5, d.trip * 10, true)
        window(813f, 536f, 184f, 92f); text(if (home) "BACK, WH" else "PEAK, KW", 905f, 565f, 23f, "drum", pale, 0); drums(839f, 574f, 132f, 46f, 3, max(0f, if (home) d.back else d.top).toDouble(), false)
        d.range?.let { text(it, 1322f, 612f, 36f, "classic", if (d.night) 0xF1E4C6 else 0x15120E, 0) }
        needle(352f, 359f, 334f, max(d.v / most, boot)); needle(905f, 432f, 262f, mix((d.kw + 60) / 160, 1f, boot)); needle(1322f, 520f, 166f, ((d.soc ?: 0.0) / 100).toFloat() * (1 - .7f * boot))
    }

    // ---- Arcade: an eighties digital dash that never got made

    private fun segs(s: String, n: Int, x: Float, y: Float, h: Float, color: Int, a: Float = 1f, ghost: Float = .07f) {
        val w = h * .52f; val t = h * .115f; val g = 3f; val m = h / 2; val at = s.padStart(n)
        for (k in 0 until n) for (q in 0..6) { val lit = SEG[at[k]]?.contains('a' + q) == true; val al = if (lit) a else ghost; if (al <= 0) continue
            val bx = when (q) { 1, 2 -> w; else -> 0f }; val by = when (q) { 2, 4, 6 -> m; 3 -> h; else -> 0f }; val up = q == 1 || q == 2 || q == 4 || q == 5; val l = if (up) m else w
            val u = floatArrayOf(g, 0f, t / 2 + g, -t / 2, l - t / 2 - g, -t / 2, l - g, 0f, l - t / 2 - g, t / 2, t / 2 + g, t / 2)
            poly(ink(color, al), *FloatArray(12) { i -> val along = u[i / 2 * 2]; val off = u[i / 2 * 2 + 1]; val px = bx + if (up) off else along; val py = by + if (up) along else off; if (i % 2 == 0) x + k * w * 1.36f + px + (h - py) * .1f else y + py }) }
    }
    private fun arcade() {
        val kw = d.kw; val back = home; val ground = by(0xDCE6DC, 0x040606); val teal = by(0x0B5B52, 0x3FF0D0); val green = by(0x137A35, 0x46F07A); val amber = by(0xA95400, 0xFFB52E); val red = by(0xC4121F, 0xFF2F3A); val orange = by(0xC24400, 0xFF7A1F); // by day a printed panel, by night a glowing one
         val e = cut(abs(kw) / if (back) 60 else 100); val count = 46; val zero = 14; fill(ink(ground))
        // starting up: every lamp lights, the bar sweeps out and back, the car is drawn while it turns
        val boot = age / 2.3f; val on = boot < 1; val out = if (on) sin(PI.toFloat() * cut(boot / .8f)) else 0f; fun heat(v: Float) = blend(amber, red, (v - 30) / 60)
        val hot = if (back) green else heat(kw); val floor = if (back) blend(teal, green, e) else blend(teal, orange, cut((kw - 25) / 60) * .9f)
        val hz = 452f; val vx = 1010f; val go = turn(road * .24); fun y(z: Float) = hz + (H - hz) / z
        fun x(q: Float, z: Float) = vx + q / z
        for (k in -14..14) line(x(k * 330f, 9f), y(9f), x(k * 330f, .5f), y(.5f), floor, 2f, .24f)
        for (k in 0 until 12) { val z = k + 1 - go; if (z > .5f) line(-600f, y(z), W + 600, y(z), floor, 2 + 2 / z, .08f + .42f / z) }
        // the last ten seconds of power stand on the horizon like a city
        val part = tick % 15; for (j in 0 until 40) { val v = kwAgo(j * 15 + part); val high = 3 + abs(v) * .56f; val u = (j + part / 15f) * 13.4f; for (m in intArrayOf(-1, 1)) { val bx = vx + m * (118 + u); if (bx > 540 && bx < W) c.drawRect(bx - 4.5f, hz - high, bx + 4.5f, hz, ink(if (v < 0) green else heat(v), .75f * (1 - j / 44f))) } }
        line(-600f, hz, W + 600, hz, floor, 3f, .6f)
        // light running along both sides of the car: away under power, home when slowing
        if (abs(kw) > 4) for (m in intArrayOf(-1, 1)) for (k in 0 until 5) { val u = turn(k / 5.0 + run / 42); val z = .9f + 8 * u * u; val z2 = z * (1.16f + .5f * e); poly(ink(hot, (.35f + .65f * e) * (1 - u * .6f)), x(m * 236f, z), y(z), x(m * 262f, z), y(z), x(m * 262f, z2), y(z2), x(m * 236f, z2), y(z2)) }
        c.drawRect(-600f, hz - 2, 640f, H + 600, shade(LinearGradient(0f, 0f, 640f, 0f, intArrayOf(op(ground), op(ground), ground), floatArrayOf(0f, .8f, 1f), Shader.TileMode.CLAMP)))
        // the climbing bar: a crest rides on its tip, what was lit fades out behind it
        val value = if (on) out * 100 else kw; var gx = 0f; var gy = 0f; var glow = 0f; fun rise(u: Float) = 300 - 222 * u.pow(1.7f)
        for (k in 0 until count) { val right = k >= zero; val q = (k - zero + .5f) / (count - zero) * 100; val qk = if (right) q else q * 60 / 43.75f; val u = k / (count - 1f); val near = exp(-((qk - value) / 6).pow(2)) * cut(abs(value) / 12)
            fun over(v: Float) = if (right) v > q else v < qk
            val lit = if (on) qk < value && qk > -out * 60 else over(kw); val was = if (on || lit) 0f else intArrayOf(6, 12, 18, 26).withIndex().maxOf { (m, n) -> if (over(kwAgo(n))) .6f - m * .13f else 0f }; val peak = !on && right && d.top > 6 && abs(d.top - q) < 1.6f
            val grow = 34 * near; val top = rise(u) - grow; val high = 60 + 92 * u + grow; val bx = 62 + k * 24.4f; val wave = .5f + .5f * sin((k * .9 - run * .5).rem(2 * PI)).toFloat()
            poly(ink(if (!right) green else if (q < 55) blend(amber, orange, q / 55) else blend(orange, red, (q - 55) / 35), if (lit) .72f + .28f * max(near, wave) else if (peak) 1f else max(.12f, was)), bx + 7, top, bx + 24, top - 5, bx + 17, top + high - 5, bx, top + high)
            if (lit && near > glow) { glow = near; gx = bx + 12; gy = top + high / 2 } }
        flash(gx, gy, 150f, if (value < 0) green else 0xFF5A2A, .28f * glow)
        for ((v, k) in listOf(60 to 0, 0 to zero, 50 to zero + 16, 100 to count - 1)) { val u = k / (count - 1f); text("$v", 72 + k * 24.4f, rise(u) + 60 + 92 * u + 34, 22f, "arcade", if (k == 0) green else amber, 0) }
        // figures with the slow fade of an old tube
        val kc = if (back) green else amber; if (on && boot < .72f) { segs("888", 3, 74f, 452f, 200f, teal); segs("88", 2, 1290f, 236f, 110f, kc) } else {
            if (d.on) for ((n, a) in listOf(14 to .05f, 7 to .12f)) { segs(n(vAgo(n)), 3, 74f, 452f, 200f, teal, a, 0f); segs(two(kwAgo(n)), 2, 1290f, 236f, 110f, kc, a, 0f) }
            segs(vNow, 3, 74f, 452f, 200f, teal); segs(if (d.on) two(kw) else "–", 2, 1290f, 236f, 110f, kc) }
        text(Units.sU.uppercase(), 74f, 700f, 24f, "arcade", teal); text(if (back) "KW BACK" else "KW OUT", 1290f, 392f, 24f, "arcade", kc)
        // the car surges ahead under power and drops back when slowing
        val f = if (on) min(24, (24 * ease((boot - .12f) / .68f)).roundToInt()) else 24; val s = mix(1.6f, if (back) 1.72f else 1.34f, e); val base = mix(704f, if (back) 712f else 662f, e); val build = if (on) cut((boot - .08f) / .5f) else 1f; val x0 = vx - 240 * s; val y0 = base - 332 * s; val off = (384 * (1 - build)).toInt()
        if (!on) flash(vx, base - 60, 330f, hot, .5f * e * e)
        picture("spin")?.let { b -> if (build > 0) { if (!d.night) pic.colorFilter = PorterDuffColorFilter(op(teal), PorterDuff.Mode.SRC_IN); val z = b.width / 2880f; val sx = f % 6 * 480; val sy = f / 6 * 384; box.set(x0, y0 + off * s, x0 + 480 * s, y0 + 384 * s); val from = Rect((sx * z).toInt(), ((sy + off) * z).toInt(), ((sx + 480) * z).toInt(), ((sy + 384) * z).toInt()); repeat(2) { c.drawBitmap(b, from, box, pic) }; pic.colorFilter = null } }
        if (build > 0 && build < 1) line(vx - 330, y0 + off * s, vx + 330, y0 + off * s, by(teal, 0xD8FFF6), 4f)
        if (back) for (m in intArrayOf(-1, 1)) { val ly = base - 84 * s; val a = cut(-kw / 22); poly(ink(red, a), vx + m * 52 * s, ly - 2 * s, vx + m * 92 * s, ly - 8 * s, vx + m * 90 * s, ly + 5 * s, vx + m * 58 * s, ly + 6 * s); flash(vx + m * 74 * s, ly, 120f, red, .6f * a) }
        val scan = ink(0, by(5, 22) / 100f); var sy = 0f; while (sy < H + 400) { c.drawRect(-600f, sy, W + 600, sy + 2, scan); sy += 5 }
    }
    private fun two(v: Float) = min(99, abs(v).roundToInt()).toString()

    // ---- Lounge: silk that breathes with the motor

    private val silk = Array(28) { FloatArray(STEPS) }
    private fun lounge() {
        val back = cut(-d.kw / 14); val e = cut(abs(d.kw) / 100).pow(.62f); fill(shade(LinearGradient(0f, 0f, W, H, intArrayOf(op(blend(by(0xF8E7E1, 0x1C0C22), by(0xE2F2EF, 0x071C24), back)), op(blend(by(0xF6D5CC, 0x46182F), by(0xC6E7E1, 0x0C3A40), back)), op(blend(by(0xF3E3E6, 0x1A0A1C), by(0xDDEEF0, 0x06161D), back))), null, Shader.TileMode.CLAMP)))
        val slow = (clock * PI * 2 / 30).rem(2 * PI).toFloat(); val flow = (run / 60).rem(10 * PI).toFloat(); val dx = 2400f / (STEPS - 1); fun x(i: Int) = -450 + i * dx
        for (i in 0 until STEPS) { val u = (x(i) - 750) / 750; val env = exp(-u * u * mix(7f, 1.1f, e)) * (22 + 175 * e); for (k in 0..27) { val q = k / 27f; silk[k][i] = 500 + env * (sin(u * 3.1f + flow + q * 2.4f + slow * 3) * .7f + sin(u * 5.3f - flow * .6f + q * 3.6f + slow * 5) * .3f) * mix(.35f, 1f, q) + (q - .5f) * 26 } }
        fun run(k: Int, back: Boolean = false) { for (i in 0 until STEPS) { val j = if (back) STEPS - 1 - i else i; if (i == 0 && !back) path.moveTo(x(j), silk[k][j]) else path.lineTo(x(j), silk[k][j]) } }
        fun tint(b: Int) = when (b) { 0 -> blend(by(0xE9875A, 0xFFCFA8), by(0x2FB39F, 0xB6FFF0), back); 1 -> blend(by(0xCF5560, 0xEE8F6E), by(0x15908F, 0x43D6C4), back); else -> blend(by(0x8E2A5C, 0xB8456F), by(0x0E6277, 0x1D8F9C), back) }
        for (b in 2 downTo 0) { path.rewind(); run(b * 9); run(b * 9 + 9, true); path.close(); val k = tint(b); c.drawPath(path, shade(LinearGradient(0f, 0f, W, 0f, intArrayOf(k, op(k), k), null, Shader.TileMode.CLAMP), .30f + .25f * e)) }
        for (k in 0..27) { path.rewind(); run(k); c.drawPath(path, pen(tint(min(2, k / 9)), 1.6f, .25f + .5f * e)) }
        val ink = by(0x35121F, 0xFFF6EE); text(vNow, 750f, 296f, 300f, "lounge", ink, 0, -.03f); text(Units.sU, 750f, 352f, 34f, "lounge", ink, 0, a = .8f)
        val w = text(kwNow, 90f, 640f, 96f, "lounge", ink); text("kW", 104 + w, 640f, 36f, "lounge", ink, a = .8f); text(word, 92f, 682f, 30f, "lounge", ink, a = .8f)
        text(said, 1410f, 640f, 96f, "lounge", ink, 1); text(if (home) "Wh back this slowdown" else "kW peak of this pull", 1410f, 682f, 30f, "lounge", ink, 1, a = .8f)
    }

    // ---- Core: energy streaming out of the middle of the screen, or being pulled back into it

    private val sparks by lazy { kotlin.random.Random(7).let { r -> List(520) { floatArrayOf(r.nextFloat() * 6.2832f, r.nextFloat(), .7f + r.nextFloat() * .6f, r.nextFloat()) } } }
    private fun core() {
        val kw = d.kw; val back = cut(-kw / 10); val part = cut(abs(kw) / if (kw < 0) 60 else 100); val e = part.pow(.7f); val cx = 750f; val cy = 372f; val r0 = 196 + 10 * e; val ph = run / 60
        val a = blend(by(0x2B45E0, 0x3D5BFF), by(0x078A5C, 0x12C98A), back); val b = blend(by(0xD81E8E, 0xFF3FB4), by(0x2FB87F, 0x9DFFCF), back); val deep = by(0xF4F6FD, 0x05060F); val light = by(0x11132B, 0xFFFFFF); fill(shade(RadialGradient(cx, cy, 820f, op(blend(deep, a, (.28f + .4f * e) * by(45, 100) / 100)), op(deep), Shader.TileMode.CLAMP)))
        for (one in sparks) { val (at, off, v, tone) = one; if (tone > .25f + .75f * e) continue; val u = turn(off + ph * if (v > 1) 2 else 1); val r = r0 + 8 + 700 * u * u; val len = (6 + 120 * e * e) * (.35f + u) * v; val t = at + .9f * u; val t2 = t + .0011f * len
            line(cx + r * cos(t), cy + r * sin(t), cx + (r + len) * cos(t2), cy + (r + len) * sin(t2), if (tone < .33f * e) b else if (tone < .7f) a else light, 1.6f + 2.6f * u, cut(u * 8) * (1 - u * .55f) * (.35f + .65f * e), true) }
        flash(130f, 640f, 300f, deep, .85f); flash(1370f, 640f, 300f, deep, .85f)
        // the rings of the reactor, each turning at its own pace; the outer one is the meter
        c.drawCircle(cx, cy, r0, ink(deep)); val third = 2.0944f; val q = turn(ph / 3) * 3 * third; for (k in 0 until 3) { arc(cx, cy, r0 - 34, q + k * third, q + k * third + 1.2f, pen(a, 5f, .8f)); arc(cx, cy, r0 - 46, -q * 2 + k * third, -q * 2 + k * third + .5f, pen(b, 3f, .8f)) }
        c.drawCircle(cx, cy, r0 - 12, pen(light, 16f, .08f)); val z = (-PI / 2).toFloat(); val reach = PI.toFloat() * 1.96f * part; val way = if (kw < 0) -1 else 1
        if (d.on && abs(kw) > 1) { for (k in 0 until 48) arc(cx, cy, r0 - 12, z + way * reach * k / 48, z + way * (reach * (k + 1) / 48 + .012f), pen(blend(a, b, k / 48f), 16f)); val h = z + way * reach; c.drawCircle(cx + (r0 - 12) * cos(h), cy + (r0 - 12) * sin(h), 12f, ink(light)) }
        val soft = by(0x4A4F70, 0xC3C8E6); text(vNow, cx, cy + 46, 170f, "core", light, 0, -.03f); text(Units.sU, cx, cy + 96, 30f, "core", soft, 0)
        val w = text(kwNow, 70f, 632f, 110f, "core", light, gap = -.02f); text("kW", 82 + w, 632f, 38f, "core", soft); text(word, 72f, 676f, 28f, "core", soft); text(if (d.soc == null) "–" else "$socNow%", 1430f, 632f, 110f, "core", light, 1, -.02f); text("Battery", 1430f, 676f, 28f, "core", soft, 1)
    }

    // ---- Track: the whole screen is the meter, flooding yellow over white by day; black and dim at night

    private fun track() {
        val kw = d.kw; val back = home; val hot = kw > 80; val night = d.night; val slant = 190f; val f = cut(abs(kw) / if (back) 60 else 100); val go = turn(road * .24); val e = if (back) W - f * (W + slant) else f * (W + slant) - slant; val white = 0xF5F4F0; val yellow = 0xFFE000; val black = 0x0B0B0B
        val ground = if (night) black else white; val on = if (night) yellow else black; val flood = if (back) (if (night) 0x0E5A2E else 0x3CCB78) else if (hot) (if (night) 0xA10014 else 0xE2001A) else if (night) 0x4A4100 else yellow; val over = if (back) (if (night) 0xD6FFE4 else 0x06301A) else if (hot) 0xFFFFFF else if (night) yellow else black
        fun words(k: Int) { text(vNow, 60f, 560f, 560f, "track", k, gap = -.03f); text(Units.sU.uppercase(), 80f, 662f, 76f, "track", k); text(kwNow, 1420f, 560f, 300f, "track", k, 1, -.02f); text(if (back) "KW BACK IN" else "KW", 1420f, 662f, 76f, "track", k, 1)
            for (i in -7..22) { val x = (i + 1 - go) * 100; poly(ink(k), x, roof + 18, x + 50, roof + 18, x + 60, roof, x + 10, roof) } }
        fill(ink(ground)); if (abs(kw) > 4) for (k in 1..4) { val x = e + (if (back) -1 else 1) * k * 34; val w = 14 - k * 2.6f; poly(ink(flood), x + slant * 2, -H, x + slant * 2 + w, -H, x + w - slant, 2 * H, x - slant, 2 * H) }
        words(on); c.save(); path.rewind(); val far = if (back) 6000f else -3000f; path.moveTo(e + slant * 2, -H); path.lineTo(far, -H); path.lineTo(far, 2 * H); path.lineTo(e - slant, 2 * H); path.close(); c.clipPath(path); fill(ink(flood)); words(over); c.restore()
    }

    // ---- Chrono: a watch dial as wide as the car screen. The hand stands still and the dial turns

    private fun chrono() {
        val kw = d.kw; val back = home; val cream = by(0x14382B, 0xF3EAD6); val brass = by(0x9A6A17, 0xD9A94E); val mint = by(0x12743F, 0x7FDCA4); val soft = by(0x4C5648, 0xCFC6AE); val deep = by(0xE6DCC2, 0x061A14); val cx = 750f; val cy = 1010f
        fill(shade(RadialGradient(cx, 330f, 900f, op(by(0xFBF6E9, 0x17513D)), op(deep), Shader.TileMode.CLAMP))); fun px(r: Float, a: Float) = cx + r * sin(a)
        fun py(r: Float, a: Float) = cy - r * cos(a)
        val each = .0235f * if (Units.mi) 1.6f else 1f; for (k in -40..40) { val a = k * .045f - (d.v * each) % .045f; line(px(330f, a), py(330f, a), px(1300f, a), py(1300f, a), by(0x14382B, 0xFFFFFF), 2f, by(70, 35) / 1000f) } // engraved rays, turning with the speed
        fun ring(r: Float, q: Paint) = arc(cx, cy, r, PI.toFloat(), 2 * PI.toFloat(), q)
        fun band(r: Float, w: Float, lo: Int, hi: Int, now: Float, per: Float, size: Float) { ring(r - w / 2, pen(deep, w, .6f)); ring(r, pen(brass, 3f)); ring(r - w, pen(brass, 2f, .53f))
            for (q in lo..hi) { val a = (q - now) * per; if (abs(a) > 1.25f) continue; val big = q % 10 == 0; val k = if (q < 0) mint else cream; val r1 = r - if (big) 40 else if (q % 5 == 0) 28 else 17; line(px(r - 6, a), py(r - 6, a), px(r1, a), py(r1, a), k, if (big) 7f else 3f, max(.25f, 1 - abs(a) * .6f))
                if (big) { val rt = r - w + 26; c.save(); c.translate(px(rt, a), py(rt, a)); c.rotate(deg(a)); text(abs(q).toString(), 0f, 0f, size * (1 + .28f * exp(-(a / .16f).pow(2))), "chrono", k, 0, a = max(.3f, 1 - abs(a) * .6f)); c.restore() } } }
        band(930f, 146f, 0, if (Units.mi) 110 else 180, d.v, each, 58f); band(752f, 124f, -60, 100, kw, .0215f, 46f)
        // the stretch of dial between zero and now, laid in brass or green
        val z = (-PI / 2).toFloat(); val a0 = (-kw * .0215f).coerceIn(-1.3f, 1.3f); arc(cx, cy, 618f, z + min(a0, 0f), z + max(a0, 0f), pen(if (back) 0x4CC384 else brass, 10f))
        poly(ink(brass), cx - 15, 40f, cx + 15, 40f, cx + 3, 140f, cx - 3, 140f); poly(ink(by(0xD9A94E, 0xFFF3D2)), cx - 4, 46f, cx + 4, 46f, cx + 1, 132f, cx - 1, 132f); val tone = if (back) mint else brass; poly(ink(tone), cx - 10, 398f, cx + 10, 398f, cx, 372f)
        text(vNow, cx, 590f, 200f, "chrono", cream, 0, -.02f); text(Units.sU, cx, 640f, 32f, "chrono", soft, 0); text(if (back) "kW going back in" else "kW used", cx, 700f, 30f, "chrono", tone, 0)
        // the small dials: battery on the left, this pull or slowdown on the right
        fun small(x: Float, u: Float, label: String, v: String, k: Int) { val y = 600f; c.drawCircle(x, y, 92f, ink(deep)); c.drawCircle(x, y, 92f, pen(brass, 3f)); for (i in 0..20) { val a = mix(-2.2f, 2.2f, i / 20f); val r = if (i % 5 == 0) 68 else 76; line(x + 84 * sin(a), y - 84 * cos(a), x + r * sin(a), y - r * cos(a), cream, if (i % 5 == 0) 4f else 2f, .85f) }
            text(v, x, y + 48, 32f, "chrono", cream, 0); text(label, x, y + 70, 21f, "chrono", soft, 0); val a = mix(-2.2f, 2.2f, cut(u)); fun hx(r: Int, o: Float) = x + r * sin(a + o)
            fun hy(r: Int, o: Float) = y - r * cos(a + o)
            poly(ink(k), hx(74, 0f), hy(74, 0f), hx(9, 1.57f), hy(9, 1.57f), hx(16, 3.14f), hy(16, 3.14f), hx(9, -1.57f), hy(9, -1.57f)); c.drawCircle(x, y, 7f, ink(cream)) }
        small(122f, ((d.soc ?: 0.0) / 100).toFloat(), "battery", if (d.soc == null) "–" else "$socNow%", brass); small(1378f, if (back) d.back / 60 else d.top / 100, if (back) "Wh back" else "peak kW", said, if (back) 0x4CC384 else brass)
    }

    // ---- Roadster: three black dials in thin bright rings, as in a small open two-seater; power in the middle, where its rev counter is

    /** Both needle dials start straight down and end pointing right; the quarter left over holds the figure. */
    private fun way(u: Float) = (PI / 2 + PI * 1.5 * u).toFloat()
    private fun ringed(x: Float, y: Float, r: Float) {
        c.drawCircle(x, y + 10, r + 7, ink(0, .28f)); c.drawCircle(x, y, r, shade(sweep(x, y, intArrayOf(0xF7F8F9, 0x7C8085, 0xD9DCDF, 0x3E4145, 0x8F9398, 0xFFFFFF, 0x6A6E73, 0xE6E8EA, 0x34373A, 0xA9ADB2, 0xF7F8F9), null)))
        c.drawCircle(x, y, r - 11, ink(0x050506)); c.drawCircle(x, y, r - 14, shade(RadialGradient(x, y - r * .5f, r * 1.5f, op(0x1D1E21), op(0x08080A), Shader.TileMode.CLAMP)))
    }
    /** Marks, figures, the stretch from [zero] to the needle, and the needle with the blur it leaves; [ago] = where it stood a moment before. */
    private fun sweepDial(x: Float, y: Float, r: Float, lo: Int, hi: Int, step: Int, fine: Int, red: Float, size: Float, zero: Float, now: Float, ago: Float, tone: Int, mark: Float?) {
        fun u(q: Float) = (q - lo) / (hi - lo)
        val rim = r * .9f; val pale = 0xF2F1EC; val hot = 0xFF3B30; fun lit(u: Float) = if (age > 2.4f) 1f else cut((age / 1.05f - u) * 7) // starting up, the marks light as the needle passes
        arc(x, y, rim, way(0f), way(cut(age / 1.05f)), pen(0xB9BABD, 2.5f)); if (red < hi && age > 1.05f) arc(x, y, rim - r * .03f, way(u(red)), way(1f), pen(0xD3202A, r * .045f))
        for (i in 0..(hi - lo) / step * fine) { val q = lo + i * step / fine.toFloat(); val main = i % fine == 0; val a = way(u(q)); val k = if (q >= red) hot else if (q < 0) 0x7FE0A6 else pale; val r0 = rim - r * if (main) .11f else .055f; val on = lit(u(q)); if (on <= 0) continue
            line(x + r0 * cos(a), y + r0 * sin(a), x + rim * cos(a), y + rim * sin(a), k, if (main) r * .02f else r * .009f, on * if (main) 1f else .75f)
            if (main) { val near = exp(-((q - now) / (step * .55f)).pow(2)); val s = size * (1 + .16f * near); text(n(q), x + r * .665f * cos(a), y + r * .665f * sin(a) + s * .36f, s, "dial", k, 0, -.02f, on * (.78f + .22f * near)) } }
        val a = way(u(now).coerceIn(-.015f, 1.015f)); val z = way(u(zero)); val b = way(u(ago).coerceIn(-.015f, 1.015f)); if (abs(a - z) > .01f) { arc(x, y, r * .955f - 9, min(a, z), max(a, z), pen(tone, r * .035f)); arc(x, y, r * .955f - 9, min(a, z), max(a, z), pen(tone, r * .1f, .22f)) }
        mark?.let { val m = way(u(it)); poly(ink(hot), x + rim * .985f * cos(m), y + rim * .985f * sin(m), x + rim * .9f * cos(m + .035f), y + rim * .9f * sin(m + .035f), x + rim * .9f * cos(m - .035f), y + rim * .9f * sin(m - .035f)) }
        if (abs(a - b) > .004f) { box.set(x - r * .84f, y - r * .84f, x + r * .84f, y + r * .84f); for (k in 1..5) c.drawArc(box, deg(a), deg((b - a) * k / 5), true, ink(pale, .045f)) }
        fun shape(q: Paint, dx: Float, dy: Float) { val co = cos(a); val si = sin(a); val o = r * .017f; val t = r * .006f; val e = r * .86f; val s = -r * .16f; poly(q, x + s * co - o * si + dx, y + s * si + o * co + dy, x + e * co - t * si + dx, y + e * si + t * co + dy, x + e * co + t * si + dx, y + e * si - t * co + dy, x + s * co + o * si + dx, y + s * si - o * co + dy) }
        shape(ink(0, .5f), 3f, 8f); shape(ink(0xFFFFFF), 0f, 0f); c.drawCircle(x + 2, y + 6, r * .125f, ink(0, .5f)); c.drawCircle(x, y, r * .12f, shade(down(y - r * .12f, y + r * .12f, 0x3A3C40, 0x0C0C0E))); c.drawCircle(x, y, r * .12f, pen(0x4A4D52, 2f))
    }
    private fun roadster() {
        // the cowl over the dials, sewn in red; pale by day like the bar below, dark at night
        fill(ink(by(0xF3F1EE, 0x111114))); box.set(-330f, 14f, 1830f, 1500f); path.rewind(); path.arcTo(box, 180f, 180f); path.lineTo(1830f, 6000f); path.lineTo(-330f, 6000f); path.close(); c.drawPath(path, ink(by(0xDFDBD6, 0x09090B)))
        for (k in 0 until 150) { val t = (PI + PI * (k + .5) / 150).toFloat(); val x = 750 + 1080 * cos(t); val y = 757 + 743 * sin(t); val s = cos(t) * -.69f; line(x - 7, y + 20 - 7 * s, x + 7, y + 24 + 7 * s, by(0xC22A33, 0xA31D27), 4.5f, round = true) }
        // starting up, the needles run to the end and back
        val boot = if (age < 2.1f) sin(PI.toFloat() * age / 2.1f).pow(2) else 0f; val pale = 0xF2F1EC; val soft = 0xA9ABB0; val green = 0x35D07F; val big = Cars.now.motorKw > 60; val lo = if (big) -60 else -30; val hi = if (big) 100 else 60; val red = (Cars.now.motorKw * .9).toFloat()
        val vMax = most.toFloat(); val v = max(d.v, vMax * boot); val sx = 1264f; val sy = 440f
        ringed(sx, sy, 232f); sweepDial(sx, sy, 232f, 0, most, 20, 4, 999f, 34f, 0f, v, max(vAgo(5), if (boot > 0) v else 0f), pale, null); text(Units.sU, sx + 92, sy + 112, 34f, "dial", soft, 0)
        // left: battery warmth on top, trip, speed and range in the middle, battery level below
        val lx = 236f; val ly = 440f; ringed(lx, ly, 232f); val show = cut((age - .5f) / .6f)
        fun bow(up: Boolean, u: Float?, cold: Float, warm: Float) { val r = 192f; fun at(q: Float) = if (up) (PI * (1.24 + .52 * q)).toFloat() else (PI * (.76 - .52 * q)).toFloat()
            arc(lx, ly, r, min(at(0f), at(1f)), max(at(0f), at(1f)), pen(0x6E7075, 3f)); if (cold > 0) arc(lx, ly, r - 6, min(at(0f), at(cold)), max(at(0f), at(cold)), pen(if (up) 0x3E7BFF else 0xD3202A, 12f)); if (warm < 1) arc(lx, ly, r - 6, at(warm), at(1f), pen(0xD3202A, 12f))
            for (i in 0..8) { val a = at(i / 8f); val r0 = r - if (i % 4 == 0) 24 else 14; line(lx + r0 * cos(a), ly + r0 * sin(a), lx + r * cos(a), ly + r * sin(a), pale, if (i % 4 == 0) 5f else 2.5f) }
            if (u != null) { val a = at(cut(u) * show); line(lx + 146 * cos(a), ly + 146 * sin(a), lx + 200 * cos(a), ly + 200 * sin(a), 0xFFFFFF, 9f, round = true) } }
        bow(true, d.warm?.let { it / 60f }, 1 / 6f, .75f); bow(false, d.soc?.let { (it / 100).toFloat() }, .1f, 1f)
        text(d.warm?.let { "Battery ${Units.t(it.toDouble()).roundToInt()}°" } ?: "Battery –", lx, ly - 112, 28f, "dial", soft, 0, a = show); text("Trip", lx - 128, ly - 62, 29f, "dial", soft, a = show); text("%.1f %s".format(java.util.Locale.US, d.trip, Units.dU), lx + 128, ly - 62, 32f, "dial", pale, 1, a = show); line(lx - 132, ly - 44, lx + 132, ly - 44, 0x55575C, 2f, show)
        val w = text(vNow, lx - (if (vNow.length > 2) 22 else 30), ly + 52, 112f, "dial", 0xFFFFFF, 0, -.03f, show); text(Units.sU, lx - (if (vNow.length > 2) 22 else 30) + w / 2 + 8, ly + 52, 30f, "dial", soft, a = show)
        line(lx - 132, ly + 70, lx + 132, ly + 70, 0x55575C, 2f, show); text("Range", lx - 128, ly + 104, 29f, "dial", soft, a = show); text(d.range ?: "–", lx + 128, ly + 104, 32f, "dial", pale, 1, a = show); text(if (d.soc == null) "–" else "$socNow%", lx, ly + 150, 36f, "dial", pale, 0, a = show)
        // the middle one stands in front
        val cx = 750f; val cy = 359f; val r = 325f; val kw = mix(d.kw, hi.toFloat(), boot); val tone = if (kw < 0) green else if (kw >= red) 0xFF3B30 else 0xFFB23E; ringed(cx, cy, r); sweepDial(cx, cy, r, lo, hi, if (big) 20 else 10, if (big) 4 else 2, red, 50f, 0f, kw, if (boot > 0) kw else kwAgo(5), tone, if (!home && d.top > 6 && boot == 0f) min(d.top, hi.toFloat()) else null)
        text(kwNow, cx + 122, cy + 150, 104f, "dial", if (home) green else 0xFFFFFF, 0, -.03f, show); text(if (home) "kW back" else "kW", cx + 122, cy + 186, 32f, "dial", soft, 0, a = show); text(if (home) "$said Wh" else "peak $said", cx + 122, cy + 224, 27f, "dial", soft, 0, a = show)
    }

    // ---- Five dials: a row of flat round instruments standing in front of each other, the big one in the middle; white faces by day, black at night

    /** A flat face; [side] −1 or 1 when its neighbour stands in front of it on the other side. */
    private fun face(x: Float, y: Float, r: Float) { c.drawCircle(x, y + 8, r + 14, shade(RadialGradient(x, y + 8, r + 14, intArrayOf(op(0, .45f), op(0, .45f), 0), floatArrayOf(0f, .93f, 1f), Shader.TileMode.CLAMP))); c.drawCircle(x, y, r, ink(by(0x2B2D31, 0x3A3D42))); c.drawCircle(x, y, r - 5, ink(by(0xFCFCFA, 0x08090A))) }
    private fun tube(x: Float, y: Float, r: Float, from: Float, to: Float, lo: Int, hi: Int, step: Int, fine: Int, now: Float, size: Float, red: Float = 9999f, big: Boolean = false) {
        val k = by(0x141518, 0xF7F7F5); fun at(q: Float) = mix(from, to, cut((q - lo) / (hi - lo)))
        for (i in 0..(hi - lo) / step * fine) { val q = lo + i * step / fine.toFloat(); val main = i % fine == 0; val a = at(q); val r1 = r * .93f; val r0 = r1 - r * (if (main) .1f else .05f); val hue = if (q >= red) 0xE0202B else if (q < 0) by(0x0C8A4B, 0x3FDD8C) else k
            line(x + r0 * cos(a), y + r0 * sin(a), x + r1 * cos(a), y + r1 * sin(a), hue, r * if (main) .022f else .01f); if (main) text(n(q), x + r * .69f * cos(a), y + r * .69f * sin(a) + size * .36f, size, "five", hue, 0) }
        val a = at(now); val o = r * .02f; val e = r * .88f; val co = cos(a); val si = sin(a); for ((dx, q) in listOf(4f to ink(0, .25f), 0f to null)) poly(q ?: ink(0xE0202B), x - o * si + dx, y + o * co + dx * 2, x + e * co - o * .4f * si + dx, y + e * si + o * .4f * co + dx * 2, x + e * co + o * .4f * si + dx, y + e * si - o * .4f * co + dx * 2, x + o * si + dx, y - o * co + dx * 2)
        c.drawCircle(x, y, r * if (big) .13f else .16f, ink(by(0x1B1C1F, 0x1E2023))); c.drawCircle(x, y, r * .05f, ink(by(0x3A3C41, 0x3A3D42)))
    }
    private fun five() {
        fill(shade(down(0f, H, by(0xEEF0F2, 0x1A1C1F), by(0xD5D9DD, 0x0C0D0E)))); val k = by(0x141518, 0xF7F7F5); val soft = by(0x55595F, 0xA7ABB1); val green = by(0x0C8A4B, 0x3FDD8C)
        // starting up, the four small ones slide out from behind the big one, then every needle makes its round
        val o1 = ease(age / .8f); val o2 = ease((age - .25f) / .9f); val boot = if (age in .9f..2.7f) sin(PI.toFloat() * (age - .9f) / 1.8f).pow(2) else 0f; val y = 366f; val x1 = 366 * o1; val x2 = x1 + 238 * o2; val pi = PI.toFloat()
        // far left the battery's warmth, far right its level
        val b = 142f; val fl = 750 - x2; face(fl, y + 34, b); tube(fl, y + 34, b, pi * .76f, pi * 1.46f, 0, 60, 20, 4, max(d.warm?.toFloat() ?: 0f, 60 * boot), 27f, 45f); text(d.warm?.let { "${Units.t(it.toDouble()).roundToInt()}°" } ?: "–", fl - 14, y + 34 + 108, 34f, "five", k, 0); text("Battery", fl - 14, y + 34 + 74, 24f, "five", soft, 0)
        val fr = 750 + x2; face(fr, y + 34, b); tube(fr, y + 34, b, pi * .24f, -pi * .44f, 0, 100, 50, 5, max(d.soc?.toFloat() ?: 0f, 100 * boot), 27f); text(if (d.soc == null) "–" else "$socNow%", fr + 14, y + 34 + 108, 34f, "five", k, 0); text("Charge", fr + 14, y + 34 + 74, 24f, "five", soft, 0)
        // left speed, right the drive in figures
        val m = 200f; val il = 750 - x1; face(il, y + 14, m); tube(il, y + 14, m, pi * .54f, pi * 1.53f, 0, most, if (Units.mi) 20 else 40, if (Units.mi) 4 else 8, max(d.v, most * boot), 35f); text(Units.sU, il + 4, y + 14 - 48, 26f, "five", soft, 0)
        val ir = 750 + x1; face(ir, y + 14, m); val s = cut(age - 1); val tx = ir + 32; for ((i, w) in listOf("Range" to (d.range ?: "–"), "Trip" to "%.1f %s".format(java.util.Locale.US, d.trip, Units.dU), (if (home) "Saved" else "Peak") to "$said ${if (home) "Wh" else "kW"}").withIndex()) { val ty = y - 72 + i * 84; text(w.first, tx, ty, 26f, "five", soft, 0, a = s); text(w.second, tx, ty + 38, 40f, "five", if (i == 2 && home) green else k, 0, a = s); if (i < 2) line(tx - 80, ty + 54, tx + 80, ty + 54, soft, 1.5f, .5f * s) }
        // the big one: power, a wash of colour from zero to the needle, and the speed in figures
        val r = 318f; val cars = Cars.now.motorKw > 60; val lo = if (cars) -60 else -30; val hi = if (cars) 100 else 60; val a0 = pi * .78f; val a1 = pi * 2.22f; val kw = mix(d.kw, hi.toFloat(), boot); fun at(q: Float) = mix(a0, a1, cut((q - lo) / (hi - lo)))
        face(750f, y, r); box.set(750 - r * .93f, y - r * .93f, 750 + r * .93f, y + r * .93f); val z = at(0f); val hue = if (kw < 0) 0x1FB868 else by(0xFFC21A, 0xE0202B); c.drawArc(box, deg(z), deg(at(kw) - z), true, shade(RadialGradient(750f, y, r * .93f, intArrayOf(op(hue, 0f), op(hue, .1f), op(hue, .75f)), floatArrayOf(.2f, .5f, 1f), Shader.TileMode.CLAMP)))
        text(vNow, 750f, y + 196, 142f, "five", k, 0, -.01f); text(Units.sU, 750f, y + 236, 30f, "five", soft, 0)
        tube(750f, y, r, a0, a1, lo, hi, if (cars) 20 else 10, if (cars) 4 else 2, kw, 52f, (Cars.now.motorKw * .9).toFloat(), true)
        text(if (home) "$kwNow kW back in" else "$kwNow kW", 750f, y + 280, 36f, "five", if (home) green else k, 0)
    }

    // ---- Hexagon: a wedge-shaped fighter of a dash. Blades stand along a hexagon, and the tunnel behind it rushes past with the speed

    private val hexagon by lazy { PathMeasure(Path().apply { moveTo(500f, 655f); lineTo(330f, 365f); lineTo(500f, 75f); lineTo(1000f, 75f); lineTo(1170f, 365f); lineTo(1000f, 655f) }, false) }
    private val pos = FloatArray(2); private val tan = FloatArray(2)
    private fun hexagon() {
        val kw = d.kw; val ground = by(0xE9EAE6, 0x070806); val ink = by(0x14160F, 0xF6F8EE); val soft = by(0x55594C, 0x9DA392); val fire = by(0xE85400, 0xFF6A00); val lime = by(0x4F9400, 0xA6F500); val back = home; val hot = if (back) lime else fire; val cars = Cars.now.motorKw > 60; val lo = if (cars) -60 else -30; val hi = if (cars) 100 else 60
        fill(ink(ground)); val e = cut(abs(kw) / if (kw < 0) -lo.toFloat() else hi.toFloat()); val go = turn(road * .05)
        // the tunnel: hexagons rushing out of the middle
        fun six(s: Float) { path.rewind(); for ((i, v) in HEX.withIndex()) { val x = 750 + v.first * s; val y = 365 + v.second * s; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }; path.close() }
        for (i in 0 until 9) { val u = (i + go) / 9; val s = .12f + 2.9f * u.pow(2.4f); six(s); c.drawPath(path, pen(blend(soft, hot, .2f + .8f * e), 2 + 12 * u * u, (.1f + .3f * e) * cut(u * 5) * (1.15f - u))) }
        for ((x, y) in HEX) { val a = 1f; line(750 + x * .5f, 365 + y * .5f, 750 + x * 4, 365 + y * 4, soft, 2f, .16f * a) }
        // the blades fly in one after another when it starts, run up to full and settle
        val m = hexagon; val count = 64; val boot = if (age in .8f..2.4f) sin(PI.toFloat() * (age - .8f) / 1.6f).pow(2) else 0f; val val0 = mix(kw, hi.toFloat(), boot); val red = Cars.now.motorKw * .9
        path.rewind(); six(1.02f); c.drawPath(path, ink(ground, .82f))
        for (k in 0 until count) { val u = (k + .5f) / count; val q = lo + u * (hi - lo); m.getPosTan(m.length * u, pos, tan); val nx = tan[1]; val ny = -tan[0]; val come = ease((age - u * .55f) / .4f); if (come <= 0) continue; val lit = if (q < 0) val0 < q else val0 > q && val0 > 0; val was = !lit && boot == 0f && (if (q < 0) kwAgo(12) < q else kwAgo(12) > q)
            val near = exp(-((q - val0) / 7).pow(2)) * cut(abs(val0) / 10); val hue = if (q < 0) lime else if (q >= red) 0xE4002B else fire; val high = (if (lit) 54f else 40f) + 20 * near; val far = (1 - come) * 260; val px = pos[0] + nx * far; val py = pos[1] + ny * far; val tx = tan[0]; val ty = tan[1]
            poly(ink(hue, come * if (lit) 1f else if (was) .5f else .17f), px - tx * 8, py - ty * 8, px + tx * 6, py + ty * 6, px + tx * 20 + nx * high, py + ty * 20 + ny * high, px + tx * 6 + nx * high, py + ty * 6 + ny * high) }
        val ready = cut((age - .7f) / .4f); for (q in lo..hi step if (cars) 20 else 10) { m.getPosTan(m.length * (q - lo) / (hi - lo), pos, tan); val x = pos[0] - tan[1] * 42; val y = pos[1] + tan[0] * 42; text(n(q.toFloat()), x, y + 13, 36f, "hex", if (q < 0) lime else if (q >= red) 0xE4002B else ink, 0, a = ready) }
        text(vNow, 742f, 446f, 270f, "hex", ink, 0, -.03f, ready); text(Units.sU.uppercase(), 750f, 500f, 40f, "hex", soft, 0, .08f, ready)
        text(if (back) "$kwNow KW BACK" else "$kwNow KW OUT", 750f, 590f, 58f, "hex", hot, 0, a = ready); text(if (back) "$said WH SAVED" else "PEAK $said", 750f, 632f, 30f, "hex", soft, 0, .04f, ready)
        // battery as a stack of slats, range and trip at the other side
        for (i in 0 until 10) { val y = 560 - i * 30f; val x = 62 + i * -1f; val on = (d.soc ?: 0.0) > i * 10 + 2; val l = 150 - abs(i - 4.5f) * 9; poly(ink(if (i < 2 && on) fire else if (on) lime else soft, (if (on) 1f else .22f) * cut((age - i * .06f) / .3f)), x, y, x + l, y, x + l + 14, y - 21, x + 14, y - 21) }
        text(if (d.soc == null) "–" else "$socNow%", 58f, 636f, 72f, "hex", ink, a = ready); text("BATTERY", 58f, 676f, 28f, "hex", soft, gap = .04f, a = ready)
        text(d.range ?: "–", 1444f, 636f, 62f, "hex", ink, 1, a = ready); text("RANGE", 1444f, 676f, 28f, "hex", soft, 1, .04f, ready); text("%.1f %s".format(java.util.Locale.US, d.trip, Units.dU), 1444f, 500f, 46f, "hex", ink, 1, a = ready); text("TRIP", 1444f, 536f, 28f, "hex", soft, 1, .04f, ready)
    }

    // ---- Twin arcs: two open brackets facing each other, speed left and power right, and a lane between them that runs with the energy

    private fun bracket(m: Float) = PathMeasure(Path().apply { fun x(q: Float) = 750 + m * (750 - q)
        moveTo(x(430f), 610f); lineTo(x(236f), 610f); quadTo(x(196f), 610f, x(172f), 578f); lineTo(x(84f), 452f); quadTo(x(62f), 420f, x(80f), 386f); lineTo(x(166f), 222f); quadTo(x(186f), 184f, x(228f), 184f); lineTo(x(420f), 184f) }, false)
    private val arcL by lazy { bracket(-1f) }; private val arcR by lazy { bracket(1f) }
    private fun arcs() {
        val kw = d.kw; val back = home; val cars = Cars.now.motorKw > 60; val lo = if (cars) -60 else -30; val hi = if (cars) 100 else 60; val ink = by(0x10151F, 0xFFFFFF); val soft = by(0x4E5869, 0x9BA6B8); val sky = by(0x1787D8, 0x4DB8FF); val deep = by(0x1B3FA8, 0x2E5BFF); val red = by(0xD91E2E, 0xFF3344); val e = cut(abs(kw) / if (kw < 0) -lo.toFloat() else hi.toFloat())
        fill(shade(RadialGradient(750f, 300f, 1000f, op(by(0xFAFBFD, 0x141C2C)), op(by(0xDDE3EB, 0x05070C)), Shader.TileMode.CLAMP)))
        // the lane, its arrows running away under power and home when slowing
        val tone = if (back) sky else red; val vy = 168f; fun y(z: Float) = vy + 470 / z
        val open = ease((age - .3f) / .9f); poly(shade(down(vy, y(1f), by(0xDDE3EB, 0x05070C), if (d.night) blend(0x101826, tone, .35f * e) else blend(0xCBD3DE, tone, .3f * e)), open), 744f, vy, 756f, vy, 750 + 215f, y(1f), 750 - 215f, y(1f))
        for (s in intArrayOf(-1, 1)) line(750f + s * 6, vy, 750f + s * 215, y(1f), blend(soft, tone, e), 4f, .8f * open, true)
        val ph = turn(run / 40); for (i in 0 until 7) { val z = (if (back) 1.3f else 1.05f) + 9 * ((i + ph) / 7).pow(2.2f); val w = 120 / z; val yy = y(z); val h = 62 / z; val t = 26 / z; val tip = if (back) h else -h; poly(ink(tone, open * (.15f + .85f * e) * cut((10 - z) / 5) * cut((z - (if (back) 1.25f else 1f)) * 6)), 750 - w, yy, 750f, yy + tip, 750 + w, yy, 750 + w, yy + t, 750f, yy + tip + t, 750 - w, yy + t) }
        // the brackets: a track, marks, and light from zero to now with a bright end
        val boot = if (age < 2.2f) sin(PI.toFloat() * age / 2.2f).pow(2) else 0f; val cuts = cut(age / .8f)
        fun side(m: PathMeasure, u0: Float, u1: Float, marks: Int, major: Int, label: (Int) -> String, k0: Int, k1: Int, x0: Float, x1: Float, out: Float) {
            path.rewind(); m.getSegment(0f, m.length * cuts, path, true); c.drawPath(path, pen(by(0xBAC4D2, 0x232C3C), 24f)); val a = min(u0, u1); val b = max(u0, u1)
            if (b - a > .002f) { val s = LinearGradient(0f, if (u1 >= u0) 610f else 400f, 0f, if (u1 >= u0) 184f else 610f, op(k0), op(k1), Shader.TileMode.CLAMP); path.rewind(); m.getSegment(m.length * a, m.length * b, path, true); shade(s, .22f).apply { style = Paint.Style.STROKE; strokeWidth = 52f; strokeCap = Paint.Cap.BUTT }; c.drawPath(path, p); shade(s).apply { style = Paint.Style.STROKE; strokeWidth = 24f; strokeCap = Paint.Cap.BUTT }; c.drawPath(path, p) }
            m.getPosTan(m.length * u1.coerceIn(0f, 1f), pos, tan); line(pos[0] - tan[1] * 24, pos[1] + tan[0] * 24, pos[0] + tan[1] * 24, pos[1] - tan[0] * 24, ink, 7f, cuts)
            for (i in 0..marks) { val u = i / marks.toFloat(); if (u > cuts) continue; m.getPosTan(m.length * u, pos, tan); val nx = -tan[1] * out; val ny = tan[0] * out; val main = i % major == 0; val l = if (main) 38 else 30; line(pos[0] + nx * 20, pos[1] + ny * 20, pos[0] + nx * l, pos[1] + ny * l, soft, if (main) 4f else 2f); if (main) text(label(i), pos[0] + nx * 62, pos[1] + ny * 58 + 10, 28f, "arcs", ink, 0) }
        }
        val top = most.toFloat(); side(arcL, 0f, cut(max(d.v / top, boot)), most / 10, 4, { "${it * 10}" }, deep, sky, 0f, 0f, 1f)
        val z = -lo / (hi - lo).toFloat(); val now = mix(kw, hi.toFloat(), boot); val unit = if (cars) 10 else 5; side(arcR, z, cut((now - lo) / (hi - lo)), (hi - lo) / unit, if (cars) 4 else 3, { abs(lo + it * unit).toString() }, if (now < 0) deep else blend(deep, red, .55f), if (now < 0) sky else red, 0f, 0f, -1f)
        text(vNow, 330f, 446f, 188f, "arcs", ink, 0, -.03f); text(Units.sU, 330f, 496f, 34f, "arcs", soft, 0); text(kwNow, 1170f, 446f, 188f, "arcs", ink, 0, -.03f); text(if (back) "kW going back in" else "kW used", 1170f, 496f, 34f, "arcs", if (back) sky else soft, 0)
        // under it all, in one line
        val s = cut(age - .6f); val facts = listOf("Battery" to if (d.soc == null) "–" else "$socNow%", "Range" to (d.range ?: "–"), "Trip" to "%.1f %s".format(java.util.Locale.US, d.trip, Units.dU), (if (back) "Saved" else "Peak") to "$said ${if (back) "Wh" else "kW"}")
        for ((i, f) in facts.withIndex()) { val x = 240 + i * 340f; txt.typeface = face("arcs"); txt.letterSpacing = 0f; txt.textSize = 28f; val a = txt.measureText(f.first) + 12; txt.textSize = 38f; val x0 = x - (a + txt.measureText(f.second)) / 2; text(f.first, x0, 690f, 28f, "arcs", soft, a = s); text(f.second, x0 + a, 690f, 38f, "arcs", ink, a = s) }
    }

    companion object {
        private const val W = 1500f; private const val H = 718f; private const val PAST = 640; private const val STEPS = 97
        private val HEX = listOf(-250f to 290f, -420f to 0f, -250f to -290f, 250f to -290f, 420f to 0f, 250f to 290f)
        private const val A0 = 2.6389f; private const val A1 = 6.7858f // 7 to 5 o'clock
        private val SEG = mapOf('0' to "abcdef", '1' to "bc", '2' to "abged", '3' to "abgcd", '4' to "fgbc", '5' to "afgcd", '6' to "afgedc", '7' to "abc", '8' to "abcdefg", '9' to "abcdfg", '–' to "g")
        /** Where each of [n] drums stands (3.5 = halfway from 3 to 4): they rest on a figure and only turn near the change. */
        fun drumsAt(v: Double, n: Int) = FloatArray(n) { k -> val unit = 10.0.pow(n - 1 - k); fun settle(x: Double) = ((x - .35) / .3).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
            val f = v / unit % 10; val whole = floor(f + 1e-9); val left = v % 1; val turning = k == n - 1 || floor(v % unit + 1e-9) == unit - 1
            (whole + if (turning) settle(left) else 0.0).toFloat() }
    }
}
