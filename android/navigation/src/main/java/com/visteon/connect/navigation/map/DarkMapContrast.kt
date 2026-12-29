package com.visteon.connect.navigation.map

import androidx.core.graphics.toColorInt
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.SymbolLayer

/**
 * The OpenFreeMap "dark" style draws minor roads in #181818 on a #0C0C0C background, which is close to
 * invisible on a phone. This raises road and label contrast for that style only; any other style
 * configured in Settings is left exactly as its author designed it. Missing layers are skipped.
 */
internal object DarkMapContrast {
    private val lines = mapOf(
        "highway_path" to "#34363C",
        "highway_minor" to "#4A4D55",
        "highway_major_casing" to "#25272C",
        "highway_major_inner" to "#6B6F79",
        "highway_major_subtle" to "#6B6F79",
        "highway_motorway_casing" to "#25272C",
        "highway_motorway_inner" to "#8A8170",
        "highway_motorway_subtle" to "#8A8170",
        "railway" to "#3A3C42",
        "waterway" to "#24384A",
    )
    private val roadLabels = listOf("highway_name_other", "highway_name_motorway")
    private val placeLabels = listOf(
        "place_other", "place_suburb", "place_village", "place_town", "place_city", "place_city_large", "place_state",
    )

    fun appliesTo(styleUrl: String): Boolean =
        styleUrl.trimEnd('/').equals("https://tiles.openfreemap.org/styles/dark", ignoreCase = true)

    fun apply(style: Style, styleUrl: String) {
        if (!appliesTo(styleUrl)) return
        lines.forEach { (id, color) -> (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(color.toColorInt())) }
        roadLabels.forEach { id -> (style.getLayer(id) as? SymbolLayer)?.setProperties(textColor("#B4B1AA".toColorInt())) }
        placeLabels.forEach { id -> (style.getLayer(id) as? SymbolLayer)?.setProperties(textColor("#C9C5BC".toColorInt())) }
    }
}
