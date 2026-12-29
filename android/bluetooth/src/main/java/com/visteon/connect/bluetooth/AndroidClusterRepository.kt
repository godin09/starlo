package com.visteon.connect.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import com.visteon.connect.bluetooth.ble.Backoff
import com.visteon.connect.bluetooth.ble.BleScanner
import com.visteon.connect.bluetooth.ble.GattClient
import com.visteon.connect.bluetooth.ble.GattEvent
import com.visteon.connect.bluetooth.ble.GattException
import com.visteon.connect.bluetooth.ble.PiSendQueue
import com.visteon.connect.bluetooth.ble.ClassicFrames
import com.visteon.connect.core.permissions.AppPermissions
import com.visteon.connect.domain.model.BleLogDirection
import com.visteon.connect.domain.model.BleLogEntry
import com.visteon.connect.domain.model.ClusterConnectionState
import com.visteon.connect.domain.model.ClusterDevice
import com.visteon.connect.domain.model.LinkStats
import com.visteon.connect.domain.protocol.PiProtocol
import com.visteon.connect.domain.protocol.PiProtocol.MessageType
import com.visteon.connect.domain.repository.ClusterRepository
import com.visteon.connect.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * BLE link to the Raspberry Pi cluster, protocol v1 (BLE_PROTOCOL.md, Pi C++ ble_gateway.cpp).
 *
 * - Scans for the advertised name or service UUID, for a bounded time.
 * - Requires an **existing bond** before opening the link, then connects (LE) and negotiates the MTU. The
 *   Pi's characteristics need an encrypted link and an allow-listed, bonded phone (VISTEON_BLE_PHONE on
 *   the Pi). The app never starts pairing, and stops after an authentication or encryption failure.
 * - Discovers all five characteristics. Position, navigation and route are required; telemetry and
 *   control are optional with older gateways.
 * - Waits [AUTHORIZATION_GRACE_MS] for the Pi's 1-second presence poll to authorize the link, then
 *   sends 12-byte-header fragments with acknowledged writes, one GATT operation at a time, each
 *   at most MTU âˆ’ 3 bytes (the Pi ignores long/offset writes).
 * - Position/navigation go ahead of route fragments ([PiSendQueue]); newer replaces stale.
 * - Remembers the cluster and reconnects (quick retries, then a low-power background connect).
 *
 * A successful write is transport-level only; control changes also require a snapshot ACK.
 */
