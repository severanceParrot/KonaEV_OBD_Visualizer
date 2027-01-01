package com.akki.konatrip

import android.content.Intent
import androidx.compose.foundation.layout.aspectRatio
import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.abs
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.roundToInt

/** How the battery and the car are: known problems of this very car first, then everything its own readings show. */
@Composable
fun HealthScreen(s: LiveState, car: CarData, savedAt: Long, go: (Page) -> Unit = {}) {
    val ctx = LocalContext.current; val facts = rememberFacts(s.recording to savedAt.takeIf { !s.running }); val all = Cars.now.sendsAll
    val list = facts?.let { issues(it, car) }; val bad = list?.count { it.mark == Mark.BAD } ?: 0
    var open by rememberSaveable { mutableStateOf<String?>(null) }; var first by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(list == null) { if (first && list != null) { open = list.firstOrNull { it.mark == Mark.BAD }?.title; first = false } }
    var every by rememberSaveable { mutableStateOf(false) }
    val none = car.socBms == null && car.soh == null
    HeroPage(Page.HEALTH, "Health", if (s.running && s.car.socBms != null) "Live from the car" else if (savedAt == 0L) "Not read yet" else "Read ${agoFmt(savedAt)}",
        when { none -> "Nothing read yet"; list == null -> "Reading your drives"; bad == 0 -> "Nothing needs you"; bad == 1 -> "One thing needs you"; else -> "$bad things need you" },
        when { none -> "Connect to the car once, and what it says about itself stays here."; list == null -> "Going through what they recorded."; bad > 0 -> list.first().title + "."; else -> car.soh?.let { "The car reports ${f(it, 0)}% battery health." } ?: "From ${facts.drives} drives in the last 90 days." },
        hero = {
            CarSlot(Page.HEALTH, 216.dp) { (list?.firstOrNull { it.title == open } ?: list?.firstOrNull { it.mark == Mark.BAD })?.let { Marker(it) } }
            CarSwitch(s.recording)
        }) {
        if (list != null) Sec("Possible issues", "Known problems of the ${if (all) "2020 Kona Electric" else "Tiago EV"}, checked against your car. Tap one to open it.") {
            list.forEach { i -> IssueRow(i, facts, open == i.title) { open = if (open == i.title) null else i.title } }; Box(Modifier.fillMaxWidth().height(1.dp).background(Edge)) }

        if (facts != null) { val soh = car.soh; val real = facts.measured?.coerceAtMost(100.0)
            if (soh != null || real != null) { val gap = if (soh != null && real != null) soh - real else 0.0; val lowAt = if (all) 12 else 15 // a Tiago keeps a little of its 24 kWh in reserve, so it reads lower when healthy
                Sec(when { real == null -> "The car says ${f(soh, 0)}% healthy"; gap > lowAt -> "The car says ${f(soh, 0)}%, your drives say ${f(real, 0)}%"; else -> "It holds what it should" }, "Out of 100 when new.") {
                    if (soh != null) HBar("The car reports", "${f(soh, 0)}%", soh / 100, Blue, .7); if (real != null) HBar("Your drives show", "${f(real, 0)}%", real / 100, if (gap > lowAt) Amber else Green, .7)
                    Note("The dashed line is 70%, often where the battery warranty begins." + if (real != null) " Your drives: the energy that came out for the charge used, against ${f(CAPACITY_KWH)} kWh when new. Cold, heat and a little reserve lower it by a few %." else " What your drives show appears after a full battery's worth of driving.") } }
            val k = facts.kmPer10; if (k.count { !it.isNaN() } >= 3) { val known = k.filter { !it.isNaN() }; val typical = known.sorted()[known.size / 2]
                Sec(if (facts.fallsAway == true) "The bottom of the battery runs out early" else "Every 10% takes you about ${Units.df(typical, 0)}", "${if (Units.mi) "Miles" else "Kilometres"} from each 10% of charge, full on the left. " + if (facts.fallsAway == true) "Clay ones fall well short." else "Even bars are good.") { PerTen(facts) } }
            val g = (9 downTo 0).filter { !facts.gap[it].isNaN() }; if (g.size >= 2) { val worst = g.maxOf { facts.gap[it] }; val at = g.maxBy { facts.gap[it] }; val hi = maxOf(60.0, worst * 1.25)
                Sec(if (worst <= 40) "The cells stay together all the way down" else if (at <= 3) "The cells drift apart as it empties" else "The cells drift apart near ${at * 10}%", "Gap between the highest and the lowest cell while cruising.") {
                    Trend(g.map { (9 - it) / 9.0 to facts.gap[it] }, 0.0, hi, if (worst <= 40) Green else Amber, 0.0 to 40.0, "Healthy, under 40 mV", "${facts.gap[g.last()].roundToInt()} mV", "Full", "Empty", dots = true) } } }
        Cells90(car)
        if (facts != null) {
            facts.repeat?.let { (no, times, of) -> Sec(if (times >= of * .7) "Cell $no keeps coming last" else "No one cell keeps coming last", "The lowest cell on each of the last $of drives. A healthy battery takes turns.") { Turns(facts.lows.takeLast(10).map { it.second }, no.takeIf { times >= of * .7 }) } }
            val a = facts.allowHigh; val b = facts.allowLow; if (a != null) { val top = maxOf(Cars.now.motorKw, a, b ?: 0.0); val held = b != null && b < a * .7
                Sec(if (held) "It holds back power when low" else if (b != null) "Full power, even when low" else "The battery allows ${a.roundToInt()} kW", "The most the battery allows. The motor can use ${Cars.now.motorKw.roundToInt()} kW.") { HBar("Above 60% charge", "${a.roundToInt()} kW", a / top, Green); if (b != null) HBar("At 15 to 35% charge", "${b.roundToInt()} kW", b / top, if (held) Amber else Green) } }
            if (facts.sag.isNotEmpty()) { val v = facts.sag; val up = v.size > 1 && v.last().second > v.first().second * 1.25
                Sec(if (v.size == 1) "It drops ${f(v[0].second, 0)} V when you press hard" else if (up) "It sags more than in ${v.first().first}" else "It pulls as hard as in ${v.first().first}", "Volts lost at 100 A. A tired or cold battery loses more.") { Cols(v.map { (n, q) -> Col(n, listOf(q to if (up && q > v.first().second * 1.25) Amber else Green), "${f(q, 0)} V") }, 96.dp, "Volts lost each month") } }
        }
        val warm = listOfNotNull(car.battMinC?.let { Triple(if (car.battMaxC == it) "Battery" else "Coolest part", it.toDouble(), Green) }, car.battMaxC?.takeIf { it != car.battMinC }?.let { Triple("Warmest part", it.toDouble(), if (it > 42) Amber else Green) }, car.inletC?.let { Triple("Coolant", it.toDouble(), Blue) })
        if (warm.isNotEmpty()) { val d = (car.battMaxC ?: 0) - (car.battMinC ?: car.battMaxC ?: 0); Sec(if ((car.battMaxC ?: 0) > 42) "The battery is hot" else if ((car.battMinC ?: 20) < 5) "The battery is cold" else if (d >= 5) "Warm, and ${Units.dt(d.toDouble()).roundToInt()}° uneven" else "Evenly warm", "Battery temperature when last read." + (facts?.hottest?.let { " Hottest in 30 days was ${Units.deg(it)}." } ?: "")) { Temps(warm, 15.0..38.0) } }
        if (facts != null) {
            if (facts.rests.size >= 2) { val r = facts.rests; val top = r.maxOf { it.perDay }; Sec(if (top < 1) "Loses almost nothing parked" else "Loses up to ${f(top, if (top < 3) 1 else 0)}% a day parked", "Charge lost in 24 hours, each time it stood 6 hours or more unplugged.") {
                Cols(r.map { Col("", listOf((if (it.perDay < .15) 0.0 else it.perDay) to if (it.perDay > 3) Amber else Blue), if (it.perDay < .15) null else f(it.perDay)) }, 76.dp, "Charge lost parked", maxOf(2.0, top)); Row { Text(dayFmt(r.first().end), color = Dim, fontSize = 13.sp, modifier = Modifier.weight(1f)); Text(dayFmt(r.last().end), color = Dim, fontSize = 13.sp) } } }
            if (facts.aux.size >= 2) { val v = facts.aux.takeLast(40); Sec(if (facts.auxWeak) "The 12 V battery is weak" else if (v.last().second < 12.2) "The 12 V battery was low last time" else "The 12 V battery is steady", "Volts at each switch-on. You get an alert under 12.2 V.") {
                val lo = minOf(11.6, v.minOf { it.second } - .1); Trend(v.mapIndexed { i, q -> i / (v.size - 1.0) to q.second }, lo, 13.1, if (facts.auxWeak) Amber else Green, 12.2 to 13.1, null, "${f(v.last().second)} V", dayFmt(v.first().first), dayFmt(v.last().first), 96.dp) } } }
        car.tyres?.takeIf { all && it.any { t -> !t.first.isNaN() } }?.let { t -> val low = t.indices.filter { t[it].first < LOW_PSI }; Sec(if (low.isEmpty()) "Tyres are right" else if (low.size == 1) "${WHEELS[low[0]]} is low" else "${low.size} tyres are low", "Pressure in ${Units.pU}. The needle belongs in the green.") {
            val top = remember { ctx.assets.open("${Cars.now.stage}/above.webp").use { BitmapFactory.decodeStream(it) }.asImageBitmap() }
            Row(Modifier.press("Tyre pressures over time") { go(Page.TYRES) }, verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) { TyreDial("Front left", t[0].first, Modifier.fillMaxWidth()); TyreDial("Rear left", t[2].first, Modifier.fillMaxWidth()) }
                Image(top, null, Modifier.height(190.dp).aspectRatio(top.width / top.height.toFloat())); Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) { TyreDial("Front right", t[1].first, Modifier.fillMaxWidth()); TyreDial("Rear right", t[3].first, Modifier.fillMaxWidth()) } }
            Spacer(Modifier.height(14.dp)); Go("How they changed over time", false) { go(Page.TYRES) } } }
        if (facts != null && facts.charges.size >= 5) Stops(facts.charges)
        // The counters take in everything the battery ever gave out or took in, plug and braking alike, since the pack was new.
        val life = listOfNotNull(car.cedKwh?.let { "%,d".format((it / CAPACITY_KWH).roundToInt()) to "full charges through it" }, car.cedKwh?.let { "${f(it / 1000)} MWh" to "given out" }, car.opHours?.let { "%,d h".format(it.roundToInt()) to "switched on" }, car.odoKm?.let { "%,d ${Units.dU}".format(Units.d(it.toDouble()).roundToInt()) to "driven" }, facts?.charges?.size?.takeIf { it > 0 }?.let { "$it" to "charges logged by the app" })
        if (life.isNotEmpty()) Sec("Its life so far", if (all) null else "The ${Cars.now.short} doesn't send lifetime counters, tyre pressures or cabin temperature.") { Pairs(life) }
        Sec { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Go("Upkeep and costs") { go(Page.CARE) }
            if (facts != null && !none) Go("Share a battery report", false) { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "${Cars.now.title} battery report").putExtra(Intent.EXTRA_TEXT, batteryReport(facts, car, savedAt)), "Share the battery report")) }
            if (!none) { Go(if (every) "Hide the readings" else "Every reading the car sends", false) { every = !every }; Fold(every) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { AllReadings(car) } } } } }
    }
}

