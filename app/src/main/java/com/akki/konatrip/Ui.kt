package com.akki.konatrip

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Icon
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

// Dark, with colour by area: green = energy and charging, blue = driving, orange = care and warnings.
// White carries the figures; grey the labels.
val Bg = Color(0xFF0B0D11)
val CardC = Color(0xFF171A1F)
val Edge = Color(0xFF2B3038)
val Ink = Color(0xFFF4F6F8)
val Dim = Color(0xFF98A0AB)
val Soft = Color(0xFFBCC4CE) // second data series
val Blue = Color(0xFF5B9BFF)
val Green = Color(0xFF2EE59D)
val Accent = Green // "good"
val Amber = Color(0xFFFF9142)
val Red = Color(0xFFFF5A5F)

val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Light), // no light cut bundled: big figures use regular
    Font(R.font.figtree_regular, FontWeight.Normal), Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold), Font(R.font.figtree_semibold, FontWeight.Bold),
)

/** The app's colours and typeface, for the app and the screenshot tests. */
@Composable
fun KonaTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(primary = Blue, onPrimary = Bg, background = Bg, surface = CardC, onSurface = Ink, secondaryContainer = Edge),
) {
    // same width for every digit, so live figures don't jitter
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = Figtree, fontFeatureSettings = "tnum", letterSpacing = 0.sp), content = content)
}

private val Yellow = Color(0xFFFFD166)
/** Efficiency as a colour: green when frugal (9 kWh/100 km), yellow in between, orange when heavy (18). */
fun consColor(v: Double): Color = if (v.isNaN()) Dim else ((v - 9) / 9).coerceIn(0.0, 1.0).toFloat().let { if (it < .5f) lerp(Green, Yellow, it * 2) else lerp(Yellow, Amber, it * 2 - 1) }

/** A row of choices, one selected, with the thumb sliding between them. */
@Composable
fun Segments(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val at by animateFloatAsState(selected.toFloat(), spring(dampingRatio = .82f, stiffness = 420f), label = "segment")
    BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(CardC).padding(4.dp)) {
        val w = maxWidth / options.size
        Box(Modifier.offset { IntOffset((w * at).roundToPx(), 0) }.width(w).fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(Ink))
        Row(Modifier.fillMaxHeight()) {
            options.forEachIndexed { i, o ->
                Box(Modifier.weight(1f).fillMaxHeight().selectable(i == selected, role = Role.Tab) { onSelect(i) }, contentAlignment = Alignment.Center) {
                    Text(o, color = if (i == selected) Bg else Soft, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

fun f(v: Double?, d: Int = 1): String = if (v == null || v.isNaN()) "–" else "%.${d}f".format(v)
fun f(v: Int?): String = v?.toString() ?: "–"
fun dateFmt(t: Long): String = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(t))
fun durFmt(min: Double): String = min.roundToInt().let { if (it < 60) "$it min" else "${it / 60} h ${it % 60} min" }

@Composable
fun Header(title: String, sub: String? = null) = Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
    Text(title, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = Ink, letterSpacing = (-0.5).sp)
    if (sub != null) Text(sub, color = Dim, fontSize = 14.sp)
}

/** A card's surface: the page's light falls on its top. */
@Composable
fun lit(tint: Color = LocalTint.current, by: Float = .13f) = Brush.verticalGradient(listOf(lerp(CardC, tint, by), CardC))

/** What a page has to say, in one line under the car. */
@Composable
fun Lead(text: String, sub: String? = null) = Column(Modifier.padding(bottom = 4.dp)) {
    Text(text, color = Ink, fontSize = 28.sp, lineHeight = 33.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.SemiBold)
    if (sub != null) Text(sub, color = Soft, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 6.dp))
}

/** Page margins inside the system bars. [hero] is how much is left clear at the top for the car. */
@Composable
fun pagePadding(hero: Int) = WindowInsets.systemBars.asPaddingValues().let {
    PaddingValues(16.dp, it.calculateTopPadding() + hero.dp, 16.dp, it.calculateBottomPadding() + 24.dp)
}

/** One of the app's own line icons, from its path on a 24 × 24 grid. */
@Composable
fun Ico(path: String, tint: Color = Ink, size: Dp = 24.dp, label: String? = null) {
    val v = remember(path) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
    }
    Icon(rememberVectorPainter(v), label, Modifier.size(size), tint)
}

object Icons24 {
    const val TYRE = "M12 3a9 9 0 1 0 .01 0M12 8a4 4 0 1 0 .01 0M12 3v5M12 16v5M3 12h5M16 12h5"
    const val TOOL = "M14.5 6.5a4.5 4.5 0 0 1 5.8 -1.3l-3 3 .8 2 2 .8 3 -3M14.5 6.5a4.5 4.5 0 0 0 -.3 5L4.5 18.2a2 2 0 0 0 2.8 2.8l7 -9.5"
    const val RUPEE = "M7 4h10M7 8.5h10M7 4c8 0 8 9 0 9l7 7"
    const val CELL = "M3 8.5h15.5v8H3zM21.5 11v3M6.5 11.5v2M10.5 11.5v2"
    const val ROUTE = "M6.5 19.5a2 2 0 1 0 0 -.1M17.5 5.5a2 2 0 1 0 0 -.1M8.5 19.5H15a3.5 3.5 0 0 0 0 -7H9a3.5 3.5 0 0 1 0 -7h6.5"
    const val BOLT = "M13 2.5L5.5 13.5H11l-1 8 7.5 -11H12z"
    const val DRIVE = "M4 16a8.5 8.5 0 1 1 16 0M12 14l4 -5"
    const val WARN = "M12 4L2.5 20h19zM12 10v4M12 17v.1"
    const val PLUG = "M7 4h10l2 7v6H5v-6zM9 17v3M15 17v3M9 8h6"
    const val GO = "M9 5l7 7 -7 7"
    const val BACK = "M15 5l-7 7 7 7"
    const val PLUS = "M12 5v14M5 12h14"
    const val TUNE = "M4 7h9M17 7h3M15 5v4M4 12h3M11 12h9M9 10v4M4 17h11M19 17h1M17 15v4"
}

/** The page's main thing to do. */
@Composable
fun BigButton(text: String, icon: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(16.dp)).background(Ink).clickable(role = Role.Button, onClick = onClick),
    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
) { Ico(icon, Bg, 20.dp); Text(text, color = Bg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp)) }

@Composable
fun Panel(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(lit()).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    if (title != null) Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    content()
}

@Composable
fun Stat(label: String, value: String, unit: String = "", modifier: Modifier = Modifier, color: Color = Ink, big: Boolean = false) =
    Column(modifier) {
        Text(label, color = Dim, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = color, fontSize = if (big) 38.sp else 22.sp, fontWeight = if (big) FontWeight.Light else FontWeight.Normal)
            if (unit.isNotEmpty()) Text(" $unit", color = Dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = if (big) 6.dp else 3.dp))
        }
    }

@Composable
fun Note(text: String) = Text(text, color = Dim, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
fun Chip(text: String, color: Color, modifier: Modifier = Modifier, big: Boolean = false) = Text(
    text, color = color, fontSize = if (big) 14.sp else 12.sp, fontWeight = FontWeight.SemiBold,
    modifier = modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = .14f)).padding(horizontal = if (big) 16.dp else 10.dp, vertical = if (big) 12.dp else 4.dp),
)

