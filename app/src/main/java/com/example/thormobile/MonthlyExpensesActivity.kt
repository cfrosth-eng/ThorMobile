package com.example.thormobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.example.thormobile.sharedui.HttpCachedExpensesDataSource
import com.example.thormobile.sharedui.MonthlyExpensesScreen
import java.io.File

class MonthlyExpensesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cloudUrl = intent.getStringExtra("cloud_url") ?: "https://api.thegodofthunder.com"
        val token = intent.getStringExtra("sovereign_token") ?: ""
        val cacheFile = File(filesDir, "monthly_expenses_cache.json")
        val dataSource = HttpCachedExpensesDataSource(
            baseUrl = cloudUrl,
            sovereignToken = token,
            cacheFile = cacheFile,
        )
        setContent {
            MonthlyExpensesScreen(
                dataSource = dataSource,
                platformLabel = "Android",
                onBack = { finish() },
            )
        }
    }
}
