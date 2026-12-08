package com.example

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.bluetooth.AlertBannerKind
import com.example.bluetooth.BluetoothPermissionHelper
import com.example.bluetooth.ConnectionState
import com.example.calls.CallStatus
import com.example.data.entity.GroupEntity
import com.example.ui.components.AirDropShareSheetModal
import com.example.ui.components.CenteredDropConfirmDialog
import com.example.ui.components.IncomingDropRequestBottomSheet
import com.example.ui.components.TopFloatingAlertBanner
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.EditProfileScreen
import com.example.ui.screens.GroupChatScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MeshSosScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.QrConnectScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TransferHistoryScreen
import com.example.ui.screens.VideoCallScreen
import com.example.ui.screens.WalkieTalkieScreen
import com.example.ui.theme.BlueChatTheme
import com.example.viewmodel.BlueChatViewModel
import com.example.viewmodel.HomeTab
import java.util.UUID

object BlueChatRoutes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val EDIT_PROFILE = "edit_profile"
    const val CHAT = "chat/{peerAddress}/{peerName}"
    const val GROUP_CHAT = "group/{groupId}"
    const val SETTINGS = "settings"
    const val QR_CONNECT = "qr_connect"
    const val TRANSFER_HISTORY = "transfer_history"
    const val MESH_SOS = "mesh_sos"
    const val WALKIE_TALKIE = "walkie_talkie"

    fun chatRoute(peerAddress: String, peerName: String): String {
        val encodedAddr = Uri.encode(peerAddress)
        val encodedName = Uri.encode(peerName.ifBlank { "BlueChat Peer" })
        return "chat/$encodedAddr/$encodedName"
    }

    fun groupRoute(groupId: String): String {
        return "group/${Uri.encode(groupId)}"
    }
}

private sealed interface PendingAttachTarget {
    data class Peer(val address: String, val name: String) : PendingAttachTarget
    data class Group(val group: GroupEntity) : PendingAttachTarget
}

private data class IncomingShareIntentData(
    val id: String = UUID.randomUUID().toString(),
    val uris: List<Uri>,
    val text: String?
)

class MainActivity : ComponentActivity() {

    private var pendingShareIntentData by mutableStateOf<IncomingShareIntentData?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            extractShareData(intent)?.let { pendingShareIntentData = it }
        }
        setContent {
            BlueChatTheme {
                BlueChatApp(
                    incomingShareData = pendingShareIntentData,
                    onConsumeIncomingShareData = { pendingShareIntentData = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractShareData(intent)?.let { pendingShareIntentData = it }
    }

    private fun extractShareData(intent: Intent?): IncomingShareIntentData? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null

        val uris = mutableListOf<Uri>()
        when (action) {
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) uris.add(streamUri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streamUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (!streamUris.isNullOrEmpty()) uris.addAll(streamUris)
            }
        }

        if (uris.isEmpty()) {
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            }
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (uris.isEmpty() && sharedText.isNullOrBlank()) return null

        return IncomingShareIntentData(
            uris = uris.distinct(),
            text = sharedText
        )
    }
}

