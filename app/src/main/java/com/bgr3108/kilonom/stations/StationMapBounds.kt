package com.bgr3108.kilonom.stations

import kotlin.math.PI
import kotlin.math.cos

internal const val MAP_AREA_MAX_DIMENSION_KM = 100.0
private const val EARTH_RADIUS_KM = 6371.0

/**
 * Geographic viewport used only while a station map is visible.
 *
 * Longitudes follow the usual geographic convention. A west value greater than east represents a
 * viewport crossing the antimeridian, which keeps the Room boundary independent of MapLibre.
 */
data class StationMapBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double
) {
    val crossesAntimeridian: Boolean get() = west > east

    fun isValid(): Boolean =
        south in -90.0..90.0 && north in -90.0..90.0 && south <= north &&
            west in -180.0..180.0 && east in -180.0..180.0

    /** Maximum north/south and east/west arc lengths within this geographic rectangle. */
    internal fun isValidSearchArea(): Boolean {
        if (!isValid() || south == north) return false
        val longitudeDegrees = if (crossesAntimeridian) 360.0 - west + east else east - west
        if (longitudeDegrees <= 0.0 || longitudeDegrees > 180.0) return false
        val closestLatitude = when {
            south > 0.0 -> south
            north < 0.0 -> north
            else -> 0.0
        }
        val meridianKm = EARTH_RADIUS_KM * (north - south) * PI / 180.0
        val parallelKm = EARTH_RADIUS_KM * cos(closestLatitude * PI / 180.0) * longitudeDegrees * PI / 180.0
        return meridianKm <= MAP_AREA_MAX_DIMENSION_KM && parallelKm <= MAP_AREA_MAX_DIMENSION_KM
    }

    fun contains(coordinates: StationCoordinates): Boolean =
        coordinates.latitude in south..north &&
            if (crossesAntimeridian) {
                coordinates.longitude >= west || coordinates.longitude <= east
            } else {
                coordinates.longitude in west..east
            }

    /** Intersects this viewport with the small, non-wrapping box used by nearby searches. */
    fun intersect(box: StationBoundingBox): StationMapBounds? {
        val intersectionSouth = maxOf(south, box.minLatitude)
        val intersectionNorth = minOf(north, box.maxLatitude)
        if (intersectionSouth > intersectionNorth) return null

        val intersections = longitudeIntervals()
            .mapNotNull { interval ->
                val start = maxOf(interval.first, box.minLongitude)
                val end = minOf(interval.second, box.maxLongitude)
                if (start <= end) start to end else null
            }
        return intersections.singleOrNull()?.let { (west, east) ->
            StationMapBounds(intersectionSouth, west, intersectionNorth, east)
        }
    }

    private fun longitudeIntervals(): List<Pair<Double, Double>> =
        if (crossesAntimeridian) listOf(west to 180.0, -180.0 to east)
        else listOf(west to east)

    internal fun intersectViewport(viewport: StationMapBounds): List<StationMapBounds> {
        if (!isValid() || !viewport.isValid()) return emptyList()
        val bottom = maxOf(south, viewport.south)
        val top = minOf(north, viewport.north)
        if (bottom > top) return emptyList()
        val parts = longitudeIntervals().flatMap { (left, right) ->
            viewport.longitudeIntervals().mapNotNull { (viewLeft, viewRight) ->
                val start = maxOf(left, viewLeft)
                val end = minOf(right, viewRight)
                if (start <= end) StationMapBounds(bottom, start, top, end) else null
            }
        }
        val eastern = parts.firstOrNull { it.east == 180.0 }
        val western = parts.firstOrNull { it.west == -180.0 }
        return if (eastern != null && western != null && eastern != western) {
            parts - eastern - western + StationMapBounds(bottom, eastern.west, top, western.east)
        } else parts
    }
}

/** Aggregate projection used to position a scoped map without materialising its map points. */
data class StationMapBoundsRow(
    val south: Double?,
    val west: Double?,
    val north: Double?,
    val east: Double?
)

internal fun StationMapBoundsRow.toStationMapBoundsOrNull(): StationMapBounds? =
    if (south == null || west == null || north == null || east == null) null
    else StationMapBounds(south, west, north, east).takeIf(StationMapBounds::isValid)
