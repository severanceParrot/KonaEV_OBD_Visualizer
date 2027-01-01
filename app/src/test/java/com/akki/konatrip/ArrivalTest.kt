package com.akki.konatrip

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Battery on arrival, the doors and regen level, and the car's paint. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34], qualifiers = "w384dp-h1900dp-night-xxhdpi")
class ArrivalTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>(); private val now = System.currentTimeMillis()
    private fun trip(i: Int, per: Double, kmh: Double = 34.0) = (now - i * 86_400_000L).let { at -> TripSummary(at, at, at + 40 * 60_000, 20.0, 20 * per / 100, .4, 80.0, 74.0, kmh, 82.0, 0.0, 0.0, 27.0, 30.0, 31.0, 1, 1, 0.0, 84) }
    private val trips = (1..8).map { trip(it, if (it % 2 == 0) 13.0 else 15.0) }
    private fun line(high: List<Double>, minutes: Double = 60.0) = Goal("Airport", 39.2, minutes, List(100) { 13.0 + it * .00358 to 77.6 }, high)
    @After fun back() { Goals.set(ctx, null); Coat.set(ctx, null); Cars.choose(ctx, CarModel.KONA39); Coat.set(ctx, null); Snapshot.sendApplyNotifications(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() } // or the next test with a Compose rule waits for these changes for ever

    @Test fun sum() {
        // 39.2 km at 14 kWh/100 km out of 39.2 kWh is 14 %; drives stray 1/14th from their average
        val flat = arrive(line(emptyList()), 0.0, 60.0, 100.0, 14.0, trips); assertEquals(46.0, flat.soc, .01); assertEquals(45.0, flat.low, .01); assertEquals(32.0, flat.back, .01)
        assertEquals(53.0, arrive(line(emptyList()), .5, 60.0, 100.0, 14.0, trips).soc, .01) // half way
        // 500 m up costs its height, and most of it comes back on the way home
        val up = arrive(line(List(100) { it * 500 / 99.0 }), 0.0, 60.0, 100.0, 14.0, trips); assertEquals(46 - hillKwh(500.0) / 39.2 * 100, up.soc, .05); assertEquals(32 - (hillKwh(500.0) + hillKwh(-500.0)) / 39.2 * 100, up.back, .05)
        assertEquals(0.0 to 0.0, line(List(100) { if (it == 99) 900.0 else 900.0 + it % 2 * 5 }).climb()); assertEquals(100.0, line(List(100) { if (it < 50) 0.0 else 100.0 }).climb().first, 1e-6)
        // a fast road: your own fast drives when there are enough, physics until then
        assertTrue(roadPer100(14.0, 85.0, trips) > 15); val fast = trips + (9..12).map { trip(it, 18.0, 70.0) }; assertEquals(14.0, roadPer100(14.0, 35.0, fast), 0.0); assertTrue(roadPer100(14.0, 85.0, fast) in 15.0..16.5)
        assertTrue(arrive(line(emptyList()), 0.0, 10.0, 100.0, 14.0, trips).soc < 0)
    }

    @Test fun way() {
        val o = JSONObject("""{"code":"Ok","routes":[{"distance":12000.0,"duration":1500,"geometry":{"type":"LineString","coordinates":[[77.60,13.00],[77.60,13.05],[77.66,13.05]]}}]}""")
        val (km, min, p) = Goals.parseRoute(o)!!; assertEquals(12.0, km, 0.0); assertEquals(25.0, min, 0.0); assertEquals(100, p.size); assertEquals(13.0 to 77.6, p.first()); assertEquals(77.66, p.last().second, 1e-9)
        assertNull(Goals.parseRoute(JSONObject("""{"code":"NoRoute"}""")))
        val g = Goal("x", km, min, p, List(100) { it.toDouble() }); val (t, off) = g.along(13.025, 77.601); assertEquals(.23, t, .02); assertEquals(.108, off, .01)
        Goals.set(ctx, g); Goal.of(g.json()).let { assertEquals(g.pts, it.pts); assertEquals(g.high, it.high) }
        Goals.follow(ctx, 13.025 to 77.6); assertEquals(g, Goals.now(ctx)); Goals.follow(ctx, 13.05 to 77.6599); assertNull(Goals.now(ctx)) // there
        assertEquals(listOf(Triple("12.97, 77.59", 12.97, 77.59)), Goals.find(ctx, "12.97, 77.59", null))
        (1..8).forEach { Goals.remember(ctx, Triple("p$it", 1.0, it.toDouble())) }; Goals.remember(ctx, Triple("p5", 1.0, 5.0)); assertEquals(listOf("p5", "p8", "p7", "p6", "p4", "p3"), Goals.recent(ctx).map { it.first })
    }

    @Test fun suggestions() {
        val l = Goals.parsePlaces(JSONObject("""{"features":[{"properties":{"name":"City Mall","street":"Ring Road","housenumber":"3","district":"Old Town","city":"Mysuru","state":"Karnataka"},"geometry":{"coordinates":[76.65,12.30]}},
            {"properties":{"name":"Mysuru","state":"Karnataka","country":"India"},"geometry":{"coordinates":[76.6,12.3]}},{"properties":{"street":"Ring Road","city":"Mysuru"},"geometry":{"coordinates":[76.6,12.3]}},{"properties":{"country":"India"},"geometry":{"coordinates":[0,0]}}]}"""))
        assertEquals(listOf("City Mall, 3 Ring Road, Old Town, Mysuru, Karnataka", "Mysuru, Karnataka", "Ring Road, Mysuru"), l.map { it.first }); assertEquals(12.30, l[0].second, 0.0); assertEquals(76.65, l[0].third, 0.0)
    }

    @Test fun doors() {
        fun kona(s: String) = Kona.apply(CarData(), "22BC03", Elm.parse("$s\r\r>")!!).open(0.0)
        assertEquals(emptyList<Int>(), kona("62BC03FDEE7C730A600000")); assertEquals(listOf(1), kona("62BC03FDEE7C732A600000")); assertEquals(listOf(0, 5), kona("62BC03FDEE7C730B610000"))
        fun tata(vararg r: String) = r.fold(CarData()) { d, s -> Tata.apply(d, "22" + s.substring(2, 6), Elm.parse("$s\r\r>")!!) }
        val d = tata("62351A00", "62351B01", "62351C01", "62351D00", "62351002"); assertEquals(listOf(1, 3), d.open(0.0)); assertEquals(2, d.regenLevel); assertEquals("Driver's door, rear right door open", doorWords(d.open(0.0)))
        val all = CarData(doors = List(6) { it < 4 }); assertEquals(4, all.open(5.0).size); assertEquals(0, all.open(40.0).size) // four doors open at speed: not doors
        assertNull(tata("62351AFF").doors!![0]); assertNull(CarData().or(d).doors) // never from last time
    }

    @Test fun paint() {
        for (m in listOf(CarModel.KONA39, CarModel.TIAGO24)) { Cars.choose(ctx, m)
            fun pic(n: String): Bitmap = ctx.assets.open("${m.stage}/$n.webp").use { android.graphics.BitmapFactory.decodeStream(it) }
            val a = pic("turn00"); assertTrue(Coat.on(ctx.assets, m.stage, "turn00", a) === a)
            Coat.set(ctx, 0xB3202A); val b = Coat.on(ctx.assets, m.stage, "turn00", a.copy(Bitmap.Config.ARGB_8888, true)); var red = 0; var same = 0
            for (x in 0 until a.width step 3) for (y in 0 until a.height step 3) { val p = a.getPixel(x, y); val q = b.getPixel(x, y); assertEquals(p ushr 24, q ushr 24); if (p == q) same++ else if (android.graphics.Color.red(q) > android.graphics.Color.blue(q) + 40) red++ }
            assertTrue("$m $red $same", red > 2_500 && same > 20_000)
            Coat.load(ctx); assertEquals(0xB3202A, Coat.of()); assertTrue(pic("bl00").let { it === Coat.on(ctx.assets, m.stage, "bl00", it) }) } // glass has no paint
    }
}
