package com.example.walkietalkie

data class WalkieChannelOption(
    val id: String,
    val label: String,
    val isGroup: Boolean
)

data class WalkieMemberStatus(
    val address: String,
    val name: String,
    val avatarPath: String? = null,
    val isOnline: Boolean = false
)

data class WalkieFloorEvent(
    val id: Long,
    val speakerName: String,
    val channelLabel: String,
    val durationSec: Int,
    val timestamp: Long = System.currentTimeMillis()
)

data class WalkieTalkieUiState(
    val activeChannelId: String = OPEN_NEARBY_CHANNEL_ID,
    val activeChannelLabel: String = "Nearby Open",
    val isTransmitting: Boolean = false,
    val isReceiving: Boolean = false,
    val isSomeoneSpeaking: Boolean = false,
    val activeSpeakerAddress: String? = null,
    val activeSpeakerName: String? = null,
    val activeSpeakerDp: String? = null,
    val handsFreeLocked: Boolean = false,
    val speakerphoneOn: Boolean = true,
    val isMuted: Boolean = false,
    val rogerBeepEnabled: Boolean = true,
    val talkClashWarning: String? = null,
    val decibels: Float = -58f,
    val liveWaveform: List<Float> = List(28) { 0.12f },
    val floorHistory: List<WalkieFloorEvent> = emptyList()
) {
    companion object {
        const val OPEN_NEARBY_CHANNEL_ID = "open_nearby"
    }
}
