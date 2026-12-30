package com.akki.konatrip

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.Closeable
import java.io.IOException
import java.util.UUID

/** Latest values read from the car. Null = not read yet. */
data class CarData(
    val socBms: Double? = null, val socDisplay: Double? = null, val soh: Double? = null,
    val voltage: Double? = null, val current: Double? = null, // A, positive = discharging
    val maxRegenKw: Double? = null, val maxPowerKw: Double? = null,
    val battMinC: Int? = null, val battMaxC: Int? = null, val moduleTemps: List<Int> = emptyList(), val inletC: Int? = null,
    val cellMaxV: Double? = null, val cellMinV: Double? = null,
    val cells: List<Double?> = List(96) { null },
    val auxV: Double? = null, val cecKwh: Double? = null, val cedKwh: Double? = null, val opHours: Double? = null,
    val odoKm: Int? = null, val indoorC: Double? = null, val outdoorC: Double? = null,
    val rpm: Int? = null, // drive motor
    val tyres: List<Pair<Double, Int>>? = null, // (psi, °C) for FL, FR, RL, RR; psi is NaN for a wheel not read yet
    val cellMaxNo: Int? = null, val cellMinNo: Int? = null, // which cell is highest and lowest, on cars that send only those two
) {
    val powerKw get() = if (voltage != null && current != null) voltage * current / 1000 else null

    /** Each value from this reading, or the last known one from [o] where this one has none. */
    fun or(o: CarData) = CarData(
        socBms ?: o.socBms, socDisplay ?: o.socDisplay, soh ?: o.soh, voltage ?: o.voltage, current,
        maxRegenKw ?: o.maxRegenKw, maxPowerKw ?: o.maxPowerKw, battMinC ?: o.battMinC, battMaxC ?: o.battMaxC,
        moduleTemps.ifEmpty { o.moduleTemps }, inletC ?: o.inletC, cellMaxV ?: o.cellMaxV, cellMinV ?: o.cellMinV,
        cells.mapIndexed { i, v -> v ?: o.cells.getOrNull(i) }, auxV ?: o.auxV, cecKwh ?: o.cecKwh, cedKwh ?: o.cedKwh,
        opHours ?: o.opHours, odoKm ?: o.odoKm, indoorC ?: o.indoorC, outdoorC ?: o.outdoorC, rpm, wheels(tyres, o.tyres), cellMaxNo ?: o.cellMaxNo, cellMinNo ?: o.cellMinNo,
    )
}

/** A pressure as sent: under 5 psi is a sensor that hasn't reported, not a tyre. */
fun psiOf(v: Double) = if (v < 5) Double.NaN else v
/** Wheel by wheel, the reading from [new], or from [old] where that wheel has none. */
fun wheels(new: List<Pair<Double, Int>>?, old: List<Pair<Double, Int>>?) =
    if (new == null) old else new.mapIndexed { i, t -> if (t.first.isNaN()) old?.getOrNull(i) ?: t else t }

/** [rx] = the address that answers, where the adapter can't work it out itself. */
data class Req(val hdr: String, val pid: String, val rx: String? = null)

