package com.bgr3108.kilonom.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.UiComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bgr3108.kilonom.stations.StationCoordinates
import com.bgr3108.kilonom.stations.StationLocationAccess
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationListItem
import com.bgr3108.kilonom.stations.StationMapBounds
import com.bgr3108.kilonom.stations.stationsForMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.expressions.dsl.Feature
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.convertToString
import org.maplibre.compose.expressions.dsl.not
import org.maplibre.compose.expressions.dsl.textOffset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.em
import androidx.compose.ui.res.painterResource
import com.bgr3108.kilonom.R
import org.maplibre.compose.expressions.dsl.format
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.span
import org.maplibre.compose.expressions.value.IconTextFit
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.util.DpPadding
import org.maplibre.compose.util.ImageStretch
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.interaction.ClickEvent
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.AttributionLinks
import org.maplibre.compose.overlay.ExpandingAttributionButton
import org.maplibre.compose.overlay.MaplibreLogo
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.VisibleBounds
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import kotlin.time.Duration.Companion.milliseconds

internal const val OPEN_FREE_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

internal enum class StationMapLoadState {
    LOADING,
    READY,
    NETWORK_ERROR,
    ERROR
}

internal fun stationMapLoadStateForFailure(error: String?): StationMapLoadState {
    val value = error.orEmpty().lowercase()
    return if (listOf("network", "internet", "connection", "timeout", "http", "ssl", "tile").any(value::contains)) {
        StationMapLoadState.NETWORK_ERROR
    } else {
        StationMapLoadState.ERROR
    }
}

internal fun stationMapStatusMessage(state: StationMapLoadState): String? = when (state) {
    StationMapLoadState.LOADING,
    StationMapLoadState.READY -> null
    StationMapLoadState.NETWORK_ERROR -> "El mapa necesita conexión para cargar nuevas zonas."
    StationMapLoadState.ERROR -> "No se ha podido cargar el mapa."
}

@UiComposable
@Composable
fun StationMap(
    stations: List<StationListItem>,
    currentLocation: StationCoordinates?,
    initialBounds: StationMapBounds?,
    waitForInitialCamera: Boolean,
    onViewportChanged: (StationMapBounds) -> Unit,
    onStationSelected: (StationListItem) -> Unit,
    modifier: Modifier = Modifier,
    locationRequestId: Long = 0,
    locationFix: StationLocationFix? = null,
    protectPersonalCamera: Boolean = locationFix != null,
    onConfirmMapArea: ((StationMapBounds) -> Boolean)? = null
) {
    val preparation by produceState<StationMapPreparation>(
        initialValue = StationMapPreparation.Loading,
        key1 = stations
    ) {
        value = withContext(Dispatchers.Default) { prepareStationMap(stations) }
    }
    when (val currentPreparation = preparation) {
        // Preparation is normally imperceptible; keep the map's existing visual treatment once ready.
        StationMapPreparation.Loading -> Box(modifier)
        StationMapPreparation.Failed -> Box(modifier, contentAlignment = Alignment.Center) {
            Text("No se ha podido cargar el mapa.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is StationMapPreparation.Ready -> StationMapSaveScope(protectPersonalCamera) { cameraSelection -> StationMapContent(
            preparation = currentPreparation,
            currentLocation = currentLocation,
            initialBounds = initialBounds,
            waitForInitialCamera = waitForInitialCamera,
            onViewportChanged = onViewportChanged,
            onStationSelected = onStationSelected,
            modifier = modifier,
            locationRequestId = locationRequestId,
            locationFix = locationFix,
            protectPersonalCamera = protectPersonalCamera,
            onConfirmMapArea = onConfirmMapArea,
            cameraSelection = cameraSelection
        ) }
    }
}

