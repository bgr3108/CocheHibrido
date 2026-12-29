package com.bgr3108.kilonom.stations

import com.bgr3108.kilonom.data.ThermalFuel
import com.bgr3108.kilonom.data.VehicleLoadState
import com.bgr3108.kilonom.data.VehicleType

enum class StationFuelOrigin { AUTOMATIC, MANUAL, LEGACY }

data class StationFuelPreference(
    val fuel: StationFuelType,
    val origin: StationFuelOrigin
)

internal fun restoredFuelPreference(fuel: String?, origin: String?): StationFuelPreference? {
    val product = StationFuelType.entries.firstOrNull { it.name == fuel } ?: return null
    val source = StationFuelOrigin.entries.firstOrNull { it.name == origin } ?: StationFuelOrigin.LEGACY
    return StationFuelPreference(product, source)
}

enum class VehicleStationFuelStatus { PENDING, AVAILABLE, GNC_UNAVAILABLE, NO_SUGGESTION }

internal data class VehicleStationFuel(val product: StationFuelType?, val status: VehicleStationFuelStatus)

internal fun VehicleLoadState.stationFuel(): VehicleStationFuel {
    if (this is VehicleLoadState.Loading || this is VehicleLoadState.Error) {
        return VehicleStationFuel(null, VehicleStationFuelStatus.PENDING)
    }
    val vehicle = (this as? VehicleLoadState.Ready)?.vehicle
    return when (vehicle?.preferredThermalFuel.takeUnless { vehicle?.type == VehicleType.ELECTRICO }) {
        ThermalFuel.GASOLINA -> VehicleStationFuel(StationFuelType.GASOLINE_95, VehicleStationFuelStatus.AVAILABLE)
        ThermalFuel.DIESEL -> VehicleStationFuel(StationFuelType.DIESEL, VehicleStationFuelStatus.AVAILABLE)
        ThermalFuel.GLP -> VehicleStationFuel(StationFuelType.GLP, VehicleStationFuelStatus.AVAILABLE)
        ThermalFuel.GNC -> VehicleStationFuel(null, VehicleStationFuelStatus.GNC_UNAVAILABLE)
        null -> VehicleStationFuel(null, VehicleStationFuelStatus.NO_SUGGESTION)
    }
}

internal fun StationFuelPreference.followVehicle(vehicle: VehicleStationFuel): StationFuelPreference =
    if (origin == StationFuelOrigin.AUTOMATIC && vehicle.product != null) copy(fuel = vehicle.product) else this
