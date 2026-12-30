package com.bgr3108.kilonom.ui.screens

import java.text.Normalizer
import java.util.Locale

internal enum class StationBrandSource(val genericIdentifier: String?) {
    MITECO(null), RIPREE("EV")
}

internal data class StationBrand(
    val source: StationBrandSource,
    val commercialName: String,
    val identifier: String,
    val aliases: List<String>,
    val drawableRes: Int? = null
)

internal class StationBrandResolver(brands: List<StationBrand>) {
    private val byAlias = brands.flatMap { brand ->
        brand.aliases.map { (brand.source to normalize(it)) to brand }
    }.groupBy({ it.first }, { it.second })
        .mapValues { (_, matches) -> matches.distinct().singleOrNull() }

    fun resolve(source: StationBrandSource, original: String?): StationBrand? =
        original?.let { byAlias[source to normalize(it)] }

    fun identifier(source: StationBrandSource, original: String?): String? =
        resolve(source, original)?.identifier ?: fallback(source, original)
}

private val whitespace = Regex("[\\p{Z}\\s]+")
private val wordSeparator = Regex("[^\\p{L}\\p{N}]+")

private fun normalize(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFC)
        .replace(whitespace, " ").trim().uppercase(Locale.ROOT)

private fun fallback(source: StationBrandSource, original: String?): String? {
    val words = original.orEmpty().splitToSequence(wordSeparator)
        .filter(String::isNotEmpty).take(4).toList()
    return when (words.size) {
        0 -> source.genericIdentifier
        1 -> words.single().take(7)
        else -> words.joinToString("") { it.take(1) }.uppercase(Locale.ROOT)
    }
}

internal val stationBrands = StationBrandResolver(buildList {
    fun fuel(name: String, identifier: String, vararg aliases: String) =
        add(StationBrand(StationBrandSource.MITECO, name, identifier, aliases.toList()))
    fun charge(name: String, identifier: String, vararg aliases: String) =
        add(StationBrand(StationBrandSource.RIPREE, name, identifier, aliases.toList()))

    // Rótulos documentados por la CNMC (informe IS/DE/010/25, anexos de Canarias)
    // e identidades/renombrados oficiales revisados en 10D.1. No son prefijos.
    // https://www.cnmc.es/sites/default/files/6280410.pdf
    fuel("Repsol", "REPSOL", "REPSOL")
    fuel("BP", "BP", "BP")
    fuel("Galp", "GALP", "GALP")
    fuel("Cepsa", "CEPSA", "CEPSA")
    fuel("Moeve", "MOEVE", "MOEVE")
    fuel("DISA", "DISA", "DISA", "DISA LOS SAUCES", "DISA LOS INDIANOS", "DISA FOMENTO")
    fuel("Shell", "SHELL", "SHELL", "SHELL PUNTALLANA")
    fuel("Tgas", "TGAS", "TGAS", "TGAS GARAFÍA")
    fuel("PCAN", "PCAN", "PCAN", "PCAN LP2 FUENCALIENTE 24,6")
    fuel("Canary Oil", "CANARY", "CANARY OIL", "CANARY OIL, S.L.")
    fuel("Océano", "OCÉANO", "OCÉANO")
    fuel("H2EXAGON", "H2EXAGON", "H2EXAGON")
    fuel("Santana Domínguez", "SANTANA", "SANTANA DOMÍNGUEZ")
    fuel("Plenergy", "PLENERGY", "PLENERGY")
    fuel("Plenoil", "PLENOIL", "PLENOIL")
    fuel("Petroprix", "PETROPRIX", "PETROPRIX")

    // Denominaciones exactas observadas en el seed RIPREE del 23/09/2026.
    // No se asimilan filiales, aplicaciones ni participantes de una sociedad conjunta.
    charge("Endesa X Way", "ENDESA", "ENDESA X WAY, S.L.")
    charge("Iberdrola", "IBER", "IBERDROLA CLIENTES S.A.U")
    charge("Repsol", "REPSOL", "REPSOL SOLUCIONES ENERGÉTICAS SA")
    charge("Charging Together", "CT", "CHARGING TOGETHER SL")
    charge("Etecnic", "ETEC", "Etecnic Movilidad Electrica, SRL")
    charge("EDP", "EDP", "EDP CLIENTES SAU")
    charge("Eranovum", "ERANOVUM", "ERANOVUM E-MOBILITY, S.L.")
    charge("TotalEnergies", "TOTAL", "TotalEnergies Charging Services España, SLU")
    charge("Wenea", "WENEA", "Wenea Services Spain, S.L.")
    charge("Consejo Insular de la Energía de Gran Canaria", "CIEGC", "Consejo Insular de la Energía de Gran Canaria")
    charge("Prio Recharge", "PRIO", "Prio Recharge Sl.")
})
