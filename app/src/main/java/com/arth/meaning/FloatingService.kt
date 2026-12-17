package com.arth.meaning

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Lets you open Arth from any app, in one of two ways (chosen in the app):
 *
 *  - L GESTURE (default): an invisible, thin strip along the screen edge.
 *    Put a finger on the edge, slide down, then slide across, like writing "L".
 *    Nothing is visible on screen; the strip glows only while you touch it.
 *  - BUBBLE: the floating "अ" bubble. Tap to open, drag to move, long-press to turn off.
 *
 * Android needs a (silent) notification to keep this running.
 */
class FloatingService : Service() {

    companion object {
        const val ACTION_STOP = "com.arth.meaning.STOP_FLOATING"
        private const val CHANNEL_ID = "floating"
        private const val NOTIFICATION_ID = 42

        private var instance: FloatingService? = null

        val isRunning: Boolean
            get() = instance?.let { it.overlay != null || it.hiddenForPopup } == true

        /** Starts the service, or makes a running one pick up a changed setting. */
        fun start(ctx: Context) {
            if (!Settings.canDrawOverlays(ctx)) return
            ctx.startForegroundService(Intent(ctx, FloatingService::class.java))
        }

        fun stop() {
            instance?.shutdown()
        }

        /** Called by the meaning card so nothing of ours sits on top of it. */
        fun setPopupShowing(showing: Boolean) {
            instance?.onPopupShowing(showing)
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var overlay: View? = null
    private var mode = ""
    private var hiddenForPopup = false

    private val density get() = resources.displayMetrics.density

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setFloatingWanted(this, false)
            shutdown()
            return START_NOT_STICKY
        }
        val newMode = Prefs.trigger(this)
        try {
            startAsForeground(newMode)
        } catch (e: Exception) {
            // Android refused (e.g. restarted from the background). Stop quietly.
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            shutdown()
            return START_NOT_STICKY
        }
        if (overlay != null && newMode != mode) removeOverlay() // setting changed: rebuild
        mode = newMode
        if (overlay == null && !hiddenForPopup) addOverlay()
        return START_STICKY
    }

    override fun onDestroy() {
        removeOverlay()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation: re-measure the strip / keep the bubble on screen.
        if (overlay == null) return
        if (mode == Prefs.TRIGGER_BUBBLE) {
            snapToEdge(animate = false)
        } else {
            removeOverlay()
            addOverlay()
        }
    }

