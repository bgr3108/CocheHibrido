package com.bgr3108.kilonom.ui.screens

import androidx.compose.ui.res.stringResource
import com.bgr3108.kilonom.R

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
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bgr3108.kilonom.chargers.ChargerConnectorType
import com.bgr3108.kilonom.chargers.ChargerFilter
import com.bgr3108.kilonom.chargers.ChargerListItem
import com.bgr3108.kilonom.chargers.ChargerSortOrder
import com.bgr3108.kilonom.chargers.StationsContentType
import com.bgr3108.kilonom.chargers.formatPower
import com.bgr3108.kilonom.chargers.isDefault
import com.bgr3108.kilonom.chargers.summary
import com.bgr3108.kilonom.chargers.toPresentationConnectorNames
import com.bgr3108.kilonom.stations.StationSearchScope
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationsViewMode
import com.bgr3108.kilonom.stations.canSortStationsByDistance
import com.bgr3108.kilonom.stations.createChargerNavigationIntent
import com.bgr3108.kilonom.util.openExternalUrl
import com.bgr3108.kilonom.util.ExternalLinks
import com.bgr3108.kilonom.viewmodel.StationsViewModel
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChargersContent(innerPadding: PaddingValues, viewModel: StationsViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val chargerState by viewModel.chargerUiState.collectAsStateWithLifecycle()
    val mapSavedState = rememberStationMapStateHolder(chargerState.searchScope)
    val distanceChargers by viewModel.chargers.collectAsStateWithLifecycle()
    val mapChargers by viewModel.mapChargers.collectAsStateWithLifecycle()
    val mapInitialBounds by viewModel.chargerMapInitialBounds.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val persistenceError by viewModel.persistenceError.collectAsStateWithLifecycle()
    LaunchedEffect(persistenceError) {
        persistenceError?.let { message ->
            if (snackbarHostState.showSnackbar(message, actionLabel = "Reintentar") == SnackbarResult.ActionPerformed) {
                viewModel.retryPersistenceOperation()
            } else viewModel.clearPersistenceError()
        }
    }
    var showFilters by remember { mutableStateOf(false) }
    var selectedCharger by remember { mutableStateOf<ChargerListItem?>(null) }
    val location = rememberStationsLocationActions(
        viewModel, StationsContentType.CHARGERS, state.viewMode, state.locationPermissionRequested
    )
    LaunchedEffect(state.viewMode, distanceChargers, mapChargers) {
        val visibleChargers = if (state.viewMode == StationsViewMode.MAP) mapChargers else distanceChargers
        selectedCharger = selectedChargerAfterFiltering(selectedCharger, visibleChargers)
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp, vertical = 12.dp)
            .then(if (chargerState.searchScope is StationSearchScope.None) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StationsContentSelector(StationsContentType.CHARGERS, viewModel::selectContentType)
        StationsUpdateStatus(
            stale = chargerState.metadata?.let { viewModel.isChargerCacheStale(it) } ?: true,
            refreshing = chargerState.refreshing,
            error = chargerState.error,
            downloadedAtMillis = chargerState.metadata?.downloadedAtMillis,
            succeeded = chargerState.refreshSucceeded,
            mapMode = state.viewMode == StationsViewMode.MAP,
            onRefresh = viewModel::refreshActiveContent
        )
        if (chargerState.hasCache) {
            if (!showFilters && selectedCharger == null) key(state.viewMode) {
                StationsPreciseLocationButton(location.precise)
            }
            if (!showFilters) StationsLocationFeedback(location)
        }
        if (chargerState.hasCache && chargerState.searchScope !is StationSearchScope.None) {
            ChargerToolbar(
                viewMode = state.viewMode,
                activeFilters = !chargerState.filter.isDefault(),
                summary = when (chargerState.searchScope) {
                    is StationSearchScope.MapArea -> {
                        val sort = chargerState.filter.sortOrder.takeUnless { it == ChargerSortOrder.DISTANCE } ?: ChargerSortOrder.POWER
                        stringResource(R.string.stations_map_area, sort.displayName)
                    }
                    is StationSearchScope.Nearby -> "Cerca de mí · ${chargerState.filter.connectorType?.displayName ?: "Todos los conectores"}"
                    else -> chargerState.filter.summary()
                },
                onViewMode = viewModel::setViewMode,
                onFilters = { showFilters = true }
            )
            if (chargerState.searchScope is StationSearchScope.MapArea) {
                TextButton(onClick = { viewModel.clearMapArea(StationsContentType.CHARGERS) }) {
                    Text(stringResource(R.string.stations_leave_map_area))
                }
            }
            when (state.viewMode) {
                StationsViewMode.LIST -> {
                    if (chargerState.searchScope is StationSearchScope.MapArea ||
                        chargerState.filter.sortOrder != ChargerSortOrder.DISTANCE
                    ) {
                        val pagedChargers = viewModel.chargerPaging.collectAsLazyPagingItems()
                        val loading = pagedChargers.loadState.refresh is LoadState.Loading
                        when (pagedChargers.itemCount) {
                            0 -> if (loading) CircularProgressIndicator(
                                modifier = Modifier.padding(vertical = 24.dp).align(Alignment.CenterHorizontally)
                            ) else EmptyChargersMessage()
                            else -> PagedChargerList(
                                chargers = pagedChargers,
                                onChargerSelected = { selectedCharger = it },
                                locationFix = state.locationReading?.fix,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        if (distanceChargers.isEmpty()) EmptyChargersMessage() else ChargerList(
                            chargers = distanceChargers,
                            onChargerSelected = { selectedCharger = it },
                            locationFix = state.locationReading?.fix,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                StationsViewMode.MAP -> Box(Modifier.weight(1f).fillMaxWidth()) {
                    mapSavedState.SaveableStateProvider(stationMapCameraScopeKey(chargerState.searchScope)) {
                        ChargerMap(
                            mapChargers,
                            state.currentLocation.takeIf { chargerState.searchScope is StationSearchScope.Nearby },
                            mapInitialBounds?.forScope(chargerState.searchScope),
                            chargerState.searchScope is StationSearchScope.ManualZone,
                            viewModel::updateChargerMapViewport,
                            { selectedCharger = it },
                            Modifier.fillMaxSize(),
                            locationRequestId = state.locationReading?.requestId ?: 0L,
                            locationFix = state.locationReading?.fix.takeIf { chargerState.searchScope is StationSearchScope.Nearby },
                            protectPersonalCamera = chargerState.searchScope.protectNearbyCamera(state.locationReading != null),
                            onConfirmMapArea = { viewModel.confirmMapArea(StationsContentType.CHARGERS, it) }
                        )
                    }
                    FloatingActionButton(
                        onClick = { location.approximate(false) },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    ) {
                        if (location.locating) CircularProgressIndicator(strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        else Icon(Icons.Default.MyLocation, contentDescription = "Usar ubicación aproximada")
                    }
                }
            }
        } else if (chargerState.hasCache) {
            SearchStartPanel(
                onRequestLocation = { location.approximate(true) },
                onChooseZone = { showFilters = true },
                locating = location.locating
            )
        } else if (!chargerState.refreshing) {
            Text("Necesitas conexión para cargar los puntos de recarga por primera vez.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
        }
        SnackbarHost(snackbarHostState)
    }
    if (showFilters) {
        val provinces by viewModel.chargerProvinces.collectAsStateWithLifecycle()
        val operators by viewModel.chargerOperators.collectAsStateWithLifecycle()
        ChargerFiltersSheet(
            filter = chargerState.filter,
            provinces = provinces,
            operators = operators,
            canSortByDistance = canSortStationsByDistance(state.currentLocation),
            municipalities = { province -> viewModel.observeChargerMunicipalities(province) },
            onApply = { viewModel.applyChargerFilter(it); showFilters = false },
            onReset = { viewModel.resetChargerFilters(); showFilters = false },
            onRequestLocation = { showFilters = false; location.approximate(true) },
            onUseNearby = viewModel::useNearbyChargers,
            onClearCache = viewModel::clearChargerCache,
            onDismiss = { showFilters = false }
        )
    }
    selectedCharger?.let { charger ->
        ModalBottomSheet(onDismissRequest = { selectedCharger = null }) {
            ChargerDetailsSheet(charger, state.locationReading?.fix) {
                val intent = createChargerNavigationIntent(charger)
                if (intent?.resolveActivity(context.packageManager) != null) context.startActivity(intent)
                else scope.launch { snackbarHostState.showSnackbar(stationNavigationUnavailableMessage()) }
            }
        }
    }
}

@Composable
private fun ChargerToolbar(viewMode: StationsViewMode, activeFilters: Boolean, summary: String, onViewMode: (StationsViewMode) -> Unit, onFilters: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ChargerViewModeSelector(viewMode, onViewMode, Modifier.weight(1f))
        IconButton(onClick = onFilters) {
            Icon(Icons.Default.FilterList, contentDescription = "Filtros de cargadores", tint = if (activeFilters) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        }
    }
    Text(summary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ChargerViewModeSelector(selected: StationsViewMode, onSelected: (StationsViewMode) -> Unit, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (selected == StationsViewMode.LIST) Button({ onSelected(StationsViewMode.LIST) }, Modifier.weight(1f)) { Text("Lista") }
        else OutlinedButton({ onSelected(StationsViewMode.LIST) }, Modifier.weight(1f)) { Text("Lista") }
        if (selected == StationsViewMode.MAP) Button({ onSelected(StationsViewMode.MAP) }, Modifier.weight(1f)) { Text("Mapa") }
        else OutlinedButton({ onSelected(StationsViewMode.MAP) }, Modifier.weight(1f)) { Text("Mapa") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChargerFiltersSheet(
    filter: ChargerFilter,
    provinces: List<String>,
    operators: List<String>,
    canSortByDistance: Boolean,
    municipalities: (String?) -> kotlinx.coroutines.flow.Flow<List<String>>,
    onApply: (ChargerFilter) -> Unit,
    onReset: () -> Unit,
    onRequestLocation: () -> Unit,
    onUseNearby: () -> Unit,
    onClearCache: () -> Unit,
    onDismiss: () -> Unit
) {
    var connector by remember(filter) { mutableStateOf(filter.connectorType) }
    var power by remember(filter) { mutableStateOf(filter.minimumPowerKw) }
    var operator by remember(filter) { mutableStateOf(filter.operatorName) }
    var province by remember(filter) { mutableStateOf(filter.province) }
    var municipality by remember(filter) { mutableStateOf(filter.municipality) }
    var sort by remember(filter) { mutableStateOf(filter.sortOrder) }
    var zoneError by remember { mutableStateOf(false) }
    val municipalityOptions by remember(province) { municipalities(province) }.collectAsStateWithLifecycle(emptyList())
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Filtros de cargadores", style = MaterialTheme.typography.titleLarge)
            ChargerChoiceMenu("Conector", connector?.displayName ?: "Todos", listOf("Todos" to "") + ChargerConnectorType.entries.map { it.displayName to it.name }) { connector = it.ifBlank { null }?.let(ChargerConnectorType::valueOf) }
            ChargerChoiceMenu("Potencia mínima", power?.let { "≥ ${it.formatPower()} kW" } ?: "Todas", listOf("Todas" to "") + listOf(11.0, 22.0, 50.0, 100.0, 150.0).map { "≥ ${it.formatPower()} kW" to it.toString() }) { power = it.toDoubleOrNull() }
            ChargerChoiceMenu("Operador", operator ?: "Todos los operadores", listOf("Todos los operadores" to "") + operators.map { it to it }) { operator = it.ifBlank { null } }
            ChargerChoiceMenu("Provincia", province ?: "Todas las provincias", listOf("Todas las provincias" to "") + provinces.map { it to it }) { province = it.ifBlank { null }; municipality = null }
            if (zoneError) Text(
                "Elige una provincia o usa tu ubicación para empezar a buscar.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
            ChargerChoiceMenu("Municipio", municipality ?: "Todos los municipios", listOf("Todos los municipios" to "") + municipalityOptions.map { it to it }) { municipality = it.ifBlank { null } }
            ChargerSortMenu(sort, canSortByDistance) { sort = it }
            if (!canSortByDistance) TextButton(onClick = onRequestLocation) { Icon(Icons.Default.MyLocation, null); Text("Usar ubicación aproximada", Modifier.padding(start = 8.dp)) }
            else TextButton(onClick = { onUseNearby(); onDismiss() }) { Icon(Icons.Default.MyLocation, null); Text("Usar mi ubicación", Modifier.padding(start = 8.dp)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onReset, Modifier.weight(1f)) { Text("Restablecer") }
                Button(onClick = {
                    if (province == null && !canSortByDistance) {
                        zoneError = true
                    } else {
                        onApply(ChargerFilter(connector, power, operator, province, municipality, sort))
                    }
                }, modifier = Modifier.weight(1f)) { Text("Aplicar") }
            }
            HorizontalDivider()
            TextButton(onClick = onClearCache, modifier = Modifier.align(Alignment.End)) { Text("Borrar caché local") }
        }
    }
}

@Composable
private fun ChargerChoiceMenu(label: String, selected: String, options: List<Pair<String, String>>, onSelected: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth()) { Text("$label: $selected", Modifier.weight(1f)) }
        DropdownMenu(expanded, { expanded = false }) { options.forEach { (title, value) -> DropdownMenuItem({ Text(title) }, { expanded = false; onSelected(value) }) } }
    }
}

@Composable
private fun ChargerSortMenu(sort: ChargerSortOrder, canSortByDistance: Boolean, onSelected: (ChargerSortOrder) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth()) { Text("Orden: ${sort.displayName}", Modifier.weight(1f)) }
        DropdownMenu(expanded, { expanded = false }) { ChargerSortOrder.entries.forEach { option ->
            DropdownMenuItem({ Text(option.displayName) }, { expanded = false; onSelected(option) }, enabled = option != ChargerSortOrder.DISTANCE || canSortByDistance)
        } }
    }
}

@Composable
private fun ChargerList(
    chargers: List<ChargerListItem>,
    onChargerSelected: (ChargerListItem) -> Unit,
    modifier: Modifier,
    locationFix: StationLocationFix?
) {
    val context = LocalContext.current
    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(chargers, key = { it.externalId }) { ChargerCard(it, onChargerSelected, locationFix) }
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalDivider()
                Text("Datos de recarga: MITECO / RIPREE", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                TextButton(onClick = { context.openExternalUrl(ExternalLinks.MITECO_CHARGERS_URL) }) { Text("Ver fuente de datos") }
            }
        }
    }
}

@Composable
private fun PagedChargerList(
    chargers: LazyPagingItems<ChargerListItem>,
    onChargerSelected: (ChargerListItem) -> Unit,
    modifier: Modifier,
    locationFix: StationLocationFix?
) {
    val context = LocalContext.current
    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(count = chargers.itemCount, key = chargers.itemKey { it.externalId }) { index ->
            chargers[index]?.let { ChargerCard(it, onChargerSelected, locationFix) }
        }
        chargerSourceFooter(context)
    }
}

@Composable
private fun EmptyChargersMessage() {
    Text(
        "No hay puntos de recarga que coincidan con los filtros seleccionados.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 24.dp)
    )
}

private fun androidx.compose.foundation.lazy.LazyListScope.chargerSourceFooter(context: android.content.Context) {
    item {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider()
            Text("Datos de recarga: MITECO / RIPREE", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
            TextButton(onClick = { context.openExternalUrl(ExternalLinks.MITECO_CHARGERS_URL) }) { Text("Ver fuente de datos") }
        }
    }
}

@Composable
private fun ChargerCard(item: ChargerListItem, onSelected: (ChargerListItem) -> Unit, locationFix: StationLocationFix?) {
    Card(
        Modifier.fillMaxWidth().clickable { onSelected(item) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp)) {
          val compact = maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale < 300f
          val details: @Composable (Modifier) -> Unit = { modifier ->
          Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            val brand = stationBrands.resolve(StationBrandSource.RIPREE, item.operatorName)
            (brand?.commercialName ?: item.operatorName)?.takeUnless { it.equals(item.name, ignoreCase = true) }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stationAddress(item.address, item.municipality, item.province), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(item.connectorTypes.toPresentationConnectorNames().joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            item.distanceMeters?.let {
                if (locationFix != null) Text(it.toStationDistanceLabel(locationFix),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
          }
          val power: @Composable () -> Unit = {
          item.maxPowerKw?.takeIf { it.isFinite() && it >= 0.0 }?.let {
              Text("Hasta ${it.formatPower()} kW", style = MaterialTheme.typography.titleMedium,
                  color = if (androidx.compose.foundation.isSystemInDarkTheme())
                      androidx.compose.ui.graphics.Color(0xFF80CBC4) else androidx.compose.ui.graphics.Color(0xFF00695C))
          }
          }
          if (compact) {
              Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  power()
                  details(Modifier.fillMaxWidth())
              }
          } else {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  details(Modifier.weight(1f))
                  power()
              }
          }
        }
    }
}

/** Selection belongs to the current filtered result and remains ephemeral, like gas stations. */
internal fun selectedChargerAfterFiltering(
    selectedCharger: ChargerListItem?,
    visibleChargers: List<ChargerListItem>
): ChargerListItem? = selectedCharger?.let { selected ->
    visibleChargers.firstOrNull { it.externalId == selected.externalId }
}

@Composable
private fun ChargerDetailsSheet(charger: ChargerListItem, locationFix: StationLocationFix?, onNavigate: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(charger.name, style = MaterialTheme.typography.titleLarge)
        charger.operatorName?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        listOf(charger.address, charger.municipality, charger.province).filter(String::isNotBlank).joinToString(" · ").takeIf(String::isNotBlank)?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        charger.maxPowerKw?.let { Text("Potencia máxima: ${it.formatPower()} kW") }
        charger.connectorTypes.toPresentationConnectorNames().takeIf(List<String>::isNotEmpty)?.let { Text("Conectores: ${it.joinToString()}") }
        charger.distanceMeters?.let { if (locationFix != null) Text(it.toStationDistanceLabel(locationFix)) }
        charger.sourceUpdatedAtMillis?.let { Text("Actualizado: ${it.toChargerDisplayDateTime()}", style = MaterialTheme.typography.bodySmall) }
        Text("Consulta la app o web del operador para disponibilidad, tarifas o iniciar la recarga.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onNavigate, Modifier.fillMaxWidth()) { Text("Cómo llegar") }
        // RIPREE's inspected export contains no official operator URL, so no speculative link is shown.
    }
}

private fun Long.toChargerDisplayDateTime(): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, java.util.Locale.forLanguageTag("es-ES")).format(Date(this))