@UiComposable
@Composable
private fun StationMapContent(
    preparation: StationMapPreparation.Ready,
    currentLocation: StationCoordinates?,
    initialBounds: StationMapBounds?,
    waitForInitialCamera: Boolean,
    onViewportChanged: (StationMapBounds) -> Unit,
    onStationSelected: (StationListItem) -> Unit,
    modifier: Modifier,
    locationRequestId: Long,
    locationFix: StationLocationFix?,
    protectPersonalCamera: Boolean,
    onConfirmMapArea: ((StationMapBounds) -> Boolean)?,
    cameraSelection: NearbyCameraSelection
) {
    val stationsById by rememberUpdatedState(preparation.stationsById)
    val updateViewport by rememberUpdatedState(onViewportChanged)
    val selectStation by rememberUpdatedState(onStationSelected)
    val scope = rememberCoroutineScope()
    var activeMapState by remember { mutableStateOf<org.maplibre.compose.map.MapState?>(null) }
    val locationGeoJson = currentLocation.toLocationGeoJson()
    val labelColor = MaterialTheme.colorScheme.onSurface
    val labelSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val labelBackground = MaterialTheme.colorScheme.surface
    val capsule = painterResource(R.drawable.station_price_capsule)
    val mapState = rememberMapState(
        baseStyle = BaseStyle.Uri(OPEN_FREE_MAP_STYLE_URL),
        initialCameraPosition = cameraSelection.manualCamera ?: StationMapDefaults.initialCamera
    ) {
        val stationSource = rememberGeoJsonSource(GeoJsonData.JsonString(preparation.geoJson)) {
            cluster = true
            clusterRadius = 54
            clusterMaxZoom = 14
        }
        val userLocationSource = rememberGeoJsonSource(
            data = GeoJsonData.JsonString(locationGeoJson)
        )
        val isCluster = Feature.has("cluster")

        CircleLayer(
            id = "station-clusters",
            source = stationSource,
            filter = isCluster,
            color = const(Color(0xFF1565C0)),
            radius = const(16.dp),
            strokeColor = const(Color.White),
            strokeWidth = const(2.dp),
            hitPadding = 12.dp
        )
        SymbolLayer(
            id = "station-cluster-counts",
            source = stationSource,
            filter = isCluster,
            textField = Feature[CLUSTER_POINT_COUNT_PROPERTY].convertToString(),
            // OpenFreeMap's Liberty style ships Noto Sans. MapLibre's generic default
            // font stack is not hosted by OpenFreeMap, so use the style's actual font.
            textFont = const(listOf("Noto Sans Regular")),
            textSize = const(12.sp),
            textColor = const(Color.White),
            textAllowOverlap = const(true),
            textIgnorePlacement = const(true)
        )
        CircleLayer(
            id = "station-points",
            source = stationSource,
            filter = !isCluster,
            color = const(Color(0xFF42A5F5)),
            radius = const(7.dp),
            strokeColor = const(Color.White),
            strokeWidth = const(2.dp),
            hitPadding = 12.dp
        )
        SymbolLayer(
            id = STATION_LABELS_LAYER_ID,
            source = stationSource,
            filter = Feature.has(STATION_LABEL_PROPERTY),
            minZoom = 14f,
            iconImage = image(capsule, stretch = STATION_CAPSULE_STRETCH, colorFilter = ColorFilter.tint(labelBackground)),
            iconTextFit = const(IconTextFit.Both),
            iconAllowOverlap = const(false),
            textField = format(
                span(Feature[STATION_LABEL_PROPERTY].convertToString(), textColor = const(labelSecondary), textSize = const(0.78f.em)),
                span(Feature[STATION_PRICE_PROPERTY].convertToString())
            ),
            textFont = const(listOf("Noto Sans Regular")),
            textSize = const(13.sp),
            textColor = const(labelColor),
            textAnchor = const(SymbolAnchor.Bottom),
            textOffset = textOffset(0.dp, (-13).dp),
            textPadding = const(4.dp),
            textAllowOverlap = const(false)
        )
        UserLocationLayers(userLocationSource)
    }
    LaunchedEffect(mapState) {
        activeMapState = mapState
    }
    val waitingForInitialCamera by rememberStationMapCamera(
        mapState, initialBounds, waitForInitialCamera, currentLocation, locationRequestId, locationFix, cameraSelection
    )
    RecordManualCamera(mapState, cameraSelection, protectPersonalCamera)
    LaunchedEffect(mapState) {
        snapshotFlow {
            if (waitingForInitialCamera || mapState.isCameraMoving) null
            else mapState.viewport?.visibleBounds?.toStationMapBounds()
        }.filterNotNull()
            .distinctUntilChanged()
            .collect { bounds -> updateViewport(bounds) }
    }
    val onMapClick = rememberUpdatedState<(ClickEvent) -> Unit> { event ->
        scope.launch {
            val map = activeMapState ?: return@launch
            val features = map.queryRenderedFeatures(
                event.screenOffset,
                STATION_INTERACTIVE_LAYER_IDS
            )
            val cluster = features.firstOrNull { feature ->
                isClusterFeature(feature.properties) && clusterPointCountLabel(feature.properties) != null
            }
            if (cluster != null) {
                val target = (cluster.geometry as? Point)?.coordinates ?: return@launch
                map.animateCamera(
                    org.maplibre.compose.camera.CameraPosition(
                        center = target,
                        // MapLibre Compose provides the rendered cluster feature and its
                        // coordinates here. A bounded increment reliably reveals the next
                        // clustering level without coupling the screen to a source handle.
                        zoom = clusterTargetZoom(map.cameraPosition.zoom)
                    ).toCameraUpdate(),
                    animation = CameraAnimation.Ease { duration = CLUSTER_ZOOM_ANIMATION_DURATION }
                )
            } else {
                features.firstNotNullOfOrNull { feature ->
                    stationIdFromFeatureProperties(feature.properties, feature.id)
                }?.let(stationsById::get)?.let(selectStation)
            }
        }
    }
    val mapInteractions = remember {
        MapInteractions {
            callbacks {
                click {
                    onEvent { event ->
                        onMapClick.value(event)
                        ClickResult.Consume
                    }
                }
            }
        }
    }
    val loadState = when (val styleState = mapState.style.loadState) {
        is StyleLoadState.Failed -> stationMapLoadStateForFailure(styleState.reason)
        StyleLoadState.Ready -> StationMapLoadState.READY
        else -> StationMapLoadState.LOADING
    }

    Box(modifier = modifier) {
        MaplibreMap(
            state = mapState,
            interactions = mapInteractions,
            modifier = Modifier.fillMaxSize(),
            // The Scaffold already keeps this map above the banner and system bars. Avoid
            // applying safeDrawing again inside MapLibre's overlay coordinate space.
            viewportInsets = PaddingValues(),
            // Replacing the default overlay keeps the required logo and source
            // attribution inside the map, clear of the location action at the other edge.
            overlay = mapOverlay@{
                Row(
                    modifier = Modifier
                        .align(STATION_MAP_ATTRIBUTION_ALIGNMENT)
                        .padding(STATION_MAP_OVERLAY_EDGE_PADDING),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MaplibreLogo()
                    ExpandingAttributionButton(
                        contentAlignment = STATION_MAP_ATTRIBUTION_ALIGNMENT,
                        expandedContent = { attributions, textStyle ->
                            AttributionLinks(
                                attributions = attributions,
                                textStyle = textStyle.copy(fontSize = 11.sp)
                            )
                        }
                    )
                }
            }
        )
        if (loadState == StationMapLoadState.READY && onConfirmMapArea != null) {
            MapAreaPrompt(mapState, waitingForInitialCamera, onConfirmMapArea,
                Modifier.align(Alignment.TopCenter).padding(12.dp))
        }
        stationMapStatusMessage(loadState)?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), MaterialTheme.shapes.medium)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            )
        }
    }
}

