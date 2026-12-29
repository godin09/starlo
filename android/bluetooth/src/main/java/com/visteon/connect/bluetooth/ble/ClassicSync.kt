package com.visteon.connect.bluetooth.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import java.io.DataInputStream
import java.io.OutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*

internal class ClassicFrames(private val input: DataInputStream, private val output: OutputStream): SyncTransport {
    // Each request owns both streams until its reply has been consumed.
    private val lock=Any()
    @Volatile var searchSupported=false
        private set
    private var hello=false
    fun pollSearch():ByteArray = synchronized(lock) {
        check(searchSupported)
        output.write(0xd5)
        output.flush()
        val size=input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
        if(size>512) throw IOException("Invalid destination size")
        ByteArray(size).also { input.readFully(it) }
    }
    fun replySearch(data:ByteArray) = synchronized(lock) {
        check(searchSupported)
        require(data.size in 1..512)
        output.write(byteArrayOf(0xd6.toByte(),data.size.toByte(),(data.size ushr 8).toByte())+data)
        output.flush()
        if(input.readUnsignedByte()!=1) throw IOException("Destination reply failed")
    }
    fun navigation(packet:ByteArray):Boolean = synchronized(lock) {
        require(packet.size in 13..512)
        fun word(i:Int)=(packet[i].toInt() and 255) or ((packet[i+1].toInt() and 255) shl 8)
        val last=word(6)+1==word(8)
        output.write(byteArrayOf(0xd4.toByte(),packet.size.toByte(),(packet.size ushr 8).toByte())+packet)
        output.flush()
        val ack=input.readUnsignedByte()
        if(ack==2) return@synchronized false
        if(ack!=(if(last) 1 else 0)) throw IOException("Invalid route acknowledgement")
        true
    }
    override suspend fun subscribe() = false
    override suspend fun write(value: ByteArray) = synchronized(lock) {
        require(value.size==15 && value[0]==0xd2.toByte())
        // Hello doesn't use revision on R5. Probe only in this field.
        hello=value[1].toInt()==0
        if(hello) searchSupported=false
        output.write(if(hello) value.copyOf().apply { this[10]=(this[10].toInt() xor 128).toByte() } else value)
        output.flush()
    }
    override suspend fun read():ByteArray = synchronized(lock) {
        output.write(0xd1)
        output.flush()
        ByteArray(20).also {
            input.readFully(it)
            if(hello) {
                hello=false
                searchSupported=it[0]==0xd1.toByte() && it[9]==0x80.toByte()
                if(searchSupported) it[9]=0
            }
        }
    }
}

@SuppressLint("MissingPermission")
internal suspend fun classicSync(device:BluetoothDevice, sync:CockpitSync, ready:(ClassicFrames)->Unit) = coroutineScope {
    require(device.bondState==BluetoothDevice.BOND_BONDED)
    val socket=device.createRfcommSocketToServiceRecord(UUID.fromString("6f8d7121-c8a6-4b41-a44a-aa164e50e214"))
    val deadline=AtomicLong(System.nanoTime()+15_000_000_000L)
    // Closing the socket interrupts blocking connect/read even on cancellation.
    val guard=launch(Dispatchers.IO, start=CoroutineStart.UNDISPATCHED) {
        try {
            while(isActive) {
                delay(200)
                if(System.nanoTime()-deadline.get()>=0) throw IOException("Classic sync timeout")
            }
        } finally { runCatching { socket.close() } }
    }
    try {
        socket.connect()
        check(device.bondState==BluetoothDevice.BOND_BONDED)
        deadline.set(System.nanoTime()+4_000_000_000L)
        val frames=ClassicFrames(DataInputStream(socket.inputStream),socket.outputStream)
        sync.runLink(object:SyncTransport by frames {
            override suspend fun read():ByteArray = frames.read().also {
                deadline.set(System.nanoTime()+4_000_000_000L)
            }
        }, onReady={ ready(frames) })
    } finally { guard.cancel(); runCatching { socket.close() }; sync.clear() }
}
