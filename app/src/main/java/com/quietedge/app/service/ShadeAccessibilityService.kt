package com.quietedge.app.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

/**
 * Ultra-lightweight optional helper solely for expanding the notification shade when the user
 * swipes down on the top guard bar. Registers zero event types and cannot inspect screen content.
 */
class ShadeAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Explicitly subscribe to 0 accessibility event types for zero CPU/memory overhead.
        serviceInfo = serviceInfo?.apply {
            eventTypes = 0
            flags = 0
            notificationTimeout = 0
        }
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty — eventTypes is 0.
    }

    override fun onInterrupt() {
        // No ongoing feedback to interrupt.
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<ShadeAccessibilityService>? = null

        fun isRunning(): Boolean = instanceRef?.get() != null

        fun expandNotifications(): Boolean {
            val service = instanceRef?.get() ?: return false
            return service.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        }
    }
}
