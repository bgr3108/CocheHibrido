package com.bgr3108.kilonom.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.bgr3108.kilonom.R
import com.bgr3108.kilonom.stations.StationFilter
import com.bgr3108.kilonom.stations.StationFuelPrice
import com.bgr3108.kilonom.stations.StationFuelOrigin
import com.bgr3108.kilonom.stations.StationFuelType
import com.bgr3108.kilonom.stations.VehicleStationFuelStatus
import com.bgr3108.kilonom.stations.StationListItem
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationSortOrder
import com.bgr3108.kilonom.stations.StationSearchScope
import com.bgr3108.kilonom.stations.StationsViewMode
import com.bgr3108.kilonom.stations.canSortStationsByDistance
import com.bgr3108.kilonom.stations.createStationNavigationIntent
import com.bgr3108.kilonom.stations.isDefault
import com.bgr3108.kilonom.stations.summary
import com.bgr3108.kilonom.chargers.StationsContentType
import com.bgr3108.kilonom.util.ExternalLinks
import com.bgr3108.kilonom.util.openExternalUrl
import com.bgr3108.kilonom.viewmodel.StationsViewModel
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@Composable
fun StationsScreen(innerPadding: PaddingValues, viewModel: StationsViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    StationsLocationLifetime(viewModel, state.locationReading)
    LifecycleResumeEffect(viewModel) {
        viewModel.onStationsOpened()
        onPauseOrDispose { viewModel.onStationsClosed() }
    }
    when (state.contentType) {
        StationsContentType.FUEL -> FuelStationsContent(innerPadding, viewModel)
        StationsContentType.CHARGERS -> ChargersContent(innerPadding, viewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FuelStationsContent(innerPadding: PaddingValues, viewModel: StationsViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val mapSavedState = rememberStationMapStateHolder(state.searchScope)
    val provinces by viewModel.provinces.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val persistenceError by viewModel.persistenceError.collectAsStateWithLifecycle()
    val fuelPricesRetry by viewModel.fuelPricesRetry.collectAsStateWithLifecycle()
    LaunchedEffect(persistenceError) {
        persistenceError?.let { message ->
            if (snackbarHostState.showSnackbar(message, actionLabel = "Reintentar") == SnackbarResult.ActionPerformed) {
                viewModel.retryPersistenceOperation()
            } else viewModel.clearPersistenceError()
        }
    }
    var showFilters by remember { mutableStateOf(false) }
    var selectedStation by remember { mutableStateOf<StationListItem?>(null) }
    var selectedStationFuelPrices by remember { mutableStateOf<List<StationFuelPrice>>(emptyList()) }
    val location = rememberStationsLocationActions(
        viewModel, StationsContentType.FUEL, state.viewMode, state.locationPermissionRequested
    )

    val distanceStations by viewModel.stations.collectAsStateWithLifecycle()
    val mapStations by viewModel.mapStations.collectAsStateWithLifecycle()
    val mapInitialBounds by viewModel.stationMapInitialBounds.collectAsStateWithLifecycle()

    LaunchedEffect(state.viewMode, distanceStations, mapStations) {
        val visibleStations = if (state.viewMode == StationsViewMode.MAP) mapStations else distanceStations
        selectedStation = selectedStationAfterFiltering(selectedStation, visibleStations)
    }
    LaunchedEffect(selectedStation?.externalId, fuelPricesRetry) {
        selectedStationFuelPrices = emptyList()
        selectedStation?.externalId?.let { stationId ->
            viewModel.getVisibleFuelPrices(stationId)?.let { selectedStationFuelPrices = it }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp, vertical = 12.dp)
            .then(if (state.searchScope is StationSearchScope.None) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StationsContentSelector(
            selected = state.contentType,
            onSelected = viewModel::selectContentType
        )
        StationsUpdateStatus(
            stale = state.isStale,
            refreshing = state.isRefreshing,
            error = state.refreshError,
            downloadedAtMillis = state.metadata?.downloadedAtMillis,
            succeeded = state.refreshSucceeded,
            mapMode = state.viewMode == StationsViewMode.MAP,
            onRefresh = viewModel::refreshActiveContent
        )
        val showPrecise = !showFilters && !state.showLocationIntro && selectedStation == null
        if (state.hasCache) {
            // Host the secure surface outside MapLibre and outside any sheet or dialog.
            if (showPrecise) key(state.viewMode) { StationsPreciseLocationButton(location.precise) }
            if (!showFilters) StationsLocationFeedback(location)
        }

        if (state.hasCache && state.searchScope !is StationSearchScope.None) {
            StationToolbar(
                viewMode = state.viewMode,
                hasActiveFilters = !state.filter.isDefault(),
                filterSummary = when (state.searchScope) {
                    is StationSearchScope.MapArea -> {
                        stringResource(R.string.stations_map_area, "${state.filter.fuelType.displayName} · ${StationSortOrder.PRICE.displayName}")
                    }
                    is StationSearchScope.Nearby -> "Cerca de mí · ${state.filter.fuelType.displayName}"
                    else -> state.filter.summary()
                },
                onViewModeSelected = viewModel::setViewMode,
                onFiltersClick = { showFilters = true }
            )
            if (state.searchScope is StationSearchScope.MapArea) {
                TextButton(onClick = { viewModel.clearMapArea(StationsContentType.FUEL) }) {
                    Text(stringResource(R.string.stations_leave_map_area))
                }
            }
            when (state.viewMode) {
                StationsViewMode.LIST -> {
                    if (state.searchScope is StationSearchScope.MapArea ||
                        state.filter.sortOrder == StationSortOrder.PRICE
                    ) {
                        val pagedStations = viewModel.stationPaging.collectAsLazyPagingItems()
                        val loading = pagedStations.loadState.refresh is LoadState.Loading
                        when (pagedStations.itemCount) {
                            0 -> if (loading) CircularProgressIndicator(
                                modifier = Modifier.padding(vertical = 24.dp).align(Alignment.CenterHorizontally)
                            ) else EmptyStationsMessage()
                            else -> PagedStationList(
                                stations = pagedStations,
                                onStationSelected = { selectedStation = it },
                                locationFix = state.locationReading?.fix,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        if (distanceStations.isEmpty()) EmptyStationsMessage() else StationList(
                            stations = distanceStations,
                            onStationSelected = { selectedStation = it },
                            locationFix = state.locationReading?.fix,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                StationsViewMode.MAP -> Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    mapSavedState.SaveableStateProvider(stationMapCameraScopeKey(state.searchScope)) {
                        StationMap(
                            stations = mapStations,
                            currentLocation = state.currentLocation.takeIf { state.searchScope is StationSearchScope.Nearby },
                            initialBounds = mapInitialBounds?.forScope(state.searchScope),
                            waitForInitialCamera = state.searchScope is StationSearchScope.ManualZone,
                            onViewportChanged = viewModel::updateStationMapViewport,
                            onStationSelected = { selectedStation = it },
                            modifier = Modifier.fillMaxSize(),
                            locationRequestId = state.locationReading?.requestId ?: 0L,
                            locationFix = state.locationReading?.fix.takeIf { state.searchScope is StationSearchScope.Nearby },
                            protectPersonalCamera = state.searchScope.protectNearbyCamera(state.locationReading != null),
                            onConfirmMapArea = { viewModel.confirmMapArea(StationsContentType.FUEL, it) }
                        )
                    }
                    FloatingActionButton(
                        onClick = { location.approximate(false) },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = STATION_MAP_LOCATION_ACTION_BOTTOM_PADDING)
                    ) {
                        if (location.locating) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Default.MyLocation, contentDescription = "Usar ubicación aproximada")
                        }
                    }
                }
            }
        } else if (state.hasCache) {
            SearchStartPanel(
                onRequestLocation = { location.approximate(true) },
                onChooseZone = { showFilters = true },
                locating = location.locating
            )
        } else if (shouldShowInitialFuelStationsLoading(state.hasCache, state.isRefreshing)) {
            InitialFuelStationsLoading()
        } else {
            Text(
                "Necesitas conexión para cargar las estaciones por primera vez.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp)
            )
        }
        SnackbarHost(hostState = snackbarHostState)
    }

    if (showFilters) {
        val origin by viewModel.stationFuelOrigin.collectAsStateWithLifecycle()
        val vehicleFuel by viewModel.vehicleFuelStatus.collectAsStateWithLifecycle(
            initialValue = VehicleStationFuelStatus.PENDING
        )
        StationFiltersSheet(
            filter = state.filter,
            provinces = provinces,
            viewModel = viewModel,
            canSortByDistance = canSortStationsByDistance(state.currentLocation),
            fuelOrigin = origin,
            vehicleFuel = vehicleFuel,
            onUseVehicleFuel = { viewModel.useVehicleFuel(); showFilters = false },
            onApply = { filter, fuelSelected ->
                viewModel.applyFilter(filter, fuelSelected)
                showFilters = false
            },
            onReset = {
                viewModel.resetFilters()
                showFilters = false
            },
            onRequestLocation = { showFilters = false; location.approximate(true) },
            onUseNearby = viewModel::useNearbyStations,
            onClearCache = viewModel::clearCache,
            onDismiss = { showFilters = false }
        )
    }

    if (state.showLocationIntro) {
        AlertDialog(
            onDismissRequest = viewModel::dismissLocationIntro,
            title = { Text("Encuentra estaciones cerca de ti") },
            text = { Text(stringResource(R.string.stations_location_intro_body)) },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissLocationIntro(); location.approximate(true) }) { Text("Continuar") }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissLocationIntro) { Text("Ahora no") } }
        )
    }

    selectedStation?.let { station ->
        ModalBottomSheet(onDismissRequest = { selectedStation = null }) {
            StationDetailsSheet(
                station = station,
                fuelPrices = selectedStationFuelPrices,
                locationFix = state.locationReading?.fix,
                onNavigate = {
                    val intent = createStationNavigationIntent(station)
                    if (intent?.resolveActivity(context.packageManager) != null) {
                        context.startActivity(intent)
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar(stationNavigationUnavailableMessage())
                        }
                    }
                }
            )
        }
    }
}

