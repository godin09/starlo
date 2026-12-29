package com.visteon.connect.domain.geo

import com.visteon.connect.domain.model.GeoPoint
import kotlin.math.roundToLong

/**
 * Encoded polyline codec (Google algorithm). Valhalla uses precision 6 ("polyline6"),
 * most other services precision 5.
 */
object Polyline {

    fun decode(encoded: String, precision: Int = 6): List<GeoPoint> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<GeoPoint>(encoded.length / 4)
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            val (dLat, i1) = readValue(encoded, index)
            val (dLon, i2) = readValue(encoded, i1)
            index = i2
            lat += dLat
            lon += dLon
            out += GeoPoint(lat / factor, lon / factor)
        }
        return out
    }

    fun encode(points: List<GeoPoint>, precision: Int = 6): String {
        val factor = Math.pow(10.0, precision.toDouble())
        val sb = StringBuilder()
        var prevLat = 0L
        var prevLon = 0L
        for (p in points) {
            val lat = (p.latitude * factor).roundToLong()
            val lon = (p.longitude * factor).roundToLong()
            writeValue(sb, lat - prevLat)
            writeValue(sb, lon - prevLon)
            prevLat = lat
            prevLon = lon
        }
        return sb.toString()
    }

    private fun readValue(s: String, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var i = start
        while (true) {
            require(i < s.length) { "Truncated polyline at index $i" }
            val b = s[i++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        val value = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        return value to i
    }

    private fun writeValue(sb: StringBuilder, v: Long) {
        var value = if (v < 0) (v shl 1).inv() else v shl 1
        while (value >= 0x20) {
            sb.append(((0x20 or (value and 0x1f).toInt()) + 63).toChar())
            value = value shr 5
        }
        sb.append((value.toInt() + 63).toChar())
    }
}
