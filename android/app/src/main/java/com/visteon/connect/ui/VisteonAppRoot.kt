package com.visteon.connect.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.visteon.connect.bluetooth.AndroidClusterRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.visteon.connect.voice.VoicePreviewDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.visteon.connect.AppContainer
import com.visteon.connect.bluetooth.ui.BluetoothScreen
import com.visteon.connect.bluetooth.ui.BluetoothViewModel
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.diagnostics.DiagnosticsScreen
import com.visteon.connect.diagnostics.DiagnosticsViewModel
import com.visteon.connect.home.HomeScreen
import com.visteon.connect.home.HomeViewModel
import com.visteon.connect.navigation.map.MapScreen
import com.visteon.connect.navigation.map.MapViewModel
import com.visteon.connect.navigation.route.RoutePlanningViewModel
import com.visteon.connect.navigation.route.RouteScreen
import com.visteon.connect.navigation.search.SearchScreen
import com.visteon.connect.navigation.search.SearchViewModel
import com.visteon.connect.settings.SettingsScreen
import com.visteon.connect.settings.SettingsViewModel

object Routes {
    const val SPLASH = "splash"
    const val HOME = "home"
    const val MAP = "map"
    const val SEARCH = "search"
    const val ROUTE = "route"
    const val CLUSTER = "cluster"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
}

private data class TopLevel(val route: String, val label: String, val icon: ImageVector)

