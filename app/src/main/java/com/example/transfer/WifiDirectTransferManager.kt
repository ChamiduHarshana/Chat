package com.example.transfer

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkInfo
import android.net.Uri
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Base64
import com.example.bluetooth.BluetoothLogLevel
import com.example.bluetooth.BluetoothPermissionHelper
import com.example.bluetooth.ReassembledPacket
import com.example.data.entity.TransferDirection
import com.example.data.entity.TransferDirection
import com.example.data.entity.TransferState
import com.example.data.repository.ChatRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class WifiDirectTransferManager(
    private val context: Context,
    private val repository: ChatRepository,
    private val onLog: (BluetoothLogLevel, String, String) -> Unit,
    private val onSendBleControlSignal: (String) -> Unit,
    private val onSendBleDropResponse: (offerId: String, accepted: Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val wifiP2pManager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val p2pChannel: WifiP2pManager.Channel? =
        wifiP2pManager?.initialize(appContext, Looper.getMainLooper(), null)

    private val _p2pConnectionState = MutableStateFlow<P2pConnectionState>(P2pConnectionState.Idle)
    val p2pConnectionState: StateFlow<P2pConnectionState> = _p2pConnectionState.asStateFlow()

    private val _discoveredWifiPeers = MutableStateFlow<List<WifiP2pDevice>>(emptyList())
    val discoveredWifiPeers: StateFlow<List<WifiP2pDevice>> = _discoveredWifiPeers.asStateFlow()

    private val _activeTransfers = MutableStateFlow<Map<Long, ActiveTransferInfo>>(emptyMap())
    val activeTransfers: StateFlow<Map<Long, ActiveTransferInfo>> = _activeTransfers.asStateFlow()

    private val _incomingDropRequest = MutableStateFlow<IncomingDropRequest?>(null)
    val incomingDropRequest: StateFlow<IncomingDropRequest?> = _incomingDropRequest.asStateFlow()

    private val _radarPeerTransfers = MutableStateFlow<Map<String, RadarPeerTransferState>>(emptyMap())
    val radarPeerTransfers: StateFlow<Map<String, RadarPeerTransferState>> = _radarPeerTransfers.asStateFlow()

    private val activeTransferJobs = ConcurrentHashMap<Long, Job>()
    private val activeTransferSockets = ConcurrentHashMap<Long, Socket>()

    // Pre-accept DropOffer / TCP Gate synchronization
    private val outgoingOfferResponses = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val pendingTcpAcceptanceGates = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val acceptedIncomingOffers: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val declinedIncomingOffers: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    private data class PendingOutgoingFile(
        val messageId: Long,
        val offerId: String,
        val peerAddress: String,
        val peerName: String,
        val uri: Uri,
        val metadata: FileMetadata,
        val voiceDurationMs: Long = 0L,
        val groupId: String? = null,
        val groupName: String? = null,
        val batchCount: Int = 1,
        val batchIndex: Int = 0,
        val batchTotalBytes: Long = metadata.fileSize,
        val batchCompletedBeforeBytes: Long = 0L,
        val avatarBytes: ByteArray = ByteArray(0),
        val thumbnailBytes: ByteArray = ByteArray(0)
    )

    private val pendingOutgoingQueue = ConcurrentHashMap<Long, PendingOutgoingFile>()

    @Volatile
    private var currentPeerAddress: String? = null
    @Volatile
    private var currentPeerName: String = "BlueChat Peer"
    @Volatile
    var localDisplayName: String = "BlueChat User"
    @Volatile
    var localPhoneNumber: String = ""
    @Volatile
    var localHidePhoneNumber: Boolean = true
    @Volatile
    var localAvatarPath: String? = null
    @Volatile
    var currentOpenChatAddress: String? = null
    @Volatile
    var currentOpenGroupId: String? = null
    @Volatile
    var lastPeerIpAddress: String? = null

    var onTransferNotification: ((title: String, body: String) -> Unit)? = null

    var onPeerIpResolved: ((String) -> Unit)? = null
    var onTransferNotification: ((title: String, body: String, isError: Boolean) -> Unit)? = null

    private var groupOwnerServerJob: Job? = null
    private var groupOwnerServerSocket: ServerSocket? = null
    private var oneShotPullServerJob: Job? = null
    private var oneShotPullServerSocket: ServerSocket? = null

    private var isReceiverRegistered = false

    private val p2pReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    onLog(
                        BluetoothLogLevel.INFO,
                        "WiFiP2P",
                        "Wi-Fi Direct state: ${if (enabled) "ENABLED" else "DISABLED"}"
                    )
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (!BluetoothPermissionHelper.hasWifiP2pPermissions(appContext)) return
                    wifiP2pManager?.requestPeers(p2pChannel) { peerList ->
                        val devices = peerList.deviceList.toList()
                        _discoveredWifiPeers.value = devices
                        onLog(BluetoothLogLevel.INFO, "WiFiP2P", "Discovered ${devices.size} Wi-Fi Direct peer(s)")
                    }
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    val networkInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO, NetworkInfo::class.java)
                    } else {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO)
                    }
                    @Suppress("DEPRECATION")
                    val isP2pConnected = networkInfo?.isConnected == true
                    if (isP2pConnected) {
                        wifiP2pManager?.requestConnectionInfo(p2pChannel) { info ->
                            handleP2pConnectionInfo(info)
                        }
                    } else {
                        stopServerSockets()
                        _p2pConnectionState.value = P2pConnectionState.Idle
                    }
                }
            }
        }
    }

    init {
        registerP2pReceiver()
    }

    private fun registerP2pReceiver() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(p2pReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(p2pReceiver, filter)
        }
        isReceiverRegistered = true
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers() {
        val manager = wifiP2pManager ?: return
        val channel = p2pChannel ?: return
        if (!BluetoothPermissionHelper.hasWifiP2pPermissions(appContext)) {
            onLog(BluetoothLogLevel.WARN, "WiFiP2P", "Missing Wi-Fi Direct permissions")
            return
        }
        _p2pConnectionState.value = P2pConnectionState.Discovering
        manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                onLog(BluetoothLogLevel.INFO, "WiFiP2P", "Peer discovery initiated")
            }

            override fun onFailure(reason: Int) {
                onLog(BluetoothLogLevel.WARN, "WiFiP2P", "Peer discovery failed reason=$reason")
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun connectToWifiPeer(deviceAddress: String) {
        val manager = wifiP2pManager ?: return
        val channel = p2pChannel ?: return
        if (!BluetoothPermissionHelper.hasWifiP2pPermissions(appContext)) return

        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
        }
        _p2pConnectionState.value = P2pConnectionState.Connecting
        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                onLog(BluetoothLogLevel.INFO, "WiFiP2P", "Connecting to Wi-Fi P2P peer $deviceAddress")
            }

            override fun onFailure(reason: Int) {
                onLog(BluetoothLogLevel.ERROR, "WiFiP2P", "Connect failed reason=$reason")
                _p2pConnectionState.value = P2pConnectionState.Error("P2P connect error ($reason)")
            }
        })
    }

    // -------------------------------------------------------------------------
    // AirDrop Batch & Auto-Handshake Drop Pipeline
    // -------------------------------------------------------------------------

    fun sendAirDropBatch(
        peerAddress: String,
        peerName: String,
        uris: List<Uri>,
        ensureBleConnected: suspend (String, String) -> Boolean,
        sendBleDropOffer: suspend (
            offerId: String,
            fileCount: Int,
            totalSizeBytes: Long,
            primaryFileName: String,
            primaryMimeType: String,
            avatarBase64: String,
            thumbnailBase64: String
        ) -> Boolean
    ) {
        if (uris.isEmpty()) return
        currentPeerAddress = peerAddress
        currentPeerName = peerName

        scope.launch {
            val offerId = "drop_${UUID.randomUUID().toString().take(8)}"
            val items = uris.map { uri -> uri to FileStorageHelper.queryFileMetadata(appContext, uri) }
            val totalBatchBytes = items.sumOf { it.second.fileSize }.coerceAtLeast(1L)
            val primaryMeta = items.first().second
            val avatarBytes = FileStorageHelper.encodeFilePathToJpegBytes(localAvatarPath, maxDim = 64, quality = 45)
            val thumbBytes = FileStorageHelper.encodeUriThumbnailToJpegBytes(
                appContext,
                items.first().first,
                primaryMeta.mimeType,
                maxDim = 100,
                quality = 48
            )
            val avatarB64 = if (avatarBytes.isNotEmpty()) Base64.encodeToString(avatarBytes, Base64.NO_WRAP) else ""
            val thumbB64 = if (thumbBytes.isNotEmpty()) Base64.encodeToString(thumbBytes, Base64.NO_WRAP) else ""

            updateRadarPeerState(
                RadarPeerTransferState(
                    peerAddress = peerAddress,
                    peerName = peerName,
                    progress = 0f,
                    state = TransferState.CONNECTING_P2P,
                    statusLabel = "Linking…"
                )
            )

            // Step 1: Ensure BLE handshake & send DropOffer
            val bleReady = ensureBleConnected(peerAddress, peerName)
            var proceedToStream = true

            if (bleReady) {
                val offerSent = sendBleDropOffer(
                    offerId,
                    items.size,
                    totalBatchBytes,
                    primaryMeta.fileName,
                    primaryMeta.mimeType,
                    avatarB64,
                    thumbB64
                )
                if (offerSent) {
                    updateRadarPeerState(
                        RadarPeerTransferState(
                            peerAddress = peerAddress,
                            peerName = peerName,
                            progress = 0f,
                            state = TransferState.CONNECTING_P2P,
                            statusLabel = "Waiting accept…"
                        )
                    )
                    // Start Wi-Fi Direct peer discovery eagerly in background while receiver reads card
                    discoverPeers()
                    onSendBleControlSignal("P2P_REQUEST")

                    val responseDeferred = CompletableDeferred<Boolean>()
                    outgoingOfferResponses[offerId] = responseDeferred
                    val accepted = withTimeoutOrNull(60_000L) { responseDeferred.await() }
                    outgoingOfferResponses.remove(offerId)
                    if (accepted != true) {
                        proceedToStream = false
                        val reason = if (accepted == false) "Declined" else "Timed out"
                        updateRadarPeerState(
                            RadarPeerTransferState(
                                peerAddress = peerAddress,
                                peerName = peerName,
                                progress = 0f,
                                state = TransferState.CANCELLED,
                                statusLabel = reason
                            )
                        )
                        clearRadarStatusAfterDelay(peerAddress, 2800L)
                        return@launch
                    }
                }
            }

            if (!proceedToStream) return@launch

            // Step 2: Insert message records & enqueue high-speed Wi-Fi Direct transfers
            var bytesBefore = 0L
            items.forEachIndexed { idx, (uri, metadata) ->
                val msgId = repository.insertFileMessage(
                    peerAddress = peerAddress,
                    peerName = peerName,
                    fileName = metadata.fileName,
                    fileSize = metadata.fileSize,
                    mimeType = metadata.mimeType,
                    localUri = uri.toString(),
                    isSentByMe = true,
                    transferState = TransferState.CONNECTING_P2P
                )
                enqueueAndDispatchTransfer(
                    PendingOutgoingFile(
                        messageId = msgId,
                        offerId = offerId,
                        peerAddress = peerAddress,
                        peerName = peerName,
                        uri = uri,
                        metadata = metadata,
                        batchCount = items.size,
                        batchIndex = idx,
                        batchTotalBytes = totalBatchBytes,
                        batchCompletedBeforeBytes = bytesBefore,
                        avatarBytes = if (idx == 0) avatarBytes else ByteArray(0),
                        thumbnailBytes = if (idx == 0) thumbBytes else ByteArray(0)
                    )
                )
                bytesBefore += metadata.fileSize
            }
        }
    }

    fun sendFile(
        peerAddress: String,
        peerName: String,
        fileUri: Uri,
        voiceDurationMs: Long = 0L,
        isPeerConnected: Boolean = true
    ) {
        currentPeerAddress = peerAddress
        currentPeerName = peerName

        scope.launch {
            val metadata = FileStorageHelper.queryFileMetadata(appContext, fileUri)
            val initialState = if (isPeerConnected) TransferState.CONNECTING_P2P else TransferState.COMPLETED
            val messageId = repository.insertFileMessage(
                peerAddress = peerAddress,
                peerName = peerName,
                fileName = metadata.fileName,
                fileSize = metadata.fileSize,
                mimeType = metadata.mimeType,
                localUri = fileUri.toString(),
                isSentByMe = true,
                transferState = initialState,
                voiceDurationMs = voiceDurationMs
            )

            if (!isPeerConnected) {
                onLog(BluetoothLogLevel.INFO, "Transfer", "Saved local clip '${metadata.fileName}' while peer offline")
                return@launch
            }

            val offerId = "msg_${messageId}_${UUID.randomUUID().toString().take(6)}"
            acceptedIncomingOffers.add(offerId)
            val avatarBytes = FileStorageHelper.encodeFilePathToJpegBytes(localAvatarPath, maxDim = 64, quality = 45)
            val thumbBytes = FileStorageHelper.encodeUriThumbnailToJpegBytes(
                appContext,
                fileUri,
                metadata.mimeType,
                maxDim = 96,
                quality = 45
            )
            enqueueAndDispatchTransfer(
                PendingOutgoingFile(
                    messageId = messageId,
                    offerId = offerId,
                    peerAddress = peerAddress,
                    peerName = peerName,
                    uri = fileUri,
                    metadata = metadata,
                    voiceDurationMs = voiceDurationMs,
                    avatarBytes = avatarBytes,
                    thumbnailBytes = thumbBytes
                )
            )
        }
    }

    fun sendGroupFile(
        groupId: String,
        groupName: String,
        fileUri: Uri,
        voiceDurationMs: Long = 0L,
        isAnyPeerConnected: Boolean
    ) {
        scope.launch {
            val metadata = FileStorageHelper.queryFileMetadata(appContext, fileUri)
            val initialState = if (isAnyPeerConnected) TransferState.CONNECTING_P2P else TransferState.COMPLETED
            val messageId = repository.insertGroupFileMessage(
                groupId = groupId,
                groupName = groupName,
                senderAddress = "ME",
                senderName = localDisplayName,
                fileName = metadata.fileName,
                fileSize = metadata.fileSize,
                mimeType = metadata.mimeType,
                localUri = fileUri.toString(),
                isSentByMe = true,
                transferState = initialState,
                voiceDurationMs = voiceDurationMs,
                isGroupOpen = true
            )

            if (!isAnyPeerConnected) {
                onLog(BluetoothLogLevel.INFO, "Transfer", "Saved group attachment '${metadata.fileName}' locally")
                return@launch
            }

            val offerId = "grp_${messageId}_${UUID.randomUUID().toString().take(6)}"
            enqueueAndDispatchTransfer(
                PendingOutgoingFile(
                    messageId = messageId,
                    offerId = offerId,
                    peerAddress = currentPeerAddress ?: "GROUP",
                    peerName = localDisplayName,
                    uri = fileUri,
                    metadata = metadata,
                    voiceDurationMs = voiceDurationMs,
                    groupId = groupId,
                    groupName = groupName
                )
            )
        }
    }

    fun handleIncomingBleDropOffer(peerAddress: String, offer: ReassembledPacket.DropOffer) {
        currentPeerAddress = peerAddress
        currentPeerName = offer.senderName
        scope.launch {
            val avatarPath = decodeBase64ToCache(offer.avatarBase64, "avatar_${peerAddress.replace(':', '_')}")
            if (avatarPath != null) {
                repository.updatePeerAvatar(peerAddress, avatarPath)
            }
            repository.updatePeerProfile(
                address = peerAddress,
                name = offer.senderName,
                phoneNumber = offer.senderPhone,
                age = null
            )
            val thumbPath = decodeBase64ToCache(offer.thumbnailBase64, "thumb_${offer.offerId}")
            val cachedPeerAvatar = avatarPath ?: repository.getPeerOnce(peerAddress)?.avatarLocalPath

            _incomingDropRequest.value = IncomingDropRequest(
                id = offer.offerId,
                peerAddress = peerAddress,
                senderName = offer.senderName,
                senderPhone = offer.senderPhone,
                isPhoneHidden = offer.senderPhone.isNullOrBlank(),
                senderDpUri = cachedPeerAvatar?.let { File(it) }?.takeIf { it.exists() }?.let { Uri.fromFile(it) },
                fileName = offer.primaryFileName,
                fileCount = offer.fileCount,
                totalBytes = offer.totalSizeBytes,
                mimeType = offer.primaryMimeType,
                thumbnailPreviewPath = thumbPath,
                awaitingAcceptance = true
            )
        }
    }

    fun handleIncomingBleDropResponse(response: ReassembledPacket.DropResponse) {
        outgoingOfferResponses[response.offerId]?.complete(response.accepted)
    }

    fun acceptIncomingDrop(offerId: String) {
        acceptedIncomingOffers.add(offerId)
        _incomingDropRequest.update { if (it?.id == offerId) null else it }
        pendingTcpAcceptanceGates.remove(offerId)?.complete(true)
        onSendBleDropResponse(offerId, true)
        if (_p2pConnectionState.value !is P2pConnectionState.Connected) {
            discoverPeers()
        }
    }

    fun declineIncomingDrop(offerId: String) {
        declinedIncomingOffers.add(offerId)
        _incomingDropRequest.update { if (it?.id == offerId) null else it }
        pendingTcpAcceptanceGates.remove(offerId)?.complete(false)
        onSendBleDropResponse(offerId, false)
    }

    private fun decodeBase64ToCache(b64: String, prefix: String): String? {
        if (b64.isBlank()) return null
        return runCatching {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            FileStorageHelper.saveJpegBytesToCacheFile(appContext, bytes, prefix)
        }.getOrNull()
    }

    private suspend fun enqueueAndDispatchTransfer(pending: PendingOutgoingFile) {
        updateTransferSnapshot(
            ActiveTransferInfo(
                messageId = pending.messageId,
                fileName = pending.metadata.fileName,
                totalBytes = pending.metadata.fileSize,
                transferredBytes = 0L,
                progress = 0f,
                speedMbps = 0.0,
                state = TransferState.CONNECTING_P2P
            )
        )
        pendingOutgoingQueue[pending.messageId] = pending

        val p2pState = _p2pConnectionState.value
        if (p2pState is P2pConnectionState.Connected) {
            dispatchPendingFile(pending, p2pState)
        } else {
            onLog(
                BluetoothLogLevel.INFO,
                "WiFiP2P",
                "Starting Wi-Fi Direct handshake for '${pending.metadata.fileName}'"
            )
            discoverPeers()
            onSendBleControlSignal("P2P_REQUEST")
            delay(2000L)
            if (_p2pConnectionState.value !is P2pConnectionState.Connected) {
                val candidate = _discoveredWifiPeers.value.firstOrNull()
                if (candidate != null) {
                    connectToWifiPeer(candidate.deviceAddress)
                } else {
                    ensureGroupCreated()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun ensureGroupCreated() {
        val manager = wifiP2pManager ?: return
        val channel = p2pChannel ?: return
        if (!BluetoothPermissionHelper.hasWifiP2pPermissions(appContext)) return
        manager.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                onLog(BluetoothLogLevel.INFO, "WiFiP2P", "Created Wi-Fi Direct group as host")
            }

            override fun onFailure(reason: Int) {
                onLog(BluetoothLogLevel.WARN, "WiFiP2P", "createGroup skipped/failed ($reason)")
            }
        })
    }

    fun handleBleP2pControlSignal(peerAddress: String, peerName: String, signal: String) {
        currentPeerAddress = peerAddress
        currentPeerName = peerName
        when {
            signal == "P2P_REQUEST" -> {
                onLog(BluetoothLogLevel.RX, "WiFiP2P", "Peer requested Wi-Fi Direct channel")
                if (_p2pConnectionState.value !is P2pConnectionState.Connected) {
                    discoverPeers()
                }
            }
            signal.startsWith("P2P_PULL|") -> {
                val port = signal.substringAfter("P2P_PULL|").toIntOrNull() ?: PULL_PORT
                val p2p = _p2pConnectionState.value
                if (p2p is P2pConnectionState.Connected && !p2p.isGroupOwner) {
                    scope.launch {
                        pullFileFromGroupOwner(p2p.groupOwnerAddress, port)
                    }
                }
            }
        }
    }

    private fun handleP2pConnectionInfo(info: WifiP2pInfo) {
        if (!info.groupFormed) return
        val ownerIp = info.groupOwnerAddress?.hostAddress ?: return
        lastPeerIpAddress = ownerIp
        val connected = P2pConnectionState.Connected(
            isGroupOwner = info.isGroupOwner,
            groupOwnerAddress = ownerIp
        )
        _p2pConnectionState.value = connected
        onPeerIpResolved?.invoke(ownerIp)
        onLog(
            BluetoothLogLevel.INFO,
            "WiFiP2P",
            "Group formed (isOwner=${info.isGroupOwner}, ownerIP=$ownerIp)"
        )

        if (info.isGroupOwner) {
            startGroupOwnerPushReceiver()
        }

        pendingOutgoingQueue.values.toList().forEach { pending ->
            dispatchPendingFile(pending, connected)
        }
    }

    private fun dispatchPendingFile(
        pending: PendingOutgoingFile,
        connected: P2pConnectionState.Connected
    ) {
        if (activeTransferJobs.containsKey(pending.messageId)) return
        val job = scope.launch {
            if (!connected.isGroupOwner) {
                pushFileToGroupOwner(pending, connected.groupOwnerAddress)
            } else {
                hostFileForClientPull(pending)
            }
        }
        activeTransferJobs[pending.messageId] = job
    }

    private suspend fun pushFileToGroupOwner(
        pending: PendingOutgoingFile,
        ownerIp: String
    ) {
        var socket: Socket? = null
        try {
            var connectedSocket: Socket? = null
            for (attempt in 1..5) {
                if (!scope.isActive) return
                try {
                    connectedSocket = Socket().apply {
                        connect(InetSocketAddress(ownerIp, PUSH_PORT), 4000)
                    }
                    break
                } catch (_: IOException) {
                    delay(700L)
                }
            }
            socket = connectedSocket ?: throw IOException("Unable to reach Group Owner socket $ownerIp:$PUSH_PORT")
            activeTransferSockets[pending.messageId] = socket
            streamOutgoingFile(pending, socket)
        } catch (e: Exception) {
            onLog(BluetoothLogLevel.ERROR, "Transfer", "Push failed: ${e.message}")
            markTransferFailed(pending)
        } finally {
            activeTransferSockets.remove(pending.messageId)
            activeTransferJobs.remove(pending.messageId)
            pendingOutgoingQueue.remove(pending.messageId)
            runCatching { socket?.close() }
        }
    }

    private suspend fun hostFileForClientPull(pending: PendingOutgoingFile) {
        oneShotPullServerJob?.cancel()
        runCatching { oneShotPullServerSocket?.close() }

        try {
            val server = ServerSocket(PULL_PORT)
            oneShotPullServerSocket = server
            onLog(BluetoothLogLevel.INFO, "Transfer", "Group Owner awaiting pull on port $PULL_PORT")
            onSendBleControlSignal("P2P_PULL|$PULL_PORT")

            val clientSocket = server.accept()
            activeTransferSockets[pending.messageId] = clientSocket
            streamOutgoingFile(pending, clientSocket)
        } catch (e: Exception) {
            onLog(BluetoothLogLevel.ERROR, "Transfer", "Host pull failed: ${e.message}")
            markTransferFailed(pending)
        } finally {
            runCatching { oneShotPullServerSocket?.close() }
            oneShotPullServerSocket = null
            activeTransferSockets.remove(pending.messageId)
            activeTransferJobs.remove(pending.messageId)
            pendingOutgoingQueue.remove(pending.messageId)
        }
    }

    private suspend fun streamOutgoingFile(pending: PendingOutgoingFile, socket: Socket) {
        val resolver = appContext.contentResolver
        val input = resolver.openInputStream(pending.uri)
            ?: throw IOException("Cannot open source URI ${pending.uri}")

        val dataOut = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER_SIZE))
        dataOut.writeInt(MAGIC_HEADER)
        dataOut.writeUTF(pending.offerId)
        dataOut.writeUTF(pending.metadata.fileName)
        dataOut.writeUTF(pending.metadata.mimeType)
        dataOut.writeLong(pending.metadata.fileSize)
        dataOut.writeLong(pending.voiceDurationMs)
        dataOut.writeUTF(pending.groupId ?: "")
        dataOut.writeUTF(pending.groupName ?: "")
        dataOut.writeUTF(localDisplayName)
        dataOut.writeUTF(if (localHidePhoneNumber) "" else localPhoneNumber.trim())
        dataOut.writeInt(pending.batchCount)
        dataOut.writeLong(pending.batchTotalBytes)
        dataOut.writeInt(pending.avatarBytes.size)
        if (pending.avatarBytes.isNotEmpty()) dataOut.write(pending.avatarBytes)
        dataOut.writeInt(pending.thumbnailBytes.size)
        if (pending.thumbnailBytes.isNotEmpty()) dataOut.write(pending.thumbnailBytes)
        dataOut.flush()

        onLog(
            BluetoothLogLevel.TX,
            "Transfer",
            "Streaming '${pending.metadata.fileName}' (${FileStorageHelper.formatBytes(pending.metadata.fileSize)})"
        )

        val buffer = ByteArray(BUFFER_SIZE)
        var sentBytes = 0L
        val startNs = System.nanoTime()
        var lastEmitMs = 0L

        input.use { stream ->
            BufferedInputStream(stream, BUFFER_SIZE).use { buffered ->
                while (true) {
                    val read = buffered.read(buffer)
                    if (read <= 0) break
                    dataOut.write(buffer, 0, read)
                    sentBytes += read

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastEmitMs >= 110L || sentBytes == pending.metadata.fileSize) {
                        lastEmitMs = nowMs
                        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.01)
                        val mbps = (sentBytes / (1024.0 * 1024.0)) / elapsedSec
                        val progress = if (pending.metadata.fileSize > 0) {
                            (sentBytes.toFloat() / pending.metadata.fileSize.toFloat()).coerceIn(0f, 1f)
                        } else 0.5f

                        updateTransferSnapshot(
                            ActiveTransferInfo(
                                messageId = pending.messageId,
                                fileName = pending.metadata.fileName,
                                totalBytes = pending.metadata.fileSize,
                                transferredBytes = sentBytes,
                                progress = progress,
                                speedMbps = mbps,
                                state = TransferState.TRANSFERRING
                            )
                        )
                        updateDbTransferProgress(pending.groupId != null, pending.messageId, progress, TransferState.TRANSFERRING)

                        if (pending.groupId == null) {
                            val batchProgress = ((pending.batchCompletedBeforeBytes + sentBytes).toFloat() /
                                pending.batchTotalBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                            updateRadarPeerState(
                                RadarPeerTransferState(
                                    peerAddress = pending.peerAddress,
                                    peerName = pending.peerName,
                                    progress = batchProgress,
                                    state = TransferState.TRANSFERRING,
                                    statusLabel = "${(batchProgress * 100).toInt()}%",
                                    speedMbps = mbps
                                )
                            )
                        }
                    }
                }
            }
        }
        dataOut.flush()

        val totalElapsed = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.01)
        val avgMbps = (sentBytes / (1024.0 * 1024.0)) / totalElapsed
        onLog(
            BluetoothLogLevel.TX,
            "Transfer",
            "Completed '${pending.metadata.fileName}' at ${String.format("%.2f", avgMbps)} MB/s"
        )
        updateTransferSnapshot(
            ActiveTransferInfo(
                messageId = pending.messageId,
                fileName = pending.metadata.fileName,
                totalBytes = pending.metadata.fileSize,
                transferredBytes = sentBytes,
                progress = 1f,
                speedMbps = avgMbps,
                state = TransferState.COMPLETED
            )
        )
        updateDbTransferProgress(pending.groupId != null, pending.messageId, 1f, TransferState.COMPLETED)
        repository.logTransferHistory(
            peerAddress = pending.peerAddress,
            peerName = pending.peerName,
            fileName = pending.metadata.fileName,
            fileSize = pending.metadata.fileSize,
            mimeType = pending.metadata.mimeType,
            localUri = pending.uri.toString(),
            direction = TransferDirection.SENT,
            state = TransferState.COMPLETED,
            avgSpeedMbps = avgMbps
        )
        onTransferNotification?.invoke(
            "Sent to ${pending.peerName}",
            "${pending.metadata.fileName} (${String.format("%.1f", avgMbps)} MB/s)",
            false
        )

        if (pending.groupId == null && pending.batchIndex >= pending.batchCount - 1) {
            updateRadarPeerState(
                RadarPeerTransferState(
                    peerAddress = pending.peerAddress,
                    peerName = pending.peerName,
                    progress = 1f,
                    state = TransferState.COMPLETED,
                    statusLabel = "Done",
                    speedMbps = avgMbps
                )
            )
            clearRadarStatusAfterDelay(pending.peerAddress, 3200L)
        }
    }

    private fun startGroupOwnerPushReceiver() {
        if (groupOwnerServerJob?.isActive == true) return
        groupOwnerServerJob = scope.launch {
            try {
                val server = ServerSocket(PUSH_PORT)
                groupOwnerServerSocket = server
                onLog(BluetoothLogLevel.INFO, "Transfer", "TCP file receiver listening on port $PUSH_PORT")
                while (isActive) {
                    val client = server.accept()
                    launch { receiveFileFromSocket(client) }
                }
            } catch (e: IOException) {
                onLog(BluetoothLogLevel.WARN, "Transfer", "Push receiver stopped: ${e.message}")
            }
        }
    }

    private suspend fun pullFileFromGroupOwner(ownerIp: String, port: Int) {
        var socket: Socket? = null
        try {
            var connected: Socket? = null
            for (attempt in 1..5) {
                try {
                    connected = Socket().apply { connect(InetSocketAddress(ownerIp, port), 4000) }
                    break
                } catch (_: IOException) {
                    delay(600L)
                }
            }
            socket = connected ?: throw IOException("Pull connect failed $ownerIp:$port")
            receiveFileFromSocket(socket)
        } catch (e: Exception) {
            onLog(BluetoothLogLevel.ERROR, "Transfer", "Pull failed: ${e.message}")
        } finally {
            runCatching { socket?.close() }
        }
    }

    private suspend fun receiveFileFromSocket(socket: Socket) {
        var destUri: Uri? = null
        var messageId: Long = -1L
        var fileName = "file"
        var fileSize = 0L
        var mimeType = "*/*"
        var peerAddr = currentPeerAddress ?: "WIFI_P2P_PEER"
        var senderDisplayName = currentPeerName
        var isGroup = false

        try {
            val dataIn = DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER_SIZE))
            val magic = dataIn.readInt()
            if (magic != MAGIC_HEADER) {
                onLog(BluetoothLogLevel.WARN, "Transfer", "Invalid TCP stream magic header")
                return
            }
            val offerId = dataIn.readUTF()
            fileName = dataIn.readUTF()
            mimeType = dataIn.readUTF()
            fileSize = dataIn.readLong()
            val voiceDurationMs = dataIn.readLong()
            val groupId = dataIn.readUTF().takeIf { it.isNotBlank() }
            val groupName = dataIn.readUTF().takeIf { it.isNotBlank() }
            senderDisplayName = dataIn.readUTF().takeIf { it.isNotBlank() } ?: currentPeerName
            val senderPhone = dataIn.readUTF().takeIf { it.isNotBlank() }
            val fileCount = dataIn.readInt().coerceAtLeast(1)
            val totalBatchBytes = dataIn.readLong().coerceAtLeast(fileSize)

            val avatarLen = dataIn.readInt().coerceIn(0, 65_536)
            val avatarBytes = if (avatarLen > 0) ByteArray(avatarLen).also { dataIn.readFully(it) } else ByteArray(0)
            val thumbLen = dataIn.readInt().coerceIn(0, 131_072)
            val thumbBytes = if (thumbLen > 0) ByteArray(thumbLen).also { dataIn.readFully(it) } else ByteArray(0)

            isGroup = groupId != null
            peerAddr = currentPeerAddress ?: socket.inetAddress.hostAddress ?: "WIFI_P2P_PEER"

            val avatarPath = if (avatarBytes.isNotEmpty()) {
                FileStorageHelper.saveJpegBytesToCacheFile(appContext, avatarBytes, "avatar_${peerAddr.replace(':', '_')}")
            } else {
                repository.getPeerOnce(peerAddr)?.avatarLocalPath
            }
            if (avatarPath != null) {
                repository.updatePeerAvatar(peerAddr, avatarPath)
            }
            repository.updatePeerProfile(peerAddr, senderDisplayName, senderPhone, null)

            // Pre-accept gate for non-group AirDrop transfers
            if (!isGroup) {
                if (declinedIncomingOffers.contains(offerId)) {
                    onLog(BluetoothLogLevel.INFO, "AirDrop", "Rejected declined TCP offer $offerId")
                    return
                }
                if (!acceptedIncomingOffers.contains(offerId)) {
                    val thumbPath = FileStorageHelper.saveJpegBytesToCacheFile(appContext, thumbBytes, "thumb_$offerId")
                    val gate = pendingTcpAcceptanceGates.getOrPut(offerId) { CompletableDeferred() }
                    _incomingDropRequest.value = IncomingDropRequest(
                        id = offerId,
                        peerAddress = peerAddr,
                        senderName = senderDisplayName,
                        senderPhone = senderPhone,
                        isPhoneHidden = senderPhone.isNullOrBlank(),
                        senderDpUri = avatarPath?.let { File(it) }?.takeIf { it.exists() }?.let { Uri.fromFile(it) },
                        fileName = fileName,
                        fileCount = fileCount,
                        totalBytes = totalBatchBytes,
                        mimeType = mimeType,
                        thumbnailPreviewPath = thumbPath,
                        awaitingAcceptance = true
                    )
                    val accepted = withTimeoutOrNull(60_000L) { gate.await() } ?: false
                    pendingTcpAcceptanceGates.remove(offerId)
                    if (!accepted) {
                        onLog(BluetoothLogLevel.INFO, "AirDrop", "Incoming drop $offerId declined before streaming bytes")
                        _incomingDropRequest.update { if (it?.id == offerId) null else it }
                        return
                    }
                    acceptedIncomingOffers.add(offerId)
                }
            }

            val dest = FileStorageHelper.openDestinationStream(appContext, fileName, mimeType)
                ?: throw IOException("Unable to open destination MediaStore/Downloads file")
            destUri = dest.first
            val outStream = dest.second

            messageId = if (groupId != null) {
                repository.insertGroupFileMessage(
                    groupId = groupId,
                    groupName = groupName ?: "Group",
                    senderAddress = peerAddr,
                    senderName = senderDisplayName,
                    fileName = fileName,
                    fileSize = fileSize,
                    mimeType = mimeType,
                    localUri = destUri.toString(),
                    isSentByMe = false,
                    transferState = TransferState.TRANSFERRING,
                    voiceDurationMs = voiceDurationMs,
                    isGroupOpen = currentOpenGroupId == groupId
                )
            } else {
                repository.insertFileMessage(
                    peerAddress = peerAddr,
                    peerName = senderDisplayName,
                    fileName = fileName,
                    fileSize = fileSize,
                    mimeType = mimeType,
                    localUri = destUri.toString(),
                    isSentByMe = false,
                    transferState = TransferState.TRANSFERRING,
                    voiceDurationMs = voiceDurationMs,
                    isChatCurrentlyOpen = currentOpenChatAddress == peerAddr
                )
            }
            activeTransferSockets[messageId] = socket

            onLog(
                BluetoothLogLevel.RX,
                "Transfer",
                "Receiving '$fileName' (${FileStorageHelper.formatBytes(fileSize)})"
            )

            val buffer = ByteArray(BUFFER_SIZE)
            var received = 0L
            val startNs = System.nanoTime()
            var lastEmitMs = 0L

            BufferedOutputStream(outStream, BUFFER_SIZE).use { bufferedOut ->
                while (fileSize <= 0L || received < fileSize) {
                    val toRead = if (fileSize > 0L) {
                        minOf(buffer.size.toLong(), fileSize - received).toInt()
                    } else buffer.size
                    val read = dataIn.read(buffer, 0, toRead)
                    if (read <= 0) break
                    bufferedOut.write(buffer, 0, read)
                    received += read

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastEmitMs >= 110L || received == fileSize) {
                        lastEmitMs = nowMs
                        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.01)
                        val mbps = (received / (1024.0 * 1024.0)) / elapsedSec
                        val progress = if (fileSize > 0) (received.toFloat() / fileSize.toFloat()).coerceIn(0f, 1f) else 0.5f

                        updateTransferSnapshot(
                            ActiveTransferInfo(
                                messageId = messageId,
                                fileName = fileName,
                                totalBytes = fileSize,
                                transferredBytes = received,
                                progress = progress,
                                speedMbps = mbps,
                                state = TransferState.TRANSFERRING
                            )
                        )
                        updateDbTransferProgress(isGroup, messageId, progress, TransferState.TRANSFERRING)
                        if (!isGroup) {
                            updateRadarPeerState(
                                RadarPeerTransferState(
                                    peerAddress = peerAddr,
                                    peerName = senderDisplayName,
                                    progress = progress,
                                    state = TransferState.TRANSFERRING,
                                    statusLabel = "${(progress * 100).toInt()}%",
                                    speedMbps = mbps
                                )
                            )
                        }
                    }
                }
                bufferedOut.flush()
            }

            FileStorageHelper.finalizeSavedFile(appContext, destUri)
            val totalElapsed = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.01)
            val avgMbps = (received / (1024.0 * 1024.0)) / totalElapsed

            updateTransferSnapshot(
                ActiveTransferInfo(
                    messageId = messageId,
                    fileName = fileName,
                    totalBytes = fileSize,
                    transferredBytes = received,
                    progress = 1f,
                    speedMbps = avgMbps,
                    state = TransferState.COMPLETED
                )
            )
            updateDbTransferProgress(isGroup, messageId, 1f, TransferState.COMPLETED, destUri.toString())
            repository.logTransferHistory(
                peerAddress = peerAddr,
                peerName = senderDisplayName,
                fileName = fileName,
                fileSize = fileSize,
                mimeType = mimeType,
                localUri = destUri.toString(),
                direction = TransferDirection.RECEIVED,
                state = TransferState.COMPLETED,
                avgSpeedMbps = avgMbps
            )
            onTransferNotification?.invoke(
                "Received from $senderDisplayName",
                "$fileName (${FileStorageHelper.formatBytes(fileSize)})",
                false
            )
            if (!isGroup) {
                updateRadarPeerState(
                    RadarPeerTransferState(
                        peerAddress = peerAddr,
                        peerName = senderDisplayName,
                        progress = 1f,
                        state = TransferState.COMPLETED,
                        statusLabel = "Done",
                        speedMbps = avgMbps
                    )
                )
                clearRadarStatusAfterDelay(peerAddr, 3200L)
            }
            onLog(
                BluetoothLogLevel.RX,
                "Transfer",
                "Saved '$fileName' (${String.format("%.2f", avgMbps)} MB/s)"
            )
        } catch (e: Exception) {
            onLog(BluetoothLogLevel.ERROR, "Transfer", "Receive failed for '$fileName': ${e.message}")
            destUri?.let { FileStorageHelper.deleteIncompleteFile(appContext, it) }
            if (messageId > 0L) {
                updateDbTransferProgress(isGroup, messageId, 0f, TransferState.FAILED)
                repository.logTransferHistory(
                    peerAddress = peerAddr,
                    peerName = senderDisplayName,
                    fileName = fileName,
                    fileSize = fileSize,
                    mimeType = mimeType,
                    localUri = null,
                    direction = TransferDirection.RECEIVED,
                    state = TransferState.FAILED,
                    avgSpeedMbps = 0.0
                )
                onTransferNotification?.invoke("Transfer Failed", fileName, true)
            }
        } finally {
            if (messageId > 0L) activeTransferSockets.remove(messageId)
            runCatching { socket.close() }
        }
    }

    fun cancelTransfer(messageId: Long, isGroup: Boolean = false) {
        onLog(BluetoothLogLevel.WARN, "Transfer", "User cancelled transfer #$messageId")
        pendingOutgoingQueue.remove(messageId)
        activeTransferJobs.remove(messageId)?.cancel()
        runCatching { activeTransferSockets.remove(messageId)?.close() }
        scope.launch {
            updateDbTransferProgress(isGroup, messageId, 0f, TransferState.CANCELLED)
            _activeTransfers.update { map ->
                val existing = map[messageId] ?: return@update map
                map + (messageId to existing.copy(state = TransferState.CANCELLED))
            }
        }
    }

    private suspend fun updateDbTransferProgress(
        isGroup: Boolean,
        messageId: Long,
        progress: Float,
        state: TransferState,
        localUri: String? = null
    ) {
        if (isGroup) {
            repository.updateGroupFileTransferProgress(messageId, progress, state, localUri)
        } else {
            repository.updateFileTransferProgress(messageId, progress, state, localUri)
        }
    }

    private suspend fun markTransferFailed(pending: PendingOutgoingFile) {
        updateDbTransferProgress(pending.groupId != null, pending.messageId, 0f, TransferState.FAILED)
        repository.logTransferHistory(
            peerAddress = pending.peerAddress,
            peerName = pending.peerName,
            fileName = pending.metadata.fileName,
            fileSizeBytes = pending.metadata.fileSize,
            mimeType = pending.metadata.mimeType,
            localUri = pending.uri.toString(),
            direction = TransferDirection.SENT,
            status = TransferState.FAILED,
            speedMbps = 0f
        )
        repository.logTransferHistory(
            peerAddress = pending.peerAddress,
            peerName = pending.peerName,
            fileName = pending.metadata.fileName,
            fileSize = pending.metadata.fileSize,
            mimeType = pending.metadata.mimeType,
            localUri = pending.uri.toString(),
            direction = TransferDirection.SENT,
            state = TransferState.FAILED,
            avgSpeedMbps = 0.0
        )
        onTransferNotification?.invoke("Transfer Failed", pending.metadata.fileName, true)
        updateTransferSnapshot(
            ActiveTransferInfo(
                messageId = pending.messageId,
                fileName = pending.metadata.fileName,
                totalBytes = pending.metadata.fileSize,
                transferredBytes = 0L,
                progress = 0f,
                speedMbps = 0.0,
                state = TransferState.FAILED
            )
        )
        if (pending.groupId == null) {
            updateRadarPeerState(
                RadarPeerTransferState(
                    peerAddress = pending.peerAddress,
                    peerName = pending.peerName,
                    progress = 0f,
                    state = TransferState.FAILED,
                    statusLabel = "Failed"
                )
            )
            clearRadarStatusAfterDelay(pending.peerAddress, 3000L)
        }
    }

    private fun updateTransferSnapshot(info: ActiveTransferInfo) {
        _activeTransfers.update { current -> current + (info.messageId to info) }
    }

    private fun updateRadarPeerState(state: RadarPeerTransferState) {
        _radarPeerTransfers.update { current -> current + (state.peerAddress to state) }
    }

    private fun clearRadarStatusAfterDelay(peerAddress: String, delayMs: Long) {
        scope.launch {
            delay(delayMs)
            _radarPeerTransfers.update { current ->
                val item = current[peerAddress] ?: return@update current
                if (System.currentTimeMillis() - item.updatedAtMs >= delayMs - 150L) {
                    current - peerAddress
                } else {
                    current
                }
            }
        }
    }

    private fun stopServerSockets() {
        groupOwnerServerJob?.cancel()
        groupOwnerServerJob = null
        runCatching { groupOwnerServerSocket?.close() }
        groupOwnerServerSocket = null
        oneShotPullServerJob?.cancel()
        oneShotPullServerJob = null
        runCatching { oneShotPullServerSocket?.close() }
        oneShotPullServerSocket = null
    }

    fun shutdown() {
        stopServerSockets()
        activeTransferJobs.values.forEach { it.cancel() }
        activeTransferJobs.clear()
        activeTransferSockets.values.forEach { runCatching { it.close() } }
        activeTransferSockets.clear()
        if (isReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(p2pReceiver) }
            isReceiverRegistered = false
        }
    }

    companion object {
        private const val PUSH_PORT = 8988
        private const val PULL_PORT = 8989
        private const val BUFFER_SIZE = 65536
        private const val MAGIC_HEADER = 0x42434833 // "BCH3"
    }
}
