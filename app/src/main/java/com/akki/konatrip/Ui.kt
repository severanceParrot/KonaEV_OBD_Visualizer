package com.akki.konatrip

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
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
val Accent = Ink             // "good" is just white
val Blue = Color(0xFF5B9BFF)
val Green = Color(0xFF2EE59D)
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

/** Efficiency as a colour: blue when frugal (9 kWh/100 km), through to orange when heavy (18). */
fun consColor(v: Double): Color = if (v.isNaN()) Dim else lerp(Blue, Amber, ((v - 9) / 9).coerceIn(0.0, 1.0).toFloat())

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
    Text(title, fontSize = 30.sp, fontWeight = FontWeight.Medium, color = Ink, letterSpacing = (-0.5).sp)
    if (sub != null) Text(sub, color = Dim, fontSize = 14.sp)
}

@Composable
fun Panel(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardC).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    if (title != null) Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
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

