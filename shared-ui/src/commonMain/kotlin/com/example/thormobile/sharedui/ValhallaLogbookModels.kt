package com.example.thormobile.sharedui

data class ValhallaEntry(
    val woId: String,
    val timestamp: String,
    val title: String,
    val commit: String,
    val source: String,
    val filesTouched: String,
    val summary: String,
    val verification: String,
    val restoreCmd: String,
)

data class NidavellirWorkOrder(
    val woId: String,
    val category: String,
    val title: String,
    val reopened: Boolean,
    val scope: String,
    val targetFiles: String,
    val notes: List<String>,
)

data class ValhallaLogbookSnapshot(
    val updatedAtEt: String = "",
    val gitHead: String = "",
    val completedCount: Int = 0,
    val openCount: Int = 0,
    val completed: List<ValhallaEntry> = emptyList(),
    val openQueue: List<NidavellirWorkOrder> = emptyList(),
    val fromOfflineCache: Boolean = false,
    val errorMessage: String? = null,
)

interface ValhallaDataSource {
    suspend fun loadCached(): ValhallaLogbookSnapshot?
    suspend fun fetchLive(): ValhallaLogbookSnapshot
    fun copyToClipboard(label: String, text: String)
}
