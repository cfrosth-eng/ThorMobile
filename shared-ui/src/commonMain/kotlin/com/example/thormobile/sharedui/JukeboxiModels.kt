package com.example.thormobile.sharedui

data class JukeboxiStation(
    val id: String,
    val name: String,
    val subtitle: String,
    val badge: String,
    val url: String,
    val streamType: String, // "direct_audio", "vault_track", "preview_audio", "broadcastify_web", "liveatc_web"
    val bitrate: Int = 0,
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String = "",
    val durationSec: Int = 0,
    val isPreview: Boolean = false,
)

data class JukeboxiPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String> = emptyList(),
)

data class JukeboxiWishlistItem(
    val id: String,
    val artist: String,
    val title: String,
    val album: String = "",
    val artworkUrl: String = "",
    val previewUrl: String = "",
)

data class JukeboxiDiscoverTrack(
    val artist: String,
    val title: String,
    val album: String = "",
    val sourceKind: String = "artist", // "artist" or "similar"
    val artworkUrl: String = "",
    val previewUrl: String = "",
)

data class JukeboxiDiscoverResult(
    val query: String = "",
    val artistName: String = "",
    val similarArtists: List<String> = emptyList(),
    val tracks: List<JukeboxiDiscoverTrack> = emptyList(),
    val previewCount: Int = 0,
    val errorMessage: String? = null,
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
    val playlists: List<JukeboxiPlaylist> = emptyList(),
    val likedIds: Set<String> = emptySet(),
    val wishlist: List<JukeboxiWishlistItem> = emptyList(),
    val offlineTrackIds: Set<String> = emptySet(),
    val totalMb: Double = 0.0,
    val artistCount: Int = 0,
    val pendingCmd: JukeboxiPendingCmd? = null,
    val fromOfflineCache: Boolean = false,
    val errorMessage: String? = null,
)

data class JukeboxiPlaybackState(
    val currentId: String = "",
    val title: String = "No Track Spinning",
    val subtitle: String = "Pick a glowing oval rail tab or tap any record, radio, or preview",
    val sourceBadge: String = "STANDBY",
    val streamUrl: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isPreview: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleOn: Boolean = false,
    val repeatMode: String = "all", // "off", "all", "one"
    val aiDjOn: Boolean = false,
    val autoLevelOn: Boolean = true,
    val volume: Float = 1.0f,
    val eqBandsDb: List<Int> = listOf(3, 1, 2, 3, 2), // Impala Cabin default
    val activeEqPreset: String = "impala",
    val statusNote: String = "",
)

val JUKEBOXI_EQ_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6k", "14k")
val JUKEBOXI_EQ_FREQS_HZ = listOf(60, 230, 910, 3600, 14000)

val JUKEBOXI_EQ_PRESETS: Map<String, List<Int>> = mapOf(
    "impala" to listOf(3, 1, 2, 3, 2),
    "rock" to listOf(4, 2, -1, 3, 4),
    "bass" to listOf(7, 4, 0, 1, 2),
    "flat" to listOf(0, 0, 0, 0, 0),
)

interface JukeboxiDataSource {
    suspend fun loadCached(): JukeboxiSnapshot?
    suspend fun fetchLive(radioQuery: String = ""): JukeboxiSnapshot
    suspend fun pollPendingCommand(): JukeboxiPendingCmd?
    suspend fun rescanVault(): Result<String>
    suspend fun enrichArtwork(): Result<String>
    suspend fun buildSmartVaultRadio(seed: String = ""): Result<List<JukeboxiStation>>
    suspend fun toggleLike(trackId: String): Result<Set<String>>
    suspend fun createPlaylist(name: String): Result<List<JukeboxiPlaylist>>
    suspend fun addTrackToPlaylist(playlistId: String, trackId: String): Result<List<JukeboxiPlaylist>>
    suspend fun deleteTrack(trackId: String): Result<String>
    suspend fun discover(query: String): JukeboxiDiscoverResult
    suspend fun addWishlist(item: JukeboxiDiscoverTrack): Result<List<JukeboxiWishlistItem>>
    suspend fun removeWishlist(wishlistId: String): Result<List<JukeboxiWishlistItem>>
    suspend fun toggleOfflineCache(track: JukeboxiStation): Result<Set<String>>
    suspend fun cacheAllOffline(tracks: List<JukeboxiStation>): Result<Set<String>>
    suspend fun scanXpsDrives(): Result<String>
    suspend fun importFromXpsDrive(filter: String): Result<String>
    suspend fun uploadAudioBase64(filename: String, audioBase64: String): Result<String>
    fun buildPreviewProxyUrl(rawPreviewUrl: String): String
    fun getOfflineFilePath(trackId: String): String?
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
    fun seekToFraction(fraction: Float)
    fun setVolume(vol: Float)
    fun toggleShuffle()
    fun cycleRepeat()
    fun toggleAiDj()
    fun toggleAutoLevel()
    fun setEqBand(bandIndex: Int, gainDb: Int)
    fun applyEqPreset(presetName: String)
    fun openExternalUrl(url: String, label: String)
}

fun formatTimeMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "$m:${if (s < 10L) "0$s" else "$s"}"
}
