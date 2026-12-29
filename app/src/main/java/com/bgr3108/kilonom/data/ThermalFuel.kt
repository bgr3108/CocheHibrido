package com.bgr3108.kilonom.data

enum class ThermalFuel { GASOLINA, DIESEL, GLP, GNC }

/** Only for legacy data without a fuel field, or as the initial suggestion for a new selection. */
internal fun VehicleType?.defaultThermalFuel(): ThermalFuel? =
    when (this) {
        VehicleType.GASOLINA -> ThermalFuel.GASOLINA
        VehicleType.DIESEL -> ThermalFuel.DIESEL
        else -> null
    }

sealed interface ThermalFuelEdit {
    data object Keep : ThermalFuelEdit
    data object Clear : ThermalFuelEdit
    data class Select(val fuel: ThermalFuel) : ThermalFuelEdit
}

internal fun ThermalFuelEdit.applyTo(previous: ThermalFuel?, samePropulsion: Boolean): ThermalFuel? =
    when (this) {
        ThermalFuelEdit.Keep -> previous.takeIf { samePropulsion }
        ThermalFuelEdit.Clear -> null
        is ThermalFuelEdit.Select -> fuel
    }
