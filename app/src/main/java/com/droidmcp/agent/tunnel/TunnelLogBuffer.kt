package com.droidmcp.agent.tunnel

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight thread-safe ring buffer capturing the last [maxEntries] redacted diagnostic lines
 * across all tunnel providers (Cloudflare, Ngrok, SSH/JSch, TunnelManager).
 *
 * Powers both `adb logcat` diagnostics and the in-app "View / Copy Tunnel Log" sheet so tunnel
 * failures are immediately visible on-device without requiring ADB.
 */
@Singleton
class TunnelLogBuffer @Inject constructor() {

    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_ENTRIES)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    fun append(
        source: String,
        rawMessage: String,
        secretsToRedact: Collection<String> = emptyList(),
        isError: Boolean = false
    ) {
        val cleaned = sanitize(rawMessage, secretsToRedact)
        if (cleaned.isBlank()) return

        val ts = formatTime(System.currentTimeMillis())
        val entry = "[$ts] [$source] $cleaned"

        synchronized(lock) {
            while (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _lines.value = buffer.toList()
        }

        runCatching {
            if (isError) {
                Log.w("DroidMCP.$source", cleaned)
            } else {
                Log.i("DroidMCP.$source", cleaned)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _lines.value = emptyList()
        }
    }

    fun exportText(): String = synchronized(lock) {
        if (buffer.isEmpty()) "No tunnel diagnostic logs captured yet."
        else buffer.joinToString("\n")
    }

    companion object {
        const val MAX_ENTRIES = 30
        private val ANSI_REGEX = Regex("""\u001B\[[0-9;?]*[a-zA-Z]""")

        fun sanitize(raw: String, secretsToRedact: Collection<String> = emptyList()): String {
            var text = raw.replace(ANSI_REGEX, "").replace('\r', ' ').trim()
            if (text.isEmpty()) return ""
            for (secret in secretsToRedact) {
                val trimmed = secret.trim()
                if (trimmed.length >= 6) {
                    text = text.replace(trimmed, "[REDACTED]")
                }
            }
            return text.take(260)
        }

        private fun formatTime(epochMs: Long): String {
            val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
            return sdf.format(Date(epochMs))
        }
    }
}
