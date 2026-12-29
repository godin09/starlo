package com.visteon.connect.domain.geo

import com.visteon.connect.domain.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class PolylineTest {

    /** Reference example from Google's polyline algorithm documentation (precision 5). */
    @Test
    fun decodesReferencePolylinePrecision5() {
        val pts = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertEquals(3, pts.size)
        assertPoint(38.5, -120.2, pts[0])
        assertPoint(40.7, -120.95, pts[1])
        assertPoint(43.252, -126.453, pts[2])
    }

    @Test
    fun roundTripsPrecision6() {
        val input = listOf(GeoPoint(52.379189, 4.900303), GeoPoint(52.360012, 4.885201), GeoPoint(-33.868820, 151.209296))
        val decoded = Polyline.decode(Polyline.encode(input, 6), 6)
        input.zip(decoded).forEach { (a, b) -> assertPoint(a.latitude, a.longitude, b) }
    }

    @Test
    fun emptyStringDecodesToEmptyList() {
        assertEquals(0, Polyline.decode("").size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedInputFails() {
        Polyline.decode("_p~iF~ps|U_", precision = 5)
    }

    @Test
    fun haversineDistance() {
        // Amsterdam Centraal -> Dam Square: 667 m north-south, 523 m east-west, about 848 m
        val d = Geo.distanceM(GeoPoint(52.3791, 4.9003), GeoPoint(52.3731, 4.8926))
        assertEquals(840.0, d, 25.0)
    }

    private fun assertPoint(lat: Double, lon: Double, p: GeoPoint) {
        assertEquals(lat, p.latitude, 1e-6)
        assertEquals(lon, p.longitude, 1e-6)
    }
}