internal sealed interface StationMapPreparation {
    data object Loading : StationMapPreparation
    data object Failed : StationMapPreparation
    data class Ready(
        val geoJson: String,
        val stationsById: Map<String, StationListItem>
    ) : StationMapPreparation
}

/** Builds minimal station-only map data away from Compose's main-thread recomposition. */
internal fun prepareStationMap(
    stations: List<StationListItem>,
    geoJsonBuilder: (List<StationListItem>) -> String = ::stationGeoJsonForMapStations
): StationMapPreparation = try {
    val mapStations = stationsForMap(stations)
    StationMapPreparation.Ready(
        geoJson = geoJsonBuilder(mapStations),
        stationsById = mapStations.associateBy(StationListItem::externalId)
    )
} catch (_: Exception) {
    StationMapPreparation.Failed
}

/** Serialises valid points and their compact, local display labels for the map source. */
internal fun List<StationListItem>.toStationGeoJson(): String = stationGeoJsonForMapStations(stationsForMap(this))

private fun stationGeoJsonForMapStations(stations: List<StationListItem>): String = stations
    .joinToString(prefix = "{\"type\":\"FeatureCollection\",\"features\":[", postfix = "]}") { station ->
        val latitude = checkNotNull(station.latitude)
        val longitude = checkNotNull(station.longitude)
        val label = station.mapLabel()
        "{\"type\":\"Feature\",\"id\":${station.externalId.jsonString()}," +
            "\"properties\":{\"$STATION_ID_PROPERTY\":${station.externalId.jsonString()}$label}," +
            "\"geometry\":{\"type\":\"Point\",\"coordinates\":[$longitude,$latitude]}}"
    }

