package com.bgr3108.kilonom.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import android.database.sqlite.SQLiteException
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.bgr3108.kilonom.chargers.ChargerCacheMetadataEntity
import com.bgr3108.kilonom.chargers.ChargerFilter
import com.bgr3108.kilonom.chargers.ChargerListItem
import com.bgr3108.kilonom.chargers.ChargerRepository
import com.bgr3108.kilonom.chargers.ChargerSortOrder
import com.bgr3108.kilonom.chargers.normalizeChargerFilterForScope
import com.bgr3108.kilonom.chargers.StationsContentType
import com.bgr3108.kilonom.chargers.searchScope as chargerSearchScope
import com.bgr3108.kilonom.stations.NoOpStationPreferences
import com.bgr3108.kilonom.stations.StationCacheMetadataEntity
import com.bgr3108.kilonom.stations.StationCoordinates
import com.bgr3108.kilonom.stations.StationLocationAccess
import com.bgr3108.kilonom.stations.StationLocationFix
import com.bgr3108.kilonom.stations.StationFilter
import com.bgr3108.kilonom.stations.StationFuelOrigin
import com.bgr3108.kilonom.stations.StationFuelPreference
import com.bgr3108.kilonom.stations.stationFuel
import com.bgr3108.kilonom.stations.followVehicle
import com.bgr3108.kilonom.data.VehicleLoadState
import com.bgr3108.kilonom.stations.StationFuelPrice
import com.bgr3108.kilonom.stations.StationListItem
import com.bgr3108.kilonom.stations.StationMapBounds
import com.bgr3108.kilonom.stations.NearbySearchResult
import com.bgr3108.kilonom.stations.StationPreferencesStore
import com.bgr3108.kilonom.stations.StationRepository
import com.bgr3108.kilonom.stations.StationSearchScope
import com.bgr3108.kilonom.stations.StationSortOrder
import com.bgr3108.kilonom.stations.StationsViewMode
import com.bgr3108.kilonom.stations.normalizeStationFilterForScope
import com.bgr3108.kilonom.stations.searchScope as stationSearchScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import org.json.JSONException

