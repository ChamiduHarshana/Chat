package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.entity.DraftEntity
import com.example.data.entity.SosAlertEntity
import com.example.data.entity.TransferHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FeatureDao {

    @Query("SELECT * FROM transfer_history ORDER BY timestamp DESC")
    fun observeTransferHistory(): Flow<List<TransferHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransferHistory(entry: TransferHistoryEntity): Long

    @Query("DELETE FROM transfer_history")
    suspend fun clearTransferHistory()

    @Query("SELECT * FROM drafts WHERE targetKey = :targetKey LIMIT 1")
    fun observeDraft(targetKey: String): Flow<DraftEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDraft(draft: DraftEntity)

    @Query("DELETE FROM drafts WHERE targetKey = :targetKey")
    suspend fun deleteDraft(targetKey: String)

    @Query("SELECT * FROM sos_alerts ORDER BY timestamp DESC")
    fun observeSosAlerts(): Flow<List<SosAlertEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSosAlert(alert: SosAlertEntity)

    @Query("UPDATE sos_alerts SET isAcknowledged = 1 WHERE alertId = :alertId")
    suspend fun acknowledgeSos(alertId: String)

    @Query("DELETE FROM sos_alerts")
    suspend fun clearSosAlerts()
}
