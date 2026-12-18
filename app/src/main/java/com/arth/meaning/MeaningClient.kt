package com.arth.meaning

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** An error with a message that is fine to show to the user as-is. */
class ArthException(val userMessage: String, val needsSettings: Boolean = false) :
    Exception(userMessage)

/**
 * Gets a short meaning from Gemini (default, free key) or Claude.
 * Call [lookup] from a background thread.
 */
object MeaningClient {

    private class HttpError(val code: Int, val body: String) : Exception("HTTP $code") {
        /** The "message" from either API's error JSON, or "". */
        val apiMessage: String by lazy {
            try {
                JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
            } catch (_: Exception) {
                ""
            }
        }
    }

    fun lookup(ctx: Context, rawQuery: String): Meaning {
        val query = rawQuery.trim().take(400)
        val hinglish = Prefs.hinglish(ctx)
        val key = MeaningStore.key(query, hinglish)

        // Looked up before? Instant, free, offline.
        MeaningStore.get(ctx, key)?.let { return it }

        val provider = Prefs.provider(ctx)
        val apiKey = Prefs.key(ctx, provider)
        if (apiKey.isEmpty()) {
            throw ArthException(
                if (provider == Prefs.GEMINI) {
                    "Add your free Gemini key in the Arth app once, then this works everywhere."
                } else {
                    "Add your Claude API key in the Arth app once, then this works everywhere."
                },
                needsSettings = true
            )
        }

        val meaning = try {
            if (provider == Prefs.GEMINI) Gemini.lookup(ctx, apiKey, query, hinglish)
            else Claude.lookup(ctx, apiKey, query, hinglish)
        } catch (e: IOException) {
            throw ArthException("Couldn't reach the internet. Check your connection and try again.")
        }

        MeaningStore.put(ctx, key, meaning)
        // Also save it under the corrected spelling, so "Recent" taps are instant.
        val corrected = MeaningStore.key(meaning.term, hinglish)
        if (corrected != key && meaning.term.isNotBlank()) MeaningStore.put(ctx, corrected, meaning)
        return meaning
    }

    // ------------------------------------------------------------------
    // Gemini (Google AI Studio key)
    // ------------------------------------------------------------------

    private object Gemini {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"

        /** Tried in order if the chosen model doesn't exist (Google renames models over time). */
        private val FALLBACK_MODELS = listOf(
            Prefs.DEFAULT_GEMINI_MODEL,
            "gemini-flash-lite-latest",
            "gemini-2.5-flash-lite",
            "gemini-flash-latest",
        )

        fun lookup(ctx: Context, apiKey: String, query: String, hinglish: Boolean): Meaning {
            val chosen = Prefs.model(ctx, Prefs.GEMINI)
            val models = LinkedHashSet<String>().apply { add(chosen); addAll(FALLBACK_MODELS) }
            var lastError: HttpError? = null
            for (model in models) {
                try {
                    val m = withFormatFallback(ctx, apiKey, model, query, hinglish)
                    if (model != chosen) Prefs.setModel(ctx, Prefs.GEMINI, model) // remember what works
                    return m
                } catch (e: HttpError) {
                    if (isModelNotFound(e)) {
                        lastError = e
                        continue
                    }
                    throw friendly(e)
                }
            }
            throw friendly(lastError ?: HttpError(404, ""))
        }

        /** First try with JSON-output settings; if Google rejects them, send a plain request. */
        private fun withFormatFallback(
            ctx: Context, apiKey: String, model: String, query: String, hinglish: Boolean,
        ): Meaning {
            if (!Prefs.geminiJsonModeOk(ctx)) return request(apiKey, model, query, hinglish, structured = false)
            return try {
                request(apiKey, model, query, hinglish, structured = true)
            } catch (e: HttpError) {
                if (e.code == 400 && !isKeyProblem(e) && !isModelNotFound(e)) {
                    Prefs.setGeminiJsonModeOk(ctx, false)
                    request(apiKey, model, query, hinglish, structured = false)
                } else {
                    throw e
                }
            }
        }

