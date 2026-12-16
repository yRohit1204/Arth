package com.arth.meaning

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

/** Puts the bubble back after the phone restarts (if it was on). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (Prefs.bubbleWanted(context) && Settings.canDrawOverlays(context)) {
            try {
                BubbleService.start(context)
            } catch (_: Exception) {
                // Some phones block starting services at boot. Opening Arth once fixes it.
            }
        }
    }
}
