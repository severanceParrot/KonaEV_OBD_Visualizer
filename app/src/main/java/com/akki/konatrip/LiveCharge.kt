package com.akki.konatrip

import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The charge happening now, all from the car's own readings: see-through Kona with the charge running into its cells,
 * battery %, power, time to 80 % and full, and the level to be told at. Shown only while [TripService] sees one.
 */
@Composable
fun LiveCharge(s: ChargeSession, kw: Double, per100: Double, battC: Int?, still: Boolean = false, details: () -> Unit) = Column {
    val ctx = LocalContext.current
    val soc = s.socTo
    var alert by remember { mutableIntStateOf(Prefs.chargeAlert(ctx)) }
    // edge to edge, past the page's 16 dp margins and top padding
    ChargingCar(s.dc, still, Modifier.layout { m, k ->
        val extra = 16.dp.roundToPx()
        val p = m.measure(Constraints.fixedWidth(k.maxWidth + 2 * extra))
        layout(k.maxWidth, p.height - extra) { p.place(-extra, -extra) }
    })
    Row(Modifier.fillMaxWidth().offset(y = (-28).dp), verticalAlignment = Alignment.Bottom) {
        Text("${soc.roundToInt()}", color = Ink, fontSize = 84.sp, lineHeight = 84.sp, letterSpacing = (-3).sp)
        Text("%", color = Soft, fontSize = 28.sp, modifier = Modifier.padding(start = 4.dp, bottom = 12.dp))
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 10.dp)) {
            Text("${if (kw > 0) f(kw) else "–"} kW", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Medium)
            if (kw > 0 && per100 > 0) Text("${Units.d(kw / per100 * 100).roundToInt()} ${Units.dU} of range an hour", color = Soft, fontSize = 14.sp)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(80.0, 100.0).forEach { goal ->
            val m = if (kw > 0) Insights.minutesToCharge(soc, kw, s.dc, goal) else null
            Panel(modifier = Modifier.weight(1f)) {
                Column {
                    Text(if (soc >= goal) "Reached" else m?.let { durFmt(it.toDouble()) } ?: "–", color = Ink, fontSize = 23.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    Text((if (goal == 80.0) "to 80%" else "to full") + (m?.let { ", at ${hm(System.currentTimeMillis() + it * 60_000L)}" } ?: ""), color = Soft, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
    }
    Spacer(Modifier.height(18.dp))
    ChargeBar(soc, alert, s.tint) { alert = it; Prefs.setChargeAlert(ctx, it) }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        val m = if (kw > 0) Insights.minutesToCharge(soc, kw, s.dc, alert.toDouble()) else null
        Text(if (soc >= alert) "Past your $alert% alert" else "Alert at $alert%" + (m?.let { ", ${hm(System.currentTimeMillis() + it * 60_000L)}" } ?: ""), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        Text("Drag to change", color = Dim, fontSize = 14.sp)
    }
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 8.dp).clickable(onClickLabel = "Charge details", onClick = details)) {
        Stat("Added", f(s.kwh), "kWh", Modifier.weight(1f))
        Stat("Cost at home rate", if (s.dc) "–" else "₹${rupees(s.kwh * Prefs.tariff(ctx) * 1.1)}", "", Modifier.weight(1.2f))
        Stat("Battery", battC?.let { Units.deg(it.toDouble()) } ?: "–", "", Modifier.weight(.8f))
    }
}

/** Rotates hue by 45° (the frames are rendered green), for the blue of fast charging. */
private val toBlue = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    0.619f, -0.296f, 0.677f, 0f, 0f,
    0.164f, 1.016f, -0.179f, 0f, 0f,
    -0.494f, 0.715f, 0.779f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)))

/** Pre-rendered frames of light running along the cable into the cells. Faster on a fast charger; still if animations are off. */
@Composable
private fun ChargingCar(dc: Boolean, still: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val frames by produceState(emptyList<ImageBitmap>()) {
        val names = ctx.assets.list("charge")!!.sorted()
        fun load(n: String) = ctx.assets.open("charge/$n").use { BitmapFactory.decodeStream(it)!!.asImageBitmap() }
        if (still) { value = listOf(load(names.first())); return@produceState }
        value = withContext(Dispatchers.IO) { listOf(load(names.first())) } // something to see at once
        value = withContext(Dispatchers.IO) { names.map(::load) }
    }
    var at by remember { mutableFloatStateOf(0f) }
    val moving = !still && remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    if (moving) LaunchedEffect(dc) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now -> at = (at + (now - last) / 1e9f * if (dc) 46 else 20) % 24; last = now }
    }
    val glow = if (dc) ChargeBlue else ChargeGreen
    Canvas(modifier.aspectRatio(680f / 640f).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).semantics { contentDescription = "Your Kona charging" }) {
        val c = Offset(size.width / 2, size.height * .5f)
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = .30f), Color.Transparent), c, size.width * .62f), size.width * .62f, c)
        val img = frames.getOrNull(at.toInt().coerceAtMost(frames.size - 1).coerceAtLeast(0)) ?: return@Canvas
        val h = (size.width * img.height / img.width).toInt()
        drawImage(img, dstSize = IntSize(size.width.toInt(), h), dstOffset = androidx.compose.ui.unit.IntOffset(0, (size.height - h).toInt()),
            colorFilter = if (dc) toBlue else null, filterQuality = FilterQuality.Medium)
        // the render has its own floor light: fade it out instead of ending on a hard line
        drawRect(Brush.verticalGradient(0f to Color.Transparent, .1f to Color.Black, .84f to Color.Black, 1f to Color.Transparent, endY = size.height - 2f), Offset(0f, -1f), Size(size.width, size.height + 2f), blendMode = BlendMode.DstIn)
    }
}

/** Battery level, and a handle at the % to be told at (50 to 100). */
@Composable
private fun ChargeBar(soc: Double, alert: Int, tint: Color, onAlert: (Int) -> Unit) {
    fun at(x: Float, w: Int) = (x / w * 100).roundToInt().coerceIn(50, 100)
    Canvas(
        Modifier.fillMaxWidth().height(46.dp)
            .pointerInput(Unit) { detectTapGestures { onAlert(at(it.x, size.width)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> ch.consume(); onAlert(at(ch.position.x, size.width)) } }
            .semantics {
                contentDescription = "Charge alert level"
                progressBarRangeInfo = ProgressBarRangeInfo(alert.toFloat(), 50f..100f, 49)
                setProgress { onAlert(it.roundToInt().coerceIn(50, 100)); true }
            },
    ) {
        val r = CornerRadius(13.dp.toPx())
        val x = size.width * (soc / 100).toFloat(); val goal = size.width * alert / 100f
        clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), r)) }) {
            drawRect(CardC)
            if (goal > x) { // hatched: still to come
                drawRect(tint.copy(alpha = .12f), Offset(x, 0f), Size(goal - x, size.height))
                val step = 14.dp.toPx(); var k = x - size.height
                clipPath(Path().apply { addRect(Rect(x, 0f, goal, size.height)) }) {
                    while (k < goal) { drawLine(tint.copy(alpha = .28f), Offset(k, size.height), Offset(k + size.height * .7f, 0f), 5.dp.toPx()); k += step }
                }
            }
            drawRect(tint, size = Size(x, size.height))
        }
        val hw = 6.dp.toPx()
        drawRoundRect(Color.White, Offset((goal - hw / 2).coerceIn(0f, size.width - hw), 7.dp.toPx()), Size(hw, size.height - 14.dp.toPx()), CornerRadius(hw / 2))
    }
}