        private fun request(
            apiKey: String, model: String, query: String, hinglish: Boolean, structured: Boolean,
        ): Meaning {
            val system = Prompt.system(hinglish, Prompt.Output.JSON)
            fun textParts(text: String) = JSONArray().put(JSONObject().put("text", text))

            val body = JSONObject()
            if (structured) {
                body.put("systemInstruction", JSONObject().put("parts", textParts(system)))
                body.put(
                    "contents", JSONArray().put(
                        JSONObject().put("role", "user").put("parts", textParts(Prompt.user(query)))
                    )
                )
                body.put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
            } else {
                // The simplest request every Gemini model accepts.
                body.put(
                    "contents", JSONArray().put(
                        JSONObject().put("parts", textParts(system + "\n\n" + Prompt.user(query)))
                    )
                )
            }

            val url = BASE + URLEncoder.encode(model, "UTF-8") + ":generateContent"
            val text = post(url, body, mapOf("x-goog-api-key" to apiKey))
            return parse(JSONObject(text), query)
        }

        private fun parse(resp: JSONObject, query: String): Meaning {
            val candidates = resp.optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) {
                val blocked = resp.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                throw ArthException(
                    if (blocked.isNotEmpty()) "Google's safety filter blocked this lookup."
                    else "Gemini sent an empty answer. Try again."
                )
            }
            val first = candidates.optJSONObject(0) ?: JSONObject()
            val parts = first.optJSONObject("content")?.optJSONArray("parts")
            val text = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    if (p.optBoolean("thought")) continue // skip the model's "thinking" notes
                    text.append(p.optString("text"))
                }
            }
            if (text.isBlank() && first.optString("finishReason") == "SAFETY") {
                throw ArthException("Google's safety filter blocked this lookup.")
            }
            return fromModelText(text.toString(), query, "Gemini")
        }

        private fun isKeyProblem(e: HttpError) =
            e.code == 401 || e.apiMessage.contains("API key", ignoreCase = true)

        private fun isModelNotFound(e: HttpError) =
            e.code == 404 ||
                (e.code == 400 && e.apiMessage.contains("model", ignoreCase = true) &&
                    e.apiMessage.contains("not found", ignoreCase = true))

        private fun friendly(e: HttpError): ArthException {
            val msg = e.apiMessage
            return when {
                isKeyProblem(e) -> ArthException(
                    "Your Gemini key isn't working. Copy it again from Google AI Studio and paste it in Arth.",
                    needsSettings = true
                )
                e.code == 403 -> ArthException(
                    "This key isn't allowed to use Gemini. Create a new key in Google AI Studio.",
                    needsSettings = true
                )
                isModelNotFound(e) -> ArthException(
                    "Google couldn't find that Gemini model. Clear the model box in Arth settings to reset it.",
                    needsSettings = true
                )
                e.code == 429 -> ArthException(
                    "Free Gemini limit reached for now. Wait a minute and try again. If it keeps happening, " +
                        "today's free quota is used up; it resets at midnight US Pacific time (early afternoon in India)."
                )
                msg.contains("location", ignoreCase = true) -> ArthException(
                    "Google says the Gemini API isn't available where you are right now."
                )
                e.code >= 500 -> ArthException("Gemini is busy right now. Try again in a moment.")
                msg.isNotBlank() -> ArthException("Gemini said: $msg")
                else -> ArthException("Something went wrong (error ${e.code}). Try again.")
            }
        }
    }

    // ------------------------------------------------------------------
    // Claude (Anthropic API key, paid)
    // ------------------------------------------------------------------

    private object Claude {
        private const val ENDPOINT = "https://api.anthropic.com/v1/messages"

        fun lookup(ctx: Context, apiKey: String, query: String, hinglish: Boolean): Meaning {
            val thinkingOff = Prefs.thinkingOffOk(ctx)
            try {
                return try {
                    request(ctx, apiKey, query, hinglish, thinkingOff)
                } catch (e: HttpError) {
                    // Some models don't accept "thinking: disabled". Retry once without it.
                    if (thinkingOff && e.code == 400 && e.body.contains("thinking", ignoreCase = true)) {
                        Prefs.setThinkingOffOk(ctx, false)
                        request(ctx, apiKey, query, hinglish, false)
                    } else {
                        throw e
                    }
                }
            } catch (e: HttpError) {
                throw friendly(ctx, e)
            }
        }

        private fun request(
            ctx: Context, apiKey: String, query: String, hinglish: Boolean, thinkingOff: Boolean,
        ): Meaning {
            val body = JSONObject()
                .put("model", Prefs.model(ctx, Prefs.CLAUDE))
                .put("max_tokens", if (thinkingOff) 700 else 2500)
                .put("system", Prompt.system(hinglish, Prompt.Output.TOOL))
                .put("tools", JSONArray().put(Prompt.tool()))
                .put(
                    "messages", JSONArray().put(
                        JSONObject().put("role", "user").put("content", Prompt.user(query))
                    )
                )
            if (thinkingOff) body.put("thinking", JSONObject().put("type", "disabled"))

            val text = post(
                ENDPOINT, body,
                mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01")
            )
            return parse(JSONObject(text), query)
        }

        private fun parse(resp: JSONObject, query: String): Meaning {
            val content = resp.optJSONArray("content") ?: JSONArray()
            val text = StringBuilder()
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                when (block.optString("type")) {
                    "tool_use" -> {
                        val input = block.optJSONObject("input")
                        if (input != null) {
                            val m = Meaning.fromJson(input)
                            if (m.meaningEn.isNotBlank()) return fill(m, query)
                        }
                    }
                    "text" -> text.append(block.optString("text"))
                }
            }
            return fromModelText(text.toString(), query, "Claude")
        }

        private fun friendly(ctx: Context, e: HttpError): ArthException {
            val msg = e.apiMessage
            return when {
                e.code == 401 -> ArthException(
                    "Your Claude API key isn't working. Paste it again in the Arth app.", needsSettings = true
                )
                e.code == 403 -> ArthException(
                    "This API key isn't allowed to do that. Check it in the Claude Console.", needsSettings = true
                )
                e.code == 404 -> ArthException(
                    "Model \"${Prefs.model(ctx, Prefs.CLAUDE)}\" wasn't found. Reset the model in Arth settings.",
                    needsSettings = true
                )
                msg.contains("credit", ignoreCase = true) -> ArthException(
                    "Your Claude API credit is used up. Add credit in the Claude Console.", needsSettings = true
                )
                e.code == 429 -> ArthException("Too many lookups at once. Wait a few seconds and try again.")
                e.code == 529 || e.code >= 500 -> ArthException("Claude is busy right now. Try again in a moment.")
                msg.isNotBlank() -> ArthException("Claude said: $msg")
                else -> ArthException("Something went wrong (error ${e.code}). Try again.")
            }
        }
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    /** POSTs JSON and returns the response body; throws [HttpError] for non-2xx answers. */
    private fun post(url: String, body: JSONObject, headers: Map<String, String>): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 40_000
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw HttpError(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }

    /** Pulls our JSON object out of the model's text (tolerates ```json fences and stray words). */
    private fun fromModelText(t: String, query: String, who: String): Meaning {
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        if (start >= 0 && end > start) {
            try {
                val m = Meaning.fromJson(JSONObject(t.substring(start, end + 1)))
                if (m.meaningEn.isNotBlank()) return fill(m, query)
            } catch (_: Exception) {
            }
        }
        if (t.isNotBlank()) {
            return Meaning(query, "", "", t.trim().take(400), "", "", emptyList(), "")
        }
        throw ArthException("$who sent an empty answer. Try again.")
    }

    private fun fill(m: Meaning, query: String): Meaning =
        if (m.term.isBlank()) m.copy(term = query) else m
}

