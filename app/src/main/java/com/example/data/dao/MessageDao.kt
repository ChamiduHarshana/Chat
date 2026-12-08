package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.entity.ChatMessageEntity
import com.example.data.entity.DeliveryStatus
import com.example.data.entity.TransferState
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {

    @Query("SELECT * FROM chat_messages WHERE peerAddress = :peerAddress ORDER BY timestamp ASC, id ASC")
    fun getMessagesForPeer(peerAddress: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: Long): ChatMessageEntity?

    @Query(
        "SELECT * FROM chat_messages WHERE peerAddress = :peerAddress AND isSentByMe = 1 AND deliveryStatus = :status ORDER BY timestamp ASC, id ASC"
    )
    suspend fun getMessagesByStatus(
        peerAddress: String,
        status: DeliveryStatus = DeliveryStatus.QUEUED
    ): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET deliveryStatus = :status WHERE id = :id")
    suspend fun updateDeliveryStatus(id: Long, status: DeliveryStatus)

    @Query(
        "UPDATE chat_messages SET deliveryStatus = :status WHERE peerAddress = :peerAddress AND wireMessageId = :wireMessageId AND isSentByMe = 1"
    )
    suspend fun updateDeliveryStatusByWireId(
        peerAddress: String,
        wireMessageId: Int,
        status: DeliveryStatus
    )

    @Query(
        "UPDATE chat_messages SET transferProgress = :progress, transferState = :state, localUri = COALESCE(:localUri, localUri), deliveryStatus = :deliveryStatus WHERE id = :id"
    )
    suspend fun updateFileTransfer(
        id: Long,
        progress: Float,
        state: TransferState,
        localUri: String?,
        deliveryStatus: DeliveryStatus
    )

    @Query("UPDATE chat_messages SET reaction = :reaction WHERE id = :id")
    suspend fun updateReaction(id: Long, reaction: String?)

    @Query("UPDATE chat_messages SET reaction = :reaction WHERE peerAddress = :peerAddress AND wireMessageId = :wireMessageId")
    suspend fun updateReactionByWireId(peerAddress: String, wireMessageId: Int, reaction: String?)

    @Query("UPDATE chat_messages SET isPinned = :pinned WHERE id = :id")
    suspend fun updatePinned(id: Long, pinned: Boolean)

    @Query("UPDATE chat_messages SET reaction = :reaction WHERE id = :id")
    suspend fun setReaction(id: Long, reaction: String?)

    @Query(
        "UPDATE chat_messages SET reaction = :reaction WHERE peerAddress = :peerAddress AND wireMessageId = :wireMessageId"
    )
    suspend fun setReactionByWireId(peerAddress: String, wireMessageId: Int, reaction: String?)

    @Query("UPDATE chat_messages SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM chat_messages WHERE peerAddress = :peerAddress")
    suspend fun deleteMessagesForPeer(peerAddress: String)

    @Query("DELETE FROM chat_messages")
    suspend fun clearAllMessages()
}
