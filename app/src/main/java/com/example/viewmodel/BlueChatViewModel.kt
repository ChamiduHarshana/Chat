package com.example.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.bluetooth.AlertBannerKind
import com.example.bluetooth.BlueChatServiceLocator
import com.example.bluetooth.BluetoothLogEntry
import com.example.bluetooth.BluetoothPermissionHelper
import com.example.bluetooth.ConnectionState
import com.example.bluetooth.DiscoveredPeer
import com.example.bluetooth.TopAlertBannerState
import com.example.bluetooth.TransportMode
import com.example.calls.VideoCallUiState
import com.example.data.entity.ChatMessageEntity
import com.example.data.entity.GroupEntity
import com.example.data.entity.GroupMessageEntity
import com.example.data.entity.PeerEntity
import com.example.data.entity.SosAlertEntity
import com.example.data.entity.TransferHistoryEntity
import com.example.data.entity.TransferState
import com.example.data.preferences.UserPreferences
import com.example.mesh.MeshHopLogEntry
import com.example.transfer.ActiveTransferInfo
import com.example.transfer.FileStorageHelper
import com.example.transfer.IncomingDropRequest
import com.example.transfer.P2pConnectionState
import com.example.transfer.PendingSharePayload
import com.example.transfer.RadarPeerTransferState
import com.example.transfer.VoicePlaybackState
import com.example.transfer.VoiceRecordingState
import com.example.walkietalkie.WalkieTalkieUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class NearbyViewMode {
    RADAR,
    LIST
}

enum class HomeTab {
    CHATS,
    GROUPS
}

data class CenteredConfirmPopupState(
    val title: String,
    val subtitle: String,
    val senderName: String,
    val senderDpUri: Uri? = null,
    val confirmText: String = "Confirm",
    val dismissText: String = "Cancel",
    val pendingPeerForDrop: DiscoveredPeer? = null,
    val isSosConfirm: Boolean = false
)

data class BlueChatUiState(
    val userPreferences: UserPreferences = UserPreferences(),
    val isPreferencesLoaded: Boolean = false,
    val hasPermissions: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val isScanning: Boolean = false,
    val isVisible: Boolean = false,
    val nearbyPeers: List<DiscoveredPeer> = emptyList(),
    val recentConversations: List<PeerEntity> = emptyList(),
    val allKnownPeers: List<PeerEntity> = emptyList(),
    val groups: List<GroupEntity> = emptyList(),
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val transportMode: TransportMode = TransportMode.NONE,
    val activePeerAddress: String? = null,
    val activePeerName: String? = null,
    val negotiatedMtu: Int = 23,
    val p2pConnectionState: P2pConnectionState = P2pConnectionState.Idle,
    val activeTransfers: Map<Long, ActiveTransferInfo> = emptyMap(),
    val incomingDropRequest: IncomingDropRequest? = null,
    val pendingSharePayload: PendingSharePayload? = null,
    val radarPeerTransfers: Map<String, RadarPeerTransferState> = emptyMap(),
    val recordingState: VoiceRecordingState = VoiceRecordingState(),
    val playbackState: VoicePlaybackState = VoicePlaybackState(),
    val debugLogs: List<BluetoothLogEntry> = emptyList(),
    val transferHistory: List<TransferHistoryEntity> = emptyList(),
    val sosAlerts: List<SosAlertEntity> = emptyList(),
    val meshHopLogs: List<MeshHopLogEntry> = emptyList(),
    val walkieTalkieState: WalkieTalkieUiState = WalkieTalkieUiState(),
    val videoCallState: VideoCallUiState = VideoCallUiState(),
    val topAlertBanner: TopAlertBannerState? = null,
    val centeredConfirmPopup: CenteredConfirmPopupState? = null
)

class BlueChatViewModel(application: Application) : AndroidViewModel(application) {

    private val locator = BlueChatServiceLocator.getInstance(application)
    private val chatRepo = locator.chatRepository
    private val prefsRepo = locator.userPreferencesRepository
    private val btManager = locator.bluetoothManager
    private val transferManager = locator.transferManager
    private val meshRelayManager = locator.meshRelayManager
    private val walkieTalkieManager = locator.walkieTalkieManager
    private val videoCallManager = locator.videoCallManager
    private val voiceRecorder = locator.voiceRecorder
    private val voicePlayer = locator.voicePlayer

    private val _hasPermissions = MutableStateFlow(
        BluetoothPermissionHelper.hasBluetoothPermissions(application)
    )

