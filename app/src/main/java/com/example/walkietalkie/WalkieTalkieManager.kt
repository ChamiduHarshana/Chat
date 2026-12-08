package com.example.walkietalkie

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.bluetooth.BlueChatForegroundService
import com.example.bluetooth.BluetoothPermissionHelper
import com.example.bluetooth.ReassembledPacket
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.sqrt

class WalkieTalkieManager(
    private val context: Context,
    private val getLocalDisplayName: () -> String,
    private val getLocalAvatarPath: () -> String? = { null },
    private val resolvePeerAvatarPath: (address: String, name: String) -> String? = { _, _ -> null },
    private val getPeerIp: () -> String?,
    private val sendBlePttSignal: suspend (
        channelId: String,
        action: String,
        speakerName: String,
        tcpPort: Int,
        hostIp: String
    ) -> Boolean,
    private val onAlertEvent: (title: String, body: String) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val instanceTag = UUID.randomUUID().toString().take(8)
    private val _uiState = MutableStateFlow(WalkieTalkieUiState())
    val uiState: StateFlow<WalkieTalkieUiState> = _uiState.asStateFlow()

    private val eventIdGen = AtomicLong(1L)
    private var transmitJob: Job? = null
    private var serverJob: Job? = null
    private var udpServerJob: Job? = null
    private var udpTrackResetJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var txStartTimeMs: Long = 0L

    init {
        startPttAudioReceiver()
        startUdpAudioReceiver()
    }

    fun selectChannel(channelId: String, label: String) {
        if (_uiState.value.isTransmitting) {
            stopTransmitting()
        }
        _uiState.update {
            it.copy(
                activeChannelId = channelId,
                activeChannelLabel = label,
                talkClashWarning = null
            )
        }
        scope.launch {
            sendBlePttSignal(channelId, "JOIN", getLocalDisplayName(), PTT_PORT, "")
        }
    }

    fun toggleHandsFreeLock() {
        val current = _uiState.value
        val nextLocked = !current.handsFreeLocked
        _uiState.update { it.copy(handsFreeLocked = nextLocked) }
        if (nextLocked && !current.isTransmitting) {
            startTransmitting()
        } else if (!nextLocked && current.isTransmitting) {
            stopTransmitting()
        }
    }

    fun toggleSpeakerphone() {
        val next = !_uiState.value.speakerphoneOn
        _uiState.update { it.copy(speakerphoneOn = next) }
        runCatching {
            audioManager?.isSpeakerphoneOn = next
        }
    }

    fun toggleMute() {
        val next = !_uiState.value.isMuted
        _uiState.update { it.copy(isMuted = next) }
    }

    fun toggleRogerBeep() {
        _uiState.update { it.copy(rogerBeepEnabled = !it.rogerBeepEnabled) }
    }

    fun dismissClashWarning() {
        _uiState.update { it.copy(talkClashWarning = null) }
    }

    @SuppressLint("MissingPermission")
    fun startTransmitting() {
        val snapshot = _uiState.value
        if (snapshot.isTransmitting) return

        // Talk-clash prevention if a peer holds the floor right now
        if (snapshot.isReceiving && !snapshot.activeSpeakerName.isNullOrBlank()) {
            triggerHaptic(durationMs = 80L)
            _uiState.update {
                it.copy(
                    talkClashWarning = "${snapshot.activeSpeakerName} is speaking — wait for channel clear"
                )
            }
            scope.launch {
                delay(2400L)
                _uiState.update { it.copy(talkClashWarning = null) }
            }
            return
        }

        if (!BluetoothPermissionHelper.hasAudioPermission(appContext)) {
            _uiState.update {
                it.copy(talkClashWarning = "Microphone permission is required for Walkie-Talkie")
            }
            return
        }

        triggerHaptic(durationMs = 45L)
        if (snapshot.rogerBeepEnabled) {
            playMicOpenCue()
        }
        txStartTimeMs = System.currentTimeMillis()
        val speakerName = getLocalDisplayName().ifBlank { "Me" }
        val localDp = getLocalAvatarPath()
        _uiState.update {
            it.copy(
                isTransmitting = true,
                isSomeoneSpeaking = true,
                activeSpeakerAddress = "LOCAL",
                activeSpeakerName = speakerName,
                activeSpeakerDp = localDp,
                talkClashWarning = null
            )
        }

        BlueChatForegroundService.startOrUpdate(
            context = appContext,
            statusText = "Walkie-Talkie Live • ${snapshot.activeChannelLabel}",
            includeMicrophone = true
        )

        transmitJob?.cancel()
        transmitJob = scope.launch {
            sendBlePttSignal(snapshot.activeChannelId, "START", speakerName, PTT_PORT, "")
            streamMicrophonePcm(snapshot.activeChannelId)
        }
    }

    fun stopTransmitting() {
        if (!_uiState.value.isTransmitting) return
        val channelId = _uiState.value.activeChannelId
        val channelLabel = _uiState.value.activeChannelLabel
        val elapsedSec = ((System.currentTimeMillis() - txStartTimeMs) / 1000L).toInt().coerceAtLeast(1)

        transmitJob?.cancel()
        transmitJob = null

        if (_uiState.value.rogerBeepEnabled) {
            playRogerBeep()
        }
        triggerHaptic(durationMs = 30L)

        val speakerName = getLocalDisplayName().ifBlank { "Me" }
        _uiState.update { state ->
            val event = WalkieFloorEvent(
                id = eventIdGen.getAndIncrement(),
                speakerName = speakerName,
                channelLabel = channelLabel,
                durationSec = elapsedSec
            )
            val stillReceiving = state.isReceiving
            state.copy(
                isTransmitting = false,
                handsFreeLocked = false,
                isSomeoneSpeaking = stillReceiving,
                activeSpeakerAddress = if (stillReceiving) state.activeSpeakerAddress else null,
                activeSpeakerName = if (stillReceiving) state.activeSpeakerName else null,
                activeSpeakerDp = if (stillReceiving) state.activeSpeakerDp else null,
                decibels = -58f,
                liveWaveform = List(28) { 0.12f },
                floorHistory = (listOf(event) + state.floorHistory).take(20)
            )
        }

        BlueChatForegroundService.startOrUpdate(
            context = appContext,
            statusText = "BlueChat Connected",
            includeMicrophone = false
        )

        scope.launch {
            sendBlePttSignal(channelId, "STOP", speakerName, PTT_PORT, "")
        }
    }

    fun handleIncomingPttSignal(peerAddress: String, packet: ReassembledPacket.PttSignalPacket) {
        val speaker = packet.speakerName.ifBlank { peerAddress }
        val speakerDp = resolvePeerAvatarPath(peerAddress, speaker)
        when (packet.action) {
            "START" -> {
                if (_uiState.value.rogerBeepEnabled && !_uiState.value.isReceiving) {
                    playMicOpenCue()
                }
                BlueChatForegroundService.startOrUpdate(
                    context = appContext,
                    statusText = "$speaker speaking on Walkie-Talkie",
                    includeMicrophone = false
                )
                _uiState.update {
                    it.copy(
                        isReceiving = true,
                        isSomeoneSpeaking = true,
                        activeSpeakerAddress = peerAddress,
                        activeSpeakerName = speaker,
                        activeSpeakerDp = speakerDp,
                        talkClashWarning = null
                    )
                }
                if (_uiState.value.activeChannelId != packet.channelId) {
                    onAlertEvent(
                        "Walkie-Talkie Live",
                        "$speaker is speaking on channel"
                    )
                }
            }
            "STOP" -> {
                if (_uiState.value.rogerBeepEnabled) {
                    playRogerBeep()
                }
                val channelLabel = _uiState.value.activeChannelLabel
                _uiState.update { state ->
                    val event = WalkieFloorEvent(
                        id = eventIdGen.getAndIncrement(),
                        speakerName = speaker,
                        channelLabel = channelLabel,
                        durationSec = 1
                    )
                    val stillTx = state.isTransmitting
                    state.copy(
                        isReceiving = false,
                        isSomeoneSpeaking = stillTx,
                        activeSpeakerAddress = if (stillTx) state.activeSpeakerAddress else null,
                        activeSpeakerName = if (stillTx) state.activeSpeakerName else null,
                        activeSpeakerDp = if (stillTx) state.activeSpeakerDp else null,
                        decibels = -58f,
                        liveWaveform = List(28) { 0.12f },
                        floorHistory = (listOf(event) + state.floorHistory).take(20)
                    )
                }
                if (!_uiState.value.isTransmitting) {
                    BlueChatForegroundService.startOrUpdate(
                        context = appContext,
                        statusText = "BlueChat Connected",
                        includeMicrophone = false
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun streamMicrophonePcm(channelId: String) {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 2)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
        }.getOrNull() ?: return

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return
        }

        val speakerName = getLocalDisplayName().ifBlank { "BlueChat Peer" }
        var tcpSocket: Socket? = null
        var tcpOut: DataOutputStream? = null
        val targetIp = getPeerIp()
        if (!targetIp.isNullOrBlank()) {
            runCatching {
                tcpSocket = Socket().apply { connect(InetSocketAddress(targetIp, PTT_PORT), 1500) }
                tcpOut = DataOutputStream(tcpSocket!!.getOutputStream()).also {
                    it.writeUTF(channelId)
                    it.writeUTF(speakerName)
                }
            }
        }

        // UDP broadcast fan-out so all peers in a group on LAN / Wi-Fi Direct hear simultaneously
        val udpSender = runCatching {
            DatagramSocket().apply { broadcast = true }
        }.getOrNull()
        val broadcastTargets = resolveBroadcastTargets(targetIp)

        val buffer = ByteArray(FRAME_BYTES)
        try {
            recorder.startRecording()
            while (scope.isActive && _uiState.value.isTransmitting) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    if (_uiState.value.isMuted) buffer.fill(0)
                    updateWaveformFromPcm(buffer, read)
                    if (tcpOut != null) {
                        runCatching {
                            tcpOut!!.writeInt(read)
                            tcpOut!!.write(buffer, 0, read)
                            tcpOut!!.flush()
                        }
                    }
                    if (udpSender != null) {
                        val packetBytes = buildUdpFrame(channelId, speakerName, buffer, read)
                        for (addr in broadcastTargets) {
                            runCatching {
                                udpSender.send(DatagramPacket(packetBytes, packetBytes.size, addr, PTT_UDP_PORT))
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            runCatching { tcpOut?.close() }
            runCatching { tcpSocket?.close() }
            runCatching { udpSender?.close() }
        }
    }

    private fun buildUdpFrame(
        channelId: String,
        speakerName: String,
        pcm: ByteArray,
        length: Int
    ): ByteArray {
        val baos = ByteArrayOutputStream(length + 64)
        val dos = DataOutputStream(baos)
        dos.writeUTF(instanceTag)
        dos.writeUTF(channelId)
        dos.writeUTF(speakerName)
        dos.writeInt(length)
        dos.write(pcm, 0, length)
        dos.flush()
        return baos.toByteArray()
    }

    private fun resolveBroadcastTargets(peerIp: String?): List<InetAddress> {
        val targets = linkedSetOf<InetAddress>()
        if (!peerIp.isNullOrBlank()) {
            runCatching { targets.add(InetAddress.getByName(peerIp)) }
            val parts = peerIp.split(".")
            if (parts.size == 4) {
                runCatching {
                    targets.add(InetAddress.getByName("${parts[0]}.${parts[1]}.${parts[2]}.255"))
                }
            }
        }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                for (ifaceAddr in nif.interfaceAddresses) {
                    if (ifaceAddr.address is Inet4Address) {
                        ifaceAddr.broadcast?.let { targets.add(it) }
                    }
                }
            }
        }
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        return targets.toList()
    }

    private fun createLowLatencyAudioTrack(): AudioTrack? {
        val minOut = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 2)

        return runCatching {
            val builder = AudioTrack.Builder()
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }
            builder.build()
        }.getOrNull()
    }

    private fun startPttAudioReceiver() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch {
            try {
                val server = ServerSocket(PTT_PORT)
                serverSocket = server
                while (isActive) {
                    val client = server.accept()
                    launch { receivePttStream(client) }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun receivePttStream(socket: Socket) {
        val track = createLowLatencyAudioTrack()
        try {
            val dataIn = DataInputStream(socket.getInputStream())
            val channelId = dataIn.readUTF()
            val speakerName = dataIn.readUTF()
            val speakerDp = resolvePeerAvatarPath("", speakerName)

            runCatching {
                audioManager?.isSpeakerphoneOn = _uiState.value.speakerphoneOn
            }
            BlueChatForegroundService.startOrUpdate(
                context = appContext,
                statusText = "$speakerName speaking on Walkie-Talkie",
                includeMicrophone = false
            )
            _uiState.update {
                it.copy(
                    isReceiving = true,
                    isSomeoneSpeaking = true,
                    activeSpeakerName = speakerName,
                    activeSpeakerDp = speakerDp,
                    activeChannelId = channelId
                )
            }
            track?.play()
            while (scope.isActive) {
                val len = dataIn.readInt()
                if (len <= 0 || len > 32_768) break
                val payload = ByteArray(len)
                dataIn.readFully(payload)
                track?.write(payload, 0, len)
                updateWaveformFromPcm(payload, len)
            }
        } catch (_: Exception) {
        } finally {
            runCatching { track?.stop(); track?.release() }
            runCatching { socket.close() }
            _uiState.update { state ->
                val stillTx = state.isTransmitting
                state.copy(
                    isReceiving = false,
                    isSomeoneSpeaking = stillTx,
                    activeSpeakerAddress = if (stillTx) state.activeSpeakerAddress else null,
                    activeSpeakerName = if (stillTx) state.activeSpeakerName else null,
                    activeSpeakerDp = if (stillTx) state.activeSpeakerDp else null,
                    decibels = -58f
                )
            }
            if (!_uiState.value.isTransmitting) {
                BlueChatForegroundService.startOrUpdate(
                    context = appContext,
                    statusText = "BlueChat Connected",
                    includeMicrophone = false
                )
            }
        }
    }

    private fun startUdpAudioReceiver() {
        if (udpServerJob?.isActive == true) return
        udpServerJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(PTT_UDP_PORT))
                }
                udpSocket = sock
                val recvBuf = ByteArray(4096)
                val packet = DatagramPacket(recvBuf, recvBuf.size)
                while (isActive) {
                    sock.receive(packet)
                    val dis = DataInputStream(ByteArrayInputStream(packet.data, 0, packet.length))
                    val senderTag = runCatching { dis.readUTF() }.getOrNull() ?: continue
                    if (senderTag == instanceTag) continue
                    val channelId = runCatching { dis.readUTF() }.getOrNull() ?: continue
                    val speakerName = runCatching { dis.readUTF() }.getOrNull() ?: continue
                    val len = runCatching { dis.readInt() }.getOrNull() ?: continue
                    if (len <= 0 || len > 32_768 || dis.available() < len) continue
                    val pcm = ByteArray(len)
                    dis.readFully(pcm)

                    val currentChannel = _uiState.value.activeChannelId
                    if (currentChannel != WalkieTalkieUiState.OPEN_NEARBY_CHANNEL_ID &&
                        channelId != WalkieTalkieUiState.OPEN_NEARBY_CHANNEL_ID &&
                        channelId != currentChannel
                    ) {
                        continue
                    }

                    if (track == null) {
                        track = createLowLatencyAudioTrack()?.also { it.play() }
                        runCatching {
                            audioManager?.isSpeakerphoneOn = _uiState.value.speakerphoneOn
                        }
                        BlueChatForegroundService.startOrUpdate(
                            context = appContext,
                            statusText = "$speakerName speaking on Walkie-Talkie",
                            includeMicrophone = false
                        )
                    }
                    val dp = resolvePeerAvatarPath("", speakerName)
                    _uiState.update { state ->
                        if (!state.isTransmitting) {
                            state.copy(
                                isReceiving = true,
                                isSomeoneSpeaking = true,
                                activeSpeakerName = speakerName,
                                activeSpeakerDp = dp
                            )
                        } else {
                            state
                        }
                    }
                    track?.write(pcm, 0, len)
                    updateWaveformFromPcm(pcm, len)

                    udpTrackResetJob?.cancel()
                    udpTrackResetJob = launch {
                        delay(700L)
                        runCatching { track?.stop(); track?.release() }
                        track = null
                        _uiState.update { state ->
                            val stillTx = state.isTransmitting
                            state.copy(
                                isReceiving = false,
                                isSomeoneSpeaking = stillTx,
                                activeSpeakerAddress = if (stillTx) state.activeSpeakerAddress else null,
                                activeSpeakerName = if (stillTx) state.activeSpeakerName else null,
                                activeSpeakerDp = if (stillTx) state.activeSpeakerDp else null,
                                decibels = -58f,
                                liveWaveform = List(28) { 0.12f }
                            )
                        }
                        if (!_uiState.value.isTransmitting) {
                            BlueChatForegroundService.startOrUpdate(
                                context = appContext,
                                statusText = "BlueChat Connected",
                                includeMicrophone = false
                            )
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { track?.stop(); track?.release() }
            }
        }
    }

    private fun updateWaveformFromPcm(bytes: ByteArray, length: Int) {
        var sumSq = 0.0
        var samples = 0
        var i = 0
        while (i + 1 < length) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toDouble()
            sumSq += sample * sample
            samples++
            i += 2
        }
        val rms = if (samples > 0) sqrt(sumSq / samples) else 0.0
        val db = if (rms > 1.0) (20.0 * log10(rms / 32768.0)).toFloat().coerceIn(-60f, 0f) else -58f
        val norm = ((db + 60f) / 60f).coerceIn(0.08f, 1f)
        _uiState.update { state ->
            val shifted = state.liveWaveform.drop(1) + norm
            state.copy(decibels = db, liveWaveform = shifted)
        }
    }

    private fun playMicOpenCue() {
        scope.launch {
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 55)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
                delay(120L)
                tone.release()
            }
        }
    }

    private fun playRogerBeep() {
        scope.launch {
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 65)
                tone.startTone(ToneGenerator.TONE_PROP_ACK, 120)
                delay(150L)
                tone.release()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun triggerHaptic(durationMs: Long) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                val v = appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    v?.vibrate(durationMs)
                }
            }
        }
    }

    fun shutdown() {
        transmitJob?.cancel()
        serverJob?.cancel()
        udpServerJob?.cancel()
        udpTrackResetJob?.cancel()
        runCatching { serverSocket?.close() }
        runCatching { udpSocket?.close() }
    }

    companion object {
        const val PTT_PORT = 8991
        const val PTT_UDP_PORT = 8993
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_BYTES = 960
    }
}
