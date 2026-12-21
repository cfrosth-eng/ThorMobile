package com.example.thormobile.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.example.thormobile.sharedui.HttpCachedExpensesDataSource
import com.example.thormobile.sharedui.HttpCachedJukeboxiDataSource
import com.example.thormobile.sharedui.HttpCachedObdDataSource
import com.example.thormobile.sharedui.HttpCachedValhallaDataSource
import com.example.thormobile.sharedui.JukeboxiPlaybackState
import com.example.thormobile.sharedui.JukeboxiPlayerController
import com.example.thormobile.sharedui.JukeboxiStation
import com.example.thormobile.sharedui.ThorNativeCommandSuiteScreen
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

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
            JukeboxiPlaybackState(
                currentId = item.id,
                title = item.name,
                subtitle = item.subtitle,
                sourceBadge = "DESKTOP",
                streamUrl = item.url,
                isPlaying = true,
                statusNote = "Opened stream in system player / browser.",
            )
        )
        browseUrl(item.url)
    }

    override fun togglePlayPause() {
        emit(state.copy(isPlaying = !state.isPlaying, statusNote = if (state.isPlaying) "Paused" else "Active"))
    }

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

    override fun stop() {
        emit(JukeboxiPlaybackState(title = "Ready to Tune", subtitle = "Stopped", sourceBadge = "IDLE"))
    }

    override fun openExternalUrl(url: String, label: String) {
        emit(
            JukeboxiPlaybackState(
                title = label,
                subtitle = url,
                sourceBadge = "WEB FEED",
                streamUrl = url,
                isPlaying = true,
                statusNote = "Opened live feed in default browser.",
            )
        )
        browseUrl(url)
    }

    private fun browseUrl(url: String) {
        try {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
        } catch (_: Exception) {}
    }
}

fun main() = application {
    val thorRoot = resolveThorRoot()
    val token = readSovereignKeyFromEnv(thorRoot)
    val valhallaSource = HttpCachedValhallaDataSource(
        baseUrl = "https://api.thegodofthunder.com",
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "valhalla_logbook_cache.json"),
        clipboardWriter = { _, text ->
            try {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            } catch (_: Exception) {}
        },
    )
    val expensesSource = HttpCachedExpensesDataSource(
        baseUrl = "https://api.thegodofthunder.com",
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "monthly_expenses_cache.json"),
    )
    val jukeboxiSource = HttpCachedJukeboxiDataSource(
        baseUrl = "https://api.thegodofthunder.com",
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "jukeboxi_tuner_cache.json"),
    )
    val desktopPlayer = DesktopJukeboxiController()
    val obdSource = HttpCachedObdDataSource(
        baseUrl = "https://api.thegodofthunder.com",
        sovereignToken = token,
        cacheFile = File(File(thorRoot, "data"), "obd_telemetry_cache.json"),
    )

    Window(
        onCloseRequest = ::exitApplication,
        title = "Project Thor - Native Command Suite (OBD2, Jukeboxi, Monthly Bills & Valhalla)",
        state = WindowState(width = 1160.dp, height = 840.dp),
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
                    "Saved \${outFile.absolutePath} (path copied to clipboard)."
                } catch (e: Exception) {
                    "Export error: \${e.message}"
                }
            },
            platformLabel = "Windows Desktop",
            initialTab = "jukeboxi",
        )
    }
}
