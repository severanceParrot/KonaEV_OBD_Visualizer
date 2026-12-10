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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Blue, onPrimary = Ink, background = Bg, surface = CardC, onSurface = Ink, secondaryContainer = Edge)) {
                App()
            }
        }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<TripSummary?>(null) }
    var designing by rememberSaveable { mutableStateOf(false) }
    val live by TripService.live.collectAsState()
    // Live values when connected; anything missing falls back to the last value the car reported
    val saved = remember(live.running, live.recording, live.status) { CarStore.load(ctx) }
    val car = live.car.or(saved)
    val savedAt = remember(live.running, live.recording, live.status) { CarStore.savedAt(ctx) }
    BackHandler(open != null) { open = null }
    // Ask again on launch if location was turned off (or "all the time" is missing once a car is chosen)
    val askLocation = rememberLocationAsk()
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!asked) { asked = true
            if (!has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) || (AutoStart.car(ctx) != null && !has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION))) askLocation() }
    }
    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Bg, tonalElevation = 0.dp) {
                val bolt = painterResource(R.drawable.ic_bolt)
                listOf("Car" to rememberVectorPainter(Icons.Filled.Home), "Trips" to rememberVectorPainter(Icons.AutoMirrored.Filled.List), "Charging" to bolt,
                    "Health" to rememberVectorPainter(Icons.Filled.Favorite), "Upkeep" to rememberVectorPainter(Icons.Filled.Build), "Setup" to rememberVectorPainter(Icons.Filled.Settings))
                    .forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(
                            selected = tab == i && open == null && !designing, onClick = { tab = i; open = null; designing = false },
                            icon = { Icon(icon, label) }, label = { Text(label, maxLines = 1, softWrap = false) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = Ink, indicatorColor = Color.Transparent, unselectedIconColor = Dim.copy(alpha = .6f), unselectedTextColor = Dim.copy(alpha = .6f), selectedTextColor = Ink),
                        )
                    }
            }
        },
    ) { pad ->
        AnimatedContent(
            targetState = open ?: if (designing) "designer" else tab,
            transitionSpec = { (fadeIn(tween(280)) + slideInVertically(tween(280)) { it / 24 }) togetherWith fadeOut(tween(180)) },
            modifier = Modifier.padding(pad).fillMaxSize().background(Bg),
            label = "screen",
        ) { target ->
            when (target) {
                is TripSummary -> TripDetail(target) { open = null }
                "designer" -> DesignerScreen(live, car, savedAt, { designing = false })
                0 -> HomeScreen(live, car, savedAt, onCustomise = { designing = true }) { tab = it }
                1 -> TripsScreen(live) { open = it }
                2 -> { var edits by remember { mutableIntStateOf(0) }
                       val sessions = remember(live.charge == null, edits) { ChargeLog.list(ctx) }
                       ChargingScreen(ChargeLog.withLive(sessions, live.charge), remember { allPer100(TripStore.listCached(ctx)) }, live.charge != null,
                           onDelete = { ChargeLog.delete(ctx, it); edits++ }) { ChargeLog.update(ctx, it); edits++ } }
                3 -> HealthScreen(live, car, savedAt)
                4 -> MaintenanceScreen(car)
                else -> SetupScreen { designing = true }
            }
        }
    }
}

@Composable
fun Screen(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) { content() }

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
        text = { Text("Kona Trips collects your location to draw the route of each trip, even when the app is closed or not in use. This only happens while a trip is recording, which starts when your phone connects to your car and shows a notification.\n\nYour routes stay on this phone. They are never uploaded or shared.\n\nNext, Android asks for location. Choose \"Allow all the time\".") },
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
fun SetupScreen(design: () -> Unit = {}) = Screen {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var dongle by remember { mutableStateOf(Prefs.dongle(ctx)) }
    Header("Setup")
    Panel("OBD dongle") {
        Note("Pair the Vgate in Bluetooth settings first. It shows up as Android-Vlink, PIN 1234 or 0000. Then pick it below.")
        OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Open Bluetooth settings") }
        if (!granted) Button(onClick = { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Allow Bluetooth access") }
        else {
            val all = remember { ctx.getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList().orEmpty() }
            // OBD adapters first; phones, cars and speakers hidden until asked for
            fun obd(n: String?) = n != null && Regex("(?i)obd|vlink|v-link|elm|vgate|icar|obdii").containsMatchIn(n)
            var showAll by remember { mutableStateOf(false) }
            val devices = if (showAll) all.sortedByDescending { obd(it.name) } else all.filter { obd(it.name) || it.address == dongle }
            if (all.isEmpty()) Note("No paired devices yet.")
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
            Note("Pick your car's Bluetooth (the one your phone uses for calls in the Kona). Trips then start by themselves when the phone connects to it, and stop when you leave.")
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
    Panel("Dashboards") {
        Note("Choose what the Car tab and each car screen page show, with a live preview.")
        OutlinedButton(onClick = design) { Text("Customise dashboards") }
    }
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
        Note("The raw replies from the car, refreshed every 30 seconds while connected. Share this with Claude to fix any reading that looks wrong.")
        OutlinedButton(onClick = {
            val file = File(ctx.filesDir, "raw_latest.txt")
            if (file.exists()) {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                ctx.startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    "Share debug data",
                ))
            }
        }) { Text("Share debug data") }
    }
    Panel("Export for analysis") {
        var msg by remember { mutableStateOf<String?>(null) }
        Note("Every trip with all its raw readings (GPS, speed, power, battery, cell voltages, outside, cabin, battery and tyre temperatures), plus charges and the logbook, in one zip with a README describing each column. Ready to hand to an AI or a spreadsheet.")
        OutlinedButton(onClick = { msg = runCatching { TripExport.shareAll(ctx); null }.getOrElse { "Couldn't make the export" } }) { Text("Export all trips") }
        msg?.let { Note(it) }
    }
    Note("Kona Trips 0.35 · set up for the 39.2 kWh Kona Electric · all trips stay on this phone")
    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/severanceParrot/KonaEV_OBD_Visualizer/blob/main/PRIVACY.md"))) }) { Text("Privacy policy", color = Dim) }
    Note("3D model: \"2019 Hyundai Kona EV\" by tonielpro520 on Sketchfab, licensed CC BY 4.0. Rendered for this app.")
    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://sketchfab.com/3d-models/2019-hyundai-kona-ev-9d48397817094507a4e77f526b0cdb9e"))) }) { Text("3D model on Sketchfab", color = Dim) }
    Spacer(Modifier.height(8.dp))
}


/** Display units. Trips are always stored in km and °C, so switching back and forth loses nothing. */
@Composable
fun UnitsPanel() = Panel("Units") {
    val ctx = LocalContext.current
    var v by remember { mutableIntStateOf(0) } // bumps to redraw after a change
    @Composable fun <T : Enum<T>> pick(name: String, all: Array<T>, cur: T, label: (T) -> String, set: (T) -> Unit) = Column {
        Text(name, color = Dim, fontSize = 12.sp)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { e -> Chip(e.label, if (e == Units.eff) Ink else Dim, Modifier.clickable { Units.eff = e; Units.save(ctx); v++ }) }
                }
            }
        }
        Note((if (Units.eff != Units.Eff.KWH100) "14 kWh/100 km is ${Units.ef(14.0)} ${Units.eU}. " else "") + "Applies here and on the car screen.")
    }
}