@Composable
internal fun SearchStartPanel(
    onRequestLocation: () -> Unit,
    onChooseZone: () -> Unit,
    locating: Boolean = false
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Encuentra estaciones",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                stringResource(R.string.stations_location_choices_body),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onRequestLocation, enabled = !locating, modifier = Modifier.fillMaxWidth()) {
                Text(if (locating) "Buscando ubicación…" else "Usar ubicación aproximada")
            }
            OutlinedButton(onClick = onChooseZone, modifier = Modifier.fillMaxWidth()) { Text("Elegir zona") }
        }
    }
}

@Composable
internal fun StationsContentSelector(
    selected: StationsContentType,
    onSelected: (StationsContentType) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val fuelSelected = selected == StationsContentType.FUEL
        if (fuelSelected) Button(onClick = { onSelected(StationsContentType.FUEL) }, modifier = Modifier.weight(1f)) { Text("Gasolineras") }
        else OutlinedButton(onClick = { onSelected(StationsContentType.FUEL) }, modifier = Modifier.weight(1f)) { Text("Gasolineras") }
        val chargersSelected = selected == StationsContentType.CHARGERS
        if (chargersSelected) Button(onClick = { onSelected(StationsContentType.CHARGERS) }, modifier = Modifier.weight(1f)) { Text("Cargadores") }
        else OutlinedButton(onClick = { onSelected(StationsContentType.CHARGERS) }, modifier = Modifier.weight(1f)) { Text("Cargadores") }
    }
}

