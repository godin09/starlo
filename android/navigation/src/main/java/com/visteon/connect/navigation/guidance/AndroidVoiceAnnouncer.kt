package com.visteon.connect.navigation.guidance

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.visteon.connect.domain.guidance.VoiceAnnouncer
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Spoken guidance through Android TextToSpeech.
 * - Navigation-guidance audio usage, so the car/phone routes it like other nav apps.
 * - Transient audio focus with ducking: music dips, then comes back.
 * - The engine is created lazily on first use. Prompts arriving before it is ready are held (latest only).
 */
class AndroidVoiceAnnouncer(context: Context) : VoiceAnnouncer {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val ids = AtomicInteger()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null

    // minSdk 26: platform AudioFocusRequest is always available.
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    override fun speak(text: String) {
        val engine = tts ?: create()
        if (!ready) {
            pending = text
            return
        }
        audioManager.requestAudioFocus(focusRequest)
        // FLUSH: newer guidance supersedes anything still queued.
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "vc-${ids.incrementAndGet()}")
    }

    override fun stop() {
        pending = null
        tts?.stop()
        abandonFocus()
    }

    private fun create(): TextToSpeech {
        val engine = TextToSpeech(appContext) { status ->
            ContextCompat.getMainExecutor(appContext).execute { onInit(status) }
        }
        tts = engine
        return engine
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            tts = null
            return
        }
        // Valhalla instructions are requested in en-US (see ValhallaRoutingRepository).
        val lang = engine.setLanguage(Locale.US)
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) engine.setLanguage(Locale.ENGLISH)
        engine.setAudioAttributes(attributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = abandonFocus()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = abandonFocus()
            override fun onError(utteranceId: String?, errorCode: Int) = abandonFocus()
        })
        ready = true
        pending?.let { pending = null; speak(it) }
    }

    private fun abandonFocus() {
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
