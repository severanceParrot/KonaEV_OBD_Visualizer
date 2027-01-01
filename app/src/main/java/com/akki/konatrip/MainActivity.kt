package com.akki.konatrip

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.material3.Switch
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.IntentSenderRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key

import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.osmdroid.config.Configuration
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Configuration.getInstance().userAgentValue = packageName
        TripStore.upgrade(this)
        Units.load(this)
        val opening = if (b == null && !animationsOff(this)) Opening.of(this) else null
        setContent {
            KonaTheme { key(Cars.now) { App(if (Cars.unknown(this)) Page.CARS else Page.HOME, opening = opening) } }
        }
    }
}

/**
 * Four tabs with the car (see [Stage]) moving in one shot behind them, and settings at the top right of each. A page
 * opened from a tab goes back to that tab; back on a tab goes Home.
 */
@Composable
fun App(start: Page = Page.HOME, still: Boolean = animationsOff(LocalContext.current), opening: Opening? = null) {
    val ctx = LocalContext.current
    var page by rememberSaveable { mutableStateOf(start) }
    var tab by rememberSaveable { mutableStateOf(start.takeIf { it in TABS } ?: Page.HOME) }
    var back by rememberSaveable { mutableStateOf(tab) }
    var open by remember { mutableStateOf<TripSummary?>(null) }
    val live by TripService.live.collectAsState()
    // Live values when connected; anything missing falls back to the last value the car reported
    val saved = remember(live.running, live.recording, live.status) { CarStore.load(ctx) }
    val car = live.car.or(saved)
    val savedAt = remember(live.running, live.recording, live.status) { CarStore.savedAt(ctx) }
    val past = remember { mutableStateListOf<Pair<Long, LiveState>>() } // the last minutes, for the live graph
    LaunchedEffect(live) { val now = System.currentTimeMillis(); if (live.car.powerKw != null) past += now to live; past.removeAll { it.first < now - PAST } }
    val stage = remember { Stage(still).also { it.page = start } }
    val kept = rememberSaveableStateHolder()
    fun go(to: Page) { back = if (page == Page.SETUP && (to == Page.CARE || to == Page.CARS)) page else tab; if (to in TABS) { tab = to; back = Page.HOME } else kept.removeState(to); stage.scroll = 0f; page = to }
    BackHandler(page != Page.HOME) { go(back) }
    BackHandler(open != null) { open = null }
    // Ask again on launch if location was turned off (or "all the time" is missing once a car is chosen)
    val askLocation = rememberLocationAsk()
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!asked) { asked = true
            if (!has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) || (AutoStart.car(ctx) != null && !has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION))) askLocation() }
    }
    val shown = if (page == Page.HOME && live.recording) Page.DRIVE else page // Home turns into the drive when you set off
    stage.page = shown; stage.plugged = live.charge != null; stage.dc = live.charge?.dc == true
    if (still) stage.step(0f)
    else LaunchedEffect(stage) { stage.run() }
    val inset = WindowInsets.systemBars.asPaddingValues()
    if (opening != null) { // the car waits outside until the mark comes apart
        val wait by remember { derivedStateOf { opening.playing && !opening.parting } }
        LaunchedEffect(wait) { stage.waiting = wait }
    }
    val rise = Modifier.graphicsLayer { alpha = if (opening?.playing == true) opening.part(250f, 650f) else 1f }

    CompositionLocalProvider(LocalStage provides stage, LocalStill provides still, LocalOpening provides opening) {
        Box(Modifier.fillMaxSize().background(Bg)) {
            StageView(stage, still, inset.calculateTopPadding())
            AnimatedContent(
                targetState = open ?: shown,
                modifier = rise,
                transitionSpec = {
                    // pages lie side by side in the order of the tabs: the new one comes from its own side, the old one is gone at once
                    fun at(x: Any) = (x as? Page ?: Page.TRIPS).ordinal * 2 + if (x is TripSummary) 1 else 0
                    val d = if (at(targetState) < at(initialState)) -1 else 1
                    if (still) fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                    else (fadeIn(tween(300, 110)) + slideInHorizontally(spring(.95f, 320f)) { d * it / 10 }) togetherWith (fadeOut(tween(130)) + slideOutHorizontally(tween(200)) { -d * it / 24 })
                },
                label = "page",
            ) { target ->
                if (target is TripSummary) { CoversStage(); CompositionLocalProvider(LocalTint provides Blue) { TripDetail(target) { open = null } } }
                else kept.SaveableStateProvider(target) {
                    CompositionLocalProvider(LocalTint provides (target as Page).tint) {
                        when (target) {
                            Page.HOME -> HomeScreen(live, car, savedAt, { open = it }, ::go)
                            Page.TRIPS -> TripsScreen(live, car) { open = it }
                            Page.DRIVE -> DriveScreen(live, car, past)
                            Page.CHARGE -> { var edits by remember { mutableIntStateOf(0) }
                                val sessions = remember(live.charge == null, edits) { ChargeLog.list(ctx) }
                                ChargingScreen(ChargeLog.withLive(sessions, live.charge), remember { allPer100(TripStore.listCached(ctx)) }, live.charge != null,
                                    kw = -(live.car.powerKw ?: 0.0), battC = live.car.battMaxC,
                                    onDelete = { ChargeLog.delete(ctx, it); edits++ }) { ChargeLog.update(ctx, it); edits++ } }
                            Page.HEALTH -> HealthScreen(live, car, savedAt, ::go)
                            Page.TYRES -> TyresScreen(car, savedAt)
                            Page.CARE -> CareScreen(car) { go(back) }
                            Page.SETUP -> SetupScreen(::go)
                            Page.CARS -> CarsScreen { go(Page.HOME) }
                            Page.DESIGNER -> Box(Modifier.background(Bg).systemBarsPadding()) { DesignerScreen(live, car, savedAt, { go(tab) }) }
                        }
                    }
                }
            }
            if (open == null && !stage.covered && shown != Page.DESIGNER) {
                val top = shown in TABS || shown == Page.DRIVE
                if (shown != Page.CARE) TopBar(stage, inset.calculateTopPadding(), back = if (top) null else ({ go(back) }), settings = if (top) ({ go(Page.SETUP) }) else null)
                if (shown == Page.SETUP || shown == Page.CARS) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(inset.calculateBottomPadding() + 16.dp).background(Brush.verticalGradient(0f to Color.Transparent, .5f to Bg)))
                else TabBar(tab, inset.calculateBottomPadding(), still, Modifier.align(Alignment.BottomCenter).then(rise)) { go(it) }
            }
            if (opening != null) OpeningView(opening)
        }
    }
}

