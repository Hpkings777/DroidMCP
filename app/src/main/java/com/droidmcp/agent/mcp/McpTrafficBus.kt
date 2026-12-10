package com.droidmcp.agent.mcp

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class TrafficStatus {
    IN_FLIGHT,
    OK,
    BLOCKED,
    ERROR
}

@Immutable
data class McpTrafficEvent(
    val id: String,
    val toolName: String,
    val method: String,
    val clientIp: String,
    val sanitizedArgs: String,
    val summary: String,
    val status: TrafficStatus,
    val startedAtMs: Long,
    val durationMs: Long = 0L
)

/**
 * High-speed in-memory ring buffer powering the Live MCP Traffic Stream UI.
 * Avoids Room polling while surfacing in-flight calls immediately on arrival.
 */
@Singleton
class McpTrafficBus @Inject constructor() {

    private val _events = MutableStateFlow<List<McpTrafficEvent>>(emptyList())
    val events: StateFlow<List<McpTrafficEvent>> = _events.asStateFlow()

    fun onCallStarted(
        toolName: String,
        method: String,
        clientIp: String,
        sanitizedArgs: String,
        summary: String,
        startedAtMs: Long = System.currentTimeMillis()
    ): String {
        val id = UUID.randomUUID().toString()
        val entry = McpTrafficEvent(
            id = id,
            toolName = toolName,
            method = method,
            clientIp = clientIp,
            sanitizedArgs = sanitizedArgs.take(1_000),
            summary = summary,
            status = TrafficStatus.IN_FLIGHT,
            startedAtMs = startedAtMs,
            durationMs = 0L
        )
        _events.update { current ->
            (listOf(entry) + current).take(MAX_EVENTS)
        }
        return id
    }

    fun onCallFinished(
        eventId: String,
        status: TrafficStatus,
        summary: String,
        durationMs: Long
    ) {
        _events.update { current ->
            val idx = current.indexOfFirst { it.id == eventId }
            if (idx < 0) return@update current
            val mutable = current.toMutableList()
            mutable[idx] = mutable[idx].copy(
                status = status,
                summary = summary.take(500),
                durationMs = durationMs.coerceAtLeast(0L)
            )
            mutable
        }
    }

    fun clear() {
        _events.value = emptyList()
    }

    companion object {
        const val MAX_EVENTS = 60
    }
}
