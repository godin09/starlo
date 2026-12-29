package com.visteon.connect.bluetooth.ble

import com.visteon.connect.domain.protocol.PiProtocol
import com.visteon.connect.domain.protocol.PiProtocol.MessageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiSendQueueTest {

    private fun id(p: ByteArray) = (p[2].toLong() and 0xFF) or ((p[3].toLong() and 0xFF) shl 8) or
        ((p[4].toLong() and 0xFF) shl 16) or ((p[5].toLong() and 0xFF) shl 24)

    private fun drain(q: PiSendQueue) = generateSequence { q.next() }.toList()

    private val bigRoute = PiProtocol.route("r1", "?".repeat(2000) + "AA")

    @Test
    fun newerRealtimeReplacesUnsentOlder() {
        val q = PiSendQueue(1) { 232 }
        q.offerRealtime(MessageType.POSITION, """{"p":1}""")
        q.offerRealtime(MessageType.POSITION, """{"p":2}""")
        val w = drain(q)
        assertEquals(1, w.size)
        assertEquals("""{"p":2}""", (w.single() as PiSendQueue.Work.Realtime).json)
    }

    @Test
    fun realtimeJumpsAheadOfRouteFragmentsAndRouteCompletes() {
        val q = PiSendQueue(10) { 232 }
        q.offerRoute("r1", bigRoute)
        val total = q.routeProgress!!.second
        val first = q.next() as PiSendQueue.Work.RouteFragment
        assertEquals(0, first.index)
        q.offerRealtime(MessageType.POSITION, """{"pos":1}""")
        q.offerRealtime(MessageType.NAVIGATION, """{"nav":1}""")
        val order = drain(q).map { it.type }
        assertEquals(listOf(MessageType.POSITION, MessageType.NAVIGATION), order.take(2))
        assertEquals(total - 1, order.count { it == MessageType.ROUTE })
        assertTrue(q.isEmpty)
    }

    @Test
    fun startedMultiFragmentMessageIsFinishedBeforeAnythingElse() {
        val q = PiSendQueue(1) { 8 } // MTU 23: a position is many fragments
        q.offerRealtime(MessageType.POSITION, "{\"version\":1,\"type\":\"position\",\"x\":12345}")
        val firstFrag = q.next() as PiSendQueue.Work.Realtime
        q.offerRealtime(MessageType.NAVIGATION, """{"n":1}""")
        val rest = generateSequence { q.next() }.takeWhile { it.type == MessageType.POSITION }.toList()
        assertEquals(firstFrag.count - 1, rest.size)
        assertTrue((rest.last() as PiSendQueue.Work.Realtime).last)
        assertTrue(rest.all { id(it.packet) == id(firstFrag.packet) })
    }

    @Test
    fun newRouteReplacesTransferInProgressWithNewId() {
        val q = PiSendQueue(1) { 232 }
        q.offerRoute("r1", bigRoute)
        val a = q.next()!!
        q.offerRoute("r2", PiProtocol.route("r2", "??AA"))
        val b = q.next() as PiSendQueue.Work.RouteFragment
        assertEquals("r2", b.routeId)
        assertEquals(0, b.index)
        assertTrue(id(a.packet) != id(b.packet))
        assertNull(q.next())
    }

    @Test
    fun restartAfterFailureUsesFreshMessageId() {
        val q = PiSendQueue(1) { 232 }
        q.offerRoute("r1", bigRoute)
        val a = q.next()!!
        q.restartRoute()
        val b = q.next() as PiSendQueue.Work.RouteFragment
        assertEquals(0, b.index)
        assertTrue(id(a.packet) != id(b.packet))
    }

    @Test
    fun messageIdsWrapAtUint32() {
        val q = PiSendQueue(0xFFFF_FFFFL) { 232 }
        q.offerRealtime(MessageType.POSITION, "{}")
        q.offerRealtime(MessageType.NAVIGATION, "{}")
        val ids = drain(q).map { id(it.packet) }
        assertEquals(listOf(0xFFFF_FFFFL, 0L), ids)
    }

    @Test
    fun interleavedStreamsReassembleIndependentlyPerCharacteristic() {
        val q = PiSendQueue(7) { PiProtocol.payloadSizeForMtu(185) }
        val receivers = MessageType.entries.associateWith { PiReceiver() }
        val got = mutableListOf<String>()
        q.offerRoute("r1", bigRoute)
        q.next()?.let { receivers.getValue(it.type).feed(it.packet)?.let(got::add) } // route transfer underway
        q.offerRealtime(MessageType.POSITION, """{"p":1}""")
        q.offerRealtime(MessageType.NAVIGATION, """{"n":1}""")
        drain(q).forEach { w -> receivers.getValue(w.type).feed(w.packet)?.let(got::add) }
        assertEquals(listOf("""{"p":1}""", """{"n":1}""", bigRoute), got)
    }
}

/** Minimal in-order reassembler for queue tests (full Pi-faithful decoding is tested in :domain). */
internal class PiReceiver {
    private val parts = sortedMapOf<Int, ByteArray>()
    private var id = -1L
    fun feed(p: ByteArray): String? {
        val pid = (p[2].toLong() and 0xFF) or ((p[3].toLong() and 0xFF) shl 8) or ((p[4].toLong() and 0xFF) shl 16) or ((p[5].toLong() and 0xFF) shl 24)
        if (pid != id) { parts.clear(); id = pid }
        val index = (p[6].toInt() and 0xFF) or ((p[7].toInt() and 0xFF) shl 8)
        val count = (p[8].toInt() and 0xFF) or ((p[9].toInt() and 0xFF) shl 8)
        parts[index] = p.copyOfRange(12, p.size)
        if (parts.size != count) return null
        return parts.values.fold(ByteArray(0)) { a, b -> a + b }.toString(Charsets.UTF_8).also { parts.clear() }
    }
}
