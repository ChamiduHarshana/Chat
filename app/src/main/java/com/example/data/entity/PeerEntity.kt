package com.example.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "peers")
data class PeerEntity(
    @PrimaryKey
    val address: String,
    val name: String,
    val phoneNumber: String? = null,
    val age: String? = null,
    val avatarLocalPath: String? = null,
    val lastMessage: String? = null,
    val lastMessageTimestamp: Long = 0L,
    val unreadCount: Int = 0,
    val lastSeenTimestamp: Long = System.currentTimeMillis(),
    val rssi: Int = -70,
    val isConnected: Boolean = false
)
