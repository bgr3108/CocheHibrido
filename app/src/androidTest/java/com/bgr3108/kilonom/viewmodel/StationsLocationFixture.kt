package com.bgr3108.kilonom.viewmodel

import android.os.SystemClock
import com.bgr3108.kilonom.stations.StationCoordinates
import com.bgr3108.kilonom.stations.StationLocationAccess
import com.bgr3108.kilonom.stations.StationLocationFix

internal fun StationsViewModel.publishTestApproximateLocation(coordinates: StationCoordinates) {
    val now = SystemClock.elapsedRealtimeNanos()
    updateCurrentLocation(StationLocationFix(coordinates, 2_000f, StationLocationAccess.APPROXIMATE, now), now)
}
