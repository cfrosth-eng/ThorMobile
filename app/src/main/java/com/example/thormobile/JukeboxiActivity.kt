package com.example.thormobile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import com.example.thormobile.sharedui.HttpCachedJukeboxiDataSource
import com.example.thormobile.sharedui.JukeboxiPlaybackState
import com.example.thormobile.sharedui.JukeboxiPlayerController
import com.example.thormobile.sharedui.JukeboxiScreen
import com.example.thormobile.sharedui.JukeboxiStation
import java.io.File

class JukeboxiActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cloudUrl = intent.getStringExtra("cloud_url") ?: "https://api.thegodofthunder.com"
        val token = intent.getStringExtra("sovereign_token") ?: ""
        JukeboxiMediaService.cloudUrl = cloudUrl
        JukeboxiMediaService.sovereignToken = token

        val cacheFile = File(filesDir, "jukeboxi_tuner_cache.json")
        val dataSource = HttpCachedJukeboxiDataSource(
            baseUrl = cloudUrl,
            sovereignToken = token,
            cacheFile = cacheFile,
        )

        val playerController = object : JukeboxiPlayerController {
            override fun getState(): JukeboxiPlaybackState = JukeboxiMediaService.snapshotState()
            override fun addListener(listener: (JukeboxiPlaybackState) -> Unit) = JukeboxiMediaService.addStateListener(listener)
            override fun removeListener(listener: (JukeboxiPlaybackState) -> Unit) = JukeboxiMediaService.removeStateListener(listener)

            override fun playItem(item: JukeboxiStation, queue: List<JukeboxiStation>) {
                val playable = queue.filter { it.streamType == "direct_audio" || it.streamType == "vault_track" }
                JukeboxiMediaService.activeQueue = playable.ifEmpty { listOf(item) }
                JukeboxiMediaService.activeIndex = JukeboxiMediaService.activeQueue.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                val svc = Intent(this@JukeboxiActivity, JukeboxiMediaService::class.java).apply {
                    action = JukeboxiMediaService.ACTION_PLAY_ITEM
                    putExtra("item_id", item.id)
                    putExtra("item_title", item.name)
                    putExtra("item_subtitle", item.subtitle)
                    putExtra("item_badge", item.badge)
                    putExtra("item_url", item.url)
                }
                ContextCompat.startForegroundService(this@JukeboxiActivity, svc)
            }

            override fun togglePlayPause() {
                startService(Intent(this@JukeboxiActivity, JukeboxiMediaService::class.java).setAction(JukeboxiMediaService.ACTION_TOGGLE))
            }

            override fun next() {
                startService(Intent(this@JukeboxiActivity, JukeboxiMediaService::class.java).setAction(JukeboxiMediaService.ACTION_NEXT))
            }

            override fun previous() {
                startService(Intent(this@JukeboxiActivity, JukeboxiMediaService::class.java).setAction(JukeboxiMediaService.ACTION_PREV))
            }

            override fun stop() {
                startService(Intent(this@JukeboxiActivity, JukeboxiMediaService::class.java).setAction(JukeboxiMediaService.ACTION_STOP))
            }

            override fun openExternalUrl(url: String, label: String) {
                JukeboxiMediaService.publishState(
                    JukeboxiMediaService.snapshotState().copy(
                        title = label,
                        subtitle = "Opened Live Web Feed ($url)",
                        sourceBadge = "WEB FEED",
                        statusNote = "Broadcastify / LiveATC web tuner opened in browser.",
                    )
                )
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {}
            }
        }

        setContent {
            JukeboxiScreen(
                dataSource = dataSource,
                player = playerController,
                platformLabel = "Android",
                onBack = { finish() },
                onOpenWebFallback = {
                    val webUrl = "${cloudUrl.trimEnd('/')}/jukeboxi?key=$token&v=${System.currentTimeMillis()}"
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
                    } catch (_: Exception) {}
                },
            )
        }
    }
}