/** Settings on a tab, back on a page opened from one. A tab's name joins it once its heading has scrolled away. */
@Composable
private fun TopBar(stage: Stage, inset: Dp, back: (() -> Unit)?, settings: (() -> Unit)?) {
    fun up() = ((stage.scroll - 24) / 40).coerceIn(0f, 1f)
    val floor = if (stage.page.stage) pal.hero else Bg
    Row(Modifier.fillMaxWidth().drawBehind { drawRect(Brush.verticalGradient(.7f to floor, 1f to Color.Transparent), alpha = up()) }
        .padding(start = if (back == null) 20.dp else 8.dp, end = 16.dp, top = inset + 8.dp, bottom = 16.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = back), contentAlignment = Alignment.Center) { Ico(Icons24.BACK, size = 24.dp, label = "Back") }
        Text(stage.page.title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).graphicsLayer { if (back == null) { alpha = up(); translationY = (1 - up()) * 8.dp.toPx() } })
        if (settings != null) RoundButton(Icons24.GEAR, "Settings", onClick = settings)
    }
}

private val TAB_ICONS = listOf(Icons24.HOME, Icons24.ROUTE, Icons24.BOLT, Icons24.PULSE)

/** The four tabs, the one you are on under a pill that slides from the last. */
@Composable
private fun TabBar(tab: Page, inset: Dp, still: Boolean, modifier: Modifier, go: (Page) -> Unit) = Column(modifier.fillMaxWidth().background(Bg)) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Edge))
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 7.dp, bottom = inset + 7.dp).height(56.dp)) {
        val w = maxWidth / TABS.size; val at = w * TABS.indexOf(tab)
        val x by animateDpAsState(at, if (still) tween(0) else spring(.78f, 380f), label = "pill")
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x.roundToPx(), 0) }.width(w).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Ink))
        Row(Modifier.fillMaxSize()) { TABS.forEachIndexed { i, p ->
            val on = p == tab; val c by animateColorAsState(if (on) Bg else Dim, tween(240), label = "tab")
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).selectable(on, role = Role.Tab) { go(p) }, Arrangement.Center, Alignment.CenterHorizontally) {
                Ico(TAB_ICONS[i], c, 22.dp)
                Text(p.title, color = c, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 3.dp))
            }
        } }
    }
}

