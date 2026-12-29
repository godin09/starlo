package com.visteon.connect.data.geocoding

import com.visteon.connect.data.network.baseUrl
import com.visteon.connect.data.network.fetch
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.GeocoderProvider
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.repository.GeocodingRepository
import com.visteon.connect.domain.repository.ServiceException
import com.visteon.connect.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

/**
 * Geocoding against the provider configured in Settings (Photon or Nominatim, public or self-hosted).
 * Endpoint and key are read on every call, so Settings changes apply immediately.
 */
class HttpGeocodingRepository(
    private val client: OkHttpClient,
    private val settings: SettingsRepository,
) : GeocodingRepository {

    override suspend fun search(query: String, near: GeoPoint?, limit: Int): List<Place> = withContext(Dispatchers.IO) {
        val cfg = settings.settings.first().geocoder
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val lang = Locale.getDefault().language.ifBlank { "en" }

        val url = when (cfg.provider) {
            GeocoderProvider.PHOTON -> baseUrl(cfg.baseUrl, "api")?.apply {
                addQueryParameter("q", q)
                addQueryParameter("limit", limit.toString())
                // Photon supports only a few languages; others fall back to local names.
                if (lang in setOf("en", "de", "fr", "it")) addQueryParameter("lang", lang)
                near?.let {
                    addQueryParameter("lat", "%.5f".format(Locale.US, it.latitude))
                    addQueryParameter("lon", "%.5f".format(Locale.US, it.longitude))
                }
            }
            GeocoderProvider.NOMINATIM -> baseUrl(cfg.baseUrl, "search")?.apply {
                addQueryParameter("q", q)
                addQueryParameter("format", "jsonv2")
                addQueryParameter("limit", limit.toString())
                addQueryParameter("addressdetails", "0")
                addQueryParameter("accept-language", lang)
                near?.let {
                    // Soft bias: a ~50 km box around the user, not a hard boundary.
                    val d = 0.45
                    addQueryParameter(
                        "viewbox",
                        "%.4f,%.4f,%.4f,%.4f".format(Locale.US, it.longitude - d, it.latitude + d, it.longitude + d, it.latitude - d),
                    )
                }
            }
        } ?: throw ServiceException("Geocoder URL in Settings is not valid")

        if (cfg.apiKey.isNotBlank()) url.addQueryParameter("api_key", cfg.apiKey.trim())

        val body = client.fetch(Request.Builder().url(url.build()).get().build(), "Geocoder") { code, _ ->
            when (code) {
                401, 403 -> "Geocoder rejected the request. Check the API key in Settings"
                429 -> "Geocoder rate limit reached. Try again shortly"
                else -> null
            }
        }
        try {
            when (cfg.provider) {
                GeocoderProvider.PHOTON -> GeocodingParsers.parsePhoton(body)
                GeocoderProvider.NOMINATIM -> GeocodingParsers.parseNominatim(body)
            }
        } catch (e: Exception) {
            throw ServiceException("Unexpected response from geocoder. Is the provider type set correctly?", e)
        }
    }
}
