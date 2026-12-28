package com.bgr3108.kilonom.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.sources.VectorSource
import org.maplibre.compose.util.MaplibreComposable

/** Fixed-size visual target, not a geographical accuracy indicator. */
@Composable
@MaplibreComposable
internal fun UserLocationLayers(source: VectorSource) {
    CircleLayer("user-location-halo", source, color = const(Color(0xFF90CAF9)), radius = const(14.dp))
    CircleLayer("user-location-marker", source, color = const(Color(0xFF003A8C)), radius = const(9.dp), strokeColor = const(Color.White), strokeWidth = const(3.dp))
    CircleLayer("user-location-center", source, color = const(Color.White), radius = const(2.5.dp))
}
