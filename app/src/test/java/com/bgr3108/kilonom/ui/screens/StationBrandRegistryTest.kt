package com.bgr3108.kilonom.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StationBrandRegistryTest {
    private val fuel = StationBrandSource.MITECO
    private val charge = StationBrandSource.RIPREE

    @Test fun exactAliasesNormalizeUnicodeCaseAndSpaces() {
        assertEquals("ENDESA", stationBrands.identifier(charge, "  Endesa\u00a0 X Way,\tS.L. "))
        assertEquals("TGAS", stationBrands.identifier(fuel, "tgas garafi\u0301a"))
        assertEquals("REPSOL", stationBrands.identifier(charge, "REPSOL SOLUCIONES ENERGÉTICAS SA"))
        assertEquals("SHELL", stationBrands.identifier(fuel, "SHELL PUNTALLANA"))
        assertEquals("DISA", stationBrands.identifier(fuel, "DISA LOS SAUCES"))
        assertNull(stationBrands.resolve(charge, "ENDESA X WAY SL"))
    }

    @Test fun unknownNamesFallBackWithoutFuzzyMatching() {
        assertNull(stationBrands.resolve(fuel, "REPSOL TALLERES"))
        assertEquals("RT", stationBrands.identifier(fuel, "REPSOL TALLERES"))
        assertEquals("EV", stationBrands.identifier(charge, null))
        assertNull(stationBrands.identifier(fuel, "—"))
    }

    @Test fun sourcesAndCommercialBrandsRemainSeparate() {
        assertNull(stationBrands.resolve(charge, "REPSOL"))
        assertNull(stationBrands.resolve(fuel, "REPSOL SOLUCIONES ENERGÉTICAS SA"))
        assertEquals("CT", stationBrands.identifier(charge, "CHARGING TOGETHER SL"))
        assertEquals("CEPSA", stationBrands.identifier(fuel, "CEPSA"))
        assertEquals("MOEVE", stationBrands.identifier(fuel, "MOEVE"))
        assertNull(stationBrands.resolve(charge, "ENDESA X WAY, S.L.")?.drawableRes)
    }

    @Test fun ambiguousAliasesDoNotResolveButOtherSourceIsUnaffected() {
        val resolver = StationBrandResolver(listOf(
            StationBrand(fuel, "Uno", "UNO", listOf("Red Norte")),
            StationBrand(fuel, "Dos", "DOS", listOf(" red  norte ")),
            StationBrand(charge, "Tres", "TRES", listOf("Red Norte"))
        ))
        assertNull(resolver.resolve(fuel, "RED NORTE"))
        assertEquals("RN", resolver.identifier(fuel, "RED NORTE"))
        assertEquals("TRES", resolver.identifier(charge, "RED NORTE"))
    }
}