/** Shared search scope for List and Map. There is deliberately no national default query. */
@OptIn(ExperimentalCoroutinesApi::class)
class StationsViewModel(
    private val repository: StationRepository,
    private val chargerRepository: ChargerRepository,
    private val stationPreferences: StationPreferencesStore = NoOpStationPreferences,
    elapsedRealtime: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val savedStateHandle: SavedStateHandle? = null,
    private val vehicleState: StateFlow<VehicleLoadState> = MutableStateFlow(VehicleLoadState.Empty)
) : ViewModel() {
    // The application factory supplies the registry-backed handle; standalone callers need no owner.
    private val filter = MutableStateFlow(restoredStationFilter(savedStateHandle?.get("stations.filter")))
    private val restoredFuel = savedStateHandle?.contains("stations.filter") == true &&
        savedStateHandle.get<Boolean>("stations.fuelPending") != true
    private val fuelOrigin = MutableStateFlow(savedEnum(savedStateHandle?.get<String>("stations.fuelOrigin"),
        if (restoredFuel) StationFuelOrigin.LEGACY else StationFuelOrigin.AUTOMATIC))
    val stationFuelOrigin: StateFlow<StationFuelOrigin> = fuelOrigin
    val vehicleFuelStatus = vehicleState.map { it.stationFuel().status }.distinctUntilChanged()
    private var fuelPreferenceLoaded = false
    private var fuelPreferenceEdited = false
    private val fuelPreferenceWrites = Mutex()
    private val chargerFilter = MutableStateFlow(restoredChargerFilter(savedStateHandle?.get("stations.chargerFilter")))
    private val locationReading = MutableStateFlow<StationsLocationReading?>(null)
    private var lastApproximateLocation: StationLocationFix? = null
    private val currentLocation = locationReading.map { it?.fix?.coordinates }.distinctUntilChanged()
    private val viewMode = MutableStateFlow(savedEnum(savedStateHandle?.get("stations.mode"), StationsViewMode.LIST))
    private val contentType = MutableStateFlow(savedEnum(savedStateHandle?.get("stations.source"), StationsContentType.FUEL))
    private val refreshing = MutableStateFlow(false)
    private val refreshError = MutableStateFlow<String?>(null)
    private val chargerRefreshing = MutableStateFlow(false)
    private val chargerRefreshError = MutableStateFlow<String?>(null)
    private val refreshSucceeded = MutableStateFlow(false)
    private val chargerRefreshSucceeded = MutableStateFlow(false)
    private val stationMapViewport = MutableStateFlow<StationMapBounds?>(null)
    private val chargerMapViewport = MutableStateFlow<StationMapBounds?>(null)
    private val stationMapArea = MutableStateFlow<StationSearchScope.MapArea?>(null)
    private val chargerMapArea = MutableStateFlow<StationSearchScope.MapArea?>(null)
    private val locationIntroVisible = MutableStateFlow(false)
    private val locationPermissionRequested = MutableStateFlow(false)
    private var stationEntryHandled = false
    private var stationEntryGeneration = 0L
    private var restoredZonesNeedValidation = savedStateHandle?.contains("stations.filter") == true ||
        savedStateHandle?.contains("stations.chargerFilter") == true
    private val preferenceMutex = Mutex()
    private val _persistenceError = MutableStateFlow<String?>(null)
    val persistenceError: StateFlow<String?> = _persistenceError
    private var persistenceRetry: (() -> Unit)? = null

    private fun updateAutomaticFuel() {
        if (!fuelPreferenceLoaded && !fuelPreferenceEdited && !restoredFuel) return
        val current = filter.value
        val effective = StationFuelPreference(current.fuelType, fuelOrigin.value)
            .followVehicle(vehicleState.value.stationFuel())
        if (effective.fuel != current.fuelType) {
            filter.value = current.copy(fuelType = effective.fuel)
            saveSelections()
            if (fuelPreferenceLoaded) storeFuelChoice()
        }
    }

    private fun storeFuelChoice() {
        viewModelScope.launch {
            runPersistenceAction(::storeFuelChoice) {
                fuelPreferenceWrites.withLock {
                    stationPreferences.saveFuelPreference(StationFuelPreference(filter.value.fuelType, fuelOrigin.value))
                }
            }
        }
    }

    fun useVehicleFuel() {
        fuelPreferenceEdited = true
        fuelOrigin.value = StationFuelOrigin.AUTOMATIC
        updateAutomaticFuel()
        saveSelections()
        storeFuelChoice()
    }
    private val _fuelPricesRetry = MutableStateFlow(0L)
    val fuelPricesRetry: StateFlow<Long> = _fuelPricesRetry
    private val fuelStationsRefreshCoordinator = StationsRefreshCoordinator(
        metadataProvider = repository::getMetadata,
        refresh = ::refreshFuelStationsInternal,
        isStale = StationRepository::isStale,
        elapsedRealtime = elapsedRealtime
    )
    private val chargerRefreshCoordinator = StationsRefreshCoordinator(
        metadataProvider = chargerRepository::getMetadata,
        refresh = ::refreshChargersInternal,
        isStale = chargerRepository::isStale,
        elapsedRealtime = elapsedRealtime
    )

    private val stationSearchScope = combine(filter, currentLocation, stationMapArea) { activeFilter, location, area ->
        area ?: activeFilter.stationSearchScope(location)
    }.distinctUntilChanged()
    private val chargerSearchScope = combine(chargerFilter, currentLocation, chargerMapArea) { activeFilter, location, area ->
        area ?: activeFilter.chargerSearchScope(location)
    }.distinctUntilChanged()

    val metadata: StateFlow<StationCacheMetadataEntity?> = repository.observeMetadata()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val provinces: StateFlow<List<String>> = repository.observeProvinces()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun observeMunicipalities(province: String?): Flow<List<String>> = repository.observeMunicipalities(province)

    private val stationSearchInput = combine(contentType, filter, currentLocation, viewMode, stationMapArea) { type, activeFilter, location, mode, area ->
        SearchInput(type, if (area == null) activeFilter else activeFilter.forMapArea(),
            location.takeIf { area == null }, mode, area ?: activeFilter.stationSearchScope(location))
    }.distinctUntilChanged()
    private val chargerSearchInput = combine(contentType, chargerFilter, currentLocation, viewMode, chargerMapArea) { type, activeFilter, location, mode, area ->
        ChargerSearchInput(type, if (area == null) activeFilter else activeFilter.forMapArea(),
            location.takeIf { area == null }, mode, area ?: activeFilter.chargerSearchScope(location))
    }.distinctUntilChanged()

    // One candidate query per active filter/origin; pan, zoom and List/Map do not restart it.
    private val nearbyStationSelection = stationSearchInput.map { input ->
        (input.scope as? StationSearchScope.Nearby)?.takeIf { input.contentType == StationsContentType.FUEL }
            ?.let { NearbySearchInput(input.filter, it.origin) }
    }.distinctUntilChanged().flatMapLatest { input ->
        if (input == null) flowOf(null)
        else repository.observeNearbyStationSelection(input.filter, input.origin).map { NearbySelection(input, it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val nearbyChargerSelection = chargerSearchInput.map { input ->
        (input.scope as? StationSearchScope.Nearby)?.takeIf { input.contentType == StationsContentType.CHARGERS }
            ?.let { NearbySearchInput(input.filter, it.origin) }
    }.distinctUntilChanged().flatMapLatest { input ->
        if (input == null) flowOf(null)
        else chargerRepository.observeNearbyChargerSelection(input.filter, input.origin).map { NearbySelection(input, it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A Pager requires a province or a confirmed rectangle. */
    val stationPaging: Flow<PagingData<StationListItem>> = stationSearchInput.map { input ->
        StationPagingInput(input.contentType, input.filter, input.scope)
    }.distinctUntilChanged().flatMapLatest { input ->
        if (input.contentType != StationsContentType.FUEL) return@flatMapLatest flowOf(PagingData.empty())
        when (val scope = input.scope) {
            is StationSearchScope.MapArea -> repository.pagingStationsInMapArea(input.filter, scope.bounds)
                .onStart { emit(PagingData.empty()) }
            is StationSearchScope.ManualZone -> repository.pagingStations(input.filter).onStart { emit(PagingData.empty()) }
            else -> flowOf(PagingData.empty())
        }
    }.cachedIn(viewModelScope)

    /** Nearby and manual distance lists keep their existing non-paged behaviour. */
    val stations: StateFlow<List<StationListItem>> = stationSearchInput.flatMapLatest { input ->
        if (!shouldLoadFuelResults(input.contentType, input.scope) || input.mode != StationsViewMode.LIST) {
            return@flatMapLatest flowOf(emptyList())
        }
        when (val scope = input.scope) {
            is StationSearchScope.Nearby -> nearbyStationSelection.map { selection ->
                selection?.takeIf { it.input == NearbySearchInput(input.filter, scope.origin) }?.result?.items.orEmpty()
            }
            is StationSearchScope.ManualZone -> if (input.filter.sortOrder == StationSortOrder.DISTANCE) {
                repository.observeStations(input.filter, input.location)
            } else flowOf(emptyList())
            is StationSearchScope.MapArea, StationSearchScope.None -> flowOf(emptyList())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Map data is independent from Paging and starts only after MapLibre reports a valid viewport. */
    val mapStations: StateFlow<List<StationListItem>> = combine(
        stationSearchInput, stationMapViewport, nearbyStationSelection
    ) { input, viewport, selection ->
        val origin = (input.scope as? StationSearchScope.Nearby)?.origin
        val radius = if (origin == null) null else selection
            ?.takeIf { it.input == NearbySearchInput(input.filter, origin) }?.result?.radiusKm
        StationMapSearchInput(input.contentType, input.filter, input.location, input.mode, input.scope, viewport, radius)
    }.distinctUntilChanged().flatMapLatest { input ->
        if (!shouldLoadFuelMapResults(input.contentType, input.scope, input.mode, input.viewport)) {
            return@flatMapLatest flowOf(emptyList())
        }
        val viewport = requireNotNull(input.viewport)
        when (val scope = input.scope) {
            is StationSearchScope.MapArea -> observeMapArea(scope.bounds, viewport) {
                repository.observeStationsForMap(input.filter, it)
            }
            is StationSearchScope.ManualZone -> repository.observeStationsForMap(input.filter, viewport, input.location)
                .onStart { emit(emptyList()) }
            is StationSearchScope.Nearby -> {
                val radius = input.nearbyRadiusKm
                    ?: return@flatMapLatest flowOf(emptyList())
                repository.observeNearbyStationsForMap(input.filter, scope.origin, viewport, radius).onStart { emit(emptyList()) }
            }
            StationSearchScope.None -> flowOf(emptyList())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Manual scopes are framed from one aggregate row before MapLibre emits its first viewport. */
    val stationMapInitialBounds: StateFlow<ScopedMapBounds?> = combine(
        contentType, filter, viewMode, stationMapArea
    ) { type, activeFilter, mode, area ->
        SearchInput(type, activeFilter, null, mode, area ?: activeFilter.stationSearchScope(null))
    }.flatMapLatest { input ->
        if (input.contentType == StationsContentType.FUEL && input.mode == StationsViewMode.MAP &&
            input.scope is StationSearchScope.ManualZone
        ) repository.observeStationMapBounds(input.filter).map { ScopedMapBounds(input.scope, it) } else flowOf(null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val chargerMetadata: StateFlow<ChargerCacheMetadataEntity?> = chargerRepository.observeMetadata()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val chargerProvinces: StateFlow<List<String>> = chargerRepository.observeProvinces()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val chargerOperators: StateFlow<List<String>> = chargerRepository.observeOperators()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun observeChargerMunicipalities(province: String?): Flow<List<String>> = chargerRepository.observeMunicipalities(province)

    val chargerPaging: Flow<PagingData<ChargerListItem>> = chargerSearchInput.map { input ->
        ChargerPagingInput(input.contentType, input.filter, input.scope)
    }.distinctUntilChanged().flatMapLatest { input ->
        if (input.contentType != StationsContentType.CHARGERS) return@flatMapLatest flowOf(PagingData.empty())
        when (val scope = input.scope) {
            is StationSearchScope.MapArea -> chargerRepository.pagingChargersInMapArea(input.filter, scope.bounds)
                .onStart { emit(PagingData.empty()) }
            is StationSearchScope.ManualZone -> chargerRepository.pagingChargers(input.filter).onStart { emit(PagingData.empty()) }
            else -> flowOf(PagingData.empty())
        }
    }.cachedIn(viewModelScope)

    val chargers: StateFlow<List<ChargerListItem>> = chargerSearchInput.flatMapLatest { input ->
        if (!shouldLoadChargerResults(input.contentType, input.scope) || input.mode != StationsViewMode.LIST) {
            return@flatMapLatest flowOf(emptyList())
        }
        when (val scope = input.scope) {
            is StationSearchScope.Nearby -> nearbyChargerSelection.map { selection ->
                selection?.takeIf { it.input == NearbySearchInput(input.filter, scope.origin) }?.result?.items.orEmpty()
            }
            is StationSearchScope.ManualZone -> if (input.filter.sortOrder == ChargerSortOrder.DISTANCE) {
                chargerRepository.observeChargers(input.filter, input.location)
            } else flowOf(emptyList())
            is StationSearchScope.MapArea, StationSearchScope.None -> flowOf(emptyList())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val mapChargers: StateFlow<List<ChargerListItem>> = combine(
        chargerSearchInput, chargerMapViewport, nearbyChargerSelection
    ) { input, viewport, selection ->
        val origin = (input.scope as? StationSearchScope.Nearby)?.origin
        val radius = if (origin == null) null else selection
            ?.takeIf { it.input == NearbySearchInput(input.filter, origin) }?.result?.radiusKm
        ChargerMapSearchInput(input.contentType, input.filter, input.location, input.mode, input.scope, viewport, radius)
    }.distinctUntilChanged().flatMapLatest { input ->
        if (!shouldLoadChargerMapResults(input.contentType, input.scope, input.mode, input.viewport)) {
            return@flatMapLatest flowOf(emptyList())
        }
        val viewport = requireNotNull(input.viewport)
        when (val scope = input.scope) {
            is StationSearchScope.MapArea -> observeMapArea(scope.bounds, viewport) {
                chargerRepository.observeChargersForMap(input.filter, it, null)
            }
            is StationSearchScope.ManualZone -> chargerRepository.observeChargersForMap(input.filter, viewport, input.location)
                .onStart { emit(emptyList()) }
            is StationSearchScope.Nearby -> {
                val radius = input.nearbyRadiusKm
                    ?: return@flatMapLatest flowOf(emptyList())
                chargerRepository.observeNearbyChargersForMap(input.filter, scope.origin, viewport, radius).onStart { emit(emptyList()) }
            }
            StationSearchScope.None -> flowOf(emptyList())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val chargerMapInitialBounds: StateFlow<ScopedMapBounds?> = combine(
        contentType, chargerFilter, viewMode, chargerMapArea
    ) { type, activeFilter, mode, area ->
        ChargerSearchInput(type, activeFilter, null, mode, area ?: activeFilter.chargerSearchScope(null))
    }.flatMapLatest { input ->
        if (input.contentType == StationsContentType.CHARGERS && input.mode == StationsViewMode.MAP &&
            input.scope is StationSearchScope.ManualZone
        ) chargerRepository.observeChargerMapBounds(input.filter).map { ScopedMapBounds(input.scope, it) } else flowOf(null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val fuelCoreState = combine(filter, metadata, refreshing, refreshError, locationReading) {
            activeFilter, cache, isRefreshing, error, location ->
        FuelCoreState(activeFilter, cache, isRefreshing, error, location)
    }
    private val stationNavigationState = combine(viewMode, contentType, stationSearchScope, locationIntroVisible, locationPermissionRequested) {
            mode, type, scope, intro, permissionRequested -> StationNavigationState(mode, type, scope, intro, permissionRequested)
    }
    val uiState: StateFlow<StationsUiState> = combine(fuelCoreState, stationNavigationState) { core, navigation ->
        StationsUiState(
            core.filter, core.metadata, core.refreshing, core.error, core.location?.fix?.coordinates,
            navigation.viewMode, navigation.contentType, navigation.searchScope, navigation.showLocationIntro,
            navigation.locationPermissionRequested, locationReading = core.location
        )
    }.combine(refreshSucceeded) { state, succeeded -> state.copy(refreshSucceeded = succeeded) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StationsUiState(
            filter = filter.value, viewMode = viewMode.value, contentType = contentType.value,
            searchScope = filter.value.stationSearchScope(null)
        ))

    val chargerUiState: StateFlow<ChargerUiState> = combine(
        chargerFilter, chargerMetadata, chargerRefreshing, chargerRefreshError, chargerSearchScope
    ) { activeFilter, cache, isRefreshing, error, scope ->
        ChargerUiState(activeFilter, cache, isRefreshing, error, scope)
    }.combine(chargerRefreshSucceeded) { state, succeeded -> state.copy(refreshSucceeded = succeeded) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChargerUiState(
            filter = chargerFilter.value, searchScope = chargerFilter.value.chargerSearchScope(null)
        ))

    val activeContentRefreshing: StateFlow<Boolean> = combine(contentType, refreshing, chargerRefreshing) {
            type, fuelRefreshing, chargersRefreshing ->
        if (type == StationsContentType.CHARGERS) chargersRefreshing else fuelRefreshing
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        viewModelScope.launch {
            vehicleState.collect { updateAutomaticFuel() }
        }
    }

    private fun validateRestoredZones() {
        viewModelScope.launch {
            runPersistenceAction(::validateRestoredZones) {
                val fuelSelection = filter.value
                val chargerSelection = chargerFilter.value
                // Validate against real cache emissions, not the empty initial values of UI StateFlows.
                // If no cache exists, retain the explicit scope: it cannot become a national search.
                if (fuelSelection.province != null && repository.getMetadata() != null) {
                    val province = fuelSelection.province.takeIf { it in repository.observeProvinces().first() }
                    val municipality = fuelSelection.municipality?.takeIf {
                        province != null && it in repository.observeMunicipalities(province).first()
                    }
                    if (filter.value == fuelSelection) filter.value = fuelSelection.copy(province = province, municipality = municipality)
                }
                if (chargerSelection.province != null && chargerRepository.getMetadata() != null) {
                    val province = chargerSelection.province.takeIf { it in chargerRepository.observeProvinces().first() }
                    val municipality = chargerSelection.municipality?.takeIf {
                        province != null && it in chargerRepository.observeMunicipalities(province).first()
                    }
                    if (chargerFilter.value == chargerSelection) chargerFilter.value = chargerSelection.copy(province = province, municipality = municipality)
                }
                saveSelections()
            }
        }
    }

    fun onStationsOpened() {
        if (stationEntryHandled) return
        stationEntryHandled = true
        if (restoredZonesNeedValidation) {
            restoredZonesNeedValidation = false
            validateRestoredZones()
        }
        val entryGeneration = ++stationEntryGeneration
        viewModelScope.launch {
            var preferencesLoaded = false
            try {
                preferencesLoaded = runPersistenceAction(::onStationsOpened) {
                    preferenceMutex.withLock {
                        if (!fuelPreferenceLoaded) {
                            val stored = stationPreferences.loadFuelPreference()
                            if (!restoredFuel && !fuelPreferenceEdited && stored != null) {
                                filter.value = filter.value.copy(fuelType = stored.fuel)
                                fuelOrigin.value = stored.origin
                            }
                            fuelPreferenceLoaded = true
                            updateAutomaticFuel()
                            saveSelections()
                            if (stored == null && restoredFuel && !fuelPreferenceEdited) storeFuelChoice()
                        }
                        val seenIntro = stationPreferences.hasSeenLocationIntro()
                        val requestedPermission = stationPreferences.hasRequestedLocationPermission()
                        locationIntroVisible.value = !seenIntro
                        locationPermissionRequested.value = requestedPermission
                    }
                }
                if (preferencesLoaded) runPersistenceAction(::refreshActiveContent) {
                    if (contentType.value == StationsContentType.CHARGERS) {
                        chargerRefreshCoordinator.refreshAutomaticallyIfNeeded()
                    } else fuelStationsRefreshCoordinator.refreshAutomaticallyIfNeeded()
                }
            } finally {
                if (!preferencesLoaded && stationEntryGeneration == entryGeneration) stationEntryHandled = false
            }
        }
    }
    fun onStationsClosed() {
        stationEntryHandled = false
        stationEntryGeneration++
    }
    fun dismissLocationIntro() {
        locationIntroVisible.value = false
        viewModelScope.launch {
            runPersistenceAction(::dismissLocationIntro) {
                preferenceMutex.withLock { stationPreferences.markLocationIntroSeen() }
            }
        }
    }
    fun markLocationPermissionRequested() {
        locationPermissionRequested.value = true
        viewModelScope.launch {
            runPersistenceAction(::markLocationPermissionRequested) {
                preferenceMutex.withLock { stationPreferences.markLocationPermissionRequested() }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { runPersistenceAction(::refresh) { fuelStationsRefreshCoordinator.refreshManually() } }
    }
    fun clearCache(): Job = viewModelScope.launch {
        runPersistenceAction({ clearCache() }, "No se pudo limpiar la caché. Los datos guardados se conservan. Inténtalo de nuevo.") {
            if (fuelStationsRefreshCoordinator.clearCache(repository::clearCache)) {
                refreshError.value = null
                refreshSucceeded.value = false
            }
        }
    }

    fun selectContentType(type: StationsContentType) {
        contentType.value = type
        saveSelections()
        if (type == StationsContentType.FUEL) stationMapViewport.value = null else chargerMapViewport.value = null
        if (type == StationsContentType.CHARGERS) viewModelScope.launch {
            runPersistenceAction({ refreshChargers() }) { chargerRefreshCoordinator.refreshAutomaticallyIfNeeded() }
        }
    }
    fun refreshChargers(): Job = viewModelScope.launch {
        runPersistenceAction({ refreshChargers() }) { chargerRefreshCoordinator.refreshManually() }
    }
    fun refreshActiveContent() { if (contentType.value == StationsContentType.CHARGERS) refreshChargers() else refresh() }
    private suspend fun refreshFuelStationsInternal() =
        runRefreshWithUiState(refreshing, refreshError, refreshSucceeded, repository::refresh)

    private suspend fun refreshChargersInternal() =
        runRefreshWithUiState(chargerRefreshing, chargerRefreshError, chargerRefreshSucceeded, chargerRepository::refresh)

    fun clearChargerCache(): Job = viewModelScope.launch {
        runPersistenceAction({ clearChargerCache() }, "No se pudo limpiar la caché. Los datos guardados se conservan. Inténtalo de nuevo.") {
            if (chargerRefreshCoordinator.clearCache(chargerRepository::clearCache)) {
                chargerRefreshError.value = null
                chargerRefreshSucceeded.value = false
            }
        }
    }
    fun isChargerCacheStale(metadata: ChargerCacheMetadataEntity?): Boolean = chargerRepository.isStale(metadata)
    suspend fun getVisibleFuelPrices(stationId: String): List<StationFuelPrice>? {
        var prices: List<StationFuelPrice>? = null
        runPersistenceAction({ _fuelPricesRetry.value += 1L }) {
            prices = repository.getVisibleFuelPrices(stationId)
        }
        return prices
    }

    fun retryPersistenceOperation() {
        val retry = persistenceRetry ?: return
        clearPersistenceError()
        retry()
    }

    fun clearPersistenceError() {
        _persistenceError.value = null
        persistenceRetry = null
    }

    private suspend fun runPersistenceAction(
        retry: () -> Unit,
        message: String = "No se pudo acceder a los datos guardados. Inténtalo de nuevo.",
        action: suspend () -> Unit
    ): Boolean = try {
        action()
        true
    } catch (_: IOException) {
        persistenceRetry = retry
        _persistenceError.value = message
        false
    } catch (_: SQLiteException) {
        persistenceRetry = retry
        _persistenceError.value = message
        false
    }

    fun applyFilter(newFilter: StationFilter, fuelSelected: Boolean = newFilter.fuelType != filter.value.fuelType) {
        if (newFilter.province != filter.value.province || newFilter.municipality != filter.value.municipality) {
            stationMapArea.value = null
        }
        val hasLocation = locationReading.value != null
        val wasNearby = filter.value.province == null && hasLocation
        if (fuelSelected) {
            fuelPreferenceEdited = true
            fuelOrigin.value = StationFuelOrigin.MANUAL
        }
        filter.value = normalizeStationFilterForScope(
            if (fuelSelected) newFilter else newFilter.copy(fuelType = filter.value.fuelType), wasNearby, hasLocation
        )
        saveSelections()
        if (fuelSelected) storeFuelChoice()
    }
    fun resetFilters() {
        stationMapArea.value = null
        filter.value = StationFilter(
            fuelType = filter.value.fuelType,
            sortOrder = if (locationReading.value != null) StationSortOrder.DISTANCE else StationSortOrder.PRICE
        )
        saveSelections()
    }
    fun useNearbyStations() {
        locationReading.value?.let {
            filter.value = filter.value.copy(province = null, municipality = null, sortOrder = StationSortOrder.DISTANCE)
            stationMapArea.value = null
        }
        saveSelections()
    }

    fun applyChargerFilter(newFilter: ChargerFilter) {
        if (newFilter.province != chargerFilter.value.province || newFilter.municipality != chargerFilter.value.municipality) {
            chargerMapArea.value = null
        }
        val hasLocation = locationReading.value != null
        val wasNearby = chargerFilter.value.province == null && hasLocation
        chargerFilter.value = normalizeChargerFilterForScope(newFilter, wasNearby, hasLocation)
        saveSelections()
    }
    fun resetChargerFilters() {
        chargerMapArea.value = null
        chargerFilter.value = if (locationReading.value != null) ChargerFilter(sortOrder = ChargerSortOrder.DISTANCE) else ChargerFilter()
        saveSelections()
    }
    fun useNearbyChargers() {
        locationReading.value?.let {
            chargerFilter.value = chargerFilter.value.copy(province = null, municipality = null, sortOrder = ChargerSortOrder.DISTANCE)
            chargerMapArea.value = null
        }
        saveSelections()
    }
    fun setViewMode(mode: StationsViewMode) {
        if (mode == StationsViewMode.MAP && viewMode.value != StationsViewMode.MAP) {
            if (contentType.value == StationsContentType.FUEL) stationMapViewport.value = null
            else chargerMapViewport.value = null
        }
        viewMode.value = mode
        saveSelections()
    }

    fun updateStationMapViewport(bounds: StationMapBounds) {
        if (bounds.isValid()) stationMapViewport.value = bounds
    }

    fun updateChargerMapViewport(bounds: StationMapBounds) {
        if (bounds.isValid()) chargerMapViewport.value = bounds
    }

    fun confirmMapArea(source: StationsContentType, confirmedBounds: StationMapBounds? = null): Boolean {
        if (!isCurrentLocationDestination(source, StationsViewMode.MAP)) return false
        val fuel = source == StationsContentType.FUEL
        val viewport = confirmedBounds ?: (if (fuel) stationMapViewport else chargerMapViewport).value ?: return false
        if (!viewport.isValidSearchArea()) return false
        val area = if (fuel) stationMapArea else chargerMapArea
        val location = locationReading.value?.fix?.coordinates
        val previous = if (fuel) filter.value.stationSearchScope(location)
            else chargerFilter.value.chargerSearchScope(location)
        if (area.value == null && previous == StationSearchScope.None) return false
        val manualZone = if (area.value != null) area.value?.previousManualZone else previous as? StationSearchScope.ManualZone
        area.value = StationSearchScope.MapArea(viewport, manualZone)
        return true
    }

    fun clearMapArea(source: StationsContentType) {
        if (source == StationsContentType.FUEL) stationMapArea.value = null else chargerMapArea.value = null
    }

    /** The fix and the opaque camera request ID live only in memory. */
    internal fun updateCurrentLocation(fix: StationLocationFix, requestId: Long) {
        if (fix.coordinates.isValid()) {
            if (fix.access == StationLocationAccess.APPROXIMATE) lastApproximateLocation = fix
            locationReading.value = StationsLocationReading(fix, requestId)
            if (filter.value.province == null) filter.value = filter.value.copy(sortOrder = StationSortOrder.DISTANCE)
            if (chargerFilter.value.province == null) chargerFilter.value = chargerFilter.value.copy(sortOrder = ChargerSortOrder.DISTANCE)
            saveSelections()
        }
    }

    internal fun invalidateLocation(access: StationLocationAccess, requestId: Long? = null) {
        if (access == StationLocationAccess.APPROXIMATE && requestId == null) lastApproximateLocation = null
        val reading = locationReading.value ?: return
        if (reading.fix.access == access && (requestId == null || requestId == reading.requestId)) {
            locationReading.value = null
        }
    }

    internal fun recentApproximateLocation(): StationLocationFix? =
        lastApproximateLocation?.takeIf { it.isFresh() }

    internal fun isCurrentLocationDestination(source: StationsContentType, mode: StationsViewMode): Boolean =
        contentType.value == source && viewMode.value == mode

    private fun saveSelections() {
        savedStateHandle?.set("stations.filter", filter.value.savedValues())
        savedStateHandle?.set("stations.fuelPending", !fuelPreferenceLoaded && !fuelPreferenceEdited && !restoredFuel)
        if (fuelPreferenceLoaded || fuelPreferenceEdited || restoredFuel) {
            savedStateHandle?.set("stations.fuelOrigin", fuelOrigin.value.name)
        }
        savedStateHandle?.set("stations.chargerFilter", chargerFilter.value.savedValues())
        savedStateHandle?.set("stations.mode", viewMode.value.name)
        savedStateHandle?.set("stations.source", contentType.value.name)
    }
}

internal suspend fun runRefreshWithUiState(
    refreshing: MutableStateFlow<Boolean>,
    refreshError: MutableStateFlow<String?>,
    succeeded: MutableStateFlow<Boolean>? = null,
    refresh: suspend () -> Result<*>
): Result<*>? {
    if (refreshing.value) return null
    refreshing.value = true
    refreshError.value = null
    succeeded?.value = false
    try {
        return refresh().onFailure { refreshError.value = stationRefreshErrorMessage(it) }
            .onSuccess { succeeded?.value = true }
    } finally {
        refreshing.value = false
    }
}

internal fun stationRefreshErrorMessage(error: Throwable): String = when {
    error.message?.contains("HTTP ") == true -> "El servidor no está disponible. Inténtalo de nuevo más tarde."
    error is IOException -> "No se pudo conectar. Revisa tu conexión e inténtalo de nuevo."
    error is JSONException || error is IllegalArgumentException || error is IllegalStateException &&
        listOf("CSV", "RIPREE", "MITECO", "Descarga").any { error.message.orEmpty().contains(it) } ->
        "Los datos recibidos no son válidos. Inténtalo de nuevo más tarde."
    else -> "No se pudieron actualizar los datos. Inténtalo de nuevo."
}

private fun StationFilter.forMapArea() = copy(province = null, municipality = null, sortOrder = StationSortOrder.PRICE)

private fun ChargerFilter.forMapArea() = copy(
    province = null, municipality = null,
    sortOrder = if (sortOrder == ChargerSortOrder.DISTANCE) ChargerSortOrder.POWER else sortOrder
)

private fun <T> observeMapArea(
    area: StationMapBounds, viewport: StationMapBounds, query: (StationMapBounds) -> Flow<List<T>>
): Flow<List<T>> {
    val parts = area.intersectViewport(viewport)
    return when (parts.size) {
        0 -> flowOf(emptyList())
        1 -> query(parts.single()).onStart { emit(emptyList()) }
        else -> combine(query(parts[0]), query(parts[1])) { first, second -> first + second }
            .onStart { emit(emptyList()) }
    }
}

/** Bounds belong to the query scope that produced them, never to the next selected province. */
data class ScopedMapBounds(val scope: StationSearchScope, val bounds: StationMapBounds?) {
    fun forScope(currentScope: StationSearchScope): StationMapBounds? = bounds.takeIf { scope == currentScope }
}

private data class SearchInput(val contentType: StationsContentType, val filter: StationFilter, val location: StationCoordinates?, val mode: StationsViewMode, val scope: StationSearchScope)
private data class NearbySearchInput<F>(val filter: F, val origin: StationCoordinates)
private data class NearbySelection<F, T>(val input: NearbySearchInput<F>, val result: NearbySearchResult<T>)
private data class StationMapSearchInput(
    val contentType: StationsContentType,
    val filter: StationFilter,
    val location: StationCoordinates?,
    val mode: StationsViewMode,
    val scope: StationSearchScope,
    val viewport: StationMapBounds?,
    val nearbyRadiusKm: Double?
)
private data class StationPagingInput(val contentType: StationsContentType, val filter: StationFilter, val scope: StationSearchScope)
private data class ChargerSearchInput(val contentType: StationsContentType, val filter: ChargerFilter, val location: StationCoordinates?, val mode: StationsViewMode, val scope: StationSearchScope)
private data class ChargerMapSearchInput(
    val contentType: StationsContentType,
    val filter: ChargerFilter,
    val location: StationCoordinates?,
    val mode: StationsViewMode,
    val scope: StationSearchScope,
    val viewport: StationMapBounds?,
    val nearbyRadiusKm: Double?
)
private data class ChargerPagingInput(val contentType: StationsContentType, val filter: ChargerFilter, val scope: StationSearchScope)
private data class FuelCoreState(
    val filter: StationFilter, val metadata: StationCacheMetadataEntity?, val refreshing: Boolean,
    val error: String?, val location: StationsLocationReading?
)
private data class StationNavigationState(
    val viewMode: StationsViewMode, val contentType: StationsContentType,
    val searchScope: StationSearchScope, val showLocationIntro: Boolean,
    val locationPermissionRequested: Boolean
)

internal fun chargerPipelineIsActive(contentType: StationsContentType): Boolean =
    contentType == StationsContentType.CHARGERS

internal fun shouldLoadFuelResults(contentType: StationsContentType, scope: StationSearchScope): Boolean =
    contentType == StationsContentType.FUEL && scope !is StationSearchScope.None

internal fun shouldLoadChargerResults(contentType: StationsContentType, scope: StationSearchScope): Boolean =
    contentType == StationsContentType.CHARGERS && scope !is StationSearchScope.None

internal fun shouldLoadFuelMapResults(
    contentType: StationsContentType,
    scope: StationSearchScope,
    mode: StationsViewMode,
    viewport: StationMapBounds?
): Boolean = shouldLoadFuelResults(contentType, scope) && mode == StationsViewMode.MAP && viewport?.isValid() == true

internal fun shouldLoadChargerMapResults(
    contentType: StationsContentType,
    scope: StationSearchScope,
    mode: StationsViewMode,
    viewport: StationMapBounds?
): Boolean = shouldLoadChargerResults(contentType, scope) && mode == StationsViewMode.MAP && viewport?.isValid() == true

data class ChargerUiState(
    val filter: ChargerFilter = ChargerFilter(), val metadata: ChargerCacheMetadataEntity? = null,
    val refreshing: Boolean = false, val error: String? = null,
    val searchScope: StationSearchScope = StationSearchScope.None,
    val refreshSucceeded: Boolean = false
) { val hasCache: Boolean get() = metadata != null }

data class StationsLocationReading(val fix: StationLocationFix, val requestId: Long)

data class StationsUiState(
    val filter: StationFilter = StationFilter(), val metadata: StationCacheMetadataEntity? = null,
    val isRefreshing: Boolean = false, val refreshError: String? = null,
    val currentLocation: StationCoordinates? = null, val viewMode: StationsViewMode = StationsViewMode.LIST,
    val contentType: StationsContentType = StationsContentType.FUEL,
    val searchScope: StationSearchScope = StationSearchScope.None,
    val showLocationIntro: Boolean = false,
    val locationPermissionRequested: Boolean = false,
    val refreshSucceeded: Boolean = false,
    val locationReading: StationsLocationReading? = null
) {
    val hasCache: Boolean get() = metadata != null
    val isStale: Boolean get() = StationRepository.isStale(metadata)
}
