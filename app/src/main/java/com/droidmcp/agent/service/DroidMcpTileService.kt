package com.droidmcp.agent.service

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.mcp.McpHttpServer
import com.droidmcp.agent.tunnel.TunnelManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Android Quick Settings Tile for one-tap DroidMCP Server start/stop and live status visibility.
 */
@AndroidEntryPoint
class DroidMcpTileService : TileService() {

    @Inject lateinit var mcpHttpServer: McpHttpServer
    @Inject lateinit var tunnelManager: TunnelManager

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        collectJob?.cancel()
        collectJob = tileScope.launch {
            combine(mcpHttpServer.metrics, tunnelManager.state) { metrics, tunnel ->
                metrics to tunnel
            }.collect { (metrics, tunnel) ->
                applyTileState(
                    isRunning = metrics.isRunning,
                    port = metrics.port,
                    tunnelState = tunnel
                )
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        collectJob?.cancel()
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val running = mcpHttpServer.metrics.value.isRunning
        if (running) {
            McpHostForegroundService.stopService(applicationContext)
            applyTileState(isRunning = false, port = mcpHttpServer.metrics.value.port, tunnelState = TunnelState.Disconnected)
        } else {
            McpHostForegroundService.startService(applicationContext)
            applyTileState(isRunning = true, port = mcpHttpServer.metrics.value.port, tunnelState = tunnelManager.state.value)
        }
    }

    private fun applyTileState(
        isRunning: Boolean,
        port: Int,
        tunnelState: TunnelState
    ) {
        val tile = qsTile ?: return
        tile.label = "DroidMCP"
        tile.state = if (isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val subtitle = when {
            !isRunning -> "Standby"
            tunnelState is TunnelState.Online -> "Tunnel Live"
            tunnelState is TunnelState.Connecting -> "Connecting…"
            else -> "Live :$port"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.contentDescription = "DroidMCP Server: $subtitle"
        tile.updateTile()
    }

    companion object {
        fun requestTileSync(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, DroidMcpTileService::class.java)
                )
            }
        }
    }
}
