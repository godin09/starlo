package com.visteon.connect

import kotlinx.coroutines.ensureActive
import android.app.Application
import android.content.Context
import com.visteon.connect.bluetooth.AndroidClusterRepository
import com.visteon.connect.data.geocoding.HttpGeocodingRepository
import com.visteon.connect.data.location.AndroidLocationRepository
import com.visteon.connect.data.network.HttpClients
import com.visteon.connect.data.recents.DataStoreRecentPlacesRepository
import com.visteon.connect.data.routing.ValhallaRoutingRepository
import com.visteon.connect.data.settings.DataStoreSettingsRepository
import com.visteon.connect.data.trip.InMemoryTripRepository
import com.visteon.connect.domain.repository.ClusterRepository
import com.visteon.connect.domain.repository.GeocodingRepository
import com.visteon.connect.domain.repository.LocationRepository
import com.visteon.connect.domain.repository.RecentPlacesRepository
import com.visteon.connect.domain.repository.RoutingRepository
import com.visteon.connect.domain.repository.SettingsRepository
import com.visteon.connect.domain.repository.TripRepository
import android.os.SystemClock
import com.visteon.connect.domain.protocol.PiClusterBridge
import com.visteon.connect.navigation.guidance.AndroidVoiceAnnouncer
import com.visteon.connect.navigation.guidance.GuidanceHost
import com.visteon.connect.navigation.guidance.GuidanceService
import com.visteon.connect.navigation.guidance.GuidanceSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VisteonApp : Application(), GuidanceHost {
    lateinit var container: AppContainer
        private set

    override val guidanceSession: GuidanceSession get() = container.guidanceSession

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.guidanceSession.start()
        container.clusterBridge.start()
        // Keep guidance alive with the screen off: foreground service for the length of an active trip.
        // The trip becomes active when the user taps Start, so the app is in the foreground at this moment.
        container.appScope.launch {
            container.guidanceSession.tripActive.collect { active -> if (active) GuidanceService.start(this@VisteonApp) }
        }
    }
}

/** Manual dependency container: one instance of each repository for the process lifetime. */
class AppContainer(context: Context) {
    val appVersion: String = BuildConfig.VERSION_NAME

    /** Generic product identifier only: no user or device details. Required by Nominatim's usage policy. */
    private val http = HttpClients.create(userAgent = "VisteonConnect/$appVersion (Android)")

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(context)
    val clusterRepository: ClusterRepository = AndroidClusterRepository(context, settingsRepository)
    val locationRepository: LocationRepository = AndroidLocationRepository(context)
    val geocodingRepository: GeocodingRepository = HttpGeocodingRepository(http, settingsRepository)
    val routingRepository: RoutingRepository = ValhallaRoutingRepository(http, settingsRepository)
    val recentPlacesRepository: RecentPlacesRepository = DataStoreRecentPlacesRepository(context)
    /** The active trip: one per process, above all screens. Changed only by Start, a reroute, or End. */
    val tripRepository: TripRepository = InMemoryTripRepository()

    /** Draft used by Search and the route-choice screen. Never read by guidance or the cluster bridge. */
    val planRepository: TripRepository = InMemoryTripRepository()

    /** Process-lifetime scope on the main thread (location callbacks and TTS are main-thread). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val guidanceSession = GuidanceSession(
        scope = appScope,
        trip = tripRepository,
        location = locationRepository,
        routing = routingRepository,
        settings = settingsRepository,
        voice = AndroidVoiceAnnouncer(context),
    )

    /** Streams position, navigation and route geometry to the Raspberry Pi cluster (protocol v1, BLE_PROTOCOL.md). */
    init {
        val syncRepo=clusterRepository as AndroidClusterRepository
        syncRepo.bindControls({ guidanceSession.state.value.muted },
            guidanceSession::applyRemoteMute, { guidanceSession.endTrip() })
        guidanceSession.onUserMute=syncRepo::userGuidanceMute
        var searchId = ""
        var choices = emptyList<com.visteon.connect.domain.model.Place>()
        (clusterRepository as AndroidClusterRepository).destinationHandler = handler@{ cmd ->
            val reply = org.json.JSONObject()
            try {
                if (cmd.optString("op") == "voice") {
                    val muted = cmd.optBoolean("muted", false)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        guidanceSession.applyRemoteMute(muted)
                    }
                    return@handler reply.put("op", "voice").put("voiceMuted", muted)
                }
                val fix = locationRepository.lastKnown()?.takeIf { it.ageMs(SystemClock.elapsedRealtime()) < 120_000 }
                if (cmd.getString("op") == "search") {
                    searchId = cmd.getString("id")
                    choices = geocodingRepository.search(cmd.getString("q"), fix?.point, 5)
                    val rows = org.json.JSONArray()
                    choices.forEach { p -> rows.put(p.name.take(40) + " Â· " + p.address.take(44)) }
                    reply.put("rows",rows).put("status",if (choices.isEmpty()) "No matching places" else "Choose a destination")
                } else {
                    val place = choices.getOrNull(cmd.getInt("index"))
                    if (cmd.getString("search") != searchId || place == null) return@handler reply.put("status","Search again")
                    if (fix == null) return@handler reply.put("status","Waiting for fresh phone GPS. Try again.")
                    val route = routingRepository.route(fix.point, fix.bearingDeg, place.point, 0).firstOrNull()
                        ?: return@handler reply.put("status","No route found")
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    tripRepository.update { com.visteon.connect.domain.model.TripState(tripId=System.nanoTime(),
                        phase=com.visteon.connect.domain.model.TripPhase.ACTIVE, origin=fix.point,
                        destination=place,routes=listOf(route)) }
                    reply.put("status","Route started")
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
              catch (e: Exception) { reply.put("status","Phone search or routing unavailable. Check mobile data.") }
        }
    }
    val clusterBridge = PiClusterBridge(
        scope = appScope,
        cluster = clusterRepository,
        guidance = guidanceSession,
        trip = tripRepository,
        location = locationRepository,
        settings = settingsRepository,
        elapsedMs = SystemClock::elapsedRealtime,
    )
}

