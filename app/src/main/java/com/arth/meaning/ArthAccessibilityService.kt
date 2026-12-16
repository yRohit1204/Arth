package com.arth.meaning

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * The "special gesture". Android lets you trigger this from anywhere with the
 * accessibility shortcut: hold both volume keys, tap the accessibility button,
 * or (on gesture navigation) swipe up with two fingers.
 *
 * If you have selected a word on screen, Arth opens with that word's meaning.
 * Otherwise it opens the search box.
 *
 * Privacy: it only looks at text you have *selected*, keeps the last selection
 * in memory for 2 minutes, never stores or sends anything on its own, and
 * ignores password fields.
 */
class ArthAccessibilityService : AccessibilityService() {

    private var lastSelection: String? = null
    private var lastSelectionAt = 0L
    private var callback: AccessibilityButtonController.AccessibilityButtonCallback? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        val cb = object : AccessibilityButtonController.AccessibilityButtonCallback() {
            override fun onClicked(controller: AccessibilityButtonController) {
                onGesture()
            }
        }
        accessibilityButtonController.registerAccessibilityButtonCallback(cb)
        callback = cb
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) return
        if (event.isPassword) return
        val text = event.text.joinToString("")
        val from = event.fromIndex
        val to = event.toIndex
        if (from >= 0 && to > from && to <= text.length) {
            lastSelection = text.substring(from, to).trim()
            lastSelectionAt = SystemClock.uptimeMillis()
        } else if (from == to) {
            lastSelection = null   // selection cleared
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        callback?.let { accessibilityButtonController.unregisterAccessibilityButtonCallback(it) }
        callback = null
        super.onDestroy()
    }

    private fun onGesture() {
        var text = try {
            findSelectedText(rootInActiveWindow)
        } catch (_: Exception) {
            null
        }
        if (text.isNullOrBlank() && SystemClock.uptimeMillis() - lastSelectionAt < 2 * 60_000) {
            text = lastSelection
        }
        val intent = Intent(this, LookupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!text.isNullOrBlank()) intent.putExtra(LookupActivity.EXTRA_QUERY, text.take(300))
        startActivity(intent)
    }

    /** Walks the current screen looking for a node with selected text. */
    private fun findSelectedText(root: AccessibilityNodeInfo?): String? {
        if (root == null) return null
        val stack = java.util.ArrayDeque<AccessibilityNodeInfo>()
        stack.push(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 3000) {
            val node = stack.pop()
            visited++
            val t = node.text
            val s = node.textSelectionStart
            val e = node.textSelectionEnd
            if (t != null && !node.isPassword && s >= 0 && e > s && e <= t.length) {
                return t.subSequence(s, e).toString().trim()
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { stack.push(it) }
        }
        return null
    }
}
