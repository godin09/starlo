package com.visteon.connect.bluetooth

import org.junit.Assert.*
import org.junit.After
import org.junit.Test

class NovaSessionTest {
    @Test fun session(){
        NovaRelay.disable()
        NovaRelay.connected.value=true
        NovaRelay.request("bad","test")
        assertFalse(NovaRelay.enabled.value)
        NovaRelay.request("ab".repeat(16),"test")
        assertTrue(NovaRelay.enabled.value)
        NovaRelay.disable()
        assertFalse(NovaRelay.active)
        NovaRelay.connected.value=false
    }
    @Test fun authentication(){
        val key=ByteArray(16)
        val aad="nova23:q".encodeToByteArray()
        val data="question".encodeToByteArray()
        val frame=NovaRelay.crypt(true,key,aad,data)
        assertTrue(NovaRelay.crypt(false,key,aad,frame).contentEquals(data))
        assertTrue(runCatching{NovaRelay.crypt(false,key,aad+1.toByte(),frame)}.isFailure)
        frame[14]=(frame[14].toInt() xor 1).toByte()
        assertTrue(runCatching{NovaRelay.crypt(false,key,aad,frame)}.isFailure)
        val vector="00000000000000000000000058e2fccefa7e3061367f1d57a4e7455a".chunked(2).map{it.toInt(16).toByte()}.toByteArray()
        assertTrue(NovaRelay.crypt(false,key,byteArrayOf(),vector).isEmpty())
    }
}
