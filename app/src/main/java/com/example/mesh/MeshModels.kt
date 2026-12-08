package com.example.mesh

enum class MeshHopDirection {
    ORIGINATED,
    DELIVERED_LOCAL,
    RELAYED,
    DROPPED_DUPLICATE,
    DROPPED_TTL
}

data class MeshHopLogEntry(
    val id: Long,
    val packetId: String,
    val originName: String,
    val targetLabel: String,
    val hopCount: Int,
    val maxHops: Int,
    val direction: MeshHopDirection,
    val isSos: Boolean,
    val summary: String,
    val timestamp: Long = System.currentTimeMillis()
)
