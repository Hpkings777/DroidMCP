package com.droidmcp.agent.live

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class LocalFastPathCommand(
    val toolName: String,
    val args: JsonObject,
    val confirmationText: String,
    val caption: String
)

/**
 * Pure, zero-latency deterministic parser for unambiguous phone commands so basic daily actions
 * execute locally in <50ms without waiting for a cloud LLM round-trip.
 */
object LocalVoiceCommandMatcher {

    private val COMMON_APP_PACKAGES: Map<String, String> = mapOf(
        "youtube" to "com.google.android.youtube",
        "settings" to "com.android.settings",
        "chrome" to "com.android.chrome",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "whatsapp" to "com.whatsapp",
        "telegram" to "org.telegram.messenger",
        "spotify" to "com.spotify.music",
        "calendar" to "com.google.android.calendar",
        "clock" to "com.google.android.deskclock",
        "messages" to "com.google.android.apps.messaging",
        "photos" to "com.google.android.apps.photos",
        "play store" to "com.android.vending"
    )

    private val VOLUME_UP_PATTERNS = setOf(
        "volume up", "turn up volume", "turn up the volume", "turn the volume up",
        "increase volume", "increase the volume", "raise volume", "louder"
    )
    private val VOLUME_DOWN_PATTERNS = setOf(
        "volume down", "turn down volume", "turn down the volume", "turn the volume down",
        "decrease volume", "decrease the volume", "lower volume", "quieter"
    )
    private val VOLUME_MUTE_PATTERNS = setOf(
        "mute", "mute volume", "mute media", "mute audio", "silence volume"
    )
    private val VOLUME_UNMUTE_PATTERNS = setOf(
        "unmute", "unmute volume", "unmute media", "unmute audio"
    )
    private val FLASHLIGHT_ON_PATTERNS = setOf(
        "flashlight on", "turn on flashlight", "turn on the flashlight", "turn the flashlight on",
        "torch on", "turn on torch", "turn on the torch", "enable flashlight"
    )
    private val FLASHLIGHT_OFF_PATTERNS = setOf(
        "flashlight off", "turn off flashlight", "turn off the flashlight", "turn the flashlight off",
        "torch off", "turn off torch", "turn off the torch", "disable flashlight"
    )
    private val HOME_PATTERNS = setOf(
        "go home", "home", "home screen", "go to home screen", "go to home"
    )
    private val BACK_PATTERNS = setOf(
        "go back", "back", "navigate back", "press back"
    )
    private val SCREENSHOT_PATTERNS = setOf(
        "take screenshot", "take a screenshot", "screenshot", "capture screen", "capture the screen"
    )
    private val OPEN_APP_REGEX = Regex("""^(?:open|launch|start)\s+([a-z0-9][a-z0-9\s._-]{1,36})(?:\s+(?:app|on my phone))?$""")

