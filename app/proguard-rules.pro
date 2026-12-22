# Keep Android framework entry points automatically kept by R8/aapt2
-dontwarn kotlin.**

# Keep LSPosed / Xposed module entry point and self-activation check intact
-keep class com.quietedge.app.xposed.QuietEdgeHook { *; }
-keep class com.quietedge.app.xposed.LspModuleStatus {
    public static boolean isActivated();
}
-dontwarn de.robv.android.xposed.**
