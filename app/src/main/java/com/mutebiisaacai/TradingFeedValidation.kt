package com.mutebi.isaacai

/**
 * Strict validation for snapshots consumed by the read-only trading monitor.
 * This deliberately accepts DEMO EURUSD data only and rejects future timestamps.
 */
internal object TradingFeedValidation {
    fun isFreshDemoSnapshot(
        symbol: String,
        accountMode: String,
        bid: Double,
        ask: Double,
        timestampMs: Long,
        nowMs: Long,
        maxAgeMs: Long = 10_000L
    ): Boolean {
        if (symbol != "EURUSD" || accountMode != "DEMO") return false
        if (!bid.isFinite() || !ask.isFinite() || bid <= 0.0 || ask < bid) return false
        if (timestampMs <= 0L || nowMs <= 0L || maxAgeMs <= 0L) return false
        if (timestampMs > nowMs) return false
        return nowMs - timestampMs <= maxAgeMs
    }

    /**
     * Require a well-formed HTTPS bridge URL and a strong, whitespace-free
     * read-only token before allowing the settings to be saved or tested.
     */
    fun isValidBridgeConfiguration(url: String, token: String): Boolean {
        if (token.length !in 32..256 || token.any { it.isWhitespace() }) return false
        val parsed = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
        return parsed.scheme.equals("https", ignoreCase = true) &&
            !parsed.host.isNullOrBlank() &&
            parsed.rawUserInfo == null &&
            parsed.rawQuery == null &&
            parsed.rawFragment == null &&
            (parsed.path.isNullOrBlank() || parsed.path == "/")
    }

    /**
     * Accept only directional, internally consistent engine outputs.
     * NO TRADE must not carry scores that could be mistaken for an entry.
     */
    fun isValidSignal(label: String, buyScore: Int?, sellScore: Int?): Boolean {
        if (listOfNotNull(buyScore, sellScore).any { it !in 0..100 }) return false
        return when (label) {
            "BUY SETUP" -> buyScore != null && sellScore != null && buyScore > sellScore
            "SELL SETUP" -> buyScore != null && sellScore != null && sellScore > buyScore
            "NO TRADE" -> buyScore == null && sellScore == null
            else -> false
        }
    }
}
