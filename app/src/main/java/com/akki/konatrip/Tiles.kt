package com.akki.konatrip

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.PathParser
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One tile on the car screen: a big icon that shows the state ([Glyph]), one value and a short label.
 * Android Auto's grid is meant to show state "through changes in image, icon, or text", so icons change only
 * when a value does. Nothing moves.
 */
data class Tile(val glyph: Glyph, val value: String, val label: String)

/** Which icon, and its state: [level] 0..1 (battery fill, gauge needle), [wheel] 0..3 lit on the car (FL FR RL RR), [alert] = hollow. */
data class Glyph(val kind: String, val level: Float = 0f, val wheel: Int = -1, val alert: Boolean = false)

/** The tiles for a built-in page (the readings interpreted), or your own page's readings. */
fun CarPage.tiles(s: Snap, aux: Double? = null, settling: Boolean = false): List<Tile> =
    if (builtin != null) Insights(s, aux).tiles(builtin, settling)
    else tiles.mapNotNull { Widgets.get(it) }.map { w ->
        val r = w.read(s)
        Tile(glyphFor(w, s), "${r.value} ${r.unit}".trim(), w.label)
    }

private fun glyphFor(w: Widget, s: Snap) = when (w.group) {
    "Battery" -> Glyph("battery", ((s.soc ?: 0.0) / 100).toFloat())
    "Temperatures" -> Glyph("therm")
    "Tyres" -> Glyph("tyres", wheel = w.id.removePrefix("tyre").toIntOrNull() ?: -1)
    "Charging" -> Glyph("plug")
    "Car" -> Glyph("car")
    else -> Glyph("road")
}

fun Insights.tiles(id: String, settling: Boolean): List<Tile> = when (id) {
    "p.car" -> carTiles()
    "p.trip" -> tripTiles()
    "p.range" -> sinceTiles()
    "p.tyres" -> if (settling) listOf(Tile(Glyph("clock"), "Settling", "Readings in 2 min")) else tyreTiles()
    "p.charging" -> chargeTiles()
    else -> emptyList()
}

/** Draws [Glyph]s as white line icons on a transparent square, from 96-unit paths. */
object Glyphs {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
    private val dim = Paint(fill).apply { color = Color.rgb(85, 85, 85) }
    private fun Canvas.s(d: String) = drawPath(PathParser.createPathFromPathData(d), stroke)
    private fun Canvas.f(d: String, p: Paint = fill) = drawPath(PathParser.createPathFromPathData(d), p)
    private fun Canvas.battery(level: Float) {
        drawRoundRect(8f, 28f, 80f, 68f, 8f, 8f, stroke); drawRoundRect(82f, 40f, 88f, 56f, 2f, 2f, fill)
        if (level > 0.02f) drawRoundRect(15f, 35f, 15f + 58f * level.coerceIn(0f, 1f), 61f, 4f, 4f, fill)
    }

    fun bitmap(g: Glyph, px: Int = 192): Bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); c.scale(px / 96f, px / 96f)
        when (g.kind) {
            "battery" -> c.battery(g.level)
            "low" -> { c.battery(0.2f); c.drawLine(27f, 22f, 27f, 74f, Paint(stroke).apply { strokeWidth = 2f }) }
            "road" -> { c.s("M30 86 L42 10 M66 86 L54 10"); c.s("M48 80v-10M48 58v-10M48 36v-8M48 18v-5") }
            "gauge" -> {
                c.drawArc(12f, 26f, 84f, 98f, 180f, 180f, false, stroke)
                val a = Math.PI * (1 - g.level.coerceIn(0f, 1f))
                c.drawLine(48f, 62f, (48 + 30 * cos(a)).toFloat(), (62 - 30 * sin(a)).toFloat(), stroke); c.drawCircle(48f, 62f, 5f, fill)
            }
            "therm" -> { c.s("M40 60V18a8 8 0 0 1 16 0v42a14 14 0 1 1 -16 0z"); c.drawCircle(48f, 72f, 7f, fill); c.drawLine(48f, 66f, 48f, 34f, Paint(stroke).apply { strokeWidth = 6f }) }
            "seat" -> c.s("M34 14h14l-4 44h26l6 24H30z")
            "tyres", "car" -> {
                c.drawRoundRect(28f, 12f, 68f, 84f, 14f, 14f, stroke)
                listOf(22f to 26f, 62f to 26f, 22f to 62f, 62f to 62f).forEachIndexed { i, (x, y) ->
                    when {
                        i == g.wheel && g.alert -> c.drawRoundRect(x, y, x + 12, y + 18, 3f, 3f, stroke)
                        i == g.wheel || g.kind == "car" -> c.drawRoundRect(x, y, x + 12, y + 18, 3f, 3f, fill)
                        else -> c.drawRoundRect(x, y, x + 12, y + 18, 3f, 3f, dim)
                    }
                }
            }
            "cells" -> (0..5).forEach { i -> c.drawRoundRect(10f + i * 13, 30f, 19f + i * 13, 66f, 2f, 2f, if (g.alert && i == 3) dim else fill) }
            "plug" -> c.f("M54 8 26 52h20l-6 36 30-46H50z")
            "clock" -> { c.drawCircle(48f, 48f, 34f, stroke); c.s("M48 26v24l14 8") }
            "rupee" -> c.s("M28 20h40M28 36h40M36 20c22 0 22 32 0 32h-8l32 32")
            "trend" -> if (g.alert) { c.s("M14 26 38 50l14-14 30 32"); c.s("M62 68h20V48") } else { c.s("M14 70 38 46l14 14 30-32"); c.s("M62 28h20v20") }
            "regen" -> { c.s("M76 48a28 28 0 1 1 -8 -20"); c.s("M70 12v18H52") }
            "home" -> { c.s("M14 46 48 18l34 28M24 40v40h48V40"); c.s("M42 80V60h12v20") }
            "cal" -> { c.drawRoundRect(14f, 20f, 82f, 82f, 8f, 8f, stroke); c.s("M14 38h68M32 12v14M64 12v14") }
            "pin" -> { c.s("M48 86S20 56 20 36a28 28 0 0 1 56 0c0 20 -28 50 -28 50z"); c.drawCircle(48f, 36f, 9f, fill) }
        }
    }
}

