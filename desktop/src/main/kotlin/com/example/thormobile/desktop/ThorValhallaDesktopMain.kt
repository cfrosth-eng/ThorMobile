package com.example.thormobile.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.example.thormobile.sharedui.HttpCachedExpensesDataSource
import com.example.thormobile.sharedui.HttpCachedJukeboxiDataSource
import com.example.thormobile.sharedui.HttpCachedObdDataSource
import com.example.thormobile.sharedui.HttpCachedValhallaDataSource
import com.example.thormobile.sharedui.JUKEBOXI_EQ_PRESETS
import com.example.thormobile.sharedui.JukeboxiPlaybackState
import com.example.thormobile.sharedui.JukeboxiPlayerController
import com.example.thormobile.sharedui.JukeboxiStation
import com.example.thormobile.sharedui.ThorNativeCommandSuiteScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

private fun resolveThorRoot(): File {
    val dq = 34.toChar()
    val envRoot = System.getenv("THOR_ROOT")?.trim()?.trim(dq)
    if (!envRoot.isNullOrBlank()) return File(envRoot)
    return File(System.getProperty("user.home"), "Thor")
}

private fun readSovereignKeyFromEnv(thorRoot: File): String {
    val envKey = System.getenv("THOR_SOVEREIGN_KEY")?.trim()
    if (!envKey.isNullOrBlank()) return envKey
    val dq = 34.toChar()
    val sq = 39.toChar()
    val envFile = File(thorRoot, ".env")
    if (envFile.exists()) {
        envFile.readLines(Charsets.UTF_8).forEach { ln ->
            val trimmed = ln.trim()
            if (trimmed.startsWith("THOR_SOVEREIGN_KEY=")) {
                return trimmed.substringAfter("=").trim().trim(dq, sq)
            }
        }
    }
    return ""
}

private class DesktopJukeboxiController : JukeboxiPlayerController {
    private var state = JukeboxiPlaybackState()
    private var queue: List<JukeboxiStation> = emptyList()
    private val listeners = CopyOnWriteArrayList<(JukeboxiPlaybackState) -> Unit>()

    private fun emit(next: JukeboxiPlaybackState) {
        state = next
        listeners.forEach { it(next) }
    }

    override fun getState(): JukeboxiPlaybackState = state
    override fun addListener(listener: (JukeboxiPlaybackState) -> Unit) {
        listeners.addIfAbsent(listener)
        listener(state)
    }
    override fun removeListener(listener: (JukeboxiPlaybackState) -> Unit) {
        listeners.remove(listener)
    }

    override fun playItem(item: JukeboxiStation, queue: List<JukeboxiStation>) {
        this.queue = queue
        emit(
            state.copy(
                currentId = item.id,
                title = item.name,
                subtitle = item.subtitle,
                sourceBadge = "DESKTOP",
                streamUrl = item.url,
                isPlaying = true,
                isPreview = item.isPreview,
                statusNote = "Opened stream in system player / browser.",
            )
        )
        browseUrl(item.url)
    }

    override fun togglePlayPause() = emit(state.copy(isPlaying = !state.isPlaying, statusNote = if (state.isPlaying) "Paused" else "Active"))

    override fun next() {
        if (queue.isEmpty()) return
        val idx = queue.indexOfFirst { it.id == state.currentId }.takeIf { it >= 0 } ?: 0
        playItem(queue[(idx + 1) % queue.size], queue)
    }

    override fun previous() {
        if (queue.isEmpty()) return
        val idx = queue.indexOfFirst { it.id == state.currentId }.takeIf { it >= 0 } ?: 0
        playItem(queue[(idx - 1 + queue.size) % queue.size], queue)
    }

    override fun stop() = emit(state.copy(currentId = "", title = "No Track Spinning", subtitle = "Stopped", sourceBadge = "STANDBY", streamUrl = "", isPlaying = false))
    override fun seekToFraction(fraction: Float) {}
    override fun setVolume(vol: Float) = emit(state.copy(volume = vol.coerceIn(0f, 1f)))
    override fun toggleShuffle() = emit(state.copy(shuffleOn = !state.shuffleOn))
    override fun cycleRepeat() {
        val nxt = when (state.repeatMode) {
            "all" -> "one"
            "one" -> "off"
            else -> "all"
        }
        emit(state.copy(repeatMode = nxt))
    }
    override fun toggleAiDj() = emit(state.copy(aiDjOn = !state.aiDjOn))
    override fun toggleAutoLevel() = emit(state.copy(autoLevelOn = !state.autoLevelOn))
    override fun setEqBand(bandIndex: Int, gainDb: Int) {
        val u = state.eqBandsDb.toMutableList()
        while (u.size < 5) u.add(0)
        u[bandIndex.coerceIn(0, 4)] = gainDb.coerceIn(-10, 10)
        emit(state.copy(eqBandsDb = u, activeEqPreset = "custom"))
    }
    override fun applyEqPreset(presetName: String) {
        val bands = JUKEBOXI_EQ_PRESETS[presetName.lowercase()] ?: listOf(0, 0, 0, 0, 0)
        emit(state.copy(eqBandsDb = bands, activeEqPreset = presetName.lowercase()))
    }

