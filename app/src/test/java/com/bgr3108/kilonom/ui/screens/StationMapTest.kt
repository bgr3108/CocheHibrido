package com.bgr3108.kilonom.ui.screens

import com.bgr3108.kilonom.stations.StationListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StationMapTest {

    @Test
    fun preparation_buildsMinimalGeoJsonAndStableLookupForValidStations() {
        val item = station("station-a", latitude = 28.1, longitude = -15.4)

        val preparation = prepareStationMap(listOf(item, station("missing", null, null)))
            as StationMapPreparation.Ready

        assertEquals(1, preparation.geoJson.featureCount())
        assertTrue(preparation.geoJson.contains("\"station_id\":\"station-a\""))
        assertFalse(preparation.geoJson.contains("\"schedule\""))
        assertEquals(item, preparation.stationsById["station-a"])
    }

    @Test
    fun labelsUseCurrentFuelPriceAndNeverDisplayInvalidPrices() {
        val item = station("station-a", 28.1, -15.4).copy(name = "Área Norte")
        val gasoline = listOf(item).toStationGeoJson()
        val diesel = listOf(item.copy(productCode = "gasoleo_a", price = 1.429)).toStationGeoJson()
        assertTrue(gasoline.contains("\"station_label\":\"ÁN · \",\"station_price\":\"1,500 €/L\""))
        assertTrue(diesel.contains("\"station_label\":\"ÁN · \",\"station_price\":\"1,429 €/L\""))
        assertFalse(diesel.contains("1,500"))
        for (invalid in listOf(
            item.copy(hasSelectedFuel = false),
            item.copy(price = Double.NaN),
            item.copy(price = Double.POSITIVE_INFINITY),
            item.copy(price = 0.0),
            item.copy(price = -1.0)
        )) {
            assertTrue(listOf(invalid).toStationGeoJson().contains("\"station_label\":\"ÁN\",\"station_price\":\"\""))
        }
        assertFalse(listOf(item.copy(name = "", price = 0.0)).toStationGeoJson().contains("station_label"))
    }

    @Test
    fun preparationFailure_returnsSafeStateInsteadOfThrowingIntoCompose() {
        val preparation = prepareStationMap(listOf(station("station-a", 28.1, -15.4))) {
            error("Synthetic serialization failure")
        }

        assertEquals(StationMapPreparation.Failed, preparation)
    }

    private fun station(id: String, latitude: Double?, longitude: Double?) = StationListItem(
        externalId = id,
        name = "Station $id",
        address = "Address",
        municipality = "Municipality",
        province = "Province",
        latitude = latitude,
        longitude = longitude,
        schedule = null,
        sourceUpdatedAtMillis = null,
        productCode = "gasolina_95_e5",
        price = 1.5,
        productName = "Gasolina 95",
        hasSelectedFuel = true
    )

    private fun String.featureCount(): Int = "\"type\":\"Feature\"".toRegex().findAll(this).count()
}
