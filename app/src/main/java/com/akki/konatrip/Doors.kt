package com.akki.konatrip

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** In the order [CarData.doors] has them. The driver sits on the right: both cars are Indian. */
private val DOORS = listOf("Passenger door", "Driver's door", "Rear left door", "Rear right door", "Bonnet", "Boot")

/** Which doors stand open. Nothing when all four do at speed: then the reading isn't what we think it is. */
fun CarData.open(kmh: Double?): List<Int> = doors?.indices?.filter { doors[it] == true }.orEmpty().let { o -> if ((kmh ?: 0.0) > 20 && (0..3).all { it in o }) emptyList() else o }
fun doorWords(open: List<Int>) = if (open.size == 1) "${DOORS[open[0]]} is open" else if (open.size < 4) open.joinToString(", ") { DOORS[it].let { n -> if (it == open[0]) n else n.lowercase() } } + " open" else "${open.size} doors open"

/** The car from above, in its paint. */
fun above(a: AssetManager): Bitmap = a.open("${Cars.now.stage}/above.webp").use { BitmapFactory.decodeStream(it) }.let { Coat.on(a, Cars.now.stage, "above", it) }

/** Draws what stands open on a car seen from above that fills [r], nose up: doors swung out on their hinges, the bonnet and boot as a lit edge. */
fun drawOpen(c: Canvas, r: RectF, open: List<Int>, color: Int) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = r.height() * .028f; strokeCap = Paint.Cap.ROUND }
    for (i in open) {
        if (i < 4) { val left = i % 2 == 0; val way = if (left) -1 else 1; val x = if (left) r.left + r.width() * .09f else r.right - r.width() * .09f; val y = r.top + r.height() * (if (i < 2) .33f else .53f)
            c.drawLine(x, y, x + way * r.height() * .15f, y + r.height() * .115f, p) }
        else { val y = if (i == 4) r.top + r.height() * .015f else r.bottom - r.height() * .015f; c.drawLine(r.left + r.width() * .24f, y, r.right - r.width() * .24f, y, p) }
    }
}

@Composable
fun DoorsPicture(open: List<Int>, high: Dp) { val ctx = LocalContext.current; val top = remember(Cars.now, Coat.of()) { above(ctx.assets) }; val amber = Amber
    androidx.compose.foundation.Canvas(Modifier.height(high).aspectRatio(top.width / top.height.toFloat() + .22f).semantics { contentDescription = doorWords(open) }) {
        val w = size.height * top.width / top.height; val r = RectF((size.width - w) / 2, 0f, (size.width + w) / 2, size.height)
        drawContext.canvas.nativeCanvas.run { drawBitmap(top, null, r, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)); drawOpen(this, r, open, android.graphics.Color.rgb((amber.red * 255).toInt(), (amber.green * 255).toInt(), (amber.blue * 255).toInt())) } } }

/** Only while something is open. */
@Composable
fun OpenDoors(s: Snap) { if (s.open.isNotEmpty()) Sec(doorWords(s.open)) { androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(), androidx.compose.ui.Alignment.Center) { DoorsPicture(s.open, 220.dp) } } }
