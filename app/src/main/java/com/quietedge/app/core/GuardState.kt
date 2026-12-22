package com.quietedge.app.core

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import com.quietedge.app.data.GuardConfig
import com.quietedge.app.data.GuardPrefs
import com.quietedge.app.service.GuardService
import com.quietedge.app.service.GuardTileService
import com.quietedge.app.service.LockTileService
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Lightweight single-source state coordinator linking MainActivity, GuardService, and Quick Settings tiles.
 */
object GuardState {

    fun interface Listener {
        fun onConfigChanged(config: GuardConfig)
    }

    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    private var cachedConfig: GuardConfig? = null

    fun getConfig(context: Context): GuardConfig {
        val current = cachedConfig
        if (current != null) return current
        val loaded = GuardPrefs(context).load()
        cachedConfig = loaded
        return loaded
    }

    fun update(context: Context, transform: (GuardConfig) -> GuardConfig): GuardConfig {
        val appContext = context.applicationContext
        val prefs = GuardPrefs(appContext)
        val previous = getConfig(appContext)
        val updated = transform(previous).sanitized()
        cachedConfig = updated
        prefs.save(updated)

        // Ensure service starts only when needed, updates live when running, and stops immediately when idle.
        GuardService.sync(appContext, updated)

        // Update zero-event / window-switch subscription for optional accessibility helper.
        com.quietedge.app.service.ShadeAccessibilityService.syncEventSubscription(appContext, updated)

        // Request OS to refresh Quick Settings tiles smoothly.
        requestTileRefresh(appContext)

        // Notify in-process UI listeners.
        for (listener in listeners) {
            listener.onConfigChanged(updated)
        }
        return updated
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun requestTileRefresh(context: Context) {
        try {
            TileService.requestListeningState(
                context,
                ComponentName(context, GuardTileService::class.java)
            )
            TileService.requestListeningState(
                context,
                ComponentName(context, LockTileService::class.java)
            )
        } catch (_: Throwable) {
            // Safe no-op on OEMs restricting requestListeningState in certain states.
        }
    }
}
