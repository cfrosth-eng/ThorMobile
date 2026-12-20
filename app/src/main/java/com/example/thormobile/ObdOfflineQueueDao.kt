package com.example.thormobile

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface ObdOfflineQueueDao {
    @Insert
    fun insert(item: ObdOfflineQueueEntity): Long

    @Query("SELECT * FROM obd_offline_queue WHERE status = 'PENDING' ORDER BY createdAtMs ASC LIMIT 40")
    fun getPending(): List<ObdOfflineQueueEntity>

    @Query("DELETE FROM obd_offline_queue WHERE id IN (:ids)")
    fun deleteByIds(ids: List<Int>)

    @Query("SELECT COUNT(*) FROM obd_offline_queue WHERE status = 'PENDING'")
    fun pendingCount(): Int
}
