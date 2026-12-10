package com.example.thormobile

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

object RavenDispatchUiUtils {

    private var cachedFlyFrames: Array<Bitmap?>? = null

    @Synchronized
    private fun getFlyFrames(ctx: Context): Array<Bitmap?> {
        cachedFlyFrames?.let { if (it[0] != null || it[1] != null) return it }
        val app = ctx.applicationContext
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 2 // 896x896 -> razor-sharp 448x448 mipmapped sprite for QHD+ displays
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        fun decode(resId: Int): Bitmap? = try {
            BitmapFactory.decodeResource(app.resources, resId, opts)?.apply { setHasMipMap(true) }
        } catch (_: Exception) {
            null
        }
        val arr = arrayOf(
            decode(R.drawable.raven_fly_up),
            decode(R.drawable.raven_fly_glide),
            decode(R.drawable.raven_fly_down),
        )
        cachedFlyFrames = arr
        return arr
    }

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
                out.append("\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500")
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
                workLine = "$indent\u2022 ${bulletMatch.groupValues[2]}"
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
     * WO-289: Clean Single-Raven Pedestal Takeoff & Return Flight Stage (Zero Artificial Tail/Trail).
     * Strictly ONE Raven exists at all times:
     *   - Perched: portrait shows `raven_storm_base_hd`, banner sky is calm.
     *   - Liftoff: `onPerchedChanged(false)` swaps portrait to `empty_pedestal_base_hd` while the real HD
     *     Nordic Raven lifts directly off the stone perch, sweeps across the crest, loops back in from
     *     the right (mirrored), flares its wings, and lands cleanly back on the pedestal.
     */
    class FlyingRavenBannerView(ctx: Context) : View(ctx) {
        private val frames: Array<Bitmap?> = getFlyFrames(ctx)
        private val uiHandler = Handler(Looper.getMainLooper())
        private var flightAnim: ValueAnimator? = null
        private var flightProgress: Float = -1f
        private var isPerchedNow: Boolean = true

        private var perchX: Float = -1f
        private var perchY: Float = -1f

        var onPerchedChanged: ((Boolean) -> Unit)? = null

        private val spritePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val dstRect = RectF()

        private val patrolTicker = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow) return
                if (flightProgress < 0f) {
                    triggerSwoop(durationMs = 4600L)
                }
                uiHandler.postDelayed(this, 22000L)
            }
        }

        private fun dp(v: Float): Float =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

        init {
            isClickable = false
            isFocusable = false
        }

        fun setPerchOrigin(xPx: Float, yPx: Float) {
            perchX = xPx
            perchY = yPx
        }

        private fun setPerchedState(perched: Boolean) {
            if (isPerchedNow == perched) return
            isPerchedNow = perched
            onPerchedChanged?.invoke(perched)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            uiHandler.removeCallbacks(patrolTicker)
            uiHandler.postDelayed(patrolTicker, 22000L)
        }

        override fun onDetachedFromWindow() {
            uiHandler.removeCallbacks(patrolTicker)
            flightAnim?.cancel()
            flightAnim = null
            flightProgress = -1f
            setPerchedState(true)
            super.onDetachedFromWindow()
        }

        fun triggerSwoop(durationMs: Long = 4200L) {
            flightAnim?.cancel()
            uiHandler.removeCallbacks(patrolTicker)
            flightProgress = 0f
            setPerchedState(false)
            flightAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = LinearInterpolator()
                addUpdateListener {
                    flightProgress = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        flightProgress = -1f
                        setPerchedState(true)
                        invalidate()
                        if (!cancelled && isAttachedToWindow) {
                            uiHandler.postDelayed(patrolTicker, 22000L)
                        }
                    }
                })
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val p = flightProgress
            if (p < 0f || p > 1f) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val originX = if (perchX > 0f) perchX else dp(41f)
            val originY = if (perchY > 0f) perchY else (h * 0.42f)

            // Brief natural off-stage turnaround past right edge
            if (p in 0.46f..0.54f) return

            val outbound = p < 0.46f
            val x: Float
            val y: Float
            val boxPx: Float
            val pitchDeg: Float
            val frameIdx: Int
            val alphaMul: Float
            val facingSign: Float

            if (outbound) {
                val u = (p / 0.46f).coerceIn(0f, 1f)
                val easeX = 1f - (1f - u).pow(1.45f)
                val endX = w + dp(56f)
                x = originX + (endX - originX) * easeX
                val climbArc = -sin(u * PI).toFloat() * (h * 0.20f)
                val wingBob = sin(u * PI * 6.0).toFloat() * dp(2.0f)
                y = originY + climbArc + wingBob
                val spread = (u / 0.25f).coerceIn(0f, 1f)
                boxPx = dp(44f + 22f * spread)
                pitchDeg = ((-cos(u * PI).toFloat()) * 13f).coerceIn(-15f, 12f)
                val beat = (u * 3.8f) % 1f
                frameIdx = when {
                    u < 0.14f -> 0
                    u in 0.56f..0.74f -> 1
                    beat < 0.30f -> 0
                    beat < 0.55f -> 1
                    beat < 0.82f -> 2
                    else -> 1
                }
                alphaMul = when {
                    u < 0.05f -> 0.72f + 0.28f * (u / 0.05f)
                    u > 0.88f -> ((1f - u) / 0.12f).coerceIn(0f, 1f)
                    else -> 1f
                }
                facingSign = 1f
            } else {
                val u = ((p - 0.54f) / 0.46f).coerceIn(0f, 1f)
                val easeIn = 1f - (1f - u).pow(1.85f)
                val startX = w + dp(52f)
                x = startX + (originX - startX) * easeIn
                val highEntryY = h * 0.28f
                val approachArc = -sin(u * PI).toFloat() * (h * 0.10f)
                val wingBob = (1f - u) * sin(u * PI * 5.0).toFloat() * dp(1.8f)
                y = highEntryY + (originY - highEntryY) * easeIn + approachArc + wingBob
                val tuck = ((u - 0.72f) / 0.28f).coerceIn(0f, 1f)
                boxPx = dp(64f - 20f * tuck)
                pitchDeg = if (u > 0.76f) {
                    ((u - 0.76f) / 0.24f) * 16f
                } else {
                    (sin(u * PI).toFloat() * -6f)
                }
                val beat = (u * 3.4f) % 1f
                frameIdx = when {
                    u > 0.82f -> 0
                    u in 0.22f..0.46f -> 1
                    beat < 0.30f -> 0
                    beat < 0.56f -> 1
                    beat < 0.82f -> 2
                    else -> 1
                }
                alphaMul = when {
                    u < 0.10f -> (u / 0.10f).coerceIn(0f, 1f)
                    u > 0.92f -> ((1f - u) / 0.08f).coerceIn(0f, 1f)
                    else -> 1f
                }
                facingSign = -1f
            }

            val bmp = frames[frameIdx] ?: frames[1] ?: frames[0] ?: return

            // Pure HD Nordic Raven sprite — zero glowing tail, dots, or halo blob
            val half = boxPx * 0.5f
            dstRect.set(x - half, y - half, x + half, y + half)
            spritePaint.alpha = (252 * alphaMul).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.scale(facingSign, 1f, x, y)
            canvas.rotate(pitchDeg, x, y)
            canvas.drawBitmap(bmp, null, dstRect, spritePaint)
            canvas.restore()
        }
    }
}
