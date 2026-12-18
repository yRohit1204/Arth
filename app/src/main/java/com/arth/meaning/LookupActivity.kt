package com.arth.meaning

import android.app.Activity
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The floating meaning card. It's a see-through activity, so it sits on top of
 * whatever app you were using; tap outside the card or press Back to go back.
 *
 * Opened from: the text-selection menu ("Arth" or "Web search"), Share, the
 * bubble, the Quick Settings tile, the notification, or the home-screen shortcut.
 *
 * Opened with no text (bubble, tile, shortcut)? If you copied something in
 * the last 90 seconds, Arth looks that up straight away.
 *
 * Opened from the bubble: it pauses the video or music underneath
 * (resumed when the card closes) and starts voice input, so you can just say
 * the word you heard. 🎤 = English (India), long-press 🎤 = Hindi.
 */
class LookupActivity : Activity() {

    companion object {
        const val EXTRA_QUERY = "com.arth.meaning.QUERY"
        const val EXTRA_VIA_GESTURE = "com.arth.meaning.VIA_GESTURE"
        private const val REQ_VOICE = 7
        private val io = Executors.newSingleThreadExecutor()

        /** When the card last appeared (uptime ms); lets the gesture service notice a blocked launch. */
        @Volatile
        var lastShownAt = 0L
    }

    private val main = Handler(Looper.getMainLooper())

    private lateinit var root: FrameLayout
    private lateinit var card: LinearLayout
    private lateinit var input: EditText
    private lateinit var chipsScroll: HorizontalScrollView
    private lateinit var chips: LinearLayout
    private lateinit var loading: View
    private lateinit var errorBox: View
    private lateinit var errorText: TextView
    private lateinit var errorAction: Button
    private lateinit var result: View
    private lateinit var term: TextView

