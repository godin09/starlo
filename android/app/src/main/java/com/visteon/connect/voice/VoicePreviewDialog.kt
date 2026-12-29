package com.visteon.connect.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.AppContainer
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.domain.model.Place
import com.visteon.connect.domain.model.TripPhase
import com.visteon.connect.domain.model.TripState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun executePhoneMusicCommand(context: Context, intent: VoiceCommandIntent.Music): String {
    val am = context.getSystemService(AudioManager::class.java)
        ?: return "Phone AudioManager unavailable."
    if (am.mode == AudioManager.MODE_IN_CALL ||
        am.mode == AudioManager.MODE_IN_COMMUNICATION ||
        am.mode == AudioManager.MODE_RINGTONE
    ) {
        return "Blocked: cannot run media or volume commands during a phone call."
    }

    return when (intent.action) {
        "MEDIA_CONTROL" -> {
            val keyCode = when (intent.detail) {
                "Play" -> KeyEvent.KEYCODE_MEDIA_PLAY
                "Pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                "Next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "Previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                else -> return "Unsupported media action."
            }
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            "Executed ${intent.detail} on phone media player."
        }
        "SET_SPEAKER_MUTE" -> {
            val mute = intent.detail == "true"
            val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
            val confirmedMuted = am.isStreamMute(AudioManager.STREAM_MUSIC)
            if (confirmedMuted == mute) {
                if (mute) "Phone media audio muted." else "Phone media audio unmuted."
            } else {
                "Sent ${if (mute) "mute" else "unmute"} to phone media stream."
            }
        }
        "SET_SPEAKER_VOLUME" -> {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val step = maxOf(1, (max * 0.05f).roundToInt())
            val target = when (intent.detail) {
                "+5%" -> (cur + step).coerceIn(0, max)
                "-5%" -> (cur - step).coerceIn(0, max)
                else -> {
                    val pct = intent.detail.removeSuffix("%").toIntOrNull()
                        ?: return "Invalid volume percentage."
                    ((max * pct) / 100f).roundToInt().coerceIn(0, max)
                }
            }
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
            val actual = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val actualPct = ((actual * 100f) / max).roundToInt()
            "Phone media volume confirmed at $actualPct% ($actual/$max)."
        }
        else -> "Unsupported media command."
    }
}

