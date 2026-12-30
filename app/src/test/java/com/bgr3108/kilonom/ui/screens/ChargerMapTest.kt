package com.bgr3108.kilonom.ui.screens

import com.bgr3108.kilonom.chargers.ChargerListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargerMapTest {
    @Test
    fun geoJson_usesOneMinimalFeaturePerInstallationWithValidCoordinates() {
        val geoJson = listOf(
            charger("installation-a", latitude = 40.0, longitude = -3.0),
            // Multiple connector rows for the same physical installation still produce one point.
            charger("installation-a", latitude = 40.0, longitude = -3.0),
            charger("without-coordinates", latitude = null, longitude = null)
        ).toChargerGeoJson()

        assertEquals(1, geoJson.featureCount())
        assertTrue(geoJson.contains("\"charger_id\":\"installation-a\""))
        assertFalse(geoJson.contains("connectorTypes"))
        assertFalse(geoJson.contains("operatorName"))
    }

    @Test
    fun labelsReflectProjectedPowerAndKeepUnknownPowerBlank() {
        val item = charger("mixed", 40.0, -3.0).copy(operatorName = "Red Norte", maxPowerKw = 150.0)
        assertTrue(listOf(item).toChargerGeoJson().contains("\"charger_label_power\":\"150 kW\""))
        val filtered = listOf(item.copy(maxPowerKw = 22.0)).toChargerGeoJson()
        assertTrue(filtered.contains("\"charger_label_operator\":\"RN · \",\"charger_label_power\":\"22 kW\""))
        assertFalse(filtered.contains("150 kW"))
        for (invalid in listOf(null, Double.NaN, Double.POSITIVE_INFINITY, -1.0)) {
            assertTrue(listOf(item.copy(maxPowerKw = invalid)).toChargerGeoJson()
                .contains("\"charger_label_operator\":\"RN\",\"charger_label_power\":\"\""))
        }
        assertTrue(listOf(item.copy(operatorName = null, maxPowerKw = null)).toChargerGeoJson()
            .contains("\"charger_label_operator\":\"EV\",\"charger_label_power\":\"\""))
    }

    @Test
    fun geoJson_escapesStableInstallationIdWithoutGrowingTheBuilder() {
        val geoJson = listOf(charger("station-\"north\\west", latitude = 40.0, longitude = -3.0))
            .toChargerGeoJson()

        assertTrue(geoJson.contains("station-\\\"north\\\\west"))
        assertEquals(1, geoJson.featureCount())
    }

    @Test
    fun preparation_keepsFeatureLookupByStableInstallationId() {
        val item = charger("installation-a", latitude = 40.0, longitude = -3.0)

        val preparation = prepareChargerMap(listOf(item)) as ChargerMapPreparation.Ready

        assertEquals(item, preparation.chargersById["installation-a"])
    }

    @Test
    fun preparationFailure_returnsSafeStateInsteadOfThrowingIntoCompose() {
        val preparation = prepareChargerMap(listOf(charger("installation-a", 40.0, -3.0))) {
            error("Synthetic serialization failure")
        }

        assertEquals(ChargerMapPreparation.Failed, preparation)
    }

    @Test
    fun largeInstallationSet_buildsOneFeatureForEveryUniqueValidInstallation() {
        val chargers = List(12_500) { index ->
            charger("installation-$index", latitude = 40.0 + index / 100_000.0, longitude = -3.0)
        }

        val geoJson = chargers.toChargerGeoJson()

        assertEquals(12_500, geoJson.featureCount())
    }

    @Test
    fun selectedCharger_isResolvedByStableIdAndClearedWhenTheResultExcludesIt() {
        val selected = charger("installation-a", latitude = 40.0, longitude = -3.0)
        val refreshed = selected.copy(distanceMeters = 850.0)

        assertEquals(refreshed, selectedChargerAfterFiltering(selected, listOf(refreshed)))
        assertNull(selectedChargerAfterFiltering(selected, emptyList()))
    }

    private fun charger(id: String, latitude: Double?, longitude: Double?) = ChargerListItem(
        externalId = id,
        name = "Installation $id",
        operatorName = "Operator",
        address = "Address",
        municipality = "Municipality",
        province = "Province",
        schedule = null,
        latitude = latitude,
        longitude = longitude,
        sourceUpdatedAtMillis = null,
        connectorTypes = listOf("IEC_62196_T2"),
        maxPowerKw = 22.0
    )

    private fun String.featureCount(): Int = "\"type\":\"Feature\"".toRegex().findAll(this).count()
}
