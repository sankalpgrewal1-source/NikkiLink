package com.nikkilink.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class NikkiAccessibilityService : AccessibilityService() {

    companion object {
        var instance: NikkiAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BridgeState.update { it.copy(accessibilityEnabled = true) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
        BridgeState.update { it.copy(accessibilityEnabled = false) }
    }

    fun performGlobalKey(action: String) {
        when (action) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "power_dialog" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        }
    }

    fun tapNormalized(xPct: Float, yPct: Float) {
        val dm = resources.displayMetrics
        val x = xPct.coerceIn(0.02f, 0.98f) * dm.widthPixels
        val y = yPct.coerceIn(0.02f, 0.98f) * dm.heightPixels
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun swipeNormalized(x1Pct: Float, y1Pct: Float, x2Pct: Float, y2Pct: Float) {
        val dm = resources.displayMetrics
        val x1 = x1Pct.coerceIn(0.02f, 0.98f) * dm.widthPixels
        val y1 = y1Pct.coerceIn(0.02f, 0.98f) * dm.heightPixels
        val x2 = x2Pct.coerceIn(0.02f, 0.98f) * dm.widthPixels
        val y2 = y2Pct.coerceIn(0.02f, 0.98f) * dm.heightPixels
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 220L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun typeIntoFocusedField(text: String) {
        val root = rootInActiveWindow ?: return
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditableNode(root)
        if (focused != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isFocusable) return node
        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }
}
