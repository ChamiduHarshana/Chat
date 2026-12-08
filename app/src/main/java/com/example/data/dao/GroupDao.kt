package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.entity.DeliveryStatus
import com.example.data.entity.GroupEntity
import com.example.data.entity.GroupMessageEntity
import com.example.data.entity.TransferState
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupDao {

    @Query("SELECT * FROM groups ORDER BY CASE WHEN lastMessageTimestamp > 0 THEN lastMessageTimestamp ELSE createdAt END DESC")
    fun observeAllGroups(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups WHERE groupId = :groupId LIMIT 1")
    fun observeGroup(groupId: String): Flow<GroupEntity?>

    @Query("SELECT * FROM groups WHERE groupId = :groupId LIMIT 1")
    suspend fun getGroupOnce(groupId: String): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: GroupEntity)

    @Query("UPDATE groups SET unreadCount = 0 WHERE groupId = :groupId")
    suspend fun clearUnreadCount(groupId: String)

    @Query("SELECT * FROM group_messages WHERE groupId = :groupId ORDER BY timestamp ASC, id ASC")
    fun observeMessagesForGroup(groupId: String): Flow<List<GroupMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGroupMessage(message: GroupMessageEntity): Long

    @Query("UPDATE group_messages SET deliveryStatus = :status WHERE id = :id")
    suspend fun updateGroupMessageStatus(id: Long, status: DeliveryStatus)

    @Query(
        "UPDATE group_messages SET transferProgress = :progress, transferState = :state, localUri = COALESCE(:localUri, localUri), deliveryStatus = :deliveryStatus WHERE id = :id"
    )
    suspend fun updateGroupMessageTransfer(
        id: Long,
        progress: Float,
        state: TransferState,
        localUri: String?,
        deliveryStatus: DeliveryStatus
    )

    @Query("UPDATE group_messages SET reaction = :reaction WHERE id = :id")
    suspend fun updateGroupReaction(id: Long, reaction: String?)

    @Query("UPDATE group_messages SET reaction = :reaction WHERE groupId = :groupId AND wireMessageId = :wireMessageId")
    suspend fun updateGroupReactionByWireId(groupId: String, wireMessageId: Int, reaction: String?)

    @Query("UPDATE group_messages SET isPinned = :pinned WHERE id = :id")
    suspend fun updateGroupPinned(id: Long, pinned: Boolean)

    @Query("UPDATE group_messages SET reaction = :reaction WHERE id = :id")
    suspend fun setGroupReaction(id: Long, reaction: String?)

    @Query(
        "UPDATE group_messages SET reaction = :reaction WHERE groupId = :groupId AND wireMessageId = :wireMessageId"
    )
    suspend fun setGroupReactionByWireId(groupId: String, wireMessageId: Int, reaction: String?)

    @Query("UPDATE group_messages SET isPinned = :pinned WHERE id = :id")
    suspend fun setGroupPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM group_messages")
    suspend fun clearAllGroupMessages()

    @Query("DELETE FROM groups")
    suspend fun clearAllGroups()
}