    private val _isPreferencesLoaded = MutableStateFlow(false)
    private val _userPreferences = MutableStateFlow(UserPreferences())
    private val _selectedChatAddress = MutableStateFlow<String?>(null)
    private val _selectedGroupId = MutableStateFlow<String?>(null)
    private val _pendingSharePayload = MutableStateFlow<PendingSharePayload?>(null)
    private val _quickTextRadarTransfers = MutableStateFlow<Map<String, RadarPeerTransferState>>(emptyMap())
    private val _topAlertBanner = MutableStateFlow<TopAlertBannerState?>(null)
    private val _centeredConfirmPopup = MutableStateFlow<CenteredConfirmPopupState?>(null)

    init {
        viewModelScope.launch {
            prefsRepo.userPreferences.collect { prefs ->
                _userPreferences.value = prefs
                _isPreferencesLoaded.value = true
                if (prefs.displayName.isNotBlank()) {
                    btManager.localDisplayName = prefs.displayName
                    transferManager.localDisplayName = prefs.displayName
                    meshRelayManager.localDisplayName = prefs.displayName
                    walkieTalkieManager.localDisplayName = prefs.displayName
                    videoCallManager.localDisplayName = prefs.displayName
                }
                btManager.localAge = prefs.age
                btManager.localPhoneNumber = prefs.phoneNumber
                btManager.localHidePhoneNumber = prefs.hidePhoneNumber
                btManager.autoReconnectEnabled = prefs.autoReconnect
                btManager.setGhostMode(prefs.ghostMode)

                transferManager.localPhoneNumber = prefs.phoneNumber
                transferManager.localHidePhoneNumber = prefs.hidePhoneNumber
                transferManager.localAvatarPath = prefs.avatarLocalPath

                if (prefs.hasCompletedOnboarding &&
                    BluetoothPermissionHelper.hasBluetoothPermissions(getApplication())
                ) {
                    btManager.startAmbientDiscovery()
                }
            }
        }

        viewModelScope.launch {
            locator.alertEvents.collect { banner ->
                _topAlertBanner.value = banner
            }
        }

        viewModelScope.launch {
            combine(chatRepo.allKnownPeers, chatRepo.allGroups) { peers, groups ->
                peers to groups
            }.collect { (peers, groups) ->
                walkieTalkieManager.syncAvailableChannels(peers, groups)
            }
        }
    }

    private data class BtSnapshot(
        val btEnabled: Boolean,
        val scanning: Boolean,
        val advertising: Boolean,
        val nearby: List<DiscoveredPeer>,
        val connState: ConnectionState,
        val transport: TransportMode,
        val peerAddress: String?,
        val peerName: String?,
        val mtu: Int,
        val logs: List<BluetoothLogEntry>,
        val p2pState: P2pConnectionState,
        val transfers: Map<Long, ActiveTransferInfo>
    )

    private val btSnapshotFlow: Flow<BtSnapshot> = combine(
        btManager.isBluetoothEnabled,
        btManager.isScanning,
        btManager.isAdvertising,
        btManager.nearbyPeers,
        btManager.connectionState,
        btManager.transportMode,
        btManager.activePeerAddress,
        btManager.activePeerName,
        btManager.negotiatedMtu,
        btManager.debugLogs,
        transferManager.p2pConnectionState,
        transferManager.activeTransfers
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        BtSnapshot(
            btEnabled = values[0] as Boolean,
            scanning = values[1] as Boolean,
            advertising = values[2] as Boolean,
            nearby = values[3] as List<DiscoveredPeer>,
            connState = values[4] as ConnectionState,
            transport = values[5] as TransportMode,
            peerAddress = values[6] as String?,
            peerName = values[7] as String?,
            mtu = values[8] as Int,
            logs = values[9] as List<BluetoothLogEntry>,
            p2pState = values[10] as P2pConnectionState,
            transfers = values[11] as Map<Long, ActiveTransferInfo>
        )
    }

    private data class AirDropSnapshot(
        val incomingDrop: IncomingDropRequest?,
        val pendingShare: PendingSharePayload?,
        val p2pRadarTransfers: Map<String, RadarPeerTransferState>,
        val textRadarTransfers: Map<String, RadarPeerTransferState>
    )

    private val airDropFlow: Flow<AirDropSnapshot> = combine(
        transferManager.incomingDropRequest,
        _pendingSharePayload,
        transferManager.radarPeerTransfers,
        _quickTextRadarTransfers
    ) { incoming, pending, p2pRadar, textRadar ->
        AirDropSnapshot(incoming, pending, p2pRadar, textRadar)
    }

