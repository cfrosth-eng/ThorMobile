package com.example.thormobile

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "obd_offline_queue")
data class ObdOfflineQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val createdAtMs: Long,
    val vin: String,
    val faultTrigger: String,
    val freezeFrame: String,
    val moduleReportJson: String,
    val saveToDb: Boolean = true,
    val status: String = "PENDING"
)
