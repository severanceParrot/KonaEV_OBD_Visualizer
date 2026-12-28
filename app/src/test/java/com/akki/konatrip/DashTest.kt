package com.akki.konatrip

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitsTest {
    @After fun reset() { Units.dist = Units.Dist.KM; Units.temp = Units.Temp.C; Units.eff = Units.Eff.KWH100; Units.press = Units.Press.PSI }

    @Test fun conversions() {
        Units.dist = Units.Dist.MI; Units.temp = Units.Temp.F; Units.press = Units.Press.BAR
        assertEquals(62.137, Units.d(100.0), 0.001)
        assertEquals("mph", Units.sU)
        assertEquals(77.0, Units.t(25.0), 1e-9)
        assertEquals("77°", Units.deg(25.0))
        assertEquals(9.0, Units.dt(5.0), 1e-9)
        assertEquals("2.5", Units.pf(36.0)) // 36 psi = 2.48 bar
        Units.press = Units.Press.KPA; assertEquals("248", Units.pf(36.0))
    }

    @Test fun efficiency() {
        val per100 = 14.0
        val want = mapOf(Units.Eff.KWH100 to 14.0, Units.Eff.KMKWH to 7.1429, Units.Eff.WHKM to 140.0,
            Units.Eff.KWH100MI to 22.531, Units.Eff.MIKWH to 4.4383, Units.Eff.WHMI to 225.31)
        want.forEach { (e, v) -> Units.eff = e; assertEquals(e.name, v, Units.e(per100), 0.01) }
        Units.eff = Units.Eff.KMKWH; assertEquals("–", Units.ef(Double.NaN)); assertEquals("7.1", Units.ef(per100))
    }
}

class DashTest {
    @Test fun defaultsAreTheOriginalLayouts() {
        assertEquals(listOf("outside", "cabin", "batt", "coolant"), Dash.decodePhone(null))
        assertEquals(listOf("p.car", "p.trip", "p.range", "p.tyres"), Dash.decodeCar(null).map { it.builtin })
        assertEquals(Dash.PHONE_DEFAULT, Dash.decodePhone("nonsense,also"))
    }

    @Test fun carPagesRoundTrip() {
        val pages = listOf(CarPage("p.tyres"), CarPage(title = "Temps | in, out", tiles = listOf("outside", "cabin", "batt", "tyretemps")), CarPage("p.car"))
        val back = Dash.decodeCar(Dash.encodeCar(pages))
        assertEquals(3, back.size)
        assertEquals("p.tyres", back[0].builtin)
        assertEquals("Temps   in  out", back[1].title)
        assertEquals(listOf("outside", "cabin", "batt", "tyretemps"), back[1].tiles)
    }

    @Test fun carPagesDropUnknownAndPhoneOnlyReadingsAndCapAtSix() {
        val p = Dash.decodeCar("c|Mine|outside,gone,s.health,cabin,batt,soc,range,odo,soh")[0]
        assertEquals(listOf("outside", "cabin", "batt", "soc", "range", "odo"), p.tiles)
    }

    @Test fun halvesFillLeftThenRightUnlessPinned() {
        val rows = Dash.rows(listOf("carpic", "soc", "range:r", "outside:l", "cabin:w", "cellmap", "odo", "gone"))
        assertEquals(listOf(
            Dash.Line("carpic", "soc"), Dash.Line(right = "range"), Dash.Line(left = "outside"), Dash.Line(full = "cabin"),
            Dash.Line(full = "cellmap"), Dash.Line(left = "odo")), rows)
        assertEquals(mapOf("carpic" to "l", "soc" to "r", "range" to "r", "outside" to "l", "cabin" to "w", "cellmap" to "w", "odo" to "l"),
            Dash.sides(listOf("carpic", "soc", "range:r", "outside:l", "cabin:w", "cellmap", "odo")))
    }

    @Test fun phoneLayoutKeepsPlacesAndUpdatesOldIds() {
        assertEquals(listOf("soc:r", "last.speed", "range:w"), Dash.decodePhone(Dash.encodePhone(listOf("soc:r", "trip.speed", "range:w", "soc"))))
        assertEquals(listOf("last.kwh"), Dash.decodeCar("c|A|trip.energy")[0].tiles)
    }

    @Test fun stretchesAreSeparate() {
        val trip = TripSummary(1, 0, 30 * 60_000L, 20.0, 3.0, 0.5, 80.0, 74.0, 40.0, 70.0, 0.0, 0.0, 20.0, 25.0, 30.0, 0, 0, 0.0, 90)
        val tally = Tally("x", 66.0, 20.0, 8.0, 13.3, 1.0, 100.0, at = 0L, full = true)
        val s = Snap(CarData(), LiveState(), listOf(trip, trip.copy(id = 2, start = 3_600_000L, end = 3_600_000L + 3_600_000L, km = 40.0)), tally)
        fun r(id: String) = Widgets.get(id)!!.read(s)
        assertEquals("40", r("last.speed").value)
        assertEquals("44", r("full.speed").value) // 66 km in 1.5 h
        assertEquals("––", r("cur.speed").value)
        assertTrue(r("full.speed").sub!!.startsWith("Since full charge"))
        assertTrue(r("last.speed").sub!!.startsWith("Last trip"))
        assertEquals("Average speed, last trip", Widgets.get("last.speed")!!.name)
        assertEquals("6", r("last.used").value)
    }

