package com.example.bluetooth

import android.content.Context
import com.example.calls.VideoCallManager
import com.example.data.db.BlueChatDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.ChatRepository
import com.example.mesh.MeshRelayManager
import com.example.transfer.VoicePlayerController
import com.example.transfer.VoiceRecorderController
import com.example.transfer.WifiDirectTransferManager
import com.example.walkietalkie.WalkieTalkieManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicLong

enum class AlertBannerKind {
    INFO,
    MESSAGE,
    TRANSFER,
    SOS,
    GHOST
}

data class TopAlertBannerState(
    val id: Long,
    val title: String,
    val message: String,
    val kind: AlertBannerKind,
    val peerAddress: String? = null
)

class BlueChatServiceLocator private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val alertIdGen = AtomicLong(1L)

    private val _alertEvents = MutableSharedFlow<TopAlertBannerState>(extraBufferCapacity = 24)
    val alertEvents: SharedFlow<TopAlertBannerState> = _alertEvents.asSharedFlow()

    val database: BlueChatDatabase = BlueChatDatabase.getInstance(appContext)
    val chatRepository: ChatRepository = ChatRepository(
        database.peerDao(),
        database.messageDao(),
        database.groupDao(),
        database.featureDao()
    )
    val userPreferencesRepository: UserPreferencesRepository = UserPreferencesRepository(appContext)
    val bluetoothManager: BlueChatBluetoothManager = BlueChatBluetoothManager(appContext, chatRepository)
    val transferManager: WifiDirectTransferManager = WifiDirectTransferManager(
        context = appContext,
        repository = chatRepository,
        onLog = { level, tag, message -> bluetoothManager.appendLog(level, tag, message) },
        onSendBleControlSignal = { signal -> bluetoothManager.sendP2pControlSignal(signal) },
        onSendBleDropResponse = { offerId, accepted -> bluetoothManager.sendDropResponse(offerId, accepted) }
    )
    val voiceRecorder: VoiceRecorderController = VoiceRecorderController(appContext)
    val voicePlayer: VoicePlayerController = VoicePlayerController(appContext)

    val meshRelayManager: MeshRelayManager = MeshRelayManager(
        repository = chatRepository,
        getLocalDisplayName = { bluetoothManager.localDisplayName },
        sendBleMeshRelay = { packetId, originAddress, originName, targetAddress, hopCount, maxHops, body ->
            bluetoothManager.sendMeshRelayFrames(
                packetId, originAddress, originName, targetAddress, hopCount, maxHops, body
            )
        },
        sendBleSosAlert = { alertId, originAddress, originName, hopCount, maxHops, note ->
            bluetoothManager.sendSosAlertFrames(
                alertId, originAddress, originName, hopCount, maxHops, note
            )
        },
        onAlertEvent = { title, body, isSos ->
            emitAlert(
                title = title,
                message = body,
                kind = if (isSos) AlertBannerKind.SOS else AlertBannerKind.MESSAGE
            )
        }
    )

    @Volatile
    var knownPeerAvatarsByKey: Map<String, String?> = emptyMap()

    val walkieTalkieManager: WalkieTalkieManager = WalkieTalkieManager(
        context = appContext,
        getLocalDisplayName = { bluetoothManager.localDisplayName },
        getLocalAvatarPath = { transferManager.localAvatarPath },
        resolvePeerAvatarPath = { address, name ->
            knownPeerAvatarsByKey[address] ?: knownPeerAvatarsByKey[name]
        },
        getPeerIp = { transferManager.lastPeerIpAddress },
        sendBlePttSignal = { channelId, action, speakerName, tcpPort, hostIp ->
            bluetoothManager.sendPttSignalFrames(channelId, action, speakerName, tcpPort, hostIp)
        },
        onAlertEvent = { title, body ->
            emitAlert(title, body, AlertBannerKind.INFO)
        }
    )

    val videoCallManager: VideoCallManager = VideoCallManager(
        context = appContext,
        getLocalDisplayName = { bluetoothManager.localDisplayName },
        getPeerIp = { transferManager.lastPeerIpAddress },
        sendBleCallSignal = { callId, action, callerName, videoEnabled, tcpPort, hostIp ->
            bluetoothManager.sendCallSignalFrames(
                callId, action, callerName, videoEnabled, tcpPort, hostIp
            )
        },
        onAlertEvent = { title, body ->
            emitAlert(title, body, AlertBannerKind.INFO)
        }
    )

    init {
        bluetoothManager.onP2pSignalReceived = { addr, name, signal ->
            transferManager.handleBleP2pControlSignal(addr, name, signal)
        }
        bluetoothManager.onDropOfferReceived = { addr, offer ->
            transferManager.handleIncomingBleDropOffer(addr, offer)
        }
        bluetoothManager.onDropResponseReceived = { _, response ->
            transferManager.handleIncomingBleDropResponse(response)
        }
        bluetoothManager.onMeshRelayReceived = { addr, packet ->
            meshRelayManager.handleIncomingMeshRelay(addr, packet)
        }
        bluetoothManager.onSosAlertReceived = { addr, packet ->
            meshRelayManager.handleIncomingSosAlert(addr, packet)
        }
        bluetoothManager.onPttSignalReceived = { addr, packet ->
            walkieTalkieManager.handleIncomingPttSignal(addr, packet)
        }
        bluetoothManager.onCallSignalReceived = { addr, packet ->
            videoCallManager.handleIncomingCallSignal(addr, packet)
        }
        bluetoothManager.onIncomingMessageNotification = { peerName, text, peerAddress ->
            emitAlert(
                title = peerName,
                message = text,
                kind = AlertBannerKind.MESSAGE,
                peerAddress = peerAddress
            )
        }
        transferManager.onTransferNotification = { title, body ->
            emitAlert(title, body, AlertBannerKind.TRANSFER)
        }
    }

    fun emitAlert(
        title: String,
        message: String,
        kind: AlertBannerKind,
        peerAddress: String? = null
    ) {
        _alertEvents.tryEmit(
            TopAlertBannerState(
                id = alertIdGen.getAndIncrement(),
                title = title,
                message = message,
                kind = kind,
                peerAddress = peerAddress
            )
        )
    }

    companion object {
        @Volatile
        private var INSTANCE: BlueChatServiceLocator? = null

        fun getInstance(context: Context): BlueChatServiceLocator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BlueChatServiceLocator(context).also { INSTANCE = it }
            }
        }
    }
}
