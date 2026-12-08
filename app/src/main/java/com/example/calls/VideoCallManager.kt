package com.example.calls

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.example.bluetooth.BlueChatForegroundService
import com.example.bluetooth.BluetoothPermissionHelper
import com.example.bluetooth.ReassembledPacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

class VideoCallManager(
    private val context: Context,
    private val getLocalDisplayName: () -> String,
    private val getPeerIp: () -> String?,
    private val sendBleCallSignal: suspend (
        callId: String,
        action: String,
        callerName: String,
        videoEnabled: Boolean,
        tcpPort: Int,
        hostIp: String
    ) -> Boolean,
    private val onAlertEvent: (title: String, body: String) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _uiState = MutableStateFlow(VideoCallUiState())
    val uiState: StateFlow<VideoCallUiState> = _uiState.asStateFlow()

    private val _remoteVideoFrame = MutableStateFlow<Bitmap?>(null)
    val remoteVideoFrame: StateFlow<Bitmap?> = _remoteVideoFrame.asStateFlow()

    private var serverJob: Job? = null
    private var mediaJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var activeSocket: Socket? = null
    private var socketOut: DataOutputStream? = null
    private var lastFrameSentMs = 0L
    private var slowFrameCount = 0

    fun startOutgoingCall(peerAddress: String, peerName: String, videoEnabled: Boolean) {
        val callId = "call_${UUID.randomUUID().toString().take(8)}"
        _remoteVideoFrame.value = null
        slowFrameCount = 0
        _uiState.value = VideoCallUiState(
            callState = CallState.OutgoingRinging(peerAddress, peerName, videoEnabled),
            isLocalVideoEnabled = videoEnabled,
            speakerphoneOn = true,
            statusNote = "Ringing $peerName…"
        )
        startCallServer(callId, peerAddress, peerName)
        scope.launch {
            sendBleCallSignal(
                callId,
                "OFFER",
                getLocalDisplayName(),
                videoEnabled,
                CALL_PORT,
                getPeerIp().orEmpty()
            )
        }
    }

    fun acceptIncomingCall() {
        val incoming = _uiState.value.callState as? CallState.IncomingRinging ?: return
        _remoteVideoFrame.value = null
        slowFrameCount = 0
        _uiState.update {
            it.copy(
                callState = CallState.Connected(
                    callId = incoming.callId,
                    peerAddress = incoming.peerAddress,
                    peerName = incoming.peerName,
                    connectedAtMs = System.currentTimeMillis()
                ),
                isLocalVideoEnabled = incoming.videoEnabled,
                statusNote = "Connecting P2P media…"
            )
        }
        BlueChatForegroundService.startOrUpdate(
            context = appContext,
            statusText = "In call with ${incoming.peerName}",
            includeMicrophone = true
        )
        scope.launch {
            sendBleCallSignal(
                incoming.callId,
                "ACCEPT",
                getLocalDisplayName(),
                incoming.videoEnabled,
                CALL_PORT,
                ""
            )
            val targetIp = incoming.hostIp.ifBlank { getPeerIp().orEmpty() }
            if (targetIp.isNotBlank()) {
                connectClientMediaSocket(targetIp, incoming.peerName)
            } else {
                startAudioOnlyPlaceholder("Audio stream via BLE/Wi-Fi Direct")
            }
        }
    }

    fun declineIncomingCall() {
        val incoming = _uiState.value.callState as? CallState.IncomingRinging ?: return
        scope.launch {
            sendBleCallSignal(incoming.callId, "DECLINE", getLocalDisplayName(), false, 0, "")
        }
        endCallInternal("Call declined")
    }

    fun endCall() {
        val callId = when (val state = _uiState.value.callState) {
            is CallState.Connected -> state.callId
            is CallState.IncomingRinging -> state.callId
            is CallState.OutgoingRinging -> "outgoing"
            CallState.Idle -> ""
        }
        if (callId.isNotEmpty()) {
            scope.launch {
                sendBleCallSignal(callId, "HANGUP", getLocalDisplayName(), false, 0, "")
            }
        }
        endCallInternal("")
    }

    fun toggleMute() {
        _uiState.update { it.copy(isMuted = !it.isMuted) }
    }

    fun toggleLocalVideo() {
        val next = !_uiState.value.isLocalVideoEnabled
        _uiState.update {
            it.copy(
                isLocalVideoEnabled = next,
                audioOnlyFallback = if (next) false else it.audioOnlyFallback
            )
        }
    }

    fun flipCamera() {
        _uiState.update { it.copy(useFrontCamera = !it.useFrontCamera) }
    }

    fun toggleSpeakerphone() {
        val next = !_uiState.value.speakerphoneOn
        _uiState.update { it.copy(speakerphoneOn = next) }
        runCatching {
            audioManager?.isSpeakerphoneOn = next
        }
    }

    fun sendCameraFrame(bitmap: Bitmap) {
        val state = _uiState.value
        if (state.callState !is CallState.Connected) return
        if (!state.isLocalVideoEnabled || state.audioOnlyFallback) return
        val out = socketOut ?: return
        val now = System.currentTimeMillis()
        if (now - lastFrameSentMs < 130L) return
        lastFrameSentMs = now

        scope.launch {
            val startMs = System.currentTimeMillis()
            val ok = runCatching {
                val scaled = Bitmap.createScaledBitmap(bitmap, 280, 210, true)
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 42, baos)
                val bytes = baos.toByteArray()
                synchronized(out) {
                    out.writeByte(FRAME_VIDEO)
                    out.writeInt(bytes.size)
                    out.write(bytes)
                    out.flush()
                }
                true
            }.getOrDefault(false)

            val elapsed = System.currentTimeMillis() - startMs
            if (!ok || elapsed > 450L) {
                slowFrameCount++
                if (slowFrameCount >= 3) {
                    _uiState.update {
                        it.copy(
                            audioOnlyFallback = true,
                            isLocalVideoEnabled = false,
                            statusNote = "Slow link — switched to Audio-Only mode"
                        )
                    }
                }
            } else {
                slowFrameCount = 0
            }
        }
    }

    fun handleIncomingCallSignal(peerAddress: String, packet: ReassembledPacket.CallSignalPacket) {
        when (packet.action) {
            "OFFER" -> {
                if (_uiState.value.callState !is CallState.Idle) return
                _uiState.value = VideoCallUiState(
                    callState = CallState.IncomingRinging(
                        callId = packet.callId,
                        peerAddress = peerAddress,
                        peerName = packet.callerName,
                        videoEnabled = packet.videoEnabled,
                        hostIp = packet.hostIp
                    ),
                    isLocalVideoEnabled = packet.videoEnabled,
                    speakerphoneOn = true,
                    statusNote = if (packet.videoEnabled) "Incoming video call" else "Incoming voice call"
                )
                onAlertEvent("Incoming Call", "${packet.callerName} is calling…")
            }
            "ACCEPT" -> {
                val outgoing = _uiState.value.callState as? CallState.OutgoingRinging ?: return
                _uiState.update {
                    it.copy(
                        callState = CallState.Connected(
                            callId = packet.callId,
                            peerAddress = outgoing.peerAddress,
                            peerName = outgoing.peerName,
                            connectedAtMs = System.currentTimeMillis()
                        ),
                        statusNote = "Connected"
                    )
                }
                BlueChatForegroundService.startOrUpdate(
                    context = appContext,
                    statusText = "In call with ${outgoing.peerName}",
                    includeMicrophone = true
                )
                if (socketOut == null) {
                    startAudioOnlyPlaceholder("Call active — waiting for P2P video stream")
                }
            }
            "DECLINE", "HANGUP" -> {
                endCallInternal(if (packet.action == "DECLINE") "Call declined" else "Call ended")
            }
        }
    }

    private fun startCallServer(callId: String, peerAddress: String, peerName: String) {
        serverJob?.cancel()
        serverJob = scope.launch {
            try {
                val server = ServerSocket(CALL_PORT)
                serverSocket = server
                val client = server.accept()
                activeSocket = client
                socketOut = DataOutputStream(client.getOutputStream())
                _uiState.update {
                    it.copy(
                        callState = CallState.Connected(
                            callId = callId,
                            peerAddress = peerAddress,
                            peerName = peerName,
                            connectedAtMs = System.currentTimeMillis()
                        ),
                        statusNote = "P2P HD Link Active"
                    )
                }
                BlueChatForegroundService.startOrUpdate(
                    context = appContext,
                    statusText = "In call with $peerName",
                    includeMicrophone = true
                )
                runBidirectionalMedia(client)
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun connectClientMediaSocket(ip: String, peerName: String) {
        try {
            val client = Socket().apply { connect(InetSocketAddress(ip, CALL_PORT), 3500) }
            activeSocket = client
            socketOut = DataOutputStream(client.getOutputStream())
            _uiState.update { it.copy(statusNote = "P2P HD Link Active ($peerName)") }
            runBidirectionalMedia(client)
        } catch (_: Exception) {
            startAudioOnlyPlaceholder("Audio-only fallback (no direct P2P IP)")
        }
    }

    private fun startAudioOnlyPlaceholder(note: String) {
        _uiState.update {
            it.copy(
                audioOnlyFallback = true,
                statusNote = note
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun runBidirectionalMedia(socket: Socket) {
        val out = socketOut ?: return
        mediaJob?.cancel()
        mediaJob = scope.launch {
            val audioJob = launch {
                if (!BluetoothPermissionHelper.hasAudioPermission(appContext)) return@launch
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(AUDIO_CHUNK * 2)
                val recorder = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    )
                }.getOrNull() ?: return@launch
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    runCatching { recorder.release() }
                    return@launch
                }
                val buf = ByteArray(AUDIO_CHUNK)
                try {
                    recorder.startRecording()
                    while (isActive && _uiState.value.callState is CallState.Connected) {
                        val n = recorder.read(buf, 0, buf.size)
                        if (n > 0) {
                            if (_uiState.value.isMuted) buf.fill(0)
                            synchronized(out) {
                                out.writeByte(FRAME_AUDIO)
                                out.writeInt(n)
                                out.write(buf, 0, n)
                                out.flush()
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { recorder.stop(); recorder.release() }
                }
            }

            val track = runCatching {
                val minOut = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(AUDIO_CHUNK * 2)
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minOut)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()

            try {
                val dataIn = DataInputStream(socket.getInputStream())
                track?.play()
                while (isActive && _uiState.value.callState is CallState.Connected) {
                    val frameType = dataIn.readByte().toInt()
                    val len = dataIn.readInt()
                    if (len <= 0 || len > 512_000) break
                    val payload = ByteArray(len)
                    dataIn.readFully(payload)
                    when (frameType) {
                        FRAME_AUDIO -> track?.write(payload, 0, len)
                        FRAME_VIDEO -> {
                            val bmp = BitmapFactory.decodeByteArray(payload, 0, len)
                            if (bmp != null) {
                                _remoteVideoFrame.value = bmp
                                _uiState.update { it.copy(isRemoteVideoActive = true) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                audioJob.cancel()
                runCatching { track?.stop(); track?.release() }
            }
        }
    }

    private fun endCallInternal(note: String) {
        mediaJob?.cancel()
        mediaJob = null
        serverJob?.cancel()
        serverJob = null
        runCatching { socketOut?.close() }
        socketOut = null
        runCatching { activeSocket?.close() }
        activeSocket = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _remoteVideoFrame.value = null
        _uiState.value = VideoCallUiState(callState = CallState.Idle, statusNote = note)
        BlueChatForegroundService.startOrUpdate(
            context = appContext,
            statusText = "BlueChat Active",
            includeMicrophone = false
        )
    }

    fun shutdown() {
        endCallInternal("")
    }

    companion object {
        const val CALL_PORT = 8992
        private const val SAMPLE_RATE = 16_000
        private const val AUDIO_CHUNK = 1280
        private const val FRAME_AUDIO = 1
        private const val FRAME_VIDEO = 2
    }
}
