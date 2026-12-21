package com.example.thormobile.sharedui

data class JukeboxiStation(
    val id: String,
    val name: String,
    val subtitle: String,
    val badge: String,
    val url: String,
    val streamType: String, // "direct_audio", "vault_track", "broadcastify_web", "liveatc_web"
    val bitrate: Int = 0,
)

data class JukeboxiPendingCmd(
    val cmdId: String = "",
    val command: String = "",
    val target: String = "",
    val url: String = "",
)

data class JukeboxiSnapshot(
    val scanners: List<JukeboxiStation> = emptyList(),
    val atcFeeds: List<JukeboxiStation> = emptyList(),
    val radioStations: List<JukeboxiStation> = emptyList(),
    val vaultTracks: List<JukeboxiStation> = emptyList(),
    val pendingCmd: JukeboxiPendingCmd? = null,
    val fromOfflineCache: Boolean = false,
    val errorMessage: String? = null,
)

data class JukeboxiPlaybackState(
    val currentId: String = "",
    val title: String = "Ready to Tune",
    val subtitle: String = "Select HTTPS Radio, Broadcastify, LiveATC, or Vault",
    val sourceBadge: String = "IDLE",
    val streamUrl: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val statusNote: String = "",
)

interface JukeboxiDataSource {
    suspend fun loadCached(): JukeboxiSnapshot?
    suspend fun fetchLive(radioQuery: String = ""): JukeboxiSnapshot
    suspend fun pollPendingCommand(): JukeboxiPendingCmd?
}

interface JukeboxiPlayerController {
    fun getState(): JukeboxiPlaybackState
    fun addListener(listener: (JukeboxiPlaybackState) -> Unit)
    fun removeListener(listener: (JukeboxiPlaybackState) -> Unit)
    fun playItem(item: JukeboxiStation, queue: List<JukeboxiStation>)
    fun togglePlayPause()
    fun next()
    fun previous()
    fun stop()
    fun openExternalUrl(url: String, label: String)
}
