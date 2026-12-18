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
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import kotlin.math.abs

/**
 * The floating "अ" bubble that opens Arth from any app.
 *
 *  - PARKING: a few seconds after you last touch it, the bubble turns into a slim
 *    pill-shaped handle hugging the nearest screen edge (left or right).
 *    Tap the handle to open Arth; drag it out to move it.
 *  - Tap: open Arth. Drag: move it; it snaps to the nearest edge.
 *  - Long-press: turn the bubble off.
 *
 * Android needs a (silent) notification to keep this running. Its "Look up"
 * button is another way to open Arth.
 */
class FloatingService : Service() {

    companion object {
        const val ACTION_STOP = "com.arth.meaning.STOP_FLOATING"
        private const val CHANNEL_ID = "floating"
        private const val NOTIFICATION_ID = 42
        private const val FALLBACK_CHANNEL_ID = "lookup"
        private const val FALLBACK_NOTIFICATION_ID = 43

        /** How long the bubble stays out before parking (ms). */
        private const val PARK_DELAY_MS = 2500L
        /** Bubble size (dp). */
        private const val BUBBLE_DP = 52
        /** Parked handle: the touch area (dp)... */
        private const val HANDLE_TOUCH_W_DP = 18
        private const val HANDLE_TOUCH_H_DP = 72
        /** ...and the visible pill inside it (dp). */
        private const val HANDLE_PILL_W_DP = 4.5f
        private const val HANDLE_PILL_H_DP = 56f
        private const val HANDLE_EDGE_GAP_DP = 3f

        private var instance: FloatingService? = null

        val isRunning: Boolean
            get() = instance?.let { it.bubble != null || it.hiddenForPopup } == true

        /** Starts the bubble, or makes a running one pick up changed settings. */
        fun start(ctx: Context) {
            if (!Settings.canDrawOverlays(ctx)) return
            ctx.startForegroundService(Intent(ctx, FloatingService::class.java))
        }

        fun stop() {
            instance?.shutdown()
        }

        /** Called by the meaning card so the bubble doesn't sit on top of it. */
        fun setPopupShowing(showing: Boolean) {
            instance?.onPopupShowing(showing)
        }

        /** The card opened, so the "tap to look up" fallback notification isn't needed. */
        fun cancelFallback(ctx: Context) {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(FALLBACK_NOTIFICATION_ID)
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var bubble: View? = null
    private var hiddenForPopup = false
    private var parked = false
    private var onLeft = false
    private var animator: ValueAnimator? = null
    private val main = Handler(Looper.getMainLooper())
    private val parkRunnable = Runnable { park() }

    private val density get() = resources.displayMetrics.density
    private val size get() = (BUBBLE_DP * density).toInt()
    private val handleW get() = (HANDLE_TOUCH_W_DP * density).toInt()
    private val handleH get() = (HANDLE_TOUCH_H_DP * density).toInt()
    private val bubbleView get() = bubble as? BubbleView
    private val screenW get() = resources.displayMetrics.widthPixels
    private val screenH get() = resources.displayMetrics.heightPixels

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
        try {
            startAsForeground()
        } catch (e: Exception) {
            // Android refused (e.g. restarted from the background). Stop quietly.
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            shutdown()
            return START_NOT_STICKY
        }
        if (bubble == null && !hiddenForPopup) addBubble()
        else if (bubble != null) scheduleParking()   // "auto-hide" setting may have changed
        return START_STICKY
    }

    override fun onDestroy() {
        removeBubble()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation: put it back on the same edge, inside the new screen size.
        if (bubble == null) return
        lp.y = lp.y.coerceIn(0, maxOf(0, screenH - lp.height))
        moveTo(edgeX(parked), animate = false)
    }

    private fun shutdown() {
        removeBubble()
        hiddenForPopup = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- Notification (Android requires one to keep the bubble running) ----------

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            // MIN = silent and folded away at the bottom of the notification shade.
            val ch = NotificationChannel(CHANNEL_ID, "Arth bubble", NotificationManager.IMPORTANCE_MIN)
            ch.description = "Keeps the Arth bubble ready"
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val lookUp = PendingIntent.getActivity(
            this, 2,
            Intent(this, LookupActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(LookupActivity.EXTRA_VIA_GESTURE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FloatingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_arth)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text_bubble))
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.notif_look_up), lookUp).build())
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.notif_turn_off), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---------- The bubble ----------

    private fun addBubble() {
        val view = BubbleView(this).apply {
            contentDescription = getString(R.string.bubble_description)
        }
        val savedX = Prefs.bubbleX(this)
        val savedY = Prefs.bubbleY(this)
        onLeft = savedX in 0 until screenW / 2
        lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            y = if (savedY >= 0) savedY.coerceAtMost(screenH - size) else screenH / 3
        }
        parked = false
        lp.x = edgeX(parked = false)
        view.setOnTouchListener(BubbleTouch())
        try {
            wm.addView(view, lp)
            bubble = view
            scheduleParking()
        } catch (e: Exception) {
            Toast.makeText(this, "Arth couldn't draw over other apps: ${e.message}", Toast.LENGTH_LONG).show()
            shutdown()
        }
    }

    private fun removeBubble() {
        main.removeCallbacks(parkRunnable)
        animator?.cancel()
        animator = null
        bubble?.let { v ->
            try {
                wm.removeViewImmediate(v)
            } catch (_: Exception) {
            }
        }
        bubble = null
    }

    private fun onPopupShowing(showing: Boolean) {
        if (showing) {
            if (bubble != null) {
                removeBubble()
                hiddenForPopup = true
            }
        } else if (hiddenForPopup) {
            hiddenForPopup = false
            if (Settings.canDrawOverlays(this)) addBubble()   // comes back out, then parks again
        }
    }

    // ---------- Parking ----------

    /** x position for the current edge and state (bubble or slim handle). */
    private fun edgeX(parked: Boolean): Int {
        val w = if (parked) handleW else size
        return if (onLeft) 0 else screenW - w
    }

    private fun scheduleParking() {
        main.removeCallbacks(parkRunnable)
        if (Prefs.autoPark(this)) main.postDelayed(parkRunnable, PARK_DELAY_MS)
        else if (parked) unpark()
    }

    /** Bubble -> slim handle on the edge (keeps the same vertical centre). */
    private fun park() {
        val v = bubbleView ?: return
        if (parked) return
        v.animate().alpha(0f).setDuration(120).withEndAction {
            if (bubble !== v) return@withEndAction
            parked = true
            val centreY = lp.y + lp.height / 2
            resize(handleW, handleH, edgeX(parked = true), centreY - handleH / 2)
            v.setParked(true, onLeft)
            v.animate().alpha(1f).setDuration(160).start()
        }.start()
    }

    /** Handle -> full bubble on the same edge. */
    private fun unpark() {
        val v = bubbleView ?: return
        if (!parked) return
        parked = false
        val centreY = lp.y + lp.height / 2
        resize(size, size, edgeX(parked = false), centreY - size / 2)
        v.setParked(false, onLeft)
        v.alpha = 1f
    }

    private fun resize(w: Int, h: Int, x: Int, y: Int) {
        val v = bubble ?: return
        animator?.cancel()
        lp.width = w
        lp.height = h
        lp.x = x
        lp.y = y.coerceIn(0, maxOf(0, screenH - h))
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
    }

    private fun moveTo(targetX: Int, animate: Boolean) {
        val v = bubble ?: return
        animator?.cancel()
        if (!animate) {
            lp.x = targetX
            try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
            return
        }
        animator = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 200
            addUpdateListener { a ->
                val current = bubble ?: return@addUpdateListener
                lp.x = a.animatedValue as Int
                try { wm.updateViewLayout(current, lp) } catch (_: Exception) { }
            }
            start()
        }
    }

    /** After a drag: stick to the nearer edge (left or right) and remember the spot. */
    private fun snapToNearestEdge() {
        onLeft = lp.x + size / 2 < screenW / 2
        lp.y = lp.y.coerceIn(0, maxOf(0, screenH - size))
        moveTo(edgeX(parked = false), animate = true)
        Prefs.setBubblePos(this, if (onLeft) 0 else screenW - size, lp.y)
        scheduleParking()
    }

    /**
     * Draws either the round "अ" bubble or, when parked, a slim rounded pill
     * hugging the screen edge.
     */
    private class BubbleView(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val accent = ctx.getColor(R.color.bubble)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * d
            color = Color.argb(230, 255, 255, 255)
        }
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 0, 0, 0) }
        private val letter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = 22f * d
        }
        private val rect = RectF()
        private var parked = false
        private var onLeft = false

        init {
            setLayerType(LAYER_TYPE_HARDWARE, null)
        }

        fun setParked(parked: Boolean, onLeft: Boolean) {
            this.parked = parked
            this.onLeft = onLeft
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (parked) {
                // Slim pill on the edge side of the touch area, with a soft outline.
                val pw = HANDLE_PILL_W_DP * d
                val ph = HANDLE_PILL_H_DP * d
                val gap = HANDLE_EDGE_GAP_DP * d
                val left = if (onLeft) gap else w - gap - pw
                val top = (h - ph) / 2
                rect.set(left - d, top - d, left + pw + d, top + ph + d)
                canvas.drawRoundRect(rect, pw, pw, shadow)
                rect.set(left, top, left + pw, top + ph)
                fill.alpha = 235
                canvas.drawRoundRect(rect, pw / 2, pw / 2, fill)
                return
            }
            // Round bubble: soft shadow, accent fill, thin white ring, the letter अ.
            val r = minOf(w, h) / 2 - 2 * d
            val cx = w / 2
            val cy = h / 2
            canvas.drawCircle(cx, cy + d, r + d, shadow)
            fill.alpha = 245
            canvas.drawCircle(cx, cy, r, fill)
            canvas.drawCircle(cx, cy, r - ring.strokeWidth / 2, ring)
            val fm = letter.fontMetrics
            canvas.drawText("अ", cx, cy - (fm.ascent + fm.descent) / 2, letter)
        }
    }

    // ---------- Opening Arth ----------

    private fun openLookup() {
        val askedAt = SystemClock.uptimeMillis()
        try {
            startActivity(
                Intent(this, LookupActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(LookupActivity.EXTRA_VIA_GESTURE, true)
            )
        } catch (_: Exception) {
        }
        // Some phones silently block apps from opening themselves. If the card didn't
        // appear, pop up a notification to tap instead.
        main.postDelayed({
            if (LookupActivity.lastShownAt < askedAt) showFallbackNotification()
        }, 1200)
    }

    private fun showFallbackNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(FALLBACK_CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(FALLBACK_CHANNEL_ID, "Tap to look up", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "Shown if your phone blocks Arth from opening by itself" }
            )
        }
        val open = PendingIntent.getActivity(
            this, 3,
            Intent(this, LookupActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(LookupActivity.EXTRA_VIA_GESTURE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, FALLBACK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_arth)
            .setContentTitle(getString(R.string.fallback_title))
            .setContentText(getString(R.string.fallback_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(15_000)
            .build()
        try {
            nm.notify(FALLBACK_NOTIFICATION_ID, n)
        } catch (_: Exception) {
        }
    }

    // ---------- Touch: tap / drag / long-press ----------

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
            bubble?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            Prefs.setFloatingWanted(this@FloatingService, false)
            Toast.makeText(this@FloatingService, R.string.bubble_off_toast, Toast.LENGTH_LONG).show()
            shutdown()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    main.removeCallbacks(parkRunnable)
                    animator?.cancel()
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    longPressed = false
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout() + 300L)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        v.removeCallbacks(longPress)
                        if (parked) {
                            // Pulled out of the edge: back to the full bubble, centred under the finger.
                            unpark()
                            lp.x = (e.rawX - size / 2).toInt()
                            lp.y = (e.rawY - size / 2).toInt()
                            try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
                            startX = lp.x - dx.toInt()
                            startY = lp.y - dy.toInt()
                        }
                    }
                    if (dragging) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPress)
                    when {
                        longPressed -> Unit
                        dragging -> {
                            v.alpha = 1f
                            snapToNearestEdge()
                        }
                        else -> {
                            // Tap (parked or not): open Arth straight away.
                            v.performClick()
                            openLookup()
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    v.alpha = 1f
                    if (dragging) snapToNearestEdge() else scheduleParking()
                }
            }
            return true
        }
    }
}
