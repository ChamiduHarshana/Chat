package com.example.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey
    val groupId: String,
    val name: String,
    val memberAddresses: List<String>,
    val memberNames: List<String>,
    val createdAt: Long = System.currentTimeMillis(),
    val lastMessage: String? = null,
    val lastMessageTimestamp: Long = 0L,
    val unreadCount: Int = 0
)

@Entity(
    tableName = "group_messages",
    indices = [Index(value = ["groupId", "timestamp"])]
)
data class GroupMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val groupId: String,
    val senderAddress: String,
    val senderName: String,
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
