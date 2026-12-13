package com.droidmcp.agent.service

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.droidmcp.agent.live.GeminiLiveSessionController
import com.droidmcp.agent.live.GeminiLiveUiState
import com.droidmcp.agent.live.LiveSessionStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Dedicated Android Quick Settings Tile ("Voice Control") enabling 1-tap summon/stop of Voice
 * Control from any app without opening DroidMCP.
 */
@AndroidEntryPoint
class VoiceControlTileService : TileService() {

    @Inject lateinit var geminiLiveController: GeminiLiveSessionController

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        collectJob?.cancel()
        collectJob = tileScope.launch {
            geminiLiveController.uiState.collect { state ->
                applyTileState(state)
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
        val state = geminiLiveController.uiState.value
        val active = state.isConnected || state.status == LiveSessionStatus.CONNECTING
        if (active) {
            geminiLiveController.stopSession()
        } else {
            geminiLiveController.startSession(voiceEnabled = true)
        }
        applyTileState(geminiLiveController.uiState.value)
    }

    private fun applyTileState(state: GeminiLiveUiState) {
        val tile = qsTile ?: return
        val active = state.isConnected || state.status == LiveSessionStatus.CONNECTING
        tile.label = "Voice Control"
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val subtitle = when {
            !active -> "Tap to talk"
            state.liveWatchEnabled -> "Watching live"
            state.status == LiveSessionStatus.CONNECTING -> "Connecting…"
            state.status == LiveSessionStatus.SPEAKING -> "Speaking"
            state.status == LiveSessionStatus.EXECUTING_TOOL -> state.activeToolName ?: "Working…"
            state.isPaused -> "Paused"
            state.pushToTalkEnabled -> "Push-to-Talk"
            state.micMuted -> "Mic muted"
            else -> "Listening"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.contentDescription = "DroidMCP Voice Control: $subtitle"
        tile.updateTile()
    }

    companion object {
        fun requestTileSync(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, VoiceControlTileService::class.java)
                )
            }
        }
    }
}