private fun StationListItem.mapLabel(): String {
    val identifier = stationBrands.identifier(StationBrandSource.MITECO, name)
    val priceLabel = price.takeIf { hasSelectedFuel && it.isFinite() && it > 0.0 }
        ?.toStationPriceDisplay()
    if (identifier == null && priceLabel == null) return ""
    val prefix = if (identifier != null && priceLabel != null) "$identifier · " else identifier.orEmpty()
    return ",\"$STATION_LABEL_PROPERTY\":${prefix.jsonString()}," +
        "\"$STATION_PRICE_PROPERTY\":${priceLabel.orEmpty().jsonString()}"
}

/** Resolves a stable MITECO identifier from a rendered map feature, never from its list index. */
internal fun stationIdFromFeatureProperties(properties: JsonObject?, featureId: JsonPrimitive?): String? =
    if (isClusterFeature(properties)) null
    else properties?.let { it[STATION_ID_PROPERTY] }?.jsonPrimitive?.contentOrNull ?: featureId?.contentOrNull

/** Cluster features expand the map; they deliberately never resolve to a station sheet. */
internal fun isClusterFeature(properties: JsonObject?): Boolean =
    properties?.let { it[CLUSTER_PROPERTY] }?.jsonPrimitive?.contentOrNull == "true"

/** The renderer supplies point_count for clustered GeoJSON features. */
internal fun clusterPointCountLabel(properties: JsonObject?): String? =
    properties?.let { it[CLUSTER_POINT_COUNT_PROPERTY] }?.jsonPrimitive?.contentOrNull
        ?.toIntOrNull()
        ?.takeIf { it > 0 }
        ?.toString()

/** Expands a cluster by one bounded level while preserving the exact tapped position. */
internal fun clusterTargetZoom(currentZoom: Double): Double =
    (currentZoom + CLUSTER_ZOOM_INCREMENT).coerceAtMost(MAX_CLUSTER_ZOOM)

/** The map recentres only after a one-shot location result is available. */
internal fun userLocationCamera(location: StationCoordinates): org.maplibre.compose.camera.CameraPosition =
    userLocationCamera(location, null)

internal fun userLocationCamera(location: StationCoordinates, fix: StationLocationFix?) =
    org.maplibre.compose.camera.CameraPosition(
        center = Position(longitude = location.longitude, latitude = location.latitude),
        zoom = locationCameraZoom(location, fix)
    )

/** Converts MapLibre's continuous longitudes into Room-safe geographic bounds. */
internal fun VisibleBounds.toStationMapBounds(): StationMapBounds? {
    if (!south.isFinite() || !north.isFinite() || !west.isFinite() || !east.isFinite()) return null
    val bounds = toBoundingBox()
    return StationMapBounds(
        south = bounds.southwest.latitude,
        west = bounds.southwest.longitude,
        north = bounds.northeast.latitude,
        east = bounds.northeast.longitude
    ).takeIf(StationMapBounds::isValid)
}

