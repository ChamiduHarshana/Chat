package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.entity.PeerEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PeerDao {

    @Query(
        "SELECT * FROM peers WHERE lastMessage IS NOT NULL ORDER BY lastMessageTimestamp DESC"
    )
    fun getRecentConversations(): Flow<List<PeerEntity>>

    @Query("SELECT * FROM peers ORDER BY lastSeenTimestamp DESC")
    fun getAllKnownPeers(): Flow<List<PeerEntity>>

    @Query("SELECT * FROM peers WHERE address = :address LIMIT 1")
    fun observePeer(address: String): Flow<PeerEntity?>

    @Query("SELECT * FROM peers WHERE address = :address LIMIT 1")
    suspend fun getPeerOnce(address: String): PeerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: PeerEntity)

    @Query("UPDATE peers SET name = :name, phoneNumber = :phoneNumber, age = :age WHERE address = :address")
    suspend fun updatePeerProfile(address: String, name: String, phoneNumber: String?, age: String?)

    @Query("UPDATE peers SET avatarLocalPath = :avatarLocalPath WHERE address = :address")
    suspend fun updatePeerAvatar(address: String, avatarLocalPath: String)

    @Query("UPDATE peers SET unreadCount = 0 WHERE address = :address")
    suspend fun clearUnreadCount(address: String)

    @Query("UPDATE peers SET isConnected = :connected WHERE address = :address")
    suspend fun setConnected(address: String, connected: Boolean)

    @Query("UPDATE peers SET isConnected = 0")
    suspend fun resetAllConnectedFlags()

    @Query("DELETE FROM peers")
    suspend fun clearAllPeers()
}
