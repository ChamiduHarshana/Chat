package com.example.calls

sealed interface CallState {
    data object Idle : CallState
    data class OutgoingRinging(val peerAddress: String, val peerName: String, val videoEnabled: Boolean) : CallState
    data class IncomingRinging(
        val callId: String,
        val peerAddress: String,
        val peerName: String,
        val videoEnabled: Boolean,
        val hostIp: String
    ) : CallState

    data class Connected(
        val callId: String,
        val peerAddress: String,
        val peerName: String,
        val connectedAtMs: Long
    ) : CallState
}

data class VideoCallUiState(
    val callState: CallState = CallState.Idle,
    val isMuted: Boolean = false,
    val isLocalVideoEnabled: Boolean = true,
    val isRemoteVideoActive: Boolean = false,
    val useFrontCamera: Boolean = true,
    val speakerphoneOn: Boolean = true,
    val audioOnlyFallback: Boolean = false,
    val statusNote: String = ""
)
