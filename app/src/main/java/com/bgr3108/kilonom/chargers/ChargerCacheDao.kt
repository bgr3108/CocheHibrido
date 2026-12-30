package com.bgr3108.kilonom.chargers

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.bgr3108.kilonom.stations.StationMapBoundsRow
import androidx.paging.PagingSource
import kotlinx.coroutines.flow.Flow

// The cached installation maximum already summarises all connector types. Only a
// connector-type filter needs the indexed per-installation connector lookup.
private const val VALID_INSTALLATION_POWER = """CASE
    WHEN i.maxPowerKw BETWEEN 0.0 AND 1.7976931348623157e308 THEN i.maxPowerKw END"""

private const val MATCHING_CONNECTOR = """
    c.installationId = i.externalId AND c.connectorType IN (:connectorCodes)
    AND (:minimumPowerKw IS NULL OR
        (c.maxPowerKw BETWEEN 0.0 AND 1.7976931348623157e308 AND c.maxPowerKw >= :minimumPowerKw))
"""

private const val MATCHING_MAX_POWER = """(
    SELECT MAX(c.maxPowerKw) FROM charger_connectors c
    WHERE """ + MATCHING_CONNECTOR + """ AND c.maxPowerKw BETWEEN 0.0 AND 1.7976931348623157e308
)"""
private const val INSTALLATION_POWER_MATCHES =
    "(:minimumPowerKw IS NULL OR (" + VALID_INSTALLATION_POWER + ") >= :minimumPowerKw)"
private const val HAS_MATCHING_CONNECTOR =
    "EXISTS (SELECT 1 FROM charger_connectors c WHERE " + MATCHING_CONNECTOR + ")"
private const val CHARGER_MATCHES = "CASE WHEN :connectorFilterEnabled = 0 THEN " +
    INSTALLATION_POWER_MATCHES + " ELSE " + HAS_MATCHING_CONNECTOR + " END"
private const val FILTERED_POWER = "CASE WHEN :connectorFilterEnabled = 0 THEN " +
    VALID_INSTALLATION_POWER + " ELSE " + MATCHING_MAX_POWER + " END"

private const val CHARGER_COLUMNS = """
    SELECT externalId, name, operatorName, address, municipality, province, schedule, latitude, longitude,
           sourceUpdatedAtMillis,
"""
private const val FILTERED_CHARGER_ROWS = CHARGER_COLUMNS + FILTERED_POWER +
    " AS maxPowerKw, connectorTypesEncoded FROM charger_installations i WHERE " + CHARGER_MATCHES + " "