object Elm {
    /** Joins an ELM327 reply (single frame, or ISO-TP "0:..","1:.." lines) into bytes. Null on NO DATA / errors. */
    fun parse(raw: String): ByteArray? {
        val lines = raw.replace(">", "").split('\r', '\n').map { it.replace(" ", "").trim() }.filter { it.isNotEmpty() }
        if (lines.any { "NODATA" in it || "ERROR" in it || it.startsWith("?") || "UNABLE" in it || "STOPPED" in it }) return null
        val hex = buildString {
            for (l in lines) {
                if (l.startsWith("SEARCHING")) continue
                val i = l.indexOf(':')
                when {
                    i >= 0 -> append(l.substring(i + 1))
                    l.length <= 3 && lines.size > 1 -> Unit // ISO-TP length line, e.g. "03E"
                    else -> append(l)
                }
            }
        }
        if (hex.length < 2 || hex.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}

/**
 * Kona Electric 2019-2023 (OS) decoding.
 * GUESS: byte offsets come from community PID tables (evDash / JejuSoul). Index = data byte after the
 * 3-byte "62 xx xx" header. Check against Setup > Share debug data if a value looks wrong.
 */
object Kona : Decoder {
    override val fast = listOf(Req("7E4", "220101"))
    override val slow = listOf(
        Req("7E4", "220105"), Req("7E4", "220102"), Req("7E4", "220103"), Req("7E4", "220104"),
        Req("7B3", "220100"), Req("7C6", "22B002"), Req("7A0", "22C00B"),
        // PROBES, not decoded: climate (7B3) and motor/12 V (7E2) data, logged raw in Share debug data to look for
        // the climate and electronics power the head unit shows
        Req("7B3", "220101"), Req("7B3", "220102"), Req("7E2", "2101"), Req("7E2", "2102"),
    )

    override fun apply(d: CarData, pid: String, r: ByteArray): CarData {
        fun u(i: Int) = r[3 + i].toInt() and 0xFF
        fun s(i: Int) = r[3 + i].toInt()
        fun u16(i: Int) = (u(i) shl 8) or u(i + 1)
        fun s16(i: Int) = (s(i) shl 8) or u(i + 1)
        fun u32(i: Int) = (u16(i).toLong() shl 16) or u16(i + 2).toLong()
        return when (pid) {
            "220101" -> d.copy(
                socBms = (u(4) / 2.0).takeIf { it in 0.5..100.0 }, maxRegenKw = u16(5) / 100.0, maxPowerKw = u16(7) / 100.0,
                current = s16(10) / 10.0, voltage = u16(12) / 10.0,
                battMinC = minOf(s(14), s(15)), battMaxC = maxOf(s(14), s(15)),
                moduleTemps = (16..19).map { s(it) }, inletC = s(22),
                cellMaxV = u(23) / 50.0, cellMinV = u(25) / 50.0, auxV = u(29) / 10.0,
                cecKwh = u32(38) / 10.0, cedKwh = u32(42) / 10.0, opHours = u32(46) / 3600.0, rpm = if (r.size > 57) s16(53) else null,
            )
            "220105" -> d.copy(soh = u16(25) / 10.0, socDisplay = (u(31) / 2.0).takeIf { it in 0.5..100.0 }) // 0 while the BMS wakes up
            "220102", "220103", "220104" -> {
                val off = (pid.last() - '2') * 32
                d.copy(cells = d.cells.toMutableList().also { c ->
                    // 39 kWh pack has fewer cells than 96: unused slots read ~0 V, so drop them
                    for (i in 0 until 32) c[off + i] = (u(4 + i) / 50.0).takeIf { it > 2.0 }
                })
            }
            "220100" -> d.copy(indoorC = u(5) / 2.0 - 40, outdoorC = u(6) / 2.0 - 40)
            "22B002" -> d.copy(odoKm = (u(6) shl 16) or u16(7))
            // 4 bytes per wheel (pressure ×0.2 psi, temp −50 °C, 2 unused), sent in the order FL, FR, RR, RL
            // A wheel whose sensor hasn't reported yet reads 0 (or FF): NaN until it does, or what it read earlier in this session.
            "22C00B" -> d.copy(tyres = wheels(listOf(4, 8, 16, 12).map { (if (u(it) == 0xFF) Double.NaN else psiOf(u(it) * 0.2)) to u(it + 1) - 50 }, d.tyres))
            else -> d
        }
    }
}

/** Blocking ELM327 link over Bluetooth Classic SPP. */
class ElmLink private constructor(private val sock: BluetoothSocket) : Closeable {
    private val inp = sock.inputStream
    private val out = sock.outputStream
    private var hdr = ""

    fun cmd(c: String, timeoutMs: Long = 2500): String {
        while (inp.available() > 0) inp.read()
        out.write("$c\r".toByteArray()); out.flush()
        val sb = StringBuilder()
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (inp.available() > 0) {
                val ch = inp.read().toChar()
                if (ch == '>') return sb.toString()
                sb.append(ch)
            } else Thread.sleep(5)
        }
        throw IOException("dongle did not answer $c")
    }

    /** Returns raw reply and the decoded bytes if it is a valid positive answer to [q]. */
    fun query(q: Req): Pair<String, ByteArray?> {
        if (q.hdr != hdr) { cmd("ATSH${q.hdr}"); q.rx?.let { cmd("ATCRA$it") }; hdr = q.hdr }
        val raw = cmd(q.pid)
        val b = Elm.parse(raw)
        val ok = b != null && b.size > 3 && b[0] == 0x62.toByte() &&
            "%02X%02X".format(b[1], b[2]) == q.pid.substring(2)
        return raw to if (ok) b else null
    }

    override fun close() = sock.close()

    companion object {
        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("MissingPermission")
        fun open(ctx: Context, address: String): ElmLink {
            val dev = ctx.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)
            val sock = try {
                dev.createRfcommSocketToServiceRecord(SPP).apply { connect() }
            } catch (e: IOException) {
                dev.createInsecureRfcommSocketToServiceRecord(SPP).apply { connect() } // some clones need this
            }
            return ElmLink(sock).apply {
                cmd("ATZ", 5000)
                for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATCAF1", "ATSP6", "ATAT1")) cmd(c)
            }
        }
    }
}
