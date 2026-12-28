package com.bgr3108.kilonom.stations

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAreaBoundsTest {
    @Test fun validatesEachDimensionSeparately() {
        assertTrue(StationMapBounds(0.0, 0.0, 0.8, 0.8).isValidSearchArea())
        assertFalse(StationMapBounds(0.0, 0.0, 0.1, 1.0).isValidSearchArea())
        assertFalse(StationMapBounds(0.0, 0.0, 1.0, 0.1).isValidSearchArea())
    }

    @Test fun handlesLatitudeAndAntimeridian() {
        assertTrue(StationMapBounds(60.0, 179.5, 60.5, -179.5).isValidSearchArea())
        assertFalse(StationMapBounds(0.0, 179.5, 0.1, -179.5).isValidSearchArea())
        assertFalse(StationMapBounds(0.0, -180.0, 0.1, 180.0).isValidSearchArea())
    }

    @Test fun rejectsDegenerateAndInvalidBounds() {
        assertFalse(StationMapBounds(1.0, 1.0, 1.0, 2.0).isValidSearchArea())
        assertFalse(StationMapBounds(0.0, 1.0, 0.1, 1.0).isValidSearchArea())
        assertFalse(StationMapBounds(Double.NaN, 0.0, 1.0, 1.0).isValidSearchArea())
    }
}