@Dao
interface ChargerCacheDao {
    @Query("SELECT * FROM (" + FILTERED_CHARGER_ROWS + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND i.latitude BETWEEN :south AND :north
          AND ((:crossesAntimeridian = 0 AND i.longitude BETWEEN :west AND :east)
            OR (:crossesAntimeridian = 1 AND (i.longitude >= :west OR i.longitude <= :east)))
        ) AS filtered
        ORDER BY CASE WHEN :sortByName = 1 THEN COALESCE(operatorName, name) END COLLATE NOCASE,
                 CASE WHEN :sortByName = 0 THEN maxPowerKw END DESC, name COLLATE NOCASE, externalId
    """)
    fun pagingChargersInMapArea(
        connectorFilterEnabled: Int, connectorCodes: List<String>, minimumPowerKw: Double?,
        operatorName: String?, south: Double, west: Double, north: Double, east: Double,
        crossesAntimeridian: Int, sortByName: Int
    ): PagingSource<Int, ChargerListRow>

    @Query("SELECT * FROM charger_cache_metadata WHERE id = 1")
    fun observeMetadata(): Flow<ChargerCacheMetadataEntity?>

    @Query("SELECT * FROM charger_cache_metadata WHERE id = 1")
    suspend fun getMetadata(): ChargerCacheMetadataEntity?

    @Query("SELECT COUNT(*) FROM charger_installations")
    suspend fun getInstallationCount(): Int

    @Query("SELECT COUNT(*) FROM charger_connectors")
    suspend fun getConnectorCount(): Int

    @Query("SELECT DISTINCT province FROM charger_installations WHERE province != '' ORDER BY province COLLATE NOCASE")
    fun observeProvinces(): Flow<List<String>>

    @Query("SELECT DISTINCT municipality FROM charger_installations WHERE (:province IS NULL OR province = :province) AND municipality != '' ORDER BY municipality COLLATE NOCASE")
    fun observeMunicipalities(province: String?): Flow<List<String>>

    @Query("SELECT DISTINCT operatorName FROM charger_installations WHERE operatorName IS NOT NULL AND operatorName != '' ORDER BY operatorName COLLATE NOCASE")
    fun observeOperators(): Flow<List<String>>

    @Query("SELECT * FROM charger_installations")
    fun observeInstallations(): Flow<List<ChargerInstallationEntity>>

    @Query("SELECT installationId, connectorType, maxPowerKw FROM charger_connectors")
    fun observeConnectorSummaries(): Flow<List<ChargerConnectorSummary>>

    @Query(FILTERED_CHARGER_ROWS + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND (:province IS NULL OR i.province = :province)
          AND (:municipality IS NULL OR i.municipality = :municipality)
        ORDER BY maxPowerKw DESC, i.name COLLATE NOCASE, i.externalId
    """)
    fun pagingChargersByPower(
        connectorFilterEnabled: Int,
        connectorCodes: List<String>,
        minimumPowerKw: Double?,
        operatorName: String?,
        province: String?,
        municipality: String?
    ): PagingSource<Int, ChargerListRow>

    @Query(FILTERED_CHARGER_ROWS + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND (:province IS NULL OR i.province = :province)
          AND (:municipality IS NULL OR i.municipality = :municipality)
        ORDER BY COALESCE(i.operatorName, i.name) COLLATE NOCASE, i.name COLLATE NOCASE, i.externalId
    """)
    fun pagingChargersByName(
        connectorFilterEnabled: Int,
        connectorCodes: List<String>,
        minimumPowerKw: Double?,
        operatorName: String?,
        province: String?,
        municipality: String?
    ): PagingSource<Int, ChargerListRow>

    @Query(FILTERED_CHARGER_ROWS + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND (:province IS NULL OR i.province = :province)
          AND (:municipality IS NULL OR i.municipality = :municipality)
        ORDER BY i.name COLLATE NOCASE
    """)
    fun observeChargersForMap(
        connectorFilterEnabled: Int,
        connectorCodes: List<String>,
        minimumPowerKw: Double?,
        operatorName: String?,
        province: String?,
        municipality: String?
    ): Flow<List<ChargerListRow>>

    /** Map-only query: filters remain identical to the list, while coordinates are limited to its viewport. */
    @Query(FILTERED_CHARGER_ROWS + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND (:province IS NULL OR i.province = :province)
          AND (:municipality IS NULL OR i.municipality = :municipality)
          AND i.latitude BETWEEN :south AND :north
          AND (
              (:crossesAntimeridian = 0 AND i.longitude BETWEEN :west AND :east)
              OR (:crossesAntimeridian = 1 AND (i.longitude >= :west OR i.longitude <= :east))
          )
        ORDER BY i.name COLLATE NOCASE
    """)
    fun observeChargersForMapViewport(
        connectorFilterEnabled: Int,
        connectorCodes: List<String>,
        minimumPowerKw: Double?,
        operatorName: String?,
        province: String?,
        municipality: String?,
        south: Double,
        west: Double,
        north: Double,
        east: Double,
        crossesAntimeridian: Int
    ): Flow<List<ChargerListRow>>

    /** A one-row aggregate frames a manual map scope without loading every installation. */
    @Query("""
        SELECT MIN(i.latitude) AS south, MIN(i.longitude) AS west,
               MAX(i.latitude) AS north, MAX(i.longitude) AS east
        FROM charger_installations i
        WHERE """ + CHARGER_MATCHES + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND (:province IS NULL OR i.province = :province)
          AND (:municipality IS NULL OR i.municipality = :municipality)
    """)
    fun observeChargerMapBounds(
        connectorFilterEnabled: Int,
        connectorCodes: List<String>,
        minimumPowerKw: Double?,
        operatorName: String?,
        province: String?,
        municipality: String?
    ): Flow<StationMapBoundsRow>

    /**
     * Local candidates only. The common nearby path has no connector filter, so it must not
     * visit the 43k-row connector table merely to prove that no filter is active.
     */
    @Query(CHARGER_COLUMNS + VALID_INSTALLATION_POWER + """
        AS maxPowerKw, connectorTypesEncoded
        FROM charger_installations i
        WHERE """ + INSTALLATION_POWER_MATCHES + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND i.latitude BETWEEN :minLatitude AND :maxLatitude
          AND i.longitude BETWEEN :minLongitude AND :maxLongitude
    """)
    fun observeChargersInBoundsWithoutConnector(
        minimumPowerKw: Double?,
        operatorName: String?,
        minLatitude: Double,
        maxLatitude: Double,
        minLongitude: Double,
        maxLongitude: Double
    ): Flow<List<ChargerListRow>>

    /** Same local candidate query when a connector filter is explicitly selected. */
    @Query(CHARGER_COLUMNS + MATCHING_MAX_POWER + """
        AS maxPowerKw, connectorTypesEncoded
        FROM charger_installations i
        WHERE """ + HAS_MATCHING_CONNECTOR + """
          AND (:operatorName IS NULL OR i.operatorName = :operatorName)
          AND i.latitude BETWEEN :minLatitude AND :maxLatitude
          AND i.longitude BETWEEN :minLongitude AND :maxLongitude
    """)
    fun observeChargersInBoundsWithConnector(
        connectorCodes: List<String>,
        minimumPowerKw: Double?,
        operatorName: String?,
        minLatitude: Double,
        maxLatitude: Double,
        minLongitude: Double,
        maxLongitude: Double
    ): Flow<List<ChargerListRow>>

    @Query("DELETE FROM charger_connectors") suspend fun deleteConnectors()
    @Query("DELETE FROM charger_installations") suspend fun deleteInstallations()
    @Query("DELETE FROM charger_cache_metadata") suspend fun deleteMetadata()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertInstallations(items: List<ChargerInstallationEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertConnectors(items: List<ChargerConnectorEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertMetadata(item: ChargerCacheMetadataEntity)

    @Transaction
    suspend fun replaceCache(
        installations: List<ChargerInstallationEntity>,
        connectors: List<ChargerConnectorEntity>,
        metadata: ChargerCacheMetadataEntity,
        trace: ChargerRefreshDebugTrace? = null
    ) {
        var startedAt = trace?.now()
        deleteConnectors()
        startedAt?.let { trace?.roomStep("delete-connectors", it) }
        startedAt = trace?.now()
        deleteInstallations()
        startedAt?.let { trace?.roomStep("delete-installations", it) }
        startedAt = trace?.now()
        installations.chunked(500).forEach { insertInstallations(it) }
        startedAt?.let { trace?.roomStep("insert-installations", it, " batches=${(installations.size + 499) / 500}") }
        startedAt = trace?.now()
        connectors.chunked(1_000).forEach { insertConnectors(it) }
        startedAt?.let { trace?.roomStep("insert-connectors", it, " batches=${(connectors.size + 999) / 1_000}") }
        startedAt = trace?.now()
        insertMetadata(metadata)
        startedAt?.let { trace?.roomStep("insert-metadata", it) }
    }

    @Transaction
    suspend fun clearCache() {
        deleteConnectors()
        deleteInstallations()
        deleteMetadata()
    }
}
