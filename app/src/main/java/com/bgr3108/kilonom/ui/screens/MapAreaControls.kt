package com.bgr3108.kilonom.ui.screens

import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.bgr3108.kilonom.R
import com.bgr3108.kilonom.stations.StationMapBounds
import org.maplibre.compose.camera.CameraMoveReason
import org.maplibre.compose.map.MapState
import kotlin.math.abs

internal fun significantlyDifferentArea(previous: StationMapBounds, next: StationMapBounds): Boolean {
    fun longitudeDelta(a: Double, b: Double): Double = minOf(abs(a - b), 360.0 - abs(a - b))
    val width = (if (previous.crossesAntimeridian) 360 + previous.east - previous.west
        else previous.east - previous.west).coerceAtLeast(0.000001)
    val height = (previous.north - previous.south).coerceAtLeast(0.000001)
    return longitudeDelta(previous.west, next.west) >= width * 0.1 ||
        longitudeDelta(previous.east, next.east) >= width * 0.1 ||
        abs(previous.south - next.south) >= height * 0.1 ||
        abs(previous.north - next.north) >= height * 0.1
}

@Composable
internal fun MapAreaPrompt(
    state: MapState,
    waitingForInitialCamera: Boolean,
    onConfirm: (StationMapBounds) -> Boolean,
    modifier: Modifier = Modifier
) {
    var candidate by remember(state) { mutableStateOf<StationMapBounds?>(null) }
    LaunchedEffect(state, waitingForInitialCamera) {
        if (waitingForInitialCamera) return@LaunchedEffect
        var baseline: StationMapBounds? = null
        var gesture = false
        snapshotFlow {
            Triple(state.isCameraMoving, state.cameraMoveReason, state.viewport?.visibleBounds?.toStationMapBounds())
        }.collect { (moving, reason, bounds) ->
            if (moving) {
                gesture = reason == CameraMoveReason.Gesture
                candidate = null
            } else if (bounds?.isValid() == true) {
                val previous = baseline
                if (gesture && previous != null && significantlyDifferentArea(previous, bounds)) {
                    candidate = bounds
                }
                baseline = bounds
                gesture = false
            }
        }
    }
    val bounds = candidate ?: return
    if (bounds.isValidSearchArea()) {
        Button(onClick = { if (onConfirm(bounds)) candidate = null }, modifier = modifier) {
            Text(stringResource(R.string.stations_search_this_area))
        }
    } else {
        Surface(modifier = modifier, shape = androidx.compose.material3.MaterialTheme.shapes.medium) {
            Text(stringResource(R.string.stations_zoom_to_search_area), Modifier.padding(12.dp))
        }
    }
}
