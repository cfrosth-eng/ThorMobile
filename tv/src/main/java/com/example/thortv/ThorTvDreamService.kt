package com.example.thortv

import android.service.dreams.DreamService
import android.view.View
import android.widget.FrameLayout

/**
 * WO-181 + WO-274: Native Google TV / Android TV System Screensaver (DreamService).
 * Supports switchable profiles:
 *   - `mjolnir_1080p` : True 1920x1080 hardware video plane (SurfaceView + OMX AVC)
 *   - `mjolnir_storm` : Real-time 3D WebGL Nordic Raven + Living Mjolnir Storm
 *   - `thor_dashboard`: Norse Command Clock & Camper Status
 */
class ThorTvDreamService : DreamService() {

    private var rootBox: FrameLayout? = null
    private var webStage: ThorTvScreensaverView? = null
    private var videoStage: ThorTvVideoStageView? = null

    @Suppress("DEPRECATION")
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val box = FrameLayout(this)
        rootBox = box
        setContentView(box)

        val activeProfile = ThorTvScreensaverView.getSavedProfile(this)
        if (activeProfile == ThorTvScreensaverView.PROFILE_1080P) {
            val vs = ThorTvVideoStageView(this) {
                mountWebStage(ThorTvScreensaverView.PROFILE_STORM)
            }
            videoStage = vs
            box.addView(vs, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
        } else {
            mountWebStage(activeProfile)
        }
        window?.decorView?.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
    }

    private fun mountWebStage(profile: String) {
        videoStage?.release()
        videoStage = null
        webStage?.release()
        val box = rootBox ?: return
        box.removeAllViews()
        val ws = ThorTvScreensaverView(this, profile = profile)
        webStage = ws
        box.addView(ws, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    override fun onDetachedFromWindow() {
        videoStage?.release()
        videoStage = null
        webStage?.release()
        webStage = null
        rootBox = null
        super.onDetachedFromWindow()
    }
}
