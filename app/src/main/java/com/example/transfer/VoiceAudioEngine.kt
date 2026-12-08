package com.example.transfer

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class VoiceRecordingState(
    val isRecording: Boolean = false,
    val elapsedMs: Long = 0L,
    val amplitudeNormalized: Float = 0f
)

data class RecordedVoiceClip(
    val file: File,
    val uri: Uri,
    val durationMs: Long
)

class VoiceRecorderController(private val context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _recordingState = MutableStateFlow(VoiceRecordingState())
    val recordingState: StateFlow<VoiceRecordingState> = _recordingState.asStateFlow()

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs: Long = 0L
    private var meterJob: Job? = null

    fun startRecording(): Boolean {
        if (_recordingState.value.isRecording) return false
        val dir = File(appContext.filesDir, "voice_notes").apply {
            if (!exists()) mkdirs()
        }
        val file = File(dir, "voice_${System.currentTimeMillis()}.m4a")

        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(appContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        return try {
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000)
                setAudioSamplingRate(44_100)
                setAudioChannels(1)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            outputFile = file
            startedAtMs = System.currentTimeMillis()
            _recordingState.value = VoiceRecordingState(isRecording = true, elapsedMs = 0L, amplitudeNormalized = 0.2f)

            meterJob?.cancel()
            meterJob = scope.launch {
                while (isActive && _recordingState.value.isRecording) {
                    val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                    val norm = (amp / 18000f).coerceIn(0.1f, 1f)
                    _recordingState.value = VoiceRecordingState(
                        isRecording = true,
                        elapsedMs = System.currentTimeMillis() - startedAtMs,
                        amplitudeNormalized = norm
                    )
                    delay(90L)
                }
            }
            true
        } catch (_: Exception) {
            runCatching { mediaRecorder.release() }
            runCatching { file.delete() }
            recorder = null
            outputFile = null
            _recordingState.value = VoiceRecordingState()
            false
        }
    }

    fun stopAndFinish(): RecordedVoiceClip? {
        if (!_recordingState.value.isRecording) return null
        meterJob?.cancel()
        meterJob = null
        val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(500L)
        val file = outputFile
        val activeRecorder = recorder
        recorder = null
        outputFile = null
        _recordingState.value = VoiceRecordingState()

        return try {
            activeRecorder?.stop()
            activeRecorder?.release()
            if (file != null && file.exists() && file.length() > 0L) {
                RecordedVoiceClip(
                    file = file,
                    uri = Uri.fromFile(file),
                    durationMs = duration
                )
            } else {
                null
            }
        } catch (_: Exception) {
            runCatching { activeRecorder?.release() }
            runCatching { file?.delete() }
            null
        }
    }

    fun cancelRecording() {
        meterJob?.cancel()
        meterJob = null
        val activeRecorder = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        _recordingState.value = VoiceRecordingState()
        runCatching { activeRecorder?.stop() }
        runCatching { activeRecorder?.release() }
        runCatching { file?.delete() }
    }
}

data class VoicePlaybackState(
    val activeMessageKey: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

class VoicePlayerController(private val context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _playbackState = MutableStateFlow(VoicePlaybackState())
    val playbackState: StateFlow<VoicePlaybackState> = _playbackState.asStateFlow()

    private var player: MediaPlayer? = null
    private var tickerJob: Job? = null

    fun togglePlayPause(messageKey: String, uriString: String, fallbackDurationMs: Long) {
        val current = _playbackState.value
        if (current.activeMessageKey == messageKey && player != null) {
            if (current.isPlaying) {
                runCatching { player?.pause() }
                tickerJob?.cancel()
                _playbackState.value = current.copy(isPlaying = false)
            } else {
                runCatching { player?.start() }
                _playbackState.value = current.copy(isPlaying = true)
                startProgressTicker(messageKey)
            }
            return
        }

        stop()

        val uri = Uri.parse(uriString)
        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
        }
        try {
            mp.setDataSource(appContext, uri)
            mp.prepare()
            val totalDuration = mp.duration.toLong().takeIf { it > 0L } ?: fallbackDurationMs
            mp.setOnCompletionListener {
                tickerJob?.cancel()
                _playbackState.value = VoicePlaybackState(
                    activeMessageKey = messageKey,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = totalDuration
                )
                runCatching { mp.seekTo(0) }
            }
            mp.start()
            player = mp
            _playbackState.value = VoicePlaybackState(
                activeMessageKey = messageKey,
                isPlaying = true,
                positionMs = 0L,
                durationMs = totalDuration
            )
            startProgressTicker(messageKey)
        } catch (_: Exception) {
            runCatching { mp.release() }
            _playbackState.value = VoicePlaybackState()
        }
    }

    fun seekTo(messageKey: String, fraction: Float) {
        val current = _playbackState.value
        if (current.activeMessageKey != messageKey) return
        val mp = player ?: return
        val targetMs = (current.durationMs * fraction.coerceIn(0f, 1f)).toInt()
        runCatching { mp.seekTo(targetMs) }
        _playbackState.value = current.copy(positionMs = targetMs.toLong())
    }

    fun stop() {
        tickerJob?.cancel()
        tickerJob = null
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
        _playbackState.value = VoicePlaybackState()
    }

    private fun startProgressTicker(messageKey: String) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val mp = player ?: break
                val isPlaying = runCatching { mp.isPlaying }.getOrDefault(false)
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                val dur = runCatching { mp.duration.toLong() }.getOrDefault(_playbackState.value.durationMs)
                _playbackState.value = VoicePlaybackState(
                    activeMessageKey = messageKey,
                    isPlaying = isPlaying,
                    positionMs = pos,
                    durationMs = dur
                )
                if (!isPlaying) break
                delay(80L)
            }
        }
    }
}
