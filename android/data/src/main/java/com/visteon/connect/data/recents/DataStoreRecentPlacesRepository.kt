package com.visteon.connect.data.recents

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.repository.RecentPlacesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException

private val Context.recentsStore: DataStore<Preferences> by preferencesDataStore(name = "recent_places")

/** Last [MAX] chosen destinations, newest first, stored on the device only. */
class DataStoreRecentPlacesRepository(context: Context) : RecentPlacesRepository {

    private val store = context.applicationContext.recentsStore
    private val key = stringPreferencesKey("recents_json")

    override val recents: Flow<List<Place>> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> prefs[key]?.let(RecentsCodec::decode).orEmpty() }

    override suspend fun add(place: Place) {
        store.edit { prefs ->
            val current = prefs[key]?.let(RecentsCodec::decode).orEmpty()
            prefs[key] = RecentsCodec.encode(RecentsCodec.merge(current, place, MAX))
        }
    }

    override suspend fun clear() {
        store.edit { it.remove(key) }
    }

    companion object {
        const val MAX = 8
    }
}

internal object RecentsCodec {

    /** Newest first; same id or essentially the same spot (< ~20 m) replaces the old entry. */
    fun merge(current: List<Place>, place: Place, max: Int): List<Place> =
        (listOf(place) + current.filterNot { it.id == place.id || near(it.point, place.point) }).take(max)

    private fun near(a: GeoPoint, b: GeoPoint) =
        kotlin.math.abs(a.latitude - b.latitude) < 0.0002 && kotlin.math.abs(a.longitude - b.longitude) < 0.0002

    fun encode(places: List<Place>): String = buildJsonArray {
        places.forEach { p ->
            add(
                buildJsonObject {
                    put("id", p.id)
                    put("name", p.name)
                    put("address", p.address)
                    put("lat", p.point.latitude)
                    put("lon", p.point.longitude)
                    p.category?.let { put("category", it) }
                },
            )
        }
    }.toString()

    fun decode(json: String): List<Place> = runCatching {
        (Json.parseToJsonElement(json) as JsonArray).mapNotNull { e ->
            val o = e.jsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            fun d(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull
            Place(
                id = s("id") ?: return@mapNotNull null,
                name = s("name") ?: return@mapNotNull null,
                address = s("address").orEmpty(),
                point = GeoPoint(d("lat") ?: return@mapNotNull null, d("lon") ?: return@mapNotNull null),
                category = s("category"),
            )
        }
    }.getOrDefault(emptyList())
}
