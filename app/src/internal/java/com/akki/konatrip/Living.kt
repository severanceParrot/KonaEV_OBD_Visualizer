package com.akki.konatrip

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * The Drive page: one scene that follows what the car does. Parked, the Kona stands in front of you; when it comes on its lights light up and the
 * camera swings round behind it; then the road runs at the real speed under a sky for the hour, with light streaming ahead for power spent and back for
 * power regained, and the body turns to glass when the battery works hard. A tap goes on to the X-ray, the range map and the last drive's route,
 * which also comes up by itself when a drive ends.
 *
 * The car is pictures ([tools/kona-render/scene.py]); everything around it is drawn in the same space, by the camera the pictures were taken with.
 * World: metres, the car at 0, driving towards −y, x to its right as −x, z up.
 */
class Living(private val art: CarArt, private val assets: AssetManager) {
    private enum class View { ROAD, XRAY, MAP, ROUTE }
    private lateinit var c: Canvas; private lateinit var d: CarFacts
    private var view = View.ROAD; private var from = View.ROAD; private var turned = 9f // the view, the one before, and how long ago it changed
    private var on = false; private var up = 0f // whether the car answers, and how many seconds it has
    private var clock = 0f; private var f = 0f; private var f0 = 0f; private var f1 = 0f; private var ft = 1f // the camera: where on its flight, between which stops
    private var lit = 0f; private var there = 0f; private var strain = 0f; private var glass = 0f; private var road = 0f // lights, how far the car has faded in, effort, glass, metres of road passed
    private var reach = 0.0; private var drawn = 0f; private var mx = 0f; private var my = 0f // the range as shown, seconds the route has been drawing itself, the car on the map
    private val rests = View.entries.size
    private val path = Path(); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val box = RectF()

    fun tap() { go(View.entries.let { v -> v[(view.ordinal + 1) % rests].let { if (it == View.ROUTE && d.log.world?.route.isNullOrEmpty()) View.ROAD else it } }) }
    private fun go(v: View) { if (v == view) return; from = view; view = v; turned = 0f; if (v == View.ROUTE) drawn = 0f }

    fun draw(canvas: Canvas, facts: CarFacts, dt: Float, restart: Boolean) {
        c = canvas; d = facts; clock += dt; turned += dt; drawn += dt
        val rolling = art.speed > 8
        if (restart) { view = View.ROAD; from = view; turned = 9f; there = 0f; on = false; up = 0f; lit = 0f; f = 0f; f1 = 0f; ft = 1f; strain = 0f }
        if (d.linked != on) { on = d.linked; if (on) { up = if (rolling) 9f else 0f; go(View.ROAD) } }
        if (restart && on && rolling) { f = CHASE; f1 = CHASE; there = 1f; lit = 1f } // already on the move: no show
        if (on) up += dt; if (on && rolling) up = max(up, 3.2f) // no waiting once it moves
        if (!on && clock > 2 && d.done && view == View.ROAD && f == 0f && turned > 5 && !d.log.world?.route.isNullOrEmpty() && !shownEnd) { shownEnd = true; go(View.ROUTE) }
        if (on) shownEnd = false
        val goal = if (view == View.XRAY) XRAY else if (!on || up < 3.2f) 0f else CHASE
        if (goal != f1) { f0 = f; f1 = goal; ft = 0f }
        if (ft < 1) { ft = min(1f, ft + dt / (.9f + abs(f1 - f0) / 26)); f = if (ft >= 1) f1 else art.mix(f0, f1, art.ease(ft)) }
        fun to(x: Float, goal: Float, s: Float) = x + (goal - x) * (1 - exp(-dt / s))
        there = min(1f, there + dt / 1.1f); lit = to(lit, if (on && up > .7f) 1f else 0f, .18f); road += art.speed / 3.6f * dt
        strain = to(strain, if (f1 == CHASE) cut((abs(art.power) - 24) / 36) else 0f, .45f); glass = to(glass, if (view == View.XRAY && f == XRAY) 1f else 0f, .35f)

        val flat = view == View.MAP || view == View.ROUTE; val was = from == View.MAP || from == View.ROUTE; val x = cut(turned / .7f)
        if (!(flat && x >= 1)) solid()
        if (flat || was && x < 1) { val v = if (flat) view else from; val a = if (flat && was) 1f else if (flat) x else 1 - x
            if (a < 1) c.saveLayerAlpha(0f, 0f, art.w, art.foot, (255 * a).roundToInt()); c.drawRect(0f, 0f, art.w, art.foot, ink(art.k.bg)); if (v == View.MAP) map() else route(); if (a < 1) c.restore() }
        words(if (turned < .25f) from else view, if (turned < .25f) 1 - turned / .25f else cut((turned - .3f) / .4f))
    }
    private var shownEnd = false

    // ---- small tools

