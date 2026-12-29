package com.visteon.connect.bluetooth.ble

import android.bluetooth.BluetoothGattCharacteristic
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random

data class BoardState(
    val fuel: Double? = null, val battery: Double? = null, val temp: Double? = null,
    val flags: Int = 0, val volume: Int? = null, val result: Int = 0,
    val ack: Int = 0, val revision: Int = 0, val epoch: Int = 0, val seq: Int = 0,
    val online: Boolean = false, val note: String = "Waiting for cluster readings"
) {
    fun flag(mask: Int) = flags and mask != 0
}

internal object SyncWire {
    // ATT values are atomic. Reject truncated or concatenated values, never parse a prefix.
    fun decode(raw: ByteArray): BoardState? {
        if (raw.size != 20 || raw[0].toInt() and 255 != 0xd1) return null
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        fun byte(at: Int) = b.get(at).toInt() and 255
        fun word(at: Int) = b.getShort(at).toInt() and 65535
        fun fixed(at: Int, min: Int, max: Int) =
            b.getShort(at).toInt().takeIf { it in min..max }?.div(10.0)
        return BoardState(fixed(2,0,1000), fixed(4,0,1000), fixed(6,-400,800), byte(1),
            byte(8).takeIf { it != 255 }, byte(9), word(10), word(12), b.getInt(14), word(18), true, "")
    }
    fun command(op: Int, id: Int, session: Int, value: Int, revision: Int, origin: Int): ByteArray =
        ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).put(0xd2.toByte()).put(op.toByte())
            .putShort(id.toShort()).putInt(session).put(value.toByte()).putShort(revision.toShort()).putInt(origin).array()
}

internal interface SyncTransport {
    suspend fun subscribe(): Boolean
    suspend fun write(value: ByteArray)
    suspend fun read(): ByteArray
}

internal class CockpitSync(private val ui: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val logging: Boolean = true) {
    private fun now() = System.nanoTime()/1_000_000L
    val state = MutableStateFlow(BoardState())
    var isMuted: () -> Boolean = { false }
    var setRemoteMute: (Boolean) -> Unit = {}
    var endGuidance: () -> Unit = {}
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val changes = LinkedHashMap<Int,Int>()
    private val desired = mutableMapOf<Int,Pair<Int,Long>>()
    @Synchronized fun press(op:Int, argument:Int) {
        val s=state.value
        if(!s.online) return
        val actual=when(op) {
            1 -> if(isMuted()) 1 else 0
            2 -> s.volume ?: return
            3 -> if(s.flag(4)) 1 else 0
            4 -> if(s.flag(2)) 1 else 0
            5 -> if(s.flag(32)) 1 else 0
            else -> { submit(op,1); return }
        }
        val base=desired[op]?.first ?: actual
        val next=if(op==2) (base+argument).coerceIn(0,100) else 1-base
        if(op==1) setRemoteMute(next==1)
        submit(op,next)
    }
    @Synchronized private fun confirmation(s:BoardState):String {
        val now=System.nanoTime()
        var failure=false
        val entries=desired.iterator()
        while(entries.hasNext()) {
            val (op,target)=entries.next()
            val (v,started)=target
            if(changes.containsKey(op)) continue
            val matches=when(op) {
                1 -> !s.flag(64) && s.flag(1)==(v==1)
                2 -> s.volume==v && !s.flag(8)
                3 -> s.volume!=null && s.flag(4)==(v==1) && !s.flag(8)
                4 -> s.volume!=null && s.flag(2)==(v==1)
                5 -> s.flag(16) && s.flag(32)==(v==1)
                else -> true
            }
            if(matches) entries.remove()
            else if(now-started>1_500_000_000L) { entries.remove(); failure=true }
        }
        return when {
            failure -> "Not confirmed. Showing actual state."
            desired.isNotEmpty() -> "Waiting for confirmationâ€¦"
            else -> ""
        }
    }
    @Synchronized fun submit(op: Int, value: Int) {
        if (!state.value.online) return
        changes[op]=value
        if(op in 1..5) desired[op]=value to System.nanoTime()
        if(op==1) state.value=state.value.copy(flags=(state.value.flags and 1.inv()) or value)
        wake.trySend(Unit)
    }
    @Synchronized private fun take(): Pair<Int,Int>? {
        val k=changes.keys.firstOrNull() ?: return null
        return k to changes.remove(k)!!
    }
    @Synchronized fun clear() {
        changes.clear()
        desired.clear()
        state.value=BoardState()
    }
    fun onNotify(raw: ByteArray) {
        if (raw.size==1 && raw[0]==0xd0.toByte()) {
            trace("WAKE",raw)
            wake.trySend(Unit)
        }
    }
    private fun trace(direction:String,bytes:ByteArray) {
        if (logging && Log.isLoggable("CockpitSync",Log.DEBUG))
            Log.d("CockpitSync",direction+" "+bytes.joinToString("") { "%02x".format(it) })
    }
    private suspend fun send(link:SyncTransport, bytes: ByteArray) {
        trace("TX",bytes)
        link.write(bytes)
    }
    private class PairCheck(val note:String):Exception()
    private suspend fun receive(link:SyncTransport): BoardState {
        val raw=link.read()
        if (raw.firstOrNull()==0xd3.toByte()) {
            val comparison=raw.drop(1).toByteArray().decodeToString()
            throw PairCheck(when {
                comparison.matches(Regex("[1-9][0-9]{5}")) ->
                    "Compare $comparison with Pi Settings. Approve only if the codes match."
                comparison=="SELECT" -> "Select this phone for navigation on the Pi."
                else -> "Waiting for a bonded Bluetooth link to the selected phone."
            })
        }
        trace("RX",raw)
        return SyncWire.decode(raw) ?: throw GattException("Unsupported snapshot")
    }
    suspend fun serve(c: GattClient,input: BluetoothGattCharacteristic,out: BluetoothGattCharacteristic) =
        runLink(object:SyncTransport {
            override suspend fun subscribe() = try { c.subscribe(input); true }
                catch (e:CancellationException) {throw e}
                catch (e:GattException) { if(GattClient.isSecurityFailure(e.status)) throw e else false }
            override suspend fun write(value:ByteArray) = c.write(out,value,true)
            override suspend fun read()=c.read(input)
        })

