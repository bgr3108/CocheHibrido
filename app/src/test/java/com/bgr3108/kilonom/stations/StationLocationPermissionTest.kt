package com.bgr3108.kilonom.stations

import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StationLocationPermissionTest {
    @Test
    fun coarsePermissionFromTheDialog_continuesTheLocationFlow() {
        assertTrue(
            StationLocationPermissions(coarse = true, fine = false).allows(StationLocationAccess.APPROXIMATE)
        )
    }

    @Test
    fun historicalFineGrant_neverAuthorizesNewApproximateRead() {
        val permissions = StationLocationPermissions(coarse = true, fine = true)
        assertFalse(permissions.allows(StationLocationAccess.APPROXIMATE))
        assertTrue(permissions.allows(StationLocationAccess.PRECISE))
    }

    @Test
    fun rejectedPermission_keepsTheLocationFeatureInactive() {
        val denied = StationLocationPermissions(coarse = false, fine = false)
        assertFalse(denied.allows(StationLocationAccess.APPROXIMATE))
        assertFalse(denied.allows(StationLocationAccess.PRECISE))
    }

    @Test
    fun coarseLocation_usesTheNetworkProviderWithoutRequiringFinePermission() {
        assertEquals(
            listOf(LocationManager.NETWORK_PROVIDER),
            locationProviderOrder(hasFinePermission = false, networkEnabled = true, gpsEnabled = true)
        )
    }

    @Test
    fun explicitFineLocation_triesGpsBeforeTheNetworkFallback() {
        assertEquals(
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER),
            locationProviderOrder(hasFinePermission = true, networkEnabled = true, gpsEnabled = true)
        )
    }

    @Test fun noEnabledNetworkProvider_doesNotUseGpsForApproximate() {
        assertEquals(emptyList<String>(), locationProviderOrder(false, networkEnabled = false, gpsEnabled = true))
    }

    @Test fun revokedFineGrant_preventsAnotherPreciseReadEvenWithCoarse() {
        assertFalse(StationLocationPermissions(coarse = true, fine = false).allows(StationLocationAccess.PRECISE))
    }

    @Test
    fun validInMemoryLocation_enablesDistanceSortingWithoutPersistingIt() {
        assertTrue(canSortStationsByDistance(StationCoordinates(40.4168, -3.7038)))
        assertFalse(canSortStationsByDistance(null))
    }
}
