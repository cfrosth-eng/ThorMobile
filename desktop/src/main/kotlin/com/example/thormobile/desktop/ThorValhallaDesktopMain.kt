package com.example.thormobile.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.example.thormobile.sharedui.HttpCachedExpensesDataSource
import com.example.thormobile.sharedui.HttpCachedValhallaDataSource
import com.example.thormobile.sharedui.ThorNativeCommandSuiteScreen
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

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

    Window(
        onCloseRequest = ::exitApplication,
        title = "Project Thor - Native Command Suite (Monthly Bills & Valhalla)",
        state = WindowState(width = 1140.dp, height = 840.dp),
    ) {
        ThorNativeCommandSuiteScreen(
            valhallaSource = valhallaSource,
            expensesSource = expensesSource,
            platformLabel = "Windows Desktop",
            initialTab = "expenses",
        )
    }
}