/** Where on the car the open issue sits. */
@Composable
private fun BoxScope.Marker(i: Issue) = BoxWithConstraints(Modifier.matchParentSize()) {
    val still = LocalStill.current; val c = if (i.mark == Mark.BAD) Amber else Blue
    val x by animateFloatAsState(i.x, spring(.85f, 260f), label = "x"); val y by animateFloatAsState(i.y, spring(.85f, 260f), label = "y")
    val ping = if (still) null else rememberInfiniteTransition(label = "ping").animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearOutSlowInEasing)), label = "ping")
    Canvas(Modifier.fillMaxSize()) { val at = Offset(size.width * x, size.height * y); ping?.let { drawCircle(c.copy(alpha = .4f * (1 - it.value)), (9 + 20 * it.value).dp.toPx(), at) }; drawCircle(pal.hero, 11.dp.toPx(), at); drawCircle(c, 8.dp.toPx(), at) }
}

/** Kona or Tiago: the other car's own drives and readings, with the page staying here. */
@Composable
private fun CarSwitch(recording: Boolean) {
    val ctx = LocalContext.current; val folders = remember { CarModel.entries.map { it.folder }.distinct() }; var want by remember { mutableStateOf<CarModel?>(null) }
    LaunchedEffect(want) { want?.let { Cars.switch(ctx, it, Page.HEALTH) } }
    Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(RoundedCornerShape(24.dp)).background(Edge).padding(3.dp)) { folders.forEach { fo -> val on = fo == Cars.now.folder; val m = if (on) Cars.now else Cars.last(ctx, fo)
            Text(m.short, color = if (on) Bg else Dim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(21.dp)).background(if (on) Ink else Color.Transparent).selectable(on, enabled = !recording && want == null, role = Role.Tab) { if (!on) want = m }.padding(horizontal = 20.dp, vertical = 11.dp)) } }
        if (want != null) Text("Opening…", color = Dim, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun IssueRow(i: Issue, f: Facts, open: Boolean, toggle: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    val c = when (i.mark) { Mark.BAD -> Amber.text; Mark.MID -> Blue.text; Mark.OK -> Green.text; Mark.EAR -> Dim }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Edge))
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).press(if (open) "Close" else "Open", onClick = toggle).padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(i.title, color = Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(i.tag, color = c, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.border(1.5.dp, c, RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
    }
    Fold(open) { Column(Modifier.padding(bottom = 20.dp)) {
        if (i.bars) { Text("${if (Units.mi) "Miles" else "Kilometres"} from each 10% of charge", color = Dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp)); PerTen(f); Spacer(Modifier.height(10.dp)) }
        i.facts.forEach { (who, what) -> Row(Modifier.padding(vertical = 5.dp)) { Text(who, color = Dim, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.width(102.dp)); Text(what, color = Ink, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f)) } }
        Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardC).padding(16.dp)) { Text("What to do", color = Dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold); Text(i.todo, color = Ink, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 4.dp)) }
    } }
}

