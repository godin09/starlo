package com.visteon.connect.domain.map

import com.visteon.connect.domain.model.LocationFix
import com.visteon.connect.domain.model.MapSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapStyleTest {

    @Test
    fun keylessUrlIsReturnedUnchanged() {
        val url = "https://tiles.openfreemap.org/styles/dark"
        assertEquals(url, MapStyle.resolveStyleUrl(MapSettings(url, apiKey = "ignored")))
    }

    @Test
    fun keyIsSubstitutedAndEncoded() {
        val s = MapSettings("https://api.maptiler.com/maps/x/style.json?key={key}", apiKey = " a+b/c ")
        assertEquals("https://api.maptiler.com/maps/x/style.json?key=a%2Bb%2Fc", MapStyle.resolveStyleUrl(s))
    }

    @Test
    fun missingKeyForPlaceholderUrlIsNull() {
        assertNull(MapStyle.resolveStyleUrl(MapSettings("https://x.example/style.json?api_key={api_key}", "")))
    }

    @Test
    fun fixAgeIsNeverNegative() {
        val fix = LocationFix(0.0, 0.0, null, null, null, null, "gps", 0, elapsedRealtimeMs = 10_000)
        assertEquals(2_000, fix.ageMs(12_000))
        assertEquals(0, fix.ageMs(9_000))
    }
}
