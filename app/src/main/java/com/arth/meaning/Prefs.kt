package com.arth.meaning

import android.content.Context
import android.content.SharedPreferences

/** Small settings store (private to this app). */
object Prefs {
    const val DEFAULT_MODEL = "claude-haiku-5-5"

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("arth", Context.MODE_PRIVATE)

    fun apiKey(ctx: Context): String = sp(ctx).getString("api_key", "").orEmpty().trim()
    fun setApiKey(ctx: Context, value: String) =
        sp(ctx).edit().putString("api_key", value.trim()).apply()

    fun model(ctx: Context): String =
        sp(ctx).getString("model", DEFAULT_MODEL).orEmpty().trim().ifEmpty { DEFAULT_MODEL }
    fun setModel(ctx: Context, value: String) =
        sp(ctx).edit().putString("model", value.trim()).putBoolean("thinking_off_ok", true).apply()

    /** true = Hindi meaning in English letters (Hinglish), false = Devanagari. */
    fun hinglish(ctx: Context): Boolean = sp(ctx).getBoolean("hinglish", false)
    fun setHinglish(ctx: Context, value: Boolean) =
        sp(ctx).edit().putBoolean("hinglish", value).apply()

    /** Whether the user wants the floating bubble on (restored after reboot). */
    fun bubbleWanted(ctx: Context): Boolean = sp(ctx).getBoolean("bubble_wanted", false)
    fun setBubbleWanted(ctx: Context, value: Boolean) =
        sp(ctx).edit().putBoolean("bubble_wanted", value).apply()

    fun bubbleX(ctx: Context): Int = sp(ctx).getInt("bubble_x", -1)
    fun bubbleY(ctx: Context): Int = sp(ctx).getInt("bubble_y", -1)
    fun setBubblePos(ctx: Context, x: Int, y: Int) =
        sp(ctx).edit().putInt("bubble_x", x).putInt("bubble_y", y).apply()

    /**
     * We ask the model to skip "thinking" for speed. If a model refuses that
     * setting, we remember it and stop sending it.
     */
    fun thinkingOffOk(ctx: Context): Boolean = sp(ctx).getBoolean("thinking_off_ok", true)
    fun setThinkingOffOk(ctx: Context, value: Boolean) =
        sp(ctx).edit().putBoolean("thinking_off_ok", value).apply()
}
