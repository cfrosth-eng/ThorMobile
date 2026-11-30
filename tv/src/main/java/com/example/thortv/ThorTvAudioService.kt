package com.example.thortv

import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.IBinder
import android.util.Log

/**
 * WO-181 Future-Ready Hook: Plays a LAN/HTTPS audio clip directly through the TCL TV speakers
 * (bypassing TCL's output-only Bluetooth) and stops itself cleanly when playback finishes (0 idle RAM).
 */
class ThorTvAudioService : Service() {
    private var player: MediaPlayer? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra("url")?.trim().orEmpty()
        if (url.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        releasePlayer()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(url)
                setOnPreparedListener { it.start() }
                setOnCompletionListener {
                    releasePlayer()
                    stopSelf()
                }
                setOnErrorListener { _, what, extra ->
                    Log.w("ThorTvAudio", "Playback error $what/$extra for $url")
                    releasePlayer()
                    stopSelf()
                    true
                }
                prepareAsync()
            }
            player = mp
        } catch (e: Exception) {
            Log.e("ThorTvAudio", "Audio init failed: ${e.message}")
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun releasePlayer() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
