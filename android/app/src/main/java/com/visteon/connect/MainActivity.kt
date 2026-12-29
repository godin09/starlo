package com.visteon.connect

import android.os.Bundle
import android.content.Intent
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import com.visteon.connect.domain.model.ClusterConnectionState
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.visteon.connect.core.theme.VisteonTheme
import com.visteon.connect.ui.VisteonAppRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val container = (application as VisteonApp).container
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                container.clusterRepository.connectionState.collect { state ->
                    if (state is ClusterConnectionState.Connected) {
                        try {
                            ContextCompat.startForegroundService(this@MainActivity,
                                Intent(this@MainActivity,ClusterLinkService::class.java))
                        } catch (_:RuntimeException) {
                            Toast.makeText(this@MainActivity,"Keep Visteon open for Bluetooth sync",Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        setContent {
            VisteonTheme {
                VisteonAppRoot(container)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Permissions or adapter state may have changed while we were in the background.
        (application as VisteonApp).container.clusterRepository.refresh()
    }
}
