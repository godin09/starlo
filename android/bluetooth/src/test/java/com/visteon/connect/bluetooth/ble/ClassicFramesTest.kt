package com.visteon.connect.bluetooth.ble

import java.io.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ClassicFramesTest {
    @Test fun routeAck() {
        val out=ByteArrayOutputStream()
        val f=ClassicFrames(DataInputStream(ByteArrayInputStream(byteArrayOf(0,1,2,0))),out)
        val p=ByteArray(512)
        p[8]=2
        assertTrue(f.navigation(p))
        assertArrayEquals(byteArrayOf(0xd4.toByte(),0,2)+p,out.toByteArray())
        p[6]=1
        assertTrue(f.navigation(p))
        assertFalse(f.navigation(p))
        try { f.navigation(p); fail("missing acceptance") } catch(_:IOException) {}
        try { f.navigation(p); fail("EOF") } catch(_:EOFException) {}
    }
    @Test fun splitReplies() = runBlocking {
        val data=ByteArray(40) { it.toByte() }
        val stream=object:ByteArrayInputStream(data){
            override fun read(b:ByteArray,off:Int,len:Int)=super.read(b,off,minOf(len,3))
        }
        val out=ByteArrayOutputStream()
        val f=ClassicFrames(DataInputStream(stream),out)
        val cmd=SyncWire.command(0,1,2,0,0,3)
        f.write(cmd)
        assertArrayEquals(data.copyOfRange(0,20),f.read())
        assertArrayEquals(data.copyOfRange(20,40),f.read())
        assertFalse(f.searchSupported)
        assertArrayEquals(cmd.copyOf().apply{this[10]=128.toByte()}+byteArrayOf(0xd1.toByte(),0xd1.toByte()),out.toByteArray())
        try { f.read(); fail("EOF accepted") } catch(_:EOFException) { }
    }
    @Test fun searchRoundTrip() = runBlocking {
        val snap=ByteArray(20).apply{this[0]=0xd1.toByte();this[9]=128.toByte()}
        val payload=ByteArray(300){it.toByte()}
        val data=snap+byteArrayOf(44,1)+payload+byteArrayOf(1,0,0)
        val stream=object:ByteArrayInputStream(data){
            override fun read(b:ByteArray,off:Int,len:Int)=super.read(b,off,minOf(len,2))
        }
        val out=ByteArrayOutputStream()
        val f=ClassicFrames(DataInputStream(stream),out)
        f.write(SyncWire.command(0,1,2,0,0,3))
        assertEquals(0,f.read()[9].toInt())
        assertTrue(f.searchSupported)
        out.reset()
        assertArrayEquals(payload,f.pollSearch())
        f.replySearch(payload)
        assertArrayEquals(byteArrayOf(0xd5.toByte(),0xd6.toByte(),44,1)+payload,out.toByteArray())
        assertEquals(0,f.pollSearch().size)
    }
}
