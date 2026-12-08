package com.example.transfer

import android.net.Uri
import com.example.data.entity.TransferState

sealed interface P2pConnectionState {
    data object Idle : P2pConnectionState
    data object Discovering : P2pConnectionState
    data object Connecting : P2pConnectionState
    data class Connected(
        val isGroupOwner: Boolean,
        val groupOwnerAddress: String
    ) : P2pConnectionState
    data class Error(val reason: String) : P2pConnectionState
}

data class ActiveTransferInfo(
    val messageId: Long,
    val fileName: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val progress: Float,
    val speedMbps: Double,
    val state: TransferState
)

data class FileMetadata(
    val fileName: String,
    val fileSize: Long,
    val mimeType: String
)

data class PendingSharePayload(
    val id: String,
    val uris: List<Uri> = emptyList(),
    val sharedText: String? = null,
    val itemCount: Int = uris.size,
    val totalBytes: Long = 0L,
    val summaryLabel: String = "",
    val primaryMimeType: String = "*/*",
    val previewUri: Uri? = uris.firstOrNull()
)

data class IncomingDropRequest(
    val id: String,
    val peerAddress: String = "",
    val senderName: String,
    val senderPhone: String? = null,
    val isPhoneHidden: Boolean = senderPhone.isNullOrBlank(),
    val senderDpUri: Uri? = null,
    val fileName: String,
    val fileCount: Int = 1,
    val totalBytes: Long = 0L,
    val mimeType: String = "*/*",
    val previewMessage: String? = null,
    val thumbnailPreviewPath: String? = null,
    val awaitingAcceptance: Boolean = true
)

fun formatReadableByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(java.util.Locale.US, "%.2f MB", bytes / mb)
        bytes >= kb -> String.format(java.util.Locale.US, "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}

data class RadarPeerTransferState(
    val peerAddress: String,
    val peerName: String,
    val progress: Float = 0f,
    val state: TransferState = TransferState.NONE,
    val statusLabel: String = "",
    val speedMbps: Double = 0.0,
    val updatedAtMs: Long = System.currentTimeMillis()
)
