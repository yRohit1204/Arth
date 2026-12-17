package com.arth.meaning

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Setup screen: API key, turning on the bubble / gesture / tile, settings, recent words. */
class MainActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var tryInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var keyStatus: TextView
    private lateinit var keyBody: TextView
    private lateinit var modelLabel: TextView
    private lateinit var floatingStatus: TextView
    private lateinit var floatingBtn: Button
    private lateinit var a11yStatus: TextView
    private lateinit var tileBtn: Button
    private lateinit var modelInput: EditText
    private lateinit var recentTitle: TextView
    private lateinit var recentList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tryInput = view(R.id.tryInput)
        keyInput = view(R.id.keyInput)
        keyStatus = view(R.id.keyStatus)
        keyBody = view(R.id.keyBody)
        modelLabel = view(R.id.modelLabel)
        floatingStatus = view(R.id.floatingStatus)
        floatingBtn = view(R.id.floatingBtn)
        a11yStatus = view(R.id.a11yStatus)
        tileBtn = view(R.id.tileBtn)
        modelInput = view(R.id.modelInput)
        recentTitle = view(R.id.recentTitle)
        recentList = view(R.id.recentList)

        // Try it
        view<ImageButton>(R.id.tryBtn).setOnClickListener { openLookup(tryInput.text.toString()) }
        tryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                openLookup(tryInput.text.toString())
                true
            } else {
                false
            }
        }

        // AI service: Gemini (free) or Claude (paid)
        val providerGroup = view<RadioGroup>(R.id.providerGroup)
        providerGroup.check(if (Prefs.provider(this) == Prefs.CLAUDE) R.id.providerClaude else R.id.providerGemini)
        providerGroup.setOnCheckedChangeListener { _, checkedId ->
            Prefs.setProvider(this, if (checkedId == R.id.providerClaude) Prefs.CLAUDE else Prefs.GEMINI)
            showProviderFields()
            refresh()
        }
        showProviderFields()

        view<Button>(R.id.saveKeyBtn).setOnClickListener {
            val key = keyInput.text.toString().trim()
            Prefs.setKey(this, Prefs.provider(this), key)
            hideKeyboard()
            toast(if (key.isEmpty()) "Key removed" else "Saved. You're ready!")
            refresh()
        }
        view<Button>(R.id.getKeyBtn).setOnClickListener {
            openUrl(
                if (Prefs.provider(this) == Prefs.CLAUDE) "https://console.anthropic.com/settings/keys"
                else "https://aistudio.google.com/apikey"
            )
        }

        // Open from anywhere: L gesture (left / right edge) or bubble
        val triggerGroup = view<RadioGroup>(R.id.triggerGroup)
        val shakeOptions = view<View>(R.id.shakeOptions)
        triggerGroup.check(
            when (Prefs.trigger(this)) {
                Prefs.TRIGGER_LEFT -> R.id.triggerLeft
                Prefs.TRIGGER_RIGHT -> R.id.triggerRight
                Prefs.TRIGGER_BUBBLE -> R.id.triggerBubble
                else -> R.id.triggerShake
            }
        )
        shakeOptions.visibility = if (Prefs.trigger(this) == Prefs.TRIGGER_SHAKE) View.VISIBLE else View.GONE
        triggerGroup.setOnCheckedChangeListener { _, checkedId ->
            val trigger = when (checkedId) {
                R.id.triggerLeft -> Prefs.TRIGGER_LEFT
                R.id.triggerRight -> Prefs.TRIGGER_RIGHT
                R.id.triggerBubble -> Prefs.TRIGGER_BUBBLE
                else -> Prefs.TRIGGER_SHAKE
            }
            Prefs.setTrigger(this, trigger)
            shakeOptions.visibility = if (trigger == Prefs.TRIGGER_SHAKE) View.VISIBLE else View.GONE
            if (FloatingService.isRunning) FloatingService.start(this) // switch over right away
            main.postDelayed({ refresh() }, 400)
        }

        val shakeGroup = view<RadioGroup>(R.id.shakeGroup)
        shakeGroup.check(
            when (Prefs.shakeSensitivity(this)) {
                "light" -> R.id.shakeLight
                "hard" -> R.id.shakeHard
                else -> R.id.shakeMedium
            }
        )
        shakeGroup.setOnCheckedChangeListener { _, checkedId ->
            Prefs.setShakeSensitivity(
                this,
                when (checkedId) {
                    R.id.shakeLight -> "light"
                    R.id.shakeHard -> "hard"
                    else -> "medium"
                }
            )
            if (FloatingService.isRunning) FloatingService.start(this)
        }

        val autoListen = view<Switch>(R.id.autoListenSwitch)
        autoListen.isChecked = Prefs.autoListen(this)
        autoListen.setOnCheckedChangeListener { _, checked -> Prefs.setAutoListen(this, checked) }
        val pauseMedia = view<Switch>(R.id.pauseMediaSwitch)
        pauseMedia.isChecked = Prefs.pauseMedia(this)
        pauseMedia.setOnCheckedChangeListener { _, checked -> Prefs.setPauseMedia(this, checked) }
        floatingBtn.setOnClickListener { onFloatingButton() }
        view<Button>(R.id.floatingAppInfoBtn).setOnClickListener { openAppInfo() }

        // Gesture
        view<Button>(R.id.a11yBtn).setOnClickListener {
            startActivitySafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        view<Button>(R.id.appInfoBtn).setOnClickListener { openAppInfo() }

        // Tile
        tileBtn.setOnClickListener { onTileButton() }

        // Settings
        val hinglishSwitch = view<Switch>(R.id.hinglishSwitch)
        hinglishSwitch.isChecked = Prefs.hinglish(this)
        hinglishSwitch.setOnCheckedChangeListener { _, checked -> Prefs.setHinglish(this, checked) }

        view<Button>(R.id.saveModelBtn).setOnClickListener {
            val provider = Prefs.provider(this)
            Prefs.setModel(this, provider, modelInput.text.toString()) // empty = default
            modelInput.setText(Prefs.model(this, provider))
            hideKeyboard()
            toast("Model saved")
        }
        view<Button>(R.id.clearBtn).setOnClickListener {
            val app = applicationContext
            io.execute {
                MeaningStore.clear(app)
                main.post {
                    toast("History cleared")
                    loadRecent()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the "Display over other apps" screen: turn it on if allowed now.
        if (Prefs.floatingWanted(this) && Settings.canDrawOverlays(this) && !FloatingService.isRunning) {
            FloatingService.start(this)
            main.postDelayed({ refresh() }, 400)
        }
        refresh()
    }

    /** Key box, hint, help text and model box follow the chosen AI service. */
    private fun showProviderFields() {
        val gemini = Prefs.provider(this) == Prefs.GEMINI
        keyInput.setText(Prefs.key(this))
        keyInput.hint = getString(if (gemini) R.string.key_hint_gemini else R.string.key_hint_claude)
        keyBody.text = getString(if (gemini) R.string.key_body_gemini else R.string.key_body_claude)
        modelLabel.text = getString(if (gemini) R.string.model_label_gemini else R.string.model_label_claude)
        modelInput.setText(Prefs.model(this))
    }

    private fun refresh() {
        val key = Prefs.key(this)
        keyStatus.text = if (key.isEmpty()) {
            getString(R.string.key_missing)
        } else {
            getString(R.string.key_saved, key.takeLast(4))
        }

        val canDraw = Settings.canDrawOverlays(this)
        val running = FloatingService.isRunning
        floatingStatus.text = getString(
            when {
                !canDraw -> R.string.floating_needs_permission
                running -> R.string.floating_on
                else -> R.string.floating_off
            }
        )
        floatingBtn.text = getString(
            when {
                !canDraw -> R.string.floating_btn_permission
                running -> R.string.floating_btn_off
                else -> R.string.floating_btn_on
            }
        )

        a11yStatus.text = getString(if (a11yEnabled()) R.string.a11y_on else R.string.a11y_off)
        tileBtn.text = getString(if (Build.VERSION.SDK_INT >= 33) R.string.tile_btn_add else R.string.tile_btn_how)

        loadRecent()
    }

    // ---------- L gesture / bubble ----------

    private fun onFloatingButton() {
        if (!Settings.canDrawOverlays(this)) {
            Prefs.setFloatingWanted(this, true)
            toast("Turn on \"Allow display over other apps\" for Arth, then come back")
            startActivitySafely(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        if (FloatingService.isRunning) {
            Prefs.setFloatingWanted(this, false)
            FloatingService.stop()
        } else {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                // Optional: lets the "Turn off" notification show. The gesture works either way.
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
            Prefs.setFloatingWanted(this, true)
            FloatingService.start(this)
        }
        main.postDelayed({ refresh() }, 400)
    }

    // ---------- Gesture (accessibility) ----------

    private fun a11yEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = ComponentName(this, ArthAccessibilityService::class.java)
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabled)
        while (splitter.hasNext()) {
            if (ComponentName.unflattenFromString(splitter.next()) == me) return true
        }
        return false
    }

    // ---------- Quick Settings tile ----------

    private fun onTileButton() {
        if (Build.VERSION.SDK_INT >= 33) {
            val sbm = getSystemService(StatusBarManager::class.java)
            if (sbm == null) {
                showTileHelp()
                return
            }
            sbm.requestAddTileService(
                ComponentName(this, ArthTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_tile),
                mainExecutor
            ) { result ->
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        toast("Tile added. Swipe down from the top to use it.")
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        toast("The tile is already in your Quick Settings.")
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                    else -> showTileHelp()
                }
            }
        } else {
            showTileHelp()
        }
    }

    private fun showTileHelp() {
        AlertDialog.Builder(this)
            .setTitle(R.string.tile_title)
            .setMessage(R.string.tile_help)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    // ---------- Recent words ----------

    private fun loadRecent() {
        val app = applicationContext
        io.execute {
            val items = try {
                MeaningStore.recent(app, 25)
            } catch (_: Exception) {
                emptyList()
            }
            main.post {
                if (isFinishing || isDestroyed) return@post
                recentList.removeAllViews()
                recentTitle.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
                for (m in items) recentList.addView(recentRow(m))
            }
        }
    }

    private fun recentRow(m: Meaning): View {
        val d = resources.displayMetrics.density
        val ripple = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
            setBackgroundResource(ripple.resourceId)
            isClickable = true
            setOnClickListener { openLookup(m.term) }
            addView(TextView(this@MainActivity).apply {
                text = m.term
                textSize = 16f
                setTextColor(getColor(R.color.text_primary))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            addView(TextView(this@MainActivity).apply {
                text = listOf(m.meaningEn, m.meaningHi).filter { it.isNotBlank() }.joinToString("  •  ")
                textSize = 14f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(getColor(R.color.text_secondary))
            })
        }
    }

    // ---------- Helpers ----------

    private fun openLookup(text: String) {
        val i = Intent(this, LookupActivity::class.java)
        if (text.isNotBlank()) i.putExtra(LookupActivity.EXTRA_QUERY, text.trim())
        startActivity(i)
    }

    private fun openAppInfo() = startActivitySafely(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    )

    private fun openUrl(url: String) = startActivitySafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun startActivitySafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Exception) {
            toast("Couldn't open that screen on this phone")
        }
    }

    private fun hideKeyboard() {
        val v = currentFocus ?: return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
        v.clearFocus()
    }

    /** findViewById that fails loudly if the layout and the code ever disagree. */
    private fun <T : View> view(id: Int): T = checkNotNull(findViewById<T>(id)) { "View not found: $id" }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