// ---- what each built-in page's tiles say (the same sums as the detail rows in Insights) ----

private fun Insights.km(v: Double) = "${Units.d(v).roundToInt()} ${Units.dU}"

private fun Insights.carTiles(): List<Tile> {
    val soc = snap.soc; val car = snap.car
    val (lo, hi) = if (Units.mi) 50.0 * Units.MI to 65.0 * Units.MI else 80.0 to 100.0
    return listOfNotNull(
        snap.open.takeIf { it.isNotEmpty() }?.let { Tile(Glyph("car"), "Open", doorWords(it).removeSuffix(" is open").removeSuffix(" open")) }, goalTile(),
        Tile(Glyph("battery", ((soc ?: 0.0) / 100).toFloat()), soc?.let { "${it.roundToInt()} %" } ?: "––",
            "Battery · " + when { snap.live.charge != null -> "charging"; snap.ready -> "ready"; else -> "parked" }),
        Tile(Glyph("road"), snap.rangeKm?.let { km(it) } ?: "––", snap.rangeWhy ?: "Range"),
        soc?.takeIf { it > 20 }?.let { Tile(Glyph("low"), km(kwhLeft(it - 20, car.soh) / snap.per100 * 100), "Before 20 %") },
        rangeAt(lo)?.let { a -> rangeAt(hi)?.let { b -> Tile(Glyph("gauge", 0.5f), "+${km(a - b)}", "At a steady ${Units.spd(lo).roundToInt()}") } },
        car.outdoorC?.let { Tile(Glyph("therm"), Units.deg(it), "Outside") },
        car.indoorC?.let { Tile(Glyph("seat"), Units.deg(it), "Cabin") },
    ).take(6)
}

private fun Insights.goalTile() = snap.arrival?.let { Tile(Glyph("pin"), if (it.soc < 1) "Won't reach" else "${it.soc.roundToInt()} %", "At ${it.goal.name}" + if (it.soc >= 1 && it.low < 15) " · could be ${it.low.coerceAtLeast(0.0).roundToInt()} %" else "") }

private fun Insights.tripTiles(): List<Tile> {
    val t = snap.trip ?: return listOf(Tile(Glyph("pin"), "No trips yet", "Drive to see one"))
    val now = snap.live.recording && snap.live.trip != null
    val soc = snap.soc
    val used = (t.socStart - t.socEnd).takeIf { !it.isNaN() && it > 0 }
    val usual = allPer100(snap.trips.filter { it.id != t.id && it.km >= 1 })
    val vs = vsUsual(t)
    return listOfNotNull(
        Tile(Glyph("pin"), km(t.km), if (now) "This trip" else "Last trip · ${agoFmt(t.end)}"),
        Tile(Glyph("clock"), durFmt(t.minutes), "Driving time"),
        vs?.let { r ->
            val worse = r.value.contains("worse")
            Tile(Glyph("trend", alert = !worse), r.value.removeSuffix(" than usual"),
                if (r.value == "About usual") "Efficiency" else "Than usual" + (r.label.substringAfter("mostly ", "").takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""))
        },
        Tile(Glyph("gauge", (t.per100 / 25).toFloat().coerceIn(0f, 1f)), Units.ef(t.per100), Units.eU + if (!usual.isNaN()) " · usual ${Units.ef(usual)}" else ""),
        Tile(Glyph("regen"), km(if (snap.per100 > 0) t.regenKwh / snap.per100 * 100 else 0.0), "From regen"),
        if (soc != null && used != null && t.km >= 2) Tile(Glyph("home"), "~${(soc - used).coerceAtLeast(0.0).roundToInt()} %", "Back home, same route") else null,
    )
}

