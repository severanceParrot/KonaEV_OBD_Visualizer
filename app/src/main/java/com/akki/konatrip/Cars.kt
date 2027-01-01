package com.akki.konatrip

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** How to ask one make of car for its readings. [fast] is asked every time round (the first must answer), [slow] one at a time in between. */
interface Decoder {
    val fast: List<Req>
    val slow: List<Req>
    /** Not understood yet: asked now and then, only for the shared debug data. */
    val rare: List<Req> get() = emptyList()
    /** What changes as you look at it (doors, regen level) but not every car answers: every third turn, until it has stayed silent three times. */
    val extra: List<Req> get() = emptyList()
    fun apply(d: CarData, pid: String, r: ByteArray): CarData
}

/**
 * The cars the app knows. Models of one [folder] are the same car with another battery: they share trips and pictures.
 * [kwh] = the battery when new, [usual] = kWh/100 km until 5 km are logged, [kg] = with two people, [dcKw] = most it takes from a fast charger.
 */
enum class CarModel(val make: String, val title: String, val short: String, val kwh: Double, val cells: Int, val motorKw: Double, val dcKw: Double,
                    val usual: Double, val kg: Double, val folder: String, val obd: Decoder) {
    KONA39("Hyundai", "Kona Electric", "Kona", 39.2, 90, 100.0, 44.0, 14.0, 1_800.0, "", Kona),
    // Battery, motor and charging as Tata lists them. GUESS: usual and kg, and that the pack is 100 cells in series (community tables)
    TIAGO24("Tata", "Tiago EV", "Tiago", 24.0, 100, 55.0, 25.0, 12.0, 1_350.0, "tiago", Tata),
    TIAGO19("Tata", "Tiago EV", "Tiago", 19.2, 100, 45.0, 25.0, 12.0, 1_350.0, "tiago", Tata);

    /** Sends every cell, the tyres, cabin and outside temperature and lifetime counters. A Tata sends the battery and distance, and only its highest and lowest cell. */
    val sendsAll get() = obd === Kona
    /** Where its pictures are: the phone's, and the drawn car screen's (internal build only). */
    val stage get() = if (folder.isEmpty()) "stage" else "stage-$folder"
    /** Photographed all the way round, so it can stand side on and be turned by hand. */
    val turns get() = folder.isEmpty()
    val art get() = folder.ifEmpty { "kona" }
    /** Has the pictures the drawn car screen is made of. A car without them gets the tiles. */
    fun drawn(c: Context) = "points.json" in c.assets.list(art).orEmpty()
}

/**
 * The car being used. Each keeps its own trips, charges, logbook, last readings, adapter and Bluetooth, so two cars on one phone
 * never mix. The Kona's stay where they were before there was a choice.
 */
object Cars {
    /** Compose state, so the app starts afresh with the car you pick. */
    var now by mutableStateOf(CarModel.KONA39); private set
    private fun p(c: Context) = c.getSharedPreferences("garage", Context.MODE_PRIVATE)
    fun load(c: Context) { now = CarModel.entries.firstOrNull { it.name == p(c).getString("car", null) } ?: CarModel.KONA39 }
    /** Nothing picked and nothing recorded: a new phone, so the app opens by asking. */
    fun unknown(c: Context) = !p(c).contains("car") && CarStore.savedAt(c) == 0L && Prefs.dongle(c) == null && TripStore.list(c).isEmpty()
    /** Only while [TripService] isn't at work: it writes to the car it started with. */
    fun choose(c: Context, m: CarModel) { check(!TripService.busy); p(c).edit().putString("car", m.name).commit(); now = m; TripStore.forget() }
    /** Saves the trip under the car it was driven in, then changes car; the app opens again on Home. */
    suspend fun switch(c: Context, m: CarModel) { TripService.stop(c); while (TripService.busy) delay(100); choose(c, m) }

    /** The car already in use is the right one. */
    fun keep(c: Context) = p(c).edit().putString("car", now.name).apply()