@Composable
fun VoicePreviewDialog(
    container: AppContainer,
    autoStart: Boolean = false,
    onOpenMap: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val controller = remember(context) { OnDeviceVoicePreviewController(context) }
    val ui by controller.state.collectAsStateWithLifecycle()

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    var searchGeneration by remember { mutableIntStateOf(0) }
    var searchBusy by remember { mutableStateOf(false) }
    var actionStatus by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Place>>(emptyList()) }
    var selectedPlaceIndex by remember { mutableIntStateOf(-1) }

    val voicePrefs = remember(context) { context.getSharedPreferences("visteon_voice_prefs", Context.MODE_PRIVATE) }
    var allowClusterTrigger by remember { mutableStateOf(voicePrefs.getBoolean("allow_cluster_trigger", false)) }
    var didAutoStart by remember { mutableStateOf(false) }
    var pendingCallName by remember { mutableStateOf<String?>(null) }
    var callSecondsLeft by remember { mutableIntStateOf(0) }

    fun clearActionCards() {
        searchGeneration++
        searchBusy = false
        actionStatus = ""
        searchResults = emptyList()
        selectedPlaceIndex = -1
        pendingCallName = null
        callSecondsLeft = 0
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            clearActionCards()
            controller.startListening()
        }
    }

    LaunchedEffect(Unit) {
        controller.checkOnDeviceSupport()
    }

    LaunchedEffect(autoStart, ui.onDeviceSupported, ui.phase, hasMicPermission) {
        if (autoStart && !didAutoStart && hasMicPermission && ui.onDeviceSupported == true && ui.phase == VoicePreviewPhase.IDLE) {
            didAutoStart = true
            clearActionCards()
            controller.startListening()
        }
    }

    // Handle finalized voice intent
    LaunchedEffect(ui.previewResult, ui.finalTranscript) {
        val intent = ui.previewResult?.intent ?: return@LaunchedEffect
        clearActionCards()
        when (intent) {
            is VoiceCommandIntent.Music -> {
                actionStatus = executePhoneMusicCommand(context, intent)
            }
            is VoiceCommandIntent.SearchPlace -> {
                val gen = ++searchGeneration
                searchBusy = true
                actionStatus = "Searching for \"${intent.query}\"..."
                try {
                    val fix = container.locationRepository.lastKnown()
                        ?.takeIf { it.ageMs(SystemClock.elapsedRealtime()) < 120_000 }
                    val places = withContext(Dispatchers.IO) {
                        container.geocodingRepository.search(intent.query, fix?.point, 5)
                    }
                    if (gen == searchGeneration) {
                        searchBusy = false
                        searchResults = places
                        selectedPlaceIndex = if (places.isNotEmpty()) 0 else -1
                        actionStatus = if (places.isEmpty()) {
                            "No matching places found."
                        } else {
                            "Top match selected. Tap Start Route or pick another place:"
                        }
                    }
                } catch (_: Exception) {
                    if (gen == searchGeneration) {
                        searchBusy = false
                        actionStatus = "Search failed. Check mobile data or Wi-Fi."
                    }
                }
            }
            is VoiceCommandIntent.CallContact -> {
                pendingCallName = intent.contactQuery
                callSecondsLeft = 10
            }
            else -> Unit
        }
    }

    LaunchedEffect(pendingCallName) {
        val name = pendingCallName ?: return@LaunchedEffect
        while (callSecondsLeft > 0 && pendingCallName == name) {
            delay(1000L)
            callSecondsLeft--
        }
        if (pendingCallName == name && callSecondsLeft <= 0) {
            pendingCallName = null
            actionStatus = "Call confirmation expired (cancelled)."
        }
    }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                clearActionCards()
                controller.cancel("Stopped: app moved to background.")
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }

    val isActive = ui.phase == VoicePreviewPhase.LISTENING || ui.phase == VoicePreviewPhase.TRANSCRIBING

    AlertDialog(
        onDismissRequest = {
            clearActionCards()
            controller.cancel()
            onDismiss()
        },
        containerColor = VcColors.Charcoal,
        title = { Text("Voice Commands (Phone)", color = MaterialTheme.colorScheme.onSurface) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "On-device speech (${ui.languageSummary}). Music/Volume & Search/Route run live on phone; Call/Power stay blocked from remote auto-execution.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VcColors.TextSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Allow cluster Mic button",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Switch(
                        checked = allowClusterTrigger,
                        onCheckedChange = { enabled ->
                            allowClusterTrigger = enabled
                            voicePrefs.edit().putBoolean("allow_cluster_trigger", enabled).apply()
                        },
                    )
                }
                Text("State: ${ui.phase.name}  |  Mic: ${ui.activeInputDevice}", style = MaterialTheme.typography.labelSmall, color = VcColors.Gold)

                Surface(color = VcColors.Black, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val shown = ui.partialTranscript.ifBlank { ui.finalTranscript }.ifBlank { "—" }
                        Text("Transcript:", style = MaterialTheme.typography.labelSmall, color = VcColors.TextMuted)
                        Text(shown, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        ui.previewResult?.let { res ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = res.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (res.accepted) VcColors.Gold else VcColors.Negative,
                            )
                        }
                    }
                }

                if (actionStatus.isNotEmpty()) {
                    Text(actionStatus, style = MaterialTheme.typography.bodySmall, color = VcColors.Gold)
                }

                if (searchResults.isNotEmpty()) {
                    searchResults.forEachIndexed { idx, place ->
                        val selected = idx == selectedPlaceIndex
                        Surface(
                            color = if (selected) VcColors.Gold.copy(alpha = 0.22f) else VcColors.Black,
                            border = BorderStroke(1.dp, if (selected) VcColors.Gold else VcColors.OutlineSoft),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedPlaceIndex = idx },
                        ) {
                            Column(Modifier.padding(8.dp)) {
                                Text(place.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                if (place.address.isNotBlank()) {
                                    Text(place.address, style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val place = searchResults.getOrNull(selectedPlaceIndex) ?: return@Button
                                val gen = searchGeneration
                                searchBusy = true
                                actionStatus = "Calculating route to ${place.name}..."
                                scope.launch {
                                    try {
                                        val fix = container.locationRepository.lastKnown()
                                            ?.takeIf { it.ageMs(SystemClock.elapsedRealtime()) < 120_000 }
                                        if (fix == null) {
                                            if (gen == searchGeneration) {
                                                searchBusy = false
                                                actionStatus = "Waiting for fresh phone GPS. Tap Allow Location on Home and try again."
                                            }
                                            return@launch
                                        }
                                        val route = withContext(Dispatchers.IO) {
                                            container.routingRepository.route(fix.point, fix.bearingDeg, place.point, 0).firstOrNull()
                                        }
                                        if (gen != searchGeneration) return@launch
                                        if (route == null) {
                                            searchBusy = false
                                            actionStatus = "No route found to ${place.name}."
                                            return@launch
                                        }
                                        container.tripRepository.update {
                                            TripState(
                                                tripId = System.nanoTime(),
                                                phase = TripPhase.ACTIVE,
                                                origin = fix.point,
                                                destination = place,
                                                routes = listOf(route),
                                            )
                                        }
                                        clearActionCards()
                                        controller.cancel()
                                        onOpenMap()
                                    } catch (_: Exception) {
                                        if (gen == searchGeneration) {
                                            searchBusy = false
                                            actionStatus = "Routing failed. Check mobile data."
                                        }
                                    }
                                }
                            },
                            enabled = !searchBusy && selectedPlaceIndex in searchResults.indices,
                            colors = ButtonDefaults.buttonColors(containerColor = VcColors.Gold, contentColor = VcColors.Black),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Start Route")
                        }
                        OutlinedButton(
                            onClick = { clearActionCards() },
                            enabled = !searchBusy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Clear")
                        }
                    }
                }

                pendingCallName?.let { name ->
                    Surface(
                        color = VcColors.Black,
                        border = BorderStroke(1.dp, VcColors.Gold),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Call Preview: $name (${callSecondsLeft}s)", style = MaterialTheme.typography.labelMedium, color = VcColors.Gold)
                            Text(
                                "Auto-dial is disabled. Real cluster calls resolve via Pi ContactBook and require touchscreen confirmation.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VcColors.TextSecondary,
                            )
                            OutlinedButton(
                                onClick = {
                                    pendingCallName = null
                                    actionStatus = "Call preview cancelled."
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Cancel Call Preview")
                            }
                        }
                    }
                }

                Text(ui.statusMessage, style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            if (hasMicPermission) {
                                clearActionCards()
                                controller.startListening()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        enabled = !isActive && !searchBusy && ui.onDeviceSupported != false,
                        colors = ButtonDefaults.buttonColors(containerColor = VcColors.Gold, contentColor = VcColors.Black),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (hasMicPermission) "Press to Speak" else "Allow Mic & Speak")
                    }
                    OutlinedButton(
                        onClick = {
                            clearActionCards()
                            controller.cancel()
                        },
                        enabled = isActive,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Cancel")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                clearActionCards()
                controller.cancel()
                onDismiss()
            }) {
                Text("Close", color = VcColors.Gold)
            }
        },
    )
}