package com.jarvis.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.data.JarvisStateBus
import com.jarvis.assistant.tools.SafetyGuard

/**
 * Accessibility-based screen inspection and gesture automation service.
 * Enforces SafetyGuard package blocking on every operation.
 */
class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        JarvisStateBus.update { it.copy(accessibilityEnabled = true) }
        JarvisStateBus.log("A11Y", "JarvisAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Event-driven updates kept minimal to conserve battery and respect user privacy.
    }

    override fun onInterrupt() {
        JarvisStateBus.log("A11Y", "JarvisAccessibilityService interrupted")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        JarvisStateBus.update { it.copy(accessibilityEnabled = false) }
        JarvisStateBus.log("A11Y", "JarvisAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        JarvisStateBus.update { it.copy(accessibilityEnabled = false) }
        super.onDestroy()
    }

    fun activePackageName(): String? {
        return rootInActiveWindow?.packageName?.toString()
    }

    fun inspectCurrentScreen(): JsonObject {
        val root = rootInActiveWindow ?: return errorJson("No active window available to inspect.")
        val pkg = root.packageName?.toString().orEmpty()
        if (SafetyGuard.isPackageBlocked(pkg)) {
            return errorJson("Blocked by safety policy: cannot inspect sensitive app ($pkg).")
        }

        val metrics = resources.displayMetrics
        val elements = JsonArray()
        val rect = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var inspected = 0

        while (queue.isNotEmpty() && elements.size() < MAX_INSPECT_NODES && inspected < 450) {
            val node = queue.removeFirst()
            inspected += 1

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val isInteresting = text.isNotEmpty() ||
                desc.isNotEmpty() ||
                node.isClickable ||
                node.isEditable ||
                node.isScrollable

            if (isInteresting) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    elements.add(JsonObject().apply {
                        if (text.isNotEmpty()) addProperty("text", text.take(120))
                        if (desc.isNotEmpty()) addProperty("desc", desc.take(120))
                        addProperty("class", node.className?.toString()?.substringAfterLast('.').orEmpty())
                        addProperty("cx", rect.centerX())
                        addProperty("cy", rect.centerY())
                        addProperty("bounds", "[${rect.left},${rect.top},${rect.right},${rect.bottom}]")
                        if (node.isClickable) addProperty("clickable", true)
                        if (node.isEditable) addProperty("editable", true)
                        if (node.isScrollable) addProperty("scrollable", true)
                    })
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        return JsonObject().apply {
            addProperty("status", "ok")
            addProperty("package", pkg)
            addProperty("screen_width", metrics.widthPixels)
            addProperty("screen_height", metrics.heightPixels)
            add("elements", elements)
        }
    }

    fun findLabelNear(x: Float, y: Float): String? {
        val root = rootInActiveWindow ?: return null
        val rect = Rect()
        val px = x.toInt()
        val py = y.toInt()
        var bestArea = Int.MAX_VALUE
        var bestLabel: String? = null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 300) {
            val node = queue.removeFirst()
            visited += 1
            node.getBoundsInScreen(rect)
            if (rect.contains(px, py)) {
                val label = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val area = rect.width() * rect.height()
                if (label != null && area in 1 until bestArea) {
                    bestArea = area
                    bestLabel = label
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return bestLabel
    }

    fun tapByText(query: String): JsonObject {
        val root = rootInActiveWindow ?: return errorJson("No active window.")
        val target = findNodeByText(root, query)
            ?: return errorJson("No visible element matching \"$query\".")

        val clickableNode = findClickableAncestor(target)
        if (clickableNode != null && clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return okJson("Tapped \"$query\"")
        }

        val rect = Rect()
        target.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) {
            return errorJson("Element \"$query\" has invalid screen bounds.")
        }
        return tapAtCoordinates(rect.centerX().toFloat(), rect.centerY().toFloat())
    }

    fun tapAtCoordinates(x: Float, y: Float): JsonObject {
        val metrics = resources.displayMetrics
        val cx = x.coerceIn(1f, (metrics.widthPixels - 1).coerceAtLeast(1).toFloat())
        val cy = y.coerceIn(1f, (metrics.heightPixels - 1).coerceAtLeast(1).toFloat())

        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(gesture, null, null)
        return if (dispatched) {
            okJson("Tapped at (${cx.toInt()}, ${cy.toInt()})")
        } else {
            errorJson("Gesture tap failed to dispatch.")
        }
    }

    fun typeIntoNode(text: String, targetLabel: String?): JsonObject {
        val root = rootInActiveWindow ?: return errorJson("No active window.")
        val pkg = root.packageName?.toString()
        if (SafetyGuard.isPackageBlocked(pkg)) {
            return errorJson("Blocked by safety policy: cannot type into sensitive app.")
        }

        val node = when {
            !targetLabel.isNullOrBlank() -> findEditableNodeByLabel(root, targetLabel)
                ?: findNodeByText(root, targetLabel)
            else -> root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findFirstEditable(root)
        } ?: return errorJson("No editable text field found.")

        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            okJson("Typed text into field")
        } else {
            errorJson("Could not set text in the target field.")
        }
    }

    fun scroll(direction: String): JsonObject {
        val root = rootInActiveWindow ?: return errorJson("No active window.")
        val scrollable = findFirstScrollable(root)
        if (scrollable != null) {
            val action = when (direction) {
                "down", "right" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                "up", "left" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> null
            }
            if (action != null && scrollable.performAction(action)) {
                return okJson("Scrolled $direction")
            }
        }

        // Gesture swipe fallback for custom Compose/WebView scrollers.
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val path = Path().apply {
            when (direction) {
                "down" -> {
                    moveTo(w * 0.5f, h * 0.72f)
                    lineTo(w * 0.5f, h * 0.28f)
                }
                "up" -> {
                    moveTo(w * 0.5f, h * 0.28f)
                    lineTo(w * 0.5f, h * 0.72f)
                }
                "right" -> {
                    moveTo(w * 0.80f, h * 0.5f)
                    lineTo(w * 0.20f, h * 0.5f)
                }
                "left" -> {
                    moveTo(w * 0.20f, h * 0.5f)
                    lineTo(w * 0.80f, h * 0.5f)
                }
                else -> return errorJson("Unsupported scroll direction: $direction")
            }
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 320L))
            .build()
        return if (dispatchGesture(gesture, null, null)) {
            okJson("Swiped $direction")
        } else {
            errorJson("Failed to scroll $direction.")
        }
    }

    fun pressSystemKey(key: String): JsonObject {
        if (key == "enter") {
            val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                return okJson("Pressed enter")
            }
            return errorJson("No focused input field accepted enter.")
        }

        val action = when (key) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> return errorJson("Unsupported key: $key")
        }
        return if (performGlobalAction(action)) {
            okJson("Pressed $key")
        } else {
            errorJson("Global action $key failed.")
        }
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val needle = query.trim().lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var partialMatch: AccessibilityNodeInfo? = null
        var visited = 0
        while (queue.isNotEmpty() && visited < 400) {
            val node = queue.removeFirst()
            visited += 1
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            if (text == needle || desc == needle) return node
            if (partialMatch == null && (text.contains(needle) || desc.contains(needle))) {
                partialMatch = node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return partialMatch
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 5) {
            if (current.isClickable) return current
            current = current.parent
            depth += 1
        }
        return null
    }

    private fun findEditableNodeByLabel(root: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        val needle = label.trim().lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable) {
                val text = node.text?.toString()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                val hint = node.hintText?.toString()?.lowercase().orEmpty()
                if (text.contains(needle) || desc.contains(needle) || hint.contains(needle)) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findFirstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun okJson(message: String): JsonObject = JsonObject().apply {
        addProperty("status", "ok")
        addProperty("message", message)
    }

    private fun errorJson(message: String): JsonObject = JsonObject().apply {
        addProperty("status", "error")
        addProperty("message", message)
    }

    companion object {
        private const val MAX_INSPECT_NODES = 80

        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        fun isServiceEnabled(context: Context): Boolean {
            if (instance != null) return true
            val expected = ComponentName(context, JarvisAccessibilityService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