/**
 * A scrolling page. With a [title] it is a tab: its name, then [hero] left clear for the car. [cover] = a page inside
 * a page, with its own way back and no tab bar.
 */
@Composable
fun Screen(hero: Int = 64, title: String? = null, cover: Boolean = false, content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    if (!cover) ScrollsCar(scroll)
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(pagePadding(if (cover || title != null) 8 else hero, !cover)), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (title != null) { Header(title); Spacer(Modifier.height((hero - 80).dp)) }
        content()
    }
}

fun has(ctx: android.content.Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

// Play policy: explain location use in-app before Android's prompts. Android asks for location first, then "Allow all the time".
@Composable
fun rememberLocationAsk(): () -> Unit {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(false) }
    val bg = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val fg = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == true) bg.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("Location in the background") },
        text = { Text("Voltbook collects your location to draw the route of each trip, even when the app is closed or not in use. This only happens while a trip is recording, which starts when your phone connects to your car and shows a notification.\n\nYour routes stay on this phone. They are never uploaded or shared.\n\nNext, Android asks for location. Choose \"Allow all the time\".") },
        confirmButton = { TextButton(onClick = { show = false
            if (has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) bg.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else fg.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = { show = false }) { Text("Not now", color = Dim) } },
    )
    return { show = true }
}

