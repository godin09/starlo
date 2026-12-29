package com.visteon.connect.data.geocoding

import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.Place
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Tolerant parsers: unknown fields are ignored, and malformed entries are skipped, not fatal. */
internal object GeocodingParsers {

    /** Photon (komoot) GeoJSON FeatureCollection. */
    fun parsePhoton(body: String): List<Place> {
        val features = Json.parseToJsonElement(body).jsonObject["features"] as? JsonArray ?: return emptyList()
        return features.mapNotNull { f ->
            runCatching {
                val obj = f.jsonObject
                val coords = obj["geometry"]!!.jsonObject["coordinates"]!!.jsonArray
                val lon = coords[0].jsonPrimitive.doubleOrNull ?: return@runCatching null
                val lat = coords[1].jsonPrimitive.doubleOrNull ?: return@runCatching null
                val p = obj["properties"]?.jsonObject ?: JsonObject(emptyMap())
                val street = listOfNotNull(p.str("street"), p.str("housenumber")).joinToString(" ").ifBlank { null }
                val name = p.str("name") ?: street ?: p.str("city") ?: return@runCatching null
                val address = listOfNotNull(street, p.str("district"), p.str("city"), p.str("state"), p.str("country"))
                    .filter { !it.equals(name, ignoreCase = true) }
                    .distinct()
                    .joinToString(", ")
                Place(
                    id = "osm:${p.str("osm_type") ?: "?"}:${p.str("osm_id") ?: "$lat,$lon"}",
                    name = name,
                    address = address,
                    point = GeoPoint(lat, lon),
                    category = p.str("osm_value")?.replace('_', ' '),
                )
            }.getOrNull()
        }
    }

    /** Nominatim `format=jsonv2` array. */
    fun parseNominatim(body: String): List<Place> {
        val items = Json.parseToJsonElement(body) as? JsonArray ?: return emptyList()
        return items.mapNotNull { e ->
            runCatching {
                val o = e.jsonObject
                val lat = o.str("lat")?.toDoubleOrNull() ?: return@runCatching null
                val lon = o.str("lon")?.toDoubleOrNull() ?: return@runCatching null
                val display = o.str("display_name").orEmpty()
                val name = o.str("name")?.ifBlank { null } ?: display.substringBefore(',').trim()
                val address = display.split(',').map { it.trim() }
                    .filter { it.isNotEmpty() && !it.equals(name, ignoreCase = true) }
                    .joinToString(", ")
                val osmType = o.str("osm_type")?.firstOrNull()?.uppercaseChar() ?: '?'
                Place(
                    id = "osm:$osmType:${o.str("osm_id") ?: "$lat,$lon"}",
                    name = name,
                    address = address,
                    point = GeoPoint(lat, lon),
                    category = o.str("type")?.replace('_', ' '),
                )
            }.getOrNull()
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
}