    override fun openExternalUrl(url: String, label: String) {
        emit(state.copy(title = label, subtitle = url, sourceBadge = "LIVE FEED", streamUrl = url, isPlaying = true, statusNote = "Opened live feed in default browser."))
        browseUrl(url)
    }

    private fun browseUrl(url: String) {
        try { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url)) } catch (_: Exception) {}
    }
}

fun main() = application {
    val thorRoot = resolveThorRoot()
    val token = readSovereignKeyFromEnv(thorRoot)
    val baseUrl = "https://api.thegodofthunder.com"

    val httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12)).build()
    val desktopWsRpc: suspend (String, Long) -> String = { payloadJson, timeoutMs ->
        withContext(Dispatchers.IO) {
            val wsUrl = "wss://api.thegodofthunder.com/ws-ledger?key=${URLEncoder.encode(token, "UTF-8")}"
            val deferred = CompletableDeferred<String>()
            val acc = StringBuilder()
            val ws = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(12))
                .buildAsync(URI(wsUrl), object : WebSocket.Listener {
                    override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                        acc.append(data)
                        if (last && !deferred.isCompleted) {
                            deferred.complete(acc.toString())
                            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done")
                        }
                        webSocket.request(1)
                        return null
                    }
                    override fun onError(webSocket: WebSocket, error: Throwable) {
                        if (!deferred.isCompleted) deferred.completeExceptionally(error)
                    }
                }).join()
            ws.sendText(payloadJson, true)
            try {
                withTimeout(timeoutMs) { deferred.await() }
            } finally {
                try { ws.abort() } catch (_: Exception) {}
            }
        }
    }

    val valhallaSource = HttpCachedValhallaDataSource(
        baseUrl = baseUrl,
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "valhalla_logbook_cache.json"),
        clipboardWriter = { _, text ->
            try { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } catch (_: Exception) {}
        },
    )
    val expensesSource = HttpCachedExpensesDataSource(
        baseUrl = baseUrl,
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "monthly_expenses_cache.json"),
    )
    val jukeboxiSource = HttpCachedJukeboxiDataSource(
        baseUrl = baseUrl,
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "jukeboxi_tuner_cache.json"),
        offlineDir = File(File(thorRoot, "data"), "jukeboxi_offline"),
        wsRpcSender = desktopWsRpc,
    )
    val desktopPlayer = DesktopJukeboxiController()
    val obdSource = HttpCachedObdDataSource(
        baseUrl = baseUrl,
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "obd_telemetry_cache.json"),
    )

    Window(
        onCloseRequest = ::exitApplication,
        title = "Project Thor - Native Command Suite (Jukeboxi, OBD2, Monthly Bills & Valhalla)",
        state = WindowState(width = 1180.dp, height = 860.dp),
    ) {
        ThorNativeCommandSuiteScreen(
            valhallaSource = valhallaSource,
            expensesSource = expensesSource,
            jukeboxiSource = jukeboxiSource,
            jukeboxiPlayer = desktopPlayer,
            obdSource = obdSource,
            onSaveObdExport = { fname, content ->
                try {
                    val outFile = File(File(thorRoot, "data"), fname)
                    outFile.parentFile?.mkdirs()
                    outFile.writeText(content, Charsets.UTF_8)
                    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(outFile.absolutePath), null)
                    "Saved ${outFile.absolutePath} (path copied to clipboard)."
                } catch (e: Exception) {
                    "Export error: ${e.message}"
                }
            },
            onPickAudioFiles = { cb ->
                val chooser = JFileChooser().apply {
                    isMultiSelectionEnabled = true
                    fileFilter = FileNameExtensionFilter("Audio Files", "mp3", "flac", "m4a", "wav", "ogg", "opus", "aac")
                }
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                    val picked = chooser.selectedFiles.mapNotNull { f ->
                        try { f.name to Base64.getEncoder().encodeToString(f.readBytes()) } catch (_: Exception) { null }
                    }
                    cb(picked)
                } else {
                    cb(emptyList())
                }
            },
            platformLabel = "Windows Desktop",
            initialTab = "jukeboxi",
        )
    }
}