    private fun cut(x: Float) = x.coerceIn(0f, 1f)
    private fun ink(color: Int, a: Float = 1f): Paint { p.reset(); p.isAntiAlias = true; p.color = color or (0xFF shl 24); p.alpha = (255 * cut(a)).roundToInt(); return p }
    private fun pen(color: Int, w: Float, a: Float = 1f): Paint { ink(color, a).style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; return p }
    private fun shade(s: Shader, a: Float = 1f): Paint { ink(0, a).shader = s; p.isDither = true; return p }
    private fun op(color: Int, a: Float = 1f) = ((255 * cut(a)).toInt() shl 24) or (color and 0xFFFFFF)
    private fun blend(a: Int, b: Int, t: Float): Int { val u = cut(t); fun one(s: Int) = art.mix((a shr s and 255).toFloat(), (b shr s and 255).toFloat(), u).roundToInt() shl s
        return one(16) or one(8) or one(0) }
    private fun down(y0: Float, y1: Float, a: Int, b: Int) = LinearGradient(0f, y0, 0f, y1, a, b, Shader.TileMode.CLAMP)
    private fun glow(x: Float, y: Float, r: Float, color: Int, a: Float) { if (a > .004f && r > 0) c.drawCircle(x, y, r, shade(RadialGradient(x, y, r, intArrayOf(op(color, a), op(color, a * .32f), op(color, 0f)), floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP))) }
    private val dark get() = art.k.bg and 255 < 128
    private val home get() = art.power < -2
    private val energy get() = if (home) art.k.green else art.k.blue

    // ---- the camera

    private var ex = 0f; private var ey = 0f; private var ez = 0f; private val rt = FloatArray(3); private val upv = FloatArray(3); private val bk = FloatArray(3)
    private var cx = 0f; private var cy = 0f; private var cw = 0f; private var px = 0f; private var py = 0f; private var rim = 0f // the picture's middle and width on screen; where the last point fell; the horizon
    private fun aim() {
        val i = if (f <= CHASE) 0 else 1; val t = if (i == 0) f / CHASE else (f - CHASE) / (XRAY - CHASE); val a = POSE[i]; val b = POSE[i + 1]; fun m(k: Int) = art.mix(a[k], b[k], t)
        val az = m(0) * RAD; val el = m(1) * RAD; val dist = m(2); val s = min(1f, art.w / 900)
        bk[0] = sin(az) * cos(el); bk[1] = -cos(az) * cos(el); bk[2] = sin(el); upv[0] = -sin(az) * sin(el); upv[1] = cos(az) * sin(el); upv[2] = cos(el)
        rt[0] = upv[1] * bk[2] - upv[2] * bk[1]; rt[1] = upv[2] * bk[0] - upv[0] * bk[2]; rt[2] = upv[0] * bk[1] - upv[1] * bk[0]
        ex = bk[0] * dist; ey = bk[1] * dist; ez = m(3) + bk[2] * dist
        // speed lets the car run a little ahead of the camera; both ease with the readings
        cw = m(4) * s * (1 - .05f * cut(art.speed / 130)); cx = art.w / 2; cy = m(5) * (if (art.wide) 1f else .86f) + if (art.wide) 0f else 35f
        rim = cy - tan(el) / HALF * cw / 2
    }
    /** Puts a point on the screen ([px], [py]); returns how far it is, under [NEAR] = behind the camera. */
    private fun at(x: Float, y: Float, z: Float): Float {
        val qx = x - ex; val qy = y - ey; val qz = z - ez; val far = -(qx * bk[0] + qy * bk[1] + qz * bk[2]); val k = cw / 2 / HALF / max(far, .01f)
        px = cx + (qx * rt[0] + qy * rt[1] + qz * rt[2]) * k; py = cy - (qx * upv[0] + qy * upv[1] + qz * upv[2]) * k; return far
    }
    private val pts = FloatArray(12)
    /** A patch of ground between [x0]..[x1] across and [y0]..[y1] along, cut off where it passes the camera. */
    private fun ground(x0: Float, x1: Float, y0: Float, y1: Float, q: Paint, x2: Float = x0, x3: Float = x1) {
        fun far(x: Float, y: Float) = -((x - ex) * bk[0] + (y - ey) * bk[1] - ez * bk[2])
        var n = 0; fun put(x: Float, y: Float) { at(x, y, 0f); if (n == 0) path.moveTo(px, py) else path.lineTo(px, py); n++ }
        pts[0] = x0; pts[1] = y0; pts[2] = x2; pts[3] = y1; pts[4] = x3; pts[5] = y1; pts[6] = x1; pts[7] = y0
        path.rewind(); for (i in 0..3) { val ax = pts[i * 2]; val ay = pts[i * 2 + 1]; val j = (i + 1) % 4; val bx = pts[j * 2]; val by = pts[j * 2 + 1]; val a = far(ax, ay) - NEAR; val b = far(bx, by) - NEAR
            if (a >= 0) put(ax, ay); if (a >= 0 != b >= 0) { val t = a / (a - b); put(ax + (bx - ax) * t, ay + (by - ay) * t) } }
        if (n > 2) { path.close(); c.drawPath(path, q) }
    }

    // ---- the pictures

