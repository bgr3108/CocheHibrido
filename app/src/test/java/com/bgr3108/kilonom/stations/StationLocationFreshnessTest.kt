package com.bgr3108.kilonom.stations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class StationLocationFreshnessTest {
    private val now = 1_000.minutes.inWholeNanoseconds

    @Test
    fun recentLocation_isReused() {
        assertTrue(isLastKnownLocationFresh(now - 1.minutes.inWholeNanoseconds, now))
        assertTrue(candidate(now - 1.minutes.inWholeNanoseconds).isFresh(now))
    }

    @Test
    fun locationAtFreshnessBoundary_isReused() {
        assertTrue(isLastKnownLocationFresh(now - MAX_LAST_KNOWN_LOCATION_AGE.inWholeNanoseconds, now))
    }

    @Test
    fun locationJustPastFreshnessBoundary_isNotReused() {
        assertFalse(isLastKnownLocationFresh(now - MAX_LAST_KNOWN_LOCATION_AGE.inWholeNanoseconds - 1L, now))
    }

    @Test
    fun staleLocation_isNotReturnedSoTheProviderCanRequestANewFix() {
        assertFalse(candidate(now - 3.minutes.inWholeNanoseconds).isFresh(now))
    }

    @Test
    fun locationsSeveralHoursOrDaysOld_areNotReused() {
        assertFalse(isLastKnownLocationFresh(now - 6.hours.inWholeNanoseconds, now))
        assertFalse(isLastKnownLocationFresh(now - 2.days.inWholeNanoseconds, now))
    }

    @Test
    fun invalidOrInconsistentMonotonicTimestamp_isNeverReused() {
        assertFalse(isLastKnownLocationFresh(0L, now))
        assertFalse(isLastKnownLocationFresh(now, now - 1L))
    }

    @Test
    fun lowAccuracyDoesNotTurnAPreciseGrantIntoAnApproximateFix() {
        val fix = candidate(now).copy(access = StationLocationAccess.PRECISE, accuracyMeters = 2000f)
        assertEquals(StationLocationAccess.PRECISE, fix.access)
        assertTrue(fix.isFresh(now))
    }

    @Test
    fun noLastKnownLocation_leavesTheProviderToRequestANewFix() = runBlocking {
        val fresh = candidate(now)
        assertEquals(fresh, resolveStationLocation(null) { fresh })
    }

    @Test
    fun freshLastKnownLocation_isReusedWithoutRequestingAnotherFix() = runBlocking {
        var currentFixRequested = false
        val fresh = StationCoordinates(28.123, -15.432)

        val result = resolveStationLocation(fresh) {
            currentFixRequested = true
            null
        }

        assertEquals(fresh, result)
        assertFalse(currentFixRequested)
    }

    @Test
    fun staleLocation_requestsANewFixAndDoesNotFallBackWhenThatRequestFails() = runBlocking {
        val stale = candidate(now - 3.minutes.inWholeNanoseconds).takeIf { it.isFresh(now) }
        var currentFixRequested = false

        val result = resolveStationLocation(stale) {
            currentFixRequested = true
            null
        }

        assertTrue(currentFixRequested)
        assertNull(result)
    }

    private fun candidate(elapsedRealtimeNanos: Long) = StationLocationFix(
        coordinates = StationCoordinates(28.123, -15.432),
        elapsedRealtimeNanos = elapsedRealtimeNanos,
        access = StationLocationAccess.APPROXIMATE,
        accuracyMeters = 20f
    )
}
