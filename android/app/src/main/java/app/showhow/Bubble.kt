package app.showhow

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.hypot

/**
 * The floating help button. A plain View in a TYPE_ACCESSIBILITY_OVERLAY window, so no draw-over-apps permission is needed.
 * Tap = [onTap]; drag moves it and it snaps to the nearest side edge; long-press hides it ([onHidden]).
 */
class Bubble(
    private val service: AccessibilityService,
    private val onTap: () -> Unit,
    private val onHidden: () -> Unit,
) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = Prefs.get(service)
    private val handler = Handler(Looper.getMainLooper())
    private val size = (72 * service.resources.displayMetrics.density).toInt()
    private var view: TextView? = null
    private var snapAnimator: ValueAnimator? = null
    private val params = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // IN_SCREEN + NO_LIMITS: x/y are screen-absolute, not relative to the area below the status bar.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    fun show() {
        if (view != null) return
        val v = TextView(service).apply {
            text = service.getString(R.string.bubble_label)
            contentDescription = text
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(Color.BLACK)
            typeface = Typeface.DEFAULT_BOLD
            // High contrast: yellow disc, black text, thick black ring.
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FFD600"))
                setStroke((3 * resources.displayMetrics.density).toInt(), Color.BLACK)
            }
            setOnClickListener { onTap() }
        }
        attachTouch(v)
        place()
        try {
            wm.addView(v, params)
        } catch (_: WindowManager.BadTokenException) {
            return
        }
        view = v
    }

    fun hide() {
        snapAnimator?.cancel()
        snapAnimator = null
        handler.removeCallbacksAndMessages(null)
        view?.let {
            try {
                wm.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already detached during service teardown.
            }
        }
        view = null
    }

    /** Re-apply the saved position, e.g. after rotation. */
    fun reposition() {
        val v = view ?: return
        snapAnimator?.cancel()
        place()
        updateLayout(v)
    }

    private fun updateLayout(v: View) {
        if (!v.isAttachedToWindow) return
        try {
            wm.updateViewLayout(v, params)
        } catch (_: IllegalArgumentException) {
            // Detached concurrently during teardown.
        }
    }

    /** Area the bubble may occupy: the screen minus system bars and cutout. */
    private fun bounds(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val m = wm.currentWindowMetrics
            val i = m.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            return Rect(i.left, i.top, m.bounds.width() - i.right, m.bounds.height() - i.bottom)
        }
        // ponytail: API 26-29 ignore system bar insets, so the bubble may touch the bars. Use insets if that matters.
        val d = service.resources.displayMetrics
        return Rect(0, 0, d.widthPixels, d.heightPixels)
    }

    private fun place() {
        val b = bounds()
        val maxX = (b.right - size).coerceAtLeast(b.left)
        val maxY = (b.bottom - size).coerceAtLeast(b.top)
        params.x = if (prefs.getBoolean(Prefs.KEY_BUBBLE_RIGHT, true)) maxX else b.left
        params.y = prefs.getInt(Prefs.KEY_BUBBLE_Y, b.top + b.height() * 2 / 5).coerceIn(b.top, maxY)
    }

    private fun attachTouch(v: View) {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var dragging = false; var longPressed = false
        val longPress = Runnable { longPressed = true; hide(); onHidden() }

        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y
                    dragging = false; longPressed = false
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        handler.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        val b = bounds()
                        val maxX = (b.right - size).coerceAtLeast(b.left)
                        val maxY = (b.bottom - size).coerceAtLeast(b.top)
                        params.x = (startX + dx).toInt().coerceIn(b.left, maxX)
                        params.y = (startY + dy).toInt().coerceIn(b.top, maxY)
                        updateLayout(v)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    if (dragging) snap() else if (!longPressed) v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    if (dragging) snap()
                }
            }
            true
        }
    }

    private fun snap() {
        val v = view ?: return
        val b = bounds()
        val maxX = (b.right - size).coerceAtLeast(b.left)
        val right = params.x + size / 2 > b.centerX()
        prefs.edit().putBoolean(Prefs.KEY_BUBBLE_RIGHT, right).putInt(Prefs.KEY_BUBBLE_Y, params.y).apply()
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, if (right) maxX else b.left).apply {
            duration = 150
            addUpdateListener {
                if (view === v) {
                    params.x = it.animatedValue as Int
                    updateLayout(v)
                }
            }
            start()
        }
    }
}