/** Selection belongs only to the current filtered result and remains ephemeral. */
internal fun selectedStationAfterFiltering(
    selectedStation: StationListItem?,
    visibleStations: List<StationListItem>
): StationListItem? = selectedStation?.let { selected ->
    visibleStations.firstOrNull { it.externalId == selected.externalId }
}

/** A first import is the only refresh state that replaces the normal station content. */
internal fun shouldShowInitialFuelStationsLoading(hasCache: Boolean, refreshing: Boolean): Boolean =
    !hasCache && refreshing

@Composable
private fun InitialFuelStationsLoading() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator()
            Text("Preparando estaciones", style = MaterialTheme.typography.titleMedium)
            Text(
                "La primera carga, o después de borrar la caché, puede tardar varios segundos. Las siguientes aperturas serán mucho más rápidas.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StationToolbar(
    viewMode: StationsViewMode,
    hasActiveFilters: Boolean,
    filterSummary: String,
    onViewModeSelected: (StationsViewMode) -> Unit,
    onFiltersClick: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ViewModeSelector(
            selected = viewMode,
            onSelected = onViewModeSelected,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onFiltersClick) {
            Icon(
                imageVector = Icons.Default.FilterList,
                contentDescription = "Filtros de estaciones",
                tint = if (hasActiveFilters) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
    Text(
        filterSummary,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ViewModeSelector(
    selected: StationsViewMode,
    onSelected: (StationsViewMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
        if (selected == StationsViewMode.LIST) {
            Button(onClick = { onSelected(StationsViewMode.LIST) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = null)
                Text("Lista", modifier = Modifier.padding(start = 6.dp))
            }
        } else {
            OutlinedButton(onClick = { onSelected(StationsViewMode.LIST) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = null)
                Text("Lista", modifier = Modifier.padding(start = 6.dp))
            }
        }
        if (selected == StationsViewMode.MAP) {
            Button(onClick = { onSelected(StationsViewMode.MAP) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Map, contentDescription = null)
                Text("Mapa", modifier = Modifier.padding(start = 6.dp))
            }
        } else {
            OutlinedButton(onClick = { onSelected(StationsViewMode.MAP) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Map, contentDescription = null)
                Text("Mapa", modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StationFiltersSheet(
    filter: StationFilter,
    provinces: List<String>,
    viewModel: StationsViewModel,
    canSortByDistance: Boolean,
    fuelOrigin: StationFuelOrigin,
    vehicleFuel: VehicleStationFuelStatus,
    onUseVehicleFuel: () -> Unit,
    onApply: (StationFilter, Boolean) -> Unit,
    onReset: () -> Unit,
    onRequestLocation: () -> Unit,
    onUseNearby: () -> Unit,
    onClearCache: () -> Unit,
    onDismiss: () -> Unit
) {
    var fuelDraft by remember { mutableStateOf<StationFuelType?>(null) }
    val selectedFuel = fuelDraft ?: filter.fuelType
    var selectedProvince by remember(filter.province) { mutableStateOf(filter.province) }
    var selectedMunicipality by remember(filter.municipality) { mutableStateOf(filter.municipality) }
    var selectedSort by remember(filter.sortOrder) { mutableStateOf(filter.sortOrder) }
    var zoneError by remember { mutableStateOf(false) }
    val municipalities by remember(selectedProvince) { viewModel.observeMunicipalities(selectedProvince) }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Filtros de estaciones", style = MaterialTheme.typography.titleLarge)
            FilterSelectionMenu(
                label = "Combustible",
                selectedLabel = selectedFuel.displayName,
                options = StationFuelType.entries.map { it.displayName to it.name },
                onSelected = { fuelDraft = StationFuelType.valueOf(it) }
            )
            Text(stringResource(when (if (fuelDraft != null) StationFuelOrigin.MANUAL else fuelOrigin) {
                StationFuelOrigin.AUTOMATIC -> R.string.stations_fuel_automatic
                StationFuelOrigin.MANUAL -> R.string.stations_fuel_manual
                StationFuelOrigin.LEGACY -> R.string.stations_fuel_legacy
            }), style = MaterialTheme.typography.bodySmall)
            when (vehicleFuel) {
                VehicleStationFuelStatus.GNC_UNAVAILABLE -> Text(stringResource(R.string.stations_fuel_gnc_unavailable))
                VehicleStationFuelStatus.NO_SUGGESTION -> Text(stringResource(R.string.stations_fuel_no_suggestion))
                VehicleStationFuelStatus.PENDING -> if (fuelOrigin == StationFuelOrigin.AUTOMATIC) {
                    Text(stringResource(R.string.stations_fuel_vehicle_pending))
                }
                VehicleStationFuelStatus.AVAILABLE -> Unit
            }
            if (fuelOrigin != StationFuelOrigin.AUTOMATIC || fuelDraft != null) {
                TextButton(onClick = onUseVehicleFuel) { Text(stringResource(R.string.stations_use_vehicle_fuel)) }
            }
            FilterSelectionMenu(
                label = "Provincia",
                selectedLabel = selectedProvince ?: "Todas las provincias",
                options = listOf("Todas las provincias" to "") + provinces.map { it to it },
                onSelected = { selectedProvince = it.ifBlank { null }; selectedMunicipality = null }
            )
            if (zoneError) Text(
                "Elige una provincia o usa tu ubicación para empezar a buscar.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
            FilterSelectionMenu(
                label = "Municipio",
                selectedLabel = selectedMunicipality ?: "Todos los municipios",
                options = listOf("Todos los municipios" to "") + municipalities.map { it to it },
                onSelected = { selectedMunicipality = it.ifBlank { null } }
            )
            SortMenu(
                sortOrder = selectedSort,
                canSortByDistance = canSortByDistance,
                onSelected = { selectedSort = it }
            )
            if (!canSortByDistance) {
                TextButton(onClick = onRequestLocation) {
                    Icon(Icons.Default.MyLocation, contentDescription = null)
                    Text("Usar ubicación aproximada", modifier = Modifier.padding(start = 8.dp))
                }
                Text(
                    "Kilonom usa tu ubicación solo para calcular distancias y mostrar estaciones cercanas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                TextButton(onClick = { onUseNearby(); onDismiss() }) {
                    Icon(Icons.Default.MyLocation, contentDescription = null)
                    Text("Usar mi ubicación", modifier = Modifier.padding(start = 8.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) { Text("Restablecer") }
                Button(
                    onClick = {
                        if (selectedProvince == null && !canSortByDistance) {
                            zoneError = true
                            return@Button
                        }
                        onApply(
                            StationFilter(
                                fuelType = selectedFuel,
                                province = selectedProvince,
                                municipality = selectedMunicipality,
                                sortOrder = selectedSort
                            ),
                            fuelDraft != null
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Aplicar") }
            }
            HorizontalDivider()
            TextButton(onClick = onClearCache, modifier = Modifier.align(Alignment.End)) { Text("Borrar caché local") }
        }
    }
}

@Composable
private fun SortMenu(
    sortOrder: StationSortOrder,
    canSortByDistance: Boolean,
    onSelected: (StationSortOrder) -> Unit
) {
    val expanded = remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { expanded.value = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Orden: ${sortOrder.displayName}", modifier = Modifier.weight(1f))
        }
        DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false }) {
            DropdownMenuItem(text = { Text(StationSortOrder.PRICE.displayName) }, onClick = {
                expanded.value = false
                onSelected(StationSortOrder.PRICE)
            })
            DropdownMenuItem(
                text = { Text(StationSortOrder.DISTANCE.displayName) },
                enabled = canSortByDistance,
                onClick = {
                    expanded.value = false
                    onSelected(StationSortOrder.DISTANCE)
                }
            )
        }
    }
}

@Composable
private fun FilterSelectionMenu(
    label: String,
    selectedLabel: String,
    options: List<Pair<String, String>>,
    onSelected: (String) -> Unit
) {
    val expanded = remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { expanded.value = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label: $selectedLabel", modifier = Modifier.weight(1f))
        }
        DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false }) {
            options.forEach { (name, value) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { expanded.value = false; onSelected(value) })
            }
        }
    }
}

@Composable
private fun StationList(
    stations: List<StationListItem>,
    onStationSelected: (StationListItem) -> Unit,
    modifier: Modifier = Modifier,
    locationFix: StationLocationFix?
) {
    val context = LocalContext.current
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = modifier
    ) {
        items(stations, key = { it.externalId }) { StationCard(it, onStationSelected, locationFix) }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HorizontalDivider()
                Text(
                    "Datos: Ministerio para la Transición Ecológica y el Reto Demográfico (MITECO)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp)
                )
                TextButton(onClick = { context.openExternalUrl(ExternalLinks.MITECO_STATIONS_URL) }) {
                    Text("Ver fuente de datos")
                }
            }
        }
    }
}

@Composable
private fun PagedStationList(
    stations: LazyPagingItems<StationListItem>,
    onStationSelected: (StationListItem) -> Unit,
    modifier: Modifier = Modifier,
    locationFix: StationLocationFix?
) {
    val context = LocalContext.current
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = modifier
    ) {
        items(
            count = stations.itemCount,
            key = stations.itemKey { it.externalId }
        ) { index -> stations[index]?.let { StationCard(it, onStationSelected, locationFix) } }
        stationSourceFooter(context)
    }
}

@Composable
private fun EmptyStationsMessage() {
    Text(
        "No hay estaciones que coincidan con los filtros seleccionados.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 24.dp)
    )
}

private fun androidx.compose.foundation.lazy.LazyListScope.stationSourceFooter(context: android.content.Context) {
    item {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            HorizontalDivider()
            Text(
                "Datos: Ministerio para la Transición Ecológica y el Reto Demográfico (MITECO)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp)
            )
            TextButton(onClick = { context.openExternalUrl(ExternalLinks.MITECO_STATIONS_URL) }) {
                Text("Ver fuente de datos")
            }
        }
    }
}

@Composable
private fun StationCard(item: StationListItem, onSelected: (StationListItem) -> Unit, locationFix: StationLocationFix?) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onSelected(item) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp)) {
          val compact = maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale < 300f
          val details: @Composable (Modifier) -> Unit = { modifier ->
          Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            Text(
                stationAddress(item.address, item.municipality, item.province),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            item.distanceMeters?.let { distance ->
                if (locationFix != null) Text(distance.toStationDistanceLabel(locationFix),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item.sourceUpdatedAtMillis?.let {
                Text("Actualizado: ${it.toDisplayDateTime()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
          }
          val price: @Composable () -> Unit = {
          if (item.hasSelectedFuel && item.price.isFinite() && item.price > 0) {
            Column(horizontalAlignment = Alignment.End) {
                Text(item.price.toStationPriceDisplay(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(item.productName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
          }
          if (compact) {
              Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  price()
                  details(Modifier.fillMaxWidth())
              }
          } else {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  details(Modifier.weight(1f))
                  price()
              }
          }
        }
    }
}

internal fun stationAddress(address: String, municipality: String, province: String): String =
    listOf(address, municipality, province).filter(String::isNotBlank).distinctBy { it.trim().lowercase(java.util.Locale.ROOT) }.joinToString(" · ")

@Composable
private fun StationDetailsSheet(
    station: StationListItem,
    fuelPrices: List<StationFuelPrice>,
    locationFix: StationLocationFix?,
    onNavigate: () -> Unit
) {
    val presentation = station.toDetailsPresentation()
    val otherFuelPrices = otherFuelPricesForDetails(station, fuelPrices)
    var showOtherFuels by remember(station.externalId) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(presentation.name, style = MaterialTheme.typography.titleLarge)
        presentation.address?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(presentation.price)
        presentation.schedule?.let { Text("Horario: $it") }
        station.distanceMeters?.let { if (locationFix != null) Text(it.toStationDistanceLabel(locationFix)) }
        presentation.updatedAt?.let { Text("Actualizado: $it") }
        if (otherFuelPrices.isNotEmpty()) {
            TextButton(onClick = { showOtherFuels = !showOtherFuels }) {
                Text(if (showOtherFuels) "Ocultar otros combustibles" else "Ver otros combustibles")
            }
            if (showOtherFuels) {
                otherFuelPrices.forEach { fuel ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(fuel.fuelType.displayName)
                        Text(fuel.price.toStationPriceDisplay())
                    }
                }
            }
        }
        Button(onClick = onNavigate, modifier = Modifier.fillMaxWidth()) { Text("Cómo llegar") }
    }
}

internal data class StationDetailsPresentation(
    val name: String,
    val address: String?,
    val price: String,
    val schedule: String?,
    val distance: String?,
    val updatedAt: String?
)

internal fun StationListItem.toDetailsPresentation(): StationDetailsPresentation = StationDetailsPresentation(
    name = name,
    address = listOf(address, municipality, province).filter(String::isNotBlank).joinToString(" · ").ifBlank { null },
    price = "$productName: ${price.toStationPriceDisplay()}",
    schedule = schedule?.takeIf(String::isNotBlank),
    distance = distanceMeters?.let(Double::toDisplayDistance),
    updatedAt = sourceUpdatedAtMillis?.toDisplayDateTime()
)

/** The highlighted fuel is already presented above; the expandable section contains the rest. */
internal fun otherFuelPricesForDetails(
    station: StationListItem,
    fuelPrices: List<StationFuelPrice>
): List<StationFuelPrice> = fuelPrices
    .filter { it.price > 0 && it.fuelType.displayName != station.productName }
    .sortedBy { it.fuelType.ordinal }

internal fun Double.toStationPriceDisplay(): String =
    "${"%.3f".format(java.util.Locale.forLanguageTag("es-ES"), this)} €/L"

internal fun Double.toDisplayDistance(): String = if (this < 1_000) "${toInt()} m" else String.format(java.util.Locale.forLanguageTag("es-ES"), "%.1f km", this / 1_000)

internal fun stationNavigationUnavailableMessage() =
    "No se ha encontrado una aplicación de navegación compatible."

private val STATION_MAP_LOCATION_ACTION_BOTTOM_PADDING = 16.dp

private fun Long.toDisplayDateTime(): String = DateFormat.getDateTimeInstance(
    DateFormat.SHORT,
    DateFormat.SHORT,
    java.util.Locale.forLanguageTag("es-ES")
).format(Date(this))