@Composable
private fun PerTen(f: Facts) = Cols((9 downTo 0).filter { !f.kmPer10[it].isNaN() }.map { i -> val short = f.fallsAway == true && f.upper != null && f.kmPer10[i] < f.upper * .72; Col("${i}0s".replace("00s", "0s"), listOf(Units.d(f.kmPer10[i]) to if (short) Amber else Green), f(Units.d(f.kmPer10[i]), 0), if (short) Amber.text else Ink) }, 110.dp, "Distance from each tenth of the battery")

/** Every cell as a dot in the healthy band, or just the two ends where the car sends no more. */
@Composable
private fun Cells90(car: CarData) {
    val v = car.cells.filterNotNull(); val m = pen()
    if (v.size < 10) { val a = car.cellMinV ?: return; val b = car.cellMaxV ?: return; val gap = ((b - a) * 1000).roundToInt()
        Sec(if (gap > 40) "$gap mV between the best and the worst cell" else "The cells are $gap mV apart", "Of ${Cars.now.cells} cells, the car sends only the two ends. When last read.") { Pairs(listOf("%.3f V".format(a) to "lowest" + (car.cellMinNo?.let { ", cell $it" } ?: ""), "%.3f V".format(b) to "highest" + (car.cellMaxNo?.let { ", cell $it" } ?: ""))) }; return }
    val lo = v.min(); val hi = v.max(); val mid = (lo + hi) / 2; val gap = ((hi - lo) * 1000).roundToInt(); val span = maxOf(56.0, gap * 1.25)
    Sec(if (gap == 0) "All ${v.size} cells read the same" else "All ${v.size} cells, one dot each", if (gap == 0) "${"%.2f".format(lo)} V when last read." else "$gap mV apart when last read, around ${"%.2f".format(mid)} V.") { val g = LocalGrow.current
        Canvas(Modifier.fillMaxWidth().height(128.dp).semantics { contentDescription = "${v.size} cells, $gap millivolts apart" }) {
            val top = 22.dp.toPx(); val h = size.height - top; val c = top + h / 2; fun y(q: Double) = (c - (q - mid) * 1000 / span * h).toFloat()
            val half = (20 / span * h).toFloat()
            say(m, "Healthy band, 40 mV tall", 0f, 0f, Green.text, weight = FontWeight.SemiBold); drawRoundRect(pal.good, Offset(0f, c - half), Size(size.width, 2 * half), CornerRadius(8.dp.toPx()))
            val step = (size.width - 12.dp.toPx()) / (v.size - 1)
            v.forEachIndexed { i, q -> val k = (g.value * 1.5f - i * .5f / v.size).coerceIn(0f, 1f); val out = abs(q - mid) * 1000 > 20.5; drawCircle(if (out) Amber else Green, 3.dp.toPx() * k, Offset(6.dp.toPx() + i * step, c + (y(q) - c) * k)) }
            fun name(q: Double, s: String, above: Boolean) { if (v.count { it == q } != 1) return; val i = v.indexOf(q); val x = 6.dp.toPx() + i * step; drawCircle(Ink, 5.5.dp.toPx() * g.value, Offset(x, y(q))); say(m, "$s, cell ${i + 1}", if (i > v.size * .6) x - 10.dp.toPx() else x + 10.dp.toPx(), if (above) y(q) - 20.dp.toPx() else y(q) + 3.dp.toPx(), Ink.copy(alpha = g.value), 13, FontWeight.Bold, if (i > v.size * .6) 1f else 0f) }
            if (gap > 0) { name(hi, "Highest", true); name(lo, "Lowest", false) }
        } }
}