    /**
     * Attempts to match [utterance] against unambiguous local device commands.
     *
     * @param utterance Raw user voice/text prompt.
     * @param installedApps Optional list of `(label, packageName)` pairs from PackageManager.
     */
    fun match(
        utterance: String,
        installedApps: List<Pair<String, String>> = emptyList()
    ): LocalFastPathCommand? {
        val normalized = utterance
            .trim()
            .lowercase()
            .replace(Regex("""[.,!?;:]+$"""), "")
            .replace(Regex("""^(?:hey\s+droidmcp|droidmcp|please|can\s+you|could\s+you)\s+"""), "")
            .replace(Regex("""\s+please$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (normalized.isEmpty() || normalized.length > 64) return null

        return when {
            normalized in VOLUME_UP_PATTERNS -> LocalFastPathCommand(
                toolName = "set_volume",
                args = buildJsonObject {
                    put("stream", "media")
                    put("direction", "up")
                },
                confirmationText = "Volume turned up.",
                caption = "Volume up"
            )

            normalized in VOLUME_DOWN_PATTERNS -> LocalFastPathCommand(
                toolName = "set_volume",
                args = buildJsonObject {
                    put("stream", "media")
                    put("direction", "down")
                },
                confirmationText = "Volume turned down.",
                caption = "Volume down"
            )

            normalized in VOLUME_MUTE_PATTERNS -> LocalFastPathCommand(
                toolName = "set_volume",
                args = buildJsonObject {
                    put("stream", "media")
                    put("mute", true)
                },
                confirmationText = "Media muted.",
                caption = "Volume muted"
            )

            normalized in VOLUME_UNMUTE_PATTERNS -> LocalFastPathCommand(
                toolName = "set_volume",
                args = buildJsonObject {
                    put("stream", "media")
                    put("mute", false)
                },
                confirmationText = "Media unmuted.",
                caption = "Volume unmuted"
            )

            normalized in FLASHLIGHT_ON_PATTERNS -> LocalFastPathCommand(
                toolName = "toggle_flashlight",
                args = buildJsonObject { put("enabled", true) },
                confirmationText = "Flashlight turned on.",
                caption = "Flashlight ON"
            )

            normalized in FLASHLIGHT_OFF_PATTERNS -> LocalFastPathCommand(
                toolName = "toggle_flashlight",
                args = buildJsonObject { put("enabled", false) },
                confirmationText = "Flashlight turned off.",
                caption = "Flashlight OFF"
            )

            normalized in HOME_PATTERNS -> LocalFastPathCommand(
                toolName = "press_key",
                args = buildJsonObject { put("key", "home") },
                confirmationText = "Went to Home screen.",
                caption = "Home"
            )

            normalized in BACK_PATTERNS -> LocalFastPathCommand(
                toolName = "press_key",
                args = buildJsonObject { put("key", "back") },
                confirmationText = "Navigated back.",
                caption = "Back"
            )

            normalized in SCREENSHOT_PATTERNS -> LocalFastPathCommand(
                toolName = "take_screenshot",
                args = buildJsonObject {
                    put("scale", 0.5)
                    put("format", "jpeg")
                },
                confirmationText = "Screenshot captured.",
                caption = "Screenshot captured"
            )

            else -> matchOpenApp(normalized, installedApps)
        }
    }

    private fun matchOpenApp(
        normalized: String,
        installedApps: List<Pair<String, String>>
    ): LocalFastPathCommand? {
        val m = OPEN_APP_REGEX.matchEntire(normalized) ?: return null
        val target = m.groupValues[1].trim()
        if (target.isEmpty() || target.contains(" and ") || target.contains(" to ")) return null

        // 1. Exact label match against installed launchable apps
        val exactInstalled = installedApps.firstOrNull { (label, _) ->
            label.equals(target, ignoreCase = true)
        }
        if (exactInstalled != null) {
            return LocalFastPathCommand(
                toolName = "launch_app",
                args = buildJsonObject { put("package_name", exactInstalled.second) },
                confirmationText = "Opened ${exactInstalled.first}.",
                caption = "Opening ${exactInstalled.first}"
            )
        }

        // 2. Built-in common app alias map (only when installed list is empty or contains that package)
        val knownPkg = COMMON_APP_PACKAGES[target]
        if (knownPkg != null) {
            val installedMatch = installedApps.firstOrNull { (_, pkg) -> pkg == knownPkg }
            if (installedApps.isEmpty() || installedMatch != null) {
                val displayLabel = installedMatch?.first
                    ?: target.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                return LocalFastPathCommand(
                    toolName = "launch_app",
                    args = buildJsonObject { put("package_name", knownPkg) },
                    confirmationText = "Opened $displayLabel.",
                    caption = "Opening $displayLabel"
                )
            }
        }

        // 3. Unique unambiguous prefix/contains match in installed apps
        val candidates = installedApps.filter { (label, _) ->
            label.lowercase().startsWith(target)
        }
        if (candidates.size == 1) {
            val (label, pkg) = candidates.first()
            return LocalFastPathCommand(
                toolName = "launch_app",
                args = buildJsonObject { put("package_name", pkg) },
                confirmationText = "Opened $label.",
                caption = "Opening $label"
            )
        }
        return null
    }
}
