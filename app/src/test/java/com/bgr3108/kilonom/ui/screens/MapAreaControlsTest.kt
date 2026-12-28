package com.bgr3108.kilonom.ui.screens

import com.bgr3108.kilonom.stations.StationMapBounds
import org.junit.Assert.*
import org.junit.Test

class MapAreaControlsTest {
    @Test fun ignoresSmallMovementsAndDetectsPanAndZoom() {
        val area = StationMapBounds(40.0, -4.0, 40.5, -3.5)
        assertFalse(significantlyDifferentArea(area, area.copy(south = 40.01)))
        assertTrue(significantlyDifferentArea(area, area.copy(south = 40.2)))
        assertTrue(significantlyDifferentArea(area, area.copy(west = -3.9, east = -3.4)))
    }

    @Test fun treatsEquivalentAntimeridianEdgesAsEqual() {
        val area = StationMapBounds(40.0, 180.0, 40.5, -179.5)
        assertFalse(significantlyDifferentArea(area, area.copy(west = -180.0)))
    }
}