// ---------- Setup ----------

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("MissingPermission")
@Composable
fun SetupScreen(go: (Page) -> Unit = {}) = Screen {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(Blue, .2f)).clickable(role = Role.Button) { go(Page.CARS) }.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        CarStill(Modifier.size(56.dp))
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { Text("${Cars.now.make} ${Cars.now.title}", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Note("${f(Cars.now.kwh)} kWh battery. Tap to change car or colour") }
        Ico(Icons24.GO, Soft, 20.dp)
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(Amber, .2f)).clickable(role = Role.Button) { go(Page.CARE) }.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Ico(Icons24.TOOL, Amber, 28.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { Text("Upkeep", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Note("Services, tyre changes, costs and what is due") }
        Ico(Icons24.GO, Soft, 20.dp)
    }
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it // refused for good: Android shows no question any more, only its own settings page can allow it
        if (!it && !(ctx as android.app.Activity).shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null)))
    }
    var back by remember { mutableStateOf(0) } // coming back from Bluetooth settings, perhaps with a newly paired adapter
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        back++; granted = ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    var dongle by remember { mutableStateOf(Prefs.dongle(ctx)) }
    Panel("OBD adapter") {
        Note("Pair the Vgate in Bluetooth settings first. It shows up as V-LINK or Android-Vlink, PIN 1234 or 0000. Then pick it below and tap the plug on Home. Only one app can use it at a time, so close Car Scanner and others first.")
        OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Open Bluetooth settings") }
        if (!granted) Button(onClick = { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Allow Bluetooth access") }
        else {
            val bt = ctx.getSystemService(BluetoothManager::class.java).adapter
            val all = remember(back) { bt?.bondedDevices?.toList().orEmpty() }
            // OBD adapters first; phones, cars and speakers hidden until asked for
            fun obd(n: String?) = n != null && Regex("(?i)obd|vlink|v-link|elm|vgate|icar|obdii").containsMatchIn(n)
            var showAll by remember { mutableStateOf(false) }
            val devices = if (showAll) all.sortedByDescending { obd(it.name) } else all.filter { obd(it.name) || it.address == dongle }
            if (remember(back) { bt?.isEnabled } != true) Note("Bluetooth is off on this phone.")
            else if (all.isEmpty()) Note("No paired devices yet.")
            else if (devices.isEmpty()) Note("No OBD adapter found among your paired devices.")
            devices.forEach { d ->
                Row(Modifier.fillMaxWidth().clickable { Prefs.setDongle(ctx, d.address); dongle = d.address }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = dongle == d.address, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    Column { Text(d.name ?: "Unknown", color = Ink); Note(d.address) }
                }
            }
            if (all.size > devices.size || showAll) TextButton(onClick = { showAll = !showAll }) {
                Text(if (showAll) "Show OBD adapters only" else "Show all ${all.size} paired devices", color = Dim)
            }
        }
    }
    Panel("Start automatically") {
        val act = ctx as android.app.Activity
        var car by remember { mutableStateOf(AutoStart.car(ctx)) }
        val askLocation = rememberLocationAsk()
        val sheet = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            car = AutoStart.car(ctx)
            // GPS for trips that start while the phone is in your pocket needs location "Allow all the time"
            if (car != null && !has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) askLocation()
        }
        if (car == null) {
            Note("Pick your car's Bluetooth (the one your phone uses for calls in the ${Cars.now.short}). Trips then start by themselves when the phone connects to it, and stop when you leave.")
            OutlinedButton(onClick = { AutoStart.pick(act) { sheet.launch(IntentSenderRequest.Builder(it).build()) } }) { Text("Choose your car") }
        } else {
            Note("Starts by itself when your phone connects to $car, and stops when it disconnects.")
            if (!has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
                Note("For the route map on these trips, set Location to \"Allow all the time\".")
                TextButton(onClick = askLocation) { Text("Allow location all the time") }
            }
            TextButton(onClick = { AutoStart.forget(ctx); car = null }) { Text("Turn off", color = Dim) }
        }
    }
    Panel("Dashboard") {
        Note("Choose the widgets on Home, their size and their order." + if (remember { Cars.now.drawn(ctx) }) "" else " And the readings on each Android Auto page.")
        OutlinedButton(onClick = { go(Page.DESIGNER) }) { Text("Customise dashboard") }
    }
    if (remember { Cars.now.drawn(ctx) }) { ScreensPanel(); LooksPanel() }
    UnitsPanel()
    Panel("Electricity price") {
        var v by remember { mutableStateOf(f(Prefs.tariff(ctx))) }
        Note("What you pay per kWh at home, for the cost of each trip. Charging losses (about 10%) are added for you.")
        androidx.compose.material3.OutlinedTextField(v, { s -> v = s; s.toDoubleOrNull()?.takeIf { it > 0 }?.let { Prefs.setTariff(ctx, it) } },
            prefix = { Text("₹ ") }, suffix = { Text("per kWh") }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
    }
    Panel("Back up trips") {
        var msg by remember { mutableStateOf<String?>(null) }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) msg = runCatching { TripBackup.restore(ctx, uri).let { n -> "Restored $n trip" + if (n == 1) "" else "s" } }.getOrElse { "Couldn't read that file" }
        }
        Note("Saves all trips to Downloads as one file, or restores them from it. Use this to move trips to another phone or app version.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { msg = runCatching { "Saved ${TripBackup.save(ctx)} to Downloads" }.getOrElse { "Couldn't save the backup" } }) { Text("Save backup") }
            OutlinedButton(onClick = { pick.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Restore") }
        }
        msg?.let { Note(it) }
    }
    Panel("Debug data") {
        Note("The raw replies from the car, refreshed every 30 seconds while connected, and how connecting went if it failed. Share this with Claude to fix any reading that looks wrong.")
        OutlinedButton(onClick = {
            val file = File(ctx.filesDir, "raw_latest.txt")
            if (file.exists()) {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                ctx.startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    "Share debug data",
                ))
            } else android.widget.Toast.makeText(ctx, "Nothing yet. Tap the plug on Home first", android.widget.Toast.LENGTH_LONG).show()
        }) { Text("Share debug data") }
    }
    Panel("Export for analysis") {
        var msg by remember { mutableStateOf<String?>(null) }
        Note("Every trip with all its raw readings (GPS, speed, power, battery, cell voltages, outside, cabin, battery and tyre temperatures), plus charges and the logbook, in one zip with a README describing each column. Ready to hand to an AI or a spreadsheet.")
        OutlinedButton(onClick = { msg = runCatching { TripExport.shareAll(ctx); null }.getOrElse { "Couldn't make the export" } }) { Text("Export all trips") }
        msg?.let { Note(it) }
    }
    Note("Voltbook ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName} · set up for the ${f(Cars.now.kwh)} kWh ${Cars.now.title} · all trips stay on this phone")
    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/severanceParrot/KonaEV_OBD_Visualizer/blob/main/PRIVACY.md"))) }) { Text("Privacy policy", color = Dim) }
    Note("3D models on Sketchfab, licensed CC BY 4.0 and rendered for this app: \"2019 Hyundai Kona EV\" by tonielpro520, and \"Tata Tiago\" by BHP3D (model and textures by RAY GAMER X), recoloured. Typeface: Hanken Grotesk, SIL Open Font License.")
    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://sketchfab.com/3d-models/2019-hyundai-kona-ev-9d48397817094507a4e77f526b0cdb9e"))) }) { Text("Kona model on Sketchfab", color = Dim) }
    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://sketchfab.com/3d-models/tata-tiago-7ae10b287a184453b19a83ed5b37c007"))) }) { Text("Tiago model on Sketchfab", color = Dim) }
    Spacer(Modifier.height(8.dp))
}


