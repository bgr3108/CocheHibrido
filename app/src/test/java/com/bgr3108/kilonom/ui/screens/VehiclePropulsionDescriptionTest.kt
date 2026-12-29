package com.bgr3108.kilonom.ui.screens

import com.bgr3108.kilonom.data.ThermalFuel
import com.bgr3108.kilonom.data.VehicleType
import org.junit.Assert.assertEquals
import org.junit.Test

class VehiclePropulsionDescriptionTest {
    @Test fun describesFuelWithoutDuplicates() {
        assertEquals("Híbrido enchufable · Gasolina", vehiclePropulsionDescription(VehicleType.HIBRIDO_ENCHUFABLE, ThermalFuel.GASOLINA))
        assertEquals("Híbrido enchufable · Diésel", vehiclePropulsionDescription(VehicleType.HIBRIDO_ENCHUFABLE, ThermalFuel.DIESEL))
        assertEquals("Híbrido · Sin especificar", vehiclePropulsionDescription(VehicleType.HIBRIDO, null))
        assertEquals("Gasolina · GLP", vehiclePropulsionDescription(VehicleType.GASOLINA, ThermalFuel.GLP))
        assertEquals("Gasolina · GNC", vehiclePropulsionDescription(VehicleType.GASOLINA, ThermalFuel.GNC))
        assertEquals("Gasolina", vehiclePropulsionDescription(VehicleType.GASOLINA, ThermalFuel.GASOLINA))
        assertEquals("Diésel", vehiclePropulsionDescription(VehicleType.DIESEL, ThermalFuel.DIESEL))
        assertEquals("Eléctrico", vehiclePropulsionDescription(VehicleType.ELECTRICO, null))
        assertEquals("Sin especificar", vehiclePropulsionDescription(null, null))
    }
}
