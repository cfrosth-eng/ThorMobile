package com.example.thortv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class ThorTvCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.example.thortv.SET_PROFILE" -> {
                val prof = intent.getStringExtra("profile") ?: ThorTvScreensaverView.PROFILE_STORM
                ThorTvScreensaverView.saveProfile(context, prof)
                Log.i("ThorTvCmd", "Saved screensaver profile: $prof")
            }
            "com.example.thortv.PLAY_AUDIO" -> {
                val url = intent.getStringExtra("url") ?: return
                val svc = Intent(context, ThorTvAudioService::class.java).apply { putExtra("url", url) }
                try { context.startService(svc) } catch (e: Exception) { Log.w("ThorTvCmd", "Audio start: ${e.message}") }
            }
        }
    }
}
