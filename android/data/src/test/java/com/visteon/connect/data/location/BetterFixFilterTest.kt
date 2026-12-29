package com.visteon.connect.data.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BetterFixFilterTest {

    @Test
    fun firstFixIsAccepted() {
        assertTrue(BetterFixFilter().accept(1_000, 50f, "network"))
    }

    @Test
    fun lessAccurateNetworkFixDoesNotReplaceFreshGps() {
        val f = BetterFixFilter()
        f.accept(1_000, 5f, "gps")
        assertFalse(f.accept(2_000, 800f, "network"))
    }

    @Test
    fun networkFixAcceptedOnceGpsIsStale() {
        val f = BetterFixFilter()
        f.accept(1_000, 5f, "gps")
        assertTrue(f.accept(12_500, 800f, "network"))
    }

    @Test
    fun newerGpsFixWithSlightlyWorseAccuracyIsAccepted() {
        val f = BetterFixFilter()
        f.accept(1_000, 4f, "gps")
        assertTrue(f.accept(2_000, 12f, "gps"))
    }

    @Test
    fun duplicateOrOlderSameProviderFixIsRejected() {
        val f = BetterFixFilter()
        f.accept(5_000, 5f, "gps")
        assertFalse(f.accept(5_000, 5f, "gps"))
        assertFalse(f.accept(4_000, 3f, "gps"))
    }

    @Test
    fun moreAccurateFixIsAcceptedEvenIfSlightlyOlder() {
        val f = BetterFixFilter()
        f.accept(5_000, 900f, "network")
        assertTrue(f.accept(4_500, 6f, "gps"))
    }
}