/** Fits an already-filtered manual zone without first materialising every point of that zone. */
internal fun StationMapBounds.toMapCameraPosition(): org.maplibre.compose.camera.CameraPosition {
    val longitudeSpan = if (crossesAntimeridian) 360.0 - west + east else east - west
    val centerLongitude = if (crossesAntimeridian) {
        ((west + longitudeSpan / 2.0 + 180.0) % 360.0) - 180.0
    } else (west + east) / 2.0
    val span = maxOf(north - south, longitudeSpan)
    val zoom = when {
        span <= 0.02 -> 13.0
        span <= 0.08 -> 11.0
        span <= 0.30 -> 9.0
        span <= 1.2 -> 7.0
        else -> 5.5
    }
    return org.maplibre.compose.camera.CameraPosition(
        center = Position(longitude = centerLongitude, latitude = (south + north) / 2.0),
        zoom = zoom
    )
}

private fun StationCoordinates?.toLocationGeoJson(): String = when {
    this?.isValid() == true ->
        "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{}," +
            "\"geometry\":{\"type\":\"Point\",\"coordinates\":[$longitude,$latitude]}}]}"
    else -> EMPTY_FEATURE_COLLECTION
}

private fun String.jsonString(): String = buildString(length + 2) {
    append('"')
    for (character in this@jsonString) {
        when (character) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(character)
        }
    }
    append('"')
}

private object StationMapDefaults {
    val initialCamera = org.maplibre.compose.camera.CameraPosition(
        center = Position(longitude = -3.7, latitude = 40.2),
        zoom = 4.4
    )
}

private const val STATION_ID_PROPERTY = "station_id"
private const val CLUSTER_PROPERTY = "cluster"
private const val CLUSTER_POINT_COUNT_PROPERTY = "point_count"
private const val EMPTY_FEATURE_COLLECTION = "{\"type\":\"FeatureCollection\",\"features\":[]}"
private const val STATION_CLUSTERS_LAYER_ID = "station-clusters"
private const val STATION_POINTS_LAYER_ID = "station-points"
private const val STATION_LABELS_LAYER_ID = "station-labels"
private const val STATION_LABEL_PROPERTY = "station_label"
private const val STATION_PRICE_PROPERTY = "station_price"
private val STATION_CAPSULE_STRETCH = ImageStretch.capInsets(
    stretch = DpPadding(8.dp, 8.dp, 8.dp, 8.dp),
    content = DpPadding(7.dp, 4.dp, 7.dp, 4.dp)
)
private val STATION_INTERACTIVE_LAYER_IDS =
    setOf(STATION_CLUSTERS_LAYER_ID, STATION_POINTS_LAYER_ID, STATION_LABELS_LAYER_ID)
private const val CLUSTER_ZOOM_INCREMENT = 2.0
private const val MAX_CLUSTER_ZOOM = 18.0
private val CLUSTER_ZOOM_ANIMATION_DURATION = 350.milliseconds
private const val USER_LOCATION_ZOOM = 13.0

/** Fit roughly four accuracy radii across a 320 dp reference viewport in Web Mercator. */
internal fun locationCameraZoom(location: StationCoordinates, fix: StationLocationFix?): Double {
    if (fix == null) return USER_LOCATION_ZOOM
    val accuracy = fix.accuracyMeters?.toDouble()
    // Unknown coarse accuracy must not use the precise street-level default.
    val radius = if (fix.access == StationLocationAccess.APPROXIMATE) maxOf(accuracy ?: 2_000.0, 500.0)
        else accuracy ?: 500.0
    val circumferenceAtLatitude = 40_075_016.7 * kotlin.math.cos(Math.toRadians(location.latitude.coerceIn(-85.0, 85.0)))
    return kotlin.math.log2(circumferenceAtLatitude * (320.0 / 512.0) / (radius * 4.0))
        .coerceIn(4.4, USER_LOCATION_ZOOM)
}

/** Official MapLibre controls stay within the map, clear of the location action at bottom end. */
internal val STATION_MAP_ATTRIBUTION_ALIGNMENT = Alignment.BottomStart
internal val STATION_MAP_OVERLAY_EDGE_PADDING = 6.dp
