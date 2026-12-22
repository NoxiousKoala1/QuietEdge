package com.quietedge.app.xposed

/**
 * Self-hooked by [QuietEdgeHook] when LSPosed is active inside QuietEdge itself.
 * Must stay kept in ProGuard/R8 rules.
 */
object LspModuleStatus {
    @JvmStatic
    fun isActivated(): Boolean = false
}