    private var current: Meaning? = null
    private var lastQuery = ""
    private var requestId = 0
    private var wantKeyboard = false
    private var tryClipboard = false
    private var listenWhenFocused = false
    private var waitingForVoice = false
    private var focusRequest: AudioFocusRequest? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lookup)

        root = view(R.id.root)
        card = view(R.id.card)
        input = view(R.id.input)
        chipsScroll = view(R.id.chipsScroll)
        chips = view(R.id.chips)
        loading = view(R.id.loading)
        errorBox = view(R.id.errorBox)
        errorText = view(R.id.errorText)
        errorAction = view(R.id.errorAction)
        result = view(R.id.result)
        term = view(R.id.term)

        applyInsets()

        root.setOnClickListener { finish() }   // tap outside the card = close
        card.setOnClickListener { }            // taps on the card stay on the card

        view<ImageButton>(R.id.searchBtn).setOnClickListener { search(input.text.toString()) }
        input.setSelectAllOnFocus(true)
        input.setOnEditorActionListener { _, actionId, event ->
            val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                search(input.text.toString())
                true
            } else {
                false
            }
        }
        view<ImageButton>(R.id.speakBtn).setOnClickListener { speak() }
        view<ImageButton>(R.id.copyBtn).setOnClickListener { copy() }
        view<ImageButton>(R.id.webBtn).setOnClickListener { searchWeb() }
        val mic = view<ImageButton>(R.id.micBtn)
        mic.setOnClickListener { startVoice("en-IN") }
        mic.setOnLongClickListener {
            startVoice("hi-IN")
            true
        }

        animateIn()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        lastShownAt = SystemClock.uptimeMillis()
        FloatingService.cancelFallback(this)
    }

    override fun onStart() {
        super.onStart()
        FloatingService.setPopupShowing(true)   // hide the bubble/strip while the card is open
    }

    override fun onStop() {
        super.onStop()
        FloatingService.setPopupShowing(false)
        // Leaving the card (Home, another app) closes it, like a real popup.
        // (Not while the voice-input screen is on top of it.)
        if (!isChangingConfigurations && !waitingForVoice) finish()
    }

    override fun onDestroy() {
        tts?.shutdown()
        tts = null
        resumeOtherAudio()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        // The clipboard can only be read while our window has focus (Android 10+).
        if (tryClipboard) {
            tryClipboard = false
            if (lookUpFreshClipboard()) {
                listenWhenFocused = false
                return
            }
        }
        if (listenWhenFocused) {
            listenWhenFocused = false
            startVoice("en-IN")
            return
        }
        if (result.visibility != View.VISIBLE && loading.visibility != View.VISIBLE) loadChips()
        if (wantKeyboard) {
            wantKeyboard = false
            showKeyboard()
        }
    }

    // ---------- Entry points ----------

    private fun handleIntent(i: Intent) {
        val viaGesture = i.getBooleanExtra(EXTRA_VIA_GESTURE, false)
        if (viaGesture && Prefs.pauseMedia(this)) pauseOtherAudio()

        val text = when (i.action) {
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND -> i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(SearchManager.QUERY)
            else -> i.getStringExtra(EXTRA_QUERY)
        }.orEmpty().trim()

        if (text.isEmpty() || looksLikeLink(text)) {
            if (text.isNotEmpty()) toast("That's a link. Type the word you heard instead.")
            tryClipboard = text.isEmpty()
            listenWhenFocused = text.isEmpty() && viaGesture && Prefs.autoListen(this)
            showIdle()
            return
        }
        input.setText(text)
        search(text)
    }

    private fun looksLikeLink(s: String): Boolean =
        !s.contains(' ') && (s.startsWith("http://") || s.startsWith("https://") || s.startsWith("www."))

    // ---------- Search ----------

    private fun search(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) {
            showKeyboard()
            return
        }
        lastQuery = q
        wantKeyboard = false
        hideKeyboard()
        val id = ++requestId
        showLoading()
        val app = applicationContext
        io.execute {
            val outcome: Any = try {
                MeaningClient.lookup(app, q)
            } catch (e: Exception) {
                e
            }
            main.post {
                if (isFinishing || isDestroyed || id != requestId) return@post
                when (outcome) {
                    is Meaning -> showMeaning(outcome)
                    is ArthException -> showError(outcome.userMessage, outcome.needsSettings)
                    is Exception -> showError(
                        "Something went wrong: ${outcome.message ?: outcome.javaClass.simpleName}",
                        needsSettings = false
                    )
                }
            }
        }
    }

    // ---------- Screen states ----------

    private fun showIdle() {
        loading.visibility = View.GONE
        errorBox.visibility = View.GONE
        result.visibility = View.GONE
        input.requestFocus()
        wantKeyboard = true
        if (hasWindowFocus()) {
            wantKeyboard = false
            showKeyboard()
        }
        loadChips()
    }

    private fun showLoading() {
        chipsScroll.visibility = View.GONE
        errorBox.visibility = View.GONE
        result.visibility = View.GONE
        loading.visibility = View.VISIBLE
    }

    private fun showError(message: String, needsSettings: Boolean) {
        loading.visibility = View.GONE
        result.visibility = View.GONE
        errorBox.visibility = View.VISIBLE
        errorText.text = message
        if (needsSettings) {
            errorAction.text = getString(R.string.open_settings)
            errorAction.setOnClickListener {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
        } else {
            errorAction.text = getString(R.string.try_again)
            errorAction.setOnClickListener { search(lastQuery) }
        }
    }

    private fun showMeaning(m: Meaning) {
        current = m
        loading.visibility = View.GONE
        errorBox.visibility = View.GONE
        chipsScroll.visibility = View.GONE
        result.visibility = View.VISIBLE

        // "procrastinate  · verb" (the type in a quieter colour)
        val kindLabel = listOf(
            m.partOfSpeech,
            m.kind.takeIf { it in setOf("idiom", "slang", "abbreviation", "phrase") }.orEmpty()
        ).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        val title = SpannableStringBuilder(m.term)
        if (kindLabel.isNotEmpty()) {
            val start = title.length
            title.append("  ·  ").append(kindLabel)
            title.setSpan(ForegroundColorSpan(getColor(R.color.hint)), start, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            title.setSpan(StyleSpan(android.graphics.Typeface.NORMAL), start, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        term.text = title

        // Hindi first (big), then English (smaller), then similar words, then an example.
        setText(R.id.meaningHi, m.meaningHi)
        setText(R.id.meaningEn, m.meaningEn)
        setText(R.id.example, m.example)
        setText(R.id.note, m.note)

        val similar = view<LinearLayout>(R.id.similarChips)
        similar.removeAllViews()
        for (w in m.similar) addChip(similar, w, strong = false) {
            input.setText(w)
            search(w)
        }
        view<View>(R.id.similarScroll).visibility = if (m.similar.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun setText(id: Int, value: String) {
        val v = view<TextView>(id)
        v.text = value
        v.visibility = if (value.isBlank()) View.GONE else View.VISIBLE
    }

    // ---------- Suggestion chips: Paste + recent words ----------

    private fun loadChips() {
        val pasteAvailable = clipboardHasText()
        val app = applicationContext
        io.execute {
            val recent = try {
                MeaningStore.recent(app, 8)
            } catch (_: Exception) {
                emptyList()
            }
            main.post {
                if (isFinishing || isDestroyed) return@post
                if (result.visibility == View.VISIBLE || loading.visibility == View.VISIBLE) return@post
                chips.removeAllViews()
                if (pasteAvailable) addChip(chips, getString(R.string.paste_chip), strong = true) { pasteAndSearch() }
                for (m in recent) addChip(chips, m.term, strong = false) {
                    input.setText(m.term)
                    search(m.term)
                }
                chipsScroll.visibility = if (chips.childCount > 0) View.VISIBLE else View.GONE
            }
        }
    }

    private fun addChip(target: LinearLayout, text: String, strong: Boolean, onClick: () -> Unit) {
        val d = resources.displayMetrics.density
        val chip = TextView(this).apply {
            this.text = text
            textSize = 14f
            maxLines = 1
            setTextColor(getColor(if (strong) R.color.accent else R.color.text_primary))
            setBackgroundResource(if (strong) R.drawable.bg_chip else R.drawable.bg_chip_plain)
            setPadding((14 * d).toInt(), (7 * d).toInt(), (14 * d).toInt(), (7 * d).toInt())
            setOnClickListener { onClick() }
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = (8 * d).toInt()
        target.addView(chip, lp)
    }

    private fun clipboardHasText(): Boolean = try {
        val cm = getSystemService(ClipboardManager::class.java)
        // Only checks the type, doesn't read the text (so no "pasted" toast).
        cm != null && cm.hasPrimaryClip() && cm.primaryClipDescription?.hasMimeType("text/*") == true
    } catch (_: Exception) {
        false
    }

    private fun pasteAndSearch() {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
            ?.toString()?.trim().orEmpty()
        if (text.isEmpty() || looksLikeLink(text)) {
            toast("Nothing useful in the clipboard")
            return
        }
        val q = text.take(300)
        input.setText(q)
        search(q)
    }

    /**
     * If something short was copied in the last 90 seconds (and not already looked up
     * this way), look it up at once: select → Copy → draw L = meaning, no typing.
     */
    private fun lookUpFreshClipboard(): Boolean = try {
        val cm = getSystemService(ClipboardManager::class.java)
        val desc = cm?.primaryClipDescription
        val stamp = desc?.timestamp ?: 0L
        val fresh = stamp > 0 && System.currentTimeMillis() - stamp in 0..90_000
        if (cm == null || desc == null || !desc.hasMimeType("text/*") || !fresh || stamp == Prefs.lastAutoClip(this)) {
            false
        } else {
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
                ?.toString()?.trim().orEmpty()
            val words = text.split(Regex("\\s+")).size
            if (text.isEmpty() || text.length > 120 || words > 12 || looksLikeLink(text)) {
                false
            } else {
                Prefs.setLastAutoClip(this, stamp)
                input.setText(text)
                search(text)
                true
            }
        }
    } catch (_: Exception) {
        false
    }

    // ---------- Voice input ----------

    /** Opens Android's voice typing; the word you say is looked up. */
    private fun startVoice(language: String) {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                getString(if (language.startsWith("hi")) R.string.voice_prompt_hi else R.string.voice_prompt)
            )
        try {
            hideKeyboard()
            waitingForVoice = true
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_VOICE)
        } catch (_: ActivityNotFoundException) {
            waitingForVoice = false
            toast("Voice typing isn't available on this phone. Type the word instead.")
            showKeyboard()
        }
    }

    @Deprecated("Platform callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VOICE) return
        waitingForVoice = false
        val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (resultCode == RESULT_OK && said.isNotEmpty()) {
            input.setText(said)
            search(said)
        } else {
            wantKeyboard = true   // cancelled: let them type instead
        }
    }

    // ---------- Pause / resume the video underneath ----------

    /**
     * Asks Android for audio focus "for a moment". YouTube and music apps pause,
     * and resume by themselves when we give it back (when the card closes).
     */
    private fun pauseOtherAudio() {
        if (focusRequest != null) return
        val am = getSystemService(AudioManager::class.java) ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener { }
            .build()
        if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focusRequest = req
    }

    private fun resumeOtherAudio() {
        val req = focusRequest ?: return
        getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req)
        focusRequest = null
    }

    /** For when you really wanted a web search: opens Google in the browser. */
    private fun searchWeb() {
        val q = current?.term?.ifBlank { null } ?: input.text.toString().trim().ifEmpty { lastQuery }
        if (q.isBlank()) return
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            finish()
        } catch (_: Exception) {
            toast("No browser found")
        }
    }

    // ---------- Pronounce + copy ----------

    private fun speak() {
        val m = current ?: return
        val engine = tts
        if (engine == null) {
            tts = TextToSpeech(applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) speakNow(m) else toast("Text-to-speech isn't available on this phone")
            }
        } else if (ttsReady) {
            speakNow(m)
        }
    }

    private fun speakNow(m: Meaning) {
        val engine = tts ?: return
        val isHindi = m.term.any { it in 'ऀ'..'ॿ' }
        val wanted = Locale.forLanguageTag(if (isHindi) "hi-IN" else "en-IN")
        val r = engine.setLanguage(wanted)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(if (isHindi) Locale.forLanguageTag("hi") else Locale.US)
        }
        engine.speak(m.term, TextToSpeech.QUEUE_FLUSH, null, "arth")
    }

    private fun copy() {
        val m = current ?: return
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Meaning", m.shareText()))
        if (Build.VERSION.SDK_INT < 33) toast("Copied")   // Android 13+ shows its own confirmation
    }

    // ---------- Window details ----------

    private fun applyInsets() {
        if (Build.VERSION.SDK_INT < 30) return   // older Android resizes for the keyboard by itself
        window.setDecorFitsSystemWindows(false)
        val top = root.paddingTop
        val side = root.paddingLeft
        val bottom = root.paddingBottom
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            // The card floats above the navigation bar and the keyboard.
            v.setPadding(bars.left + side, bars.top + top, bars.right + side, bottom + maxOf(bars.bottom, ime.bottom))
            WindowInsets.CONSUMED
        }
    }

    private fun animateIn() {
        val d = resources.displayMetrics.density
        card.alpha = 0f
        card.translationY = 48 * d
        card.animate().alpha(1f).translationY(0f).setDuration(170).start()
    }

    private fun showKeyboard() {
        input.requestFocus()
        input.post {
            getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
    }

    /** findViewById that fails loudly if the layout and the code ever disagree. */
    private fun <T : View> view(id: Int): T = checkNotNull(findViewById<T>(id)) { "View not found: $id" }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
