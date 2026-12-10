package com.mutebi.isaacai

import java.util.Locale

/**
 * Small, offline spoken-language dictionary for common conversational and
 * non-native-English command forms. It only normalizes command intent text;
 * the original spoken words remain available for replies and task details.
 */
object SpokenLanguageDictionary {
    private val phraseReplacements = listOf(
        Regex("\\bwhats\\s+app\\b") to "whatsapp",
        Regex("\\bmeta\\s+trader\\s+(?:five|5)\\b") to "metatrader 5",
        Regex("\\bmeta\\s+trader\\b") to "metatrader",
        Regex("\\bisaac\\s+ai\\b") to "isaac-ai",
        Regex("\\bgo\\s+inside\\s+(whatsapp(?:\\s+business)?)\\b") to "open $1",
        Regex("\\benter\\s+(whatsapp(?:\\s+business)?)\\b") to "open $1",
        Regex("\\btake\\s+me\\s+to\\s+(whatsapp(?:\\s+business)?|settings|chrome|camera)\\b") to "open $1",
        Regex("\\bwhat\\s+did\\s+(?:he|she|they)\\s+say\\b") to "read message",
        Regex("\\bread\\s+(?:it\\s+)?for\\s+me\\b") to "read message",
        Regex("\\bopen\\s+me\\s+(whatsapp(?:\\s+business)?)\\b") to "open $1",
        Regex("\\bcheck\\s+my\\s+isaac\\s+app\\b") to "check isaac app",
        Regex("\\bcheck\\s+isaac\\s+for\\s+me\\b") to "check isaac app"
    )

    private val politePrefixes = listOf(
        Regex("^(?:please\\s+)?(?:can|could|would)\\s+you\\s+(?:please\\s+)?"),
        Regex("^(?:please\\s+)?i\\s+(?:want|need)\\s+you\\s+(?:to\\s+)?"),
        Regex("^(?:please\\s+)?i\\s+want\\s+to\\s+"),
        Regex("^(?:please\\s+)?go\\s+and\\s+"),
        Regex("^(?:please\\s+)?you\\s+(?:can\\s+|go\\s+and\\s+)?")
    )

    fun normalize(spoken: String): String {
        var value = spoken.lowercase(Locale.ROOT)
            .replace(Regex("[’‘]"), "'")
            .replace(Regex("[^\\p{L}\\p{N}' ]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        phraseReplacements.forEach { (pattern, replacement) ->
            value = pattern.replace(value, replacement)
        }
        repeat(2) {
            for (prefix in politePrefixes) value = value.replaceFirst(prefix, "")
        }
        value = value.replace(Regex("\\b(?:for me|please)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return value
    }
}