    private fun shutdown() {
        removeOverlay()
        hiddenForPopup = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- Notification (Android requires one to keep this running) ----------

    private fun startAsForeground(mode: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            // MIN = silent and folded away at the bottom of the notification shade.
            val ch = NotificationChannel(CHANNEL_ID, "Arth gesture", NotificationManager.IMPORTANCE_MIN)
            ch.description = "Keeps the Arth gesture or bubble ready"
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FloatingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val text = getString(
            when (mode) {
                Prefs.TRIGGER_BUBBLE -> R.string.notif_text_bubble
                Prefs.TRIGGER_RIGHT -> R.string.notif_text_right
                else -> R.string.notif_text_left
            }
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_arth)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.notif_turn_off), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---------- Overlay management ----------

    private fun addOverlay() {
        if (mode == Prefs.TRIGGER_BUBBLE) addBubble() else addEdgeStrip(left = mode != Prefs.TRIGGER_RIGHT)
    }

    private fun removeOverlay() {
        overlay?.let { v ->
            try {
                wm.removeViewImmediate(v)
            } catch (_: Exception) {
            }
        }
        overlay = null
    }

    private fun show(view: View, params: WindowManager.LayoutParams) {
        lp = params
        try {
            wm.addView(view, params)
            overlay = view
        } catch (e: Exception) {
            Toast.makeText(this, "Arth couldn't draw over other apps: ${e.message}", Toast.LENGTH_LONG).show()
            shutdown()
        }
    }

    private fun onPopupShowing(showing: Boolean) {
        if (showing) {
            if (overlay != null) {
                removeOverlay()
                hiddenForPopup = true
            }
        } else if (hiddenForPopup) {
            hiddenForPopup = false
            if (Settings.canDrawOverlays(this)) addOverlay()
        }
    }

    private fun openLookup() {
        try {
            startActivity(Intent(this, LookupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't open Arth: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // ==========================================================================
    // L gesture: invisible edge strip
    // ==========================================================================

    private fun addEdgeStrip(left: Boolean) {
        val screenH = resources.displayMetrics.heightPixels
        val view = EdgeStripView(this, left)
        // Upper-middle part of the edge only, so it never covers the keyboard.
        val params = WindowManager.LayoutParams(
            (18 * density).toInt(),
            (screenH * 0.36f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or (if (left) Gravity.START else Gravity.END)
            x = 0
            y = (screenH * 0.16f).toInt()
        }
        view.setOnTouchListener(LGestureListener(left, view))
        show(view, params)
    }

    /** Transparent; shows a soft glowing line only while your finger is on it. */
    private class EdgeStripView(ctx: Context, private val left: Boolean) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ctx.getColor(R.color.bubble) }
        private val rect = RectF()
        var lit = false
            set(value) {
                field = value
                invalidate()
            }

        init {
            setWillNotDraw(false)
            contentDescription = ctx.getString(R.string.edge_description)
        }

        override fun onDraw(canvas: Canvas) {
            if (!lit) return
            val w = 5 * resources.displayMetrics.density
            if (left) rect.set(0f, 0f, w, height.toFloat()) else rect.set(width - w, 0f, width.toFloat(), height.toFloat())
            paint.alpha = 190
            canvas.drawRoundRect(rect, w, w, paint)
        }
    }

    /**
     * Recognises an "L": a stroke down along the edge, then a stroke across the screen
     * (to the right from the left edge, to the left from the right edge).
     * Any other touch on the strip does nothing.
     */
    private inner class LGestureListener(
        private val left: Boolean,
        private val strip: EdgeStripView,
    ) : View.OnTouchListener {
        private val xs = FloatArray(600)
        private val ys = FloatArray(600)
        private var n = 0
        private var downAt = 0L

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    n = 0
                    downAt = e.eventTime
                    add(e.x, e.y)
                    strip.lit = true
                }
                MotionEvent.ACTION_MOVE -> {
                    // Coordinates are relative to the strip and keep coming even
                    // after the finger leaves it, until it is lifted.
                    for (h in 0 until e.historySize) add(e.getHistoricalX(h), e.getHistoricalY(h))
                    add(e.x, e.y)
                }
                MotionEvent.ACTION_UP -> {
                    add(e.x, e.y)
                    strip.lit = false
                    if (isL(e.eventTime - downAt)) {
                        v.performHapticFeedback(
                            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
                            else HapticFeedbackConstants.VIRTUAL_KEY
                        )
                        v.performClick()
                        openLookup()
                    }
                }
                MotionEvent.ACTION_CANCEL -> strip.lit = false
            }
            return true
        }

        private fun add(x: Float, y: Float) {
            if (n > 0 && abs(x - xs[n - 1]) < 2f && abs(y - ys[n - 1]) < 2f) return
            if (n < xs.size) n++
            xs[n - 1] = x
            ys[n - 1] = y
        }

        private fun isL(durationMs: Long) = LShape.matches(xs, ys, n, left, density, durationMs)
    }

    // ==========================================================================
    // Bubble (optional)
    // ==========================================================================

    private fun addBubble() {
        val d = density
        val size = (54 * d).toInt()
        val view = TextView(this).apply {
            text = "अ"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(getColor(R.color.bubble))
                setStroke((2 * d).toInt(), Color.WHITE)
            }
            alpha = 0.9f
            contentDescription = getString(R.string.bubble_description)
        }
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val savedX = Prefs.bubbleX(this@FloatingService)
            val savedY = Prefs.bubbleY(this@FloatingService)
            x = if (savedX >= 0) savedX.coerceAtMost(screenW - size) else screenW - size
            y = if (savedY >= 0) savedY.coerceAtMost(screenH - size) else screenH / 3
        }
        view.setOnTouchListener(BubbleTouch())
        show(view, params)
    }

    private fun snapToEdge(animate: Boolean = true) {
        val v = overlay ?: return
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val size = lp.width
        val targetX = if (lp.x + size / 2 < w / 2) 0 else w - size
        lp.y = lp.y.coerceIn(0, maxOf(0, h - size))
        Prefs.setBubblePos(this, targetX, lp.y)
        if (!animate) {
            lp.x = targetX
            try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
            return
        }
        ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 180
            addUpdateListener { a ->
                val current = overlay ?: return@addUpdateListener
                lp.x = a.animatedValue as Int
                try { wm.updateViewLayout(current, lp) } catch (_: Exception) { }
            }
            start()
        }
    }

    private inner class BubbleTouch : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var longPressed = false
        private val slop = ViewConfiguration.get(this@FloatingService).scaledTouchSlop

        private val longPress = Runnable {
            longPressed = true
            overlay?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            Prefs.setFloatingWanted(this@FloatingService, false)
            Toast.makeText(this@FloatingService, R.string.bubble_off_toast, Toast.LENGTH_LONG).show()
            shutdown()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    longPressed = false
                    v.alpha = 1f
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout() + 300L)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        v.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPress)
                    v.alpha = 0.9f
                    when {
                        longPressed -> Unit
                        dragging -> snapToEdge()
                        else -> {
                            v.performClick()
                            openLookup()
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    v.alpha = 0.9f
                    if (dragging) snapToEdge()
                }
            }
            return true
        }
    }
}

/**
 * The maths behind the L gesture, kept separate so it's easy to tune.
 * xs/ys: finger positions in pixels (first n entries), y grows downwards.
 * left = true: "L" (down, then right). left = false: mirrored (down, then left).
 */
object LShape {
    /** Each stroke must be at least this long (dp). */
    const val MIN_STROKE_DP = 48f
    /** How far a stroke may wander off its straight line (dp). */
    const val MAX_DRIFT_DP = 44f
    /** Slower than this doesn't count (ms). */
    const val MAX_DURATION_MS = 2500L

    fun matches(xs: FloatArray, ys: FloatArray, n: Int, left: Boolean, density: Float, durationMs: Long): Boolean {
        if (n < 4 || durationMs > MAX_DURATION_MS) return false
        val leg = MIN_STROKE_DP * density
        val drift = MAX_DRIFT_DP * density

        // The corner of the L is the point furthest "down and back toward the edge".
        var c = 0
        var best = Float.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val score = if (left) ys[i] - xs[i] else ys[i] + xs[i]
            if (score > best) {
                best = score
                c = i
            }
        }
        val down = ys[c] - ys[0]
        val across = if (left) xs[n - 1] - xs[c] else xs[c] - xs[n - 1]
        if (down < leg || across < leg) return false
        for (i in 0..c) if (abs(xs[i] - xs[0]) > drift) return false      // 1st stroke: straight down
        for (i in c until n) if (abs(ys[i] - ys[c]) > drift) return false // 2nd stroke: straight across
        return true
    }
}
