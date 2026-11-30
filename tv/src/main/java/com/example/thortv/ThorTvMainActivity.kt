package com.example.thortv

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * WO-181 + WO-274: Thor TV Modular Hub & Instant Screensaver Launcher.
 * Modes: `mjolnir_1080p` (True 1920x1080 Hardware Video), `mjolnir_storm` (Live 3D WebGL), `thor_dashboard` (Norse Clock).
 */
class ThorTvMainActivity : AppCompatActivity() {

    private var rootFrame: FrameLayout? = null
    private var activeWebStage: ThorTvScreensaverView? = null
    private var activeVideoStage: ThorTvVideoStageView? = null
    private var isStageShowing = false
    private var statusTv: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val rf = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#020305"))
        }
        rootFrame = rf
        setContentView(rf)
        handleIntentMode(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentMode(intent)
    }

    private fun handleIntentMode(src: Intent?) {
        val mode = src?.getStringExtra("mode")?.trim()?.lowercase() ?: ""
        when (mode) {
            ThorTvScreensaverView.PROFILE_1080P -> showFullScreenStage(ThorTvScreensaverView.PROFILE_1080P)
            ThorTvScreensaverView.PROFILE_STORM -> showFullScreenStage(ThorTvScreensaverView.PROFILE_STORM)
            ThorTvScreensaverView.PROFILE_DASHBOARD -> showFullScreenStage(ThorTvScreensaverView.PROFILE_DASHBOARD)
            else -> showTvHub()
        }
    }

    private fun releaseStages() {
        activeVideoStage?.release()
        activeVideoStage = null
        activeWebStage?.release()
        activeWebStage = null
        isStageShowing = false
    }

    @Suppress("DEPRECATION")
    private fun showFullScreenStage(profile: String) {
        releaseStages()
        val rf = rootFrame ?: return
        rf.removeAllViews()
        isStageShowing = true

        if (profile == ThorTvScreensaverView.PROFILE_1080P) {
            val vs = ThorTvVideoStageView(this) {
                showFullScreenStage(ThorTvScreensaverView.PROFILE_STORM)
            }
            activeVideoStage = vs
            rf.addView(vs, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
        } else {
            val stage = ThorTvScreensaverView(this, profile = profile)
            activeWebStage = stage
            rf.addView(stage, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }

        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
    }

    private fun showTvHub() {
        releaseStages()
        val rf = rootFrame ?: return
        rf.removeAllViews()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(48), dp(22), dp(48), dp(22))
        }

        col.addView(TextView(this).apply {
            text = "THOR TV  \u00B7  SOVEREIGN CAMPER DECK"
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
            setTextColor(Color.parseColor("#FDE68A"))
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
        })

        val st = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(18))
        }
        statusTv = st
        col.addView(st)
        refreshStatusLabel()

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(dp(500), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val b0 = makeTvButton("Launch Living Mjolnir Storm (True 1080p HD)", "#F59E0B") {
            showFullScreenStage(ThorTvScreensaverView.PROFILE_1080P)
        }
        val b1 = makeTvButton("Launch Living Mjolnir Storm (Live 3D WebGL)", "#38BDF8") {
            showFullScreenStage(ThorTvScreensaverView.PROFILE_STORM)
        }
        val b2 = makeTvButton("Launch Norse Command Clock", "#22C55E") {
            showFullScreenStage(ThorTvScreensaverView.PROFILE_DASHBOARD)
        }
        val b3 = makeTvButton("Set Idle Screensaver: True 1080p HD Storm", "#A855F7") {
            ThorTvScreensaverView.saveProfile(this, ThorTvScreensaverView.PROFILE_1080P)
            refreshStatusLabel()
            Toast.makeText(this, "Idle Screensaver: True 1080p HD Storm", Toast.LENGTH_SHORT).show()
        }

        btnRow.addView(b0)
        btnRow.addView(b1)
        btnRow.addView(b2)
        btnRow.addView(b3)
        col.addView(btnRow)

        rf.addView(col, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        b0.requestFocus()
    }

    private fun refreshStatusLabel() {
        val cur = ThorTvScreensaverView.getSavedProfile(this)
        val pretty = when (cur) {
            ThorTvScreensaverView.PROFILE_DASHBOARD -> "Norse Command Clock"
            ThorTvScreensaverView.PROFILE_STORM -> "Living Mjolnir Storm (Live 3D WebGL)"
            else -> "Living Mjolnir Storm (True 1080p60 HD)"
        }
        statusTv?.text = "Active Thor Idle Profile: $pretty"
    }

    private fun makeTvButton(label: String, accentHex: String, onClick: () -> Unit): Button {
        val unfocusedBg = GradientDrawable().apply {
            setColor(Color.parseColor("#0F172A"))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(2), Color.parseColor("#334155"))
        }
        val focusedBg = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B"))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(3), Color.parseColor(accentHex))
        }
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Color.parseColor("#F8FAFC"))
            background = unfocusedBg
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnFocusChangeListener { _, hasFocus ->
                background = if (hasFocus) focusedBg else unfocusedBg
            }
            setOnClickListener { onClick() }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isStageShowing && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            showTvHub()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        releaseStages()
        super.onDestroy()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
