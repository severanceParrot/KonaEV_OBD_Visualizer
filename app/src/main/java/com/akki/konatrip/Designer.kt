package com.akki.konatrip

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlin.math.roundToInt

/**
 * The dashboard designer: the phone's dashboard at its real size, changed in place ([PhoneDesigner]). Where the car shows the tiles
 * instead of the drawn screen, their pages are designed here too. Every change saves at once.
 */
@Composable
fun DesignerScreen(live: LiveState, car: CarData, savedAt: Long, back: () -> Unit, startTab: Int = 0) {
    val ctx = LocalContext.current
    val tiles = remember { !Cars.now.drawn(ctx) } // the drawn car screen has its own list in Settings
    var tab by rememberSaveable { mutableIntStateOf(if (tiles) startTab else 0) }
    val trips = remember { TripStore.list(ctx) }
    val tally by produceState<Tally?>(null) { value = withContext(Dispatchers.IO) { sinceCharge(ctx, car)?.first } }
    val snap = Snap(car, live, trips, tally, tariff = Prefs.tariff(ctx))
    val tabs: @Composable () -> Unit = { if (tiles) Segmented(listOf("Phone", "Car screen"), tab) { tab = it } }
    if (tab == 0) PhoneDesigner(snap, back, tabs) else CarDesigner(snap, back, tabs)
}

@Composable
private fun Head(title: String, back: () -> Unit, name: String = "Done", action: String? = null, act: () -> Unit = {}) =
    Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
        TextButton(back, Modifier.align(Alignment.CenterStart)) { Text("‹ $name", color = Ink, fontSize = 16.sp) }
        Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
        if (action != null) TextButton(act, Modifier.align(Alignment.CenterEnd)) { Text(action, color = Dim, fontSize = 16.sp) }
    }

@Composable
private fun ResetDialog(close: () -> Unit, reset: () -> Unit) = AlertDialog(
    onDismissRequest = close, title = { Text("Reset it?") }, text = { Text("Puts back the original layout.") },
    confirmButton = { TextButton(onClick = { reset(); close() }) { Text("Reset", color = Ink) } }, dismissButton = { TextButton(onClick = close) { Text("Cancel", color = Dim) } })

