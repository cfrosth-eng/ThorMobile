package com.example.thormobile

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object RavenDispatchUiUtils {

    /**
     * Spring-loaded mechanical press feel for buttons, tabs, and pills.
     * Never consumes click events (returns false) so existing OnClickListeners fire normally.
     */
    fun applySpringPress(view: View, scaleDown: Float = 0.93f) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    try { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) } catch (_: Exception) {}
                    v.animate()
                        .scaleX(scaleDown)
                        .scaleY(scaleDown)
                        .setDuration(75L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(240L)
                        .setInterpolator(OvershootInterpolator(2.8f))
                        .start()
                }
            }
            false
        }
    }

    /**
     * Clean native Markdown-to-Spannable renderer for Raven Dispatch cards & floating popups.
     * Converts ### headings, **bold**, * bullet lists, and --- dividers into crisp styled spans.
     */
    fun formatRavenMarkdown(raw: String): SpannableStringBuilder {
        val out = SpannableStringBuilder()
        if (raw.isBlank()) return out
        val lines = raw.replace("\r\n", "\n").split("\n")
        for (idx in lines.indices) {
            val line = lines[idx]
            val trimmed = line.trim()
            if (idx > 0) out.append("\n")

            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                val start = out.length
                out.append("────────────────────────")
                out.setSpan(ForegroundColorSpan(Color.parseColor("#334155")), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }

            val hdrMatch = Regex("^(#{1,4})\\s+(.+)$").find(trimmed)
            if (hdrMatch != null) {
                val content = hdrMatch.groupValues[2].replace("**", "")
                val start = out.length
                out.append(content)
                out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(ForegroundColorSpan(Color.parseColor("#FDE047")), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(RelativeSizeSpan(1.07f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }

            var workLine = line
            val bulletMatch = Regex("^(\\s*)[*\\-]\\s+(.+)$").find(line)
            if (bulletMatch != null) {
                val indent = if (bulletMatch.groupValues[1].length >= 2) "  " else ""
                workLine = "$indent• ${bulletMatch.groupValues[2]}"
            }

            appendInlineBoldSpans(out, workLine)
        }
        return out
    }

    private fun appendInlineBoldSpans(out: SpannableStringBuilder, text: String) {
        val rx = Regex("\\*\\*(.+?)\\*\\*")
        var cursor = 0
        for (m in rx.findAll(text)) {
            if (m.range.first > cursor) {
                out.append(text.substring(cursor, m.range.first))
            }
            val start = out.length
            out.append(m.groupValues[1])
            out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(ForegroundColorSpan(Color.parseColor("#FFFFFF")), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            cursor = m.range.last + 1
        }
        if (cursor < text.length) {
            out.append(text.substring(cursor))
        }
    }

    /**
     * Animated Norse Flying Raven Header Accent.
     * Glides smoothly behind the top bar with subtle golden/cyan wind trail;
     * call triggerSwoop() on dispatch/reply for a dramatic fast wing-pass.
     */
    class FlyingRavenBannerView(ctx: Context) : View(ctx) {
        private var phase: Float = 0f
        private var swoopProgress: Float = -1f
        private var ambientAnim: ValueAnimator? = null
        private var swoopAnim: ValueAnimator? = null

        private val ravenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FDE047")
            style = Paint.Style.FILL
        }
        private val wingGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5538BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
            strokeCap = Paint.Cap.ROUND
        }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            strokeCap = Paint.Cap.ROUND
        }
        private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#66FDE047")
            style = Paint.Style.FILL
        }
        private val ravenPath = Path()
        private val trailPath = Path()

        init {
            isClickable = false
            isFocusable = false
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            startAmbientFlight()
        }

        override fun onDetachedFromWindow() {
            ambientAnim?.cancel()
            swoopAnim?.cancel()
            super.onDetachedFromWindow()
        }

        private fun startAmbientFlight() {
            ambientAnim?.cancel()
            ambientAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 9500L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun triggerSwoop() {
            post {
                swoopAnim?.cancel()
                swoopAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1250L
                    interpolator = DecelerateInterpolator(1.3f)
                    addUpdateListener {
                        swoopProgress = it.animatedValue as Float
                        invalidate()
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            swoopProgress = -1f
                            invalidate()
                        }
                    })
                    start()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val isSwoop = swoopProgress >= 0f
            val p = if (isSwoop) swoopProgress else phase
            val x = -w * 0.08f + p * (w * 1.16f)
            val baseY = h * (if (isSwoop) 0.38f else 0.28f)
            val bobY = sin(p * PI * (if (isSwoop) 3.0 else 4.0)).toFloat() * (h * 0.10f)
            val y = baseY + bobY
            val flap = sin(p * PI * (if (isSwoop) 12.0 else 18.0)).toFloat()
            val scale = (h * (if (isSwoop) 0.22f else 0.16f)).coerceIn(8f, 18f)

            // Subtle drifting trail behind the raven
            val trailLen = if (isSwoop) w * 0.34f else w * 0.18f
            trailPaint.shader = LinearGradient(
                x - trailLen, y, x, y,
                intArrayOf(Color.TRANSPARENT, Color.parseColor(if (isSwoop) "#8838BDF8" else "#3838BDF8"), Color.parseColor(if (isSwoop) "#CCFDE047" else "#66FDE047")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            trailPath.reset()
            trailPath.moveTo(x - trailLen, y + sin((p - 0.08f) * PI * 4.0).toFloat() * 4f)
            trailPath.quadTo(x - trailLen * 0.45f, y - flap * 4f, x - scale * 0.7f, y)
            canvas.drawPath(trailPath, trailPaint)

            // 3 subtle stardust embers trailing the wingtips
            for (k in 1..3) {
                val sx = x - scale * (1.2f + k * 1.4f)
                val sy = y + cos((p * 14f + k).toDouble()).toFloat() * 4f
                starPaint.alpha = if (isSwoop) (190 - k * 40) else (95 - k * 20)
                canvas.drawCircle(sx, sy, if (isSwoop) 2.4f else 1.7f, starPaint)
            }

            // Stylized Norse Raven silhouette (flying left -> right)
            val wingLift = flap * scale * 0.85f
            ravenPath.reset()
            // Beak & head
            ravenPath.moveTo(x + scale * 1.15f, y - scale * 0.05f)
            ravenPath.lineTo(x + scale * 0.55f, y - scale * 0.28f)
            // Leading upper wing
            ravenPath.quadTo(x + scale * 0.05f, y - scale * 0.95f - wingLift, x - scale * 0.78f, y - scale * 0.72f - wingLift * 0.9f)
            ravenPath.quadTo(x - scale * 0.28f, y - scale * 0.15f, x - scale * 0.55f, y + scale * 0.06f)
            // Tail feathers
            ravenPath.lineTo(x - scale * 1.18f, y + scale * 0.24f)
            ravenPath.lineTo(x - scale * 0.85f, y + scale * 0.34f)
            ravenPath.lineTo(x - scale * 0.32f, y + scale * 0.26f)
            // Lower wing sweep
            ravenPath.quadTo(x + scale * 0.05f, y + scale * 0.85f + wingLift * 0.75f, x - scale * 0.42f, y + scale * 0.92f + wingLift * 0.65f)
            ravenPath.quadTo(x + scale * 0.22f, y + scale * 0.36f, x + scale * 0.62f, y + scale * 0.15f)
            ravenPath.close()

            ravenPaint.alpha = if (isSwoop) 235 else 135
            wingGlowPaint.alpha = if (isSwoop) 180 else 75
            canvas.drawPath(ravenPath, wingGlowPaint)
            canvas.drawPath(ravenPath, ravenPaint)
        }
    }
}
