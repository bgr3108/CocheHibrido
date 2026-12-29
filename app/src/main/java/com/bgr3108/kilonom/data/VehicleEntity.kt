package com.bgr3108.kilonom.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persistent snapshot of a configured vehicle.
 *
 * These fields deliberately do not refer back to the bundled catalog: catalog updates must not
 * alter vehicles that users have already configured.
 */
@Entity(tableName = "vehicles")
data class VehicleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    /** Optional catalog provenance. It is deliberately not a foreign key. */
    val catalogId: String? = null,
    val category: VehicleCategory,
    val brand: String,
    val model: String,
    val year: Int?,
    val type: VehicleType?,
    val fuelTankCapacity: Double,
    val batteryCapacity: Double,
    val initialKm: Double,
    val createdAt: Long,
    val preferredThermalFuel: ThermalFuel? = null
)

internal fun VehicleEntity.toVehicle() = Vehicle(
    id = id,
    catalogId = catalogId,
    brand = brand,
    model = model,
    year = year,
    category = category,
    type = type,
    batteryCapacity = batteryCapacity,
    fuelTankCapacity = fuelTankCapacity,
    initialKm = initialKm,
    preferredThermalFuel = preferredThermalFuel
)

internal fun Vehicle.toEntity(
    id: Long = this.id ?: 0,
    createdAt: Long
) = VehicleEntity(
    id = id,
    catalogId = catalogId,
    category = category,
    brand = brand,
    model = model,
    year = year,
    type = type,
    fuelTankCapacity = fuelTankCapacity,
    batteryCapacity = batteryCapacity,
    initialKm = initialKm,
    createdAt = createdAt,
    preferredThermalFuel = preferredThermalFuel.takeUnless { type == VehicleType.ELECTRICO }
)
