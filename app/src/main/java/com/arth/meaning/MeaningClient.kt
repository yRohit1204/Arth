package com.arth.meaning

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** An error with a message that is fine to show to the user as-is. */
class ArthException(val userMessage: String, val needsSettings: Boolean = false) :
    Exception(userMessage)

/** Gets a short meaning from Claude. Call [lookup] from a background thread. */
object MeaningClient {
    private const val ENDPOINT = "https://api.anthropic.com/v1/messages"

    private class HttpError(val code: Int, val body: String) : Exception("HTTP $code")

    fun lookup(ctx: Context, rawQuery: String): Meaning {
        val query = rawQuery.trim().take(400)
        val hinglish = Prefs.hinglish(ctx)
        val key = MeaningStore.key(query, hinglish)

        // Looked up before? Instant, free, offline.
        MeaningStore.get(ctx, key)?.let { return it }

        val apiKey = Prefs.apiKey(ctx)
        if (apiKey.isEmpty()) {
            throw ArthException(
                "Add your Claude API key in the Arth app once, then this works everywhere.",
                needsSettings = true
            )
        }

        val meaning = callWithFallback(ctx, apiKey, query, hinglish)
        MeaningStore.put(ctx, key, meaning)
        // Also save it under the corrected spelling, so "Recent" taps are instant.
        val corrected = MeaningStore.key(meaning.term, hinglish)
        if (corrected != key && meaning.term.isNotBlank()) MeaningStore.put(ctx, corrected, meaning)
        return meaning
    }

    private fun callWithFallback(ctx: Context, apiKey: String, query: String, hinglish: Boolean): Meaning {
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
        } catch (e: IOException) {
            throw ArthException("Couldn't reach Claude. Check your internet and try again.")
        }
    }

    private fun request(
        ctx: Context,
        apiKey: String,
        query: String,
        hinglish: Boolean,
        thinkingOff: Boolean,
    ): Meaning {
        val body = JSONObject()
            .put("model", Prefs.model(ctx))
            .put("max_tokens", if (thinkingOff) 700 else 2500)
            .put("system", Prompt.system(hinglish))
            .put("tools", JSONArray().put(Prompt.tool()))
            .put(
                "messages", JSONArray().put(
                    JSONObject().put("role", "user").put("content", Prompt.user(query))
                )
            )
        if (thinkingOff) body.put("thinking", JSONObject().put("type", "disabled"))

        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 40_000
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw HttpError(code, text)
            return parse(JSONObject(text), query)
        } finally {
            conn.disconnect()
        }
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
        // Fallback: the model wrote JSON (or plain words) as text instead of using the tool.
        val t = text.toString()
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
        throw ArthException("Claude sent an empty answer. Try again.")
    }

    private fun fill(m: Meaning, query: String): Meaning =
        if (m.term.isBlank()) m.copy(term = query) else m

    private fun friendly(ctx: Context, e: HttpError): ArthException {
        val apiMessage = try {
            JSONObject(e.body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when {
            e.code == 401 -> ArthException(
                "Your Claude API key isn't working. Paste it again in the Arth app.", needsSettings = true
            )
            e.code == 403 -> ArthException(
                "This API key isn't allowed to do that. Check it in the Claude Console.", needsSettings = true
            )
            e.code == 404 -> ArthException(
                "Model \"${Prefs.model(ctx)}\" wasn't found. Reset the model in Arth settings.",
                needsSettings = true
            )
            apiMessage.contains("credit", ignoreCase = true) -> ArthException(
                "Your Claude API credit is used up. Add credit in the Claude Console.", needsSettings = true
            )
            e.code == 429 -> ArthException("Too many lookups at once. Wait a few seconds and try again.")
            e.code == 529 || e.code >= 500 -> ArthException("Claude is busy right now. Try again in a moment.")
            apiMessage.isNotBlank() -> ArthException("Claude said: $apiMessage")
            else -> ArthException("Something went wrong (error ${e.code}). Try again.")
        }
    }
}

/** What we tell the model. Tuned for short, Indian-friendly answers. */
object Prompt {
    fun system(hinglish: Boolean): String {
        val script = if (hinglish) {
            "Write meaning_hi in English letters (Hinglish), the way people type Hindi on WhatsApp, e.g. \"kisi baat ko jaan-boojh kar taalna\"."
        } else {
            "Write meaning_hi in Devanagari script."
        }
        return """
You are Arth, a pocket dictionary for an Indian user. They just read or heard something they didn't understand on their phone: a word, phrase, idiom, slang, abbreviation, or a short line, in English, Hindi, or Hinglish (Hindi typed in English letters). Explain it the way a smart Indian friend would: short, clear, zero dictionary-speak.

Always answer by calling the give_meaning tool. Never reply with plain text.

Rules:
- meaning_en: everyday Indian English, one line, ideally under 12 words. Don't use the word itself to explain it. No phrases like "of or relating to".
- meaning_hi: the same meaning in simple spoken Hindi (bolchaal wali Hindi), not heavy shuddh Hindi. Use common English words where that's how people really talk. $script
- If a word has several meanings, give the most common one and mention one other important meaning in note.
- If the input is Hindi or Hinglish, meaning_en gives the English meaning and meaning_hi explains it simply in Hindi.
- Fix obvious spelling mistakes and put the corrected word or phrase in term.
- If the input is a question like "what does X mean" or "X ka matlab", explain X. If it is a full sentence, explain what the sentence means.
- example: one short, natural sentence from everyday Indian life that uses the term.
- similar: up to 3 simpler words or phrases with the same meaning; an empty list if none fit.
- note: only if it really helps, under 10 words (e.g. "informal", "rude, avoid at work", "Gen Z slang", "short for ...", "British usage"). Otherwise an empty string.
- For rude or offensive words, still explain them plainly and say so in note.
""".trim()
    }

    fun user(query: String): String = "Look this up: $query"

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
