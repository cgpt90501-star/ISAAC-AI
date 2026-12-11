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
