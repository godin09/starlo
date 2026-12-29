package com.visteon.connect.navigation.guidance

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.visteon.connect.domain.guidance.GuidanceState
import com.visteon.connect.domain.guidance.GuidanceStatus
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.navigation.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Implemented by the Application so the service can reach the app-scoped session. */
interface GuidanceHost {
    val guidanceSession: GuidanceSession
}

/**
 * Foreground service (type `location`) for the duration of an active trip. Guidance logic lives in
 * [GuidanceSession]; this service keeps location delivery alive with the screen off and shows the
 * ongoing notification with the next instruction. It stops itself when the trip ends.
 */
class GuidanceService : Service() {

    private val scope = MainScope()
    private var job: Job? = null
    private var lastText: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = (application as? GuidanceHost)?.guidanceSession
        if (session == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_END) {
            session.endTrip()
            return START_NOT_STICKY
        }
        ensureChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            build(session.state.value),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        if (job == null) {
            job = scope.launch {
                launch {
                    session.tripActive.first { !it }
                    ServiceCompat.stopForeground(this@GuidanceService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                session.state.collect { s ->
                    val n = build(s)
                    val text = s.status.name + n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)
                    if (text != lastText) {
                        lastText = text
                        if (NotificationManagerCompat.from(this@GuidanceService).areNotificationsEnabled()) {
                            runCatching { NotificationManagerCompat.from(this@GuidanceService).notify(NOTIFICATION_ID, n) }
                        }
                    }
                }
            }
        }
        // Trip state is in memory; if the process dies there is nothing to resume.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun build(s: GuidanceState) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_guidance)
        .setContentTitle(title(s))
        .setContentText(subtitle(s))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(openApp())
        .addAction(0, "End", PendingIntent.getService(
            this, 1, Intent(this, GuidanceService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ))
        .build()

    private fun title(s: GuidanceState): String {
        val p = s.progress
        return when (s.status) {
            GuidanceStatus.ARRIVED -> "Arrived at ${s.destinationName ?: "destination"}"
            GuidanceStatus.REROUTING -> "Rerouting…"
            GuidanceStatus.OFF_ROUTE -> "Off route"
            else -> if (p == null) "Navigating to ${s.destinationName ?: "destination"}"
            else if (p.joining) "Head to the route"
            else "${Formatters.distance(p.distanceToUpcomingM, s.units)} · ${p.upcoming.instruction.trimEnd('.')}"
        }
    }

    private fun subtitle(s: GuidanceState): String {
        val p = s.progress ?: return "Visteon Connect guidance"
        return "${Formatters.duration(p.remainingDurationS)} · ${Formatters.distance(p.remainingDistanceM, s.units)} left"
    }

    private fun openApp(): PendingIntent? {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        launch.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        return PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Navigation guidance", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows the next instruction while navigating"
                    setShowBadge(false)
                },
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "guidance"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_END = "com.visteon.connect.guidance.END"

        /** Must be called while the app is in the foreground (user just tapped Start). */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, GuidanceService::class.java))
            true
        } catch (e: IllegalStateException) {
            // Background start not allowed: guidance still runs while the app is visible.
            false
        } catch (e: SecurityException) {
            false
        }
    }
}
