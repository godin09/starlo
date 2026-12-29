package com.visteon.connect.data.location

/**
 * Merges fixes from several providers (GPS + network) into one stream, rejecting fixes that are
 * older or much less accurate than the one we already have. Pure logic so it can be unit tested.
 */
internal class BetterFixFilter(private val staleAfterMs: Long = 10_000) {

    private var lastTimeMs: Long = Long.MIN_VALUE
    private var lastAccuracy: Float? = null
    private var lastProvider: String? = null

    /** @param elapsedMs monotonic fix time; [accuracyM] null when unknown. */
    fun accept(elapsedMs: Long, accuracyM: Float?, provider: String): Boolean {
        if (lastTimeMs == Long.MIN_VALUE) return record(elapsedMs, accuracyM, provider)

        val delta = elapsedMs - lastTimeMs
        if (delta > staleAfterMs) return record(elapsedMs, accuracyM, provider) // ours is stale
        if (delta < -staleAfterMs) return false // much older than ours
        if (delta <= 0 && provider == lastProvider) return false // duplicate / out of order

        val prevAcc = lastAccuracy ?: Float.MAX_VALUE
        val acc = accuracyM ?: Float.MAX_VALUE
        val accDelta = acc - prevAcc
        val accept = when {
            accDelta < 0 -> true // more accurate
            delta > 0 && accDelta <= 0f -> true // newer, not worse
            delta > 0 && provider == lastProvider && accDelta <= 200f -> true // newer, same source, slightly worse
            else -> false
        }
        return if (accept) record(elapsedMs, accuracyM, provider) else false
    }

    private fun record(t: Long, acc: Float?, p: String): Boolean {
        lastTimeMs = t
        lastAccuracy = acc
        lastProvider = p
        return true
    }
}