/** Your dashboard as it looks on Home. Tap a widget to resize, move or remove it; hold one to drag it somewhere else. */
@Composable
private fun PhoneDesigner(snap: Snap, back: () -> Unit, tabs: @Composable () -> Unit) {
    val ctx = LocalContext.current; val touch = LocalHapticFeedback.current
    var ids by remember { mutableStateOf(Dash.phone(ctx)) }
    var sel by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    fun save(l: List<String>) { ids = l; Dash.setPhone(ctx, l) }
    fun at(id: String) = ids.indexOfFirst { Dash.id(it) == id }
    if (adding) return AddWidgets(ids, snap, { adding = false }) { id -> if (at(id) < 0) save(ids + id) else if (ids.size > 1) save(ids.filter { Dash.id(it) != id }); if (at(sel ?: "") < 0) sel = null }
    BackHandler { if (sel != null) sel = null else back() }

    val grid = rememberLazyGridState(); val flow = Dash.flow(ids)
    var drag by remember { mutableStateOf<String?>(null) }; var finger by remember { mutableStateOf(Offset.Zero) }; var grip by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }; var over by remember { mutableStateOf<String?>(null) }; var held by remember { mutableStateOf(false) } // whether what you hold was full width
    fun under(p: Offset) = grid.layoutInfo.let { g -> g.visibleItemsInfo.firstOrNull { it.key != HEAD && Rect(Offset(it.offset.x.toFloat(), (it.offset.y - g.viewportStartOffset).toFloat()), Size(it.size.width.toFloat(), it.size.height.toFloat())).contains(p) } }
    /** Puts the dragged widget where the finger is; [over] stops two of different height from trading places back and forth. */
    fun settle() { val id = drag ?: return; val t = under(finger)?.key as String?
        if (t == null || t == id) over = null else if (t != over) { over = t; save(ids.move(at(id), at(t))); touch.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
    // near the top or bottom edge the dashboard scrolls along, faster the closer to it
    fun pull(): Float { val high = grid.layoutInfo.viewportSize.height; val edge = high * .14f; return if (drag == null) 0f else if (finger.y < edge) (finger.y - edge) * .12f else if (finger.y > high - edge) (finger.y - high + edge) * .12f else 0f }
    val pulling by remember { derivedStateOf { pull() != 0f } }
    LaunchedEffect(pulling) { while (pulling) { withFrameMillis { }; if (grid.scrollBy(pull()) != 0f) settle() } }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Head("Dashboard", back, action = "Reset") { reset = true }
        Box(Modifier.weight(1f)) {
            LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("board").pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { p -> under(p)?.let { drag = it.key as String; sel = null; finger = p; over = null; size = it.size; held = it.size.width > grid.layoutInfo.viewportSize.width * .6f; grip = p - Offset(it.offset.x.toFloat(), (it.offset.y - grid.layoutInfo.viewportStartOffset).toFloat()); touch.performHapticFeedback(HapticFeedbackType.LongPress) } },
                    onDragEnd = { drag = null }, onDragCancel = { drag = null }) { ch, d -> if (drag != null) { ch.consume(); finger += d; settle() } }
            }, state = grid, contentPadding = PaddingValues(top = 8.dp, bottom = 136.dp), horizontalArrangement = Arrangement.spacedBy(GAP), verticalArrangement = Arrangement.spacedBy(GAP)) {
                item(HEAD, span = { GridItemSpan(2) }) { Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    tabs(); Text("Tap a widget to change it. Hold and drag to move it.", color = Dim, fontSize = 13.sp, textAlign = TextAlign.Center) } }
                items(flow, { it.first }, { GridItemSpan(if (it.second) 2 else 1) }) { (id, wide) ->
                    val w = Widgets.get(id)!!; val on = id == sel
                    Box(Modifier.animateItem().clip(RoundedCornerShape(24.dp)).then(if (on) Modifier.border(2.dp, Blue, RoundedCornerShape(24.dp)) else Modifier)
                        .selectable(on) { sel = if (on) null else id }.testTag("w:$id").alpha(if (id == drag) .18f else 1f)) { WidgetCell(w, snap, wide, true, Modifier.fillMaxWidth()) }
                }
            }
            drag?.let { id -> val d = LocalDensity.current // what you hold, under your finger
                Box(Modifier.padding(horizontal = 16.dp).offset { (finger - grip).round() }.size(with(d) { size.width.toDp() }, with(d) { size.height.toDp() }).graphicsLayer { scaleX = 1.04f; scaleY = 1.04f }
                    .shadow(16.dp, RoundedCornerShape(24.dp)).background(Bg, RoundedCornerShape(24.dp))) { WidgetCell(Widgets.get(id)!!, snap, held, true, Modifier.fillMaxSize()) } }
            if (drag == null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Bg, Bg))).padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 16.dp)) {
                val id = sel?.takeIf { at(it) >= 0 }
                if (id == null) BigButton("Add widgets", Icons24.PLUS) { adding = true } else Tools(Widgets.get(id)!!, ids[at(id)], flow.first { it.first == id }.second, at(id) > 0, ids.lastIndex > at(id), ids.size > 1,
                    { full -> save(ids.map { if (Dash.id(it) == id) Dash.sized(it, full) else it }) }, { by -> save(ids.move(at(id), at(id) + by)) }, { save(ids.filter { Dash.id(it) != id }); sel = null })
            }
        }
    }
    LaunchedEffect(sel) { sel?.let { id -> // clear of the tools that just came up
        val g = grid.layoutInfo; g.visibleItemsInfo.firstOrNull { it.key == id }?.let { val low = it.offset.y - g.viewportStartOffset + it.size.height - (g.viewportSize.height - g.afterContentPadding); if (low > 0) grid.animateScrollBy(low.toFloat()) } } }
    if (reset) ResetDialog({ reset = false }) { save(Dash.PHONE_DEFAULT); sel = null }
}
private const val HEAD = "head"

