package com.example.thortv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.io.ByteArrayInputStream

/**
 * WO-181 Phase 2: Modular Camper TV Screensaver Stage (1280x720 Hardware-Accelerated Offline WebView).
 * Profiles:
 *   - "mjolnir_storm": Locked Living Mjolnir Storm + 3D Nordic Raven (`screensaver_3d/index.html` + GLB)
 *   - "thor_dashboard": Norse Command Clock & Camper Status (`thor_dashboard.html`)
 */
class ThorTvScreensaverView(
    context: Context,
    private val profile: String = "mjolnir_storm",
) : FrameLayout(context) {

    companion object {
        private const val TAG = "ThorTvStage"
        private const val VIRTUAL_HOST = "thor-local.assets"
        const val PREFS_NAME = "thor_tv_prefs"
        const val KEY_PROFILE = "active_profile"
        const val PROFILE_1080P = "mjolnir_1080p"
        const val PROFILE_STORM = "mjolnir_storm"
        const val PROFILE_DASHBOARD = "thor_dashboard"

        fun getSavedProfile(ctx: Context): String =
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PROFILE, PROFILE_1080P) ?: PROFILE_1080P

        fun saveProfile(ctx: Context, profile: String) {
            val clean = when (profile) {
                PROFILE_DASHBOARD -> PROFILE_DASHBOARD
                PROFILE_STORM -> PROFILE_STORM
                else -> PROFILE_1080P
            }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_PROFILE, clean).apply()
        }
    }

    private var webView: WebView? = null
    private var released = false

    init {
        setBackgroundColor(Color.parseColor("#020305"))
        mountWebView(context)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun mountWebView(ctx: Context) {
        val entryFile = if (profile == PROFILE_DASHBOARD) "dashboard.html" else "index.html"
        val wv = WebView(ctx).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.parseColor("#020305"))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = false
            isClickable = false

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = false
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                    Log.i(TAG, "[JS ${cm.messageLevel()}] ${cm.message()} (${cm.sourceId()}:${cm.lineNumber()})")
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val uri = request?.url ?: return empty404()
                    if (uri.host != VIRTUAL_HOST) return empty404()
                    val path = uri.path?.trimStart('/') ?: ""
                    return serveLocalAsset(ctx, path)
                }
            }
        }
        webView = wv
        addView(wv)
        wv.loadUrl("https://$VIRTUAL_HOST/$entryFile")
    }

    private fun corsHeaders(): Map<String, String> = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Cache-Control" to "no-store",
    )

    private fun empty404(): WebResourceResponse = WebResourceResponse(
        "text/plain", "utf-8", 404, "Not Found", corsHeaders(), ByteArrayInputStream(ByteArray(0))
    )

    private fun serveLocalAsset(ctx: Context, relPath: String): WebResourceResponse {
        return try {
            when {
                relPath == "dashboard.html" -> WebResourceResponse(
                    "text/html", "utf-8", 200, "OK", corsHeaders(), ctx.assets.open("thor_dashboard.html")
                )
                relPath.isEmpty() || relPath == "index.html" -> WebResourceResponse(
                    "text/html", "utf-8", 200, "OK", corsHeaders(), ctx.assets.open("screensaver_3d/index.html")
                )
                relPath.startsWith("vendor/") -> {
                    val fname = relPath.substringAfterLast('/')
                    WebResourceResponse("application/javascript", "utf-8", 200, "OK", corsHeaders(), ctx.assets.open("screensaver_3d/vendor/$fname"))
                }
                relPath.startsWith("raven/") -> {
                    val fname = relPath.substringAfterLast('/')
                    val mime = if (fname.endsWith(".png", ignoreCase = true)) "image/png" else "model/gltf-binary"
                    WebResourceResponse(mime, null, 200, "OK", corsHeaders(), ctx.assets.open("screensaver_3d/$fname"))
                }
                relPath.startsWith("assets/") -> {
                    var fname = relPath.substringAfterLast('/')
                    // On 16:9 TV, map any tall fallback request to wide master so APK stays lean
                    if (fname.contains("_tall_")) fname = fname.replace("_tall_", "_wide_")
                    WebResourceResponse("image/png", null, 200, "OK", corsHeaders(), ctx.assets.open("storm_pngs/$fname"))
                }
                else -> empty404()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Asset error '$relPath': ${e.message}")
            empty404()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (released) return
        val wv = webView ?: return
        if (visibility == View.VISIBLE) {
            wv.onResume()
            wv.resumeTimers()
        } else {
            wv.onPause()
        }
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    fun release() {
        if (released) return
        released = true
        val wv = webView
        webView = null
        if (wv != null) {
            try {
                wv.onPause()
                wv.stopLoading()
                removeView(wv)
                wv.loadUrl("about:blank")
                wv.destroy()
            } catch (_: Exception) {}
        }
    }
}
