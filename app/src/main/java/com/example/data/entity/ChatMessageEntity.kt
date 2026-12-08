package com.example.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["peerAddress", "timestamp"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val peerAddress: String,
    val peerName: String,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isSentByMe: Boolean,
    val deliveryStatus: DeliveryStatus = DeliveryStatus.SENT,
    val wireMessageId: Int = 0,
    val fileName: String? = null,
    val fileSize: Long = 0L,
    val mimeType: String? = null,
    val localUri: String? = null,
    val transferProgress: Float = 0f,
    val transferState: TransferState = TransferState.NONE,
    val voiceDurationMs: Long = 0L,
    val reaction: String? = null,
    val isPinned: Boolean = false
) {
    val isFileAttachment: Boolean
        get() = !fileName.isNullOrBlank()

    val isVoiceMessage: Boolean
        get() = mimeType?.startsWith("audio/") == true && !localUri.isNullOrBlank()
}