/** What we tell the model. Tuned for short, Indian-friendly answers. */
object Prompt {
    enum class Output { TOOL, JSON }

    fun system(hinglish: Boolean, output: Output): String {
        val script = if (hinglish) {
            "Write meaning_hi in English letters (Hinglish), the way people type Hindi on WhatsApp, e.g. \"kisi baat ko jaan-boojh kar taalna\"."
        } else {
            "Write meaning_hi in Devanagari script."
        }
        val format = when (output) {
            Output.TOOL -> "Always answer by calling the give_meaning tool. Never reply with plain text."
            Output.JSON -> """
Reply with only one JSON object (no markdown, no extra text) with exactly these keys:
{"term": "", "kind": "word|phrase|idiom|slang|abbreviation|name|sentence|other", "part_of_speech": "", "meaning_en": "", "meaning_hi": "", "example": "", "similar": [], "note": ""}
""".trim()
        }
        return """
You are Arth, a pocket dictionary for an Indian user. They just read or heard something they didn't understand on their phone: a word, phrase, idiom, slang, abbreviation, or a short line, in English, Hindi, or Hinglish (Hindi typed in English letters). Explain it so simply that a 12-year-old in India would get it at once, like a friend explaining it in one breath.

$format

Rules:
- term: the word or phrase being explained, with spelling corrected.
- meaning_hi (most important, shown first): the meaning in plain, everyday spoken Hindi, the way people actually talk at home. Use the simplest common words; common English words are fine if that's how people really say it (e.g. "kaam ko baar-baar delay karna" style). Never use heavy or bookish (shuddh/Sanskrit) Hindi. One short line, ideally under 10 words. $script
- meaning_en: the same meaning in very simple English, using only common, everyday words (no word harder than the one being explained). One short line, ideally under 10 words. Don't use the word itself to explain it. No dictionary phrases like "of or relating to" or "the act of".
- part_of_speech: noun, verb, adjective, adverb, etc. Empty for phrases and sentences.
- If a word has several meanings, give only the most common one; mention one other important meaning in note.
- If the input is Hindi or Hinglish, still give meaning_hi (a simpler Hindi explanation) and meaning_en (its English meaning).
- If the input is a question like "what does X mean" or "X ka matlab", explain X. If it is a full sentence, explain what the sentence means.
- similar: up to 3 simpler, more common English words or short phrases with the same meaning; an empty list if none fit.
- example: one short, natural English sentence from everyday Indian life that uses the term (under 12 words).
- note: only if it really helps, under 8 words (e.g. "informal", "rude, avoid at work", "Gen Z slang", "short for ...", "British usage"). Otherwise an empty string.
- For rude or offensive words, still explain them plainly and say so in note.
""".trim()
    }

