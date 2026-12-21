package com.example.thormobile.sharedui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class HttpCachedJukeboxiDataSource(
    private val baseUrl: String,
    private val sovereignToken: String,
    private val cacheFile: File,
    private val offlineDir: File,
    private val wsRpcSender: (suspend (payloadJson: String, timeoutMs: Long) -> String)? = null,
) : JukeboxiDataSource {

    private fun safeOfflineFile(trackId: String): File {
        val clean = trackId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(offlineDir, "$clean.bin")
    }

    private fun listOfflineIds(): Set<String> {
        if (!offlineDir.isDirectory) return emptySet()
        return offlineDir.listFiles()
            ?.filter { it.isFile && it.length() > 1024L && it.name.endsWith(".bin") }
            ?.map { it.name.removeSuffix(".bin") }
            ?.toSet()
            ?: emptySet()
    }

    override fun getOfflineFilePath(trackId: String): String? {
        val f = safeOfflineFile(trackId)
        return if (f.isFile && f.length() > 1024L) f.absolutePath else null
    }

    override fun buildPreviewProxyUrl(rawPreviewUrl: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        return "$cleanBase/api/music/preview-proxy?u=${enc(rawPreviewUrl)}"
    }

    override suspend fun loadCached(): JukeboxiSnapshot? = withContext(Dispatchers.IO) {
        try {
            if (!cacheFile.exists()) return@withContext null
            parseCombined(cacheFile.readText(Charsets.UTF_8), fromCache = true)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun fetchLive(radioQuery: String): JukeboxiSnapshot = withContext(Dispatchers.IO) {
        try {
            val qEnc = if (radioQuery.isNotBlank()) "?q=${enc(radioQuery.trim())}" else ""
            val (codeJk, bodyJk) = httpGet("/api/jukeboxi$qEnc")
            if (codeJk !in 200..299) {
                return@withContext JukeboxiSnapshot(errorMessage = "HTTP $codeJk from /api/jukeboxi")
            }
            val (codeMus, bodyMus) = try {
                httpGet("/api/music?action=library")
            } catch (_: Exception) {
                0 to "{}"
            }
            val combined = JSONObject().apply {
                put("jukeboxi", JSONObject(bodyJk))
                put("music", if (codeMus in 200..299 && bodyMus.isNotBlank()) JSONObject(bodyMus) else JSONObject())
            }.toString()
            if (radioQuery.isBlank()) {
                try {
                    cacheFile.parentFile?.mkdirs()
                    cacheFile.writeText(combined, Charsets.UTF_8)
                } catch (_: Exception) {}
            }
            parseCombined(combined, fromCache = false)
        } catch (e: Exception) {
            val cached = try {
                if (cacheFile.exists()) parseCombined(cacheFile.readText(Charsets.UTF_8), fromCache = true) else null
            } catch (_: Exception) { null }
            cached?.copy(errorMessage = e.message ?: "Offline")
                ?: JukeboxiSnapshot(errorMessage = e.message ?: "Network unreachable", fromOfflineCache = true)
        }
    }

    override suspend fun pollPendingCommand(): JukeboxiPendingCmd? = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/jukeboxi?action=poll_cmd")
            if (code !in 200..299 || body.isBlank()) return@withContext null
            parseCmd(JSONObject(body).optJSONObject("pending_cmd"))
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun rescanVault(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=rescan", readTimeoutMs = 30_000)
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val j = JSONObject(body)
            Result.success("Vault rescanned: ${j.optInt("track_count", 0)} track(s) indexed.")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun enrichArtwork(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=enrich_art", readTimeoutMs = 45_000)
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val j = JSONObject(body)
            Result.success("Cover art enriched: ${j.optInt("updated", 0)} track(s) updated.")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun buildSmartVaultRadio(seed: String): Result<List<JukeboxiStation>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=radio&seed=${enc(seed)}")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val j = JSONObject(body)
            val arr = j.optJSONArray("tracks") ?: j.optJSONArray("queue") ?: JSONArray()
            Result.success(parseVaultTrackArray(arr))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun toggleLike(trackId: String): Result<Set<String>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=like&track_id=${enc(trackId)}")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val j = JSONObject(body)
            val arr = j.optJSONArray("likes")
            val out = buildSet {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotBlank()) add(s)
                    }
                }
            }
            Result.success(out)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun createPlaylist(name: String): Result<List<JukeboxiPlaylist>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=playlist_create&name=${enc(name.trim())}")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            Result.success(parsePlaylists(JSONObject(body).optJSONArray("playlists")))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun addTrackToPlaylist(playlistId: String, trackId: String): Result<List<JukeboxiPlaylist>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=playlist_add&playlist_id=${enc(playlistId)}&track_id=${enc(trackId)}")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            Result.success(parsePlaylists(JSONObject(body).optJSONArray("playlists")))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deleteTrack(trackId: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val (code, _) = httpGet("/api/music?action=delete&track_id=${enc(trackId)}")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            try { safeOfflineFile(trackId).delete() } catch (_: Exception) {}
            Result.success("Track removed from Vault.")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun discover(query: String): JukeboxiDiscoverResult = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=discover&q=${enc(query.trim())}", readTimeoutMs = 30_000)
            if (code !in 200..299) {
                return@withContext JukeboxiDiscoverResult(query = query, errorMessage = "Discovery HTTP $code")
            }
            val j = JSONObject(body)
            val simArr = j.optJSONArray("similar_artists")
            val sims = buildList {
                if (simArr != null) {
                    for (i in 0 until simArr.length()) {
                        val s = simArr.optString(i, "").trim()
                        if (s.isNotBlank()) add(s)
                    }
                }
            }
            val trkArr = j.optJSONArray("tracks")
            val tracks = buildList {
                if (trkArr != null) {
                    for (i in 0 until trkArr.length()) {
                        val o = trkArr.optJSONObject(i) ?: continue
                        val srcKind = o.optString("source_kind", o.optString("bucket", if (o.optBoolean("is_similar", false)) "similar" else "artist"))
                        add(
                            JukeboxiDiscoverTrack(
                                artist = o.optString("artist", ""),
                                title = o.optString("title", ""),
                                album = o.optString("album", ""),
                                sourceKind = srcKind,
                                artworkUrl = o.optString("artwork_url", ""),
                                previewUrl = o.optString("preview_url", ""),
                            )
                        )
                    }
                }
            }
            JukeboxiDiscoverResult(
                query = query,
                artistName = j.optJSONObject("artist")?.optString("name", query) ?: query,
                similarArtists = sims,
                tracks = tracks,
                previewCount = j.optInt("preview_count", tracks.count { it.previewUrl.isNotBlank() }),
            )
        } catch (e: Exception) {
            JukeboxiDiscoverResult(query = query, errorMessage = e.message ?: "Discovery failed")
        }
    }

    override suspend fun addWishlist(item: JukeboxiDiscoverTrack): Result<List<JukeboxiWishlistItem>> = withContext(Dispatchers.IO) {
        try {
            val q = "action=wishlist_add&artist=${enc(item.artist)}&title=${enc(item.title)}" +
                "&album=${enc(item.album)}&artwork_url=${enc(item.artworkUrl)}&preview_url=${enc(item.previewUrl)}"
            val (code, body) = httpGet("/api/music?$q")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            Result.success(parseWishlist(JSONObject(body).optJSONArray("wishlist")))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun removeWishlist(wishlistId: String): Result<List<JukeboxiWishlistItem>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/music?action=wishlist_remove&id=${enc(wishlistId)}")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            Result.success(parseWishlist(JSONObject(body).optJSONArray("wishlist")))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun toggleOfflineCache(track: JukeboxiStation): Result<Set<String>> = withContext(Dispatchers.IO) {
        try {
            offlineDir.mkdirs()
            val target = safeOfflineFile(track.id)
            if (target.isFile && target.length() > 1024L) {
                target.delete()
                return@withContext Result.success(listOfflineIds())
            }
            downloadStreamToFile(track.url, target)
            Result.success(listOfflineIds())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun cacheAllOffline(tracks: List<JukeboxiStation>): Result<Set<String>> = withContext(Dispatchers.IO) {
        try {
            offlineDir.mkdirs()
            tracks.take(25).forEach { t ->
                val target = safeOfflineFile(t.id)
                if (!target.isFile || target.length() <= 1024L) {
                    try { downloadStreamToFile(t.url, target) } catch (_: Exception) {}
                }
            }
            Result.success(listOfflineIds())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun scanXpsDrives(): Result<String> = withContext(Dispatchers.IO) {
        val rpc = wsRpcSender ?: return@withContext Result.failure(IllegalStateException("WebSocket relay unavailable on this platform."))
        try {
            val payload = JSONObject().put("action", "thor_music").put("sub_action", "xps_drives").toString()
            val raw = rpc(payload, 40_000L)
            val j = JSONObject(raw)
            val msg = j.optString("reply", j.optString("message", raw))
            Result.success(msg)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun importFromXpsDrive(filter: String): Result<String> = withContext(Dispatchers.IO) {
        val rpc = wsRpcSender ?: return@withContext Result.failure(IllegalStateException("WebSocket relay unavailable on this platform."))
        try {
            val payload = JSONObject()
                .put("action", "thor_music")
                .put("sub_action", "xps_import")
                .put("filter", filter.trim())
                .toString()
            val raw = rpc(payload, 185_000L)
            val j = JSONObject(raw)
            val msg = j.optString("reply", j.optString("message", "External drive transfer complete."))
            Result.success(msg)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun uploadAudioBase64(filename: String, audioBase64: String): Result<String> = withContext(Dispatchers.IO) {
        val rpc = wsRpcSender ?: return@withContext Result.failure(IllegalStateException("WebSocket upload unavailable on this platform."))
        try {
            val payload = JSONObject()
                .put("action", "thor_music")
                .put("sub_action", "upload_track")
                .put("filename", filename)
                .put("audio_b64", audioBase64)
                .put("source", "native_upload")
                .toString()
            val raw = rpc(payload, 90_000L)
            val j = JSONObject(raw)
            val ok = !j.optString("status", "ok").equals("error", ignoreCase = true)
            val msg = j.optString("message", if (ok) "Uploaded $filename to Vault." else "Upload failed.")
            if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun downloadStreamToFile(url: String, dst: File) {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 30_000
            setRequestProperty("X-Thor-Key", sovereignToken)
            setRequestProperty("User-Agent", "ThorJukeboxiOffline/2.0")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IllegalStateException("Offline cache HTTP $code")
        }
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        conn.inputStream.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
        conn.disconnect()
        if (dst.exists()) dst.delete()
        tmp.renameTo(dst)
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun httpGet(pathAndQuery: String, readTimeoutMs: Int = 15_000): Pair<Int, String> {
        val cleanBase = baseUrl.trimEnd('/')
        val conn = (URI("$cleanBase$pathAndQuery").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = readTimeoutMs
            setRequestProperty("X-Thor-Key", sovereignToken)
            setRequestProperty("User-Agent", "ThorJukeboxiCompose/2.0")
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        return code to body
    }

    private fun parseCmd(o: JSONObject?): JukeboxiPendingCmd? {
        if (o == null) return null
        val cid = o.optString("cmd_id", "")
        if (cid.isBlank()) return null
        return JukeboxiPendingCmd(
            cmdId = cid,
            command = o.optString("command", ""),
            target = o.optString("target", ""),
            url = o.optString("url", ""),
        )
    }

    private fun parseVaultTrackArray(arr: JSONArray?): List<JukeboxiStation> {
        val cleanBase = baseUrl.trimEnd('/')
        return buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tid = o.optString("id", "")
                    if (tid.isBlank()) continue
                    val artist = o.optString("artist", "Unknown Artist")
                    val album = o.optString("album", "")
                    val sub = listOfNotNull(artist.takeIf { it.isNotBlank() }, album.takeIf { it.isNotBlank() }).joinToString(" • ")
                    add(
                        JukeboxiStation(
                            id = tid,
                            name = o.optString("title", tid),
                            subtitle = sub.ifBlank { "Thor Music Vault" },
                            badge = "VAULT",
                            url = "$cleanBase/api/music/stream/${enc(tid)}",
                            streamType = "vault_track",
                            artist = artist,
                            album = album,
                            artworkUrl = o.optString("artwork_url", ""),
                            durationSec = o.optInt("duration_sec", 0),
                        )
                    )
                }
            }
        }
    }

    private fun parsePlaylists(arr: JSONArray?): List<JukeboxiPlaylist> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tArr = o.optJSONArray("track_ids")
            val tids = buildList {
                if (tArr != null) {
                    for (j in 0 until tArr.length()) {
                        val s = tArr.optString(j, "").trim()
                        if (s.isNotBlank()) add(s)
                    }
                }
            }
            add(
                JukeboxiPlaylist(
                    id = o.optString("id", "pl_$i"),
                    name = o.optString("name", "Playlist"),
                    trackIds = tids,
                )
            )
        }
    }

    private fun parseWishlist(arr: JSONArray?): List<JukeboxiWishlistItem> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(
                JukeboxiWishlistItem(
                    id = o.optString("id", "w_$i"),
                    artist = o.optString("artist", ""),
                    title = o.optString("title", ""),
                    album = o.optString("album", ""),
                    artworkUrl = o.optString("artwork_url", ""),
                    previewUrl = o.optString("preview_url", ""),
                )
            )
        }
    }

    private fun parseCombined(raw: String, fromCache: Boolean): JukeboxiSnapshot {
        val root = JSONObject(raw)
        val jk = root.optJSONObject("jukeboxi") ?: JSONObject()
        val mus = root.optJSONObject("music") ?: JSONObject()

        val scanners = buildList {
            val arr = jk.optJSONArray("scanners")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        JukeboxiStation(
                            id = o.optString("id", "sc_$i"),
                            name = o.optString("name", "Scanner"),
                            subtitle = o.optString("region", "East TN"),
                            badge = o.optString("code", "SCAN"),
                            url = o.optString("url", ""),
                            streamType = o.optString("stream_type", "broadcastify_web"),
                        )
                    )
                }
            }
        }

        val atc = buildList {
            val arr = jk.optJSONArray("atc_feeds")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        JukeboxiStation(
                            id = o.optString("id", "atc_$i"),
                            name = o.optString("name", "LiveATC"),
                            subtitle = o.optString("region", "FAA"),
                            badge = o.optString("code", "ATC"),
                            url = o.optString("url", ""),
                            streamType = o.optString("stream_type", "liveatc_web"),
                        )
                    )
                }
            }
        }

        val radios = buildList {
            val arr = jk.optJSONArray("radio_stations")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cc = o.optString("country", "")
                    val tags = o.optString("tags", "")
                    val br = o.optInt("bitrate", 0)
                    val sub = listOfNotNull(
                        cc.takeIf { it.isNotBlank() },
                        if (br > 0) "${br}kbps" else null,
                        tags.takeIf { it.isNotBlank() },
                    ).joinToString(" • ")
                    add(
                        JukeboxiStation(
                            id = o.optString("id", "rad_$i"),
                            name = o.optString("name", "Radio"),
                            subtitle = sub.ifBlank { "Global HTTPS Stream" },
                            badge = cc.ifBlank { "FM" },
                            url = o.optString("url", ""),
                            streamType = "direct_audio",
                            bitrate = br,
                        )
                    )
                }
            }
        }

        val likedSet = buildSet {
            val arr = mus.optJSONArray("likes")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotBlank()) add(s)
                }
            }
        }

        return JukeboxiSnapshot(
            scanners = scanners,
            atcFeeds = atc,
            radioStations = radios,
            vaultTracks = parseVaultTrackArray(mus.optJSONArray("tracks")),
            playlists = parsePlaylists(mus.optJSONArray("playlists")),
            likedIds = likedSet,
            wishlist = parseWishlist(mus.optJSONArray("wishlist")),
            offlineTrackIds = listOfflineIds(),
            totalMb = mus.optDouble("total_mb", 0.0),
            artistCount = mus.optInt("artist_count", 0),
            pendingCmd = parseCmd(jk.optJSONObject("pending_cmd")),
            fromOfflineCache = fromCache,
            errorMessage = null,
        )
    }
}
