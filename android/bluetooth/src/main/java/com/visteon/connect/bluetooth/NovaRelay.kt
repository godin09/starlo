package com.visteon.connect.bluetooth

import com.visteon.connect.bluetooth.ble.GattClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import android.bluetooth.BluetoothDevice
import android.os.Build
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import java.net.URL
import javax.net.ssl.HttpsURLConnection

object NovaRelay {
    @Volatile private var key = ""
    val enabled = MutableStateFlow(false)
    val status = MutableStateFlow("Connect the cluster first.")
    val connected = MutableStateFlow(false)
    val active get() = key.isNotEmpty()
    val api = MutableStateFlow("Test the key with a short sample before connecting.")
    private class Session(val secret: ByteArray, val challenge: ByteArray = random(16))
    @Volatile private var session: Session? = null
    private val rng = java.security.SecureRandom()
    private fun random(n:Int) = ByteArray(n).also { rng.nextBytes(it) }
    internal fun crypt(encrypt:Boolean, secret:ByteArray, aad:ByteArray, data:ByteArray):ByteArray {
        val nonce = if(encrypt) random(12) else data.copyOfRange(0,12)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(if(encrypt) 1 else 2,javax.crypto.spec.SecretKeySpec(secret,"AES"),javax.crypto.spec.GCMParameterSpec(128,nonce))
        cipher.updateAAD(aad)
        return if(encrypt) nonce+cipher.doFinal(data) else cipher.doFinal(data,12,data.size-12)
    }
    private class ApiFailure(val detail:String):Exception()
    private suspend fun query(k:String,q:String):String = withContext(Dispatchers.IO) {
        try {
            val text=ask(k,q)
            api.value=if(text.isBlank()) "Gemini returned no complete answer." else "Gemini replied successfully."
            text
        } catch(e:ApiFailure){ api.value=e.detail; "" }
          catch(e:java.io.IOException){ api.value="Check phone internet or retry later."; "" }
          catch(e:Exception){ api.value="Unexpected Gemini response."; "" }
    }
    suspend fun test(input:String) {
        if(input.isBlank()){api.value="Enter the Gemini key first.";return}
        if(api.value=="Testing...") return
        api.value="Testing..."
        try { query(input.trim(),"Reply with the word Ready.") }
        finally { if(api.value=="Testing...") api.value="Test cancelled." }
    }
    fun disable() = stop("Starlo link off.")
    fun stop(reason:String){ enabled.value=false; session=null; key=""; status.value=reason }
    fun request(code:String,input:String) {
        if(!connected.value || enabled.value) return
        val hex=code.trim()
        if(!hex.matches(Regex("[a-fA-F0-9]{32}")) || input.isBlank())
            return stop("Enter the 32-character Pi code and Gemini key.")
        key=input.trim()
        session=Session(hex.chunked(2).map{it.toInt(16).toByte()}.toByteArray())
        status.value="Checking Starlo code..."
        enabled.value=true
    }
    @android.annotation.SuppressLint("MissingPermission")
    private fun bonded(device:BluetoothDevice)=device.bondState==BluetoothDevice.BOND_BONDED
    private const val tail = "-9b3d-4fa2-8c1e-6d5b02a10001"
    internal suspend fun serve(device: BluetoothDevice, c: GattClient, mtu: Int, ready: () -> Boolean) {
        if(mtu<128) return stop("Bluetooth packet size too small.")
        val ch=c.service(UUID.fromString("7f510032"+tail))
            ?.getCharacteristic(UUID.fromString("7f510033"+tail)) ?: return stop("Secure Starlo relay unavailable. Install on Pi and reconnect.")
        stop("Starlo link off.")
        connected.value=true
        var sent:Session?=null
        var empty=0
        var authenticated=false
        val seen=mutableSetOf<String>()
        while(true){
            delay(1200)
            val live=session ?: continue
            if(!enabled.value || !ready()) continue
            if(!bonded(device)){stop("Phone pairing unavailable.");continue}
            if(sent!==live){
                seen.clear()
                empty=0
                authenticated=false
                c.write(ch,byteArrayOf(33)+live.challenge,true)
                sent=live
                continue
            }
            val raw=c.read(ch)
            if(session!==live || !ready())continue
            if(raw.isEmpty()){
                empty++
                if(empty>=4){
                    stop("No reply from Starlo relay. Keep pairing and navigation unchanged.")
                    continue
                }
                status.value="Waiting for Starlo relay ($empty/3)"
                if(!authenticated && empty==2 && session===live && ready() && bonded(device))
                    c.write(ch,byteArrayOf(33)+live.challenge,true)
                continue
            }
            empty=0
            val req=runCatching {
                JSONObject(crypt(false,live.secret,"nova23:q".encodeToByteArray()+live.challenge,raw).decodeToString())
            }.getOrNull()
            if(req==null){ stop("Starlo authentication failed. Check the Pi code.");continue }
            authenticated=true
            status.value="Starlo link active. Say Check online link."
            val id=req.optString("id")
            if(!id.matches(Regex("[0-9a-f]{16}")) || !seen.add(id)) continue
            val q=req.optString("q").trim()
            val k=key
            if(session!==live || k.isEmpty()) continue
            val answer=when(req.optString("op")){
                "ping" -> "pong"
                "ask" -> if(q.length in 1..300) query(k,q) else ""
                else -> continue
            }
            val data=answer.encodeToByteArray()
            val parts=crypt(true,live.secret,("nova23:a:"+id).encodeToByteArray()+live.challenge,
                if(data.size<=1600)data else byteArrayOf()).asList().chunked(minOf(mtu-21,480))
            for((i,part) in parts.withIndex()){
                if(session!==live || !ready() || !bonded(device)) break
                c.write(ch,id.encodeToByteArray()+byteArrayOf(i.toByte(),parts.size.toByte())+part.toByteArray(),true)
            }
        }
    }
    private fun ask(k:String,q:String):String {
        val url=URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent")
        val con=url.openConnection() as HttpsURLConnection
        try {
            con.instanceFollowRedirects=false
            con.connectTimeout=3500
            con.readTimeout=9500
            con.requestMethod="POST"
            con.doOutput=true
            con.setRequestProperty("Content-Type","application/json")
            con.setRequestProperty("x-goog-api-key",k)
            fun parts(text:String)=JSONObject().put("parts",JSONArray().put(JSONObject().put("text",text)))
            val body=JSONObject().put("system_instruction",parts("You are Starlo, a warm, thoughtful offline-first car companion. Answer in plain speech, up to 55 words. Be honest about uncertainty and lack of live data. Never claim to control devices or see the vehicle. No markdown."))
                .put("contents",JSONArray().put(parts(q).put("role","user")))
                .put("generationConfig",JSONObject().put("maxOutputTokens",512))
            con.outputStream.use { it.write(body.toString().encodeToByteArray()) }
            val code=con.responseCode
            if(code!=200) throw ApiFailure(when(code){
                400,401,403 -> "Gemini $code. Check API key, restrictions and project access."
                404 -> "Gemini 404. Model unavailable."
                429 -> "Gemini 429. Quota or rate limit reached."
                else -> "Gemini HTTP $code. Try later."
            })
            val candidate=JSONObject(con.inputStream.bufferedReader().use {it.readText()})
                .getJSONArray("candidates").getJSONObject(0)
            if(candidate.optString("finishReason")!="STOP") return ""
            val list=candidate.getJSONObject("content").getJSONArray("parts")
            return (0 until list.length()).map { list.getJSONObject(it) }.filterNot {it.optBoolean("thought")}
                .joinToString(" ") {it.optString("text")}.trim()
        } finally {con.disconnect()}
    }
}
