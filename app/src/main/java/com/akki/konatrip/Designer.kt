package com.akki.konatrip

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** Car screen shapes the preview can show: the full head unit screen and the two split screen cards. */
/**
 * The dashboard designer. A live preview stays pinned on top; under it, what's on the dashboard now (drag ≡ to
 * reorder, drag past the end or tap ✕ to remove), then everything you can add, as cards showing what each one
 * looks like. Every change saves at once and shows in the preview.
 */
@Composable
fun DesignerScreen(live: LiveState, car: CarData, savedAt: Long, back: () -> Unit, startTab: Int = 0) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var phone by remember { mutableStateOf(Dash.phone(ctx)) }
    var pages by remember { mutableStateOf(Dash.car(ctx)) }
    var sel by rememberSaveable { mutableIntStateOf(0) }
    var reset by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("All") }
    val trips = remember { TripStore.list(ctx) }
    val tally by produceState<Tally?>(null) { value = withContext(Dispatchers.IO) { sinceCharge(ctx, car)?.first } }
    val snap = Snap(car, live, trips, tally, tariff = Prefs.tariff(ctx))
    fun savePhone(l: List<String>) { phone = l; Dash.setPhone(ctx, l) }
    fun savePages(l: List<CarPage>) { pages = l; Dash.setCar(ctx, l); sel = sel.coerceIn(0, l.size - 1) }
    BackHandler { back() }

    Column(Modifier.fillMaxSize().background(Bg)) {
        // ---- title and tabs ----
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text("‹ Done", color = Ink, fontSize = 16.sp) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { reset = true }) { Text("Reset", color = Dim) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Dashboards", fontSize = 26.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.weight(1f))
            Segmented(listOf("Phone", "Car screen"), tab) { tab = it }
        }

        // ---- live preview, pinned ----
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (tab == 0) {
                Box(Modifier.width(188.dp).height(330.dp).clip(RoundedCornerShape(26.dp)).border(BorderStroke(5.dp, Edge), RoundedCornerShape(26.dp)).padding(5.dp).clip(RoundedCornerShape(21.dp))) {
                    Scaled(412.dp, Modifier.fillMaxSize(), fit = false) {
                        Column(Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(vertical = 20.dp)) { MyReadings(phone, snap, trips) } }
                }
                Text("Live preview · scroll it", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            } else {
                CarPreview(pages, sel, snap, Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(10.dp))
                    .border(BorderStroke(1.dp, Edge), RoundedCornerShape(10.dp))) { sel = it }
                Text("Tap a tab · in the car, tap a tile for details", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Edge))

        // ---- what's on it, then what you can add ----
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tab == 0) {
                SectionTitle("On your home screen", "Drag ≡ to reorder. Pick left, right or full width. Drag past the end, or tap ✕, to remove.")
                val sides = Dash.sides(phone)
                fun drop(id: String) { if (phone.size > 1) savePhone(phone.filter { Dash.id(it) != id }) }
                DragList(phone, { Dash.id(it) }, onMove = { a, b -> savePhone(phone.move(a, b)) }, onRemove = { drop(Dash.id(it)) }) { t, state, handle ->
                    val w = Widgets.get(Dash.id(t)) ?: return@DragList
                    ItemCard(w.name, if (w.big) "Full width section" else w.group, state, handle, remove = if (phone.size > 1) { { drop(w.id) } } else null,
                        extra = if (w.big) null else { {
                            val opts = listOf("l", "r", "w")
                            Segmented(listOf("Left", "Right", "Full"), opts.indexOf(sides[w.id] ?: "l"), small = true, modifier = Modifier.testTag("place:${w.id}")) { i ->
                                savePhone(phone.map { if (Dash.id(it) == w.id) Dash.placed(it, opts[i]) else it })
                            }
                        } }) {
                        WidgetThumb(w, snap, trips, Modifier.width(104.dp).height(56.dp))
                    }
                }
                SectionTitle("Add widgets", "Tap a card to add it. Values are your car's latest.")
                val left = Widgets.all.filter { w -> phone.none { Dash.id(it) == w.id } }
                if (left.isEmpty()) Note("Everything is on your dashboard.")
                val groups = left.map { it.group }.distinct()
                Chips(listOf("All") + groups, filter.takeIf { it in groups } ?: "All") { filter = it }
                left.filter { filter !in groups || it.group == filter }.groupBy { it.group }.forEach { (g, ws) ->
                    GroupLabel(g)
                    (ws.filter { it.big }.map { listOf(it) } + ws.filter { !it.big }.chunked(2)).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { w -> AddCard(w.label, Modifier.weight(1f).testTag("add:${w.id}"), { savePhone(phone + w.id) }) {
                                WidgetThumb(w, snap, trips, Modifier.fillMaxWidth().height(if (w.big) 120.dp else 84.dp))
                            } }
                            if (row.size == 1 && !row[0].big) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else {
                SectionTitle("Pages", "Tabs in the car, up to ${Dash.MAX_PAGES}. Tap one to edit it, drag ≡ to reorder.")
                val pageKey = { p: CarPage -> p.builtin ?: "c${System.identityHashCode(p)}" }
                DragList(pages, pageKey, onMove = { a, b -> val s = pages[sel]; savePages(pages.move(a, b)); sel = pages.indexOf(s) },
                    onRemove = { p -> if (pages.size > 1) savePages(pages - p) }) { p, state, handle ->
                    val i = pages.indexOf(p)
                    ItemCard(p.name, if (p.builtin != null) "Built in" else "${p.tiles.size} of ${Dash.MAX_TILES} readings", state, handle,
                        selected = i == sel, onClick = { sel = i }, remove = if (pages.size > 1) { { savePages(pages - p) } } else null) {
                        CarThumb(p, snap, Modifier.width(104.dp))
                    }
                }
                pages.getOrNull(sel)?.takeIf { it.builtin == null }?.let { pg ->
                    SectionTitle("Readings on this page", "Up to ${Dash.MAX_TILES}. Android Auto may show fewer while driving.")
                    OutlinedTextField(pg.title, { v -> savePages(pages.replace(sel, pg.copy(title = v.take(24)))) }, label = { Text("Page title") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Ink, unfocusedBorderColor = Edge, focusedLabelColor = Ink))
                    if (pg.tiles.isEmpty()) Note("No readings yet. Add some below.")
                    DragList(pg.tiles, { it }, onMove = { a, b -> savePages(pages.replace(sel, pg.copy(tiles = pg.tiles.move(a, b)))) },
                        onRemove = { id -> savePages(pages.replace(sel, pg.copy(tiles = pg.tiles - id))) }) { id, state, handle ->
                        val w = Widgets.get(id) ?: return@DragList
                        ItemCard(w.name, w.group, state, handle, remove = { savePages(pages.replace(sel, pg.copy(tiles = pg.tiles - id))) }) {
                            CarTileThumb(w, snap, Modifier.width(104.dp))
                        }
                    }
                    if (pg.tiles.size < Dash.MAX_TILES) {
                        SectionTitle("Add readings", "Tap a card to add it to this page.")
                        Widgets.all.filter { !it.phoneOnly && !it.big && it.id !in pg.tiles }.groupBy { it.group }.forEach { (g, ws) ->
                            GroupLabel(g)
                            ws.chunked(2).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    row.forEach { w -> AddCard(w.label, Modifier.weight(1f).testTag("add:${w.id}"), {
                                        savePages(pages.replace(sel, pg.copy(tiles = pg.tiles + w.id))) }) {
                                        CarTileThumb(w, snap, Modifier.fillMaxWidth())
                                    } }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                if (pages.size < Dash.MAX_PAGES) SectionTitle("Add a page", "Your own page of readings, or a built-in page you removed.")
                val adds = listOf(CarPage(title = "My page", tiles = listOf("outside", "cabin", "batt"))) +
                    Dash.BUILTIN.keys.filter { k -> pages.none { it.builtin == k } }.map { CarPage(it) }
                if (pages.size < Dash.MAX_PAGES) adds.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { p -> AddCard(if (p.builtin == null) "Your own page" else p.name, Modifier.weight(1f), {
                            savePages(pages + p); sel = pages.size - 1 }) { CarThumb(p, snap, Modifier.fillMaxWidth()) } }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        title = { Text(if (tab == 0) "Reset your readings?" else "Reset the car screen?") },
        text = { Text("Puts back the original layout.") },
        confirmButton = { TextButton(onClick = { if (tab == 0) savePhone(Dash.PHONE_DEFAULT) else { savePages(Dash.CAR_DEFAULT); sel = 0 }; reset = false }) { Text("Reset", color = Ink) } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text("Cancel", color = Dim) } },
    )
}

private fun <T> List<T>.move(from: Int, to: Int) = toMutableList().also { it.add(to, it.removeAt(from)) }
private fun <T> List<T>.replace(i: Int, v: T) = toMutableList().also { it[i] = v }

@Composable
private fun SectionTitle(title: String, sub: String) = Column(Modifier.padding(top = 10.dp)) {
    Text(title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    Text(sub, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
}

@Composable
private fun GroupLabel(g: String) =
    Text(g.uppercase(), color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.sp, modifier = Modifier.padding(top = 6.dp))

/** A small black/white segmented control. */
@Composable
private fun Segmented(options: List<String>, selected: Int, small: Boolean = false, modifier: Modifier = Modifier, pick: (Int) -> Unit) =
    Row(modifier.clip(RoundedCornerShape(50)).background(CardC).padding(3.dp)) {
        options.forEachIndexed { i, o ->
            Text(o, color = if (i == selected) Bg else Dim, fontSize = if (small) 11.sp else 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (i == selected) Ink else Color.Transparent)
                    .clickable { pick(i) }.padding(horizontal = if (small) 8.dp else 12.dp, vertical = if (small) 4.dp else 6.dp))
        }
    }

/** One row of category chips that scrolls sideways. */
@Composable
private fun Chips(options: List<String>, selected: String, pick: (String) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o ->
            Text(o, color = if (o == selected) Bg else Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (o == selected) Ink else CardC).clickable { pick(o) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }

/** Drag state of one row: 0 still, 1 being dragged, 2 dragged past the end (let go to remove). */
private typealias DragState = Int

/**
 * A column you reorder by dragging each row's handle. Rows swap as the dragged one passes half of its neighbour;
 * dragging the last row on past the end of the list and letting go removes it.
 */
@Composable
private fun <T> DragList(items: List<T>, key: (T) -> String, onMove: (Int, Int) -> Unit, onRemove: (T) -> Unit,
                         row: @Composable (T, DragState, Modifier) -> Unit) {
    var dragKey by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var removing by remember { mutableStateOf(false) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val gap = with(LocalDensity.current) { 8.dp.toPx() }
    val now by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    val remove by rememberUpdatedState(onRemove)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            val k = key(item)
            key(k) {
                val dragging = k == dragKey
                Box(Modifier.zIndex(if (dragging) 1f else 0f).onSizeChanged { heights[k] = it.height }
                    .graphicsLayer { translationY = if (dragging) offset else 0f; if (dragging) { scaleX = 1.02f; scaleY = 1.02f } }) {
                    row(item, if (!dragging) 0 else if (removing) 2 else 1, Modifier.testTag("drag:$k").pointerInput(k) {
                        detectDragGestures(
                            onDragStart = { dragKey = k; offset = 0f; removing = false },
                            onDragEnd = { if (removing) now.firstOrNull { key(it) == k }?.let(remove); dragKey = null; offset = 0f; removing = false },
                            onDragCancel = { dragKey = null; offset = 0f; removing = false },
                        ) { ch, d ->
                            ch.consume(); offset += d.y
                            val l = now; val i = l.indexOfFirst { key(it) == k }
                            val next = l.getOrNull(i + 1)?.let { heights[key(it)] ?: 0 }
                            val prev = l.getOrNull(i - 1)?.let { heights[key(it)] ?: 0 }
                            when {
                                next != null && offset > next / 2f -> { move(i, i + 1); offset -= next + gap }
                                prev != null && offset < -prev / 2f -> { move(i, i - 1); offset += prev + gap }
                            }
                            removing = next == null && offset > (heights[k] ?: 0) * 0.8f
                        }
                    })
                }
            }
        }
    }
}

/** A row in a "what's on it" list: handle, what it looks like, name, remove. */
@Composable
private fun ItemCard(title: String, sub: String, state: DragState, handle: Modifier, selected: Boolean = false,
                     onClick: (() -> Unit)? = null, remove: (() -> Unit)?, extra: (@Composable () -> Unit)? = null, visual: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(when (state) { 2 -> Red.copy(alpha = .25f); 1 -> Edge; else -> CardC })
        .border(BorderStroke(1.dp, if (selected) Ink else Color.Transparent), RoundedCornerShape(14.dp))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(handle.size(44.dp, 64.dp), contentAlignment = Alignment.Center) { Text("≡", color = if (state != 0) Ink else Dim, fontSize = 22.sp) }
        Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Bg)) { visual() }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(title, color = Ink, fontSize = 15.sp, maxLines = 2, lineHeight = 19.sp, overflow = TextOverflow.Ellipsis)
            Text(if (state == 2) "Let go to remove" else sub, color = if (state == 2) Ink else Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            extra?.let { Box(Modifier.padding(top = 6.dp)) { it() } }
        }
        if (remove != null) Box(Modifier.size(40.dp).clip(RoundedCornerShape(50)).clickable(onClick = remove), contentAlignment = Alignment.Center) {
            Text("✕", color = Dim, fontSize = 15.sp)
        }
    }

/** A card you can add: what it looks like on top, its name and + below. */
@Composable
private fun AddCard(name: String, modifier: Modifier, add: () -> Unit, visual: @Composable () -> Unit) =
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(CardC).clickable(onClick = add).padding(8.dp)) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Bg)) { visual() }
        Row(Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Ink, fontSize = 13.sp, maxLines = 2, lineHeight = 16.sp, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("+", color = Ink, fontSize = 20.sp, modifier = Modifier.padding(start = 6.dp, end = 2.dp))
        }
    }

