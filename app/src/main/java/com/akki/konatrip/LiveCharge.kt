package com.akki.konatrip

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** The level to be told at, as a handle on the battery. */
@Composable
internal fun AlertLevel(s: ChargeSession, kw: Double) {
    val ctx = LocalContext.current; var alert by remember { mutableIntStateOf(Prefs.chargeAlert(ctx)) }
    val m = if (kw > 0) Insights.minutesToCharge(s.socTo, kw, s.dc, alert.toDouble()) else null
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (s.socTo >= alert) "Past your $alert% alert" else "Tells you at $alert%" + (m?.let { ", about ${hm(System.currentTimeMillis() + it * 60_000L)}" } ?: ""), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("Drag it", color = Dim, fontSize = 14.sp)
    }
    ChargeBar(s.socTo, alert, s.tint) { alert = it; Prefs.setChargeAlert(ctx, it) }
}

/** Rotates hue by 45° (the frames are rendered green), for the blue of fast charging. */
internal val toBlue = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    0.619f, -0.296f, 0.677f, 0f, 0f,
    0.164f, 1.016f, -0.179f, 0f, 0f,
    -0.494f, 0.715f, 0.779f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)))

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
        drawRoundRect(Ink, Offset((goal - hw / 2).coerceIn(0f, size.width - hw), 7.dp.toPx()), Size(hw, size.height - 14.dp.toPx()), CornerRadius(hw / 2))
    }
}
