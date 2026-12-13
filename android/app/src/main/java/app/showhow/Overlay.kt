package app.showhow

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

enum class CallBarState {
    HIDDEN,
    LISTENING,
    SPEAKING,
    THINKING,
    MUTED,
    PRIVATE_PAUSED,
}

/**
 * Accessibility overlay manager drawn strictly via TYPE_ACCESSIBILITY_OVERLAY:
 * 1) Full-screen non-touchable guide canvas (pulsing Teal/White/Slate ring + single-language hint card).
 * 2) Compact touchable live-call control pill (status, mute, repeat, stop) while a session runs.
 */
class Overlay(
    private val context: Context,
    private val onStopClicked: (() -> Unit)? = null,
    private val onRepeatClicked: (() -> Unit)? = null,
    private val onMuteToggled: (() -> Unit)? = null,
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var guideView: GuideView? = null
    private var callBarView: LinearLayout? = null
    private var callStatusText: TextView? = null
    private var muteButton: TextView? = null
    private var currentCallState: CallBarState = CallBarState.HIDDEN

    private val hideAfterDone = Runnable { hideAll() }

    fun setCallBarState(state: CallBarState, showMuteButton: Boolean) {
        currentCallState = state
        if (state == CallBarState.HIDDEN) {
            removeCallBar()
            return
        }
        ensureCallBar()
        val loc = Prefs.localizedContext(context)
        val label = when (state) {
            CallBarState.LISTENING -> "🟢 ${loc.getString(R.string.call_status_listening)}"
            CallBarState.SPEAKING -> "🔊 ${loc.getString(R.string.call_status_speaking)}"
            CallBarState.THINKING -> "⏳ ${loc.getString(R.string.call_status_thinking)}"
            CallBarState.MUTED -> "🔇 ${loc.getString(R.string.call_status_muted)}"
            CallBarState.PRIVATE_PAUSED -> "🔒 ${loc.getString(R.string.call_status_private)}"
            CallBarState.HIDDEN -> ""
        }
        callStatusText?.text = label
        muteButton?.visibility = if (showMuteButton) View.VISIBLE else View.GONE
        muteButton?.text = if (state == CallBarState.MUTED) "🔇" else "🎤"
    }

    fun showRingAndHint(bounds: Rect4, hint: Hint) {
        mainHandler.removeCallbacks(hideAfterDone)
        ensureGuideWindow()
        guideView?.setState(targetBounds = bounds, text = hint.textFor(Prefs.currentLang))
    }

    fun showMessage(hi: String, en: String, preserveRing: Boolean = false) {
        showMessage(Hint(hi = hi, en = en), preserveRing = preserveRing)
    }

    fun showMessage(hint: Hint, preserveRing: Boolean = false) {
        mainHandler.removeCallbacks(hideAfterDone)
        ensureGuideWindow()
        val bounds = if (preserveRing) guideView?.currentBounds() else null
        guideView?.setState(targetBounds = bounds, text = hint.textFor(Prefs.currentLang))
    }

    fun showSay(hint: Hint, autoHide: Boolean) {
        mainHandler.removeCallbacks(hideAfterDone)
        ensureGuideWindow()
        guideView?.setState(targetBounds = null, text = hint.textFor(Prefs.currentLang))
        if (autoHide) {
            mainHandler.postDelayed(hideAfterDone, 4_000L)
        }
    }

    fun showDoneAndAutoHide() {
        mainHandler.removeCallbacks(hideAfterDone)
        ensureGuideWindow()
        val loc = Prefs.localizedContext(context)
        guideView?.setState(
            targetBounds = null,
            text = loc.getString(R.string.overlay_complete),
        )
        mainHandler.postDelayed(hideAfterDone, 3_000L)
    }

    fun hideAll() {
        mainHandler.removeCallbacks(hideAfterDone)
        removeGuideWindow()
        removeCallBar()
    }

    private fun ensureCallBar() {
        if (callBarView != null) return
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F20F172A"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(2), Color.parseColor("#14B8A6"))
            }
        }

        val status = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(8), 0)
        }
        callStatusText = status
        pill.addView(status)

        fun actionChip(text: String, bgHex: String, fgColor: Int, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                this.text = text
                setTextColor(fgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = dp(40)
                minHeight = dp(36)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = dp(18).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = dp(6)
                }
                setOnClickListener { onClick() }
            }
        }

        val mute = actionChip("🎤", "#1E293B", Color.WHITE) { onMuteToggled?.invoke() }
        muteButton = mute
        pill.addView(mute)

        val repeat = actionChip("🔁", "#1E293B", Color.WHITE) { onRepeatClicked?.invoke() }
        pill.addView(repeat)

        val loc = Prefs.localizedContext(context)
        val stop = actionChip(
            "✕ ${loc.getString(R.string.overlay_stop)}",
            "#14B8A6",
            Color.parseColor("#0F172A"),
        ) { onStopClicked?.invoke() }
        pill.addView(stop)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(36)
        }
        wm.addView(pill, params)
        callBarView = pill
    }

    private fun removeCallBar() {
        val view = callBarView ?: return
        try {
            wm.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
        }
        callBarView = null
        callStatusText = null
        muteButton = null
        currentCallState = CallBarState.HIDDEN
    }

    private fun ensureGuideWindow() {
        if (guideView != null) return
        val view = GuideView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        wm.addView(view, params)
        guideView = view
    }

    private fun removeGuideWindow() {
        val view = guideView ?: return
        view.stopAnimation()
        try {
            wm.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
        }
        guideView = null
    }

    /** Full-screen non-touchable canvas drawing the pulsing ring and bilingual hint card. */
    private class GuideView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        @Suppress("DEPRECATION")
        private val scaledDensity = resources.displayMetrics.scaledDensity

        private val ringPadPx = 8f * density
        private val ringCornerPx = 12f * density
        private val cardPadHPx = 14f * density
        private val cardPadVPx = 9f * density
        private val cardGapPx = 10f * density
        private val cardCornerPx = 12f * density

        private val outerOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#0F172A")
            // Deep Slate outer outline + White halo + Teal inner stroke = visible over both light and dark apps.
            strokeWidth = 11f * density
        }
        private val whiteHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = 7.5f * density
        }
        private val tealRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#14B8A6")
            strokeWidth = 4.5f * density
        }
        private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#F20F172A")
        }
        private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#14B8A6")
            strokeWidth = 2f * density
        }
        private val hintTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 16f * scaledDensity
            typeface = Typeface.DEFAULT_BOLD
        }

        private var targetBounds: Rect4? = null
        private var hintText: String = ""

        fun currentBounds(): Rect4? = targetBounds
        private var pulseScale: Float = 1f
        private val windowOrigin = IntArray(2)
        private val ringRect = RectF()
        private val cardRect = RectF()

        private var animator: ValueAnimator? = null

        fun setState(targetBounds: Rect4?, text: String) {
            this.targetBounds = targetBounds
            this.hintText = text
            if (targetBounds != null && !targetBounds.isEmpty) {
                startAnimationIfAllowed()
            } else {
                stopAnimation()
            }
            invalidate()
        }

        private fun startAnimationIfAllowed() {
            val scale = try {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            } catch (_: Exception) {
                1f
            }
            if (scale == 0f) {
                stopAnimation()
                return
            }
            if (animator?.isRunning == true) return
            animator = ValueAnimator.ofFloat(1.0f, 1.06f).apply {
                duration = 1_200L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener {
                    pulseScale = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stopAnimation() {
            animator?.cancel()
            animator = null
            pulseScale = 1f
        }

        override fun onDetachedFromWindow() {
            stopAnimation()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width == 0 || height == 0) return

            // Subtract this window's own screen origin so coordinates stay pixel-exact with getBoundsInScreen (CHG-004).
            getLocationOnScreen(windowOrigin)
            val ox = windowOrigin[0].toFloat()
            val oy = windowOrigin[1].toFloat()

            var hasRing = false
            val bounds = targetBounds
            if (bounds != null && !bounds.isEmpty) {
                val edgeInsetPx = 6f * density
                ringRect.set(
                    (bounds.left - ox - ringPadPx).coerceAtLeast(edgeInsetPx),
                    (bounds.top - oy - ringPadPx).coerceAtLeast(edgeInsetPx),
                    (bounds.right - ox + ringPadPx).coerceAtMost(width - edgeInsetPx),
                    (bounds.bottom - oy + ringPadPx).coerceAtMost(height - edgeInsetPx),
                )
                hasRing = true
                canvas.save()
                canvas.scale(pulseScale, pulseScale, ringRect.centerX(), ringRect.centerY())
                canvas.drawRoundRect(ringRect, ringCornerPx, ringCornerPx, outerOutlinePaint)
                canvas.drawRoundRect(ringRect, ringCornerPx, ringCornerPx, whiteHaloPaint)
                canvas.drawRoundRect(ringRect, ringCornerPx, ringCornerPx, tealRingPaint)
                canvas.restore()
            }

            if (hintText.isNotEmpty()) {
                drawHintCard(canvas, hasRing)
            }
        }

        private fun drawHintCard(canvas: Canvas, hasRing: Boolean) {
            val maxCardWidth = (width * 0.80f).toInt().coerceAtLeast(1)
            val innerMaxWidth = (maxCardWidth - (cardPadHPx * 2).toInt()).coerceAtLeast(1)

            val measuredLayout = StaticLayout.Builder
                .obtain(hintText, 0, hintText.length, hintTextPaint, innerMaxWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()

            var maxLineW = 0f
            for (i in 0 until measuredLayout.lineCount) {
                maxLineW = maxOf(maxLineW, measuredLayout.getLineWidth(i))
            }
            val tightInnerWidth = maxLineW.toInt().coerceIn(1, innerMaxWidth)
            val textLayout = StaticLayout.Builder
                .obtain(hintText, 0, hintText.length, hintTextPaint, tightInnerWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()

            val cardHeight = cardPadVPx * 2 + textLayout.height
            val cardWidth = tightInnerWidth + cardPadHPx * 2
            val cardLeft = (width - cardWidth) / 2f

            val safeTop = 48f * density
            val safeBottom = height - 64f * density

            val cardTop = if (hasRing) {
                val aboveTop = ringRect.top - cardGapPx - cardHeight
                val belowTop = ringRect.bottom + cardGapPx
                when {
                    aboveTop >= safeTop -> aboveTop
                    belowTop + cardHeight <= safeBottom -> belowTop
                    aboveTop >= 8f * density -> aboveTop
                    else -> belowTop.coerceAtMost(height - cardHeight - 8f * density)
                }
            } else {
                (height * 0.28f).coerceIn(safeTop, (safeBottom - cardHeight).coerceAtLeast(safeTop))
            }

            cardRect.set(cardLeft, cardTop, cardLeft + cardWidth, cardTop + cardHeight)
            canvas.drawRoundRect(cardRect, cardCornerPx, cardCornerPx, cardBgPaint)
            canvas.drawRoundRect(cardRect, cardCornerPx, cardCornerPx, cardBorderPaint)

            canvas.save()
            canvas.translate(cardLeft + cardPadHPx, cardTop + cardPadVPx)
            textLayout.draw(canvas)
            canvas.restore()
        }
    }
}
