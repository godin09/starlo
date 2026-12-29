package com.visteon.connect.bluetooth.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GattSecurityTest {
    @Test
    fun authenticationAndEncryptionFailuresStopRetrying() =
        listOf(0x05, 0x06, 0x0F, 0x89).forEach { assertTrue("$it", GattClient.isSecurityFailure(it)) }

    /** 0x08 is the Pi's pending allow-list check (or a timeout), 19 a normal disconnect, 133 a generic error. */
    @Test
    fun transientFailuresStillRetry() =
        listOf(null, 0, 0x08, 19, 22, 62, 133).forEach { assertFalse("$it", GattClient.isSecurityFailure(it)) }
}
