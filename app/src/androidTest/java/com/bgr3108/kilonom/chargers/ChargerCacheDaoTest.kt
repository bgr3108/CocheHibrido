package com.bgr3108.kilonom.chargers

import com.bgr3108.kilonom.stations.StationMapBounds
import com.bgr3108.kilonom.stations.StationCoordinates

import androidx.room.Room
import androidx.paging.PagingSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class ChargerCacheDaoTest {
    private lateinit var database: ChargerCacheDatabase
    private lateinit var dao: ChargerCacheDao

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            ChargerCacheDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.chargerCacheDao()
    }

    @After fun tearDown() = database.close()

    @Test
    fun replaceAndClear_affectOnlyIndependentChargerCache() = runBlocking {
        dao.replaceCache(
            installations = listOf(installation("a")),
            connectors = listOf(connector("a|1", "a", 50.0)),
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )
        assertEquals(listOf("a"), dao.observeInstallations().first().map { it.externalId })
        assertEquals(listOf("a"), dao.observeConnectorSummaries().first().map { it.installationId })
        dao.clearCache()
        assertTrue(dao.observeInstallations().first().isEmpty())
        assertTrue(dao.observeConnectorSummaries().first().isEmpty())
        assertEquals(null, dao.getMetadata())
    }

    @Test
    fun failedRefresh_preservesExistingChargerCache() = runBlocking {
        dao.replaceCache(
            installations = listOf(installation("preserved")),
            connectors = listOf(connector("preserved|1", "preserved", 22.0)),
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )
        val repository = ChargerRepository(database, dao) { throw IOException("offline") }
        assertTrue(repository.refresh().isFailure)
        assertPreservedCache()
    }

    @Test
    fun malformedOrIncompleteChargerDownload_preservesExistingCacheAndMetadata() = runBlocking {
        dao.replaceCache(
            installations = listOf(installation("preserved")),
            connectors = listOf(connector("preserved|1", "preserved", 22.0)),
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )

        val malformedRepository = ChargerRepository(database, dao) {
            MitecoChargersParser.parse(java.io.StringReader("COD.INSTALACION;ID. CONECTOR\n\"partial"))
        }
        assertTrue(malformedRepository.refresh().isFailure)
        assertPreservedCache()

        val incompleteRepository = ChargerRepository(database, dao) {
            val declared = "RIPREE body".toByteArray()
            CountingInputStream(java.io.ByteArrayInputStream(declared.copyOf(declared.size - 1))).use { input ->
                val buffer = ByteArray(16)
                while (true) {
                    if (input.read(buffer) == -1) break
                }
                input.requireCompleteResponse(declared.size.toLong(), contentEncoding = null)
            }
            error("Expected the incomplete body to fail")
        }
        assertTrue(incompleteRepository.refresh().isFailure)
        assertPreservedCache()
    }

    @Test
    fun cancelledChargerRefresh_propagatesAndPreservesExistingCacheAndMetadata() = runBlocking {
        dao.replaceCache(
            installations = listOf(installation("preserved")),
            connectors = listOf(connector("preserved|1", "preserved", 22.0)),
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )
        val repository = ChargerRepository(database, dao) { throw CancellationException("cancelled") }

        try {
            repository.refresh()
            fail("Expected cancellation to propagate")
        } catch (_: CancellationException) {
            // Expected: cancellation is not a normal refresh failure.
        }
        assertPreservedCache()
    }

    @Test
    fun successfulRefresh_replacesTheSeedOnlyAfterTheNewDatasetIsReady() = runBlocking {
        dao.replaceCache(
            installations = listOf(installation("seed")),
            connectors = listOf(connector("seed|1", "seed", 22.0)),
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "seed")
        )
        val refreshedInstallation = installation("fresh")
        val refreshedConnector = connector("fresh|1", "fresh", 150.0)
        val repository = ChargerRepository(database, dao) {
            ParsedChargers(listOf(refreshedInstallation), listOf(refreshedConnector), 2L)
        }

        assertTrue(repository.refresh().isSuccess)
        assertEquals(listOf("fresh"), dao.observeInstallations().first().map { it.externalId })
        assertEquals(150.0, dao.observeConnectorSummaries().first().single().maxPowerKw!!, 0.0)
    }

    @Test
    fun pagingChargers_filtersByConnectorPowerAndProvinceInSql() = runBlocking {
        val connectors = listOf(
            connector("a|1", "a", 50.0),
            connector("b|1", "b", 11.0)
        )
        dao.replaceCache(
            installations = listOf(installation("a"), installation("b")).withConnectorSummaries(connectors),
            connectors = connectors,
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )
        val page = dao.pagingChargersByPower(
            connectorFilterEnabled = 1,
            connectorCodes = listOf("IEC_62196_T2"),
            minimumPowerKw = 22.0,
            operatorName = null,
            province = "Las Palmas",
            municipality = null
        ).load(PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false)).requirePage()

        assertEquals(listOf("a"), page.data.map { it.externalId })
        assertEquals(50.0, page.data.single().maxPowerKw!!, 0.0)
        assertEquals(listOf("Las Palmas"), dao.observeProvinces().first())
        assertEquals(listOf("Las Palmas"), dao.observeMunicipalities("Las Palmas").first())
    }

    @Test
    fun mixedConnectors_projectAndSortOnlyMatchingPowerAcrossManualScopes() = runBlocking {
        val connectors = listOf(
            connector("mixed|1", "mixed", 22.0),
            connector("mixed|2", "mixed", 11.0),
            connector("mixed|3", "mixed", 150.0, "IEC_62196_T2_COMBO"),
            connector("mid|1", "mid", 50.0),
            connector("mid|2", "mid", 75.0),
            connector("unknown|1", "unknown", null),
            connector("other|1", "other", 300.0)
        )
        val installations = listOf(
            installation("mixed"), installation("mid"), installation("unknown"),
            installation("other", municipality = "Otra", longitude = -16.0)
        ).withConnectorSummaries(connectors)
        dao.replaceCache(installations, connectors, ChargerCacheMetadataEntity(
            downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test"
        ))
        val codes = ChargerConnectorType.TYPE_2.sourceValues.toList()
        val area = StationMapBounds(28.0, -15.6, 28.3, -15.2)
        val repository = ChargerRepository(database, dao)
        val filter = ChargerFilter(connectorType = ChargerConnectorType.TYPE_2,
            province = "Las Palmas", municipality = "Las Palmas")
        val params = PagingSource.LoadParams.Refresh<Int>(null, 20, false)
        for ((minimum, expected) in listOf(
            null to linkedMapOf("mid" to 75.0, "mixed" to 22.0, "unknown" to null),
            22.0 to linkedMapOf("mid" to 75.0, "mixed" to 22.0),
            50.0 to linkedMapOf("mid" to 75.0),
            100.0 to emptyMap<String, Double?>()
        )) {
            val scoped = filter.copy(minimumPowerKw = minimum)
            val powerPage = dao.pagingChargersByPower(1, codes, minimum, null, filter.province, filter.municipality)
                .load(params).requirePage().data
            assertEquals(expected.toList(), powerPage.map { it.externalId to it.maxPowerKw })
            val namePage = dao.pagingChargersByName(1, codes, minimum, null, filter.province, filter.municipality)
                .load(params).requirePage().data
            assertEquals(expected.toSortedMap().toList(), namePage.map { it.externalId to it.maxPowerKw })
            val areaPage = dao.pagingChargersInMapArea(1, codes, minimum, null,
                area.south, area.west, area.north, area.east, 0, 0).load(params).requirePage().data
            assertEquals(expected.toList(), areaPage.map { it.externalId to it.maxPowerKw })
            assertEquals(expected, repository.observeChargers(scoped, null).first().associate { it.externalId to it.maxPowerKw })
            assertEquals(expected, repository.observeChargersForMap(scoped, area, null).first().associate { it.externalId to it.maxPowerKw })
            assertEquals(expected, repository.observeChargersInMapArea(scoped, area).first().associate { it.externalId to it.maxPowerKw })
        }
        val unfiltered = filter.copy(connectorType = null)
        assertEquals(mapOf("mixed" to 150.0, "mid" to 75.0, "unknown" to null),
            repository.observeChargersForMap(unfiltered, area, null).first().associate { it.externalId to it.maxPowerKw })
        assertEquals(listOf("mixed" to 150.0), repository.observeChargersForMap(
            unfiltered.copy(minimumPowerKw = 100.0), area, null).first().map { it.externalId to it.maxPowerKw })
    }

    @Test
    fun nearbyRadiusAndManualFrameIgnoreIncompatibleConnectors() = runBlocking {
        val origin = StationCoordinates(28.1, -15.4)
        val close = (1..12).map { installation("no-$it", latitude = 28.1 + it * 0.001) }
        val eligible = (1..12).map { installation("yes-$it", latitude = 28.25 + it * 0.001) }
        val far = installation("far", latitude = 28.42)
        val connectors = close.flatMap {
            listOf(connector("${it.externalId}/type2", it.externalId, 22.0),
                connector("${it.externalId}/ccs", it.externalId, 350.0, "IEC_62196_T2_COMBO"))
        } + eligible.flatMap {
            val power = 50.0 + it.externalId.substringAfter('-').toInt()
            listOf(connector("${it.externalId}/type2", it.externalId, power),
                connector("${it.externalId}/ccs", it.externalId, 150.0, "IEC_62196_T2_COMBO"))
        } + connector("far/type2", "far", 100.0)
        dao.replaceCache((close + eligible + far).withConnectorSummaries(connectors), connectors,
            ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test"))
        val filter = ChargerFilter(connectorType = ChargerConnectorType.TYPE_2, minimumPowerKw = 50.0)
        val repository = ChargerRepository(database, dao)
        val selection = repository.observeNearbyChargerSelection(filter, origin).first()
        assertEquals(25.0, selection.radiusKm, 0.0)
        val expected = (12 downTo 1).map { "yes-$it" to 50.0 + it }
        assertEquals(expected, selection.items.map { it.externalId to it.maxPowerKw })
        val viewport = StationMapBounds(28.0, -15.5, 28.5, -15.3)
        assertEquals(expected, repository.observeNearbyChargersForMap(filter, origin, viewport, selection.radiusKm)
            .first().map { it.externalId to it.maxPowerKw })
        assertTrue(repository.observeNearbyChargersForMap(filter, origin, viewport.copy(north = 28.2), selection.radiusKm)
            .first().isEmpty())
        assertEquals(eligible.first().latitude!!, requireNotNull(repository.observeChargerMapBounds(
            filter.copy(province = "Las Palmas", municipality = "Las Palmas")
        ).first()).south, 0.0)
    }

    @Test
    fun nearbyBounds_queryDoesNotLoadInstallationsOutsideTheLocalArea() = runBlocking {
        val connectors = listOf(connector("near|1", "near", 50.0), connector("far|1", "far", 50.0))
        dao.replaceCache(
            installations = listOf(
                installation("near"),
                installation("far").copy(latitude = 40.40, longitude = -3.70)
            ).withConnectorSummaries(connectors),
            connectors = connectors,
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )

        val results = dao.observeChargersInBoundsWithoutConnector(null, null, 28.0, 28.2, -15.5, -15.3).first()

        assertEquals(listOf("near"), results.map { it.externalId })
    }

    @Test
    fun mapViewport_queryCombinesBoundsWithProvinceMunicipalityOperatorPowerAndConnector() = runBlocking {
        val connectors = listOf(
            connector("inside|1", "inside", 150.0, "IEC_62196_T2_COMBO"),
            connector("outside|1", "outside", 150.0, "IEC_62196_T2_COMBO"),
            connector("municipality|1", "municipality", 150.0, "IEC_62196_T2_COMBO"),
            connector("operator|1", "operator", 150.0, "IEC_62196_T2_COMBO"),
            connector("power|1", "power", 50.0, "IEC_62196_T2_COMBO"),
            connector("connector|1", "connector", 150.0, "IEC_62196_T2")
        )
        dao.replaceCache(
            installations = listOf(
                installation("inside", municipality = "Madrid", province = "Madrid", latitude = 40.42, longitude = -3.70, operatorName = "Kilonom"),
                installation("outside", municipality = "Madrid", province = "Madrid", latitude = 41.0, longitude = -3.70, operatorName = "Kilonom"),
                installation("municipality", municipality = "Alcalá", province = "Madrid", latitude = 40.42, longitude = -3.70, operatorName = "Kilonom"),
                installation("operator", municipality = "Madrid", province = "Madrid", latitude = 40.42, longitude = -3.70, operatorName = "Otra"),
                installation("power", municipality = "Madrid", province = "Madrid", latitude = 40.42, longitude = -3.70, operatorName = "Kilonom"),
                installation("connector", municipality = "Madrid", province = "Madrid", latitude = 40.42, longitude = -3.70, operatorName = "Kilonom")
            ).withConnectorSummaries(connectors),
            connectors = connectors,
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )

        val results = dao.observeChargersForMapViewport(
            connectorFilterEnabled = 1,
            connectorCodes = ChargerConnectorType.CCS_COMBO_2.sourceValues.toList(),
            minimumPowerKw = 100.0,
            operatorName = "Kilonom",
            province = "Madrid",
            municipality = "Madrid",
            south = 40.40,
            west = -3.75,
            north = 40.45,
            east = -3.65,
            crossesAntimeridian = 0
        ).first()

        assertEquals(listOf("inside"), results.map { it.externalId })
    }

    @Test
    fun mapViewport_antimeridianBounds_includeBothEdgesOnly() = runBlocking {
        val connectors = listOf(
            connector("east|1", "east", 50.0),
            connector("west|1", "west", 50.0),
            connector("middle|1", "middle", 50.0)
        )
        dao.replaceCache(
            installations = listOf(
                installation("east", latitude = 0.0, longitude = 179.0),
                installation("west", latitude = 0.0, longitude = -179.0),
                installation("middle", latitude = 0.0, longitude = 0.0)
            ).withConnectorSummaries(connectors),
            connectors = connectors,
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "https://ripree.test")
        )

        val results = dao.observeChargersForMapViewport(
            connectorFilterEnabled = 0,
            connectorCodes = listOf("unused"),
            minimumPowerKw = null,
            operatorName = null,
            province = null,
            municipality = null,
            south = -1.0,
            west = 170.0,
            north = 1.0,
            east = -170.0,
            crossesAntimeridian = 1
        ).first()

        assertEquals(listOf("east", "west"), results.map { it.externalId })
    }

    @Test
    fun prepackagedSeed_createsAValidPublicCacheWithNearbyResults() {
        runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "charger_seed_asset_test"
        context.deleteDatabase(name)
        val startedAt = SystemClock.elapsedRealtime()
        val seeded = ChargerCacheDatabase.buildDatabase(context, name)
        try {
            val seededDao = seeded.chargerCacheDao()
            assertTrue(seededDao.getInstallationCount() > 10_000)
            assertTrue(seededDao.getConnectorCount() > 30_000)
            assertTrue(
                seededDao.observeChargersInBoundsWithoutConnector(
                    minimumPowerKw = null, operatorName = null,
                    minLatitude = 27.8, maxLatitude = 28.4,
                    minLongitude = -15.9, maxLongitude = -15.1
                ).first().isNotEmpty()
            )
            Log.i("KilonomSeed", "bootstrapToNearbyQueryMs=${SystemClock.elapsedRealtime() - startedAt}")
        } finally {
            seeded.close()
            context.deleteDatabase(name)
        }
        }
    }

    @Test
    fun prepackagedSeed_neverOverwritesAnExistingPublicCache() {
        runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "charger_seed_existing_cache_test"
        context.deleteDatabase(name)
        val existing = Room.databaseBuilder(context, ChargerCacheDatabase::class.java, name).build()
        existing.chargerCacheDao().replaceCache(
            installations = listOf(installation("existing")),
            connectors = listOf(connector("existing|1", "existing", 22.0)),
            metadata = ChargerCacheMetadataEntity(downloadedAtMillis = 1L, sourceUpdatedAtMillis = null, sourceUrl = "existing")
        )
        existing.close()

        val reopened = ChargerCacheDatabase.buildDatabase(context, name)
        try {
            assertEquals(listOf("existing"), reopened.chargerCacheDao().observeInstallations().first().map { it.externalId })
        } finally {
            reopened.close()
            context.deleteDatabase(name)
        }
        }
    }

    @Test
    fun destructivePublicCacheRecreation_bootstrapsAgainFromTheSeed() {
        runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "charger_seed_recreation_test"
        context.deleteDatabase(name)
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { legacy ->
            // Version 3 used connector ids that were not scoped by EVSE. A version change
            // recreates only this public cache from the corrected packaged seed.
            legacy.version = 3
            legacy.execSQL("CREATE TABLE legacy_cache (id INTEGER PRIMARY KEY)")
        }

        val recreated = ChargerCacheDatabase.buildDatabase(context, name)
        try {
            assertTrue(recreated.chargerCacheDao().getInstallationCount() > 10_000)
        } finally {
            recreated.close()
            context.deleteDatabase(name)
        }
        }
    }

    private fun installation(
        id: String,
        municipality: String = "Las Palmas",
        province: String = "Las Palmas",
        latitude: Double = 28.1,
        longitude: Double = -15.4,
        operatorName: String? = null
    ) = ChargerInstallationEntity(
        externalId = id, name = id, operatorName = operatorName, operatorCode = null, address = "", municipality = municipality,
        province = province, postalCode = null, locality = null, schedule = null, scheduleType = null,
        latitude = latitude, longitude = longitude, sourceUpdatedAtMillis = null
    )

    private fun connector(id: String, installationId: String, power: Double?, type: String = "IEC_62196_T2") = ChargerConnectorEntity(
        externalId = id, installationId = installationId, pointId = null, pointCode = null,
        connectorType = type, chargeType = "AC", connectorFormat = "Cable",
        maxPowerKw = power, voltage = null, amperage = null
    )

    private suspend fun assertPreservedCache() {
        assertEquals(listOf("preserved"), dao.observeInstallations().first().map { it.externalId })
        assertEquals(listOf("preserved"), dao.observeConnectorSummaries().first().map { it.installationId })
        assertEquals(1L, dao.getMetadata()!!.downloadedAtMillis)
    }
}

private fun <T : Any> PagingSource.LoadResult<Int, T>.requirePage(): PagingSource.LoadResult.Page<Int, T> =
    this as? PagingSource.LoadResult.Page<Int, T> ?: error("Expected a Paging page")