/** Display units. Trips are always stored in km and °C, so switching back and forth loses nothing. */
@Composable
fun UnitsPanel() = Panel("Units") {
    val ctx = LocalContext.current
    var v by remember { mutableIntStateOf(0) } // bumps to redraw after a change
    @Composable fun <T : Enum<T>> pick(name: String, all: Array<T>, cur: T, label: (T) -> String, set: (T) -> Unit) = Column {
        Text(name, color = Dim, fontSize = 12.sp)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            all.forEach { e -> Chip(label(e), if (e == cur) Ink else Dim, Modifier.clickable { set(e); Units.save(ctx); v++ }) }
        }
    }
    key(v) {
        pick("Distance and speed", Units.Dist.entries.toTypedArray(), Units.dist, { if (it == Units.Dist.KM) "km · km/h" else "miles · mph" }) { Units.dist = it }
        pick("Temperature", Units.Temp.entries.toTypedArray(), Units.temp, { it.label }) { Units.temp = it }
        pick("Tyre pressure", Units.Press.entries.toTypedArray(), Units.press, { it.label }) { Units.press = it }
        Column {
            Text("Efficiency", color = Dim, fontSize = 12.sp)
            listOf(Units.Eff.entries.take(3), Units.Eff.entries.drop(3)).forEach { row ->
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { e -> Chip(e.label, if (e == Units.eff) Ink else Dim, Modifier.clickable { Units.eff = e; Units.save(ctx); v++ }) }
                }
            }
        }
        Note((if (Units.eff != Units.Eff.KWH100) "14 kWh/100 km is ${Units.ef(14.0)} ${Units.eU}. " else "") + "Applies here and on the car screen.")
    }
}

