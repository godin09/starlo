package com.visteon.connect.bluetooth.ble

import com.visteon.connect.domain.protocol.PiProtocol
import com.visteon.connect.domain.protocol.PiProtocol.MessageType

/**
 * Scheduling for writes to the Pi (BLE_PROTOCOL.md: "Keep long route sends paced and interleave fresh
 * position/navigation updates; don't queue unbounded stale messages").
 *
 * - Position and navigation: at most one pending message per type; a newer one replaces an unsent
 *   older one. A started message is always finished, so its fragments stay contiguous.
 * - Route: one transfer at a time; a new route replaces the one in progress (the Pi drops the
 *   abandoned partial assembly after 60 s).
 * - Between route fragments, any pending position/navigation message goes first, so the Pi's
 *   5-second freshness never lapses during a long route transfer.
 *
 * Message IDs are uint32, monotonic and never reused while a message is pending.
 * Not thread-safe: the repository calls it from one coroutine (guarded by a lock).
 */
internal class PiSendQueue(initialMessageId: Long, private val payloadSize: () -> Int) {

    sealed interface Work {
        val packet: ByteArray
        val type: MessageType

        /** One fragment of a position or navigation message. [last] marks the final fragment. */
        data class Realtime(override val type: MessageType, override val packet: ByteArray, val index: Int, val count: Int, val json: String) : Work {
            val last get() = index == count - 1
        }

        /** One fragment of the route transfer. */
        data class RouteFragment(override val packet: ByteArray, val routeId: String, val index: Int, val count: Int, val sourceJson:String = "") : Work {
            override val type get() = MessageType.ROUTE
            val last get() = index == count - 1
        }
    }

    private var nextId = initialMessageId and 0xFFFF_FFFFL
    private val pendingRealtime = LinkedHashMap<MessageType, String>()
    private var inFlight: ArrayDeque<Work.Realtime> = ArrayDeque()
    private var route: RouteTransfer? = null

    private class RouteTransfer(val routeId: String, val json: String, val packets: List<ByteArray>) {
        var next = 0
    }

    val routeProgress: Pair<Int, Int>? get() = route?.let { it.next to it.packets.size }
    val routeId: String? get() = route?.routeId
    val isEmpty get() = pendingRealtime.isEmpty() && inFlight.isEmpty() && route == null

    fun offerRealtime(type: MessageType, json: String) {
        require(type != MessageType.ROUTE)
        pendingRealtime.remove(type) // re-insert so the oldest type goes first (fair alternation)
        pendingRealtime[type] = json
    }

    fun offerRoute(routeId: String, json: String) {
        route = RouteTransfer(routeId, json, PiProtocol.encode(MessageType.ROUTE, takeId(), json.toByteArray(Charsets.UTF_8), payloadSize()))
    }

    /** Restart the current route from scratch with a new message ID (after a failed write). */
    fun restartRoute() {
        route?.let { offerRoute(it.routeId, it.json) }
    }

    /** Drop the in-progress realtime message (after a failed write); the next tick brings fresh data. */
    fun abandonRealtime() {
        inFlight.clear()
    }

    fun clear() {
        pendingRealtime.clear()
        inFlight.clear()
        route = null
    }

    /** Next packet to write, or null if idle. */
    fun next(): Work? {
        inFlight.removeFirstOrNull()?.let { return it }
        val type = pendingRealtime.keys.firstOrNull()
        if (type != null) {
            val json = pendingRealtime.remove(type)!!
            val packets = PiProtocol.encode(type, takeId(), json.toByteArray(Charsets.UTF_8), payloadSize())
            packets.forEachIndexed { i, p -> inFlight.addLast(Work.Realtime(type, p, i, packets.size, json)) }
            return inFlight.removeFirst()
        }
        val r = route ?: return null
        val i = r.next++
        val work = Work.RouteFragment(r.packets[i], r.routeId, i, r.packets.size,r.json)
        if (r.next >= r.packets.size) route = null
        return work
    }

    private fun takeId(): Long {
        val id = nextId
        nextId = (nextId + 1) and 0xFFFF_FFFFL
        return id
    }
}
