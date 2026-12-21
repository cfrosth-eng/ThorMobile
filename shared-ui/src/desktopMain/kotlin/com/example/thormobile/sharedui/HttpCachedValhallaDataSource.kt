package com.example.thormobile.sharedui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class HttpCachedValhallaDataSource(
    private val baseUrl: String,
    private val sovereignToken: String,
    private val cacheFile: File,
    private val clipboardWriter: (String, String) -> Unit,
) : ValhallaDataSource {

    override suspend fun loadCached(): ValhallaLogbookSnapshot? = withContext(Dispatchers.IO) {
        try {
            if (!cacheFile.exists()) return@withContext null
            parseSnapshot(cacheFile.readText(Charsets.UTF_8), fromCache = true)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun fetchLive(): ValhallaLogbookSnapshot = withContext(Dispatchers.IO) {
        try {
            val cleanBase = baseUrl.trimEnd('/')
            val conn = (URL("$cleanBase/api/valhalla-logbook?limit=300").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("X-Thor-Key", sovereignToken)
                setRequestProperty("User-Agent", "ThorValhallaCompose/1.0")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            conn.disconnect()
            if (code !in 200..299) {
                return@withContext ValhallaLogbookSnapshot(errorMessage = "HTTP $code from Sovereign VPS")
            }
            try {
                cacheFile.parentFile?.mkdirs()
                cacheFile.writeText(body, Charsets.UTF_8)
            } catch (_: Exception) {}
            parseSnapshot(body, fromCache = false)
        } catch (e: Exception) {
            val cached = try {
                if (cacheFile.exists()) parseSnapshot(cacheFile.readText(Charsets.UTF_8), fromCache = true) else null
            } catch (_: Exception) { null }
            cached?.copy(errorMessage = e.message ?: "Offline")
                ?: ValhallaLogbookSnapshot(errorMessage = e.message ?: "Network unreachable", fromOfflineCache = true)
        }
    }

    override fun copyToClipboard(label: String, text: String) {
        clipboardWriter(label, text)
    }

    private fun parseSnapshot(raw: String, fromCache: Boolean): ValhallaLogbookSnapshot {
        val root = JSONObject(raw)
        val completedArr = root.optJSONArray("completed")
        val completedList = buildList {
            if (completedArr != null) {
                for (i in 0 until completedArr.length()) {
                    val o = completedArr.optJSONObject(i) ?: continue
                    add(
                        ValhallaEntry(
                            woId = o.optString("wo_id", "MILESTONE"),
                            timestamp = o.optString("timestamp", ""),
                            title = o.optString("title", ""),
                            commit = o.optString("commit", ""),
                            source = o.optString("source", ""),
                            filesTouched = o.optString("files_touched", ""),
                            summary = o.optString("summary", ""),
                            verification = o.optString("verification", ""),
                            restoreCmd = o.optString("restore_cmd", ""),
                        )
                    )
                }
            }
        }
        val openArr = root.optJSONArray("open_queue")
        val openList = buildList {
            if (openArr != null) {
                for (i in 0 until openArr.length()) {
                    val o = openArr.optJSONObject(i) ?: continue
                    val nArr = o.optJSONArray("notes")
                    val notes = buildList {
                        if (nArr != null) {
                            for (j in 0 until nArr.length()) {
                                add(nArr.optString(j, ""))
                            }
                        }
                    }
                    add(
                        NidavellirWorkOrder(
                            woId = o.optString("wo_id", ""),
                            category = o.optString("category", ""),
                            title = o.optString("title", ""),
                            reopened = o.optBoolean("reopened", false),
                            scope = o.optString("scope", ""),
                            targetFiles = o.optString("target_files", ""),
                            notes = notes,
                        )
                    )
                }
            }
        }
        return ValhallaLogbookSnapshot(
            updatedAtEt = root.optString("updated_at_et", ""),
            gitHead = root.optString("git_head", ""),
            completedCount = root.optInt("completed_count", completedList.size),
            openCount = root.optInt("open_count", openList.size),
            completed = completedList,
            openQueue = openList,
            fromOfflineCache = fromCache,
        )
    }
}