    suspend fun runLink(link:SyncTransport, onReady:()->Unit = {}) = coroutineScope {
        val client=Random.nextInt() or 1
        var id=0
        fun next():Int { id=id%65535+1; return id }
        var session:Int?=null
        var voiceRevision=-1
        val lastGood=AtomicLong(now())
        var note=""
        var noteUntil=0L
        fun warn(msg:String){note=msg;noteUntil=now()+3000}
        val watchdog=launch {
            while (isActive) {
                delay(300)
                if (state.value.online && now()-lastGood.get()>1800) clear()
            }
        }
        try {
            val subscribed=link.subscribe()
            while (isActive) {
                try {
                    var snap=receive(link)
                    if (session!=snap.epoch) {
                        clear()
                        val hello=next()
                        send(link,SyncWire.command(0,hello,snap.epoch,if(isMuted()) 1 else 0,snap.revision,client))
                        snap=receive(link)
                        if (snap.ack!=hello || snap.result!=0) throw GattException("No sync confirmation")
                        session=snap.epoch
                        onReady()
                        voiceRevision=-1
                    }
                    val local=take()
                    val cmd=when {
                        local!=null -> local
                        snap.flag(64) -> {
                            if (voiceRevision!=snap.revision) {
                                withContext(ui) { setRemoteMute(snap.flag(1)) }
                                voiceRevision=snap.revision
                            }
                            8 to if(isMuted()) 1 else 0
                        }
                        snap.flag(128) -> {
                            if (voiceRevision!=snap.revision) {
                                withContext(ui) { endGuidance() }
                                voiceRevision=snap.revision
                            }
                            9 to 0
                        }
                        else -> null
                    }
                    if(cmd!=null) {
                        val n=next()
                        val packet=SyncWire.command(cmd.first,n,snap.epoch,cmd.second,snap.revision,client)
                        var accepted=false
                        for (attempt in 0..2) {
                            try {
                                send(link,packet)
                                snap=receive(link)
                                if (snap.epoch!=session) break
                                if (snap.ack==n) {
                                    accepted=snap.result==0
                                    break
                                }
                            } catch (e:GattException) {
                                if (GattClient.isSecurityFailure(e.status)) throw e
                            }
                            delay(90)
                        }
                        if(!accepted) warn("Change unconfirmed. Showing reported state.")
                    }
                    lastGood.set(now())
                    val pending=confirmation(snap)
                    if(pending.startsWith("Not confirmed")) warn(pending)
                    state.value=snap.copy(note=when {
                        pending.isNotEmpty() -> pending
                        lastGood.get()<noteUntil -> note
                        !subscribed -> "Notifications unavailable Â· reading directly"
                        else -> ""
                    })
                    if (cmd!=null) { delay(30); continue }
                    withTimeoutOrNull(if(subscribed) 1000L else 400L) { wake.receive() }
                } catch (e:CancellationException){throw e}
                catch(e:PairCheck) {
                    session=null
                    clear()
                    state.value=BoardState(note=e.note)
                    delay(450)
                }
                catch(e:Exception) {
                    if (e is GattException && GattClient.isSecurityFailure(e.status)) {
                        clear()
                        state.value=BoardState(note="Secure link unavailable")
                        return@coroutineScope
                    }
                    if(now()-lastGood.get()>2000) {
                        session=null
                        clear()
                        state.value=BoardState(note="Check selected navigation phone and Pi sync service")
                    }
                    delay(500)
                }
            }
        } finally {
            watchdog.cancel()
            clear()
        }
    }
}