private fun Insights.sinceTiles(): List<Tile> {
    val t = snap.tally ?: return listOf(Tile(Glyph("battery", 1f), "After a full charge", "Shows what you use since"))
    val days = (snap.now - t.at) / 86_400_000.0
    val pace = if (days >= 0.5 && t.pctUsed >= 2) t.pctUsed / days else null
    return listOfNotNull(
        Tile(Glyph("road"), km(t.km), if (t.full) "Since full charge" else "Since ${t.fromPct.roundToInt()} % charge"),
        Tile(Glyph("battery", (1 - t.pctUsed / 100).toFloat()), "${t.pctUsed.roundToInt()} %", "Used"),
        Tile(Glyph("gauge", (t.per100 / 25).toFloat().coerceIn(0f, 1f)), Units.ef(t.per100), "${Units.eU} average"),
        snap.soc?.let { sc -> pace?.let { p -> ((sc - 20) / p).coerceAtLeast(0.0).let { d ->
            Tile(Glyph("cal"), if (d < 1) "Today" else "~${d.roundToInt()} ${if (d.roundToInt() == 1) "day" else "days"}", "To next charge") } } },
        Tile(Glyph("rupee"), "₹${rupees(t.rupees)}", "Driving cost"),
        Tile(Glyph("clock"), spanFmt(snap.now - t.at), "Since the charge"),
    )
}

private fun Insights.chargeTiles(): List<Tile> {
    val c = snap.live.charge ?: return listOf(Tile(Glyph("plug"), "Not charging", "Plug in to see it"))
    val kw = -(snap.live.car.powerKw ?: 0.0)
    val now = snap.soc ?: c.socTo
    val left = Insights.minutesToCharge(now, kw, c.dc)
    val per = allPer100(snap.trips).takeIf { !it.isNaN() } ?: snap.per100
    return listOfNotNull(
        Tile(Glyph("plug"), "${f(kw)} kW", if (c.dc) "DC fast charging" else "AC charging"),
        Tile(Glyph("battery", (now / 100).toFloat()), "${now.roundToInt()} %", "From ${c.socFrom.roundToInt()} %"),
        left?.let { Tile(Glyph("clock"), durFmt(it.toDouble()), if (c.dc) "To 80 %" else "To full") },
        Tile(Glyph("road"), "+${km(c.rangeKm(per))}", "Range added"),
        Tile(Glyph("rupee"), "₹${rupees(c.kwh * snap.tariff * 1.1)}", "So far, home rate"),
        Tile(Glyph("cells"), "${f(c.kwh)} kWh", "Added"),
    )
}

private val WHEEL = listOf("Front left", "Front right", "Rear left", "Rear right")

private fun Insights.tyreTiles(): List<Tile> {
    val car = snap.car
    val t = car.tyres
    val tyres = if (t == null || t.size < 4) (if (Cars.now.sendsAll) listOf(Tile(Glyph("tyres"), "––", "Tyres not read yet")) else emptyList())
    else t.mapIndexed { i, (psi, c) ->
        val others = t.filterIndexed { j, _ -> j != i }.map { it.first }.filter { !it.isNaN() }.average()
        val low = psi < Insights.LOW_PSI || others - psi >= 3
        Tile(Glyph("tyres", wheel = i, alert = low), if (psi.isNaN()) "––" else "${Units.pf(psi)} ${Units.pU}", "${WHEEL[i]} · " + if (psi.isNaN()) "waiting" else if (low) "low" else Units.deg(c.toDouble()))
    }
    val hi = car.battMaxC
    val mv = if (car.cellMaxV != null && car.cellMinV != null) (car.cellMaxV - car.cellMinV) * 1000 else null
    return tyres + listOfNotNull(
        Tile(Glyph("battery", 0.5f), battRange(car.battMinC, hi), "Battery · " + when {
            hi == null -> "not read"; hi >= 40 -> "warm"; (car.battMinC ?: 99) < 15 -> "cool"; else -> "good" }),
        mv?.let { Tile(Glyph("cells", alert = it > 40), "${it.roundToInt()} mV", if (it > 40) "Cells drifting" else "Cells balanced") },
    )
}
