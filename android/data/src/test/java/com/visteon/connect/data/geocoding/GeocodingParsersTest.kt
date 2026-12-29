package com.visteon.connect.data.geocoding

import com.visteon.connect.data.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real responses for "Brandenburger Tor" from public Photon and Nominatim instances. */
class GeocodingParsersTest {

    @Test
    fun photon() {
        val places = GeocodingParsers.parsePhoton(Fixtures.read("photon_search.json"))
        assertEquals(3, places.size)
        assertTrue(places.all { it.name == "Brandenburger Tor" })
        assertEquals("osm:N:3862767512", places[0].id)
        assertEquals("Unter den Linden, Mitte, Berlin, Germany", places[0].address)
        assertEquals("station", places[0].category)
        assertEquals(52.5166047, places[0].point.latitude, 1e-7)
        assertEquals(13.3809897, places[0].point.longitude, 1e-7)
        // Third hit is a different building of the same name in Potsdam
        assertEquals("Brandenburger Straße, Historische Innenstadt, Potsdam, Brandenburg, Germany", places[2].address)
    }

    @Test
    fun nominatim() {
        val places = GeocodingParsers.parseNominatim(Fixtures.read("nominatim_search.json"))
        assertEquals(3, places.size)
        assertEquals("osm:W:518071791", places[0].id)
        assertEquals("Brandenburger Tor", places[0].name)
        assertEquals(52.5162699, places[0].point.latitude, 1e-7)
        assertTrue(places[0].address.contains("Berlin"))
        assertTrue(!places[0].address.startsWith("Brandenburger Tor"))
    }

    @Test
    fun malformedEntriesAreSkipped() {
        val body = """{"features":[{"geometry":{"coordinates":[]}},{"geometry":{"coordinates":[13.4,52.5]},"properties":{"name":"Ok","osm_type":"N","osm_id":1}}]}"""
        val places = GeocodingParsers.parsePhoton(body)
        assertEquals(listOf("Ok"), places.map { it.name })
    }

    @Test
    fun emptyResults() {
        assertEquals(0, GeocodingParsers.parsePhoton("""{"type":"FeatureCollection","features":[]}""").size)
        assertEquals(0, GeocodingParsers.parseNominatim("[]").size)
    }
}
