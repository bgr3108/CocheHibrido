package com.bgr3108.kilonom.viewmodel

import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.viewModelFactory

object AppViewModelProvider {

    val Factory = viewModelFactory {

        initializer {
            CarViewModel(
                hybridCarApplication().container.carRepository
            )
        }

        initializer {
            FuelEntryViewModel(
                hybridCarApplication().container.fuelRepository,
                hybridCarApplication().container.vehicleRepository
            )
        }

        initializer {
            HomeViewModel(
                hybridCarApplication().container.fuelRepository,
                hybridCarApplication().container.vehicleRepository
            )
        }

        initializer {
            PeriodSummaryViewModel(
                hybridCarApplication().container.fuelRepository,
                hybridCarApplication().container.vehicleRepository,
                createSavedStateHandle()
            )
        }

        initializer {
            MyVehiclesViewModel(
                hybridCarApplication().container.vehicleRepository
            )
        }

        initializer {
            MaintenanceViewModel(
                hybridCarApplication().container.maintenanceRepository,
                hybridCarApplication().container.vehicleRepository
            )
        }

        initializer {
            StationsViewModel(
                hybridCarApplication().container.stationRepository,
                hybridCarApplication().container.chargerRepository,
                hybridCarApplication().container.stationPreferences,
                savedStateHandle = createSavedStateHandle(),
                vehicleState = hybridCarApplication().container.vehicleRepository.loadState
            )
        }

        initializer {
            VehicleCatalogUpdateViewModel(
                hybridCarApplication().container.vehicleCatalogUpdateCoordinator
            )
        }

    }
}
