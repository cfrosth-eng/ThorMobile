package com.example.thormobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.example.thormobile.sharedui.HttpCachedObdDataSource
import com.example.thormobile.sharedui.ObdTelemetryScreen
import java.io.File

class ObdTelemetryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cloudUrl = intent.getStringExtra("cloud_url") ?: "https://api.thegodofthunder.com"
        val token = intent.getStringExtra("sovereign_token") ?: ""
        val cacheFile = File(filesDir, "obd_telemetry_cache.json")
        val dataSource = HttpCachedObdDataSource(
            baseUrl = cloudUrl,
            sovereignToken = token,
            cacheFile = cacheFile,
        )
        setContent {
            ObdTelemetryScreen(
                dataSource = dataSource,
                platformLabel = "Android",
                onBack = { finish() },
                onPingLocalWatchdog = {
                    try {
                        ObdLinkAutoWatchdog.attachContext(applicationContext)
                        ObdLinkAutoWatchdog.pingWatchdogNow(cloudUrl)
                    } catch (_: Exception) {}
                },
                onSaveExport = { filename, content ->
                    try {
                        val outFile = File(filesDir, filename)
                        outFile.writeText(content, Charsets.UTF_8)
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText(filename, content.take(65_000)))
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = if (filename.endsWith(".csv")) "text/csv" else "application/json"
                            putExtra(Intent.EXTRA_SUBJECT, filename)
                            putExtra(Intent.EXTRA_TEXT, content.take(65_000))
                        }
                        startActivity(Intent.createChooser(shareIntent, "Share $filename"))
                        "Saved $filename (${content.length} B) & copied to clipboard."
                    } catch (e: Exception) {
                        "Export saved locally (${e.message ?: "share skipped"})."
                    }
                },
            )
        }
    }
}
