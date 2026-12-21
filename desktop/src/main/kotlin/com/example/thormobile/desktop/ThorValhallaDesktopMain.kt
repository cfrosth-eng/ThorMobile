package com.example.thormobile.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.example.thormobile.sharedui.HttpCachedValhallaDataSource
import com.example.thormobile.sharedui.ValhallaLogbookScreen
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

private fun resolveThorRoot(): File {
    val envRoot = System.getenv("THOR_ROOT")?.trim()?.trim('"')
    if (!envRoot.isNullOrBlank()) return File(envRoot)
    return File(System.getProperty("user.home"), "Thor")
}

private fun readSovereignKeyFromEnv(thorRoot: File): String {
    val envKey = System.getenv("THOR_SOVEREIGN_KEY")?.trim()
    if (!envKey.isNullOrBlank()) return envKey
    val envFile = File(thorRoot, ".env")
    if (envFile.exists()) {
        envFile.readLines(Charsets.UTF_8).forEach { ln ->
            val trimmed = ln.trim()
            if (trimmed.startsWith("THOR_SOVEREIGN_KEY=")) {
                return trimmed.substringAfter("=").trim().trim('"', '\'')
            }
        }
    }
    return ""
}

fun main() = application {
    val thorRoot = resolveThorRoot()
    val token = readSovereignKeyFromEnv(thorRoot)
    val cacheFile = File(File(thorRoot, "data"), "valhalla_logbook_cache.json")
    val dataSource = HttpCachedValhallaDataSource(
        baseUrl = "https://api.thegodofthunder.com",
        sovereignToken = token,
        cacheFile = cacheFile,
        clipboardWriter = { _, text ->
            try {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            } catch (_: Exception) {}
        },
    )
    Window(
        onCloseRequest = ::exitApplication,
        title = "Project Thor — Valhalla Codebase Logbook (Native)",
        state = WindowState(width = 1120.dp, height = 820.dp),
    ) {
        ValhallaLogbookScreen(
            dataSource = dataSource,
            platformLabel = "Windows Desktop",
            onBack = null,
        )
    }
}