    private val bytes = arrayOfNulls<ByteArray>(XRAY.toInt() + 1); private val slots = arrayOfNulls<Bitmap>(3); @Volatile private var ready = -1; @Volatile private var busy = false; private var shown = -1; private var asked = -1
    /** Flight pictures unpack one at a time as the camera gets there. */
    private fun fly(i: Int): Bitmap? {
        if (!busy && i != asked) { asked = i; busy = true; val into = (0..2).first { it != ready && it != shown }
            art.task { try { val b = bytes[i] ?: art.open("s%02d.webp".format(java.util.Locale.US, i)).use { it.readBytes() }.also { bytes[i] = it }
                slots[into] = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inMutable = true; inBitmap = slots[into] }).let { Coat.on(art.assets, art.dir, "s%02d".format(java.util.Locale.US, i), it) }; ready = into } finally { busy = false } } }
        shown = ready; return slots.getOrNull(shown)
    }
    private fun image(b: Bitmap?, a: Float, tint: Int = 0) {
        if (b == null || a <= 0) return; box.set(cx - cw / 2, cy - cw * .4f, cx + cw / 2, cy + cw * .4f); val q = art.pic; val was = q.colorFilter
        if (tint != 0) q.colorFilter = PorterDuffColorFilter(op(tint), PorterDuff.Mode.MULTIPLY); q.alpha = (255 * cut(a)).roundToInt(); c.drawBitmap(b, null, box, q); q.colorFilter = was
    }

    private fun solid() {
        aim(); val env = cut(f / 26); val k = art.k; c.drawRect(0f, 0f, art.w, art.foot, ink(k.bg))
        if (env > 0) { if (env < 1) c.saveLayerAlpha(0f, 0f, art.w, art.foot, (255 * env).roundToInt()); outside(); if (env < 1) c.restore() }
        else if (dark) glow(cx, cy + cw * .1f, cw * .62f, 0x5A6A86, .30f * lit)
        car()
    }

    /** Sky, ground, road and what stands beside it. */
    private fun outside() {
        val bg = art.k.bg and 0xFFFFFF; val sun = d.log.world?.sun ?: if (dark) -20f else 45f; val low = cut(1 - abs(sun) / 14)
        val zenith = if (dark) blend(0x060913, 0x232A55, low) else blend(0x86B7E8, 0x8FA6D8, low); val edge = if (dark) blend(0x18223A, 0xB5654A, low * .8f) else blend(0xE6F0F7, 0xFFD3A6, low)
        val far = if (dark) blend(0x11151F, 0x3A2A33, low * .7f) else blend(0xDDE4E6, 0xEBDCCB, low)
        if (rim > 0) { c.drawRect(0f, 0f, art.w, rim + 1, shade(down(0f, rim, op(zenith), op(edge))))
            if (dark) for (i in 0 until 70) { val sx = turn(i * .7549f) * art.w; val sy = turn(i * .5698f + .1f) * rim * .8f; c.drawCircle(sx, sy, .8f + turn(i * .27f) * 1.1f, ink(0xFFFFFF, (.25f + .5f * turn(i * .71f)) * (1 - low) * (.8f + .2f * sin(clock * 1.3f + i)))) }
            glow(cx + art.w * .16f, rim + 6 - max(0f, sun) * 5, 130f + 150 * low, if (dark) 0xE07A52 else 0xFFF3D8, if (dark) .5f * low else .85f)
            for (h in 0..1) { path.rewind(); path.moveTo(0f, rim + 2); var x = 0f; while (x <= art.w + 24) { path.lineTo(x, rim - (if (h == 0) 30 else 14) - (sin(x * .0061f + h * 2.1f) * 12 + sin(x * .0173f + h) * 6) * (1.2f - h * .5f)); x += 24 }; path.lineTo(art.w + 24, rim + 2); path.close(); c.drawPath(path, ink(blend(edge, far, .35f + .45f * h).let { if (dark) blend(it, 0x05070C, .55f) else blend(it, 0x8FA3B0, .22f) })) } }
        val top = max(rim, 0f); c.drawRect(0f, top, art.w, art.foot, shade(down(top, max(top + 60, art.h * .92f), op(if (rim > 0) far else bg), op(bg))))

        // the road: we keep left; the other way's lane is on the right
        val tar = if (dark) 0x24272D else 0xC6CACE; val white = if (dark) 0x9BA0A8 else 0xFFFFFF
        ground(-5.4f, 1.95f, 12f, -260f, ink(tar)); for (e in floatArrayOf(1.72f, -5.2f)) ground(e - .06f, e + .06f, 12f, -260f, ink(white, .9f))
        var y = 12 + road % 9 - 9; while (y > -170) { ground(-1.82f, -1.68f, y, y - 3.2f, ink(white, .95f * cut(1.3f + y / 130))); y -= 9 }
        // lamp posts every 30 m, bushes between them, from far to near
        for (i in 7 downTo 0) { val s = i * 30 - road % 30; if (s > -7) for (side in intArrayOf(1, -1)) post(if (side > 0) 3.1f else -6.6f, -s, side) }
        val first = (road / 11).toInt(); for (i in 17 downTo 0) { val n = first + i; val s = i * 11 - road % 11; val side = if (turn(n * .618f) > .5f) 1 else -1; val r = .5f + 1.1f * turn(n * .37f); val bx = if (side > 0) 5.2f + 5 * turn(n * .23f) else -8.8f - 5 * turn(n * .23f)
            if (s < 7) continue; val away = at(bx, -s, r * .7f); if (away < NEAR) continue; val u = r * cw / 2 / HALF / away; val a = cut(1.15f - s / 185) * cut((s - 7) / 9); val leaf = if (dark) 0x161C1C else blend(0x8FA88F, far, s / 190); c.drawOval(px - u, py - u * .8f, px + u, py + u * .8f, ink(leaf, a)); c.drawOval(px - u * .6f, py - u * 1.35f, px + u * .7f, py + u * .3f, ink(leaf, a)) }
        if (dark) for ((y0, r) in listOf(-7f to 4.2f, -15f to 8f)) { val away = at(0f, y0, 0f); val u = r * cw / 2 / HALF / away; c.save(); c.scale(1f, .5f, px, py); glow(px, py, u, 0xFFF2D6, .34f * lit); c.restore() } // the headlights' pool
        if (rim > -80) c.drawRect(0f, top, art.w, top + 70, shade(down(top, top + 70, op(far, .9f), op(far, 0f))))
        light()
    }
    private fun turn(x: Float) = x - kotlin.math.floor(x)
    private fun post(x: Float, y: Float, side: Int) {
        val away = at(x, y, 0f); if (away < NEAR) return; val a = cut(1.15f + y / 200) * cut((-y - 6) / 12); val bx = px; val by = py; val wide = max(1f, .11f * cw / 2 / HALF / away); val pole = if (dark) 0x3A3F48 else 0x9AA3AA
        at(x, y, 5.6f); val tx = px; val ty = py; c.drawLine(bx, by, tx, ty, pen(pole, wide, a)); at(x - side * 1.5f, y, 5.9f); c.drawLine(tx, ty, px, py, pen(pole, wide * .8f, a))
        if (dark) { glow(px, py, 16 * wide + 10, 0xFFD9A0, .75f * a); c.drawCircle(px, py, wide * 1.1f, ink(0xFFF1D8, a)); at(x - side * 2.4f, y, 0f); val u = 2.6f * cw / 2 / HALF / away; c.save(); c.scale(1f, .26f, px, py); glow(px, py, u, 0xFFD9A0, .22f * a); c.restore() }
    }
    /** Power as light on the road: it stretches ahead of the car as you press, and streams back into it as you slow. */
    private fun light() {
        val kw = abs(art.power); if (!on || kw < 1.5f) return; val len = 6 + min(kw, 110f) * .42f; val n = 56; val strong = (.4f + .6f * cut(kw / 60)) * (1 - .75f * glass); val col = if (dark) blend(energy, 0xFFFFFF, .15f) else energy
        for (x in floatArrayOf(-1.22f, 1.22f)) for (i in 0 until n) { val s = i * len / n; val beat = .55f + .45f * cos((s * .9f - art.flow * 1.1f)); val a = strong * (1 - i.toFloat() / n).pow(.7f) * beat; val y = 1.9f - s * 1.0f
            ground(x - .30f, x + .30f, y, y - len / n - .02f, ink(col, a * .22f)); ground(x - .085f, x + .085f, y, y - len / n - .02f, ink(col, a)) }
    }

    /** The Kona: whole, or as glass over its battery and motor. */
    private fun car() {
        val a = art.ease(there); val rest = f == f1 && ft >= 1; val name = when { !rest -> null; f == CHASE -> "chase"; f == XRAY -> "xray"; else -> "front" }
        if (f1 == CHASE) { art.still("chase"); LAYERS.forEach { art.still("chase-$it") } } else if (f1 == XRAY) { art.still("xray"); LAYERS.forEach { art.still("xray-$it") }; art.still("xray-shadow") }
        val body = name?.let { art.still(it) } ?: fly(f.roundToInt()); val clear = when (name) { "chase" -> strain * .85f; "xray" -> glass; else -> 0f }
        if (clear > .01f && name != null) {
            if (name == "xray") image(art.still("xray-shadow"), clear); image(art.still("$name-pack0"), min(1f, clear * 1.3f)); filled(art.still("$name-pack1"), min(1f, clear * 1.3f))
            if (name == "xray") { image(body, 1 - clear); stream(clear); image(art.still("xray-ghost"), clear * .8f) } else { image(body, 1 - clear * .72f); image(art.still("chase-ghost"), clear * .6f) }
        } else image(body, a)
        when (name) {
            "chase", "xray" -> { image(art.still("$name-tail"), max(if (dark) .4f * lit else 0f, art.brake * lit) * (1 - clear * .4f)); if (art.brake * lit > .1f && name == "chase") for (s in intArrayOf(-1, 1)) glow(cx + s * cw * .165f, cy + cw * .005f, cw * .1f, 0xFF2A2A, .42f * art.brake) }
            "front" -> { image(art.still("front-head"), lit * a); val flare = lit * (.5f + 1.1f * exp(-(up - .8f).pow(2) * 6)) * if (dark) 1f else .55f; glow(cx - cw * .352f, cy + cw * .005f, cw * .13f, 0xF4F8FF, .6f * flare); glow(cx - cw * .146f, cy + cw * .06f, cw * .2f, 0xF4F8FF, .75f * flare) }
        }
    }
    /** The battery's lit cells, as many from the back as it is full, coloured by how warm it is. */
    private fun filled(b: Bitmap?, a: Float) {
        val part = ((d.soc ?: return) / 100).toFloat() * if (view == View.XRAY) art.ease(turned / 2.4f - .6f) else 1f; if (part <= 0) return
        val y = 1.16f - part * 2.28f; path.rewind(); at(-3f, y, .3f); path.moveTo(px, py); at(3f, y, .3f); path.lineTo(px, py); at(3f, 4f, .3f); path.lineTo(px, py); at(-3f, 4f, .3f); path.lineTo(px, py); path.close()
        c.save(); if (f == XRAY) c.clipPath(path); image(b, a, warm()); c.restore()
    }
    private fun warm(): Int { val t = d.battC?.let { (it.first + it.second) / 2f } ?: return art.k.green and 0xFFFFFF; val i = WARM.indexOfLast { it.first <= t }.coerceIn(0, WARM.size - 2); val (a, x) = WARM[i]; val (b, y) = WARM[i + 1]; return blend(x, y, (t - a) / (b - a)) }
    /** Energy on its way: out of the cells, up through the inverter to the motor and the front wheels, or back again. */
    private fun stream(a: Float) {
        val kw = abs(art.power); if (!on || kw < .8f) return; val n = 5 + (min(kw, 100f) * .16f).roundToInt(); val col = blend(energy, 0xFFFFFF, .25f)
        val nose = if (Cars.now.art == "tiago") .3f else 0f // the Tiago's front wheels are that much further back
        for ((l, way) in WAYS.withIndex()) for (i in 0 until n) { val u = turn(i.toFloat() / n + art.flow * .035f + l * .13f); val w = u * (way.size / 3 - 1); val j = min(w.toInt(), way.size / 3 - 2); val t = w - j; fun q(k: Int) = art.mix(way[j * 3 + k], way[j * 3 + 3 + k], t).let { if (k == 1) it + nose * cut((1 - it) / 1.9f) else it }
            val away = at(q(0), q(1), q(2)); val r = (.03f + .02f * cut(kw / 60)) * cw / 2 / HALF / away; val e = a * cut(min(u, 1 - u) * 9); glow(px, py, r * 4.2f, energy, .5f * e); c.drawCircle(px, py, r, ink(col, e)) }
    }

    // ---- the maps: north up, distances squeezed towards the edge so that your street and the far end of the charge both fit

    private var ox = 0f; private var oy = 0f; private var size = 0f; private var most = 100f
    private fun spot(x: Float, y: Float) { val r = hypot(x, y); val k = if (r < .001f) 0f else size * asinh(r / NEARBY) / asinh(most / NEARBY) / r; px = ox + x * k; py = oy - y * k }
    private fun trace(a: FloatArray, x0: Float, y0: Float, path: Path) { var pen = false; for (i in 0 until a.size - 1 step 2) { if (a[i].isNaN()) { pen = false; continue }; spot(a[i] - x0, a[i + 1] - y0); if (pen) path.lineTo(px, py) else path.moveTo(px, py); pen = true } }
    private val old = Path(); private var oldAt = -9f // the roads driven before, worked out four times a second rather than on every frame
    /** Kilometres of road left down to 10 %; null while the range isn't known. */
    private val left get() = d.range?.let { r -> d.soc?.let { (r * (it - 10) / it).coerceAtLeast(0.0) } }

    private fun map() {
        val k = art.k; val w = d.log.world; val base = if (art.wide) art.h else art.rows(1); ox = art.w / 2; oy = base / 2 + 14; size = min(base / 2 - 34, art.w / 2 - 40)
        if (w == null || left == null) return
        if (mx == 0f && my == 0f) { mx = w.x; my = w.y } else { mx += (w.x - mx) * .05f; my += (w.y - my) * .05f }
        reach += (left!! - reach) * .04; val apart = hypot(mx, my).toDouble(); val toward = atan2(-my, -mx).toDouble()
        val edge = List(97) { i -> CarFacts.reach(reach, apart, i * PI / 48)?.let { r -> val a = toward + i * PI / 48; (r * cos(a)).toFloat() to (r * sin(a)).toFloat() } }
        most = max(8f, ((reach / 1.4 + apart) / 2).toFloat() * 1.12f)
        val col = if (edge[0] == null) k.amber else k.green; val shape = Path()
        if (edge[0] != null) {
            edge.forEachIndexed { i, q -> spot(q!!.first, q.second); if (i == 0) shape.moveTo(px, py) else shape.lineTo(px, py) }; shape.close(); val beat = .5f + .5f * sin(clock * 1.6f)
            c.drawPath(shape, shade(RadialGradient(ox, oy, size, intArrayOf(op(col, .10f), op(col, .16f), op(col, .42f)), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)))
            for (i in 3 downTo 0) c.drawPath(shape, pen(col, 4f + i * (7 + 2 * beat), if (i == 0) 1f else .10f))
        }
        for (u in listOf(5, 20, 50, 100)) { val km = if (Units.mi) (u * Units.MI).toFloat() else u.toFloat(); if (km > most * .9f) continue; spot(km, 0f); val r = px - ox; c.drawCircle(ox, oy, r, pen(k.mid, 1.5f, .45f)); art.fade = 1f; art.text(c, "$u ${Units.dU}", ox, oy + r - 8, 21f, k.soft, 0) }
        if (clock - oldAt > .25f) { oldAt = clock; old.rewind(); for (l in w.roads) trace(l, mx, my, old) }; c.drawPath(old, pen(if (dark) 0xC9D2E0 else 0x55606C, 2.6f, .55f)) // roads you have driven
        val now = FloatArray(w.route.size * 2) { i -> w.route[i / 2].let { if (i % 2 == 0) it.x else it.y } }; if (!d.done) { path.rewind(); trace(now, mx, my, path); c.drawPath(path, pen(k.blue, 5f)) }
        if (w.toHome) { spot(-mx, -my); glow(px, py, 34f, k.ink, .18f); path.rewind(); path.moveTo(px - 17, py + 1); path.lineTo(px, py - 15); path.lineTo(px + 17, py + 1); path.lineTo(px + 11, py + 1); path.lineTo(px + 11, py + 14); path.lineTo(px - 11, py + 14); path.lineTo(px - 11, py + 1); path.close(); c.drawPath(path, ink(k.ink)) }
        val ring = turn(clock / 2.4f); c.drawCircle(ox, oy, 12 + 40 * ring, pen(k.blue, 3f, .6f * (1 - ring))); c.drawCircle(ox, oy, 12f, ink(0xFFFFFF)); c.drawCircle(ox, oy, 9f, ink(k.blue))
    }

    /** The last drive drawing itself, green where it used little and red where it used a lot, against the drive's own middle. */
    private fun route() {
        val k = art.k; val r = d.log.world?.route.orEmpty(); if (r.size < 2) return; val base = if (art.wide) art.h else art.rows(1); val x0 = r.minOf { it.x }; val x1 = r.maxOf { it.x }; val y0 = r.minOf { it.y }; val y1 = r.maxOf { it.y }
        val room = if (art.wide) art.w - 900 else art.w - 120; val high = base - if (art.wide) 170 else 330; val s = min(room / max(.05f, x1 - x0), high / max(.05f, y1 - y0)); val mid = art.w / 2; val my = base / 2 + if (art.wide) 20 else 90
        fun sx(l: CarFacts.Leg) = mid + (l.x - (x0 + x1) / 2) * s
        fun sy(l: CarFacts.Leg) = my - (l.y - (y0 + y1) / 2) * s
        val order = r.map { it.use }.sorted(); val lo = order[order.size / 10]; val hi = max(order[order.size * 9 / 10], lo + 1); fun tone(u: Float) = ((u - lo) / (hi - lo)).let { if (it < .5f) blend(k.green, k.amber, it * 2) else blend(k.amber, 0xE5392F, it * 2 - 1) }
        val end = art.ease(cut((drawn - .5f) / 3.6f)) * (r.size - 1); path.rewind(); r.forEachIndexed { i, l -> if (i == 0) path.moveTo(sx(l), sy(l)) else path.lineTo(sx(l), sy(l)) }; c.drawPath(path, pen(k.line, 8f))
        fun seg(i: Int, wide: Float, a: Float) { val t = min(1f, end - i); if (t <= 0) return; val p0 = r[i]; val p1 = r[i + 1]; c.drawLine(sx(p0), sy(p0), art.mix(sx(p0), sx(p1), t), art.mix(sy(p0), sy(p1), t), pen(tone(p1.use), wide, a)) }
        for (i in 0 until r.size - 1) seg(i, 26f, .10f); for (i in 0 until r.size - 1) seg(i, 9f, 1f)
        c.drawCircle(sx(r[0]), sy(r[0]), 10f, ink(k.bg)); c.drawCircle(sx(r[0]), sy(r[0]), 10f, pen(k.ink, 4f)); val j = min(end.toInt(), r.size - 2); val t = end - j; val hx = art.mix(sx(r[j]), sx(r[j + 1]), t); val hy = art.mix(sy(r[j]), sy(r[j + 1]), t)
        glow(hx, hy, 46f, tone(r[j + 1].use), .5f); c.drawCircle(hx, hy, 11f, ink(k.ink))
    }

    // ---- the words

    private fun words(v: View, a: Float) {
        val k = art.k; val w = art.w; val right = w - 32 - SIDE; val wide = art.wide; fun say(x: Float) { art.fade = cut(x) }
        if (wide && (v == View.ROAD && f > 0 || v == View.XRAY)) for (side in 0..1) { val x0 = if (side == 0) 0f else w - 540; val g = LinearGradient(if (side == 0) 0f else w, 0f, if (side == 0) 540f else w - 540, 0f, intArrayOf(op(k.bg, .86f * a), op(k.bg, .8f * a), op(k.bg, 0f)), floatArrayOf(0f, if (side == 0) .3f else .66f, 1f), Shader.TileMode.CLAMP); c.drawRect(x0, 0f, x0 + 540, art.foot, shade(g)) }
        /** Lines down the right side, or cards underneath where there is no side. */
        fun list(vararg l: CarArt.Fact, delay: Float = 0f) {
            if (!wide) { say(a); art.facts(c, *l); return }
            l.forEachIndexed { i, q -> val y = 186f + i * 172; val x = art.out((a * 1.6f - i * .2f - delay)); say(x); val dx = 26 * (1 - x); if (i > 0) art.bar(c, right + dx, y - 14, SIDE, 1.5f, k.mid, .5f); art.text(c, q.name, right + dx, y + 26, 25f, k.ink, max = SIDE); art.figure(c, q.v, q.unit, right + dx, y + 90, 64f, color = if (q.warn) k.amber else k.ink, max = SIDE); art.text(c, q.note, right + dx, y + 122, 22f, max = SIDE) }
        }
        /** The view's name, its one big figure and what that is. */
        fun head(name: String, v: String, unit: String, line: String, under: String = "", color: Int = k.ink) { say(a); art.text(c, name, 32f, 60f, 34f, k.ink, bold = true); art.figure(c, v, unit, 32f, 186f, 120f, color = color, max = if (wide) 460f else w - 380); art.text(c, line, 32f, 236f, 29f, k.ink, bold = true, max = 420f); art.text(c, under, 32f, 272f, 25f, max = 400f) }
        val kw = if (on) "${abs(art.power).roundToInt()}" else "–"; fun km(v: Double?) = v?.let { Units.d(it).roundToInt().toString() } ?: "–"
        when (v) {
            View.ROAD -> if (on && up >= 3.6f) { val x = a * cut((up - 3.6f) / .8f); say(x)
                art.text(c, "Drive", 32f, 60f, 34f, k.ink, bold = true); art.figure(c, Units.spd(art.speed.toDouble()).roundToInt().toString(), Units.sU, 32f, 196f, 140f, max = 460f)
                art.text(c, "$kw kW" + if (home) " going back in" else " used", 32f, 250f, 32f, if (on) energy or (0xFF shl 24) else k.soft, bold = true); d.regenLevel?.let { art.text(c, "Regen level $it", 32f, 286f, 27f, k.ink) }; val (n, gain) = art.slower(d); val more = gain?.takeIf { !it.isNaN() }
                list(d.there?.let { CarArt.Fact(it.name, it.pct.roundToInt().toString(), "%", it.low, if (wide) it.note else "") } ?: CarArt.Fact(if (d.toHome) "Battery when you get home" else "Battery if you turn back", d.backSoc?.roundToInt()?.toString() ?: "–", "%", (d.backSoc ?: 99.0) < 20), CarArt.Fact(if (wide) n else "slowing down", more?.let { "+" + Units.d(it).roundToInt() } ?: "–", Units.dU, note = if (wide) "Extra range on this charge" else ""),
                    CarArt.Fact("Range against usual", d.vsKm?.let { Units.d(it).roundToInt() }?.let { if (it > 0) "+$it" else if (it < 0) "−${-it}" else "0" } ?: "–", Units.dU, note = if (wide) d.why?.takeIf { it != "This trip" }?.let { if (it.startsWith("At ")) "Because it's ${it.drop(3)}" else "Because of ${it.replaceFirstChar(Char::lowercase)}" } ?: "" else ""))
            } else { // parked, or just coming to life
                val x = a * cut(there * 2 - 1) * if (on) cut((3.6f - up) / .4f) else 1f; say(x); val count = if (on) art.out(up / 2.2f) else 1f
                art.text(c, "Drive", 32f, 60f, 34f, k.ink, bold = true); art.figure(c, d.soc?.let { (it * count).roundToInt().toString() } ?: "–", "%", 32f, 186f, 120f); art.text(c, if (on) "Ready" else "Waiting for the car", 32f, 236f, 29f, if (on) k.green else k.soft, bold = true)
                val tyres = Cars.now.sendsAll; val t = d.tyres; val low = t?.any { it.low } == true; val ok = t != null && t.none { it.waiting }
                if (wide) { say(x); art.text(c, "Range", right, 212f, 25f, k.ink); art.figure(c, d.range?.let { (Units.d(it) * count).roundToInt().toString() } ?: "–", Units.dU, right, 276f, 64f, max = SIDE); art.bar(c, right, 344f, SIDE, 1.5f, k.mid, .5f)
                    if (tyres) { art.text(c, "Tyres", right, 384f, 25f, k.ink); art.text(c, if (low) "Check" else if (ok) "Good" else "Waiting", right, 446f, 56f, if (low) k.amber else k.ink, bold = true, max = SIDE) }
                    else { art.text(c, "Battery health", right, 384f, 25f, k.ink); art.figure(c, d.soh?.roundToInt()?.toString() ?: "–", "%", right, 446f, 56f, max = SIDE) } }
                else { say(x); art.facts(c, CarArt.Fact("Range", d.range?.let { (Units.d(it) * count).roundToInt().toString() } ?: "–", Units.dU), if (tyres) CarArt.Fact("Tyres", if (low) "Check" else if (ok) "Good" else "–", "", low) else CarArt.Fact("Battery health", d.soh?.roundToInt()?.toString() ?: "–", "%")) } }
            View.XRAY -> { val t = d.battC; val gap = d.gapMv
                head("X-ray", kw, "kW", if (!on) "Nothing is moving" else if (home) "wheels to battery" else "battery to wheels", color = if (on && abs(art.power) > 1) energy or (0xFF shl 24) else k.ink)
                list(CarArt.Fact("Battery temperature", t?.let { Units.t((it.first + it.second) / 2.0).roundToInt().toString() } ?: "–", Units.tU, note = t?.let { val m = (it.first + it.second) / 2; if (m < 12) "Cold: less power and range" else if (m < 38) "Just right" else "Warm" } ?: ""),
                    if (!Cars.now.sendsAll) CarArt.Fact("Battery health", d.soh?.roundToInt()?.toString() ?: "–", "%", note = if (wide) "Of what it held when new" else "") else CarArt.Fact("Motor", d.rpm?.let { abs(it).toString() } ?: "–", "rpm", note = if (wide) "Turns a minute" else ""), CarArt.Fact("Gap between cells", gap?.roundToInt()?.toString() ?: "–", "mV", (gap ?: 0.0) > 60, if (wide) "Smaller is healthier" else "")) }
            View.MAP -> { val world = d.log.world; val back = world?.let { hypot(it.x, it.y) * 1.4 }; val spare = if (left != null && back != null) left!! - back else null; val place = if (world?.toHome == false) "where you set off" else "home"
                if (spare == null) head("Range map", "–", "", if (d.range == null) "Shows once the car answers" else "Shows once the GPS has a fix") else if (spare > 0) head("Range map", km(spare), Units.dU, "you can still drive around", "and then reach $place with 10 %") else head("Range map", km(-spare), Units.dU, "short of $place", "Charge on the way", k.amber)
                list(CarArt.Fact("Range", km(d.range), Units.dU), CarArt.Fact(if (world?.toHome == false) "Back to the start" else "Home", km(back), Units.dU, note = if (wide) "By road, about" else ""), CarArt.Fact("Battery there", d.backSoc?.roundToInt()?.toString() ?: "–", "%", (d.backSoc ?: 99.0) < 20, if (wide) "If you head there now" else "")) }
            View.ROUTE -> { val t = d.trip; head(if (t?.done == false) "This drive so far" else "Last drive", t?.let { Units.d(it.km).let { v -> if (v < 100) "%.1f".format(java.util.Locale.US, v) else "${v.roundToInt()}" } } ?: "–", Units.dU, t?.let { "${it.minutes.roundToInt()} minutes" } ?: "", "Green used least, red most")
                list(CarArt.Fact("Average use", t?.per100?.let { Units.ef(it) } ?: "–", Units.eU), CarArt.Fact("Battery used", t?.pct?.roundToInt()?.toString() ?: "–", "%"), CarArt.Fact("Cost", t?.let { "₹${it.cost.roundToInt()}" } ?: "–")) }
        }
        // what a tap brings, for a few seconds
        say(a * cut((6.5f - turned + if (v == View.ROAD) 3 else 0) / .8f) * if (on && up < 4) 0f else 1f); val next = when (v) { View.ROAD -> "X-ray"; View.XRAY -> "range map"; View.MAP -> if (d.log.world?.route.isNullOrEmpty()) "road" else "route"; View.ROUTE -> "road" }
        if (wide) art.text(c, "Tap for the $next", 32f, art.h - 28, 24f); art.fade = 1f
    }

    companion object {
        const val CHASE = 44f; const val XRAY = 68f // stops on the flight; 0 = in front
        private const val RAD = (PI / 180).toFloat(); private val HALF = tan(13 * RAD); private const val NEAR = 1.3f; private const val SIDE = 330f; private const val NEARBY = 1.6f
        /** Per stop, as in scene.py: direction, height (degrees), distance and what it looks at; then the picture's width and middle on the screen. */
        private val POSE = arrayOf(floatArrayOf(40f, 17f, 11.2f, .62f, 940f, 400f), floatArrayOf(180f, 12f, 10.5f, .75f, 750f, 500f), floatArrayOf(222f, 29f, 11.2f, .5f, 1040f, 392f))
        private val LAYERS = listOf("pack0", "pack1", "ghost", "tail")
        private val WARM = listOf(0f to 0x3B76E0, 14f to 0x1FA3C4, 25f to 0x22B86A, 36f to 0xE0A21C, 46f to 0xE0402F)
        private val WAYS = listOf(floatArrayOf(-.5f, 1f, .4f, -.4f, -.9f, .42f, 0f, -1.12f, .55f, .04f, -1.2f, .8f, .1f, -1.27f, .45f, .72f, -1.27f, .36f), floatArrayOf(.5f, 1f, .4f, .4f, -.9f, .42f, 0f, -1.12f, .55f, .04f, -1.2f, .8f, -.1f, -1.27f, .45f, -.72f, -1.27f, .36f))
    }
}