/**
 * Lays [content] out as if it were [contentWidth] wide and shrinks it to fit. [fit] = scale down to show all of it
 * (it may be any height); otherwise fill the box's width and clip, for content that scrolls (it gets a fixed height).
 */
@Composable
fun Scaled(contentWidth: Dp, modifier: Modifier, fit: Boolean = true, content: @Composable () -> Unit) = Layout(content, modifier.clipToBounds()) { ms, c ->
    val cw = contentWidth.roundToPx()
    val s0 = c.maxWidth / cw.toFloat()
    val p = ms.first().measure(if (fit) Constraints(minWidth = cw, maxWidth = cw) else Constraints.fixed(cw, (c.maxHeight / s0).roundToInt()))
    val s = if (fit) minOf(s0, c.maxHeight / p.height.coerceAtLeast(1).toFloat()) else s0
    layout(c.maxWidth, c.maxHeight) {
        val x = if (fit) ((c.maxWidth - p.width * s) / 2).roundToInt() else 0
        val y = if (fit) ((c.maxHeight - p.height * s) / 2).roundToInt() else 0
        p.placeWithLayer(x, y) { scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0f) }
    }
}

/** What a phone widget looks like, with your car's values: the tile, or the whole section shrunk down. */
@Composable
private fun WidgetThumb(w: Widget, snap: Snap, trips: List<TripSummary>, modifier: Modifier) =
    if (w.big) Scaled(412.dp, modifier.padding(4.dp)) { Column(Modifier.background(Bg)) { DashRow(Dash.Line(full = w.id), snap, trips, still = true) } }
    else Scaled(176.dp, modifier.padding(4.dp)) { WidgetCell(w, snap, false, still = true) }