    fun user(query: String): String = "Look this up: $query"

    /** Claude tool definition (Claude returns the answer as this tool's input). */
    fun tool(): JSONObject {
        fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
        val props = JSONObject()
            .put("term", str("The word or phrase being explained, spelling corrected"))
            .put(
                "kind", JSONObject()
                    .put("type", "string")
                    .put(
                        "enum", JSONArray(
                            listOf("word", "phrase", "idiom", "slang", "abbreviation", "name", "sentence", "other")
                        )
                    )
            )
            .put("part_of_speech", str("noun, verb, adjective, adverb, etc. Empty string for phrases and sentences"))
            .put("meaning_en", str("Short meaning in everyday Indian English"))
            .put("meaning_hi", str("Short meaning in simple spoken Hindi"))
            .put("example", str("One short, natural example sentence"))
            .put(
                "similar", JSONObject()
                    .put("type", "array")
                    .put("items", JSONObject().put("type", "string"))
                    .put("description", "Up to 3 simpler words with the same meaning")
            )
            .put("note", str("Optional short usage note, or an empty string"))
        val schema = JSONObject()
            .put("type", "object")
            .put("properties", props)
            .put(
                "required", JSONArray(
                    listOf("term", "kind", "part_of_speech", "meaning_en", "meaning_hi", "example", "similar", "note")
                )
            )
        return JSONObject()
            .put("name", "give_meaning")
            .put("description", "Show the user the meaning of what they looked up.")
            .put("input_schema", schema)
    }
}
