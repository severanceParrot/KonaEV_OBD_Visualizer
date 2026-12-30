package com.akki.konatrip

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import kotlin.concurrent.thread

/** A pretend dongle on two pipes. */
class LinkTest {
    private fun dongle(reply: (String) -> String?): ElmLink {
        val toApp = PipedOutputStream(); val inp = PipedInputStream(toApp, 4096)
        val out = PipedOutputStream(); val fromApp = PipedInputStream(out, 4096)
        thread(isDaemon = true) {
            val sb = StringBuilder()
            runCatching {
                while (true) {
                    val c = fromApp.read(); if (c < 0) break
                    if (c == 13) { reply(sb.toString())?.let { toApp.write("$it\r\r>".toByteArray()); toApp.flush() }; sb.clear() } else sb.append(c.toChar())
                }
            }
        }
        return ElmLink(inp, out) { out.close() }
    }

    @Test fun missesTheFirstResetThenReads() {
        var resets = 0
        val elm = dongle { when (it) { "ATZ" -> if (resets++ == 0) null else "ELM327 v1.5"; "223401" -> "7F2278\r6234017D2E"; else -> "OK" } }
        elm.init(300)
        assertEquals(2, resets); assertTrue("ATSP6=OK" in elm.setup)
        assertEquals(4.6, Tata.apply(CarData(), "223401", elm.query(Tata.fast[0]).second!!).current!!, 1e-6)
        assertTrue("ATDP=OK" in elm.probe())
    }
    @Test fun saysWhy() {
        assertThrows(DongleSilent::class.java) { dongle { null }.init(100) }
        val e = IOException("read failed")
        assertTrue("off" in whyNot(e, false, true)); assertTrue("paired" in whyNot(e, true, false))
        assertTrue("Car Scanner" in whyNot(e, true, true)); assertTrue("reply" in whyNot(DongleSilent("x"), true, true))
    }
}
