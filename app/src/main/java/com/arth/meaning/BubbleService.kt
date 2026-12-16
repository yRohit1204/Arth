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
import android.graphics.Color
import android.graphics.PixelFormat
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
 * The floating "अ" bubble that stays on top of every app.
 *  - Tap: open the meaning card (type or paste a word).
 *  - Drag: move it; it snaps to the nearest screen edge.
 *  - Long-press: turn the bubble off.
 */
class BubbleService : Service() {

    companion object {
        const val ACTION_STOP = "com.arth.meaning.STOP_BUBBLE"
        private const val CHANNEL_ID = "bubble"
        private const val NOTIFICATION_ID = 42

        private var instance: BubbleService? = null

        val isRunning: Boolean get() = instance?.bubble != null || instance?.hiddenForPopup == true

        fun start(ctx: Context) {
            if (!Settings.canDrawOverlays(ctx)) return
            ctx.startForegroundService(Intent(ctx, BubbleService::class.java))
        }

        fun stop() {
            instance?.shutdown()
        }

        /** Called by the meaning card so the bubble doesn't sit on top of it. */
        fun setPopupShowing(showing: Boolean) {
            instance?.onPopupShowing(showing)
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var bubble: View? = null
    private var hiddenForPopup = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setBubbleWanted(this, false)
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
        return START_STICKY
    }

    override fun onDestroy() {
        removeBubble()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (bubble != null) snapToEdge(animate = false)   // rotation: keep it on screen
    }

    private fun shutdown() {
        removeBubble()
        hiddenForPopup = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- Notification (Android requires one for an always-on bubble) ----------

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(CHANNEL_ID, "Floating bubble", NotificationManager.IMPORTANCE_LOW)
            ch.description = "Keeps the Arth bubble on screen"
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_arth)
            .setContentTitle(getString(R.string.bubble_notif_title))
            .setContentText(getString(R.string.bubble_notif_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.hide_bubble), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---------- The bubble ----------

    private fun addBubble() {
        val d = resources.displayMetrics.density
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
        lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val savedX = Prefs.bubbleX(this@BubbleService)
            val savedY = Prefs.bubbleY(this@BubbleService)
            x = if (savedX >= 0) savedX.coerceAtMost(screenW - size) else screenW - size
            y = if (savedY >= 0) savedY.coerceAtMost(screenH - size) else screenH / 3
        }

        view.setOnTouchListener(BubbleTouch())
        try {
            wm.addView(view, lp)
            bubble = view
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't show the bubble: ${e.message}", Toast.LENGTH_LONG).show()
            shutdown()
        }
    }

    private fun removeBubble() {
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
            if (Settings.canDrawOverlays(this)) addBubble()
        }
    }

    private fun openLookup() {
        try {
            startActivity(
                Intent(this, LookupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't open Arth: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun snapToEdge(animate: Boolean = true) {
        val v = bubble ?: return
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
                val current = bubble ?: return@addUpdateListener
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
        private val slop = ViewConfiguration.get(this@BubbleService).scaledTouchSlop

        private val longPress = Runnable {
            longPressed = true
            bubble?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            Prefs.setBubbleWanted(this@BubbleService, false)
            Toast.makeText(this@BubbleService, R.string.bubble_off_toast, Toast.LENGTH_LONG).show()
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
