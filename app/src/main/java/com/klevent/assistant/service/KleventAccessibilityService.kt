package com.klevent.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.klevent.assistant.model.ScrollDirection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Provides real screen automation capabilities when enabled by the user
 * in Android Accessibility Settings: tap by label, tap coordinates,
 * scroll/swipe gestures, text input, Back/Home/Recents/Notifications, and screenshot.
 */
class KleventAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active inspection is performed on demand when executing a task step.
    }

    override fun onInterrupt() {
        // Nothing continuous to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun performRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun performNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    fun performScreenshot(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
    }

    fun tapByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = query.trim().lowercase()
        val match = findNodeMatching(root) { node ->
            val t = node.text?.toString()?.lowercase().orEmpty()
            val cd = node.contentDescription?.toString()?.lowercase().orEmpty()
            t == needle || cd == needle
        } ?: findNodeMatching(root) { node ->
            val t = node.text?.toString()?.lowercase().orEmpty()
            val cd = node.contentDescription?.toString()?.lowercase().orEmpty()
            t.contains(needle) || cd.contains(needle)
        } ?: return false

        var clickable: AccessibilityNodeInfo? = match
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        return if (clickable != null) {
            clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } else {
            val rect = android.graphics.Rect()
            match.getBoundsInScreen(rect)
            dispatchTap(rect.exactCenterX(), rect.exactCenterY())
        }
    }

    fun tapAtPercent(xPercent: Int, yPercent: Int): Boolean {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * (xPercent.coerceIn(0, 100) / 100f)
        val y = dm.heightPixels * (yPercent.coerceIn(0, 100) / 100f)
        return dispatchTap(x, y)
    }

    fun scroll(direction: ScrollDirection): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val path = Path()
        when (direction) {
            ScrollDirection.DOWN -> {
                path.moveTo(w * 0.5f, h * 0.72f)
                path.lineTo(w * 0.5f, h * 0.28f)
            }
            ScrollDirection.UP -> {
                path.moveTo(w * 0.5f, h * 0.28f)
                path.lineTo(w * 0.5f, h * 0.72f)
            }
            ScrollDirection.RIGHT -> {
                path.moveTo(w * 0.80f, h * 0.5f)
                path.lineTo(w * 0.20f, h * 0.5f)
            }
            ScrollDirection.LEFT -> {
                path.moveTo(w * 0.20f, h * 0.5f)
                path.lineTo(w * 0.80f, h * 0.5f)
            }
        }
        return dispatchStroke(path, 320L)
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findNodeMatching(root) { it.isEditable && it.isFocused }
            ?: findNodeMatching(root) { it.isEditable }
            ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun dispatchTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return dispatchStroke(path, 60L)
    }

    private fun dispatchStroke(path: Path, durationMs: Long): Boolean {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok.set(true)
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                ok.set(false)
                latch.countDown()
            }
        }, null)
        if (!dispatched) return false
        latch.await(2500L, TimeUnit.MILLISECONDS)
        return ok.get()
    }

    private fun findNodeMatching(
        root: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        if (predicate(root)) return root
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            val found = findNodeMatching(child, predicate)
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        var instance: KleventAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