@SuppressLint("MissingPermission") // every path checks AppPermissions.hasBluetooth via ready()
class AndroidClusterRepository(
    context: Context,
    private val settings: SettingsRepository,
) : ClusterRepository {

    internal val syncLink = com.visteon.connect.bluetooth.ble.CockpitSync()
    fun bindControls(read: () -> Boolean, apply: (Boolean) -> Unit, end: () -> Unit) {
        syncLink.isMuted=read
        syncLink.setRemoteMute=apply
        syncLink.endGuidance=end
    }
    fun userGuidanceMute(mute:Boolean) = syncLink.submit(1, if(mute) 1 else 0)
    var destinationHandler: (suspend (org.json.JSONObject) -> org.json.JSONObject)? = null
    var voiceListenHandler: (suspend (String) -> org.json.JSONObject)? = null

    private val appContext = context.applicationContext
    private val manager: BluetoothManager? = appContext.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val prefs = appContext.getSharedPreferences("cluster_ble_pi", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _connectionState = MutableStateFlow(evaluate())
    override val connectionState: StateFlow<ClusterConnectionState> = _connectionState.asStateFlow()

    private val _linkReady = MutableStateFlow(false)
    override val linkReady: StateFlow<Boolean> = _linkReady.asStateFlow()

    private val _stats = MutableStateFlow(LinkStats())
    override val linkStats: StateFlow<LinkStats> = _stats.asStateFlow()

    private val _scanResults = MutableStateFlow<List<ClusterDevice>>(emptyList())
    override val scanResults: StateFlow<List<ClusterDevice>> = _scanResults.asStateFlow()

    private val _log = MutableStateFlow<List<BleLogEntry>>(emptyList())
    override val log: StateFlow<List<BleLogEntry>> = _log.asStateFlow()

    private val _remembered = MutableStateFlow(readRemembered())
    override val rememberedDevice: StateFlow<Pair<String, String?>?> = _remembered.asStateFlow()

    private var scanJob: Job? = null
    private var linkJob: Job? = null

    /** Held for a link's whole life including cleanup, so an old link can't close its successor's client. */
    private val linkLock = Mutex()

    /** Set after a fatal setup or security failure: no automatic reconnect until the user taps Connect. */
    @Volatile private var needsUserAction = false
    @Volatile private var client: GattClient? = null
    @Volatile private var mtu = DEFAULT_MTU

    /** Message IDs start from the clock so a restarted app never collides with assemblies still pending on the Pi. */
    @Volatile private var classicNav=false
    private val queue = PiSendQueue(System.currentTimeMillis() / 1000) { if(classicNav) 500 else PiProtocol.payloadSizeForMtu(mtu) }
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Address we want to be connected to; null after a user disconnect. */
    @Volatile private var target: String? = _remembered.value?.first

    private val adapterReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_OFF -> {
                    event("Bluetooth turned off")
                    stopLink()
                    scanJob?.cancel()
                    _connectionState.value = evaluate()
                }
                BluetoothAdapter.STATE_ON -> {
                    event("Bluetooth turned on")
                    _connectionState.value = evaluate()
                    resumeIfWanted()
                }
            }
        }
    }

    init {
        // Application-scoped: lives as long as the process (see AppContainer).
        ContextCompat.registerReceiver(
            appContext, adapterReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        resumeIfWanted()
    }

    // ---- State ---------------------------------------------------------------------------

    private fun ready(): Boolean {
        val a = adapter ?: return false
        return appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
            AppPermissions.hasBluetooth(appContext) && runCatching { a.isEnabled }.getOrDefault(false)
    }

    private fun evaluate(): ClusterConnectionState {
        val hasLe = appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val a = adapter
        return when {
            !hasLe || a == null -> ClusterConnectionState.Unsupported
            !AppPermissions.hasBluetooth(appContext) -> ClusterConnectionState.PermissionRequired
            !runCatching { a.isEnabled }.getOrDefault(false) -> ClusterConnectionState.BluetoothOff
            else -> ClusterConnectionState.Disconnected
        }
    }

    override fun refresh() {
        val busy = linkJob?.isActive == true || scanJob?.isActive == true
        val keepError = needsUserAction && _connectionState.value is ClusterConnectionState.Error
        if (!ready() || (!busy && !keepError)) _connectionState.value = evaluate()
        resumeIfWanted()
    }

    private fun resumeIfWanted() {
        val address = target ?: return
        if (needsUserAction || scanJob?.isActive == true) return
        if (ready() && linkJob?.isActive != true) startLink(address, passive = true)
    }

    // ---- Scanning ------------------------------------------------------------------------

    override fun startScan() {
        if (!ready()) {
            _connectionState.value = evaluate()
            return
        }
        if (_connectionState.value is ClusterConnectionState.Connected) return
        val a = adapter ?: return
        scanJob?.cancel()
        scanJob = scope.launch {
            val cfg = settings.settings.first().ble
            val service = runCatching { UUID.fromString(cfg.serviceUuid) }.getOrNull()
            target = null
            stopLink() // an explicit scan replaces any pending connect or background wait
            val bonded = runCatching { a.bondedDevices.toList() }.getOrDefault(emptyList())
            val addresses = bonded.map { it.address }.toSet()
            _scanResults.value = bonded.filter { device ->
                device.address == _remembered.value?.first ||
                    (cfg.deviceName.isNotBlank() && runCatching { device.name.equals(cfg.deviceName, true) }.getOrDefault(false))
            }.map { device -> ClusterDevice(device.address, runCatching { device.name }.getOrNull(), Int.MIN_VALUE, false, 0L, true) }
            _connectionState.value = ClusterConnectionState.Scanning
            event("Scanning for \"${cfg.deviceName}\" / ${cfg.serviceUuid}")
            try {
                withTimeoutOrNull(SCAN_DURATION_MS) {
                    BleScanner(a).scan(cfg.deviceName, service).collect { d ->
                        _scanResults.update { list -> (list.filterNot { it.address == d.address } + d.copy(savedPairing = d.address in addresses)).sortedWith(compareByDescending<ClusterDevice> { it.savedPairing }.thenByDescending { it.rssi }) }
                    }
                }
                event("Scan finished: ${_scanResults.value.size} device(s)")
                if (_connectionState.value == ClusterConnectionState.Scanning) _connectionState.value = evaluate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error(e.message ?: "Scan failed")
                _connectionState.value = ClusterConnectionState.Error(e.message ?: "Scan failed")
            }
        }
    }

    override fun stopScan() {
        if (scanJob?.isActive == true) {
            scanJob?.cancel()
            if (_connectionState.value == ClusterConnectionState.Scanning) _connectionState.value = evaluate()
        }
    }

    // ---- Connection ----------------------------------------------------------------------

    override fun connect(address: String) {
        if (!ready()) {
            _connectionState.value = evaluate()
            return
        }
        scanJob?.cancel()
        if (address != _remembered.value?.first && !runCatching {
                adapter?.bondedDevices?.any { it.address == address && it.bondState == BluetoothDevice.BOND_BONDED } == true
            }.getOrDefault(false)) {
            _connectionState.value = ClusterConnectionState.Error("This device is not paired. Select a paired cluster or pair from the cluster's Settings screen.")
            return
        }
        // Save only after the paired device exposes the expected cluster service.
        target = address
        needsUserAction = false
        startLink(address, passive = false)
    }

    override fun disconnect() {
        target = null
        needsUserAction = false
        stopLink()
        event("Disconnected by user")
        _connectionState.value = evaluate()
    }

    override fun forget() {
        disconnect()
        prefs.edit { clear() }
        _remembered.value = null
    }

    @Synchronized
    private fun stopLink() {
        linkJob?.cancel()
        linkJob = null
        closeClient()
    }

    private fun closeClient() {
        NovaRelay.connected.value = false
        NovaRelay.disable()
        NovaRelay.stop("Connect the cluster first.")
        _linkReady.value = false
        synchronized(queue) { queue.clear() }
        client?.close()
        client = null
    }

    @Synchronized
    private fun startLink(address: String, passive: Boolean) {
        linkJob?.cancel()
        linkJob = scope.launch { linkLock.withLock { runLink(address, passive) } }
    }

    /** Connect â†’ stay connected â†’ on loss retry with backoff â†’ fall back to a passive wait. Runs until cancelled. */
    private suspend fun runLink(address: String, startPassive: Boolean) {
        val backoff = Backoff()
        var passive = startPassive
        while (scope.isActive) {
            if (!ready()) {
                _connectionState.value = evaluate()
                return // the adapter receiver / refresh() restarts us
            }
            val name = _remembered.value?.second
            _connectionState.value = when {
                passive -> ClusterConnectionState.Reconnecting(name, address, backoff.attempt, null)
                backoff.attempt == 0 -> ClusterConnectionState.Connecting(name, address)
                else -> ClusterConnectionState.Reconnecting(name, address, backoff.attempt, 0)
            }
            try {
                session(address, passive) { backoff.reset() }
                event("Link lost")
                passive = false // try a quick direct reconnect first
            } catch (e: TimeoutCancellationException) {
                // Must precede CancellationException (its supertype): a timeout is a retryable failure.
                error("Connection attempt timed out")
            } catch (e: CancellationException) {
                closeClient()
                throw e
            } catch (e: GattException) {
                error(e.message ?: "Bluetooth error")
                val security = GattClient.isSecurityFailure(e.status)
                if (e.fatal || security) {
                    // Wrong UUIDs, no bond or a refused bond: retrying won't help until the user acts.
                    closeClient()
                    needsUserAction = true
                    _connectionState.value = ClusterConnectionState.Error(if (security) SECURITY_MESSAGE else e.message!!)
                    return
                }
            } catch (e: SecurityException) {
                error("Bluetooth permission revoked")
                closeClient()
                _connectionState.value = evaluate()
                return
            } finally {
                closeClient()
            }
            if (backoff.attempt >= DIRECT_ATTEMPTS) {
                if (!passive) event("Waiting for the cluster in the background")
                passive = true
            }
            if (!passive) {
                val wait = backoff.next()
                _connectionState.value = ClusterConnectionState.Reconnecting(name, address, backoff.attempt, wait)
                delay(wait)
            } else {
                backoff.next()
                delay(2_000) // passive connects end on stack errors; avoid a tight loop
            }
        }
    }

    /** One connection lifetime. Returns when the link drops; throws on setup failure. */
    private suspend fun session(address: String, passive: Boolean, onConnected: () -> Unit) {
        val a = adapter ?: throw GattException("Bluetooth unavailable")
        val cfg = settings.settings.first().ble
        val serviceUuid = UUID.fromString(cfg.serviceUuid)
        val required = mapOf(
            MessageType.POSITION to UUID.fromString(cfg.positionUuid),
            MessageType.NAVIGATION to UUID.fromString(cfg.navigationUuid),
            MessageType.ROUTE to UUID.fromString(cfg.routeUuid),
        )
        val optional = listOf("telemetry" to UUID.fromString(cfg.telemetryUuid), "control" to UUID.fromString(cfg.controlUuid))

        val device = awaitSaved(a, address, "before connection")
        event("Using the existing bond (${deviceType(device)})")
        val bondLogger = bondLogger(address)
        ContextCompat.registerReceiver(
            appContext, bondLogger,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED, // system broadcast from the Bluetooth stack
        )
        try {
            runSession(device, cfg.requestedMtu, serviceUuid, required, optional, passive, onConnected)
        } finally {
            runCatching { appContext.unregisterReceiver(bondLogger) }
        }
    }

    private suspend fun runSession(
        device: BluetoothDevice,
        requestedMtu: Int,
        serviceUuid: UUID,
        required: Map<MessageType, UUID>,
        optional: List<Pair<String, UUID>>,
        passive: Boolean,
        onConnected: () -> Unit,
    ) {
        val address = device.address
        val c = GattClient(appContext, device)
        client = c
        event(if (passive) "Waiting for $address" else "Connecting to $address")
        c.connect(autoConnect = passive, timeoutMs = if (passive) null else CONNECT_TIMEOUT_MS)
        event("LE transport open; checking navigation service")

        mtu = runCatching { c.requestMtu(requestedMtu) }.getOrElse {
            if (it is CancellationException && it !is TimeoutCancellationException) throw it
            if (it is GattException && GattClient.isSecurityFailure(it.status)) throw it
            event("MTU request failed, using $DEFAULT_MTU")
            DEFAULT_MTU
        }
        val name = _remembered.value?.takeIf { it.first == address }?.second ?: runCatching { device.name }.getOrNull()

        if (device.bondState == BluetoothDevice.BOND_BONDING) {
            withTimeoutOrNull(60_000L) { while (device.bondState == BluetoothDevice.BOND_BONDING) delay(200) }
        }
        awaitSaved(adapter ?: throw GattException("Bluetooth unavailable"), address, "after connection")

        c.discoverServices()
        val service = c.service(serviceUuid)
            ?: throw GattException("Cluster service $serviceUuid not found. Check the UUIDs in Settings", fatal = true)
        val chars: Map<MessageType, BluetoothGattCharacteristic> = required.mapValues { (type, uuid) ->
            service.getCharacteristic(uuid)
                ?: throw GattException("${type.name.lowercase()} characteristic $uuid missing on the cluster", fatal = true)
        }
        optional.forEach { (label, uuid) ->
            event("${label.replaceFirstChar { it.uppercase() }} characteristic ${if (service.getCharacteristic(uuid) != null) "found" else "not present"}")
        }

        awaitSaved(adapter ?: throw GattException("Bluetooth unavailable"), address, "after discovery")
        if (target != address) throw CancellationException("Cluster changed")
        prefs.edit { putString(KEY_ADDRESS, address).putString(KEY_NAME, name) }
        _remembered.value = address to name
        _connectionState.value = ClusterConnectionState.Connected(name, address, mtu, bonded = true)
        _stats.update { it.copy(payloadPerFragment = PiProtocol.payloadSizeForMtu(mtu), authorizationDenied = false, lastError = null) }
        event("Ready: MTU $mtu, ${PiProtocol.payloadSizeForMtu(mtu)}-byte fragments")
        onConnected()

        coroutineScope {
            val transport=kotlinx.coroutines.CompletableDeferred<ClassicFrames?>()
            val sender = launch(Dispatchers.IO) {
                val frames=transport.await()
                classicNav=frames!=null
                if(classicNav) {
                    event("Navigation via Classic R5")
                    _stats.update { it.copy(payloadPerFragment=500) }
                }
                _linkReady.value = true
                try { runSender(c, chars, frames) }
                finally { _linkReady.value=false; classicNav=false }
            }
            val novaJob = launch {
                try { NovaRelay.serve(device, c, mtu) { _linkReady.value } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { NovaRelay.stop("Starlo paused after a Bluetooth error.") }
                finally {
                    NovaRelay.connected.value = false
                    NovaRelay.enabled.value = false
                }
            }
            val syncJob=launch(Dispatchers.IO) {
                delay(AUTHORIZATION_GRACE_MS)
                if (target!=address || device.bondState!=BluetoothDevice.BOND_BONDED) throw GattException("Selected phone changed")
                try {
                    event("Opening secure Classic sync")
                    com.visteon.connect.bluetooth.ble.classicSync(device,syncLink) { transport.complete(it) }
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) {
                    syncLink.clear()
                    syncLink.state.value=com.visteon.connect.bluetooth.ble.BoardState(note="Secure sync unavailable. Check R5 on the Pi and reconnect.")
                    if (!transport.complete(null)) throw GattException("Classic navigation disconnected")
                    event("Classic sync offline. Using BLE navigation.")
                }
            }
            val destinationJob = launch(Dispatchers.IO) {
                val frames=transport.await()
                val ch = service.getCharacteristic(UUID.fromString("7f510007-9b3d-4fa2-8c1e-6d5b02a10001"))
                var last = ""
                var reply = byteArrayOf()
                while (true) {
                    delay(450)
                    if (!_linkReady.value) continue
                    val search=frames?.takeIf { it.searchSupported }
                    if(search==null && (ch==null || mtu<128)) continue
                    try {
                        val bytes = search?.pollSearch() ?: c.read(requireNotNull(ch))
                        if (bytes.isEmpty()) continue
                        val cmd = org.json.JSONObject(bytes.toString(Charsets.UTF_8))
                        val id = cmd.getString("id")
                        if (last != id) {
                            val response = if (cmd.optString("op") == "voice_listen") {
                            voiceListenHandler?.invoke(id)
                                ?: org.json.JSONObject().put("status", "Phone voice trigger unavailable.")
                        } else {
                            destinationHandler?.invoke(cmd) ?: continue
                        }
                            response.put("id",id)
                            val limit = if(search!=null) 512 else minOf(mtu - 3, 512)
                            val rows = response.optJSONArray("rows")
                            while (rows != null && rows.length() > 0 && response.toString().toByteArray().size > limit)
                                rows.remove(rows.length()-1)
                            if (rows != null && rows.length()==0) response.put("status","No results fit. Try a more specific place.")
                            reply = response.toString().toByteArray()
                            last = id
                        }
                        if(search!=null) search.replySearch(reply)
                        else c.write(requireNotNull(ch),reply,withResponse=true)
                    } catch (e: GattException) {
                        if (GattClient.isSecurityFailure(e.status)) return@launch
                    } catch (e:CancellationException) { throw e }
                    catch (e:java.io.IOException) {
                        if(search!=null) throw e
                        event("Phone request unavailable")
                    }
                    catch (_:Exception) { event("Phone request unavailable") }
                }
            }
            for (ev in c.events) {
                if (ev is GattEvent.Disconnected) {
                    if (GattClient.isSecurityFailure(ev.status)) throw GattException(GattClient.describe(ev.status), ev.status)
                    event(GattClient.describe(ev.status))
                    break
                }
            }
            syncJob.cancel()
            novaJob.cancel()
            destinationJob.cancel()
            sender.cancel()
        }
    }

    /**
     * The app never starts pairing. The Pi accepts it only in its touchscreen pairing window, so a
     * request from here would open a second exchange next to a working music/calls bond.
     */
    private suspend fun awaitSaved(a: BluetoothAdapter, address: String, phase: String): BluetoothDevice {
        var pass = 0
        while (true) {
            if (target != address) throw CancellationException("Cluster changed")
            if (!a.isEnabled) throw GattException("Bluetooth unavailable")
            val known = a.bondedDevices
            val exact = known.firstOrNull { it.address == address }
            if (pass == 0 || pass == 30 || exact != null) {
                val paired = exact?.bondState == BluetoothDevice.BOND_BONDED
                _scanResults.update { rows -> rows.map { if (it.address == address) it.copy(savedPairing = paired) else it } }
            }
            when (bondStep(exact != null, exact?.bondState == BluetoothDevice.BOND_BONDED, pass)) {
                BondStep.READY -> {
                    if (pass > 0) event("Pairing recovered $phase")
                    return checkNotNull(exact)
                }
                BondStep.STOP -> {
                    val reason = when {
                        exact != null -> "Android lists this cluster but its pairing is incomplete."
                        known.isEmpty() -> "Android returned no saved Bluetooth devices."
                        else -> "The saved cluster address is missing from Android's paired devices."
                    }
                    throw GattException("$reason Checked for 15 seconds $phase. Check Android Bluetooth settings, then scan and choose Paired.", fatal = true)
                }
                BondStep.WAIT -> {
                    if (pass == 0) event("Waiting for the existing pairing $phase")
                    delay(500)
                    pass++
                }
            }
        }
    }

    private fun deviceType(device: BluetoothDevice) = when (runCatching { device.type }.getOrNull()) {
        BluetoothDevice.DEVICE_TYPE_CLASSIC -> "Classic only"
        BluetoothDevice.DEVICE_TYPE_LE -> "LE only"
        BluetoothDevice.DEVICE_TYPE_DUAL -> "Classic + LE"
        else -> "type unknown"
    }

    /** Logs pairing that Android itself starts while securing the link (the app can't prevent that). */
    private fun bondLogger(address: String) = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val d = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            if (d?.address != address) return
            val actual = runCatching { d.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
            _scanResults.update { rows -> rows.map { if (it.address == address) it.copy(savedPairing = actual) else it } }
            when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)) {
                BluetoothDevice.BOND_BONDING -> event("Android started pairing on this link (not requested by the app)")
                BluetoothDevice.BOND_BONDED -> event("Android reports the bond is complete")
                BluetoothDevice.BOND_NONE -> event("Android reports the bond was removed or pairing failed")
            }
        }
    }

    // ---- Sending -------------------------------------------------------------------------

    override fun sendRealtime(type: MessageType, json: String): Boolean {
        if (!_linkReady.value) return false
        synchronized(queue) { queue.offerRealtime(type, json) }
        wake.trySend(Unit)
        return true
    }

    override fun sendRoute(routeId: String, json: String): Boolean {
        if (!_linkReady.value) return false
        val total = synchronized(queue) {
            queue.offerRoute(routeId, json)
            queue.routeProgress?.second ?: 0
        }
        _stats.update { it.copy(routeId = routeId, routeFragmentsSent = 0, routeFragmentsTotal = total) }
        event("Route $routeId queued: ${json.length} bytes, $total fragment(s)")
        wake.trySend(Unit)
        return true
    }

    /** Single writer: one acknowledged write at a time, waiting for each completion. */
    private suspend fun runSender(c: GattClient, chars: Map<MessageType, BluetoothGattCharacteristic>, frames:ClassicFrames?) {
        var rejectedRoute:String?=null
        var rejects=0
        while (true) {
            val work = synchronized(queue) { queue.next() }
            if (work == null) {
                wake.receive()
                continue
            }
            try {
                if(frames==null) c.write(chars.getValue(work.type), work.packet, withResponse = true)
                else if(!frames.navigation(work.packet)) {
                    if(work is PiSendQueue.Work.RouteFragment) {
                        if(rejectedRoute!=work.routeId) { rejectedRoute=work.routeId; rejects=0 }
                        synchronized(queue) {
                            if(++rejects<=2 && queue.routeId==null) queue.offerRoute(work.routeId,work.sourceJson)
                        }
                        delay(400)
                    }
                    throw GattException("Pi rejected "+work.type.name)
                }
                onWritten(work)
            } catch (e: java.io.IOException) {
                throw GattException("Classic navigation interrupted")
            } catch (e: TimeoutCancellationException) {
                onWriteFailed(work, GattException("Write timed out"))
            } catch (e: GattException) {
                onWriteFailed(work, e)
                if (GattClient.isSecurityFailure(e.status)) throw e // ends the session; no automatic retry
                if (e.status != null) delay(WRITE_RETRY_DELAY_MS) // don't hammer a cluster that is refusing writes
            }
        }
    }

    private fun onWritten(work: PiSendQueue.Work) {
        val now = System.currentTimeMillis()
        when (work) {
            is PiSendQueue.Work.Realtime -> if (work.last) {
                _stats.update {
                    when (work.type) {
                        MessageType.POSITION -> it.copy(positionsSent = it.positionsSent + 1, lastPositionAtMs = now, authorizationDenied = false)
                        else -> it.copy(navigationsSent = it.navigationsSent + 1, lastNavigationAtMs = now, authorizationDenied = false)
                    }
                }
                log(BleLogDirection.OUT, "${work.type.code} ${work.type.name.lowercase()} (${work.count} frag) ${work.json}")
            }
            is PiSendQueue.Work.RouteFragment -> {
                _stats.update {
                    val done = work.last
                    it.copy(
                        routeFragmentsSent = work.index + 1,
                        routeFragmentsTotal = work.count,
                        routesSent = if (done) it.routesSent + 1 else it.routesSent,
                        lastRouteAtMs = if (done) now else it.lastRouteAtMs,
                        authorizationDenied = false,
                    )
                }
                if (work.last) log(BleLogDirection.OUT, "3 route ${work.routeId}: ${work.count} fragment(s) written")
            }
        }
    }

    private fun onWriteFailed(work: PiSendQueue.Work, e: GattException) {
        val denied = e.status == ATT_INSUFFICIENT_AUTHORIZATION
        val encryption = GattClient.isSecurityFailure(e.status)
        val message = when {
            denied -> "Cluster refused: select this bonded phone for navigation on the touchscreen, then allow time for authorization"
            encryption -> SECURITY_MESSAGE
            else -> "Write failed: ${e.message}"
        }
        synchronized(queue) {
            when (work) {
                is PiSendQueue.Work.Realtime -> queue.abandonRealtime() // the next heartbeat brings fresh data
                is PiSendQueue.Work.RouteFragment -> if(queue.routeId==work.routeId) queue.restartRoute() else Unit // whole route again, new message ID
            }
        }
        _stats.update { it.copy(writeFailures = it.writeFailures + 1, authorizationDenied = denied, lastError = message) }
        error(message)
    }

    // ---- Log -----------------------------------------------------------------------------

    private fun log(direction: BleLogDirection, text: String) {
        val entry = BleLogEntry(System.currentTimeMillis(), direction, text.take(400))
        _log.update { (it + entry).takeLast(LOG_SIZE) }
    }

    private fun event(text: String) = log(BleLogDirection.EVENT, text)
    private fun error(text: String) = log(BleLogDirection.ERROR, text)

    private fun readRemembered(): Pair<String, String?>? =
        prefs.getString(KEY_ADDRESS, null)?.let { it to prefs.getString(KEY_NAME, null) }

    companion object {
        private const val KEY_ADDRESS = "address"
        private const val KEY_NAME = "name"
        const val DEFAULT_MTU = 23
        const val SCAN_DURATION_MS = 12_000L
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val SECURITY_MESSAGE = "The cluster link could not be secured with the existing bond. Stopped, to avoid another pairing request. Tap Connect to try again"

        /** The Pi checks BlueZ for the authorized peer once per second. */
        const val AUTHORIZATION_GRACE_MS = 1_500L
        const val WRITE_RETRY_DELAY_MS = 2_000L

        /** ATT "Insufficient Authorization": BlueZ's answer to org.bluez.Error.NotAuthorized. */
        const val ATT_INSUFFICIENT_AUTHORIZATION = 0x08

        /** Quick direct retries (1, 2, 4, 8 s) before switching to the passive background connect. */
        const val DIRECT_ATTEMPTS = 4
        const val LOG_SIZE = 200
    }
}