/** A car screen page as Android Auto shows it: tiles of a state icon, one value and a short label, 3 across. */
@Composable
private fun CarTiles(tiles: List<Tile>, modifier: Modifier = Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    tiles.take(6).chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { t ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val img = remember(t.glyph) { Glyphs.bitmap(t.glyph, 96).asImageBitmap() }
                    androidx.compose.foundation.Image(img, null, Modifier.size(40.dp))
                    Text(t.value, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.label, color = Dim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun CarThumb(page: CarPage, snap: Snap, modifier: Modifier) =
    Scaled(300.dp, modifier.aspectRatio(1.4f).background(Bg).padding(4.dp)) { CarTiles(page.tiles(snap), Modifier.padding(top = 6.dp)) }

/** One reading as it looks on the car screen. */
@Composable
private fun CarTileThumb(w: Widget, snap: Snap, modifier: Modifier) =
    Scaled(220.dp, modifier.aspectRatio(2.4f).background(Bg).padding(4.dp)) { CarTiles(CarPage(title = " ", tiles = listOf(w.id)).tiles(snap)) }

/** The car screen: the pages as tabs along the top (tap to switch, [onPick]), the open one's rows below. */
@Composable
fun CarPreview(pages: List<CarPage>, index: Int, snap: Snap, modifier: Modifier, onPick: (Int) -> Unit) {
    val shown = pages.take(Dash.MAX_PAGES)
    val page = shown.getOrNull(index.coerceIn(0, shown.size - 1)) ?: return
    Column(modifier.background(Bg)) {
        if (shown.size > 1) Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            shown.forEachIndexed { i, p ->
                Text(p.carName, color = if (p == page) Bg else Ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (p == page) Ink else Bg)
                        .clickable { onPick(i) }.padding(horizontal = 8.dp, vertical = 5.dp))
            }
        } else Text(page.carName, color = Ink, fontSize = 15.sp, modifier = Modifier.padding(12.dp))
        CarTiles(page.tiles(snap), Modifier.padding(top = 4.dp))
    }
}
