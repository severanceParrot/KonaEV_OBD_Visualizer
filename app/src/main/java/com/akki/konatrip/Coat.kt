package com.akki.konatrip

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The car's paint. The pictures are rendered in one colour; each has a mask in paint/ that says where the paint is (tools/kona-render/mask.py),
 * and that part is given the colour you picked, keeping its light and shade. As rendered, nothing is done at all.
 */
object Coat {
    /** By the car's folder, so both batteries of one car share it. */
    private val picked = mutableStateMapOf<String, Int>()
    private fun p(c: Context) = c.getSharedPreferences("garage", Context.MODE_PRIVATE)
    fun load(c: Context) { picked.clear(); p(c).all.forEach { (k, v) -> if (k.startsWith("coat-") && v is Int) picked[k.drop(5)] = v } }
    fun of(car: CarModel = Cars.now): Int? = picked[car.folder]
    fun set(c: Context, rgb: Int?, car: CarModel = Cars.now) {
        if (rgb == null) { picked.remove(car.folder); p(c).edit().remove("coat-${car.folder}").apply() } else { picked[car.folder] = rgb; p(c).edit().putInt("coat-${car.folder}", rgb).apply() }
    }

    /** How light the paint is in the pictures as rendered, 0..1: the middle of what is under the masks. */
    private fun middle(dir: String) = when (dir) { "stage" -> .65f; "stage-tiago" -> .39f; "tiago" -> .51f; else -> .66f }

    /** Light and shade to the new colour: the middle one becomes [rgb], and part of the difference stays white, which is the shine. */
    fun matrix(rgb: Int, mid: Float) = FloatArray(20).also { m ->
        for (i in 0..2) { val c = (rgb shr (16 - 8 * i) and 255) / 255f; val k = c / mid + SHINE
            m[i * 5] = .2126f * k; m[i * 5 + 1] = .7152f * k; m[i * 5 + 2] = .0722f * k; m[i * 5 + 4] = -SHINE * mid * 255 }
        m[18] = 1f
    }
    /** Kept from picture to picture: the camera moves ask for one every few milliseconds. */
    private var spare: Bitmap? = null; private var spareMask: Bitmap? = null
    private const val SHINE = .5f
    private val toAlpha = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f)))

    /** [b] = the picture [dir]/[name], repainted in the colour of [car]; the same one back when there is nothing to do. */
    @Synchronized fun on(assets: AssetManager, dir: String, name: String, b: Bitmap, car: CarModel = Cars.now): Bitmap {
        val rgb = of(car) ?: return b
        val mask = try { assets.open("$dir/paint/$name.webp").use { it.readBytes() } } catch (_: java.io.FileNotFoundException) { null }?.let { x ->
            fun read(o: BitmapFactory.Options) = BitmapFactory.decodeByteArray(x, 0, x.size, o)
            runCatching { read(BitmapFactory.Options().apply { inMutable = true; inBitmap = spareMask }) }.getOrNull() ?: read(BitmapFactory.Options().apply { inMutable = true }) } ?: return b
        val out = if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true); val w = out.width.toFloat(); val h = out.height.toFloat()
        val new = spare?.takeIf { it.width == out.width && it.height == out.height }?.apply { eraseColor(0) } ?: Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
        Canvas(new).apply { // the whole picture in the new colour, then only what the mask lets through
            drawBitmap(out, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix(rgb, middle(dir))) })
            drawBitmap(mask, null, android.graphics.RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = toAlpha; xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        }
        Canvas(out).drawBitmap(new, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) })
        if (out.width < 1000) { spare = new; spareMask = mask }; return out
    }

    val COLOURS = listOf("White" to 0xF2F3F4, "Silver" to 0xB4B8BC, "Grey" to 0x6E7378, "Black" to 0x17181B, "Red" to 0xB3202A, "Copper" to 0xA5552B, "Yellow" to 0xD9A51F, "Lime" to 0x9DB530, "Green" to 0x3F7350, "Teal" to 0x2C7F8F, "Blue" to 0x1F4FA8, "Plum" to 0x5A2F55)
}

/** The paint of the car in use: as rendered, a dozen colours, or one you mix. */
@Composable
fun CoatPicker() = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val ctx = LocalContext.current; val now = Coat.of(); var mix by remember { mutableStateOf(now != null && Coat.COLOURS.none { it.second == now }) }
    Text("Your colour", color = Ink, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    @Composable fun dot(name: String, rgb: Int, on: Boolean, m: Modifier, pick: () -> Unit) = Box(m.aspectRatio(1f).widthIn(max = 52.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = pick).semantics { contentDescription = name }
        .then(if (on) Modifier.border(3.dp, Ink, CircleShape).padding(6.dp) else Modifier.padding(3.dp)).clip(CircleShape).background(Color(0xFF000000.toInt() or rgb)).border(1.dp, Ink.copy(alpha = .25f), CircleShape))
    Coat.COLOURS.chunked(6).forEach { row -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { row.forEach { (n, c) -> dot(n, c, !mix && now == c, Modifier.weight(1f)) { mix = false; Coat.set(ctx, c) } } } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("As it came", if (now == null) Ink else Dim, Modifier.selectable(now == null, role = Role.RadioButton) { mix = false; Coat.set(ctx, null) }, big = true)
        Chip("Mix your own", if (mix) Ink else Dim, Modifier.selectable(mix, role = Role.RadioButton) { mix = true }, big = true)
    }
    if (mix) { val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV((now ?: 0x2C7F8F) or (0xFF shl 24), it) } }; var v by remember { mutableStateOf(hsv.toList()) }
        listOf(Triple("Colour", 360f, 0), Triple("Strength", 1f, 1), Triple("Lightness", 1f, 2)).forEach { (n, top, i) -> Row(verticalAlignment = Alignment.CenterVertically) { Text(n, Modifier.widthIn(min = 84.dp), color = Soft, fontSize = 14.sp)
            // kept when you let go, so the car is repainted once
            Slider(v[i], { x -> v = v.toMutableList().also { it[i] = x } }, Modifier.weight(1f).semantics { contentDescription = n }, valueRange = 0f..top, onValueChangeFinished = { Coat.set(ctx, android.graphics.Color.HSVToColor(v.toFloatArray()) and 0xFFFFFF) })
            if (i == 0) Box(Modifier.padding(start = 10.dp).widthIn(min = 32.dp).aspectRatio(1f).clip(CircleShape).background(Color(android.graphics.Color.HSVToColor(v.toFloatArray())))) } } }
}
