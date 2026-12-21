package com.example.thormobile

import android.content.Intent
import android.net.Uri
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
                onOpenWebFallback = {
                    val webUrl = "${cloudUrl.trimEnd('/')}/obd?key=$token&v=${System.currentTimeMillis()}"
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
                    } catch (_: Exception) {}
                },
            )
        }
    }
}
