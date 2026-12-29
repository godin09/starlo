package com.visteon.connect.bluetooth.ble
import org.junit.Assert.*
import org.junit.Test

class SyncWireTest {
    private fun hex(s:String)=s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val raw=hex("d10000004402fa00ff0000000000403020100100")
    @Test fun zeroAndNull(){
        val s=SyncWire.decode(raw)!!
        assertEquals(0.0,s.fuel)
        assertEquals(58.0,s.battery)
        assertEquals(25.0,s.temp)
        assertNull(s.volume)
        val empty=SyncWire.decode(hex("d100008000800080ff0000000000403020100200"))!!
        assertNull(empty.fuel);assertNull(empty.temp);assertNull(empty.battery)
    }
    @Test fun rejectSplits(){
        for(i in raw.indices) assertNull(SyncWire.decode(raw.copyOf(i)))
        assertNull(SyncWire.decode(raw+raw))
        assertNull(SyncWire.decode(raw.clone().apply{this[0]=1}))
    }
    @Test fun wire(){
        assertArrayEquals(hex("d20203004030201064090011000000"),SyncWire.command(2,3,0x10203040,100,9,17))
        for(op in 0..9) assertEquals(15,SyncWire.command(op,65535,-1,0,0,-1).size)
        for(mask in listOf(1,2,4,8,16,32,64,128)) assertTrue(SyncWire.decode(raw.clone().apply{this[1]=mask.toByte()})!!.flag(mask))
    }
    @Test fun rapidAndDisconnect(){
        val link=CockpitSync()
        link.state.value=SyncWire.decode(raw)!!
        repeat(101){ link.submit(1,1-it%2) }
        assertTrue(link.state.value.flag(1))
        link.clear()
        assertNull(link.state.value.fuel)
        assertFalse(link.state.value.online)
    }
}