private val topLevel = listOf(
    TopLevel(Routes.HOME, "Home", Icons.Filled.Home),
    TopLevel(Routes.MAP, "Map", Icons.Filled.Map),
    TopLevel(Routes.CLUSTER, "Cluster", Icons.Filled.Bluetooth),
    TopLevel(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
)

@Composable
fun VisteonAppRoot(container: AppContainer) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val showBar = topLevel.any { it.route == current }
    var showVoicePreview by remember { mutableStateOf(false) }
    var autoStartVoice by remember { mutableStateOf(false) }
    val appContext = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val consumedVoiceIds = remember { LinkedHashSet<String>() }
    var isAppForeground by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) isAppForeground = true
            else if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) isAppForeground = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(container.clusterRepository, appContext) {
        val repo = container.clusterRepository as? AndroidClusterRepository
        repo?.voiceListenHandler = { id ->
            val prefs = appContext.getSharedPreferences("visteon_voice_prefs", Context.MODE_PRIVATE)
            val optedIn = prefs.getBoolean("allow_cluster_trigger", false)
            val hasMic = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val am = appContext.getSystemService(AudioManager::class.java)
            val inCall = am != null && (
                am.mode == AudioManager.MODE_IN_CALL ||
                am.mode == AudioManager.MODE_IN_COMMUNICATION ||
                am.mode == AudioManager.MODE_RINGTONE
            )
            when {
                !optedIn -> JSONObject().put("status", "Enable 'Allow cluster Mic button' in Visteon Connect.")
                !isAppForeground -> JSONObject().put("status", "Open Visteon Connect on phone to use mic.")
                !hasMic -> JSONObject().put("status", "Allow microphone permission in Visteon Connect.")
                inCall -> JSONObject().put("status", "Blocked during active phone call.")
                !consumedVoiceIds.add(id) -> JSONObject().put("status", "Duplicate voice request ignored.")
                else -> {
                    withContext(Dispatchers.Main) {
                        autoStartVoice = true
                        showVoicePreview = true
                    }
                    JSONObject().put("status", "Listening on phone...")
                }
            }
        }
        onDispose { repo?.voiceListenHandler = null }
    }

    if (showVoicePreview) { VoicePreviewDialog(container = container, autoStart = autoStartVoice, onOpenMap = { showVoicePreview = false; autoStartVoice = false; nav.switchTab(Routes.MAP) }, onDismiss = { showVoicePreview = false; autoStartVoice = false }) }
    Scaffold(
        containerColor = VcColors.Black,
        floatingActionButton = {
            if (current == Routes.HOME) {
                ExtendedFloatingActionButton(
                    onClick = { autoStartVoice = false; showVoicePreview = true },
                    icon = { Icon(Icons.Filled.Mic, contentDescription = "Voice preview") },
                    text = { Text("Voice Preview") },
                    containerColor = VcColors.Gold,
                    contentColor = VcColors.Black,
                )
            }
        },
        bottomBar = {
            Column {
                // The Map tab is the turn-by-turn view and Home has its own card; everywhere else, offer the way back.
                if (current != null && current !in setOf(Routes.MAP, Routes.HOME, Routes.SPLASH)) {
                    ReturnToNavigationBar(container.guidanceSession, insetBottom = !showBar, onClick = { nav.openLiveMap() })
                }
                if (showBar) BottomBar(nav, current)
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            NavHost(
                navController = nav,
                startDestination = Routes.SPLASH,
                enterTransition = { fadeIn() },
                exitTransition = { fadeOut() },
            ) {
                composable(Routes.SPLASH) {
                    SplashScreen(onFinished = {
                        nav.navigate(Routes.HOME) { popUpTo(Routes.SPLASH) { inclusive = true } }
                    })
                }
                composable(Routes.HOME) {
                    val vm: HomeViewModel = viewModel(factory = viewModelFactory {
                        initializer { HomeViewModel(container.clusterRepository, container.locationRepository, container.guidanceSession, container.settingsRepository) }
                    })
                    HomeScreen(
                        viewModel = vm,
                        onOpenMap = { nav.switchTab(Routes.MAP) },
                        onOpenSearch = { nav.navigate(Routes.SEARCH) },
                        onOpenCluster = { nav.switchTab(Routes.CLUSTER) },
                        onOpenDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) },
                    )
                }
                composable(Routes.MAP) {
                    val vm: MapViewModel = viewModel(factory = viewModelFactory {
                        initializer { MapViewModel(container.locationRepository, container.tripRepository, container.guidanceSession, container.settingsRepository) }
                    })
                    MapScreen(
                        viewModel = vm,
                        onOpenSearch = { nav.navigate(Routes.SEARCH) },
                        onOpenSettings = { nav.switchTab(Routes.SETTINGS) },
                    )
                }
                composable(Routes.SEARCH) {
                    val vm: SearchViewModel = viewModel(factory = viewModelFactory {
                        initializer {
                            SearchViewModel(
                                container.geocodingRepository, container.recentPlacesRepository, container.planRepository,
                                container.locationRepository, container.settingsRepository,
                            )
                        }
                    })
                    SearchScreen(
                        viewModel = vm,
                        onBack = { nav.popBackStack() },
                        onPlaceChosen = { nav.navigate(Routes.ROUTE) { popUpTo(Routes.SEARCH) { inclusive = true } } },
                    )
                }
                composable(Routes.ROUTE) {
                    val vm: RoutePlanningViewModel = viewModel(factory = viewModelFactory {
                        initializer {
                            RoutePlanningViewModel(
                                container.planRepository, container.tripRepository, container.routingRepository,
                                container.locationRepository, container.settingsRepository,
                            )
                        }
                    })
                    RouteScreen(
                        viewModel = vm,
                        onBack = { nav.popBackStack() },
                        onOpenSearch = { nav.navigate(Routes.SEARCH) },
                        onStarted = { nav.openLiveMap() },
                    )
                }
                composable(Routes.CLUSTER) {
                    val vm: BluetoothViewModel = viewModel(factory = viewModelFactory {
                        initializer { BluetoothViewModel(container.clusterRepository, container.settingsRepository, container.clusterBridge.state) }
                    })
                    BluetoothScreen(viewModel = vm, onOpenSettings = { nav.switchTab(Routes.SETTINGS) })
                }
                composable(Routes.SETTINGS) {
                    val vm: SettingsViewModel = viewModel(factory = viewModelFactory {
                        initializer { SettingsViewModel(container.settingsRepository) }
                    })
                    SettingsScreen(viewModel = vm, onOpenDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) })
                }
                composable(Routes.DIAGNOSTICS) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val vm: DiagnosticsViewModel = viewModel(factory = viewModelFactory {
                        initializer {
                            DiagnosticsViewModel(context.applicationContext, container.appVersion, container.clusterRepository, container.locationRepository, container.settingsRepository)
                        }
                    })
                    DiagnosticsScreen(viewModel = vm, onBack = { nav.popBackStack() })
                }
            }
        }
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        // Splash is removed from the stack, so Home is the root of the tab hierarchy.
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun BottomBar(nav: NavHostController, current: String?) {
    NavigationBar(containerColor = VcColors.Charcoal, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
        topLevel.forEach { item ->
            NavigationBarItem(
                selected = current == item.route,
                onClick = { if (current != item.route) nav.switchTab(item.route) },
                icon = { Icon(item.icon, contentDescription = item.label) },
                label = { Text(item.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = VcColors.Black,
                    selectedTextColor = VcColors.Gold,
                    indicatorColor = VcColors.Gold,
                    unselectedIconColor = VcColors.TextSecondary,
                    unselectedTextColor = VcColors.TextSecondary,
                ),
            )
        }
    }
}

/**
 * Start navigation: always land on the live map. Unlike [switchTab] this must not save and restore the
 * Map tab's stack, because when Search was opened from the Map tab that stack is Map > Route, and
 * restoring it would put the user straight back on the route screen.
 */
private fun NavHostController.openLiveMap() {
    navigate(Routes.MAP) {
        popUpTo(Routes.HOME)
        launchSingleTop = true
    }
}
