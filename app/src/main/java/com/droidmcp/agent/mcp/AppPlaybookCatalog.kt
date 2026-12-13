package com.droidmcp.agent.mcp

/**
 * Dynamic foreground App Playbooks: concise, high-signal UI navigation hints for the most common
 * daily-driver Android apps. Injected lazily ONLY when the matching app is currently in foreground
 * so prompts stay lean and token-efficient.
 */
object AppPlaybookCatalog {

    data class AppPlaybook(
        val packageName: String,
        val appName: String,
        val hints: List<String>
    )

    private val playbooks: Map<String, AppPlaybook> = listOf(
        AppPlaybook(
            packageName = "com.whatsapp",
            appName = "WhatsApp",
            hints = listOf(
                "Chats list search icon has contentDescription 'Search'; tap it then use clear_and_type to filter a contact.",
                "Inside a chat thread, message box has hint 'Message' and send button has desc 'Send'.",
                "Prefer reply_notification over opening WhatsApp when replying to an unread message."
            )
        ),
        AppPlaybook(
            packageName = "com.google.android.youtube",
            appName = "YouTube",
            hints = listOf(
                "Top bar search icon has desc 'Search'; submit with clear_and_type(ime_action='search').",
                "Use media_control(action='play_pause' or 'next') for playback instead of tapping video overlays.",
                "Bottom tabs are 'Home', 'Shorts', 'Subscriptions', 'You'."
            )
        ),
        AppPlaybook(
            packageName = "com.google.android.gm",
            appName = "Gmail",
            hints = listOf(
                "Top search field text is 'Search in mail'; Compose FAB has text/desc 'Compose'.",
                "Inside Compose, fields are 'To', 'Subject', 'Compose email'; send button has desc 'Send' (confirm before sending).",
                "Prefer extract_screen_text to summarize open email threads."
            )
        ),
        AppPlaybook(
            packageName = "com.android.settings",
            appName = "Settings",
            hints = listOf(
                "Prefer open_system_settings(panel='wifi'|'bluetooth'|'battery'|'display'|'sound'|'notifications') over manually scrolling Settings.",
                "Use scroll_to(query=...) to reach nested preferences cleanly."
            )
        ),
        AppPlaybook(
            packageName = "com.google.android.apps.maps",
            appName = "Google Maps",
            hints = listOf(
                "Prefer open_uri(uri='geo:0,0?q=<place>') to jump straight to a destination without typing.",
                "Top search bar has text 'Search here'; bottom action pills include 'Directions' and 'Start'."
            )
        )
    ).associateBy { it.packageName }

    fun findForPackage(packageName: String?): AppPlaybook? {
        if (packageName.isNullOrBlank()) return null
        return playbooks[packageName.trim().lowercase()]
    }

    fun formatCompactHint(packageName: String?): String? {
        val pb = findForPackage(packageName) ?: return null
        return "${pb.appName} Playbook: ${pb.hints.joinToString(" ")}"
    }
}
