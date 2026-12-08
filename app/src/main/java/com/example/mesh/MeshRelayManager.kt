package com.example.mesh

import com.example.bluetooth.ReassembledPacket
import com.example.data.entity.DeliveryStatus
import com.example.data.entity.SosAlertEntity
import com.example.data.repository.ChatRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class MeshRelayManager(
    private val repository: ChatRepository,
    private val getLocalDisplayName: () -> String,
    private val sendBleMeshRelay: suspend (
        packetId: String,
        originAddress: String,
        originName: String,
        targetAddress: String,
        hopCount: Int,
        maxHops: Int,
        body: String
    ) -> Boolean,
    private val sendBleSosAlert: suspend (
        alertId: String,
        originAddress: String,
        originName: String,
        hopCount: Int,
        maxHops: Int,
        note: String
    ) -> Boolean,
    private val onAlertEvent: (title: String, body: String, isSos: Boolean) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val logIdGen = AtomicLong(1L)

    // Bounded LRU deduplication set capped at MAX_SEEN_IDS (500)
    private val seenIds = object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
            return size > MAX_SEEN_IDS
        }
    }

    private val _hopLogs = MutableStateFlow<List<MeshHopLogEntry>>(emptyList())
    val hopLogs: StateFlow<List<MeshHopLogEntry>> = _hopLogs.asStateFlow()

    fun sendMeshMessage(
        targetAddress: String,
        targetLabel: String,
        body: String
    ) {
        val cleanBody = body.trim()
        if (cleanBody.isEmpty()) return
        val packetId = "m_${UUID.randomUUID().toString().take(8)}"
        markSeen(packetId)
        val localName = getLocalDisplayName().ifBlank { "BlueChat Node" }

        scope.launch {
            val ok = sendBleMeshRelay(
                packetId,
                "LOCAL",
                localName,
                targetAddress,
                1,
                DEFAULT_MAX_HOPS,
                cleanBody
            )
            appendHopLog(
                MeshHopLogEntry(
                    id = logIdGen.getAndIncrement(),
                    packetId = packetId,
                    originName = localName,
                    targetLabel = targetLabel.ifBlank { targetAddress },
                    hopCount = 1,
                    maxHops = DEFAULT_MAX_HOPS,
                    direction = MeshHopDirection.ORIGINATED,
                    isSos = false,
                    summary = if (ok) cleanBody else "Queued offline: $cleanBody"
                )
            )
        }
    }

    fun sendSosBroadcast(note: String) {
        val cleanNote = note.trim().ifBlank { "Emergency assistance requested nearby!" }
        val alertId = "sos_${UUID.randomUUID().toString().take(8)}"
        markSeen(alertId)
        val localName = getLocalDisplayName().ifBlank { "BlueChat User" }

        scope.launch {
            repository.saveSosAlert(
                SosAlertEntity(
                    alertId = alertId,
                    originAddress = "LOCAL",
                    originName = localName,
                    note = cleanNote,
                    hopCount = 1,
                    isAcknowledged = true,
                    isSentByMe = true
                )
            )
            sendBleSosAlert(
                alertId,
                "LOCAL",
                localName,
                1,
                SOS_MAX_HOPS,
                cleanNote
            )
            appendHopLog(
                MeshHopLogEntry(
                    id = logIdGen.getAndIncrement(),
                    packetId = alertId,
                    originName = localName,
                    targetLabel = "ALL NEARBY (SOS)",
                    hopCount = 1,
                    maxHops = SOS_MAX_HOPS,
                    direction = MeshHopDirection.ORIGINATED,
                    isSos = true,
                    summary = cleanNote
                )
            )
        }
    }

    fun handleIncomingMeshRelay(peerAddress: String, packet: ReassembledPacket.MeshRelayPacket) {
        if (!markSeenIfNew(packet.packetId)) {
            appendHopLog(
                MeshHopLogEntry(
                    id = logIdGen.getAndIncrement(),
                    packetId = packet.packetId,
                    originName = packet.originName,
                    targetLabel = packet.targetAddress,
                    hopCount = packet.hopCount,
                    maxHops = packet.maxHops,
                    direction = MeshHopDirection.DROPPED_DUPLICATE,
                    isSos = false,
                    summary = "Ignored duplicate packet"
                )
            )
            return
        }

        val resolvedOriginAddr = if (packet.originAddress == "LOCAL" || packet.originAddress.isBlank()) {
            peerAddress
        } else {
            packet.originAddress
        }

        val localName = getLocalDisplayName()
        val isBroadcast = packet.targetAddress.equals(BROADCAST_TARGET, ignoreCase = true)
        val isForMe = isBroadcast ||
            packet.targetAddress.equals(localName, ignoreCase = true)

        scope.launch {
            if (isForMe) {
                repository.saveIncomingMessage(
                    peerAddress = resolvedOriginAddr,
                    peerName = packet.originName,
                    text = "[Mesh • ${packet.hopCount} hop] ${packet.body}",
                    isChatCurrentlyOpen = false
                )
                appendHopLog(
                    MeshHopLogEntry(
                        id = logIdGen.getAndIncrement(),
                        packetId = packet.packetId,
                        originName = packet.originName,
                        targetLabel = if (isBroadcast) "Mesh Broadcast" else "This Device",
                        hopCount = packet.hopCount,
                        maxHops = packet.maxHops,
                        direction = MeshHopDirection.DELIVERED_LOCAL,
                        isSos = false,
                        summary = packet.body
                    )
                )
                onAlertEvent(
                    "Mesh Message (${packet.originName})",
                    packet.body,
                    false
                )
            }

            if (packet.hopCount < packet.maxHops) {
                val nextHop = packet.hopCount + 1
                val relayed = sendBleMeshRelay(
                    packet.packetId,
                    resolvedOriginAddr,
                    packet.originName,
                    packet.targetAddress,
                    nextHop,
                    packet.maxHops,
                    packet.body
                )
                if (relayed && !isForMe) {
                    appendHopLog(
                        MeshHopLogEntry(
                            id = logIdGen.getAndIncrement(),
                            packetId = packet.packetId,
                            originName = packet.originName,
                            targetLabel = packet.targetAddress,
                            hopCount = nextHop,
                            maxHops = packet.maxHops,
                            direction = MeshHopDirection.RELAYED,
                            isSos = false,
                            summary = "Relayed hop $nextHop/${packet.maxHops}"
                        )
                    )
                }
            } else if (!isForMe) {
                appendHopLog(
                    MeshHopLogEntry(
                        id = logIdGen.getAndIncrement(),
                        packetId = packet.packetId,
                        originName = packet.originName,
                        targetLabel = packet.targetAddress,
                        hopCount = packet.hopCount,
                        maxHops = packet.maxHops,
                        direction = MeshHopDirection.DROPPED_TTL,
                        isSos = false,
                        summary = "Max hops reached"
                    )
                )
            }
        }
    }

    fun handleIncomingSosAlert(peerAddress: String, packet: ReassembledPacket.SosAlertPacket) {
        if (!markSeenIfNew(packet.alertId)) return

        val resolvedOriginAddr = if (packet.originAddress == "LOCAL" || packet.originAddress.isBlank()) {
            peerAddress
        } else {
            packet.originAddress
        }

        scope.launch {
            repository.saveSosAlert(
                SosAlertEntity(
                    alertId = packet.alertId,
                    originAddress = resolvedOriginAddr,
                    originName = packet.originName,
                    note = packet.note,
                    hopCount = packet.hopCount,
                    isAcknowledged = false,
                    isSentByMe = false
                )
            )
            repository.saveGroupTextMessage(
                groupId = "sos_channel",
                groupName = "Emergency SOS Mesh",
                memberAddresses = listOf(resolvedOriginAddr),
                memberNames = listOf(packet.originName),
                senderAddress = resolvedOriginAddr,
                senderName = packet.originName,
                text = "SOS (${packet.hopCount} hop): ${packet.note}",
                isSentByMe = false,
                wireMessageId = 0,
                initialStatus = DeliveryStatus.DELIVERED,
                isGroupOpen = false
            )
            appendHopLog(
                MeshHopLogEntry(
                    id = logIdGen.getAndIncrement(),
                    packetId = packet.alertId,
                    originName = packet.originName,
                    targetLabel = "SOS BROADCAST",
                    hopCount = packet.hopCount,
                    maxHops = packet.maxHops,
                    direction = MeshHopDirection.DELIVERED_LOCAL,
                    isSos = true,
                    summary = packet.note
                )
            )
            onAlertEvent(
                "SOS Alert from ${packet.originName}",
                packet.note,
                true
            )

            if (packet.hopCount < packet.maxHops) {
                val nextHop = packet.hopCount + 1
                sendBleSosAlert(
                    packet.alertId,
                    resolvedOriginAddr,
                    packet.originName,
                    nextHop,
                    packet.maxHops,
                    packet.note
                )
            }
        }
    }

    internal fun markSeenIfNew(id: String): Boolean = synchronized(seenIds) {
        if (seenIds.containsKey(id)) {
            false
        } else {
            seenIds[id] = true
            true
        }
    }

    private fun markSeen(id: String) = synchronized(seenIds) {
        seenIds[id] = true
    }

    internal fun seenCacheSize(): Int = synchronized(seenIds) { seenIds.size }

    private fun appendHopLog(entry: MeshHopLogEntry) {
        _hopLogs.update { current -> (listOf(entry) + current).take(100) }
    }

    companion object {
        const val DEFAULT_MAX_HOPS = 4
        const val SOS_MAX_HOPS = 5
        const val MAX_SEEN_IDS = 500
        const val BROADCAST_TARGET = "BROADCAST"
    }
}
