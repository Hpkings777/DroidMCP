package com.droidmcp.agent.service

import com.droidmcp.agent.domain.NotificationSnapshot

/**
 * Pure, deterministic smart notification rules:
 * - High-precision 6-digit OTP extraction (requires verification/code context so prices or zip codes
 *   are never erroneously copied to the clipboard)
 * - Compact unread notification digest for Voice Control & token-efficient MCP reads
 */
object NotificationSmartRules {

    private val OTP_CONTEXT_REGEX = Regex(
        pattern = """\b(otp|code|passcode|pin|verify|verification|verifying|login|log[\s-]?in|sign[\s-]?in|2fa|two[\s-]?factor|auth|authentication|security|confirm|confirmation|one[\s-]?time)\b""",
        option = RegexOption.IGNORE_CASE
    )

    private val SIX_DIGIT_REGEX = Regex("""(?<!\d)(\d{6})(?!\d)""")
    private val SPLIT_SIX_DIGIT_REGEX = Regex("""(?<!\d)(\d{3})[\s-](\d{3})(?!\d)""")
    private val EXCLUDED_PRICE_PREFIX = Regex("""[$€£¥₹]\s*\d{6}""")

    /**
     * Extracts a 6-digit OTP code from notification [title] + [text], or returns `null` when
     * the message does not clearly look like an authentication / verification code.
     */
    fun extractOtpCode(title: String, text: String): String? {
        val combined = listOf(title.trim(), text.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        if (combined.isBlank()) return null
        if (!OTP_CONTEXT_REGEX.containsMatchIn(combined)) return null
        if (EXCLUDED_PRICE_PREFIX.containsMatchIn(combined)) return null

        SIX_DIGIT_REGEX.find(combined)?.let { match ->
            return match.groupValues[1]
        }
        SPLIT_SIX_DIGIT_REGEX.find(combined)?.let { match ->
            return match.groupValues[1] + match.groupValues[2]
        }
        return null
    }

    /**
     * Produces a crisp, voice-friendly unread notification summary (ignoring ongoing system trays).
     */
    fun summarizeUnreadNotifications(
        notifications: List<NotificationSnapshot>,
        maxItems: Int = 5
    ): String {
        val unread = notifications.filter { !it.isOngoing && (it.title.isNotBlank() || it.text.isNotBlank()) }
        if (unread.isEmpty()) return "No unread notifications."

        val grouped = unread.groupBy { friendlyAppLabel(it.packageName) }
        val highlights = unread.take(maxItems).map { n ->
            val app = friendlyAppLabel(n.packageName)
            val headline = n.title.trim().take(36)
            val snippet = n.text.trim().replace('\n', ' ').take(64)
            when {
                headline.isNotBlank() && snippet.isNotBlank() -> "$app — $headline: $snippet"
                headline.isNotBlank() -> "$app — $headline"
                else -> "$app — $snippet"
            }
        }
        val header = "${unread.size} unread across ${grouped.size} app${if (grouped.size == 1) "" else "s"}"
        return "$header: ${highlights.joinToString(" • ")}"
    }

    private fun friendlyAppLabel(packageName: String): String {
        val lower = packageName.lowercase()
        return when {
            lower.contains("whatsapp") -> "WhatsApp"
            lower.contains("gmail") || lower.endsWith(".gm") -> "Gmail"
            lower.contains("messaging") || lower.contains("mms") -> "Messages"
            lower.contains("telegram") -> "Telegram"
            lower.contains("slack") -> "Slack"
            lower.contains("discord") -> "Discord"
            lower.contains("instagram") -> "Instagram"
            lower.contains("calendar") -> "Calendar"
            else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifBlank { "App" }
        }
    }
}