/** The cell that came last on each drive; the one that keeps doing it in clay. */
@Composable
private fun Turns(no: List<Int>, again: Int?) { val m = pen(); val g = LocalGrow.current
    Canvas(Modifier.fillMaxWidth().height(56.dp).semantics { contentDescription = no.joinToString() }) { val w = size.width / no.size; val r = minOf(w / 2 - 2.dp.toPx(), 16.dp.toPx())
        no.forEachIndexed { i, n -> val k = (g.value * 1.5f - i * .5f / no.size).coerceIn(0f, 1f); val at = Offset(w * (i + .5f), 17.dp.toPx()); drawCircle(if (n == again) Amber else Edge, r * k, at); if (k > .6f) say(m, "$n", at.x, at.y - 9.dp.toPx(), if (n == again) OnFill else Ink, 13, FontWeight.Bold, .5f) }
        say(m, "${no.size} drives ago", 0f, 38.dp.toPx(), Dim); say(m, "Last drive", size.width, 38.dp.toPx(), Dim, at = 1f) } }

@Composable
fun CellMap(cells: List<Double?>, ripple: Boolean = false, aspect: Float? = null) {
    val v = cells.filterNotNull(); val mean = v.average()
    val lo = v.min(); val hi = v.max()
    val cols = 15; val rows = ceil(v.size / cols.toDouble()).toInt()
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(if (ripple) 1600 else 900)) }
    Canvas(Modifier.fillMaxWidth().aspectRatio(aspect ?: (cols / rows.toFloat() * 0.9f))) {
        val w = size.width / cols; val h = size.height / rows
        v.forEachIndexed { i, x ->
            val dev = ((x - mean) * 1000 / 25).toFloat().coerceIn(-1f, 1f) // ±25 mV = full colour
            // the pack's own green: bright above the average, deep below it, orange when well below
            val col = if (dev < -.8f) Amber else lerp(Green.copy(alpha = .45f), Green, (dev + .8f) / 1.8f)
            val tl = Offset((i % cols) * w + w * .1f, (i / cols) * h + h * .1f)
            val shown = ripple || (a.value * v.size) > i
            // ripple: a bright wave sweeps across the columns once, then settles to the real colours
            val wave = if (ripple) (1f - kotlin.math.abs(a.value * (cols + 4) - 2 - i % cols) / 2f).coerceIn(0f, 1f) else 0f
            drawRoundRect(if (!shown) Edge else lerp(col, Ink, wave), tl, Size(w * .8f, h * .8f), CornerRadius(if (ripple) 3f else 6f))
            if (lo != hi && x == lo && aspect == null) drawRoundRect(Ink, tl, Size(w * .8f, h * .8f), CornerRadius(6f), style = Stroke(3f))
        }
    }
}

/** Blue when cold, green when mild, orange when hot. */
fun tempColor(c: Double?) = when { c == null -> Dim; c < 24 -> lerp(Blue, Green, ((c - 5) / 19).coerceIn(0.0, 1.0).toFloat()); else -> lerp(Green, Amber, ((c - 24) / 12).coerceIn(0.0, 1.0).toFloat()) }
