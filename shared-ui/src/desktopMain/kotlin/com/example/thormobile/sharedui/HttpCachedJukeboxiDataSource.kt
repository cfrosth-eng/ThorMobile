package com.example.thormobile.sharedui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class HttpCachedJukeboxiDataSource(
    private val baseUrl: String,
    private val sovereignToken: String,
    private val cacheFile: File,
) : JukeboxiDataSource {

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
            val qEnc = if (radioQuery.isNotBlank()) "?q=${URLEncoder.encode(radioQuery.trim(), "UTF-8")}" else ""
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
            val root = JSONObject(body)
            parseCmd(root.optJSONObject("pending_cmd"))
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(pathAndQuery: String): Pair<Int, String> {
        val cleanBase = baseUrl.trimEnd('/')
        val conn = (URI("$cleanBase$pathAndQuery").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("X-Thor-Key", sovereignToken)
            setRequestProperty("User-Agent", "ThorJukeboxiCompose/1.0")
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

    private fun parseCombined(raw: String, fromCache: Boolean): JukeboxiSnapshot {
        val root = JSONObject(raw)
        val jk = root.optJSONObject("jukeboxi") ?: JSONObject()
        val mus = root.optJSONObject("music") ?: JSONObject()
        val cleanBase = baseUrl.trimEnd('/')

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
                    ).joinToString("  |  ")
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

        val vault = buildList {
            val arr = mus.optJSONArray("tracks")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tid = o.optString("id", "")
                    if (tid.isBlank()) continue
                    val artist = o.optString("artist", "Unknown Artist")
                    val album = o.optString("album", "")
                    val sub = listOfNotNull(artist.takeIf { it.isNotBlank() }, album.takeIf { it.isNotBlank() }).joinToString(" - ")
                    add(
                        JukeboxiStation(
                            id = tid,
                            name = o.optString("title", tid),
                            subtitle = sub.ifBlank { "Thor Music Vault" },
                            badge = "VAULT",
                            url = "$cleanBase/api/music/stream/${URLEncoder.encode(tid, "UTF-8")}",
                            streamType = "vault_track",
                        )
                    )
                }
            }
        }

        return JukeboxiSnapshot(
            scanners = scanners,
            atcFeeds = atc,
            radioStations = radios,
            vaultTracks = vault,
            pendingCmd = parseCmd(jk.optJSONObject("pending_cmd")),
            fromOfflineCache = fromCache,
            errorMessage = null,
        )
    }
}
