package com.example.thortv

import android.service.dreams.DreamService
import android.view.View

/**
 * WO-181 Phase 2: Native Google TV / Android TV System Screensaver (DreamService).
 * Runs full-screen automatically on idle, reading the active profile (Living Mjolnir Storm or Norse Command Clock).
 * Any remote keypress exits cleanly back to TV content.
 */
class ThorTvDreamService : DreamService() {

    private var stageView: ThorTvScreensaverView? = null

    @Suppress("DEPRECATION")
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val activeProfile = ThorTvScreensaverView.getSavedProfile(this)
        val view = ThorTvScreensaverView(this, profile = activeProfile).apply {
            systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
        stageView = view
        setContentView(view)
    }

    override fun onDetachedFromWindow() {
        stageView?.release()
        stageView = null
        super.onDetachedFromWindow()
    }
}
