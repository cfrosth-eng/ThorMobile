package com.example.thortv

import android.content.Context
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Environment
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import java.io.File

/**
 * WO-274 Phase 2: True 1920x1080 @ 60fps Hardware Video Plane Screensaver Stage.
 * Renders `/sdcard/ThorTv/mjolnir_storm_1080p60.mp4` via SurfaceView + OMX.MS.AVC.Decoder,
 * bypassing TCL's 1280x720 Android UI framebuffer cap for pixel-for-pixel Full HD clarity.
 * Falls back cleanly to live 3D WebGL stage if the local 1080p MP4 is missing or unreadable.
 */
class ThorTvVideoStageView(
    context: Context,
    private val onFallbackToWebGl: () -> Unit,
) : FrameLayout(context), SurfaceHolder.Callback {

    companion object {
        private const val TAG = "ThorTv1080p"

        fun findVideoFile(ctx: Context): File? {
            val candidates = listOf(
                File(ctx.getExternalFilesDir(null), "mjolnir_storm_1080p60.mp4"),
                File(Environment.getExternalStorageDirectory(), "ThorTv/mjolnir_storm_1080p60.mp4"),
                File("/sdcard/ThorTv/mjolnir_storm_1080p60.mp4"),
            )
            return candidates.firstOrNull { it.exists() && it.isFile && it.length() > 100_000L }
        }
    }

    private var surfaceView: SurfaceView? = null
    private var mediaPlayer: MediaPlayer? = null
    private var released = false

    init {
        setBackgroundColor(Color.parseColor("#020305"))
        val sv = SurfaceView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            holder.addCallback(this@ThorTvVideoStageView)
        }
        surfaceView = sv
        addView(sv)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (released) return
        val file = findVideoFile(context)
        if (file == null) {
            Log.w(TAG, "1080p master not found on /sdcard/ThorTv — falling back to live 3D WebGL stage")
            post { if (!released) onFallbackToWebGl() }
            return
        }
        releasePlayer()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                setDataSource(file.absolutePath)
                setSurface(holder.surface)
                isLooping = true
                setVolume(0f, 0f)
                setOnPreparedListener { player ->
                    if (!released) {
                        Log.i(TAG, "Hardware 1080p video ready: ${player.videoWidth}x${player.videoHeight} (${file.absolutePath})")
                        player.start()
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "Hardware 1080p MediaPlayer error $what/$extra — falling back to WebGL")
                    releasePlayer()
                    post { if (!released) onFallbackToWebGl() }
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Exception) {
            Log.e(TAG, "Failed starting 1080p video stage: ${e.message}")
            releasePlayer()
            post { if (!released) onFallbackToWebGl() }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        // SurfaceView scales hardware video plane automatically to physical 1920x1080 panel
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        releasePlayer()
    }

    private fun releasePlayer() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
    }

    fun release() {
        if (released) return
        released = true
        releasePlayer()
        val sv = surfaceView
        surfaceView = null
        if (sv != null) {
            try {
                sv.holder.removeCallback(this)
                removeView(sv)
            } catch (_: Exception) {}
        }
    }
}
