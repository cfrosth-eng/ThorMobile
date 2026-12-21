package com.example.thormobile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.thormobile.sharedui.HttpCachedJukeboxiDataSource
import com.example.thormobile.sharedui.JukeboxiPlaybackState
import com.example.thormobile.sharedui.JukeboxiPlayerController
import com.example.thormobile.sharedui.JukeboxiScreen
import com.example.thormobile.sharedui.JukeboxiStation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class JukeboxiActivity : ComponentActivity() {

    private var pendingPickCallback: ((List<Pair<String, String>>) -> Unit)? = null

    private val pickAudioLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = pendingPickCallback
        pendingPickCallback = null
        if (cb == null) return@registerForActivityResult
        if (uris.isNullOrEmpty()) {
            cb(emptyList())
            return@registerForActivityResult
        }
        Thread {
            val out = mutableListOf<Pair<String, String>>()
            uris.forEach { uri ->
                try {
                    val name = resolveDisplayName(uri) ?: "track_${System.currentTimeMillis()}.mp3"
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        out.add(name to Base64.encodeToString(bytes, Base64.NO_WRAP))
                    }
                } catch (_: Exception) {}
            }
            runOnUiThread { cb(out) }
        }.start()
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cloudUrl = intent.getStringExtra("cloud_url") ?: "https://api.thegodofthunder.com"
        val token = intent.getStringExtra("sovereign_token") ?: ""
        val offlineDir = File(filesDir, "jukeboxi_offline").apply { mkdirs() }

        JukeboxiMediaService.cloudUrl = cloudUrl
        JukeboxiMediaService.sovereignToken = token
        JukeboxiMediaService.offlineDirPath = offlineDir.absolutePath

        val okClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(190, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        val wsRpc: suspend (String, Long) -> String = { payloadJson, timeoutMs ->
            withContext(Dispatchers.IO) {
                val wsBase = cloudUrl.trimEnd('/').replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
                val wsUrl = "$wsBase/ws-ledger?key=${URLEncoder.encode(token, "UTF-8")}"
                val deferred = CompletableDeferred<String>()
                val req = Request.Builder().url(wsUrl).build()
                val ws = okClient.newWebSocket(req, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(payloadJson)
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (!deferred.isCompleted) deferred.complete(text)
                        webSocket.close(1000, "done")
                    }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (!deferred.isCompleted) deferred.completeExceptionally(t)
                    }
                })
                try {
                    withTimeout(timeoutMs) { deferred.await() }
                } finally {
                    try { ws.cancel() } catch (_: Exception) {}
                }
            }
        }

        val cacheFile = File(filesDir, "jukeboxi_tuner_cache.json")
        val dataSource = HttpCachedJukeboxiDataSource(
            baseUrl = cloudUrl,
            sovereignToken = token,
            cacheFile = cacheFile,
            offlineDir = offlineDir,
            wsRpcSender = wsRpc,
        )

        val playerController = object : JukeboxiPlayerController {
            override fun getState(): JukeboxiPlaybackState = JukeboxiMediaService.snapshotState()
            override fun addListener(listener: (JukeboxiPlaybackState) -> Unit) = JukeboxiMediaService.addStateListener(listener)
            override fun removeListener(listener: (JukeboxiPlaybackState) -> Unit) = JukeboxiMediaService.removeStateListener(listener)

            override fun playItem(item: JukeboxiStation, queue: List<JukeboxiStation>) {
                val playable = queue.filter { it.streamType == "direct_audio" || it.streamType == "vault_track" || it.streamType == "preview_audio" }
                JukeboxiMediaService.activeQueue = playable.ifEmpty { listOf(item) }
                JukeboxiMediaService.activeIndex = JukeboxiMediaService.activeQueue.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                val svc = Intent(this@JukeboxiActivity, JukeboxiMediaService::class.java).apply {
                    action = JukeboxiMediaService.ACTION_PLAY_ITEM
                    putExtra("item_id", item.id)
                    putExtra("item_title", item.name)
                    putExtra("item_subtitle", item.subtitle)
                    putExtra("item_badge", item.badge)
                    putExtra("item_url", item.url)
                    putExtra("item_stream_type", item.streamType)
                    putExtra("item_is_preview", item.isPreview)
                }
                ContextCompat.startForegroundService(this@JukeboxiActivity, svc)
            }

            private fun sendAction(act: String, extras: Intent.() -> Unit = {}) {
                startService(Intent(this@JukeboxiActivity, JukeboxiMediaService::class.java).setAction(act).apply(extras))
            }

            override fun togglePlayPause() = sendAction(JukeboxiMediaService.ACTION_TOGGLE)
            override fun next() = sendAction(JukeboxiMediaService.ACTION_NEXT)
            override fun previous() = sendAction(JukeboxiMediaService.ACTION_PREV)
            override fun stop() = sendAction(JukeboxiMediaService.ACTION_STOP)
            override fun seekToFraction(fraction: Float) = sendAction(JukeboxiMediaService.ACTION_SEEK) { putExtra("fraction", fraction) }
            override fun setVolume(vol: Float) = sendAction(JukeboxiMediaService.ACTION_VOLUME) { putExtra("volume", vol) }
            override fun toggleShuffle() = sendAction(JukeboxiMediaService.ACTION_SHUFFLE)
            override fun cycleRepeat() = sendAction(JukeboxiMediaService.ACTION_REPEAT)
            override fun toggleAiDj() = sendAction(JukeboxiMediaService.ACTION_AI_DJ)
            override fun toggleAutoLevel() = sendAction(JukeboxiMediaService.ACTION_AUTO_LEVEL)
            override fun setEqBand(bandIndex: Int, gainDb: Int) = sendAction(JukeboxiMediaService.ACTION_EQ_BAND) {
                putExtra("band_index", bandIndex)
                putExtra("gain_db", gainDb)
            }
            override fun applyEqPreset(presetName: String) = sendAction(JukeboxiMediaService.ACTION_EQ_PRESET) {
                putExtra("preset_name", presetName)
            }

            override fun openExternalUrl(url: String, label: String) {
                JukeboxiMediaService.publishState(
                    JukeboxiMediaService.snapshotState().copy(
                        title = label,
                        subtitle = "Opened Live Feed ($url)",
                        sourceBadge = "LIVE FEED",
                        statusNote = "Broadcastify / LiveATC live stream opened.",
                    )
                )
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
            }
        }

        setContent {
            JukeboxiScreen(
                dataSource = dataSource,
                player = playerController,
                platformLabel = "Android",
                onBack = { finish() },
                onPickAudioFiles = { cb ->
                    pendingPickCallback = cb
                    pickAudioLauncher.launch(arrayOf("audio/*"))
                },
            )
        }
    }
}
