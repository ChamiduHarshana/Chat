package com.example.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class TransferDirection {
    SENT,
    RECEIVED
}

@Entity(tableName = "transfer_history")
data class TransferHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val peerAddress: String,
    val peerName: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val mimeType: String,
    val localUri: String?,
    val direction: TransferDirection,
    val status: TransferState,
    val speedMbps: Float = 0f,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey
    val targetKey: String,
    val text: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "sos_alerts")
data class SosAlertEntity(
    @PrimaryKey
    val alertId: String,
    val originAddress: String,
    val originName: String,
    val note: String,
    val hopCount: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val isAcknowledged: Boolean = false,
    val isSentByMe: Boolean = false
)
