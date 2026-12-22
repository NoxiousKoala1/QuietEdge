package com.quietedge.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import com.quietedge.app.core.AppVolumeBooster
import com.quietedge.app.core.GuardState
import com.quietedge.app.data.GuardConfig
import java.lang.ref.WeakReference

/**
 * Ultra-lightweight optional helper:
 * 1. Expands the notification shade on top guard bar swipe-down.
 * 2. When per-app volume boost is enabled with rules, listens ONLY to `TYPE_WINDOW_STATE_CHANGED`
 *    (window switch package name only — never reads screen content, zero polling).
 *    When per-app volume boost is off, `eventTypes = 0` (literally zero events dispatched).
 */
class ShadeAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        applyEventSubscription(GuardState.getConfig(this))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        AppVolumeBooster.onForegroundAppChanged(this, pkg)
    }

    override fun onInterrupt() {
        // No ongoing feedback to interrupt.
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        AppVolumeBooster.releaseAndRestore(this, restoreVolume = true)
        super.onDestroy()
    }

    private fun applyEventSubscription(config: GuardConfig) {
        val wantWindowSwitches = config.appBoostEnabled && config.appBoostRules.isNotEmpty()
        serviceInfo = serviceInfo?.apply {
            eventTypes = if (wantWindowSwitches) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            } else {
                0
            }
            flags = 0
            notificationTimeout = 0
        }
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<ShadeAccessibilityService>? = null

        fun isRunning(): Boolean = instanceRef?.get() != null

        fun expandNotifications(): Boolean {
            val service = instanceRef?.get() ?: return false
            return service.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        }

        fun syncEventSubscription(context: Context, config: GuardConfig) {
            val service = instanceRef?.get() ?: return
            service.applyEventSubscription(config)
            if (!config.appBoostEnabled || config.appBoostRules.isEmpty()) {
                AppVolumeBooster.releaseAndRestore(context, restoreVolume = true)
            }
        }
    }
}
