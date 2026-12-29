package com.visteon.connect.bluetooth.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class BackoffTest {
    @Test
    fun backoffDoublesAndCaps() {
        val b = Backoff(baseMs = 1_000, maxMs = 30_000)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), (1..7).map { b.next() })
        assertEquals(7, b.attempt)
        b.reset()
        assertEquals(1_000L, b.next())
    }
}
