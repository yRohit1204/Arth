package com.arth.meaning

import android.content.Context
import android.content.SharedPreferences

/** Small settings store (private to this app). */
object Prefs {
    const val GEMINI = "gemini"
    const val CLAUDE = "claude"

    const val DEFAULT_GEMINI_MODEL = "gemini-3.1-flash-lite"
    const val DEFAULT_CLAUDE_MODEL = "claude-haiku-5-5"

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("arth", Context.MODE_PRIVATE)

    /** Which AI answers lookups: Gemini (free key from Google AI Studio) or Claude (paid). */
    fun provider(ctx: Context): String =
        if (sp(ctx).getString("provider", GEMINI) == CLAUDE) CLAUDE else GEMINI
    fun setProvider(ctx: Context, value: String) =
        sp(ctx).edit().putString("provider", value).apply()

    // Keys and models are stored per provider, so switching back and forth keeps both.
    private fun keyName(provider: String) = if (provider == CLAUDE) "api_key" else "gemini_key"
    private fun modelName(provider: String) = if (provider == CLAUDE) "model" else "gemini_model"
    fun defaultModel(provider: String) = if (provider == CLAUDE) DEFAULT_CLAUDE_MODEL else DEFAULT_GEMINI_MODEL

    fun key(ctx: Context, provider: String = provider(ctx)): String =
        sp(ctx).getString(keyName(provider), "").orEmpty().trim()
    fun setKey(ctx: Context, provider: String, value: String) =
        sp(ctx).edit().putString(keyName(provider), value.trim()).apply()

    fun model(ctx: Context, provider: String = provider(ctx)): String =
        sp(ctx).getString(modelName(provider), "").orEmpty().trim()
            .removePrefix("models/")
            .ifEmpty { defaultModel(provider) }
    fun setModel(ctx: Context, provider: String, value: String) =
        sp(ctx).edit()
            .putString(modelName(provider), value.trim())
            .putBoolean("thinking_off_ok", true)
            .apply()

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
     * Claude only: we ask the model to skip "thinking" for speed. If a model
     * refuses that setting, we remember it and stop sending it.
     */
    fun thinkingOffOk(ctx: Context): Boolean = sp(ctx).getBoolean("thinking_off_ok", true)
    fun setThinkingOffOk(ctx: Context, value: Boolean) =
        sp(ctx).edit().putBoolean("thinking_off_ok", value).apply()

    /** Gemini only: false once Google rejected our JSON-output settings, so we send a plain request. */
    fun geminiJsonModeOk(ctx: Context): Boolean = sp(ctx).getBoolean("gemini_json_ok", true)
    fun setGeminiJsonModeOk(ctx: Context, value: Boolean) =
        sp(ctx).edit().putBoolean("gemini_json_ok", value).apply()
}
