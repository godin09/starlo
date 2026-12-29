package com.visteon.connect.bluetooth.ble


/** Exponential backoff for reconnect attempts: 1 s, 2 s, 4 s … capped. */
class Backoff(private val baseMs: Long = 1_000, private val maxMs: Long = 30_000) {
    var attempt = 0
        private set

    fun next(): Long {
        val delay = (baseMs shl attempt.coerceAtMost(16)).coerceAtMost(maxMs)
        attempt++
        return delay
    }

    fun reset() {
        attempt = 0
    }
}
