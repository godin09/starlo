package com.visteon.connect.bluetooth.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SyncSessionTest {
    private class Peer: SyncTransport {
        var session=1; var seq=0; var flags=16; var revision=0; var ack=0
        var volume=40; var subscriptions=0; var failOnce=false; var tries=0
        val effects=mutableListOf<Int>()
        override suspend fun subscribe():Boolean { subscriptions++;return true }
        override suspend fun read():ByteArray = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            .put(0xd1.toByte()).put(flags.toByte()).putShort(0).putShort(580).putShort(250)
            .put(volume.toByte()).put(0).putShort(ack.toShort()).putShort(revision.toShort())
            .putInt(session).putShort((++seq).toShort()).array()
        override suspend fun write(value:ByteArray) {
            val frame=ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN)
            val op=frame[1].toInt()
            val id=frame.getShort(2).toInt()
            val v=frame[8].toInt()
            require(frame.getInt(4)==session)
            tries++
            if(id!=ack || op==0) {
                effects.add(op)
                when(op) {
                    0 -> {session++; flags=(flags and 1.inv()) or v}
                    1,8 -> flags=(flags and 65.inv()) or v
                    2 -> volume=v
                    3 -> flags=(flags and 4.inv()) or (v*4)
                    4 -> flags=(flags and 2.inv()) or (v*2)
                    5 -> flags=(flags and 32.inv()) or (v*32)
                    9 -> flags=flags and 128.inv()
                }
                ack=id
            }
            if(failOnce) {failOnce=false;throw GattException("ACK lost")}
        }
    }
    @Test fun comparisonRequiresApproval() = runBlocking {
        withTimeout(3500) {
            val s=CockpitSync(Dispatchers.Unconfined,false)
            val p=Peer()
            var approved=false
            val transport=object:SyncTransport by p {
                override suspend fun read()=if(approved) p.read() else byteArrayOf(0xd3.toByte())+"123456".toByteArray()
            }
            val job=launch { s.runLink(transport) }
            while(!s.state.value.note.contains("123456")) delay(5)
            s.press(3,1)
            assertTrue(p.effects.isEmpty())
            assertFalse(s.state.value.online)
            approved=true
            while(!s.state.value.online) delay(5)
            assertEquals(listOf(0), p.effects)
            job.cancelAndJoin()
        }
    }
    @Test fun sessionAndRecovery() = runBlocking {
        withTimeout(6500) {
            val s=CockpitSync(Dispatchers.Unconfined,false)
            val p=Peer()
            var mute=false;var applied=0;var ends=0
            s.isMuted={mute}; s.setRemoteMute={mute=it;applied++};s.endGuidance={ends++}
            fun wake()=s.onNotify(byteArrayOf(0xd0.toByte()))
            suspend fun until(f:()->Boolean) {while(!f()) delay(5)}
            val job=launch {s.runLink(p)}
            until {s.state.value.online}
            assertEquals(0.0,s.state.value.fuel)
            p.revision++;p.flags=p.flags or 65;wake()
            until {8 in p.effects}
            assertTrue(mute);assertEquals(1,applied);assertFalse(1 in p.effects)
            s.press(1,0);until {1 in p.effects}
            assertFalse(mute)
            repeat(4){s.press(2,5)}
            until {s.state.value.volume==60}
            for(op in 3..7) {
                p.failOnce=true
                s.press(op,1)
                until {op in p.effects && p.tries>p.effects.size+op-3}
                assertEquals(1,p.effects.count{it==op})
            }
            assertTrue(s.state.value.flag(4))
            p.revision++;p.flags=p.flags or 128;wake()
            until {9 in p.effects}
            assertEquals(1,ends)
            p.session=345; p.ack=0; p.volume=12;wake()
            until {s.state.value.volume==12 && p.effects.count{it==0}==2}
            job.cancelAndJoin()
            assertFalse(s.state.value.online)
            val again=launch {s.runLink(p)}
            until {s.state.value.online}
            assertEquals(2,p.subscriptions)
            again.cancelAndJoin()
        }
    }
}
