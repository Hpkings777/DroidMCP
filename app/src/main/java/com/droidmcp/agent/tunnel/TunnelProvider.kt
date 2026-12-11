package com.droidmcp.agent.tunnel

import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Configuration passed when starting any outbound tunnel provider.
 */
data class TunnelLaunchConfig(
    val localPort: Int,
    val authToken: String = "",
    val customDomain: String = "",
    val mcpBearerToken: String = "",
    val poolingEnabled: Boolean = false
)

/**
 * Unified abstraction for outbound tunnel providers (Ngrok native binary, pure-JVM SSH,
 * or Localhost-only fallback) behind the shared [TunnelState] StateFlow.
 */
interface TunnelProvider {
    val type: TunnelProviderType
    val state: StateFlow<TunnelState>
    fun isAvailable(): Boolean
    fun start(config: TunnelLaunchConfig)
    fun stop()
}

/**
 * Exponential backoff helper (2s -> 4s -> 8s -> ... -> 60s cap) shared across tunnel supervisors.
 */
object TunnelBackoff {
    const val INITIAL_MS = 2_000L
    const val MAX_MS = 60_000L

    fun nextDelayMs(currentMs: Long): Long = min(currentMs.coerceAtLeast(INITIAL_MS) * 2L, MAX_MS)
}

/**
 * Explicit Localhost-Only fallback provider. Never spawns external processes or opens outbound
 * sockets; keeps the MCP server strictly on loopback / LAN / ADB forwarding.
 */
@Singleton
class LocalhostOnlyTunnelProvider @Inject constructor() : TunnelProvider {
    override val type: TunnelProviderType = TunnelProviderType.LOCALHOST_ONLY

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    override fun isAvailable(): Boolean = true

    override fun start(config: TunnelLaunchConfig) {
        _state.value = TunnelState.Disconnected
    }

    override fun stop() {
        _state.value = TunnelState.Disconnected
    }
}
