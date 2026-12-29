package com.bgr3108.kilonom.database

import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bgr3108.kilonom.data.FuelEntry
import com.bgr3108.kilonom.data.FuelType
import com.bgr3108.kilonom.data.ThermalFuel
import com.bgr3108.kilonom.data.Vehicle
import com.bgr3108.kilonom.data.VehiclePreferences
import com.bgr3108.kilonom.data.VehicleType
import com.bgr3108.kilonom.data.toEntity
import com.bgr3108.kilonom.data.toVehicle
import com.bgr3108.kilonom.domain.StatisticsPeriod
import com.bgr3108.kilonom.domain.calculatePeriodSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration15To16Test {
    @Test
    fun restoredVersion15DatabasePreservesPersonalData(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backup = File.createTempFile("vehicle-v15-", ".db", context.cacheDir)
        val restored = context.getDatabasePath(backup.name)
        try {
            val cases = listOf(
                VehicleType.GASOLINA to ThermalFuel.GASOLINA,
                VehicleType.DIESEL to ThermalFuel.DIESEL,
                VehicleType.HIBRIDO to null,
                VehicleType.HIBRIDO_ENCHUFABLE to null,
                null to null,
                VehicleType.ELECTRICO to null
            )
            val entries = listOf(
                FuelEntry(4, 2000, 20.0, 7.0, FuelType.ELECTRICO, 1600.0, false,
                    electricChargeStartPercentage = 20.0, electricChargeEndPercentage = 80.0, vehicleId = 4),
                FuelEntry(3, 1000, 25.0, 40.0, FuelType.GASOLINA, 1500.0, vehicleId = 4)
            )
            SQLiteDatabase.openOrCreateDatabase(backup, null).use { old ->
                // Frozen DDL and identity hash from the exported v15 schema.
                old.execSQL("CREATE TABLE IF NOT EXISTS `car` (`id` INTEGER NOT NULL, `marca` TEXT NOT NULL, `modelo` TEXT NOT NULL, `matricula` TEXT NOT NULL, `kmActuales` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                old.execSQL("CREATE TABLE IF NOT EXISTS `fuel_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fecha` INTEGER NOT NULL, `cantidad` REAL NOT NULL, `precio` REAL NOT NULL, `tipo` TEXT NOT NULL, `km` REAL NOT NULL, `fullTank` INTEGER NOT NULL, `fuelLevelAfter` REAL, `electricChargeStartPercentage` REAL, `electricChargeEndPercentage` REAL, `vehicleId` INTEGER NOT NULL, FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                old.execSQL("CREATE INDEX IF NOT EXISTS `index_fuel_entries_vehicleId_fecha` ON `fuel_entries` (`vehicleId`, `fecha`)")
                old.execSQL("CREATE TABLE IF NOT EXISTS `vehicles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `catalogId` TEXT, `category` TEXT NOT NULL, `brand` TEXT NOT NULL, `model` TEXT NOT NULL, `year` INTEGER, `type` TEXT, `fuelTankCapacity` REAL NOT NULL, `batteryCapacity` REAL NOT NULL, `initialKm` REAL NOT NULL, `createdAt` INTEGER NOT NULL)")
                old.execSQL("CREATE TABLE IF NOT EXISTS `maintenance_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, `type` TEXT NOT NULL, `tyrePosition` TEXT, `customName` TEXT, `trackingKey` TEXT NOT NULL, `nextDueKm` INTEGER, `nextDueDate` INTEGER, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `intervalKm` INTEGER, `intervalTimeValue` INTEGER, `intervalTimeUnit` TEXT, `reminderLeadKm` INTEGER NOT NULL DEFAULT 1000, `reminderLeadDays` INTEGER NOT NULL DEFAULT 30, FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                old.execSQL("CREATE INDEX IF NOT EXISTS `index_maintenance_items_vehicleId` ON `maintenance_items` (`vehicleId`)")
                old.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_maintenance_items_vehicleId_trackingKey` ON `maintenance_items` (`vehicleId`, `trackingKey`)")
                old.execSQL("CREATE TABLE IF NOT EXISTS `maintenance_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `itemId` INTEGER NOT NULL, `performedDate` INTEGER, `odometerKm` INTEGER, `cost` REAL, `notes` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, FOREIGN KEY(`itemId`) REFERENCES `maintenance_items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                old.execSQL("CREATE INDEX IF NOT EXISTS `index_maintenance_records_itemId_performedDate` ON `maintenance_records` (`itemId`, `performedDate`)")
                old.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
                old.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '059b8580309155f26f527533568ac526')")
                cases.forEachIndexed { index, (type, _) ->
                    old.execSQL("INSERT INTO vehicles VALUES (?, ?, 'COCHE', 'Prueba', 'Modelo', 2025, ?, 40.0, 19.7, 1200.0, 123)",
                        arrayOf<Any?>(index + 1, if (index == 3) "fixture-catalog-id" else null, type?.name))
                }
                old.execSQL("INSERT INTO fuel_entries VALUES(3, 1000, 25.0, 40.0, 'GASOLINA', 1500.0, 1, NULL, NULL, NULL, 4)")
                old.execSQL("INSERT INTO fuel_entries VALUES(4, 2000, 20.0, 7.0, 'ELECTRICO', 1600.0, 0, NULL, 20.0, 80.0, 4)")
                old.execSQL("INSERT INTO maintenance_items VALUES(5, 4, 'OIL_AND_FILTER', NULL, NULL, 'OIL_AND_FILTER', NULL, NULL, 1, 2, NULL, NULL, NULL, 1000, 30)")
                old.execSQL("INSERT INTO maintenance_records VALUES(9, 5, 2000, 1600, 42.0, 'Synthetic', 3, 4)")
                old.version = 15
            }
            restored.parentFile?.mkdirs()
            backup.copyTo(restored)
            val database = Room.databaseBuilder(context, HybridCarDatabase::class.java, restored.name)
                .addMigrations(HybridCarDatabase.MIGRATION_15_16)
                .build()
            try {
                cases.forEachIndexed { index, (type, fuel) ->
                    val id = index + 1L
                    val snapshot = requireNotNull(database.vehicleDao().getVehicle(id))
                    val vehicle = snapshot.toVehicle()
                    assertEquals(type, vehicle.type)
                    assertEquals(fuel, vehicle.preferredThermalFuel)
                    assertEquals(if (id == 4L) "fixture-catalog-id" else null, vehicle.catalogId)
                    assertEquals("Modelo", vehicle.model)
                    assertEquals(1200.0, vehicle.initialKm, 0.0)
                    assertEquals(snapshot, vehicle.toEntity(createdAt = 123))
                }
                val actualEntries = database.fuelEntryDao().observeEntries(4).first()
                assertEquals(entries, actualEntries)
                assertEquals(calculatePeriodSummary(entries, StatisticsPeriod.All),
                    calculatePeriodSummary(actualEntries, StatisticsPeriod.All))
                database.openHelper.writableDatabase.query(
                    "SELECT m.vehicleId, r.id, r.odometerKm, r.cost, r.notes FROM maintenance_items m JOIN maintenance_records r ON m.id = r.itemId"
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(4L, cursor.getLong(0))
                    assertEquals(9L, cursor.getLong(1))
                    assertEquals(1600L, cursor.getLong(2))
                    assertEquals(42.0, cursor.getDouble(3), 0.0)
                    assertEquals("Synthetic", cursor.getString(4))
                    assertFalse(cursor.moveToNext())
                }
                for (fuel in listOf(ThermalFuel.GLP, ThermalFuel.GNC)) {
                    val draft = Vehicle(type = VehicleType.HIBRIDO, preferredThermalFuel = fuel)
                    val id = database.vehicleDao().insert(draft.toEntity(createdAt = 456))
                    assertEquals(fuel, database.vehicleDao().getVehicle(id)?.toVehicle()?.preferredThermalFuel)
                }
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(restored.name)
            backup.delete()
        }
    }

    @Test
    fun legacyPreferencesRestoreWithoutCatalogAndPreserveExplicitFuel(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("vehicle-prefs-", ".preferences_pb", context.cacheDir)
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
            val preferences = VehiclePreferences(store)
            val typeKey = stringPreferencesKey("type")
            for ((type, expected) in listOf(
                "GASOLINA" to ThermalFuel.GASOLINA, "DIESEL" to ThermalFuel.DIESEL,
                "HEV" to null, "HIBRIDO_ENCHUFABLE" to null, "ELECTRICO" to null, "unknown" to null
            )) {
                store.edit { it[typeKey] = type }
                assertEquals(expected, preferences.loadVehicle().toEntity(createdAt = 1).preferredThermalFuel)
            }
            preferences.saveVehicle(Vehicle(type = VehicleType.HIBRIDO, preferredThermalFuel = ThermalFuel.GLP))
            assertEquals(ThermalFuel.GLP, preferences.loadVehicle().preferredThermalFuel)
            preferences.saveVehicle(Vehicle(type = VehicleType.GASOLINA))
            assertNull(VehiclePreferences(store).loadVehicle().toEntity(createdAt = 1).preferredThermalFuel)
            preferences.saveVehicle(Vehicle(type = VehicleType.ELECTRICO))
            assertNull(preferences.loadVehicle().preferredThermalFuel)
        } finally {
            job.cancelAndJoin()
            file.delete()
        }
    }
}
