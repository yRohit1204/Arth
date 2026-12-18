package com.arth.meaning

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One short, friendly explanation of a word or phrase. */
data class Meaning(
    val term: String,
    val kind: String,
    val partOfSpeech: String,
    val meaningEn: String,
    val meaningHi: String,
    val example: String,
    val similar: List<String>,
    val note: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("term", term)
        .put("kind", kind)
        .put("part_of_speech", partOfSpeech)
        .put("meaning_en", meaningEn)
        .put("meaning_hi", meaningHi)
        .put("example", example)
        .put("similar", JSONArray(similar))
        .put("note", note)

    /** Plain text for the Copy button. */
    fun shareText(): String = buildString {
        append(term)
        if (partOfSpeech.isNotBlank()) append(" (").append(partOfSpeech).append(")")
        if (meaningHi.isNotBlank()) append("\n").append(meaningHi)
        append("\n").append(meaningEn)
        if (similar.isNotEmpty()) append("\nSimilar: ").append(similar.joinToString(", "))
        if (example.isNotBlank()) append("\nE.g. ").append(example)
    }

    companion object {
        private fun JSONObject.str(key: String): String =
            if (isNull(key)) "" else optString(key).trim()

        fun fromJson(o: JSONObject): Meaning {
            val similar = mutableListOf<String>()
            val arr = o.optJSONArray("similar")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = if (arr.isNull(i)) "" else arr.optString(i).trim()
                    if (s.isNotEmpty() && similar.size < 3) similar.add(s)
                }
            }
            return Meaning(
                term = o.str("term"),
                kind = o.str("kind"),
                partOfSpeech = o.str("part_of_speech"),
                meaningEn = o.str("meaning_en"),
                meaningHi = o.str("meaning_hi"),
                example = o.str("example"),
                similar = similar,
                note = o.str("note"),
            )
        }
    }
}

/**
 * Remembers every lookup on the phone, so looking the same word up again is
 * instant, free and works offline. The newest entries double as "Recent".
 */
object MeaningStore {
    private const val MAX_ENTRIES = 500
    private val lock = Any()
    private var cache: LinkedHashMap<String, JSONObject>? = null

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "meanings.json")

    fun normalize(q: String): String =
        q.trim()
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim('"', '\'', '.', ',', '!', '?', ':', ';', '(', ')', '“', '”', '‘', '’')
            .trim()

    fun key(query: String, hinglish: Boolean): String =
        (if (hinglish) "r2:" else "d2:") + normalize(query)  // "2": simpler-meaning style

    private fun load(ctx: Context): LinkedHashMap<String, JSONObject> {
        cache?.let { return it }
        val map = LinkedHashMap<String, JSONObject>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val k = o.optString("k")
                    val v = o.optJSONObject("v") ?: continue
                    if (k.isNotEmpty()) map[k] = v
                }
            }
        } catch (_: Exception) {
            // A broken cache file is not worth crashing over; start fresh.
        }
        cache = map
        return map
    }

    private fun save(ctx: Context, map: LinkedHashMap<String, JSONObject>) {
        val arr = JSONArray()
        for ((k, v) in map) arr.put(JSONObject().put("k", k).put("v", v))
        try {
            file(ctx).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    /** Call from a background thread. */
    fun get(ctx: Context, key: String): Meaning? = synchronized(lock) {
        val map = load(ctx)
        val v = map.remove(key) ?: return null
        map[key] = v // move to the end = most recent
        save(ctx, map)
        Meaning.fromJson(v)
    }

    /** Call from a background thread. */
    fun put(ctx: Context, key: String, meaning: Meaning) = synchronized(lock) {
        val map = load(ctx)
        map.remove(key)
        map[key] = meaning.toJson()
        while (map.size > MAX_ENTRIES) map.remove(map.keys.first())
        save(ctx, map)
    }

    /** Newest first, one entry per word. Call from a background thread. */
    fun recent(ctx: Context, limit: Int): List<Meaning> = synchronized(lock) {
        val out = ArrayList<Meaning>()
        val seen = HashSet<String>()
        // Index loop on purpose: avoids Java 21's List.reversed(), missing on older phones.
        val all = ArrayList(load(ctx).values)
        for (i in all.size - 1 downTo 0) {
            val m = Meaning.fromJson(all[i])
            if (m.term.isNotBlank() && seen.add(normalize(m.term))) out.add(m)
            if (out.size >= limit) break
        }
        out
    }

    fun clear(ctx: Context) = synchronized(lock) {
        cache = LinkedHashMap()
        file(ctx).delete()
    }
}
