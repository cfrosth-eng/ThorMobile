package com.example.thormobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.example.thormobile.sharedui.HttpCachedValhallaDataSource
import com.example.thormobile.sharedui.ValhallaLogbookScreen
import java.io.File

class ValhallaLogbookActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cloudUrl = intent.getStringExtra("cloud_url") ?: "https://api.thegodofthunder.com"
        val token = intent.getStringExtra("sovereign_token")
            ?: "9d943a8005992357c7d6ca29278e803b80521c4d0d703e1ad74fb141ac050d19"
        val cacheFile = File(filesDir, "valhalla_logbook_cache.json")
        val dataSource = HttpCachedValhallaDataSource(
            baseUrl = cloudUrl,
            sovereignToken = token,
            cacheFile = cacheFile,
            clipboardWriter = { label, text ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(label, text))
            },
        )
        setContent {
            ValhallaLogbookScreen(
                dataSource = dataSource,
                platformLabel = "Android",
                onBack = { finish() },
            )
        }
    }
}
