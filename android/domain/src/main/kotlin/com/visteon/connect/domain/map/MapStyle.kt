package com.visteon.connect.domain.map

import com.visteon.connect.domain.model.MapSettings

object MapStyle {
    private val placeholders = listOf("{key}", "{api_key}", "{apiKey}")

    /**
     * Builds the style URL to load. Providers that need a key (MapTiler, Stadia, …) are configured
     * with a placeholder such as `https://api.maptiler.com/maps/streets-v2-dark/style.json?key={key}`;
     * the key is substituted here so it never needs to be pasted into the URL field itself.
     *
     * Returns null if the URL needs a key and none is configured.
     */
    fun resolveStyleUrl(settings: MapSettings): String? {
        val url = settings.styleUrl.trim()
        val key = settings.apiKey.trim()
        val placeholder = placeholders.firstOrNull { url.contains(it) } ?: return url
        if (key.isEmpty()) return null
        return url.replace(placeholder, java.net.URLEncoder.encode(key, "UTF-8")) // Charset overload needs Android API 33
    }
}