    private data class MediaAndDataSnapshot(
        val recent: List<PeerEntity>,
        val knownPeers: List<PeerEntity>,
        val groups: List<GroupEntity>,
        val recording: VoiceRecordingState,
        val playback: VoicePlaybackState
    )

    private val mediaAndDataFlow: Flow<MediaAndDataSnapshot> = combine(
        chatRepo.recentConversations,
        chatRepo.allKnownPeers,
        chatRepo.allGroups,
        voiceRecorder.recordingState,
        voicePlayer.playbackState
    ) { recent, known, groups, rec, play ->
        MediaAndDataSnapshot(recent, known, groups, rec, play)
    }

    private data class LiveFeatureSnapshot(
        val history: List<TransferHistoryEntity>,
        val sosAlerts: List<SosAlertEntity>,
        val hopLogs: List<MeshHopLogEntry>,
        val walkie: WalkieTalkieUiState,
        val call: VideoCallUiState,
        val alertBanner: TopAlertBannerState?,
        val centeredPopup: CenteredConfirmPopupState?
    )

    private val liveFeatureFlow: Flow<LiveFeatureSnapshot> = combine(
        chatRepo.transferHistory,
        chatRepo.sosAlerts,
        meshRelayManager.hopLogs,
        walkieTalkieManager.uiState,
        videoCallManager.uiState,
        _topAlertBanner,
        _centeredConfirmPopup
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        LiveFeatureSnapshot(
            history = values[0] as List<TransferHistoryEntity>,
            sosAlerts = values[1] as List<SosAlertEntity>,
            hopLogs = values[2] as List<MeshHopLogEntry>,
            walkie = values[3] as WalkieTalkieUiState,
            call = values[4] as VideoCallUiState,
            alertBanner = values[5] as TopAlertBannerState?,
            centeredPopup = values[6] as CenteredConfirmPopupState?
        )
    }