    /** Since when a Tata's highest and lowest cell were read together (0.58). The gap between them before that says nothing. */
    fun pairedSince(c: Context) = if (now.sendsAll) 0L else prefs(c, "car").getLong("paired", Long.MAX_VALUE)
    fun paired(c: Context) { if (pairedSince(c) == Long.MAX_VALUE) prefs(c, "car").edit().putLong("paired", System.currentTimeMillis()).apply() }

    fun dir(c: Context) = if (now.folder.isEmpty()) c.filesDir else File(c.filesDir, now.folder).apply { mkdirs() }
    fun prefs(c: Context, name: String): SharedPreferences = c.getSharedPreferences(if (now.folder.isEmpty()) name else "$name-${now.folder}", Context.MODE_PRIVATE)
}

/** Which car this is: a card each, with its battery where it came with more than one. */
@Composable
fun CarsScreen(done: () -> Unit = {}) = Screen {
    val ctx = LocalContext.current
    var want by remember { mutableStateOf<CarModel?>(null) }
    LaunchedEffect(want) {
        val m = want ?: return@LaunchedEffect
        if (m == Cars.now) { Cars.keep(ctx); return@LaunchedEffect done() }
        Cars.switch(ctx, m)
    }
    Lead("Which car do you drive?", "Each car keeps its own trips, charges and adapter.")
    CarModel.entries.groupBy { it.folder }.values.forEach { packs ->
        val on = Cars.now in packs; val car = if (on) Cars.now else packs.first()
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit(if (on) Blue else Page.CARS.tint, if (on) .3f else .12f))
            .then(if (on) Modifier.border(1.5.dp, Blue, RoundedCornerShape(24.dp)) else Modifier)
            .selectable(on, enabled = want == null, role = Role.RadioButton) { want = car }.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Note(car.make); Text(car.title, color = Ink, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold) }
                if (want in packs && want != Cars.now) Note("Saving the last trip…") else if (on) Chip("In use", Blue)
            }
            CarStill(Modifier.fillMaxWidth().height(200.dp), car)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                packs.forEach { m ->
                    val here = on && m == Cars.now
                    Text("${f(m.kwh)} kWh", color = if (here) Bg else Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(if (here) Ink else Ink.copy(alpha = .08f))
                            .selectable(here, enabled = want == null, role = Role.RadioButton) { want = m }.padding(vertical = 14.dp))
                }
            }
            if (on) CoatPicker()
        }
    }
    if (!Cars.now.sendsAll) Note("A ${Cars.now.short} sends its battery, power, distance and highest and lowest cell. It doesn't send tyre pressures or cabin and outside temperature. Speed and route come from your phone.")
}

class KonaApp : Application() {
    override fun onCreate() { super.onCreate(); Cars.load(this); Coat.load(this) } // before any screen, service or Android Auto asks which car it is
}

/**
 * Tata EVs (Tiago, Tigor, Punch, Nexon): one reading per request from the battery computer at 785, the odometer from 7E3.
 * GUESS until a Tiago has been read: ids and scales are what owners measured on a Punch, Nexon and Tigor (github.com/gklc811/evMonitor).
 * Asks in the normal session only: an extended session on this computer was seen to cut regenerative braking while driving.
 */
object Tata : Decoder {
    private fun bms(id: String) = Req("785", "22$id", "78D")
    override val fast = listOf(bms("3401"), bms("3400"))
    override val slow = listOf("3402", "3409", "340B", "3415", "3403", "3492", "3410", "347C", "3419", "341A", "3412").map(::bms) +
        Req("7E3", "22A001", "7EB")
    // 347B rose only while charging on a Tiago, so it is no regen limit. Other Tatas: fault level, power limited; drive mode
    override val rare = listOf("347B", "340D", "340F").map(::bms) + Req("7E3", "223511", "7EB")
    // GUESS: as an owner read them on a Punch (github.com/tharappeljosejames/open-obd2-dx): regen level; passenger, driver, rear right and rear left door
    override val extra = listOf("3510", "351A", "351B", "3510", "351C", "351D").map { Req("7E3", "22$it", "7EB") }
    private var ownGap = true // until it refuses

