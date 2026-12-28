package com.bgr3108.kilonom.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import com.bgr3108.kilonom.stations.StationCoordinates
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationMapBounds
import com.bgr3108.kilonom.stations.StationSearchScope
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.camera.CameraMoveReason
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.map.MapState
import org.maplibre.spatialk.geojson.Position
import kotlin.time.Duration.Companion.milliseconds

/** Filters are not camera scopes; a new location is handled by its own explicit centring effect. */
internal fun stationMapCameraScopeKey(scope: StationSearchScope): String = when (scope) {
    StationSearchScope.None -> "none"
    is StationSearchScope.Nearby -> "nearby"
    is StationSearchScope.MapArea -> scope.previousManualZone?.let(::stationMapCameraScopeKey) ?: "nearby"
    is StationSearchScope.ManualZone -> "manual:${scope.province.length}:${scope.province}:" +
        (scope.municipality?.let { "${it.length}:$it" } ?: "-")
}

internal fun StationSearchScope.protectNearbyCamera(hasReading: Boolean): Boolean = when (this) {
    is StationSearchScope.Nearby -> hasReading
    is StationSearchScope.MapArea -> previousManualZone == null
    else -> false
}

/** Keep one camera while List hides Map, but never restore a different manual zone's camera. */
@Composable
internal fun rememberStationMapStateHolder(scope: StationSearchScope): SaveableStateHolder {
    val holder = rememberSaveableStateHolder()
    val scopeKey = stationMapCameraScopeKey(scope)
    var previousScope by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(scopeKey) {
        if (scope !is StationSearchScope.None) {
            if (previousScope != scopeKey) previousScope?.let(holder::removeState)
            previousScope = scopeKey
        }
    }
    return holder
}

/** MapLibre saves the camera itself. These small saved flags prevent replaying completed requests. */
@Composable
internal fun rememberStationMapCamera(
    mapState: MapState,
    initialBounds: StationMapBounds?,
    waitForInitialCamera: Boolean,
    currentLocation: StationCoordinates?,
    locationRequestId: Long,
    locationFix: StationLocationFix? = null,
    cameraSelection: NearbyCameraSelection
): State<Boolean> {
    val waiting = rememberSaveable(waitForInitialCamera) { mutableStateOf(waitForInitialCamera) }
    val centredRequest = rememberSaveable { mutableLongStateOf(Long.MIN_VALUE) }
    LaunchedEffect(initialBounds, waitForInitialCamera) {
        if (waiting.value && initialBounds != null) {
            try {
                mapState.animateCamera(initialBounds.toMapCameraPosition().toCameraUpdate(), CameraAnimation.Ease { duration = 500.milliseconds })
            } finally {
                waiting.value = false
            }
        } else if (!waitForInitialCamera) waiting.value = false
    }
    LaunchedEffect(mapState, currentLocation, locationRequestId) {
        currentLocation?.takeIf(StationCoordinates::isValid)?.let { location ->
            val newRequest = if (locationFix != null) cameraSelection.lastRequest != locationRequestId
                else centredRequest.longValue != locationRequestId
            if (newRequest) {
                cameraSelection.lastRequest = locationRequestId
                cameraSelection.beginAutomaticFrame(location)
                mapState.animateCamera(userLocationCamera(location, locationFix).toCameraUpdate(), CameraAnimation.Ease { duration = 500.milliseconds })
                if (locationFix == null) centredRequest.longValue = locationRequestId
            } else if (locationFix != null) cameraSelection.rememberAutomaticCenter(location)
        }
    }
    return waiting
}

/** In Nearby, MapLibre's own saver would save the live GPS-derived camera without distinction. */
internal class NearbyCameraSelection(initialManualCamera: CameraPosition?, initialRequest: Long = Long.MIN_VALUE) {
    var manualCamera by mutableStateOf(initialManualCamera)
        private set
    var lastRequest = initialRequest
    private var automaticCenter: StationCoordinates? = null

    fun beginAutomaticFrame(coordinates: StationCoordinates) {
        manualCamera = null
        rememberAutomaticCenter(coordinates)
    }

    fun rememberAutomaticCenter(coordinates: StationCoordinates) { automaticCenter = coordinates }

    fun recordGesture(camera: CameraPosition) {
        val automatic = automaticCenter
        // A zoom/rotation around the fix can leave the personal centre untouched.
        manualCamera = if (automatic == null ||
            kotlin.math.abs(camera.center.longitude - automatic.longitude) > 0.000001 ||
            kotlin.math.abs(camera.center.latitude - automatic.latitude) > 0.000001
        ) camera else null
    }
}

private val ManualCameraSaver = Saver<NearbyCameraSelection, List<Any>>(
    save = { state ->
        state.manualCamera?.let { listOf(state.lastRequest, listOf(it.bearing, it.center.longitude, it.center.latitude, it.pitch, it.zoom)) }
    },
    restore = { values ->
        val camera = values[1] as List<*>
        NearbyCameraSelection(
            CameraPosition(bearing = camera[0] as Double, center = Position(camera[1] as Double, camera[2] as Double),
                pitch = camera[3] as Double, zoom = camera[4] as Double),
            values[0] as Long
        )
    }
)

@Composable
internal fun rememberNearbyCameraSelection(protectPersonalCamera: Boolean): NearbyCameraSelection =
    if (protectPersonalCamera) rememberSaveable(saver = ManualCameraSaver) { NearbyCameraSelection(null) }
    else remember { NearbyCameraSelection(null) }

@Composable
internal fun StationMapSaveScope(
    protectPersonalCamera: Boolean,
    content: @Composable (NearbyCameraSelection) -> Unit
) {
    val selection = rememberNearbyCameraSelection(protectPersonalCamera)
    // MapLibre 0.21 saves nine values instead of five. Keep the app's own manual
    // camera saver above this key; recenter from the current scope for legacy map state.
    if (protectPersonalCamera) {
        CompositionLocalProvider(LocalSaveableStateRegistry provides null) { content(selection) }
    } else key("maplibre-camera-v2") { content(selection) }
}

@Composable
internal fun RecordManualCamera(mapState: MapState, selection: NearbyCameraSelection, enabled: Boolean) {
    if (enabled) LaunchedEffect(mapState, selection) {
        snapshotFlow {
            mapState.cameraPosition.takeIf {
                !mapState.isCameraMoving && mapState.cameraMoveReason == CameraMoveReason.Gesture
            }
        }.collect { camera -> camera?.let(selection::recordGesture) }
    }
}
