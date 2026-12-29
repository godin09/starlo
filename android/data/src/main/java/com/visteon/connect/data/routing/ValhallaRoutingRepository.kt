package com.visteon.connect.data.routing

import com.visteon.connect.data.network.baseUrl
import com.visteon.connect.data.network.fetch
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.Route
import com.visteon.connect.domain.repository.RoutingRepository
import com.visteon.connect.domain.repository.ServiceException
import com.visteon.connect.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Real road routing through a Valhalla server (`POST /route`). */
class ValhallaRoutingRepository(
    private val client: OkHttpClient,
    private val settings: SettingsRepository,
) : RoutingRepository {

    override suspend fun route(
        origin: GeoPoint,
        originBearingDeg: Float?,
        destination: GeoPoint,
        alternates: Int,
    ): List<Route> = withContext(Dispatchers.IO) {
        val cfg = settings.settings.first().routing
        val url = baseUrl(cfg.valhallaBaseUrl, "route")
            ?: throw ServiceException("Valhalla URL in Settings is not valid")
        if (cfg.apiKey.isNotBlank()) url.addQueryParameter("api_key", cfg.apiKey.trim())

        val body = buildRequest(origin, originBearingDeg, destination, cfg.costing, alternates).toString()
        val request = Request.Builder()
            .url(url.build())
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        val response = client.fetch(request, "Routing server") { code, errBody ->
            ValhallaParser.parseError(errBody) ?: when (code) {
                401, 403 -> "Routing server rejected the request. Check the API key in Settings"
                429 -> "Routing server rate limit reached. Try again shortly"
                else -> null
            }
        }
        val routes = try {
            ValhallaParser.parseRoutes(response)
        } catch (e: Exception) {
            throw ServiceException("Unexpected response from routing server", e)
        }
        if (routes.isEmpty() || routes.first().geometry.size < 2) throw ServiceException("No route found")
        routes
    }

    companion object {
        internal fun buildRequest(
            origin: GeoPoint,
            originBearingDeg: Float?,
            destination: GeoPoint,
            costing: String,
            alternates: Int,
        ): JsonObject = buildJsonObject {
            putJsonArray("locations") {
                addJsonObject {
                    put("lat", origin.latitude)
                    put("lon", origin.longitude)
                    put("type", "break")
                    // When moving, start in the direction of travel instead of suggesting a U-turn.
                    originBearingDeg?.let {
                        put("heading", it.toInt().mod(360))
                        put("heading_tolerance", 45)
                    }
                }
                addJsonObject {
                    put("lat", destination.latitude)
                    put("lon", destination.longitude)
                    put("type", "break")
                }
            }
            put("costing", costing)
            if (alternates > 0) put("alternates", alternates)
            putJsonObject("directions_options") {
                put("units", "kilometers")
                put("language", "en-US")
            }
        }
    }
}