@Composable
private fun BlueChatApp(
    incomingShareData: IncomingShareIntentData? = null,
    onConsumeIncomingShareData: () -> Unit = {},
    viewModel: BlueChatViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    var selectedHomeTab by rememberSaveable { mutableStateOf(HomeTab.CHATS) }
    var pendingAttachTarget by remember { mutableStateOf<PendingAttachTarget?>(null) }
    var pendingDropConfirm by remember { mutableStateOf<CenteredConfirmDialogState?>(null) }
    val remoteVideoFrame by viewModel.remoteVideoFrame.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissionAndBluetoothState()
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceRecording()
        }
    }

    val triggerVoiceRecording: () -> Unit = {
        if (BluetoothPermissionHelper.hasAudioPermission(context)) {
            viewModel.startVoiceRecording()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshPermissionAndBluetoothState()
    }

    val photoVideoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val target = pendingAttachTarget
        if (uri != null && target != null) {
            when (target) {
                is PendingAttachTarget.Peer -> viewModel.sendFile(target.address, target.name, uri)
                is PendingAttachTarget.Group -> viewModel.sendGroupFile(target.group, uri)
            }
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingAttachTarget
        if (uri != null && target != null) {
            when (target) {
                is PendingAttachTarget.Peer -> viewModel.sendFile(target.address, target.name, uri)
                is PendingAttachTarget.Group -> viewModel.sendGroupFile(target.group, uri)
            }
        }
    }

    val quickDropPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.handleIncomingShareIntent(uris, null)
        }
    }

    LaunchedEffect(incomingShareData?.id) {
        if (incomingShareData != null) {
            viewModel.handleIncomingShareIntent(incomingShareData.uris, incomingShareData.text)
            onConsumeIncomingShareData()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onAppForegrounded()
                Lifecycle.Event.ON_PAUSE -> viewModel.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (!uiState.isPreferencesLoaded) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val navController = rememberNavController()
    val startDestination = if (uiState.userPreferences.hasCompletedOnboarding) {
        BlueChatRoutes.HOME
    } else {
        BlueChatRoutes.ONBOARDING
    }

    val requestPermissions = {
        permissionLauncher.launch(BluetoothPermissionHelper.allRuntimePermissions())
    }
    val requestEnableBluetooth = {
        enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = startDestination
        ) {
            composable(BlueChatRoutes.ONBOARDING) {
                OnboardingScreen(
                    initialName = uiState.userPreferences.displayName,
                    initialAge = uiState.userPreferences.age,
                    initialPhone = uiState.userPreferences.phoneNumber,
                    initialHidePhone = uiState.userPreferences.hidePhoneNumber,
                    hasPermissions = uiState.hasPermissions,
                    onRequestPermissions = requestPermissions,
                    onCompleteOnboarding = { name, age, phone, avatarUri, hidePhone ->
                        viewModel.completeOnboarding(
                            displayName = name,
                            age = age,
                            phoneNumber = phone,
                            avatarSourceUri = avatarUri,
                            hidePhoneNumber = hidePhone
                        )
                        navController.navigate(BlueChatRoutes.HOME) {
                            popUpTo(BlueChatRoutes.ONBOARDING) { inclusive = true }
                        }
                    }
                )
            }

            composable(BlueChatRoutes.HOME) {
                LaunchedEffect(Unit) {
                    viewModel.closeChatSession()
                    viewModel.closeGroupSession()
                }
                HomeScreen(
                    uiState = uiState,
                    selectedTab = selectedHomeTab,
                    onSelectTab = { selectedHomeTab = it },
                    onToggleVisibility = { visible -> viewModel.toggleVisibility(visible) },
                    onToggleGhostMode = { ghost -> viewModel.setGhostMode(ghost) },
                    onToggleScan = { viewModel.toggleScan() },
                    onConnectPeer = { peer ->
                        viewModel.connectToPeer(peer.address, peer.name)
                        navController.navigate(BlueChatRoutes.chatRoute(peer.address, peer.name))
                    },
                    onOpenChat = { address, name ->
                        navController.navigate(BlueChatRoutes.chatRoute(address, name))
                    },
                    onOpenGroup = { groupId ->
                        navController.navigate(BlueChatRoutes.groupRoute(groupId))
                    },
                    onCreateGroup = { name, members ->
                        viewModel.createGroup(name, members) { newGroupId ->
                            navController.navigate(BlueChatRoutes.groupRoute(newGroupId))
                        }
                    },
                    onEnableBluetooth = requestEnableBluetooth,
                    onRequestPermissions = requestPermissions,
                    onQuickDrop = { quickDropPickerLauncher.launch(arrayOf("*/*")) },
                    onNavigateToQrConnect = { navController.navigate(BlueChatRoutes.QR_CONNECT) },
                    onNavigateToWalkieTalkie = {
                        viewModel.openWalkieChannel(null)
                        navController.navigate(BlueChatRoutes.WALKIE_TALKIE)
                    },
                    onNavigateToTransferHistory = { navController.navigate(BlueChatRoutes.TRANSFER_HISTORY) },
                    onNavigateToMeshSos = { navController.navigate(BlueChatRoutes.MESH_SOS) },
                    onQuickSosClick = { viewModel.requestQuickSosConfirm() },
                    onNavigateToEditProfile = {
                        navController.navigate(BlueChatRoutes.EDIT_PROFILE)
                    },
                    onNavigateToSettings = {
                        navController.navigate(BlueChatRoutes.SETTINGS)
                    }
                )
            }

        composable(BlueChatRoutes.EDIT_PROFILE) {
            EditProfileScreen(
                preferences = uiState.userPreferences,
                onBack = { navController.popBackStack() },
                onSaveProfile = { name, age, phone, newAvatarUri, existingPath, hidePhone ->
                    viewModel.updateProfile(
                        displayName = name,
                        age = age,
                        phoneNumber = phone,
                        newAvatarSourceUri = newAvatarUri,
                        existingAvatarPath = existingPath,
                        hidePhoneNumber = hidePhone
                    )
                }
            )
        }

        composable(
            route = BlueChatRoutes.CHAT,
            arguments = listOf(
                navArgument("peerAddress") { type = NavType.StringType },
                navArgument("peerName") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val peerAddress = Uri.decode(backStackEntry.arguments?.getString("peerAddress").orEmpty())
            val peerNameArg = Uri.decode(backStackEntry.arguments?.getString("peerName").orEmpty())

            LaunchedEffect(peerAddress) {
                viewModel.openChatSession(peerAddress, peerNameArg)
            }

            val messages by viewModel.selectedChatMessages.collectAsStateWithLifecycle()
            val storedPeer by viewModel.selectedChatPeer.collectAsStateWithLifecycle()
            val persistedDraft by viewModel.selectedChatDraft.collectAsStateWithLifecycle()

            val resolvedName = when {
                uiState.activePeerAddress == peerAddress && !uiState.activePeerName.isNullOrBlank() ->
                    uiState.activePeerName!!
                storedPeer != null && storedPeer!!.name.isNotBlank() -> storedPeer!!.name
                else -> peerNameArg.ifBlank { "BlueChat Peer" }
            }

            val effectiveConnectionState = if (uiState.activePeerAddress == peerAddress) {
                uiState.connectionState
            } else {
                ConnectionState.Disconnected
            }

            ChatScreen(
                peerAddress = peerAddress,
                peerName = resolvedName,
                peerProfile = storedPeer,
                connectionState = effectiveConnectionState,
                transportMode = uiState.transportMode,
                negotiatedMtu = uiState.negotiatedMtu,
                p2pConnectionState = uiState.p2pConnectionState,
                activeTransfers = uiState.activeTransfers,
                messages = messages,
                recordingState = uiState.recordingState,
                playbackState = uiState.playbackState,
                persistedDraft = persistedDraft,
                onDraftChanged = { text -> viewModel.saveChatDraft(peerAddress, text) },
                onBack = {
                    viewModel.cancelVoiceRecording()
                    viewModel.closeChatSession()
                    navController.popBackStack()
                },
                onReconnect = {
                    viewModel.reconnectActiveChat(peerAddress, resolvedName)
                },
                onStartVideoCall = { videoEnabled ->
                    viewModel.startVideoCall(peerAddress, resolvedName, videoEnabled)
                },
                onOpenWalkieTalkie = {
                    viewModel.openWalkieChannel(peerAddress)
                    navController.navigate(BlueChatRoutes.WALKIE_TALKIE)
                },
                onToggleReaction = { msg, emoji -> viewModel.toggleMessageReaction(msg, emoji) },
                onTogglePin = { msg -> viewModel.toggleMessagePin(msg) },
                onSendMessage = { text, queueIfOffline ->
                    viewModel.sendMessage(peerAddress, resolvedName, text, queueIfOffline)
                },
                onPickPhotosVideos = {
                    pendingAttachTarget = PendingAttachTarget.Peer(peerAddress, resolvedName)
                    photoVideoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                },
                onPickDocuments = {
                    pendingAttachTarget = PendingAttachTarget.Peer(peerAddress, resolvedName)
                    documentPickerLauncher.launch(arrayOf("*/*"))
                },
                onCancelTransfer = { messageId ->
                    viewModel.cancelFileTransfer(messageId, isGroup = false)
                },
                onStartVoiceRecording = triggerVoiceRecording,
                onCancelVoiceRecording = { viewModel.cancelVoiceRecording() },
                onStopAndSendVoice = { viewModel.stopAndSendVoiceToPeer(peerAddress, resolvedName) },
                onToggleVoicePlayback = { key, uriStr, dur ->
                    viewModel.toggleVoicePlayback(key, uriStr, dur)
                },
                onSeekVoicePlayback = { key, frac ->
                    viewModel.seekVoicePlayback(key, frac)
                }
            )
        }

        composable(
            route = BlueChatRoutes.GROUP_CHAT,
            arguments = listOf(
                navArgument("groupId") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val groupId = Uri.decode(backStackEntry.arguments?.getString("groupId").orEmpty())
            LaunchedEffect(groupId) {
                viewModel.openGroupSession(groupId)
            }

            val group by viewModel.selectedGroup.collectAsStateWithLifecycle()
            val groupMessages by viewModel.selectedGroupMessages.collectAsStateWithLifecycle()
            val persistedGroupDraft by viewModel.selectedGroupDraft.collectAsStateWithLifecycle()

            val activeGroup = group
            if (activeGroup == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                GroupChatScreen(
                    group = activeGroup,
                    connectionState = uiState.connectionState,
                    p2pConnectionState = uiState.p2pConnectionState,
                    activeTransfers = uiState.activeTransfers,
                    messages = groupMessages,
                    recordingState = uiState.recordingState,
                    playbackState = uiState.playbackState,
                    persistedDraft = persistedGroupDraft,
                    onDraftChanged = { text -> viewModel.saveGroupDraft(activeGroup.groupId, text) },
                    onBack = {
                        viewModel.cancelVoiceRecording()
                        viewModel.closeGroupSession()
                        navController.popBackStack()
                    },
                    onOpenWalkieTalkie = {
                        viewModel.openWalkieChannel(activeGroup.groupId)
                        navController.navigate(BlueChatRoutes.WALKIE_TALKIE)
                    },
                    onToggleReaction = { msg, emoji -> viewModel.toggleGroupMessageReaction(msg, emoji) },
                    onTogglePin = { msg -> viewModel.toggleGroupMessagePin(msg) },
                    onSendMessage = { text ->
                        viewModel.sendGroupMessage(activeGroup, text)
                    },
                    onPickPhotosVideos = {
                        pendingAttachTarget = PendingAttachTarget.Group(activeGroup)
                        photoVideoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    onPickDocuments = {
                        pendingAttachTarget = PendingAttachTarget.Group(activeGroup)
                        documentPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onCancelTransfer = { messageId ->
                        viewModel.cancelFileTransfer(messageId, isGroup = true)
                    },
                    onStartVoiceRecording = triggerVoiceRecording,
                    onCancelVoiceRecording = { viewModel.cancelVoiceRecording() },
                    onStopAndSendVoice = { viewModel.stopAndSendVoiceToGroup(activeGroup) },
                    onToggleVoicePlayback = { key, uriStr, dur ->
                        viewModel.toggleVoicePlayback(key, uriStr, dur)
                    },
                    onSeekVoicePlayback = { key, frac ->
                        viewModel.seekVoicePlayback(key, frac)
                    }
                )
            }
        }

        composable(BlueChatRoutes.SETTINGS) {
            SettingsScreen(
                uiState = uiState,
                onBack = { navController.popBackStack() },
                onNavigateToEditProfile = {
                    navController.navigate(BlueChatRoutes.EDIT_PROFILE)
                },
                onToggleHidePhoneNumber = { hide -> viewModel.setHidePhoneNumber(hide) },
                onToggleGhostMode = { ghost -> viewModel.setGhostMode(ghost) },
                onToggleAutoReconnect = { viewModel.setAutoReconnect(it) },
                onNavigateToQrConnect = { navController.navigate(BlueChatRoutes.QR_CONNECT) },
                onNavigateToTransferHistory = { navController.navigate(BlueChatRoutes.TRANSFER_HISTORY) },
                onNavigateToMeshSos = { navController.navigate(BlueChatRoutes.MESH_SOS) },
                onClearHistory = { viewModel.clearAllHistory() },
                onClearLogs = { viewModel.clearLogs() }
            )
        }

        composable(BlueChatRoutes.QR_CONNECT) {
            QrConnectScreen(
                displayName = uiState.userPreferences.displayName.ifBlank { "BlueChat User" },
                activeDeviceId = uiState.userPreferences.phoneNumber.ifBlank {
                    uiState.userPreferences.displayName.ifBlank { "bluechat_local" }
                },
                onBack = { navController.popBackStack() },
                onQrPeerScanned = { address, name, lanIp ->
                    viewModel.connectViaQr(address, name, lanIp)
                    navController.navigate(BlueChatRoutes.chatRoute(address, name))
                }
            )
        }

        composable(BlueChatRoutes.TRANSFER_HISTORY) {
            TransferHistoryScreen(
                history = uiState.transferHistory,
                onBack = { navController.popBackStack() },
                onClearHistory = { viewModel.clearTransferHistory() }
            )
        }

        composable(BlueChatRoutes.MESH_SOS) {
            MeshSosScreen(
                sosAlerts = uiState.sosAlerts,
                hopLogs = uiState.meshHopLogs,
                onBack = { navController.popBackStack() },
                onSendSos = { note -> viewModel.sendSosAlert(note) },
                onAcknowledgeSos = { id -> viewModel.acknowledgeSos(id) },
                onSendMeshBroadcast = { text -> viewModel.sendMeshBroadcast(text) }
            )
        }

        composable(BlueChatRoutes.WALKIE_TALKIE) {
            WalkieTalkieScreen(
                state = uiState.walkieTalkieState,
                onBack = {
                    viewModel.closeWalkieChannel()
                    navController.popBackStack()
                },
                onOpenChannel = { viewModel.openWalkieChannel(null) },
                onCloseChannel = { viewModel.closeWalkieChannel() },
                onSelectChannel = { channelId -> viewModel.selectWalkieChannel(channelId) },
                onPttPressed = { viewModel.onPttPressed() },
                onPttReleased = { viewModel.onPttReleased() },
                onToggleHandsFree = { viewModel.toggleWalkieHandsFree() },
                onToggleSpeaker = { viewModel.toggleWalkieSpeaker() },
                onToggleMute = { viewModel.toggleWalkieMute() },
                onToggleRogerBeep = { viewModel.toggleWalkieRogerBeep() }
            )
        }
    }

        val pendingShare = uiState.pendingSharePayload
        if (pendingShare != null && uiState.userPreferences.hasCompletedOnboarding) {
            AirDropShareSheetModal(
                payload = pendingShare,
                nearbyPeers = uiState.nearbyPeers,
                radarTransfers = uiState.radarPeerTransfers,
                activePeerAddress = uiState.activePeerAddress,
                connectionState = uiState.connectionState,
                isScanning = uiState.isScanning,
                onPeerTap = { peer -> viewModel.requestCenteredDropConfirm(peer) },
                onDismiss = { viewModel.clearPendingSharePayload() }
            )
        }

        val incomingDrop = uiState.incomingDropRequest
        if (incomingDrop != null) {
            IncomingDropRequestBottomSheet(
                request = incomingDrop,
                onAccept = { offerId -> viewModel.acceptIncomingDrop(offerId) },
                onDecline = { offerId -> viewModel.declineIncomingDrop(offerId) }
            )
        }

        val centeredPopup = uiState.centeredConfirmPopup
        if (centeredPopup != null) {
            CenteredDropConfirmDialog(
                visible = true,
                title = centeredPopup.title,
                subtitle = centeredPopup.subtitle,
                senderName = centeredPopup.senderName,
                senderDpUri = centeredPopup.senderDpUri,
                confirmText = centeredPopup.confirmText,
                dismissText = centeredPopup.dismissText,
                onConfirm = { viewModel.confirmCenteredPopupAction() },
                onDismiss = { viewModel.dismissCenteredConfirmPopup() }
            )
        }

        val callStatus = uiState.videoCallState.status
        if (callStatus != CallStatus.IDLE && callStatus != CallStatus.ENDED) {
            VideoCallScreen(
                state = uiState.videoCallState,
                onAcceptCall = { viewModel.acceptCall() },
                onDeclineCall = { viewModel.declineCall() },
                onEndCall = { viewModel.endCall() },
                onToggleMic = { viewModel.toggleCallMic() },
                onToggleVideo = { viewModel.toggleCallVideo() },
                onSwitchCamera = { viewModel.switchCallCamera() },
                onToggleSpeaker = { viewModel.toggleCallSpeaker() },
                onLocalFrameCaptured = { bitmap -> viewModel.onLocalCallFrame(bitmap) }
            )
        }

        TopFloatingAlertBanner(
            alert = uiState.topAlertBanner,
            onDismiss = { viewModel.dismissTopAlert() },
            onActionClick = {
                val kind = uiState.topAlertBanner?.kind
                viewModel.dismissTopAlert()
                if (kind == AlertBannerKind.SOS) {
                    navController.navigate(BlueChatRoutes.MESH_SOS)
                }
            }
        )
    }
}
