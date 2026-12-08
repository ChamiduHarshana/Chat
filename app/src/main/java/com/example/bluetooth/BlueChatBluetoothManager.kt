package com.example.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.ParcelUuid
import com.example.data.entity.DeliveryStatus
import com.example.data.repository.ChatRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

class BlueChatBluetoothManager(
    private val context: Context,
    private val repository: ChatRepository
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val _isBluetoothEnabled = MutableStateFlow(bluetoothAdapter?.isEnabled == true)
    val isBluetoothEnabled: StateFlow<Boolean> = _isBluetoothEnabled.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _isAdvertising = MutableStateFlow(false)
    val isAdvertising: StateFlow<Boolean> = _isAdvertising.asStateFlow()

    private val _nearbyPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val nearbyPeers: StateFlow<List<DiscoveredPeer>> = _nearbyPeers.asStateFlow()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _transportMode = MutableStateFlow(TransportMode.NONE)
    val transportMode: StateFlow<TransportMode> = _transportMode.asStateFlow()

    private val _activePeerAddress = MutableStateFlow<String?>(null)
    val activePeerAddress: StateFlow<String?> = _activePeerAddress.asStateFlow()

    private val _activePeerName = MutableStateFlow<String?>(null)
    val activePeerName: StateFlow<String?> = _activePeerName.asStateFlow()

    private val _negotiatedMtu = MutableStateFlow(BluetoothConstants.DEFAULT_MTU)
    val negotiatedMtu: StateFlow<Int> = _negotiatedMtu.asStateFlow()

    private val _debugLogs = MutableStateFlow<List<BluetoothLogEntry>>(emptyList())
    val debugLogs: StateFlow<List<BluetoothLogEntry>> = _debugLogs.asStateFlow()

    @Volatile
    var currentOpenChatAddress: String? = null

    @Volatile
    var currentOpenGroupId: String? = null

    @Volatile
    var localDisplayName: String = "BlueChat User"

    @Volatile
    var localAge: String = ""

    @Volatile
    var localPhoneNumber: String = ""

    @Volatile
    var localHidePhoneNumber: Boolean = true

    @Volatile
    var autoReconnectEnabled: Boolean = true

    @Volatile
    var userPausedVisibility: Boolean = false

    @Volatile
    var ghostMode: Boolean = false

    var onP2pSignalReceived: ((peerAddress: String, peerName: String, signal: String) -> Unit)? = null
    var onDropOfferReceived: ((peerAddress: String, offer: ReassembledPacket.DropOffer) -> Unit)? = null
    var onDropResponseReceived: ((peerAddress: String, response: ReassembledPacket.DropResponse) -> Unit)? = null
    var onMeshRelayReceived: ((peerAddress: String, packet: ReassembledPacket.MeshRelay) -> Unit)? = null
    var onSosAlertReceived: ((peerAddress: String, packet: ReassembledPacket.SosAlert) -> Unit)? = null
    var onPttSignalReceived: ((peerAddress: String, signal: ReassembledPacket.PttSignal) -> Unit)? = null
    var onCallSignalReceived: ((peerAddress: String, signal: ReassembledPacket.CallSignal) -> Unit)? = null
    var onIncomingMessageNotification: ((title: String, body: String, peerAddress: String, peerName: String) -> Unit)? = null

    private val logIdGen = AtomicLong(1L)
    private val reassembler = ChunkReassembler()
    private val txMutex = Mutex()
    private val gattQueue = GattOperationQueue { level, msg -> appendLog(level, "GattQueue", msg) }

    // BLE Client state
    private var bluetoothGatt: BluetoothGatt? = null
    private var clientWriteCharacteristic: BluetoothGattCharacteristic? = null

    // BLE Server state
    private var gattServer: BluetoothGattServer? = null
    private var serverNotifyCharacteristic: BluetoothGattCharacteristic? = null
    private var connectedServerDevice: BluetoothDevice? = null

    // Classic RFCOMM state
    private var rfcommAcceptThread: RfcommAcceptThread? = null
    private var rfcommConnectThread: RfcommConnectThread? = null
    private var rfcommConnectedThread: RfcommConnectedThread? = null

    // Lifecycle & Reconnect state
    private var userInitiatedDisconnect = false
    private var reconnectJob: Job? = null
    private var scanTimeoutJob: Job? = null
    private var ambientCleanupJob: Job? = null
    private var lastAttemptedAddress: String? = null
    private var lastAttemptedName: String? = null
    private var isReceiverRegistered = false

    private val discoveredMap = LinkedHashMap<String, DiscoveredPeer>()

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val enabled = state == BluetoothAdapter.STATE_ON
                    _isBluetoothEnabled.value = enabled
                    appendLog(
                        BluetoothLogLevel.INFO,
                        "Adapter",
                        "Bluetooth state changed: ${bluetoothStateName(state)}"
                    )
                    if (!enabled) {
                        stopScanning()
                        stopVisibility()
                        disconnect(userInitiated = true)
                    }
                }
            }
        }
    }

    init {
        registerAdapterReceiver()
        appendLog(BluetoothLogLevel.INFO, "Manager", "BlueChatBluetoothManager initialized")
    }

    fun refreshBluetoothState() {
        _isBluetoothEnabled.value = bluetoothAdapter?.isEnabled == true
    }

    private fun registerAdapterReceiver() {
        if (isReceiverRegistered) return
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(bluetoothStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(bluetoothStateReceiver, filter)
        }
        isReceiverRegistered = true
    }

    // -------------------------------------------------------------------------
    // Scanning (BLE) & Ambient AirDrop Discovery
    // -------------------------------------------------------------------------

    fun setGhostMode(enabled: Boolean) {
        ghostMode = enabled
        if (enabled) {
            stopAdvertisingOnly()
            setupGattServer()
            startRfcommAcceptThread()
            appendLog(BluetoothLogLevel.INFO, "Ghost", "Ghost Mode enabled: hidden from radar while scanning/receiving")
        } else if (!userPausedVisibility && _isBluetoothEnabled.value &&
            BluetoothPermissionHelper.hasBluetoothPermissions(appContext)
        ) {
            startVisibility()
        }
    }

    fun startAmbientDiscovery() {
        refreshBluetoothState()
        if (!_isBluetoothEnabled.value) return
        if (!BluetoothPermissionHelper.hasBluetoothPermissions(appContext)) return
        if (ghostMode) {
            setupGattServer()
            startRfcommAcceptThread()
        } else if (!userPausedVisibility && !_isAdvertising.value) {
            startVisibility()
        }
        if (!_isScanning.value) {
            startScanning(continuous = true)
        }
    }

    fun pauseAmbientDiscovery() {
        ambientCleanupJob?.cancel()
        ambientCleanupJob = null
        if (_isScanning.value) {
            stopScanning()
        }
    }

    @SuppressLint("MissingPermission")
    fun startScanning(continuous: Boolean = false) {
        refreshBluetoothState()
        if (!_isBluetoothEnabled.value) {
            appendLog(BluetoothLogLevel.WARN, "Scan", "Cannot scan: Bluetooth is OFF")
            return
        }
        if (!BluetoothPermissionHelper.hasScanPermission(appContext)) {
            appendLog(BluetoothLogLevel.WARN, "Scan", "Cannot scan: Missing scan permission")
            return
        }
        val scanner: BluetoothLeScanner? = bluetoothAdapter?.bluetoothLeScanner
        if (scanner == null) {
            appendLog(BluetoothLogLevel.ERROR, "Scan", "BluetoothLeScanner unavailable on this device")
            return
        }
        if (_isScanning.value) return

        if (!continuous) {
            discoveredMap.clear()
            _nearbyPeers.value = emptyList()
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BluetoothConstants.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(
                if (continuous) ScanSettings.SCAN_MODE_BALANCED else ScanSettings.SCAN_MODE_LOW_LATENCY
            )
            .build()

        try {
            scanner.startScan(listOf(filter), settings, leScanCallback)
            _isScanning.value = true
            appendLog(
                BluetoothLogLevel.INFO,
                "Scan",
                if (continuous) "Ambient AirDrop BLE radar active" else "Started BLE scan for BlueChat UUID 0000ffe0..."
            )
            scanTimeoutJob?.cancel()
            ambientCleanupJob?.cancel()
            if (continuous) {
                ambientCleanupJob = scope.launch {
                    while (_isScanning.value) {
                        delay(12_000L)
                        val cutoff = System.currentTimeMillis() - 45_000L
                        synchronized(discoveredMap) {
                            val removed = discoveredMap.entries.removeAll { it.value.lastSeenTimestamp < cutoff }
                            if (removed) {
                                _nearbyPeers.value = discoveredMap.values.sortedByDescending { it.rssi }
                            }
                        }
                    }
                }
            } else {
                scanTimeoutJob = scope.launch {
                    delay(25_000L)
                    if (_isScanning.value) {
                        stopScanning()
                        appendLog(BluetoothLogLevel.INFO, "Scan", "Auto-stopped scan after 25s window")
                    }
                }
            }
        } catch (e: SecurityException) {
            appendLog(BluetoothLogLevel.ERROR, "Scan", "SecurityException starting scan: ${e.message}")
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.ERROR, "Scan", "Failed to start scan: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScanning() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        ambientCleanupJob?.cancel()
        ambientCleanupJob = null
        if (!_isScanning.value) return
        _isScanning.value = false
        try {
            if (BluetoothPermissionHelper.hasScanPermission(appContext)) {
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(leScanCallback)
            }
            appendLog(BluetoothLogLevel.INFO, "Scan", "Stopped BLE scan")
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.WARN, "Scan", "Error stopping scan: ${e.message}")
        }
    }

    private val leScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val scanRecordName = result.scanRecord?.deviceName
            val deviceName = if (BluetoothPermissionHelper.hasConnectPermission(appContext)) {
                runCatching { device.name }.getOrNull()
            } else {
                null
            }
            val resolvedName = scanRecordName?.takeIf { it.isNotBlank() }
                ?: deviceName?.takeIf { it.isNotBlank() }
                ?: "BlueChat Peer"

            var isNewPeer = false
            synchronized(discoveredMap) {
                val prev = discoveredMap[address]
                isNewPeer = prev == null
                val peer = DiscoveredPeer(
                    address = address,
                    name = if (resolvedName == "BlueChat Peer" && prev != null) prev.name else resolvedName,
                    rssi = result.rssi,
                    lastSeenTimestamp = System.currentTimeMillis(),
                    isBlueChatService = true,
                    avatarLocalPath = prev?.avatarLocalPath,
                    phoneNumber = prev?.phoneNumber
                )
                discoveredMap[address] = peer
                _nearbyPeers.value = discoveredMap.values.sortedByDescending { it.rssi }
                if (isNewPeer) {
                    appendLog(BluetoothLogLevel.INFO, "Scan", "Found peer ${peer.name} ($address) RSSI ${result.rssi} dBm")
                }
            }
            if (isNewPeer) {
                scope.launch {
                    val known = repository.getPeerOnce(address)
                    if (known != null) {
                        synchronized(discoveredMap) {
                            discoveredMap[address]?.let { curr ->
                                discoveredMap[address] = curr.copy(
                                    name = known.name.ifBlank { curr.name },
                                    avatarLocalPath = known.avatarLocalPath ?: curr.avatarLocalPath,
                                    phoneNumber = known.phoneNumber ?: curr.phoneNumber
                                )
                                _nearbyPeers.value = discoveredMap.values.sortedByDescending { it.rssi }
                            }
                        }
                    }
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _isScanning.value = false
            appendLog(BluetoothLogLevel.ERROR, "Scan", "BLE Scan failed with errorCode=$errorCode")
        }
    }

    // -------------------------------------------------------------------------
    // Visibility: BLE GATT Server + BLE Advertising + Classic RFCOMM Listener
    // -------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    fun startVisibility() {
        if (ghostMode) {
            setupGattServer()
            startRfcommAcceptThread()
            appendLog(BluetoothLogLevel.INFO, "Ghost", "BLE broadcast skipped while Ghost Mode is active")
            return
        }
        userPausedVisibility = false
        refreshBluetoothState()
        if (!_isBluetoothEnabled.value) {
            appendLog(BluetoothLogLevel.WARN, "Advertise", "Cannot become visible: Bluetooth is OFF")
            return
        }
        if (!BluetoothPermissionHelper.hasAdvertisePermission(appContext) ||
            !BluetoothPermissionHelper.hasConnectPermission(appContext)
        ) {
            appendLog(BluetoothLogLevel.WARN, "Advertise", "Missing BLUETOOTH_ADVERTISE / CONNECT permission")
            return
        }
        if (_isAdvertising.value) return

        setupGattServer()
        startRfcommAcceptThread()

        val advertiser: BluetoothLeAdvertiser? = bluetoothAdapter?.bluetoothLeAdvertiser
        if (advertiser == null) {
            appendLog(BluetoothLogLevel.WARN, "Advertise", "BLE Advertising unsupported; RFCOMM host active")
            _isAdvertising.value = true
            BlueChatForegroundService.startOrUpdate(
                appContext,
                "Visible over Classic RFCOMM • ${localDisplayName}"
            )
            return
        }

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .build()

        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(BluetoothConstants.SERVICE_UUID))
            .build()

        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        try {
            advertiser.startAdvertising(settings, advData, scanResponse, advertiseCallback)
            _isAdvertising.value = true
            BlueChatForegroundService.startOrUpdate(
                appContext,
                "Visible to nearby devices as $localDisplayName"
            )
            appendLog(BluetoothLogLevel.INFO, "Advertise", "Advertising BLE service 0000ffe0...")
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.ERROR, "Advertise", "Failed to start advertising: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertisingOnly() {
        _isAdvertising.value = false
        try {
            if (BluetoothPermissionHelper.hasAdvertisePermission(appContext)) {
                bluetoothAdapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
            }
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.WARN, "Advertise", "Error stopping advertising: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopVisibility(byUser: Boolean = false) {
        if (byUser) userPausedVisibility = true
        stopAdvertisingOnly()
        stopRfcommAcceptThread()
        if (_connectionState.value == ConnectionState.Disconnected) {
            closeGattServer()
            BlueChatForegroundService.stop(appContext)
        }
        appendLog(BluetoothLogLevel.INFO, "Advertise", "Stopped advertising (Hidden Mode)")
    }

    private val advertiseCallback: AdvertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            _isAdvertising.value = true
            appendLog(BluetoothLogLevel.INFO, "Advertise", "BLE Advertising active")
        }

        @SuppressLint("MissingPermission")
        override fun onStartFailure(errorCode: Int) {
            if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE) {
                appendLog(BluetoothLogLevel.WARN, "Advertise", "Scan response too large; retrying compact ADV")
                val advertiser = bluetoothAdapter?.bluetoothLeAdvertiser ?: return
                val settings = AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setConnectable(true)
                    .setTimeout(0)
                    .build()
                val compactData = AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .addServiceUuid(ParcelUuid(BluetoothConstants.SERVICE_UUID))
                    .build()
                runCatching { advertiser.startAdvertising(settings, compactData, advertiseCallback) }
                return
            }
            _isAdvertising.value = false
            appendLog(BluetoothLogLevel.ERROR, "Advertise", "BLE Advertising failed code=$errorCode")
        }
    }

    @SuppressLint("MissingPermission")
    private fun setupGattServer() {
        if (gattServer != null) return
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) return

        val server = bluetoothManager?.openGattServer(appContext, gattServerCallback)
        if (server == null) {
            appendLog(BluetoothLogLevel.ERROR, "GattServer", "Unable to open BluetoothGattServer")
            return
        }

        val service = BluetoothGattService(
            BluetoothConstants.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val characteristic = BluetoothGattCharacteristic(
            BluetoothConstants.CHARACTERISTIC_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_WRITE or
                BluetoothGattCharacteristic.PERMISSION_READ
        )
        val cccd = BluetoothGattDescriptor(
            BluetoothConstants.CCCD_UUID,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        )
        characteristic.addDescriptor(cccd)
        service.addCharacteristic(characteristic)

        server.addService(service)
        gattServer = server
        serverNotifyCharacteristic = characteristic
        appendLog(BluetoothLogLevel.INFO, "GattServer", "GATT Server ready with 0000ffe0 / 0000ffe1")
    }

    @SuppressLint("MissingPermission")
    private fun closeGattServer() {
        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        serverNotifyCharacteristic = null
        connectedServerDevice = null
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val address = device.address ?: return
            val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "BlueChat Peer"
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedServerDevice = device
                _activePeerAddress.value = address
                _activePeerName.value = name
                _transportMode.value = TransportMode.BLE_GATT_SERVER
                _connectionState.value = ConnectionState.Connected
                lastAttemptedAddress = address
                lastAttemptedName = name
                appendLog(BluetoothLogLevel.INFO, "GattServer", "Client connected: $name ($address)")
                scope.launch {
                    repository.upsertDiscoveredOrConnectedPeer(address, name, -60, isConnected = true)
                    BlueChatForegroundService.startOrUpdate(appContext, "Connected to $name")
                    delay(350L)
                    sendHelloFrame()
                    flushQueuedMessages(address)
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (connectedServerDevice?.address == address) {
                    connectedServerDevice = null
                    gattQueue.cancelPending()
                    appendLog(BluetoothLogLevel.WARN, "GattServer", "Client disconnected: $address (status=$status)")
                    handleConnectionDropped(address)
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice?, mtu: Int) {
            _negotiatedMtu.value = mtu.coerceAtLeast(BluetoothConstants.DEFAULT_MTU)
            appendLog(BluetoothLogLevel.INFO, "GattServer", "MTU updated by client: $mtu bytes")
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
            }
            appendLog(BluetoothLogLevel.INFO, "GattServer", "CCCD subscribed by ${device.address}")
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
            }
            if (characteristic.uuid == BluetoothConstants.CHARACTERISTIC_UUID && value != null) {
                connectedServerDevice = device
                if (_transportMode.value == TransportMode.NONE) {
                    _transportMode.value = TransportMode.BLE_GATT_SERVER
                    _connectionState.value = ConnectionState.Connected
                    _activePeerAddress.value = device.address
                }
                handleIncomingBytes(device.address, value)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice?, status: Int) {
            gattQueue.onOperationCompleted(status == BluetoothGatt.GATT_SUCCESS)
        }
    }

    // -------------------------------------------------------------------------
    // Connecting (BLE GATT Client -> Classic RFCOMM fallback)
    // -------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    fun connectToPeer(address: String, displayNameHint: String? = null) {
        refreshBluetoothState()
        if (!_isBluetoothEnabled.value) {
            appendLog(BluetoothLogLevel.WARN, "Connect", "Cannot connect: Bluetooth is OFF")
            return
        }
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) {
            appendLog(BluetoothLogLevel.WARN, "Connect", "Missing BLUETOOTH_CONNECT permission")
            return
        }
        val adapter = bluetoothAdapter ?: return
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            appendLog(BluetoothLogLevel.ERROR, "Connect", "Invalid Bluetooth address: $address")
            return
        }

        reconnectJob?.cancel()
        userInitiatedDisconnect = false
        lastAttemptedAddress = address
        lastAttemptedName = displayNameHint ?: _activePeerName.value ?: "BlueChat Peer"

        closeActiveClientConnectionsOnly()

        _activePeerAddress.value = address
        _activePeerName.value = lastAttemptedName
        _connectionState.value = ConnectionState.Connecting
        _negotiatedMtu.value = BluetoothConstants.DEFAULT_MTU

        appendLog(BluetoothLogLevel.INFO, "Connect", "Connecting via BLE GATT to $address (${lastAttemptedName})...")
        BlueChatForegroundService.startOrUpdate(appContext, "Connecting to ${lastAttemptedName}...")

        try {
            bluetoothGatt = device.connectGatt(appContext, false, gattClientCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.ERROR, "Connect", "BLE connectGatt exception: ${e.message}")
            connectViaRfcommFallback(device)
        }
    }

    suspend fun ensureConnectedAndAwaitReady(
        address: String,
        displayNameHint: String? = null,
        timeoutMs: Long = 10_000L
    ): Boolean {
        if (_connectionState.value == ConnectionState.Connected && _activePeerAddress.value == address) {
            return true
        }
        connectToPeer(address, displayNameHint)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (_connectionState.value == ConnectionState.Connected && _activePeerAddress.value == address) {
                return true
            }
            if (_connectionState.value == ConnectionState.Disconnected && _activePeerAddress.value == address) {
                return false
            }
            delay(120L)
        }
        return _connectionState.value == ConnectionState.Connected && _activePeerAddress.value == address
    }

    private val gattClientCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device.address
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                appendLog(BluetoothLogLevel.INFO, "GattClient", "Connected to $address; negotiating MTU 512...")
                _transportMode.value = TransportMode.BLE_GATT_CLIENT
                scope.launch {
                    val mtuOk = gattQueue.enqueue("requestMtu") {
                        gatt.requestMtu(BluetoothConstants.TARGET_MTU)
                    }
                    if (!mtuOk) {
                        appendLog(BluetoothLogLevel.WARN, "GattClient", "MTU request fallback to default 23")
                    }
                    gattQueue.enqueue("discoverServices") {
                        gatt.discoverServices()
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                appendLog(BluetoothLogLevel.WARN, "GattClient", "Disconnected from $address (status=$status)")
                gattQueue.cancelPending()
                runCatching { gatt.close() }
                if (bluetoothGatt == gatt) {
                    bluetoothGatt = null
                    clientWriteCharacteristic = null
                }
                if (status == 133 && !userInitiatedDisconnect) {
                    appendLog(BluetoothLogLevel.WARN, "GattClient", "GATT 133 error; trying Classic RFCOMM fallback")
                    connectViaRfcommFallback(gatt.device)
                } else {
                    handleConnectionDropped(address)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _negotiatedMtu.value = mtu.coerceAtLeast(BluetoothConstants.DEFAULT_MTU)
                appendLog(BluetoothLogLevel.INFO, "GattClient", "Negotiated MTU: $mtu bytes")
            }
            gattQueue.onOperationCompleted(status == BluetoothGatt.GATT_SUCCESS)
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            gattQueue.onOperationCompleted(status == BluetoothGatt.GATT_SUCCESS)
            if (status != BluetoothGatt.GATT_SUCCESS) {
                appendLog(BluetoothLogLevel.ERROR, "GattClient", "Service discovery failed status=$status")
                connectViaRfcommFallback(gatt.device)
                return
            }

            val service = gatt.getService(BluetoothConstants.SERVICE_UUID)
            val char = service?.getCharacteristic(BluetoothConstants.CHARACTERISTIC_UUID)
            if (service == null || char == null) {
                appendLog(BluetoothLogLevel.WARN, "GattClient", "BlueChat GATT UUID not found; trying RFCOMM fallback")
                runCatching { gatt.disconnect(); gatt.close() }
                bluetoothGatt = null
                connectViaRfcommFallback(gatt.device)
                return
            }

            clientWriteCharacteristic = char
            gatt.setCharacteristicNotification(char, true)

            scope.launch {
                val cccd = char.getDescriptor(BluetoothConstants.CCCD_UUID)
                if (cccd != null) {
                    gattQueue.enqueue("enableNotifyCCCD") {
                        writeCccdDescriptor(gatt, cccd)
                    }
                }

                val address = gatt.device.address
                val peerName = lastAttemptedName ?: runCatching { gatt.device.name }.getOrNull() ?: "BlueChat Peer"
                _activePeerAddress.value = address
                _activePeerName.value = peerName
                _connectionState.value = ConnectionState.Connected
                _transportMode.value = TransportMode.BLE_GATT_CLIENT

                repository.upsertDiscoveredOrConnectedPeer(address, peerName, -60, isConnected = true)
                BlueChatForegroundService.startOrUpdate(appContext, "Connected to $peerName")
                appendLog(BluetoothLogLevel.INFO, "GattClient", "Channel ready with $peerName ($address)")

                sendHelloFrame()
                flushQueuedMessages(address)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            gattQueue.onOperationCompleted(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            gattQueue.onOperationCompleted(status == BluetoothGatt.GATT_SUCCESS)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                if (characteristic.uuid == BluetoothConstants.CHARACTERISTIC_UUID) {
                    handleIncomingBytes(gatt.device.address, bytes)
                }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == BluetoothConstants.CHARACTERISTIC_UUID) {
                handleIncomingBytes(gatt.device.address, value)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCccdDescriptor(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    // -------------------------------------------------------------------------
    // Classic Bluetooth RFCOMM Fallback
    // -------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startRfcommAcceptThread() {
        if (rfcommAcceptThread != null) return
        val adapter = bluetoothAdapter ?: return
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) return
        rfcommAcceptThread = RfcommAcceptThread(adapter).also { it.start() }
    }

    private fun stopRfcommAcceptThread() {
        rfcommAcceptThread?.cancel()
        rfcommAcceptThread = null
    }

    private fun connectViaRfcommFallback(device: BluetoothDevice) {
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) return
        rfcommConnectThread?.cancel()
        _connectionState.value = ConnectionState.Connecting
        appendLog(BluetoothLogLevel.INFO, "RFCOMM", "Attempting Classic RFCOMM socket to ${device.address}")
        rfcommConnectThread = RfcommConnectThread(device).also { it.start() }
    }

    private inner class RfcommAcceptThread(adapter: BluetoothAdapter) : Thread("BlueChat-RfcommAccept") {
        @SuppressLint("MissingPermission")
        private val serverSocket: BluetoothServerSocket? = try {
            adapter.listenUsingRfcommWithServiceRecord(
                BluetoothConstants.RFCOMM_SERVICE_NAME,
                BluetoothConstants.SERVICE_UUID
            )
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.WARN, "RFCOMM", "RFCOMM listener unavailable: ${e.message}")
            null
        }

        override fun run() {
            val socket = try {
                serverSocket?.accept()
            } catch (_: IOException) {
                null
            }
            if (socket != null) {
                onRfcommSocketConnected(socket)
            }
        }

        fun cancel() {
            runCatching { serverSocket?.close() }
        }
    }

    private inner class RfcommConnectThread(private val device: BluetoothDevice) : Thread("BlueChat-RfcommConnect") {
        @SuppressLint("MissingPermission")
        private val socket: BluetoothSocket? = try {
            device.createRfcommSocketToServiceRecord(BluetoothConstants.SERVICE_UUID)
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.ERROR, "RFCOMM", "Socket creation failed: ${e.message}")
            null
        }

        @SuppressLint("MissingPermission")
        override fun run() {
            val sock = socket ?: run {
                handleConnectionDropped(device.address)
                return
            }
            try {
                if (BluetoothPermissionHelper.hasScanPermission(appContext)) {
                    bluetoothAdapter?.cancelDiscovery()
                }
                sock.connect()
                onRfcommSocketConnected(sock)
            } catch (e: IOException) {
                appendLog(BluetoothLogLevel.ERROR, "RFCOMM", "RFCOMM connect failed: ${e.message}")
                runCatching { sock.close() }
                handleConnectionDropped(device.address)
            }
        }

        fun cancel() {
            runCatching { socket?.close() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun onRfcommSocketConnected(socket: BluetoothSocket) {
        rfcommConnectedThread?.cancel()
        val device = socket.remoteDevice
        val address = device.address
        val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: lastAttemptedName
            ?: "BlueChat Peer"

        _activePeerAddress.value = address
        _activePeerName.value = name
        _transportMode.value = TransportMode.CLASSIC_RFCOMM
        _connectionState.value = ConnectionState.Connected
        _negotiatedMtu.value = BluetoothConstants.TARGET_MTU
        lastAttemptedAddress = address
        lastAttemptedName = name

        rfcommConnectedThread = RfcommConnectedThread(socket).also { it.start() }
        appendLog(BluetoothLogLevel.INFO, "RFCOMM", "Classic RFCOMM connected to $name ($address)")

        scope.launch {
            repository.upsertDiscoveredOrConnectedPeer(address, name, -55, isConnected = true)
            BlueChatForegroundService.startOrUpdate(appContext, "Connected to $name (RFCOMM)")
            sendHelloFrame()
            flushQueuedMessages(address)
        }
    }

    private inner class RfcommConnectedThread(private val socket: BluetoothSocket) : Thread("BlueChat-RfcommIO") {
        private val input = DataInputStream(socket.inputStream)
        private val output = DataOutputStream(socket.outputStream)

        override fun run() {
            try {
                while (!isInterrupted) {
                    val length = input.readUnsignedShort()
                    if (length <= 0 || length > 4096) continue
                    val buffer = ByteArray(length)
                    input.readFully(buffer)
                    handleIncomingBytes(socket.remoteDevice.address, buffer)
                }
            } catch (e: IOException) {
                appendLog(BluetoothLogLevel.WARN, "RFCOMM", "RFCOMM stream closed: ${e.message}")
                handleConnectionDropped(socket.remoteDevice.address)
            }
        }

        fun writeFrame(frame: ByteArray): Boolean {
            return try {
                synchronized(output) {
                    output.writeShort(frame.size)
                    output.write(frame)
                    output.flush()
                }
                true
            } catch (e: IOException) {
                appendLog(BluetoothLogLevel.ERROR, "RFCOMM", "RFCOMM write error: ${e.message}")
                false
            }
        }

        fun cancel() {
            interrupt()
            runCatching { socket.close() }
        }
    }

    // -------------------------------------------------------------------------
    // Outgoing & Incoming Message Pipeline (Chunked + FIFO Serialized)
    // -------------------------------------------------------------------------

    fun sendMessage(peerAddress: String, peerName: String, text: String, queueIfOffline: Boolean = false) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        val isConnectedToPeer = _connectionState.value == ConnectionState.Connected &&
            _activePeerAddress.value == peerAddress

        val wireId = PacketCodec.nextMessageId()

        scope.launch {
            if (!isConnectedToPeer) {
                if (queueIfOffline) {
                    repository.saveOutgoingMessage(
                        peerAddress = peerAddress,
                        peerName = peerName,
                        text = trimmed,
                        wireMessageId = wireId,
                        initialStatus = DeliveryStatus.QUEUED
                    )
                    appendLog(BluetoothLogLevel.INFO, "TX", "Queued offline message #$wireId for $peerAddress")
                }
                return@launch
            }

            val rowId = repository.saveOutgoingMessage(
                peerAddress = peerAddress,
                peerName = peerName,
                text = trimmed,
                wireMessageId = wireId,
                initialStatus = DeliveryStatus.SENDING
            )
            val sent = transmitMessageFrames(wireId, trimmed)
            repository.updateMessageStatus(
                rowId,
                if (sent) DeliveryStatus.SENT else DeliveryStatus.FAILED
            )
        }
    }

    private suspend fun flushQueuedMessages(peerAddress: String) {
        val queued = repository.getQueuedMessagesForPeer(peerAddress)
        if (queued.isEmpty()) return
        appendLog(BluetoothLogLevel.INFO, "TX", "Flushing ${queued.size} queued message(s) to $peerAddress")
        for (msg in queued) {
            if (_connectionState.value != ConnectionState.Connected) break
            repository.updateMessageStatus(msg.id, DeliveryStatus.SENDING)
            val sent = transmitMessageFrames(msg.wireMessageId, msg.text)
            repository.updateMessageStatus(
                msg.id,
                if (sent) DeliveryStatus.SENT else DeliveryStatus.FAILED
            )
        }
    }

    fun sendGroupTextMessage(
        groupId: String,
        groupName: String,
        memberAddresses: List<String>,
        memberNames: List<String>,
        text: String
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val wireId = PacketCodec.nextMessageId()
        val isConnectedToAnyMember = _connectionState.value == ConnectionState.Connected &&
            (_activePeerAddress.value in memberAddresses || memberAddresses.isEmpty())

        scope.launch {
            val rowId = repository.saveGroupTextMessage(
                groupId = groupId,
                groupName = groupName,
                memberAddresses = memberAddresses,
                memberNames = memberNames,
                senderAddress = "ME",
                senderName = localDisplayName,
                text = trimmed,
                isSentByMe = true,
                wireMessageId = wireId,
                initialStatus = if (isConnectedToAnyMember) DeliveryStatus.SENDING else DeliveryStatus.SENT,
                isGroupOpen = true
            )
            if (isConnectedToAnyMember) {
                val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                    .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
                val frames = PacketCodec.encodeGroupText(
                    msgId = wireId,
                    groupId = groupId,
                    groupName = groupName,
                    senderName = localDisplayName,
                    memberAddressesCsv = memberAddresses.joinToString(","),
                    memberNamesCsv = memberNames.joinToString(","),
                    text = trimmed,
                    maxPacketBytes = maxPacket
                )
                val sent = txMutex.withLock {
                    var ok = true
                    for (frame in frames) {
                        if (!sendSingleFrame(frame)) {
                            ok = false
                            break
                        }
                    }
                    ok
                }
                repository.updateGroupMessageStatus(
                    rowId,
                    if (sent) DeliveryStatus.SENT else DeliveryStatus.FAILED
                )
                appendLog(BluetoothLogLevel.TX, "Group", "Sent group msg #$wireId to '$groupName'")
            }
        }
    }

    fun sendP2pControlSignal(signal: String) {
        if (_connectionState.value != ConnectionState.Connected) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodeP2pSignal(signal, maxPacket)
            txMutex.withLock {
                for (frame in frames) {
                    sendSingleFrame(frame)
                }
            }
            appendLog(BluetoothLogLevel.TX, "WiFiP2P", "Control signal: $signal")
        }
    }

    suspend fun sendDropOfferFrames(
        offerId: String,
        fileCount: Int,
        totalSizeBytes: Long,
        primaryFileName: String,
        primaryMimeType: String,
        avatarBase64: String,
        thumbnailBase64: String
    ): Boolean {
        if (_connectionState.value != ConnectionState.Connected) return false
        val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
            .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val frames = PacketCodec.encodeDropOffer(
            offerId = offerId,
            senderName = localDisplayName,
            senderPhone = localPhoneNumber,
            hidePhoneNumber = localHidePhoneNumber,
            fileCount = fileCount,
            totalSizeBytes = totalSizeBytes,
            primaryFileName = primaryFileName,
            primaryMimeType = primaryMimeType,
            avatarBase64 = avatarBase64,
            thumbnailBase64 = thumbnailBase64,
            maxPacketBytes = maxPacket
        )
        return txMutex.withLock {
            var ok = true
            for (frame in frames) {
                if (!sendSingleFrame(frame)) {
                    ok = false
                    break
                }
            }
            ok
        }.also {
            appendLog(BluetoothLogLevel.TX, "AirDrop", "Sent DropOffer $offerId ($fileCount items, ok=$it)")
        }
    }

    fun sendDropResponse(offerId: String, accepted: Boolean) {
        if (_connectionState.value != ConnectionState.Connected) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodeDropResponse(offerId, accepted, maxPacket)
            txMutex.withLock {
                for (frame in frames) {
                    sendSingleFrame(frame)
                }
            }
            appendLog(BluetoothLogLevel.TX, "AirDrop", "Sent DropResponse $offerId accepted=$accepted")
        }
    }

    fun sendMeshRelay(
        packetId: String,
        originAddress: String,
        originName: String,
        targetAddress: String,
        hopCount: Int,
        maxHops: Int,
        payloadText: String
    ) {
        if (_connectionState.value != ConnectionState.Connected) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodeMeshRelay(
                packetId = packetId,
                originAddress = originAddress,
                originName = originName,
                targetAddress = targetAddress,
                hopCount = hopCount,
                maxHops = maxHops,
                payloadText = payloadText,
                maxPacketBytes = maxPacket
            )
            txMutex.withLock {
                for (frame in frames) {
                    sendSingleFrame(frame)
                }
            }
        }
    }

    fun sendSosAlert(
        alertId: String,
        senderName: String,
        note: String,
        hopCount: Int,
        maxHops: Int
    ) {
        if (_connectionState.value != ConnectionState.Connected) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodeSosAlert(
                alertId = alertId,
                senderName = senderName,
                note = note,
                hopCount = hopCount,
                maxHops = maxHops,
                maxPacketBytes = maxPacket
            )
            txMutex.withLock {
                for (frame in frames) {
                    sendSingleFrame(frame)
                }
            }
        }
    }

    fun sendReaction(wireMessageId: Int, groupId: String?, reaction: String?) {
        if (wireMessageId <= 0 || _connectionState.value != ConnectionState.Connected) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodeReaction(wireMessageId, groupId, reaction, maxPacket)
            txMutex.withLock {
                for (frame in frames) {
                    sendSingleFrame(frame)
                }
            }
        }
    }

    fun sendPttSignal(channelId: String, speakerName: String, action: String, hostIp: String, port: Int) {
        if (_connectionState.value != ConnectionState.Connected) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodePttSignal(channelId, speakerName, action, hostIp, port, maxPacket)
            txMutex.withLock {
                for (frame in frames) {
                    sendSingleFrame(frame)
                }
            }
        }
    }

    fun sendCallSignal(
        callId: String,
        callerName: String,
        action: String,
        hostIp: String,
        port: Int,
        videoEnabled: Boolean
    ) {
        if (_connectionState.value != ConnectionState.Connected) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodeCallSignal(callId, callerName, action, hostIp, port, videoEnabled, maxPacket)
            txMutex.withLock {
                for (frame in frames) {
                    sendSingleFrame(frame)
                }
            }
        }
    }

    fun pushUpdatedProfileToPeer() {
        if (_connectionState.value != ConnectionState.Connected) return
        scope.launch {
            sendHelloFrame()
        }
    }

    suspend fun sendMeshRelayFrames(
        packetId: String,
        originAddress: String,
        originName: String,
        targetAddress: String,
        hopCount: Int,
        maxHops: Int,
        body: String
    ): Boolean {
        if (_connectionState.value != ConnectionState.Connected) return false
        val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
            .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val frames = PacketCodec.encodeMeshRelay(
            packetId, originAddress, originName, targetAddress, hopCount, maxHops, body, maxPacket
        )
        return txMutex.withLock {
            var ok = true
            for (frame in frames) {
                if (!sendSingleFrame(frame)) {
                    ok = false
                    break
                }
            }
            ok
        }
    }

    suspend fun sendSosAlertFrames(
        alertId: String,
        originAddress: String,
        originName: String,
        hopCount: Int,
        maxHops: Int,
        note: String
    ): Boolean {
        if (_connectionState.value != ConnectionState.Connected) return false
        val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
            .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val frames = PacketCodec.encodeSosAlert(
            alertId, originAddress, originName, hopCount, maxHops, note, maxPacket
        )
        return txMutex.withLock {
            var ok = true
            for (frame in frames) {
                if (!sendSingleFrame(frame)) {
                    ok = false
                    break
                }
            }
            ok
        }
    }

    fun sendReaction(wireMessageId: Int, reaction: String, groupId: String = "") {
        if (_connectionState.value != ConnectionState.Connected || wireMessageId <= 0) return
        scope.launch {
            val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
                .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
            val frames = PacketCodec.encodeReaction(wireMessageId, reaction, groupId, maxPacket)
            txMutex.withLock {
                for (frame in frames) sendSingleFrame(frame)
            }
        }
    }

    suspend fun sendPttSignalFrames(
        channelId: String,
        action: String,
        speakerName: String,
        tcpPort: Int,
        hostIp: String
    ): Boolean {
        if (_connectionState.value != ConnectionState.Connected) return false
        val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
            .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val frames = PacketCodec.encodePttSignal(channelId, action, speakerName, tcpPort, hostIp, maxPacket)
        return txMutex.withLock {
            var ok = true
            for (frame in frames) {
                if (!sendSingleFrame(frame)) {
                    ok = false
                    break
                }
            }
            ok
        }
    }

    suspend fun sendCallSignalFrames(
        callId: String,
        action: String,
        callerName: String,
        videoEnabled: Boolean,
        tcpPort: Int,
        hostIp: String
    ): Boolean {
        if (_connectionState.value != ConnectionState.Connected) return false
        val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
            .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val frames = PacketCodec.encodeCallSignal(
            callId, action, callerName, videoEnabled, tcpPort, hostIp, maxPacket
        )
        return txMutex.withLock {
            var ok = true
            for (frame in frames) {
                if (!sendSingleFrame(frame)) {
                    ok = false
                    break
                }
            }
            ok
        }
    }

    private suspend fun sendHelloFrame() {
        val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
            .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val frames = PacketCodec.encodeHello(
            displayName = localDisplayName,
            age = localAge,
            phoneNumber = localPhoneNumber,
            hidePhoneNumber = localHidePhoneNumber,
            maxPacketBytes = maxPacket
        )
        txMutex.withLock {
            for (frame in frames) {
                sendSingleFrame(frame)
            }
        }
        appendLog(
            BluetoothLogLevel.TX,
            "HELLO",
            "Sent identity '$localDisplayName' (phoneHidden=$localHidePhoneNumber)"
        )
    }

    private suspend fun transmitMessageFrames(wireId: Int, text: String): Boolean {
        val maxPacket = (_negotiatedMtu.value - BluetoothConstants.ATT_OVERHEAD)
            .coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val frames = PacketCodec.encodeText(wireId, text, maxPacket)
        appendLog(
            BluetoothLogLevel.TX,
            "MSG",
            "Sending msg #$wireId (${text.length} chars) in ${frames.size} chunk(s), maxPacket=$maxPacket"
        )
        return txMutex.withLock {
            var allOk = true
            for ((idx, frame) in frames.withIndex()) {
                val ok = sendSingleFrame(frame)
                if (!ok) {
                    appendLog(BluetoothLogLevel.ERROR, "TX", "Failed sending chunk ${idx + 1}/${frames.size} of #$wireId")
                    allOk = false
                    break
                }
            }
            allOk
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendSingleFrame(frame: ByteArray): Boolean {
        return when (_transportMode.value) {
            TransportMode.BLE_GATT_CLIENT -> {
                val gatt = bluetoothGatt ?: return false
                val char = clientWriteCharacteristic ?: return false
                gattQueue.enqueue("writeCharacteristic(${frame.size}B)") {
                    writeCharacteristicCompat(gatt, char, frame)
                }
            }
            TransportMode.BLE_GATT_SERVER -> {
                val server = gattServer ?: return false
                val char = serverNotifyCharacteristic ?: return false
                val device = connectedServerDevice ?: return false
                gattQueue.enqueue("notifyCharacteristic(${frame.size}B)") {
                    notifyCharacteristicCompat(server, device, char, frame)
                }
            }
            TransportMode.CLASSIC_RFCOMM -> {
                rfcommConnectedThread?.writeFrame(frame) ?: false
            }
            TransportMode.NONE -> false
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                characteristic,
                data,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            ) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            characteristic.value = data
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private fun notifyCharacteristicCompat(
        server: BluetoothGattServer,
        device: BluetoothDevice,
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(device, characteristic, false, data) ==
                BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = data
            @Suppress("DEPRECATION")
            server.notifyCharacteristicChanged(device, characteristic, false)
        }
    }

    private fun handleIncomingBytes(peerAddress: String, bytes: ByteArray) {
        val packet = reassembler.onFrameReceived(peerAddress, bytes) ?: return
        when (packet) {
            is ReassembledPacket.Hello -> {
                appendLog(
                    BluetoothLogLevel.RX,
                    "HELLO",
                    "Peer $peerAddress identified as '${packet.displayName}' (phoneShared=${packet.phoneNumber != null})"
                )
                _activePeerName.value = packet.displayName
                scope.launch {
                    repository.updatePeerProfile(
                        address = peerAddress,
                        name = packet.displayName,
                        phoneNumber = packet.phoneNumber,
                        age = packet.age
                    )
                }
            }
            is ReassembledPacket.TextMessage -> {
                appendLog(BluetoothLogLevel.RX, "MSG", "Received msg #${packet.msgId} (${packet.text.length} chars) from $peerAddress")
                scope.launch {
                    val peerName = _activePeerName.value ?: "BlueChat Peer"
                    val isOpen = currentOpenChatAddress == peerAddress
                    repository.saveIncomingMessage(
                        peerAddress = peerAddress,
                        peerName = peerName,
                        text = packet.text,
                        isChatCurrentlyOpen = isOpen
                    )
                    if (!isOpen) {
                        onIncomingMessageNotification?.invoke(peerName, packet.text, peerAddress, peerName)
                    }
                    if (packet.msgId > 0) {
                        txMutex.withLock {
                            sendSingleFrame(PacketCodec.encodeAck(packet.msgId))
                        }
                    }
                }
            }
            is ReassembledPacket.GroupTextMessage -> {
                appendLog(BluetoothLogLevel.RX, "Group", "Received group msg in '${packet.groupName}' from ${packet.senderName}")
                scope.launch {
                    val isGroupOpen = currentOpenGroupId == packet.groupId
                    repository.saveGroupTextMessage(
                        groupId = packet.groupId,
                        groupName = packet.groupName,
                        memberAddresses = (packet.memberAddresses + peerAddress).distinct(),
                        memberNames = (packet.memberNames + packet.senderName).distinct(),
                        senderAddress = peerAddress,
                        senderName = packet.senderName,
                        text = packet.text,
                        isSentByMe = false,
                        wireMessageId = packet.msgId,
                        initialStatus = DeliveryStatus.DELIVERED,
                        isGroupOpen = isGroupOpen
                    )
                    if (!isGroupOpen) {
                        onIncomingMessageNotification?.invoke(
                            "${packet.groupName} • ${packet.senderName}",
                            packet.text,
                            peerAddress,
                            packet.senderName
                        )
                    }
                }
            }
            is ReassembledPacket.Ack -> {
                appendLog(BluetoothLogLevel.RX, "ACK", "Delivery confirmed for msg #${packet.msgId}")
                scope.launch {
                    repository.markMessageDeliveredByWireId(peerAddress, packet.msgId)
                }
            }
            is ReassembledPacket.P2pSignal -> {
                val peerName = _activePeerName.value ?: "BlueChat Peer"
                onP2pSignalReceived?.invoke(peerAddress, peerName, packet.signal)
            }
            is ReassembledPacket.DropOffer -> {
                appendLog(BluetoothLogLevel.RX, "AirDrop", "Received DropOffer ${packet.offerId} from ${packet.senderName}")
                onDropOfferReceived?.invoke(peerAddress, packet)
            }
            is ReassembledPacket.DropResponse -> {
                appendLog(BluetoothLogLevel.RX, "AirDrop", "Received DropResponse ${packet.offerId} accepted=${packet.accepted}")
                onDropResponseReceived?.invoke(peerAddress, packet)
            }
            is ReassembledPacket.MeshRelay -> {
                onMeshRelayReceived?.invoke(peerAddress, packet)
            }
            is ReassembledPacket.SosAlert -> {
                onSosAlertReceived?.invoke(peerAddress, packet)
            }
            is ReassembledPacket.ReactionEvent -> {
                scope.launch {
                    if (!packet.groupId.isNullOrBlank()) {
                        repository.applyRemoteGroupReaction(packet.groupId, packet.wireMessageId, packet.reaction)
                    } else {
                        repository.applyRemoteReaction(peerAddress, packet.wireMessageId, packet.reaction)
                    }
                }
            }
            is ReassembledPacket.PttSignal -> {
                onPttSignalReceived?.invoke(peerAddress, packet)
            }
            is ReassembledPacket.CallSignal -> {
                onCallSignalReceived?.invoke(peerAddress, packet)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Disconnect & Auto-Reconnect (up to 3 retries)
    // -------------------------------------------------------------------------

    fun manualReconnect() {
        val address = _activePeerAddress.value ?: lastAttemptedAddress ?: return
        val name = _activePeerName.value ?: lastAttemptedName
        connectToPeer(address, name)
    }

    fun disconnect(userInitiated: Boolean = true) {
        userInitiatedDisconnect = userInitiated
        reconnectJob?.cancel()
        reconnectJob = null
        closeActiveClientConnectionsOnly()
        connectedServerDevice = null
        _connectionState.value = ConnectionState.Disconnected
        _transportMode.value = TransportMode.NONE
        scope.launch {
            repository.resetAllConnectedFlags()
        }
        if (!_isAdvertising.value) {
            BlueChatForegroundService.stop(appContext)
        } else {
            BlueChatForegroundService.startOrUpdate(
                appContext,
                "Visible to nearby devices as $localDisplayName"
            )
        }
        appendLog(BluetoothLogLevel.INFO, "Disconnect", "Disconnected (userInitiated=$userInitiated)")
    }

    @SuppressLint("MissingPermission")
    private fun closeActiveClientConnectionsOnly() {
        gattQueue.cancelPending()
        reassembler.clear()
        runCatching {
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
        }
        bluetoothGatt = null
        clientWriteCharacteristic = null
        rfcommConnectThread?.cancel()
        rfcommConnectThread = null
        rfcommConnectedThread?.cancel()
        rfcommConnectedThread = null
    }

    private fun handleConnectionDropped(peerAddress: String) {
        _transportMode.value = TransportMode.NONE
        scope.launch {
            repository.setPeerConnected(peerAddress, false)
        }

        if (userInitiatedDisconnect || !autoReconnectEnabled || !_isBluetoothEnabled.value) {
            _connectionState.value = ConnectionState.Disconnected
            return
        }

        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            for (attempt in 1..BluetoothConstants.MAX_RECONNECT_ATTEMPTS) {
                if (userInitiatedDisconnect || !_isBluetoothEnabled.value) {
                    _connectionState.value = ConnectionState.Disconnected
                    return@launch
                }
                _connectionState.value = ConnectionState.Reconnecting(
                    attempt = attempt,
                    maxAttempts = BluetoothConstants.MAX_RECONNECT_ATTEMPTS
                )
                appendLog(
                    BluetoothLogLevel.WARN,
                    "Reconnect",
                    "Unexpected drop from $peerAddress — retry $attempt/${BluetoothConstants.MAX_RECONNECT_ATTEMPTS}"
                )
                delay(1500L * attempt)
                if (_connectionState.value == ConnectionState.Connected) {
                    return@launch
                }
                attemptSingleReconnect(peerAddress)
                delay(3500L)
                if (_connectionState.value == ConnectionState.Connected) {
                    appendLog(BluetoothLogLevel.INFO, "Reconnect", "Reconnected on attempt $attempt")
                    return@launch
                }
            }
            appendLog(BluetoothLogLevel.ERROR, "Reconnect", "All 3 reconnection attempts exhausted; peer offline")
            _connectionState.value = ConnectionState.Disconnected
        }
    }

    @SuppressLint("MissingPermission")
    private fun attemptSingleReconnect(address: String) {
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) return
        val device = runCatching { bluetoothAdapter?.getRemoteDevice(address) }.getOrNull() ?: return
        closeActiveClientConnectionsOnly()
        try {
            bluetoothGatt = device.connectGatt(
                appContext,
                false,
                gattClientCallback,
                BluetoothDevice.TRANSPORT_LE
            )
        } catch (e: Exception) {
            appendLog(BluetoothLogLevel.ERROR, "Reconnect", "Retry connectGatt failed: ${e.message}")
        }
    }

    fun clearLogs() {
        _debugLogs.value = emptyList()
    }

    fun appendLog(level: BluetoothLogLevel, tag: String, message: String) {
        val entry = BluetoothLogEntry(
            id = logIdGen.getAndIncrement(),
            timestamp = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = message
        )
        _debugLogs.update { current ->
            (listOf(entry) + current).take(200)
        }
    }

    private fun bluetoothStateName(state: Int): String = when (state) {
        BluetoothAdapter.STATE_OFF -> "OFF"
        BluetoothAdapter.STATE_TURNING_ON -> "TURNING_ON"
        BluetoothAdapter.STATE_ON -> "ON"
        BluetoothAdapter.STATE_TURNING_OFF -> "TURNING_OFF"
        else -> "UNKNOWN($state)"
    }
}
