package com.visteon.connect.navigation.map

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.domain.model.GeoPoint
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** What to draw: the selected route bold in gold, alternatives thin and grey, plus a destination pin. */
@Immutable
data class RouteOverlay(
    val selected: List<GeoPoint>,
    val alternatives: List<List<GeoPoint>> = emptyList(),
    val destination: GeoPoint? = null,
)

/** Camera fit request. Change [key] to trigger a new fit. */
@Immutable
data class CameraFit(
    val points: List<GeoPoint>,
    val key: Int,
    val paddingTop: Dp = 120.dp,
    val paddingBottom: Dp = 120.dp,
    val paddingSide: Dp = 48.dp,
)

/** Route rendering with GeoJSON sources and line/circle layers, placed below map labels. */
internal object RouteLayers {
    private const val SRC_ROUTE = "vc-route"
    private const val SRC_ALT = "vc-route-alt"
    private const val SRC_DEST = "vc-dest"

    fun apply(style: Style, overlay: RouteOverlay?) {
        ensureLayers(style)
        style.getSourceAs<GeoJsonSource>(SRC_ROUTE)?.setGeoJson(lines(overlay?.selected?.let(::listOf).orEmpty()))
        style.getSourceAs<GeoJsonSource>(SRC_ALT)?.setGeoJson(lines(overlay?.alternatives.orEmpty()))
        style.getSourceAs<GeoJsonSource>(SRC_DEST)?.setGeoJson(
            FeatureCollection.fromFeatures(
                listOfNotNull(overlay?.destination?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) }),
            ),
        )
    }

    private fun lines(lines: List<List<GeoPoint>>): FeatureCollection = FeatureCollection.fromFeatures(
        lines.filter { it.size >= 2 }.map { pts ->
            Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.longitude, it.latitude) }))
        },
    )

    private fun ensureLayers(style: Style) {
        if (style.getSource(SRC_ROUTE) != null) return
        style.addSource(GeoJsonSource(SRC_ALT))
        style.addSource(GeoJsonSource(SRC_ROUTE))
        style.addSource(GeoJsonSource(SRC_DEST))

        // Above every road, below the street names. The first symbol layer is not good enough: some styles
        // (OpenFreeMap dark) put water names before the roads, which would hide the route under them.
        val layers = style.layers
        val below = layers.firstOrNull { it is SymbolLayer && it.sourceLayer == "transportation_name" }?.id
            ?: layers.drop(layers.indexOfLast { it is LineLayer } + 1).firstOrNull { it is SymbolLayer }?.id
        fun add(layer: Layer) = if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)

        add(
            LineLayer("vc-alt-line", SRC_ALT).withProperties(
                lineColor(VcColors.TextMuted.toArgb()), lineWidth(5f), lineOpacity(0.8f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        add(
            LineLayer("vc-route-casing", SRC_ROUTE).withProperties(
                lineColor(VcColors.Black.toArgb()), lineWidth(11f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        add(
            LineLayer("vc-route-line", SRC_ROUTE).withProperties(
                lineColor(VcColors.Gold.toArgb()), lineWidth(7f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        // Destination marker drawn above labels so it is never hidden.
        style.addLayer(
            CircleLayer("vc-dest-halo", SRC_DEST).withProperties(
                circleRadius(14f), circleColor(VcColors.Gold.copy(alpha = 0.25f).toArgb()),
            ),
        )
        style.addLayer(
            CircleLayer("vc-dest", SRC_DEST).withProperties(
                circleRadius(7f), circleColor(VcColors.GoldBright.toArgb()),
                circleStrokeColor(VcColors.Black.toArgb()), circleStrokeWidth(3f),
            ),
        )
    }
}