    val uiState: StateFlow<BlueChatUiState> = combine(
        combine(_userPreferences, _isPreferencesLoaded, _hasPermissions) { p, l, perm ->
            Triple(p, l, perm)
        },
        mediaAndDataFlow,
        btSnapshotFlow,
        airDropFlow,
        liveFeatureFlow
    ) { (prefs, loaded, perms), data, bt, airDrop, live ->
        val knownByAddr = data.knownPeers.associateBy { it.address }
        val enrichedNearby = bt.nearby.map { peer ->
            val known = knownByAddr[peer.address]
            if (known != null) {
                peer.copy(
                    name = if (peer.name == "BlueChat Peer" && known.name.isNotBlank()) known.name else peer.name,
                    avatarLocalPath = known.avatarLocalPath ?: peer.avatarLocalPath,
                    phoneNumber = known.phoneNumber ?: peer.phoneNumber
                )
            } else {
                peer
            }
        }
        val combinedRadarTransfers = airDrop.textRadarTransfers + airDrop.p2pRadarTransfers

        BlueChatUiState(
            userPreferences = prefs,
            isPreferencesLoaded = loaded,
            hasPermissions = perms,
            isBluetoothEnabled = bt.btEnabled,
            isScanning = bt.scanning,
            isVisible = bt.advertising,
            nearbyPeers = enrichedNearby,
            recentConversations = data.recent,
            allKnownPeers = data.knownPeers,
            groups = data.groups,
            connectionState = bt.connState,
            transportMode = bt.transport,
            activePeerAddress = bt.peerAddress,
            activePeerName = bt.peerName,
            negotiatedMtu = bt.mtu,
            p2pConnectionState = bt.p2pState,
            activeTransfers = bt.transfers,
            incomingDropRequest = airDrop.incomingDrop,
            pendingSharePayload = airDrop.pendingShare,
            radarPeerTransfers = combinedRadarTransfers,
            recordingState = data.recording,
            playbackState = data.playback,
            debugLogs = bt.logs,
            transferHistory = live.history,
            sosAlerts = live.sosAlerts,
            meshHopLogs = live.hopLogs,
            walkieTalkieState = live.walkie,
            videoCallState = live.call,
            topAlertBanner = live.alertBanner,
            centeredConfirmPopup = live.centeredPopup
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = BlueChatUiState(
            hasPermissions = BluetoothPermissionHelper.hasBluetoothPermissions(application),
            isBluetoothEnabled = btManager.isBluetoothEnabled.value
        )
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedChatMessages: StateFlow<List<ChatMessageEntity>> = _selectedChatAddress
        .flatMapLatest { address ->
            if (address.isNullOrBlank()) flowOf(emptyList())
            else chatRepo.observeMessages(address)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedChatPeer: StateFlow<PeerEntity?> = _selectedChatAddress
        .flatMapLatest { address ->
            if (address.isNullOrBlank()) flowOf(null)
            else chatRepo.observePeer(address)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = null
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedChatDraft: StateFlow<String> = _selectedChatAddress
        .flatMapLatest { address ->
            if (address.isNullOrBlank()) flowOf("")
            else chatRepo.observeDraft("chat_$address").map { it.orEmpty() }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = ""
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedGroup: StateFlow<GroupEntity?> = _selectedGroupId
        .flatMapLatest { groupId ->
            if (groupId.isNullOrBlank()) flowOf(null)
            else chatRepo.observeGroup(groupId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = null
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedGroupMessages: StateFlow<List<GroupMessageEntity>> = _selectedGroupId
        .flatMapLatest { groupId ->
            if (groupId.isNullOrBlank()) flowOf(emptyList())
            else chatRepo.observeGroupMessages(groupId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedChatDraft: StateFlow<String> = _selectedChatAddress
        .flatMapLatest { address ->
            if (address.isNullOrBlank()) flowOf("")
            else chatRepo.observeDraft("chat_$address")
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = ""
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedGroupDraft: StateFlow<String> = _selectedGroupId
        .flatMapLatest { groupId ->
            if (groupId.isNullOrBlank()) flowOf("")
            else chatRepo.observeDraft("group_$groupId")
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = ""
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedGroupDraft: StateFlow<String> = _selectedGroupId
        .flatMapLatest { groupId ->
            if (groupId.isNullOrBlank()) flowOf("")
            else chatRepo.observeDraft("group_$groupId").map { it.orEmpty() }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = ""
        )

    fun refreshPermissionAndBluetoothState() {
        val hasPerms = BluetoothPermissionHelper.hasBluetoothPermissions(getApplication())
        _hasPermissions.value = hasPerms
        btManager.refreshBluetoothState()
        if (hasPerms && _userPreferences.value.hasCompletedOnboarding) {
            btManager.startAmbientDiscovery()
        }
    }

    fun onAppForegrounded() {
        refreshPermissionAndBluetoothState()
    }

    fun onAppBackgrounded() {
        btManager.pauseAmbientDiscovery()
    }

    fun completeOnboarding(
        displayName: String,
        age: String,
        phoneNumber: String,
        avatarSourceUri: Uri?,
        hidePhoneNumber: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val savedPath = avatarSourceUri?.let {
                FileStorageHelper.saveProfileAvatarFromUri(getApplication(), it)
            }
            prefsRepo.saveProfileAndCompleteOnboarding(
                displayName = displayName,
                age = age,
                phoneNumber = phoneNumber,
                avatarLocalPath = savedPath,
                hidePhoneNumber = hidePhoneNumber
            )
            btManager.localDisplayName = displayName.trim()
            btManager.localAge = age.trim()
            btManager.localPhoneNumber = phoneNumber.trim()
            btManager.localHidePhoneNumber = hidePhoneNumber
            transferManager.localDisplayName = displayName.trim()
            transferManager.localPhoneNumber = phoneNumber.trim()
            transferManager.localHidePhoneNumber = hidePhoneNumber
            transferManager.localAvatarPath = savedPath
            meshRelayManager.localDisplayName = displayName.trim()
            walkieTalkieManager.localDisplayName = displayName.trim()
            videoCallManager.localDisplayName = displayName.trim()
            if (BluetoothPermissionHelper.hasBluetoothPermissions(getApplication())) {
                btManager.startAmbientDiscovery()
            }
        }
    }

    fun updateProfile(
        displayName: String,
        age: String,
        phoneNumber: String,
        newAvatarSourceUri: Uri?,
        existingAvatarPath: String?,
        hidePhoneNumber: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val savedPath = newAvatarSourceUri?.let {
                FileStorageHelper.saveProfileAvatarFromUri(getApplication(), it)
            } ?: existingAvatarPath

            prefsRepo.updateProfile(
                displayName = displayName,
                age = age,
                phoneNumber = phoneNumber,
                avatarLocalPath = savedPath,
                hidePhoneNumber = hidePhoneNumber
            )
            btManager.localDisplayName = displayName.trim()
            btManager.localAge = age.trim()
            btManager.localPhoneNumber = phoneNumber.trim()
            btManager.localHidePhoneNumber = hidePhoneNumber
            transferManager.localDisplayName = displayName.trim()
            transferManager.localPhoneNumber = phoneNumber.trim()
            transferManager.localHidePhoneNumber = hidePhoneNumber
            transferManager.localAvatarPath = savedPath
            meshRelayManager.localDisplayName = displayName.trim()
            walkieTalkieManager.localDisplayName = displayName.trim()
            videoCallManager.localDisplayName = displayName.trim()
            btManager.pushUpdatedProfileToPeer()
        }
    }

    fun setHidePhoneNumber(hide: Boolean) {
        viewModelScope.launch {
            prefsRepo.setHidePhoneNumber(hide)
            btManager.localHidePhoneNumber = hide
            transferManager.localHidePhoneNumber = hide
            btManager.pushUpdatedProfileToPeer()
        }
    }

    fun setGhostMode(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setGhostMode(enabled)
            btManager.setGhostMode(enabled)
            locator.emitAlert(
                TopAlertBannerState(
                    title = if (enabled) "Ghost Mode Enabled" else "Visible on Radar",
                    message = if (enabled) {
                        "Hidden from nearby radars while scanning stays active."
                    } else {
                        "Nearby peers can now discover you."
                    },
                    kind = AlertBannerKind.INFO
                )
            )
        }
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoReconnect(enabled)
        }
    }

    fun toggleVisibility(visible: Boolean) {
        if (visible) {
            if (_userPreferences.value.ghostMode) {
                setGhostMode(false)
            } else {
                btManager.startVisibility()
            }
        } else {
            btManager.stopVisibility(byUser = true)
        }
    }

    fun toggleScan() {
        if (btManager.isScanning.value) {
            btManager.stopScanning()
        } else {
            btManager.startScanning(continuous = false)
        }
    }

    fun connectToPeer(address: String, name: String) {
        viewModelScope.launch {
            chatRepo.upsertDiscoveredOrConnectedPeer(
                address = address,
                name = name,
                rssi = -65,
                isConnected = false
            )
        }
        btManager.connectToPeer(address, name)
    }

    fun connectViaQr(address: String, name: String, lanIp: String?) {
        viewModelScope.launch {
            chatRepo.upsertDiscoveredOrConnectedPeer(
                address = address,
                name = name,
                rssi = -52,
                isConnected = false
            )
            if (!lanIp.isNullOrBlank()) {
                walkieTalkieManager.peerLanHostIp = lanIp
                videoCallManager.remoteHostIpOverride = lanIp
            }
            if (address.contains(':')) {
                btManager.connectToPeer(address, name)
            }
            locator.emitAlert(
                TopAlertBannerState(
                    title = "QR Linked • $name",
                    message = if (!lanIp.isNullOrBlank()) "Local P2P route ready ($lanIp)" else "Peer profile saved",
                    kind = AlertBannerKind.SUCCESS
                )
            )
        }
    }

    // -------------------------------------------------------------------------
    // AirDrop Share Sheet, Centered Popup & Incoming Drop Accept/Decline
    // -------------------------------------------------------------------------

    fun handleIncomingShareIntent(uris: List<Uri>, sharedText: String?) {
        if (uris.isEmpty() && sharedText.isNullOrBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val metas = uris.map { FileStorageHelper.queryFileMetadata(getApplication(), it) }
            val totalBytes = metas.sumOf { it.fileSize }
            val firstMeta = metas.firstOrNull()
            val summary = when {
                uris.size > 1 -> "${uris.size} files • ${FileStorageHelper.formatBytes(totalBytes)}"
                firstMeta != null -> "${firstMeta.fileName} • ${FileStorageHelper.formatBytes(totalBytes)}"
                !sharedText.isNullOrBlank() -> "Text note (${sharedText.length} chars)"
                else -> "Shared content"
            }
            _pendingSharePayload.value = PendingSharePayload(
                id = UUID.randomUUID().toString(),
                uris = uris,
                sharedText = sharedText,
                itemCount = uris.size.coerceAtLeast(1),
                totalBytes = totalBytes,
                summaryLabel = summary,
                primaryMimeType = firstMeta?.mimeType ?: "text/plain",
                previewUri = uris.firstOrNull()
            )
        }
    }

    fun clearPendingSharePayload() {
        _pendingSharePayload.value = null
    }

    fun requestCenteredDropConfirm(peer: DiscoveredPeer) {
        val payload = _pendingSharePayload.value ?: return
        val dpUri = peer.avatarLocalPath?.let { File(it) }?.takeIf { it.exists() }?.let { Uri.fromFile(it) }
        _centeredConfirmPopup.value = CenteredConfirmPopupState(
            title = "Drop to ${peer.name}?",
            subtitle = "Send ${payload.summaryLabel} directly over offline Wi-Fi Direct.",
            senderName = peer.name,
            senderDpUri = dpUri,
            confirmText = "Drop Now",
            dismissText = "Cancel",
            pendingPeerForDrop = peer
        )
    }

    fun requestQuickSosConfirm() {
        val prefs = _userPreferences.value
        val dpUri = prefs.avatarLocalPath?.let { File(it) }?.takeIf { it.exists() }?.let { Uri.fromFile(it) }
        _centeredConfirmPopup.value = CenteredConfirmPopupState(
            title = "Broadcast Offline SOS?",
            subtitle = "Sends an emergency alert across all connected BlueChat mesh peers.",
            senderName = prefs.displayName.ifBlank { "BlueChat User" },
            senderDpUri = dpUri,
            confirmText = "Send SOS",
            dismissText = "Cancel",
            isSosConfirm = true
        )
    }

    fun dismissCenteredConfirmPopup() {
        _centeredConfirmPopup.value = null
    }

    fun confirmCenteredPopupAction() {
        val popup = _centeredConfirmPopup.value ?: return
        _centeredConfirmPopup.value = null
        when {
            popup.pendingPeerForDrop != null -> dropPendingPayloadToPeer(popup.pendingPeerForDrop)
            popup.isSosConfirm -> sendSosAlert("Emergency SOS triggered from Home Radar")
        }
    }

    fun dropPendingPayloadToPeer(peer: DiscoveredPeer) {
        val payload = _pendingSharePayload.value ?: return
        if (payload.uris.isNotEmpty()) {
            transferManager.sendAirDropBatch(
                peerAddress = peer.address,
                peerName = peer.name,
                uris = payload.uris,
                ensureBleConnected = { addr, name ->
                    btManager.ensureConnectedAndAwaitReady(addr, name)
                },
                sendBleDropOffer = { offerId, cnt, total, pName, pMime, avatarB64, thumbB64 ->
                    btManager.sendDropOfferFrames(
                        offerId = offerId,
                        fileCount = cnt,
                        totalSizeBytes = total,
                        primaryFileName = pName,
                        primaryMimeType = pMime,
                        avatarBase64 = avatarB64,
                        thumbnailBase64 = thumbB64
                    )
                }
            )
        } else if (!payload.sharedText.isNullOrBlank()) {
            viewModelScope.launch {
                _quickTextRadarTransfers.value = _quickTextRadarTransfers.value + (
                    peer.address to RadarPeerTransferState(
                        peerAddress = peer.address,
                        peerName = peer.name,
                        progress = 0.35f,
                        state = TransferState.CONNECTING_P2P,
                        statusLabel = "Linking…"
                    )
                )
                btManager.ensureConnectedAndAwaitReady(peer.address, peer.name)
                btManager.sendMessage(
                    peerAddress = peer.address,
                    peerName = peer.name,
                    text = payload.sharedText,
                    queueIfOffline = true
                )
                _quickTextRadarTransfers.value = _quickTextRadarTransfers.value + (
                    peer.address to RadarPeerTransferState(
                        peerAddress = peer.address,
                        peerName = peer.name,
                        progress = 1f,
                        state = TransferState.COMPLETED,
                        statusLabel = "Done"
                    )
                )
                delay(2800L)
                _quickTextRadarTransfers.value = _quickTextRadarTransfers.value - peer.address
            }
        }
    }

    fun acceptIncomingDrop(offerId: String) {
        transferManager.acceptIncomingDrop(offerId)
    }

    fun declineIncomingDrop(offerId: String) {
        transferManager.declineIncomingDrop(offerId)
    }

    fun openChatSession(address: String, nameHint: String? = null) {
        _selectedChatAddress.value = address
        btManager.currentOpenChatAddress = address
        transferManager.currentOpenChatAddress = address
        viewModelScope.launch {
            chatRepo.markConversationRead(address)
            val existing = chatRepo.getPeerOnce(address)
            if (existing == null && !nameHint.isNullOrBlank()) {
                chatRepo.upsertDiscoveredOrConnectedPeer(address, nameHint, -65, isConnected = false)
            }
        }
    }

    fun closeChatSession() {
        _selectedChatAddress.value = null
        btManager.currentOpenChatAddress = null
        transferManager.currentOpenChatAddress = null
        voicePlayer.stop()
    }

    fun reconnectActiveChat(peerAddress: String, peerName: String) {
        btManager.connectToPeer(peerAddress, peerName)
    }

    fun sendMessage(peerAddress: String, peerName: String, text: String, queueIfOffline: Boolean = false) {
        btManager.sendMessage(
            peerAddress = peerAddress,
            peerName = peerName,
            text = text,
            queueIfOffline = queueIfOffline
        )
        viewModelScope.launch {
            chatRepo.clearDraft("chat_$peerAddress")
        }
    }

    fun saveChatDraft(peerAddress: String, text: String) {
        viewModelScope.launch {
            chatRepo.saveDraft("chat_$peerAddress", text)
        }
    }

    fun toggleMessageReaction(message: ChatMessageEntity, emoji: String) {
        val nextReaction = if (message.reaction == emoji) null else emoji
        viewModelScope.launch {
            chatRepo.setMessageReaction(message.id, nextReaction)
            if (message.wireMessageId > 0) {
                btManager.sendReaction(message.wireMessageId, null, nextReaction)
            }
        }
    }

    fun toggleMessagePin(message: ChatMessageEntity) {
        viewModelScope.launch {
            chatRepo.setMessagePinned(message.id, !message.isPinned)
        }
    }

    fun sendFile(peerAddress: String, peerName: String, fileUri: Uri) {
        val connected = uiState.value.activePeerAddress == peerAddress &&
            uiState.value.connectionState == ConnectionState.Connected
        transferManager.sendFile(
            peerAddress = peerAddress,
            peerName = peerName,
            fileUri = fileUri,
            isPeerConnected = connected
        )
    }

    fun cancelFileTransfer(messageId: Long, isGroup: Boolean = false) {
        transferManager.cancelTransfer(messageId, isGroup = isGroup)
    }

    // -------------------------------------------------------------------------
    // Offline Group Chat Actions
    // -------------------------------------------------------------------------

    fun createGroup(name: String, members: List<Pair<String, String>>, onCreated: (String) -> Unit) {
        val cleanName = name.trim().ifBlank { "Offline Group" }
        val groupId = "grp_${UUID.randomUUID().toString().take(8)}"
        val addresses = members.map { it.first }
        val names = members.map { it.second }
        viewModelScope.launch {
            chatRepo.createOrUpdateGroup(
                groupId = groupId,
                name = cleanName,
                memberAddresses = addresses,
                memberNames = names
            )
            onCreated(groupId)
        }
    }

    fun openGroupSession(groupId: String) {
        _selectedGroupId.value = groupId
        btManager.currentOpenGroupId = groupId
        transferManager.currentOpenGroupId = groupId
        viewModelScope.launch {
            chatRepo.markGroupRead(groupId)
        }
    }

    fun closeGroupSession() {
        _selectedGroupId.value = null
        btManager.currentOpenGroupId = null
        transferManager.currentOpenGroupId = null
        voicePlayer.stop()
    }

    fun sendGroupMessage(group: GroupEntity, text: String) {
        btManager.sendGroupTextMessage(
            groupId = group.groupId,
            groupName = group.name,
            memberAddresses = group.memberAddresses,
            memberNames = group.memberNames,
            text = text
        )
        viewModelScope.launch {
            chatRepo.clearDraft("group_${group.groupId}")
        }
    }

    fun saveGroupDraft(groupId: String, text: String) {
        viewModelScope.launch {
            chatRepo.saveDraft("group_$groupId", text)
        }
    }

    fun toggleGroupMessageReaction(message: GroupMessageEntity, emoji: String) {
        val nextReaction = if (message.reaction == emoji) null else emoji
        viewModelScope.launch {
            chatRepo.setGroupMessageReaction(message.id, nextReaction)
            if (message.wireMessageId > 0) {
                btManager.sendReaction(message.wireMessageId, message.groupId, nextReaction)
            }
        }
    }

    fun toggleGroupMessagePin(message: GroupMessageEntity) {
        viewModelScope.launch {
            chatRepo.setGroupMessagePinned(message.id, !message.isPinned)
        }
    }

    fun sendGroupFile(group: GroupEntity, fileUri: Uri) {
        val anyMemberConnected = uiState.value.connectionState == ConnectionState.Connected &&
            (uiState.value.activePeerAddress in group.memberAddresses || group.memberAddresses.isEmpty())
        transferManager.sendGroupFile(
            groupId = group.groupId,
            groupName = group.name,
            fileUri = fileUri,
            isAnyPeerConnected = anyMemberConnected
        )
    }

    // -------------------------------------------------------------------------
    // Mesh Relay, SOS & Transfer History
    // -------------------------------------------------------------------------

    fun sendMeshBroadcast(text: String, targetAddress: String = "ALL") {
        meshRelayManager.sendMeshMessage(targetAddress, text)
    }

    fun sendSosAlert(note: String) {
        meshRelayManager.sendSosBroadcast(note)
        locator.emitAlert(
            TopAlertBannerState(
                title = "SOS Beacon Sent",
                message = note.ifBlank { "Emergency broadcast relayed over mesh" },
                kind = AlertBannerKind.SOS
            )
        )
    }

    fun acknowledgeSos(id: String) {
        viewModelScope.launch {
            chatRepo.acknowledgeSos(id)
        }
    }

    fun clearTransferHistory() {
        viewModelScope.launch {
            chatRepo.clearTransferHistory()
        }
    }

    // -------------------------------------------------------------------------
    // Walkie-Talkie PTT Controls
    // -------------------------------------------------------------------------

    fun openWalkieChannel(channelId: String? = null) = walkieTalkieManager.openWalkieChannel(channelId)
    fun closeWalkieChannel() = walkieTalkieManager.closeWalkieChannel()
    fun selectWalkieChannel(channelId: String) = walkieTalkieManager.selectChannel(channelId)
    fun onPttPressed(): Boolean = walkieTalkieManager.onPttPressed()
    fun onPttReleased() = walkieTalkieManager.onPttReleased()
    fun toggleWalkieHandsFree() = walkieTalkieManager.toggleHandsFreeLock()
    fun toggleWalkieSpeaker() = walkieTalkieManager.toggleSpeaker()
    fun toggleWalkieMute() = walkieTalkieManager.toggleMute()
    fun toggleWalkieRogerBeep() = walkieTalkieManager.toggleRogerBeep()

    // -------------------------------------------------------------------------
    // Real-Time 1-on-1 Video/Audio Call Controls
    // -------------------------------------------------------------------------

    fun startVideoCall(peerAddress: String, peerName: String, videoEnabled: Boolean) {
        videoCallManager.startOutgoingCall(peerAddress, peerName, videoEnabled)
    }

    fun acceptCall() = videoCallManager.acceptIncomingCall()
    fun declineCall() = videoCallManager.declineIncomingCall()
    fun endCall() = videoCallManager.endCall()
    fun toggleCallMic() = videoCallManager.toggleMic()
    fun toggleCallVideo() = videoCallManager.toggleVideo()
    fun switchCallCamera() = videoCallManager.switchCamera()
    fun toggleCallSpeaker() = videoCallManager.toggleSpeaker()
    fun onLocalCallFrame(bitmap: Bitmap) = videoCallManager.onLocalVideoFrameCaptured(bitmap)

    // -------------------------------------------------------------------------
    // Voice Recording, Playback & Floating Alerts
    // -------------------------------------------------------------------------

    fun startVoiceRecording(): Boolean = voiceRecorder.startRecording()

    fun cancelVoiceRecording() {
        voiceRecorder.cancelRecording()
    }

    fun stopAndSendVoiceToPeer(peerAddress: String, peerName: String) {
        val clip = voiceRecorder.stopAndFinish() ?: return
        val connected = uiState.value.activePeerAddress == peerAddress &&
            uiState.value.connectionState == ConnectionState.Connected
        transferManager.sendFile(
            peerAddress = peerAddress,
            peerName = peerName,
            fileUri = clip.uri,
            voiceDurationMs = clip.durationMs,
            isPeerConnected = connected
        )
    }

    fun stopAndSendVoiceToGroup(group: GroupEntity) {
        val clip = voiceRecorder.stopAndFinish() ?: return
        val anyMemberConnected = uiState.value.connectionState == ConnectionState.Connected &&
            (uiState.value.activePeerAddress in group.memberAddresses || group.memberAddresses.isEmpty())
        transferManager.sendGroupFile(
            groupId = group.groupId,
            groupName = group.name,
            fileUri = clip.uri,
            voiceDurationMs = clip.durationMs,
            isAnyPeerConnected = anyMemberConnected
        )
    }

    fun toggleVoicePlayback(messageKey: String, uriString: String, fallbackDurationMs: Long) {
        voicePlayer.togglePlayPause(messageKey, uriString, fallbackDurationMs)
    }

    fun seekVoicePlayback(messageKey: String, fraction: Float) {
        voicePlayer.seekTo(messageKey, fraction)
    }

    fun dismissTopAlert() {
        _topAlertBanner.value = null
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            chatRepo.clearAllHistory()
        }
    }

    fun clearLogs() {
        btManager.clearLogs()
    }

    override fun onCleared() {
        super.onCleared()
        btManager.currentOpenChatAddress = null
        btManager.currentOpenGroupId = null
        transferManager.currentOpenChatAddress = null
        transferManager.currentOpenGroupId = null
        voiceRecorder.cancelRecording()
        voicePlayer.stop()
        walkieTalkieManager.shutdown()
        videoCallManager.shutdown()
    }
}
