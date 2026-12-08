package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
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

class BlueChatConverters {
    @TypeConverter
    fun fromStatus(status: DeliveryStatus): String = status.name

    @TypeConverter
    fun toStatus(value: String): DeliveryStatus =
        runCatching { DeliveryStatus.valueOf(value) }.getOrDefault(DeliveryStatus.SENT)

    @TypeConverter
    fun fromTransferState(state: TransferState): String = state.name

    @TypeConverter
    fun toTransferState(value: String): TransferState =
        runCatching { TransferState.valueOf(value) }.getOrDefault(TransferState.NONE)

    @TypeConverter
    fun fromTransferDirection(direction: TransferDirection): String = direction.name

    @TypeConverter
    fun toTransferDirection(value: String): TransferDirection =
        runCatching { TransferDirection.valueOf(value) }.getOrDefault(TransferDirection.SENT)

    @TypeConverter
    fun fromStringList(list: List<String>): String = list.joinToString(separator = "\u001F")

    @TypeConverter
    fun toStringList(value: String): List<String> =
        if (value.isBlank()) emptyList() else value.split("\u001F")
}

@Database(
    entities = [
        PeerEntity::class,
        ChatMessageEntity::class,
        GroupEntity::class,
        GroupMessageEntity::class,
        TransferHistoryEntity::class,
        DraftEntity::class,
        SosAlertEntity::class
    ],
    version = 5,
    exportSchema = false
)
@TypeConverters(BlueChatConverters::class)
abstract class BlueChatDatabase : RoomDatabase() {
    abstract fun peerDao(): PeerDao
    abstract fun messageDao(): MessageDao
    abstract fun groupDao(): GroupDao
    abstract fun featureDao(): FeatureDao

    companion object {
        @Volatile
        private var INSTANCE: BlueChatDatabase? = null

        fun getInstance(context: Context): BlueChatDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BlueChatDatabase::class.java,
                    "bluechat_offline.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
