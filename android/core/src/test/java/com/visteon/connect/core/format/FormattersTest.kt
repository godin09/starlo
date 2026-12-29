package com.visteon.connect.core.format

import com.visteon.connect.domain.model.DistanceUnit.IMPERIAL
import com.visteon.connect.domain.model.DistanceUnit.METRIC
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {

    @Test
    fun speedConversions() {
        assertEquals("km/h", Formatters.speed(10f, METRIC).unit)
        assertEquals("36", Formatters.speed(10f, METRIC).number)
        assertEquals("22", Formatters.speed(10f, IMPERIAL).number)
        assertEquals("0", Formatters.speed(0.4f, METRIC).number)
        assertEquals("—", Formatters.speed(null, METRIC).number)
    }

    @Test
    fun metricDistances() {
        assertEquals("45 m", Formatters.distance(43.0, METRIC).toString())
        assertEquals("450 m", Formatters.distance(447.0, METRIC).toString())
        assertEquals("1.3 km", Formatters.distance(1_250.0, METRIC).toString())
        assertEquals("23 km", Formatters.distance(22_600.0, METRIC).toString())
    }

    @Test
    fun imperialDistances() {
        assertEquals("350 ft", Formatters.distance(100.0, IMPERIAL).toString()) // 328 ft, 50 ft steps above 300
        assertEquals("160 ft", Formatters.distance(50.0, IMPERIAL).toString()) // 164 ft, 10 ft steps
        assertEquals("1.6 mi", Formatters.distance(2_500.0, IMPERIAL).toString())
    }

    @Test
    fun cardinalDirections() {
        assertEquals("N", Formatters.cardinal(0f))
        assertEquals("N", Formatters.cardinal(359f))
        assertEquals("NE", Formatters.cardinal(30f))
        assertEquals("S", Formatters.cardinal(180f))
        assertEquals("W", Formatters.cardinal(-90f))
        assertEquals("—", Formatters.cardinal(null))
    }

    @Test
    fun durations() {
        assertEquals("45 s", Formatters.duration(45.0))
        assertEquals("16 min", Formatters.duration(978.686))
        assertEquals("1 h 05 min", Formatters.duration(3_900.0))
        assertEquals("—", Formatters.duration(-1.0))
    }

    @Test
    fun ages() {
        assertEquals("just now", Formatters.age(500))
        assertEquals("12 s ago", Formatters.age(12_400))
        assertEquals("3 min ago", Formatters.age(190_000))
    }
}
