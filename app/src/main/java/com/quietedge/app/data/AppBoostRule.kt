package com.quietedge.app.data

/**
 * Per-app automatic volume boost rule.
 *
 * When [packageName] enters the foreground, QuietEdge saves the user's current media volume,
 * applies [targetVolume] (if >= 0) and optional [loudnessGainMb] via LoudnessEnhancer(0),
 * and restores the previous media volume when switching away.
 */
data class AppBoostRule(
    val packageName: String,
    val label: String,
    val targetVolume: Int = -1,
    val loudnessGainMb: Int = DEFAULT_GAIN_MB
) {
    fun sanitized(): AppBoostRule = copy(
        packageName = packageName.trim(),
        label = label.trim().ifEmpty { packageName.trim() },
        targetVolume = targetVolume.coerceAtLeast(-1),
        loudnessGainMb = loudnessGainMb.coerceIn(0, MAX_GAIN_MB)
    )

    companion object {
        const val MAX_GAIN_MB = 1200 // +12 dB safe ceiling to prevent severe clipping
        const val DEFAULT_GAIN_MB = 400 // +4 dB gentle default boost
    }
}

/**
 * Pure Kotlin serializer/parser for [AppBoostRule] list (zero dependencies, fully unit-testable).
 */
object AppBoostRuleCodec {

    private const val ROW_SEP = "\n"
    private const val COL_SEP = "\t"

    fun encode(rules: List<AppBoostRule>): String {
        if (rules.isEmpty()) return ""
        return rules.joinToString(ROW_SEP) { raw ->
            val r = raw.sanitized()
            listOf(
                escape(r.packageName),
                escape(r.label),
                r.targetVolume.toString(),
                r.loudnessGainMb.toString()
            ).joinToString(COL_SEP)
        }
    }

    fun decode(encoded: String): List<AppBoostRule> {
        if (encoded.isBlank()) return emptyList()
        val result = ArrayList<AppBoostRule>()
        for (line in encoded.split(ROW_SEP)) {
            if (line.isBlank()) continue
            val parts = line.split(COL_SEP)
            if (parts.size < 4) continue
            val pkg = unescape(parts[0]).trim()
            if (pkg.isEmpty()) continue
            val label = unescape(parts[1])
            val targetVol = parts[2].toIntOrNull() ?: -1
            val gainMb = parts[3].toIntOrNull() ?: 0
            result.add(
                AppBoostRule(
                    packageName = pkg,
                    label = label,
                    targetVolume = targetVol,
                    loudnessGainMb = gainMb
                ).sanitized()
            )
        }
        return result
    }

    /**
     * Packages whose transient window events (notification shade, volume panel, our own UI)
     * should not reset the active boosted app state.
     */
    fun shouldIgnoreTransientPackage(packageName: String, selfPackage: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return true
        return pkg == selfPackage ||
            pkg == "android" ||
            pkg == "com.android.systemui" ||
            pkg.startsWith("com.android.inputmethod") ||
            pkg.contains("inputmethod") ||
            pkg.contains("keyboard")
    }

    private fun escape(s: String): String =
        s.replace("\\", "\\\\")
            .replace("\n", "\\n")
            .replace("\t", "\\t")

    private fun unescape(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> out.append('\\')
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(ch)
                i += 1
            }
        }
        return out.toString()
    }
}