    @Test fun everyWidgetReadsWithoutData() {
        val snap = Snap(CarData(), LiveState(), emptyList(), null)
        Widgets.all.forEach { w -> assertTrue(w.id, w.read(snap).value.isNotEmpty()) }
        assertEquals(Widgets.all.size, Widgets.all.map { it.id }.toSet().size)
    }

    @Test fun readings() {
        val car = CarData(socDisplay = 50.0, soh = 100.0, outdoorC = 31.0, indoorC = 24.4, battMinC = 22, battMaxC = 26,
            tyres = listOf(36.0 to 30, 36.0 to 31, 29.0 to 30, 35.0 to 30))
        val tally = Tally("SINCE FULL CHARGE", 120.0, 40.0, 16.0, 13.3, 2.0, 0.0, at = 1_000L, full = true)
        val s = Snap(car, LiveState(), emptyList(), tally, now = 1_000L + 26 * 3_600_000L + 5 * 60_000L)
        fun r(id: String) = Widgets.get(id)!!.read(s)
        assertEquals("24°", r("cabin").value)
        assertEquals("22–26°", r("batt").value)
        assertEquals("140", r("range").value) // 19.6 kWh at the 14 kWh/100 default
        assertEquals("26 h 5 min", r("full.time").value)
        assertEquals("40", r("full.used").value)
        assertTrue(r("tyre2").warn)
        assertEquals("36 36 · 29 35", r("tyres").value)
    }

    @Test fun carPagesAreTextRows() {
        val trip = TripSummary(1, 0, 30 * 60_000L, 20.0, 3.0, 0.5, 80.0, 74.0, 40.0, 70.0, 0.0, 0.0, 20.0, 25.0, 30.0, 0, 0, 0.0, 90)
        val s = Snap(CarData(socDisplay = 50.0, soh = 100.0), LiveState(), listOf(trip), null)
        Dash.CAR_DEFAULT.forEach { p -> assertTrue(p.name, p.rows(s).size in 1..6) }
        assertEquals(CarRow("50 %", "Battery · parked"), CarPage("p.car").rows(s)[0])
        assertEquals(CarRow("Back with ~44 %", "If you drive the same 20 km back"), CarPage("p.trip").rows(s).last())
        assertEquals("Settling", CarPage("p.tyres").rows(s, settling = true).single().value)
    }

    @Test fun insights() {
        assertEquals("All tyres OK", Insights.tyreRow(listOf(36.0 to 30, 36.0 to 30, 35.0 to 30, 35.0 to 30)).value)
        assertEquals(CarRow("Rear left 29 psi", "7 below the others · 36 36 29 36 psi"), Insights.tyreRow(listOf(36.0 to 30, 36.0 to 30, 29.0 to 30, 36.0 to 30)))
        assertEquals(187, Insights.minutesToCharge(50.0, 7.0, false)) // 19.6 kWh at 6.3 kW after losses
        val fast = TripSummary(2, 0, 60_000L * 20, 20.0, 3.6, 0.3, 80.0, 72.0, 60.0, 110.0, 0.0, 0.0, 20.0, 25.0, 30.0, 0, 0, 0.6, 80)
        val calm = (3L..6L).map { TripSummary(it, 0, 60_000L * 30, 20.0, 2.6, 0.5, 80.0, 74.0, 40.0, 70.0, 0.0, 0.0, 20.0, 25.0, 30.0, 0, 0, 0.05, 90) }
        val row = Insights(Snap(CarData(), LiveState(), listOf(fast) + calm, null), null).vsUsual(fast)!!
        assertEquals("38 % worse than usual", row.value)
        assertTrue(row.label, row.label.endsWith("mostly faster driving"))
    }

    @Test fun carTiles() {
        val trip = TripSummary(1, 0, 30 * 60_000L, 20.0, 3.0, 0.5, 80.0, 74.0, 40.0, 70.0, 0.0, 0.0, 20.0, 25.0, 30.0, 0, 0, 0.0, 90)
        val car = CarData(socDisplay = 50.0, soh = 100.0, tyres = listOf(36.0 to 30, 36.0 to 31, 29.0 to 30, 35.0 to 30))
        val s = Snap(car, LiveState(), listOf(trip), null)
        Dash.CAR_DEFAULT.forEach { p -> assertTrue(p.name, p.tiles(s).size in 1..6) }
        assertEquals(Tile(Glyph("battery", 0.5f), "50 %", "Battery · parked"), CarPage("p.car").tiles(s)[0])
        val tyres = CarPage("p.tyres").tiles(s)
        assertEquals(Glyph("tyres", wheel = 2, alert = true), tyres[2].glyph)
        assertEquals("Rear left · low", tyres[2].label)
        assertEquals("Settling", CarPage("p.tyres").tiles(s, settling = true).single().value)
        assertEquals("Since charge", CarPage("p.range").carName)
    }
}
