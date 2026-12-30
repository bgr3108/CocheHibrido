package com.bgr3108.kilonom.stations

import android.os.SystemClock
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bgr3108.kilonom.chargers.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MapAreaRoomTest {
    @Test fun boundedQueriesMatchAcrossPagesAndMap() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fuel = Room.inMemoryDatabaseBuilder(context, StationCacheDatabase::class.java).build()
        val chargers = Room.inMemoryDatabaseBuilder(context, ChargerCacheDatabase::class.java).build()
        try {
                val f = fuel.stationCacheDao()
                val c = chargers.chargerCacheDao()
                val fr = StationRepository(fuel, f)
                val cr = ChargerRepository(chargers, c)
                val n = 12000
                val area = StationMapBounds(60.0, 179.5, 60.5, -179.5)
                val ff = StationFilter(province = "old", municipality = "old")
                val cf = ChargerFilter(province = "old", municipality = "old", minimumPowerKw = 50.0,
                    operatorName = "Test", connectorType = ChargerConnectorType.TYPE_2)
                fun lon(i: Int) = when {
                    i >= 2000 -> 0.0
                    i % 2 == 0 -> 179.5
                    else -> -179.5
                }
                (0 until n).chunked(500).forEach { ids ->
                    f.insertStations(ids.map { i -> FuelStationEntity(i.toString(), "F$i", "", "NEW", "NEW",
                        null, 60.0, lon(i), null, null, null, null, null) })
                    f.insertPrices(ids.map { i -> FuelStationPriceEntity(i.toString(), "1", "Test", 1.0 + i,
                        if (i % 5 == 0) "DIESEL" else ff.fuelType.name, 1) })
                    c.insertInstallations(ids.map { i -> ChargerInstallationEntity(i.toString(), "C$i",
                        if (i % 7 == 0) "Other" else "Test", null, "", "NEW", "NEW", null, null, null, null,
                        60.0, lon(i), null, if (i % 5 == 0) 10.0 else 50.0 + i) })
                    c.insertConnectors(ids.flatMap { i -> (0..2).map { j -> ChargerConnectorEntity(
                        "$i-$j", i.toString(), null, null,
                        if (i % 3 == 0) "CHAdeMO" else "IEC_62196_T2", null, null,
                        if (i % 5 == 0) 10.0 else 50.0 + i, null, null
                    ) } })
                }
                val expectedFuel = (0 until 2000).filter { it % 5 != 0 }.map(Int::toString)
                val expectedChargers = (0 until 2000).filter { it % 5 != 0 && it % 7 != 0 && it % 3 != 0 }
                suspend fun <T : Any> timed(label: String, work: suspend () -> T): T {
                    val start = SystemClock.elapsedRealtimeNanos()
                    return work().also { android.util.Log.i("MapAreaRoom", "$label: ${(SystemClock.elapsedRealtimeNanos() - start) / 1e6} ms") }
                }
                val fuelPages = timed("fuel all pages") { pages(f.pagingStationsInMapArea(ff.fuelType.name, 60.0, 179.5, 60.5, -179.5, 1)) }.map { it.externalId }
                assertEquals(expectedFuel, fuelPages)
                assertEquals(fuelPages, timed("fuel map") { fr.observeStationsInMapArea(ff, area).first() }.map { it.externalId })
                for (byName in listOf(0, 1)) {
                    val rows = timed("charger all pages order=$byName") { pages(c.pagingChargersInMapArea(
                        1, listOf("IEC_62196_T2"), 50.0, "Test", 60.0, 179.5, 60.5, -179.5, 1, byName
                    )) }.map { it.externalId }
                    val ordered = if (byName == 0) expectedChargers.reversed() else expectedChargers.sortedBy { "C$it" }
                    assertEquals(ordered.map(Int::toString), rows)
                }
                assertEquals(expectedChargers.map(Int::toString).toSet(),
                    timed("charger map") { cr.observeChargersInMapArea(cf, area).first() }.map { it.externalId }.toSet())
                val empty = StationMapBounds(0.0, 0.0, 0.1, 0.1)
                assertTrue(fr.observeStationsInMapArea(ff, empty).first().isEmpty())
                assertTrue(cr.observeChargersInMapArea(cf, empty).first().isEmpty())
                for (bad in listOf(empty.copy(north = 1.0), empty.copy(east = 1.0), empty.copy(east = Double.NaN))) {
                    assertRejectedArea { fr.observeStationsInMapArea(ff, bad).first() }
                    assertRejectedArea { fr.pagingStationsInMapArea(ff, bad).first() }
                    assertRejectedArea { cr.observeChargersInMapArea(cf, bad).first() }
                    assertRejectedArea { cr.pagingChargersInMapArea(cf, bad).first() }
                }
        } finally {
            chargers.close()
            fuel.close()
        }
    }

    private suspend fun assertRejectedArea(query: suspend () -> Unit) {
        try {
            query()
        } catch (_: IllegalArgumentException) {
            return
        }
        fail("Expected the query to reject invalid map area bounds")
    }

    private suspend fun <T : Any> pages(source: PagingSource<Int, T>): List<T> {
        val rows = mutableListOf<T>()
        var page = source.load(PagingSource.LoadParams.Refresh(null, 60, false)) as PagingSource.LoadResult.Page<Int, T>
        while (true) {
            rows += page.data
            val key = page.nextKey ?: return rows
            page = source.load(PagingSource.LoadParams.Append(key, 40, false)) as PagingSource.LoadResult.Page<Int, T>
        }
    }
}
