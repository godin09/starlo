package com.visteon.connect.voice

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

enum class VoicePreviewPhase {
    IDLE,
    CHECKING,
    LISTENING,
    TRANSCRIBING,
    UNAVAILABLE,
    ERROR,
}

data class VoicePreviewUiState(
    val phase: VoicePreviewPhase = VoicePreviewPhase.IDLE,
    val onDeviceSupported: Boolean? = null,
    val installedLanguages: List<String> = emptyList(),
    val languageSummary: String = "Not checked yet",
    val partialTranscript: String = "",
    val finalTranscript: String = "",
    val previewResult: LocalIntentPreview? = null,
    val activeInputDevice: String = "None (idle)",
    val activeOutputDevices: String = "Unknown",
    val statusMessage: String = "Local preview only. No audio is saved or sent to the Pi.",
)

class OnDeviceVoicePreviewController(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    private val _state = MutableStateFlow(VoicePreviewUiState())
    val state: StateFlow<VoicePreviewUiState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var recordingCbRegistered = false

    private val timeoutRunnable = Runnable {
        if (_state.value.phase == VoicePreviewPhase.LISTENING || _state.value.phase == VoicePreviewPhase.TRANSCRIBING) {
            cancel("Stopped: 8-second capture limit reached.")
        }
    }

    private val callGuardRunnable = object : Runnable {
        override fun run() {
            val phase = _state.value.phase
            if (phase == VoicePreviewPhase.LISTENING || phase == VoicePreviewPhase.TRANSCRIBING) {
                if (isCallActive()) {
                    cancel("Stopped automatically: phone call active.")
                    return
                }
                refreshAudioRoutes(audioManager.activeRecordingConfigurations)
                mainHandler.postDelayed(this, 400L)
            }
        }
    }

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            refreshAudioRoutes(configs)
        }
    }

    fun checkOnDeviceSupport() {
        refreshAudioRoutes(audioManager.activeRecordingConfigurations)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            _state.update {
                it.copy(
                    phase = VoicePreviewPhase.UNAVAILABLE,
                    onDeviceSupported = false,
                    languageSummary = "Requires Android 12+ for strict on-device recognition",
                    statusMessage = "On-device recognition unavailable on this Android version. Cloud fallback disabled.",
                )
            }
            return
        }
        val available = SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        if (!available) {
            _state.update {
                it.copy(
                    phase = VoicePreviewPhase.UNAVAILABLE,
                    onDeviceSupported = false,
                    languageSummary = "On-device recognizer not available",
                    statusMessage = "No on-device speech recognizer installed. Cloud fallback disabled.",
                )
            }
            return
        }

        _state.update {
            it.copy(
                phase = VoicePreviewPhase.CHECKING,
                onDeviceSupported = true,
                languageSummary = "Checking offline languages...",
                statusMessage = "Verifying installed on-device English model...",
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val probe = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            probe.checkRecognitionSupport(
                buildRecognitionIntent(),
                ContextCompat.getMainExecutor(appContext),
                object : RecognitionSupportCallback {
                    override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                        val installed = recognitionSupport.installedOnDeviceLanguages
                        val hasEnglish = installed.any { it.startsWith("en", ignoreCase = true) }
                        probe.destroy()
                        _state.update {
                            it.copy(
                                phase = if (hasEnglish) VoicePreviewPhase.IDLE else VoicePreviewPhase.UNAVAILABLE,
                                onDeviceSupported = hasEnglish,
                                installedLanguages = installed,
                                languageSummary = if (installed.isEmpty()) "None installed" else installed.joinToString(", "),
                                statusMessage = if (hasEnglish) {
                                    "On-device English ready. Tap Press to Speak."
                                } else {
                                    "Offline English model missing. Install offline English in Android Speech settings (no cloud fallback)."
                                },
                            )
                        }
                    }

                    override fun onError(error: Int) {
                        probe.destroy()
                        _state.update {
                            it.copy(
                                phase = VoicePreviewPhase.IDLE,
                                onDeviceSupported = true,
                                languageSummary = "Support probe error ($error); strict offline flag enforced",
                                statusMessage = "On-device recognizer present; strict offline mode enforced.",
                            )
                        }
                    }
                },
            )
        } else {
            _state.update {
                it.copy(
                    phase = VoicePreviewPhase.IDLE,
                    onDeviceSupported = true,
                    languageSummary = "Android 12 on-device recognizer available",
                    statusMessage = "On-device recognizer ready. Tap Press to Speak.",
                )
            }
        }
    }

    fun startListening() {
        if (isCallActive()) {
            _state.update {
                it.copy(
                    phase = VoicePreviewPhase.ERROR,
                    statusMessage = "Blocked: cannot listen during an active phone call.",
                )
            }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
            _state.update {
                it.copy(
                    phase = VoicePreviewPhase.UNAVAILABLE,
                    onDeviceSupported = false,
                    statusMessage = "On-device recognizer unavailable. Cloud fallback disabled.",
                )
            }
            return
        }

        stopInternal()
        registerRecordingCallback()
        refreshAudioRoutes(audioManager.activeRecordingConfigurations)

        val sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.update {
                    it.copy(
                        phase = VoicePreviewPhase.LISTENING,
                        statusMessage = "Listening on-device (max 8s)...",
                    )
                }
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                _state.update {
                    it.copy(
                        phase = VoicePreviewPhase.TRANSCRIBING,
                        statusMessage = "Transcribing on-device...",
                    )
                }
            }

            override fun onError(error: Int) {
                stopInternal()
                _state.update {
                    it.copy(
                        phase = VoicePreviewPhase.ERROR,
                        partialTranscript = "",
                        statusMessage = "On-device recognition stopped: ${errorText(error)}",
                    )
                }
            }

            override fun onResults(results: Bundle?) {
                val best = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                stopInternal()
                val preview = if (best.isNotEmpty()) LocalVoiceIntentPreview.parse(best) else null
                _state.update {
                    it.copy(
                        phase = VoicePreviewPhase.IDLE,
                        partialTranscript = "",
                        finalTranscript = best,
                        previewResult = preview,
                        statusMessage = if (best.isEmpty()) "No speech recognized." else "Transcript captured locally (not sent to Pi).",
                    )
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    _state.update { it.copy(partialTranscript = partial) }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        _state.update {
            it.copy(
                phase = VoicePreviewPhase.LISTENING,
                partialTranscript = "",
                finalTranscript = "",
                previewResult = null,
                statusMessage = "Starting on-device microphone...",
            )
        }
        sr.startListening(buildRecognitionIntent())
        mainHandler.postDelayed(timeoutRunnable, 8_000L)
        mainHandler.postDelayed(callGuardRunnable, 400L)
    }

    fun cancel(reason: String = "Cancelled. Microphone released.") {
        stopInternal()
        _state.update {
            it.copy(
                phase = VoicePreviewPhase.IDLE,
                partialTranscript = "",
                activeInputDevice = "None (idle)",
                statusMessage = reason,
            )
        }
    }

    fun release() {
        stopInternal()
    }

    private fun stopInternal() {
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.removeCallbacks(callGuardRunnable)
        recognizer?.run {
            runCatching { cancel() }
            runCatching { destroy() }
        }
        recognizer = null
        unregisterRecordingCallback()
        refreshAudioRoutes(emptyList())
    }

    private fun buildRecognitionIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag().ifBlank { "en-IN" })
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

    private fun isCallActive(): Boolean =
        when (audioManager.mode) {
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_RINGTONE,
            -> true
            else -> false
        }

    private fun registerRecordingCallback() {
        if (!recordingCbRegistered) {
            audioManager.registerAudioRecordingCallback(recordingCallback, mainHandler)
            recordingCbRegistered = true
        }
    }

    private fun unregisterRecordingCallback() {
        if (recordingCbRegistered) {
            audioManager.unregisterAudioRecordingCallback(recordingCallback)
            recordingCbRegistered = false
        }
    }

    private fun refreshAudioRoutes(configs: List<AudioRecordingConfiguration>) {
        val inputDesc = configs.mapNotNull { it.audioDevice }
            .distinctBy { it.id }
            .joinToString(", ") { describeDevice(it) }
            .ifBlank { "None (idle)" }

        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
            .distinctBy { it.id }
            .joinToString(", ") { describeDevice(it) }
            .ifBlank { "Default speaker" }

        _state.update { it.copy(activeInputDevice = inputDesc, activeOutputDevices = outputs) }
    }

    private fun describeDevice(dev: AudioDeviceInfo): String {
        val kind = when {
            dev.type == AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Built-in Mic"
            dev.type == AudioDeviceInfo.TYPE_USB_HEADSET || dev.type == AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio"
            dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headset"
            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT Headset (SCO)"
            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BT Audio (A2DP)"
            dev.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone Speaker"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE Headset"
            else -> "Audio(${dev.type})"
        }
        val name = dev.productName?.toString()?.trim().orEmpty()
        return if (name.isNotEmpty()) "$kind [$name]" else kind
    }

    private fun errorText(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "audio capture error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "microphone permission denied"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "offline language not supported"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "offline language pack not downloaded"
        SpeechRecognizer.ERROR_NO_MATCH -> "no speech matched"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no speech heard"
        else -> "error $code"
    }
}