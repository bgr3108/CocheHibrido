package com.bgr3108.kilonom.ui.screens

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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.bgr3108.kilonom.R
import com.bgr3108.kilonom.chargers.ChargerListItem
import com.bgr3108.kilonom.chargers.chargersForMap
import com.bgr3108.kilonom.chargers.formatPower
import com.bgr3108.kilonom.stations.StationCoordinates
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationMapBounds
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
import org.maplibre.compose.expressions.dsl.format
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.not
import org.maplibre.compose.expressions.dsl.span
import org.maplibre.compose.expressions.dsl.textOffset
import org.maplibre.compose.expressions.value.IconTextFit
import org.maplibre.compose.expressions.value.SymbolAnchor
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
import org.maplibre.compose.util.DpPadding
import org.maplibre.compose.util.ImageStretch
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import kotlin.time.Duration.Companion.milliseconds

@UiComposable
@Composable
fun ChargerMap(
    chargers: List<ChargerListItem>,
    currentLocation: StationCoordinates?,
    initialBounds: StationMapBounds?,
    waitForInitialCamera: Boolean,
    onViewportChanged: (StationMapBounds) -> Unit,
    onChargerSelected: (ChargerListItem) -> Unit,
    modifier: Modifier = Modifier,
    locationRequestId: Long = 0,
    locationFix: StationLocationFix? = null,
    protectPersonalCamera: Boolean = locationFix != null,
    onConfirmMapArea: ((StationMapBounds) -> Boolean)? = null
) {
    val mapPreparation by produceState<ChargerMapPreparation>(
        initialValue = ChargerMapPreparation.Loading,
        key1 = chargers
    ) {
        value = withContext(Dispatchers.Default) { prepareChargerMap(chargers) }
    }
    when (val preparation = mapPreparation) {
        ChargerMapPreparation.Loading -> Box(modifier, contentAlignment = Alignment.Center) {
            Text("Preparando el mapa de cargadores…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ChargerMapPreparation.Failed -> Box(modifier, contentAlignment = Alignment.Center) {
            Text("No se ha podido cargar el mapa de cargadores.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is ChargerMapPreparation.Ready -> StationMapSaveScope(protectPersonalCamera) { cameraSelection -> ChargerMapContent(
                preparation = preparation,
                currentLocation = currentLocation,
                initialBounds = initialBounds,
                waitForInitialCamera = waitForInitialCamera,
                onViewportChanged = onViewportChanged,
                onChargerSelected = onChargerSelected,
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
private fun ChargerMapContent(
    preparation: ChargerMapPreparation.Ready,
    currentLocation: StationCoordinates?,
    initialBounds: StationMapBounds?,
    waitForInitialCamera: Boolean,
    onViewportChanged: (StationMapBounds) -> Unit,
    onChargerSelected: (ChargerListItem) -> Unit,
    modifier: Modifier,
    locationRequestId: Long,
    locationFix: StationLocationFix?,
    protectPersonalCamera: Boolean,
    onConfirmMapArea: ((StationMapBounds) -> Boolean)?,
    cameraSelection: NearbyCameraSelection
) {
    val chargersById by rememberUpdatedState(preparation.chargersById)
    val updateViewport by rememberUpdatedState(onViewportChanged)
    val selectCharger by rememberUpdatedState(onChargerSelected)
    val scope = rememberCoroutineScope()
    var activeMapState by remember { mutableStateOf<org.maplibre.compose.map.MapState?>(null) }
    val locationGeoJson = remember(currentLocation) { currentLocation.toChargerLocationGeoJson() }
    val capsule = painterResource(R.drawable.station_price_capsule)
    val labelColor = MaterialTheme.colorScheme.onSurface
    val operatorColor = MaterialTheme.colorScheme.onSurfaceVariant
    val capsuleColor = Color(0xFF26A69A).copy(alpha = 0.18f)
        .compositeOver(MaterialTheme.colorScheme.surface)
    val mapState = rememberMapState(
        baseStyle = BaseStyle.Uri(OPEN_FREE_MAP_STYLE_URL),
        initialCameraPosition = cameraSelection.manualCamera ?: chargerInitialCamera
    ) {
        val chargerSource = rememberGeoJsonSource(GeoJsonData.JsonString(preparation.geoJson)) {
            cluster = true
            clusterRadius = 54
            clusterMaxZoom = 14
        }
        val locationSource = rememberGeoJsonSource(data = GeoJsonData.JsonString(locationGeoJson))
        val isCluster = Feature.has("cluster")
        CircleLayer("charger-clusters", chargerSource, filter = isCluster, color = const(Color(0xFF00695C)), radius = const(16.dp), strokeColor = const(Color.White), strokeWidth = const(2.dp), hitPadding = 12.dp)
        SymbolLayer(
            id = "charger-cluster-counts", source = chargerSource, filter = isCluster,
            textField = Feature["point_count"].convertToString(), textFont = const(listOf("Noto Sans Regular")),
            textSize = const(12.sp), textColor = const(Color.White), textAllowOverlap = const(true), textIgnorePlacement = const(true)
        )
        CircleLayer("charger-points", chargerSource, filter = !isCluster, color = const(Color(0xFF26A69A)), radius = const(8.dp), strokeColor = const(Color.White), strokeWidth = const(2.dp), hitPadding = 12.dp)
        SymbolLayer(
            id = CHARGER_LABEL_LAYER,
            source = chargerSource,
            filter = Feature.has(CHARGER_LABEL_OPERATOR),
            minZoom = 14f,
            iconImage = image(capsule, stretch = chargerCapsuleStretch, colorFilter = ColorFilter.tint(capsuleColor)),
            iconTextFit = const(IconTextFit.Both),
            iconAllowOverlap = const(false),
            textField = format(
                span(Feature[CHARGER_LABEL_OPERATOR].convertToString(), textColor = const(operatorColor), textSize = const(0.78f.em)),
                span(Feature[CHARGER_LABEL_POWER].convertToString())
            ),
            textFont = const(listOf("Noto Sans Regular")),
            textSize = const(13.sp),
            textColor = const(labelColor),
            textAnchor = const(SymbolAnchor.Bottom),
            textOffset = textOffset(0.dp, (-14).dp),
            textPadding = const(4.dp),
            textAllowOverlap = const(false)
        )
        UserLocationLayers(locationSource)
    }
    LaunchedEffect(mapState) { activeMapState = mapState }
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
            val features = map.queryRenderedFeatures(event.screenOffset, chargerInteractiveLayerIds)
            val cluster = features.firstOrNull { isClusterFeature(it.properties) }
            if (cluster != null) {
                val target = (cluster.geometry as? Point)?.coordinates ?: return@launch
                map.animateCamera(
                    org.maplibre.compose.camera.CameraPosition(center = target, zoom = clusterTargetZoom(map.cameraPosition.zoom)).toCameraUpdate(),
                    animation = CameraAnimation.Ease { duration = 350.milliseconds }
                )
            } else {
                features.firstNotNullOfOrNull { chargerIdFromFeature(it.properties, it.id) }
                    ?.let(chargersById::get)?.let(selectCharger)
            }
        }
    }
    val interactions = remember {
        MapInteractions { callbacks { click { onEvent { event -> onMapClick.value(event); ClickResult.Consume } } } }
    }
    val loadState = when (val style = mapState.style.loadState) {
        is StyleLoadState.Failed -> stationMapLoadStateForFailure(style.reason)
        StyleLoadState.Ready -> StationMapLoadState.READY
        else -> StationMapLoadState.LOADING
    }
    Box(modifier) {
        MaplibreMap(
            state = mapState, interactions = interactions, modifier = Modifier.fillMaxSize(),
            viewportInsets = PaddingValues(),
            overlay = mapOverlay@{
                Row(
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 4.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MaplibreLogo()
                    ExpandingAttributionButton(
                        contentAlignment = Alignment.BottomStart,
                        expandedContent = { attributions, textStyle ->
                            AttributionLinks(attributions = attributions, textStyle = textStyle.copy(fontSize = 11.sp))
                        }
                    )
                }
            }
        )
        if (loadState == StationMapLoadState.READY && onConfirmMapArea != null) {
            MapAreaPrompt(mapState, waitingForInitialCamera, onConfirmMapArea,
                Modifier.align(Alignment.TopCenter).padding(12.dp))
        }
        stationMapStatusMessage(loadState)?.let { Text(it, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.align(Alignment.Center).padding(16.dp)) }
    }
}

internal sealed interface ChargerMapPreparation {
    data object Loading : ChargerMapPreparation
    data object Failed : ChargerMapPreparation
    data class Ready(
        val geoJson: String,
        val chargersById: Map<String, ChargerListItem>
    ) : ChargerMapPreparation
}

/** Builds minimal installation-only map data away from Compose's main-thread recomposition. */
internal fun prepareChargerMap(
    chargers: List<ChargerListItem>,
    geoJsonBuilder: (List<ChargerListItem>) -> String = List<ChargerListItem>::toChargerGeoJson
): ChargerMapPreparation = try {
    ChargerMapPreparation.Ready(
        geoJson = geoJsonBuilder(chargers),
        chargersById = chargersForMap(chargers).associateBy(ChargerListItem::externalId)
    )
} catch (_: Exception) {
    ChargerMapPreparation.Failed
}

internal fun List<ChargerListItem>.toChargerGeoJson(): String = chargersForMap(this).joinToString(
    prefix = "{\"type\":\"FeatureCollection\",\"features\":[", postfix = "]}"
) { charger ->
    val source = StationBrandSource.RIPREE
    val operator = stationBrands.identifier(source, charger.operatorName) ?: source.genericIdentifier.orEmpty()
    val power = charger.maxPowerKw?.takeIf { it.isFinite() && it >= 0.0 }
        ?.let { "${it.formatPower()} kW" }.orEmpty()
    val prefix = if (power.isEmpty()) operator else "$operator · "
    val id = charger.externalId.toChargerJsonString()
    "{\"type\":\"Feature\",\"id\":$id,\"properties\":{\"charger_id\":$id," +
        "\"$CHARGER_LABEL_OPERATOR\":${prefix.toChargerJsonString()},\"$CHARGER_LABEL_POWER\":${power.toChargerJsonString()}}," +
        "\"geometry\":{\"type\":\"Point\",\"coordinates\":[${charger.longitude},${charger.latitude}]}}"
}

internal fun chargerIdFromFeature(properties: JsonObject?, featureId: JsonPrimitive?): String? =
    if (isClusterFeature(properties)) null else properties?.let { it["charger_id"] }?.jsonPrimitive?.contentOrNull ?: featureId?.contentOrNull

private fun StationCoordinates?.toChargerLocationGeoJson(): String = if (this?.isValid() == true) {
    "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Point\",\"coordinates\":[$longitude,$latitude]}}]}"
} else "{\"type\":\"FeatureCollection\",\"features\":[]}"

private fun String.toChargerJsonString(): String = buildString {
    append('"')
    this@toChargerJsonString.forEach { character ->
        when (character) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            else -> append(character)
        }
    }
    append('"')
}
private val chargerInitialCamera = org.maplibre.compose.camera.CameraPosition(center = Position(longitude = -3.7, latitude = 40.2), zoom = 4.4)
private const val CHARGER_LABEL_LAYER = "charger-labels"
private const val CHARGER_LABEL_OPERATOR = "charger_label_operator"
private const val CHARGER_LABEL_POWER = "charger_label_power"
private val chargerCapsuleStretch = ImageStretch.capInsets(
    stretch = DpPadding(8.dp, 8.dp, 8.dp, 8.dp),
    content = DpPadding(7.dp, 4.dp, 7.dp, 4.dp)
)
private val chargerInteractiveLayerIds = setOf("charger-clusters", "charger-points", CHARGER_LABEL_LAYER)
