package com.example.data.repository

import com.example.data.dao.FeatureDao
import com.example.data.dao.GroupDao
import com.example.data.dao.MessageDao
import com.example.data.dao.PeerDao
import com.example.data.entity.ChatMessageEntity
import com.example.data.entity.DeliveryStatus
import com.example.data.entity.DraftEntity
import com.example.data.entity.GroupEntity
import com.example.data.entity.GroupMessageEntity
import com.example.data.entity.PeerEntity
import com.example.data.entity.SosAlertEntity
import com.example.data.entity.TransferDirection
import com.example.data.entity.TransferHistoryEntity
import com.example.data.entity.TransferState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class ChatRepository(
    private val peerDao: PeerDao,
    private val messageDao: MessageDao,
    private val groupDao: GroupDao,
    private val featureDao: FeatureDao? = null
) {
    val recentConversations: Flow<List<PeerEntity>> = peerDao.getRecentConversations()
    val allKnownPeers: Flow<List<PeerEntity>> = peerDao.getAllKnownPeers()
    val allGroups: Flow<List<GroupEntity>> = groupDao.observeAllGroups()
    val transferHistory: Flow<List<TransferHistoryEntity>> =
        featureDao?.observeTransferHistory() ?: flowOf(emptyList())
    val sosAlerts: Flow<List<SosAlertEntity>> =
        featureDao?.observeSosAlerts() ?: flowOf(emptyList())

    fun observePeer(address: String): Flow<PeerEntity?> = peerDao.observePeer(address)

    fun observeMessages(peerAddress: String): Flow<List<ChatMessageEntity>> =
        messageDao.getMessagesForPeer(peerAddress)

    fun observeGroup(groupId: String): Flow<GroupEntity?> = groupDao.observeGroup(groupId)

    fun observeGroupMessages(groupId: String): Flow<List<GroupMessageEntity>> =
        groupDao.observeMessagesForGroup(groupId)

    suspend fun getPeerOnce(address: String): PeerEntity? = peerDao.getPeerOnce(address)

    suspend fun getGroupOnce(groupId: String): GroupEntity? = groupDao.getGroupOnce(groupId)

    suspend fun upsertDiscoveredOrConnectedPeer(
        address: String,
        name: String,
        rssi: Int,
        isConnected: Boolean
    ) {
        val existing = peerDao.getPeerOnce(address)
        val mergedName = when {
            name.isNotBlank() && name != "Unknown Peer" -> name
            existing != null && existing.name.isNotBlank() -> existing.name
            else -> "BlueChat Peer"
        }
        val updated = existing?.copy(
            name = mergedName,
            rssi = rssi,
            lastSeenTimestamp = System.currentTimeMillis(),
            isConnected = isConnected
        ) ?: PeerEntity(
            address = address,
            name = mergedName,
            rssi = rssi,
            lastSeenTimestamp = System.currentTimeMillis(),
            isConnected = isConnected
        )
        peerDao.upsertPeer(updated)
    }

    suspend fun updatePeerProfile(
        address: String,
        name: String,
        phoneNumber: String?,
        age: String?
    ) {
        val existing = peerDao.getPeerOnce(address)
        if (existing != null) {
            peerDao.updatePeerProfile(address, name, phoneNumber, age)
        } else {
            peerDao.upsertPeer(
                PeerEntity(
                    address = address,
                    name = name,
                    phoneNumber = phoneNumber,
                    age = age,
                    lastSeenTimestamp = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun updatePeerAvatar(address: String, avatarLocalPath: String) {
        val existing = peerDao.getPeerOnce(address)
        if (existing != null) {
            peerDao.updatePeerAvatar(address, avatarLocalPath)
        } else {
            peerDao.upsertPeer(
                PeerEntity(
                    address = address,
                    name = "BlueChat Peer",
                    avatarLocalPath = avatarLocalPath,
                    lastSeenTimestamp = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun saveOutgoingMessage(
        peerAddress: String,
        peerName: String,
        text: String,
        wireMessageId: Int,
        initialStatus: DeliveryStatus
    ): Long {
        val now = System.currentTimeMillis()
        val id = messageDao.insertMessage(
            ChatMessageEntity(
                peerAddress = peerAddress,
                peerName = peerName,
                text = text,
                timestamp = now,
                isSentByMe = true,
                deliveryStatus = initialStatus,
                wireMessageId = wireMessageId
            )
        )
        updatePeerSummary(peerAddress, peerName, text, now, incrementUnread = false)
        return id
    }

    suspend fun saveIncomingMessage(
        peerAddress: String,
        peerName: String,
        text: String,
        isChatCurrentlyOpen: Boolean
    ) {
        val now = System.currentTimeMillis()
        val existing = peerDao.getPeerOnce(peerAddress)
        val resolvedName = peerName.ifBlank { existing?.name ?: "BlueChat Peer" }
        messageDao.insertMessage(
            ChatMessageEntity(
                peerAddress = peerAddress,
                peerName = resolvedName,
                text = text,
                timestamp = now,
                isSentByMe = false,
                deliveryStatus = DeliveryStatus.DELIVERED
            )
        )
        updatePeerSummary(peerAddress, resolvedName, text, now, incrementUnread = !isChatCurrentlyOpen)
    }

    suspend fun insertFileMessage(
        peerAddress: String,
        peerName: String,
        fileName: String,
        fileSize: Long,
        mimeType: String,
        localUri: String?,
        isSentByMe: Boolean,
        transferState: TransferState,
        voiceDurationMs: Long = 0L,
        isChatCurrentlyOpen: Boolean = true
    ): Long {
        val now = System.currentTimeMillis()
        val isVoice = mimeType.startsWith("audio/")
        val summary = when {
            isVoice && isSentByMe -> "Voice message"
            isVoice -> "Received voice message"
            isSentByMe -> "Sent file: $fileName"
            else -> "Received file: $fileName"
        }
        val id = messageDao.insertMessage(
            ChatMessageEntity(
                peerAddress = peerAddress,
                peerName = peerName,
                text = summary,
                timestamp = now,
                isSentByMe = isSentByMe,
                deliveryStatus = if (transferState == TransferState.COMPLETED) DeliveryStatus.DELIVERED else DeliveryStatus.SENDING,
                fileName = fileName,
                fileSize = fileSize,
                mimeType = mimeType,
                localUri = localUri,
                transferProgress = if (transferState == TransferState.COMPLETED) 1f else 0f,
                transferState = transferState,
                voiceDurationMs = voiceDurationMs
            )
        )
        updatePeerSummary(
            peerAddress = peerAddress,
            peerName = peerName,
            previewText = summary,
            timestamp = now,
            incrementUnread = !isSentByMe && !isChatCurrentlyOpen
        )
        return id
    }

    suspend fun updateFileTransferProgress(
        messageId: Long,
        progress: Float,
        state: TransferState,
        localUri: String? = null
    ) {
        val delivery = when (state) {
            TransferState.COMPLETED -> DeliveryStatus.DELIVERED
            TransferState.FAILED, TransferState.CANCELLED -> DeliveryStatus.FAILED
            else -> DeliveryStatus.SENDING
        }
        messageDao.updateFileTransfer(
            id = messageId,
            progress = progress.coerceIn(0f, 1f),
            state = state,
            localUri = localUri,
            deliveryStatus = delivery
        )
    }

    // -------------------------------------------------------------------------
    // Offline Group Chat Persistence
    // -------------------------------------------------------------------------

    suspend fun createOrUpdateGroup(
        groupId: String,
        name: String,
        memberAddresses: List<String>,
        memberNames: List<String>
    ) {
        val existing = groupDao.getGroupOnce(groupId)
        val group = existing?.copy(
            name = name.ifBlank { existing.name },
            memberAddresses = memberAddresses.ifEmpty { existing.memberAddresses },
            memberNames = memberNames.ifEmpty { existing.memberNames }
        ) ?: GroupEntity(
            groupId = groupId,
            name = name,
            memberAddresses = memberAddresses,
            memberNames = memberNames
        )
        groupDao.upsertGroup(group)
    }

    suspend fun saveGroupTextMessage(
        groupId: String,
        groupName: String,
        memberAddresses: List<String>,
        memberNames: List<String>,
        senderAddress: String,
        senderName: String,
        text: String,
        isSentByMe: Boolean,
        wireMessageId: Int,
        initialStatus: DeliveryStatus,
        isGroupOpen: Boolean
    ): Long {
        val now = System.currentTimeMillis()
        val existingGroup = groupDao.getGroupOnce(groupId)
        val id = groupDao.insertGroupMessage(
            GroupMessageEntity(
                groupId = groupId,
                senderAddress = senderAddress,
                senderName = senderName,
                text = text,
                timestamp = now,
                isSentByMe = isSentByMe,
                deliveryStatus = initialStatus,
                wireMessageId = wireMessageId
            )
        )
        val preview = if (isSentByMe) "You: $text" else "$senderName: $text"
        val unread = if (isSentByMe || isGroupOpen) 0 else (existingGroup?.unreadCount ?: 0) + 1
        groupDao.upsertGroup(
            (existingGroup ?: GroupEntity(
                groupId = groupId,
                name = groupName,
                memberAddresses = memberAddresses,
                memberNames = memberNames,
                createdAt = now
            )).copy(
                name = groupName.ifBlank { existingGroup?.name ?: "Group" },
                lastMessage = preview,
                lastMessageTimestamp = now,
                unreadCount = unread
            )
        )
        return id
    }

    suspend fun insertGroupFileMessage(
        groupId: String,
        groupName: String,
        senderAddress: String,
        senderName: String,
        fileName: String,
        fileSize: Long,
        mimeType: String,
        localUri: String?,
        isSentByMe: Boolean,
        transferState: TransferState,
        voiceDurationMs: Long = 0L,
        isGroupOpen: Boolean = true
    ): Long {
        val now = System.currentTimeMillis()
        val isVoice = mimeType.startsWith("audio/")
        val previewLabel = if (isVoice) "Voice message" else fileName
        val summary = if (isSentByMe) "You: $previewLabel" else "$senderName: $previewLabel"
        val existingGroup = groupDao.getGroupOnce(groupId)
        val id = groupDao.insertGroupMessage(
            GroupMessageEntity(
                groupId = groupId,
                senderAddress = senderAddress,
                senderName = senderName,
                text = previewLabel,
                timestamp = now,
                isSentByMe = isSentByMe,
                deliveryStatus = if (transferState == TransferState.COMPLETED) DeliveryStatus.DELIVERED else DeliveryStatus.SENDING,
                fileName = fileName,
                fileSize = fileSize,
                mimeType = mimeType,
                localUri = localUri,
                transferProgress = if (transferState == TransferState.COMPLETED) 1f else 0f,
                transferState = transferState,
                voiceDurationMs = voiceDurationMs
            )
        )
        val unread = if (isSentByMe || isGroupOpen) 0 else (existingGroup?.unreadCount ?: 0) + 1
        groupDao.upsertGroup(
            (existingGroup ?: GroupEntity(
                groupId = groupId,
                name = groupName,
                memberAddresses = listOf(senderAddress),
                memberNames = listOf(senderName),
                createdAt = now
            )).copy(
                lastMessage = summary,
                lastMessageTimestamp = now,
                unreadCount = unread
            )
        )
        return id
    }

    suspend fun updateGroupMessageStatus(id: Long, status: DeliveryStatus) {
        groupDao.updateGroupMessageStatus(id, status)
    }

    suspend fun updateGroupFileTransferProgress(
        messageId: Long,
        progress: Float,
        state: TransferState,
        localUri: String? = null
    ) {
        val delivery = when (state) {
            TransferState.COMPLETED -> DeliveryStatus.DELIVERED
            TransferState.FAILED, TransferState.CANCELLED -> DeliveryStatus.FAILED
            else -> DeliveryStatus.SENDING
        }
        groupDao.updateGroupMessageTransfer(
            id = messageId,
            progress = progress.coerceIn(0f, 1f),
            state = state,
            localUri = localUri,
            deliveryStatus = delivery
        )
    }

    suspend fun markGroupRead(groupId: String) {
        groupDao.clearUnreadCount(groupId)
    }

    private suspend fun updatePeerSummary(
        peerAddress: String,
        peerName: String,
        previewText: String,
        timestamp: Long,
        incrementUnread: Boolean
    ) {
        val existing = peerDao.getPeerOnce(peerAddress)
        val resolvedName = peerName.ifBlank { existing?.name ?: "BlueChat Peer" }
        val newUnread = if (incrementUnread) (existing?.unreadCount ?: 0) + 1 else 0
        peerDao.upsertPeer(
            (existing ?: PeerEntity(address = peerAddress, name = resolvedName)).copy(
                name = resolvedName,
                lastMessage = previewText,
                lastMessageTimestamp = timestamp,
                lastSeenTimestamp = timestamp,
                unreadCount = newUnread,
                isConnected = true
            )
        )
    }

    suspend fun updateMessageStatus(id: Long, status: DeliveryStatus) {
        messageDao.updateDeliveryStatus(id, status)
    }

    suspend fun markMessageDeliveredByWireId(peerAddress: String, wireMessageId: Int) {
        messageDao.updateDeliveryStatusByWireId(
            peerAddress = peerAddress,
            wireMessageId = wireMessageId,
            status = DeliveryStatus.DELIVERED
        )
    }

    suspend fun getQueuedMessagesForPeer(peerAddress: String): List<ChatMessageEntity> =
        messageDao.getMessagesByStatus(peerAddress, DeliveryStatus.QUEUED)

    suspend fun markConversationRead(peerAddress: String) {
        peerDao.clearUnreadCount(peerAddress)
    }

    suspend fun setPeerConnected(peerAddress: String, connected: Boolean) {
        peerDao.setConnected(peerAddress, connected)
    }

    suspend fun resetAllConnectedFlags() {
        peerDao.resetAllConnectedFlags()
    }

    suspend fun setMessageReaction(messageId: Long, reaction: String?) {
        messageDao.updateReaction(messageId, reaction)
    }

    suspend fun applyRemoteReaction(peerAddress: String, wireMessageId: Int, reaction: String?) {
        messageDao.updateReactionByWireId(peerAddress, wireMessageId, reaction)
    }

    suspend fun setMessagePinned(messageId: Long, pinned: Boolean) {
        messageDao.updatePinned(messageId, pinned)
    }

    suspend fun setGroupMessageReaction(messageId: Long, reaction: String?) {
        groupDao.updateGroupReaction(messageId, reaction)
    }

    suspend fun applyRemoteGroupReaction(groupId: String, wireMessageId: Int, reaction: String?) {
        groupDao.updateGroupReactionByWireId(groupId, wireMessageId, reaction)
    }

    suspend fun setGroupMessagePinned(messageId: Long, pinned: Boolean) {
        groupDao.updateGroupPinned(messageId, pinned)
    }

    fun observeDraft(chatKey: String): Flow<String?> =
        featureDao?.observeDraft(chatKey) ?: flowOf(null)

    suspend fun getDraftOnce(chatKey: String): String? = featureDao?.getDraftOnce(chatKey)

    suspend fun saveDraft(chatKey: String, text: String) {
        val dao = featureDao ?: return
        if (text.isBlank()) {
            dao.deleteDraft(chatKey)
        } else {
            dao.upsertDraft(DraftEntity(chatKey = chatKey, draftText = text))
        }
    }

    suspend fun clearDraft(chatKey: String) {
        featureDao?.deleteDraft(chatKey)
    }

    suspend fun logTransferHistory(
        peerAddress: String,
        peerName: String,
        fileName: String,
        fileSize: Long,
        mimeType: String,
        localUri: String?,
        direction: TransferDirection,
        state: TransferState,
        avgSpeedMbps: Double
    ) {
        featureDao?.insertTransferHistory(
            TransferHistoryEntity(
                peerAddress = peerAddress,
                peerName = peerName,
                fileName = fileName,
                fileSize = fileSize,
                mimeType = mimeType,
                localUri = localUri,
                direction = direction,
                state = state,
                avgSpeedMbps = avgSpeedMbps
            )
        )
    }

    suspend fun clearTransferHistory() {
        featureDao?.clearTransferHistory()
    }

    suspend fun saveSosAlert(alert: SosAlertEntity) {
        featureDao?.upsertSosAlert(alert)
    }

    suspend fun acknowledgeSos(id: String) {
        featureDao?.acknowledgeSos(id)
    }

    suspend fun clearSosAlerts() {
        featureDao?.clearSosAlerts()
    }

    suspend fun clearAllHistory() {
        messageDao.clearAllMessages()
        peerDao.clearAllPeers()
        groupDao.clearAllGroupMessages()
        groupDao.clearAllGroups()
        featureDao?.clearTransferHistory()
        featureDao?.clearSosAlerts()
    }
}