    /** The highest and lowest cell come one at a time, and the whole pack dips between the two when the pedal moves, which looks like a weak cell.
     *  Some send the gap itself, worked out in the car. Otherwise: lowest, highest, lowest again, and only a pair whose two lowest
     *  agree within 20 mV. Returns (lowest, highest). */
    fun cells(ask: (Req) -> ByteArray?): Pair<Double, Double>? {
        if (ownGap) { val g = ask(bms("34D5"))?.takeIf { it.size == 5 }?.let { ((it[3].toInt() and 0xFF) shl 8) or (it[4].toInt() and 0xFF) }?.takeIf { it in 0..1500 }
            if (g == null) ownGap = false else return ask(bms("3417"))?.let { apply(CarData(), "223417", it).cellMinV }?.let { it to it + g / 1000.0 } }
        val (a, top, b) = listOf("3417", "3415", "3417").map { id -> ask(bms(id))?.let { r -> apply(CarData(), "22$id", r).let { it.cellMinV ?: it.cellMaxV } } ?: return null }
        return if (kotlin.math.abs(a - b) <= .0201 && top >= minOf(a, b)) minOf((a + b) / 2, top) to top else null
    }

    override fun apply(d: CarData, pid: String, r: ByteArray): CarData {
        val v = r.drop(3).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }.toInt()
        val n = r.size - 3
        fun temp() = (v - 40).takeIf { n == 1 && it in -30..90 }
        fun limit(amps: Double) = d.voltage?.let { it * amps / 1000 }
        return when (pid) {
            // 0.1 A a step on every car, but nought is 32000 on most and 3200 on the Punch; the two are too far apart to mix up
            "223401" -> d.copy(current = when (v) { in 0..9_000 -> (v - 3_200) / 10.0; in 24_000..40_000 -> (v - 32_000) / 10.0; else -> null })
            // 0.1 V a step, on the Punch 0.01
            "223400" -> d.copy(voltage = (if (v > 5_000) v / 100.0 else v / 10.0).takeIf { it in 150.0..500.0 })
            "223402" -> (v / 10.0).takeIf { it in 0.5..100.0 }.let { d.copy(socBms = it, socDisplay = it) }
            "223403" -> d.copy(soh = (v / 10.0).takeIf { it in 1.0..100.0 })
            "223409" -> d.copy(battMaxC = temp())
            "22340B" -> d.copy(battMinC = temp())
            "223412" -> d.copy(battMinC = d.battMinC ?: temp(), battMaxC = d.battMaxC ?: temp()) // the average, where the two ends aren't sent
            "223410" -> d.copy(inletC = temp())
            "223415" -> d.copy(cellMaxV = (v / 1000.0).takeIf { it in 1.5..4.5 })
            "223417" -> d.copy(cellMinV = (v / 1000.0).takeIf { it in 1.5..4.5 })
            "223419" -> d.copy(cellMaxNo = v.takeIf { it in 1..Cars.now.cells }) // some send numbers beyond the pack
            "22341A" -> d.copy(cellMinNo = v.takeIf { it in 1..Cars.now.cells })
            "223492" -> d.copy(auxV = (v / 1000.0).takeIf { it in 6.0..17.0 })
            "22347C" -> d.copy(maxPowerKw = limit(v / 10.0))
            "223510" -> d.copy(regenLevel = v.takeIf { n == 1 && it in 0..5 })
            "22351A", "22351B", "22351C", "22351D" -> d.copy(doors = (d.doors ?: List(6) { null }).toMutableList().also { it[listOf(0, 1, 3, 2)[pid.last() - 'A']] = if (n == 1 && v in 0..1) v == 1 else null })
            "22A001" -> d.copy(odoKm = v.takeIf { n == 3 && it in 1..1_500_000 })
            else -> d
        }
    }
}
