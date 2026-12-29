package com.visteon.connect

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.widget.Toast
import androidx.core.app.ServiceCompat
import com.visteon.connect.domain.model.ClusterConnectionState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest

/** Holds the existing GATT client alive. Never opens a second connection. */
class ClusterLinkService: Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var monitor:Job?=null
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val channel="cluster-link"
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel,"Cluster connection",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val status=Notification.Builder(this,channel).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Visteon cluster").setContentText("Bluetooth sync active. Open Cluster to disconnect.")
            .setContentIntent(open).setOngoing(true).build()
        try {
            ServiceCompat.startForeground(this,7104,status,if(Build.VERSION.SDK_INT>=29)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        } catch (_:RuntimeException) {
            Toast.makeText(this,"Background sync unavailable. Keep Visteon open.",Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        if(monitor?.isActive!=true) monitor=scope.launch {
            (application as VisteonApp).container.clusterRepository.connectionState
                .map { when(it) {
                    is ClusterConnectionState.Connected -> 1
                    is ClusterConnectionState.Reconnecting, is ClusterConnectionState.Connecting -> 2
                    else -> 0
                } }.distinctUntilChanged()
                .collectLatest { active ->
                    if(active!=1) {
                        // Allow a brief reconnect, including the Pi reboot window.
                        if(active==2) delay(90000)
                        stopSelf()
                    }
                }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
