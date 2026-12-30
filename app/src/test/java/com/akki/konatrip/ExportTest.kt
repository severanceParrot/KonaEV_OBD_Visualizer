package com.akki.konatrip

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ExportTest {
    @Test fun tripJsonHasEverySampleAndTheTemperatures() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val id = 1_764_000_000_000
        val w = TripWriter(ctx, id)
        repeat(600) { i -> w.add(Sample(id + i * 1000L, 12.9 + i * 0.00005, 77.6, 900.0, 40.0, 80 - i * 0.01, 8.0, 27.0 + i * 0.005,
            outC = 30.0 + i * 0.01, inC = 24.0, battMinC = 25.0, tp = listOf(36.0, 36.0, 35.0, 35.0), tt = listOf(30.0, 30.0, 29.0, 29.0), soh = 96.4)) }
        w.finish()
        val t = TripStore.list(ctx).first()
        val j = TripExport.json(ctx, t)
        val cols = j.getJSONObject("samples").getJSONArray("columns")
        assertEquals(1 + Sample.COLS.size, cols.length())
        assertEquals(600, j.getJSONObject("samples").getJSONArray("rows").length())
        assertEquals(cols.length(), j.getJSONObject("samples").getJSONArray("rows").getJSONArray(0).length())
        val temps = j.getJSONObject("summary").getJSONObject("temperaturesC")
        assertEquals(30.0, temps.getJSONObject("outside").getDouble("start"), 1e-6)
        assertEquals(24.0, temps.getJSONObject("cabin").getDouble("avg"), 1e-6)
        assertEquals(36.0, j.getJSONObject("summary").getJSONObject("tyrePressurePsi").getJSONObject("FL").getDouble("max"), 1e-6)
        Sample.COLS.forEach { assertTrue(it, TripExport.COLUMNS[it]!!.isNotBlank()) }

        val csv = TripExport.csv(ctx, t).trim().lines().map { it.split(',') }
        assertEquals(601, csv.size)
        assertEquals(setOf(4 + Sample.COLS.size), csv.map { it.size }.toSet())
        assertEquals("30", csv[1][csv[0].indexOf("Outside (C)")])
        assertEquals(t.km, csv.last()[2].toDouble(), 0.01); assertEquals(t.kwh, csv.last()[3].toDouble(), 0.01)

        val zip = ZipFile(TripExport.allFile(ctx))
        val names = zip.entries().toList().map { it.name }
        assertTrue(names.containsAll(listOf("README.md", "trips.csv", "trips/$id.csv")))
        val rows = zip.getInputStream(zip.getEntry("trips.csv")).bufferedReader().readLines()
        assertEquals(2, rows.size)
        assertEquals(rows[0].split(',').size, rows[1].split(',').size)
    }
}