/** What you can do with the widget you tapped. */
@Composable
private fun Tools(w: Widget, token: String, fills: Boolean, up: Boolean, down: Boolean, drop: Boolean, size: (Boolean) -> Unit, move: (Int) -> Unit, remove: () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(CardC).border(1.dp, Edge, RoundedCornerShape(24.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(w.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (w.big) Text("Always full width", color = Dim, fontSize = 13.sp) else if (fills && !Dash.wide(token)) Text("Fills the row until another half joins it", color = Dim, fontSize = 13.sp) }
            TextButton(remove, enabled = drop) { Text("Remove", color = if (drop) Red else Dim, fontSize = 15.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (w.big) Spacer(Modifier.weight(1f)) else Row(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(Bg).padding(4.dp)) {
                listOf("Half" to false, "Full width" to true).forEach { (name, full) -> val on = Dash.wide(token) == full
                    Text(name, color = if (on) Bg else Soft, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).background(if (on) Ink else Color.Transparent).selectable(on, role = Role.RadioButton) { size(full) }.padding(vertical = 10.dp)) } }
            listOf(Triple("Move earlier", -1, up), Triple("Move later", 1, down)).forEach { (name, by, can) ->
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(Bg).clickable(can, name) { move(by) }, contentAlignment = Alignment.Center) { Ico(if (by < 0) Icons24.UP else Icons24.DOWN, if (can) Ink else Dim.copy(alpha = .35f), 20.dp, name) } }
        }
    }

/** Everything the car in use can show, as it would look; a tap puts it on the dashboard or takes it off. */
@Composable
private fun AddWidgets(ids: List<String>, snap: Snap, close: () -> Unit, toggle: (String) -> Unit) {
    BackHandler { close() }
    val all = Widgets.offered; val groups = all.map { it.group }.distinct(); var filter by rememberSaveable { mutableStateOf("All") }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Head("Add widgets", close, "Back")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { (listOf("All") + groups).forEach { g -> val on = g == filter
            Text(g, color = if (on) Bg else Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Ink else CardC).selectable(on, role = Role.Tab) { filter = g }.padding(horizontal = 14.dp, vertical = 10.dp)) } }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f).padding(horizontal = 16.dp).testTag("offer"), contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp), horizontalArrangement = Arrangement.spacedBy(GAP), verticalArrangement = Arrangement.spacedBy(GAP)) {
            groups.filter { filter == "All" || it == filter }.forEach { g ->
                item("g:$g", { GridItemSpan(2) }) { Text(g, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp)) }
                val here = all.filter { it.group == g }; val lone = here.filter { !it.big }.let { l -> l.last().takeIf { l.size % 2 == 1 } } // fills its row
                items(here, { it.id }, { GridItemSpan(if (it.big || it == lone) 2 else 1) }) { w -> val on = ids.any { Dash.id(it) == w.id }
                    Box(Modifier.clip(RoundedCornerShape(24.dp)).then(if (on) Modifier.border(2.dp, Blue, RoundedCornerShape(24.dp)) else Modifier).toggleable(on, role = Role.Checkbox) { toggle(w.id) }.testTag("add:${w.id}")) {
                        WidgetCell(w, snap, w.big || w == lone, true, Modifier.fillMaxWidth())
                        Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp).clip(RoundedCornerShape(50)).background(if (on) Blue else Color.White.copy(alpha = .14f)), contentAlignment = Alignment.Center) { Ico(if (on) Icons24.CHECK else Icons24.PLUS, if (on) Bg else Ink, 14.dp) }
                    } }
            }
        }
    }
}

/** The tile pages of the car screen: a preview on top, then the pages, their readings and what you can add. */
@Composable
private fun CarDesigner(snap: Snap, back: () -> Unit, tabs: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var pages by remember { mutableStateOf(Dash.car(ctx)) }
    var sel by rememberSaveable { mutableIntStateOf(0) }
    var reset by remember { mutableStateOf(false) }
    fun savePages(l: List<CarPage>) { pages = l; Dash.setCar(ctx, l); sel = sel.coerceIn(0, l.size - 1) }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Head("Dashboard", back, action = "Reset") { reset = true }
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tabs()
            CarPreview(pages, sel, snap, Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(10.dp)).border(BorderStroke(1.dp, Edge), RoundedCornerShape(10.dp))) { sel = it }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    Widgets.offered.filter { !it.phoneOnly && !it.big && it.id !in pg.tiles }.groupBy { it.group }.forEach { (g, ws) ->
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
            Spacer(Modifier.height(24.dp))
        }
    }
    if (reset) ResetDialog({ reset = false }) { savePages(Dash.CAR_DEFAULT); sel = 0 }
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
private fun Segmented(options: List<String>, selected: Int, pick: (Int) -> Unit) =
    Row(Modifier.clip(RoundedCornerShape(50)).background(CardC).padding(3.dp)) {
        options.forEachIndexed { i, o ->
            Text(o, color = if (i == selected) Bg else Dim, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (i == selected) Ink else Color.Transparent)
                    .clickable { pick(i) }.padding(horizontal = 12.dp, vertical = 6.dp))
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
                     onClick: (() -> Unit)? = null, remove: (() -> Unit)?, visual: @Composable () -> Unit) =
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