/** Which pages the drawn car screen has and in what order; internal build only, like the themes. */
@Composable
internal fun ScreensPanel() = Panel("Car screens") {
    val ctx = LocalContext.current; var on by remember { mutableStateOf(Prefs.screens(ctx)) }; var plain by remember { mutableStateOf(Prefs.plainCharge(ctx)) }
    fun set(v: List<Int>) { on = v; Prefs.setScreens(ctx, v) }
    @Composable fun pic(name: String, m: Modifier, picked: Boolean) = Image(remember { ctx.assets.open("${Cars.now.art}/$name.webp").use { android.graphics.BitmapFactory.decodeStream(it) }.asImageBitmap() }, null,
        m.aspectRatio(528f / 253).clip(RoundedCornerShape(10.dp)).border(if (picked) 3.dp else 0.dp, if (picked) Green else Color.Transparent, RoundedCornerShape(10.dp)))
    Note("Switch on the screens you want in the car and put them in order. You swipe through them there. Changes show straight away.")
    (on + (Prefs.choices.keys - on.toSet())).forEach { id -> key(id) { val i = on.indexOf(id); val name = Prefs.SCREENS.getValue(id)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pic("screen$id", Modifier.width(92.dp).alpha(if (i < 0) .45f else 1f), false)
            Text(name, Modifier.weight(1f), color = if (i < 0) Dim else Ink, fontSize = 15.sp)
            if (i >= 0) listOf(-1 to "up", 1 to "down").forEach { (by, way) -> val can = i + by in on.indices
                Text(if (by < 0) "↑" else "↓", Modifier.clip(RoundedCornerShape(50)).clickable(can, "Move $name $way") { set(on.toMutableList().apply { add(i + by, removeAt(i)) }) }.semantics { contentDescription = "Move $name $way" }.padding(horizontal = 9.dp, vertical = 10.dp), color = if (can) Ink else Dim.copy(alpha = .3f), fontSize = 18.sp) }
            Switch(i >= 0, { set(if (it) on + id else on - id) }, Modifier.semantics { contentDescription = name }, enabled = i < 0 || on.size > 1)
        } } }
    Text("While charging", color = Ink, fontWeight = FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("Full-screen light" to false, "Classic" to true).forEach { (name, v) -> Column(Modifier.weight(1f).selectable(plain == v, role = Role.RadioButton) { plain = v; Prefs.setPlainCharge(ctx, v) }) {
            pic(if (v) "charge1" else "charge0", Modifier.fillMaxWidth(), plain == v); Text(name, Modifier.padding(top = 6.dp), color = if (plain == v) Green else Ink) } }
    }
}

/** Which look the drawn car screen's Power and speed page takes; only the internal build has the pictures, so only it shows this. */
@Composable
private fun LooksPanel() = Panel("Car screen theme") {
    val ctx = LocalContext.current; var on by remember { mutableIntStateOf(Prefs.look(ctx)) }
    Note("How the Power and speed page looks in the car. You can also tap that page on the car screen to go to the next theme. Each one is light by day and dark at night, with Android Auto.")
    Prefs.LOOKS.withIndex().chunked(2).forEach { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.forEach { (i, name) -> val pic = remember { ctx.assets.open("${Cars.now.art}/look$i.webp").use { android.graphics.BitmapFactory.decodeStream(it) }.asImageBitmap() }
            Column(Modifier.weight(1f).selectable(on == i, role = Role.RadioButton) { on = i; Prefs.setLook(ctx, i) }) {
                Image(pic, null, Modifier.fillMaxWidth().aspectRatio(528f / 253).clip(RoundedCornerShape(12.dp)).border(if (on == i) 3.dp else 0.dp, if (on == i) Green else Color.Transparent, RoundedCornerShape(12.dp)))
                Text(name, Modifier.padding(top = 6.dp, bottom = 8.dp), color = if (on == i) Green else Ink, fontWeight = if (on == i) FontWeight.SemiBold else FontWeight.Normal)
            } }
        if (row.size == 1) Spacer(Modifier.weight(1f))
    } }
}
