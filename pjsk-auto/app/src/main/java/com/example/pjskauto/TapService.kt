// Kotlin, TapService.kt, AccessibilityService, gesture injection
package com.example.pjskauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PointF
import android.view.accessibility.AccessibilityEvent

class TapService : AccessibilityService() {
    companion object { @Volatile var instance: TapService? = null }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    // One GestureDescription per call: a new dispatchGesture can cancel one still in flight,
    // so every lane hit in a frame goes out as simultaneous strokes in a single gesture.
    fun tap(points: List<PointF>, ms: Long) {
        if (points.isEmpty()) return
        val b = GestureDescription.Builder()
        for (p in points.take(GestureDescription.getMaxStrokeCount())) {
            val path = Path().apply { moveTo(p.x, p.y) }
            b.addStroke(GestureDescription.StrokeDescription(path, 0, ms))
        }
        dispatchGesture(b.build(), null, null)
    }
}
