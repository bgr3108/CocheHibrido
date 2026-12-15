package com.bgr3108.kilonom.ui.screens

import com.bgr3108.kilonom.stations.StationCoordinates
import com.bgr3108.kilonom.stations.StationMapBounds
import com.bgr3108.kilonom.stations.StationLocationAccess
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationSearchScope
import com.bgr3108.kilonom.viewmodel.ScopedMapBounds
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class StationMapCameraTest {
    @Test fun provinceChangesInvalidateSavedCamera() {
        assertNotEquals(stationMapCameraScopeKey(zone), stationMapCameraScopeKey(zone.copy(province = "SEVILLA")))
    }
    @Test fun municipalityChangesInvalidateSavedCamera() {
        assertNotEquals(stationMapCameraScopeKey(zone), stationMapCameraScopeKey(zone.copy(municipality = "Madrid")))
        assertNotEquals(stationMapCameraScopeKey(zone), stationMapCameraScopeKey(zone.copy(municipality = "null")))
    }
    @Test fun nearbyLocationsReuseOneMapAndAreCentredByExplicitRequests() {
        assertEquals(stationMapCameraScopeKey(StationSearchScope.Nearby(StationCoordinates(40.0, -3.0))),
            stationMapCameraScopeKey(StationSearchScope.Nearby(StationCoordinates(41.0, -4.0))))
    }
    @Test fun boundsAreAvailableForTheirOwnScope() {
        assertEquals(bounds, ScopedMapBounds(zone, bounds).forScope(zone))
    }
    @Test fun delayedBoundsNeverApplyToAnotherProvinceOrMunicipality() {
        val frame = ScopedMapBounds(zone, bounds)
        assertNull(frame.forScope(zone.copy(province = "SEVILLA")))
        assertNull(frame.forScope(zone.copy(municipality = "Madrid")))
    }
    @Test fun missingBoundsAndNoScopeDoNotInventACameraTarget() {
        assertNull(ScopedMapBounds(zone, null).forScope(zone))
        assertNull(ScopedMapBounds(zone, bounds).forScope(StationSearchScope.None))
    }

    @Test fun coarseAccuracyWidensTheMapAndRoundsDisplayedDistance() {
        val coarse = StationLocationFix(origin, 2_000f, StationLocationAccess.APPROXIMATE, 1)
        val precise = coarse.copy(accuracyMeters = 10f, access = StationLocationAccess.PRECISE)
        assertTrue(locationCameraZoom(origin, coarse) < locationCameraZoom(origin, precise))
        assertTrue(locationCameraZoom(origin, coarse.copy(accuracyMeters = 5_000f)) < locationCameraZoom(origin, coarse))
        assertTrue(locationCameraZoom(origin, coarse.copy(accuracyMeters = null)).isFinite())
        assertEquals("Distancia estimada: menos de 2 km", 800.0.toStationDistanceLabel(coarse))
        assertEquals("Distancia estimada: 4 km", 3_690.0.toStationDistanceLabel(coarse))
        assertEquals("Distancia aproximada: 800 m", 800.0.toStationDistanceLabel(precise))
    }

    @Test fun personalFrameAndZoomAroundItsCentreAreNotSavedAsManual() {
        val selection = NearbyCameraSelection(null)
        val personal = userLocationCamera(origin)
        selection.beginAutomaticFrame(origin)
        selection.recordGesture(personal.copy(zoom = 14.0))
        assertNull(selection.manualCamera)
        val panned = userLocationCamera(StationCoordinates(40.44, -3.72))
        selection.recordGesture(panned)
        assertEquals(panned, selection.manualCamera)
        selection.beginAutomaticFrame(origin)
        assertNull(selection.manualCamera)
    }

    @Test fun revokedPermissionAndExpiredFixEndUse() = runBlocking {
        var checks = 0
        awaitPreciseLocationInvalidation(30.seconds) { checks++; false }
        assertEquals(1, checks)
        awaitPreciseLocationInvalidation(Duration.ZERO) { error("Expired fix must not use a grant") }
    }

    @Test fun cancellingPermissionObservationDoesNotCompleteAsExpiry() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var completed = false
        val job = launch {
            awaitPreciseLocationInvalidation(30.seconds) { started.complete(Unit); true }
            completed = true
        }
        started.await()
        job.cancelAndJoin()
        assertFalse(completed)
    }

    private val origin = StationCoordinates(40.4, -3.7)
    private val zone = StationSearchScope.ManualZone("MADRID", null)
    private val bounds = StationMapBounds(40.0, -4.0, 41.0, -3.0)
}
