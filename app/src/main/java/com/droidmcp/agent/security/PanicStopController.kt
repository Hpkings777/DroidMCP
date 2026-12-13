package com.droidmcp.agent.security

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import com.droidmcp.agent.data.db.AuditRepository
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.live.GeminiLiveSessionController
import com.droidmcp.agent.tunnel.TunnelManager
import com.droidmcp.agent.ui.fx.ToolActionFxBus
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

data class PanicStopEvent(
    val timestampMs: Long,
    val reason: String
)

/**
 * Pure, testable hard-shake detector state machine.
 * Triggers only on two distinct acceleration spikes exceeding [SHAKE_THRESHOLD_MPS2]
 * within [SHAKE_WINDOW_MS] to prevent false triggers during normal phone handling.
 */
class ShakeDetectorState(
    private val thresholdMps2: Float = SHAKE_THRESHOLD_MPS2,
    private val windowMs: Long = SHAKE_WINDOW_MS,
    private val cooldownMs: Long = SHAKE_COOLDOWN_MS
) {
    private var firstSpikeMs: Long = 0L
    private var lastTriggerMs: Long = 0L

    fun onAcceleration(x: Float, y: Float, z: Float, nowMs: Long): Boolean {
        val magnitude = sqrt(x * x + y * y + z * z)
        if (magnitude < thresholdMps2) return false
        if (lastTriggerMs > 0L && (nowMs - lastTriggerMs) < cooldownMs) return false

        if (firstSpikeMs == 0L || (nowMs - firstSpikeMs) > windowMs) {
            firstSpikeMs = nowMs
            return false
        }
        if ((nowMs - firstSpikeMs) >= MIN_SPIKE_GAP_MS) {
            firstSpikeMs = 0L
            lastTriggerMs = nowMs
            return true
        }
        return false
    }

    fun reset() {
        firstSpikeMs = 0L
        lastTriggerMs = 0L
    }

    companion object {
        const val SHAKE_THRESHOLD_MPS2 = 26.0f
        const val SHAKE_WINDOW_MS = 700L
        const val MIN_SPIKE_GAP_MS = 110L
        const val SHAKE_COOLDOWN_MS = 2_000L
    }
}

/**
 * Instant hardware/notification emergency kill switch (<50ms synchronous halt).
 * Cancels in-flight MCP tool jobs, stops Voice Control, tears down tunnels, denies any active HITL,
 * clears FX overlays, and records an audit entry.
 */
@Singleton
class PanicStopController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accessControlEngine: AccessControlEngine,
    private val activityBus: AgentActivityBus,
    private val actionFxBus: ToolActionFxBus,
    private val tunnelManager: TunnelManager,
    private val geminiLiveController: Lazy<GeminiLiveSessionController>,
    private val auditRepository: AuditRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shakeState = ShakeDetectorState()

    private val _lastPanicStop = MutableStateFlow<PanicStopEvent?>(null)
    val lastPanicStop: StateFlow<PanicStopEvent?> = _lastPanicStop.asStateFlow()

    @Volatile
    private var shakeRegistered = false

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val values = event?.values ?: return
            if (values.size < 3) return
            val triggered = shakeState.onAcceleration(
                x = values[0],
                y = values[1],
                z = values[2],
                nowMs = SystemClock.elapsedRealtime()
            )
            if (triggered) {
                triggerPanicStop("Hard-Shake Emergency Kill Switch")
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun triggerPanicStop(reason: String = "User STOP ALL") {
        val now = System.currentTimeMillis()
        // 1. Immediately deny any pending HITL prompt & clear UI overlays (<5ms)
        val currentPill = activityBus.pillState.value
        if (currentPill is AgentPillState.AwaitingHitl) {
            runCatching { currentPill.onDecision(HitlDecision.DENY) }
        }
        // 2. Cancel all in-flight MCP tool execution coroutines & temporary approvals
        accessControlEngine.cancelAllActiveExecutions()
        accessControlEngine.clearTemporaryApprovals()
        actionFxBus.clear()
        activityBus.setError(
            code = AccessControlEngine.ERR_HITL_DENIED,
            message = "PANIC STOP: All actions halted",
            holdMs = 2_400L
        )

        // 3. Stop Voice Control & public tunnel immediately
        runCatching { geminiLiveController.get().stopSession() }
        runCatching { tunnelManager.stop() }

        _lastPanicStop.value = PanicStopEvent(timestampMs = now, reason = reason)
        runCatching { Log.w(TAG, "PANIC STOP executed: $reason") }

        // 4. Record audit entry asynchronously so synchronous kill path stays <50ms
        scope.launch {
            runCatching {
                auditRepository.record(
                    toolName = "panic_stop",
                    method = "system/panic_stop",
                    sanitizedArgs = """{"reason":"$reason"}""",
                    responsePreview = "Emergency kill switch halted all active actions, voice session, and tunnels.",
                    status = "PANIC_STOP",
                    durationMs = 1L,
                    clientIp = "local-device"
                )
            }
        }
    }

    @Synchronized
    fun updateShakeMonitoring(enabled: Boolean, sessionOrServerActive: Boolean) {
        val shouldListen = enabled && sessionOrServerActive
        if (shouldListen == shakeRegistered) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        if (shouldListen) {
            val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            shakeState.reset()
            runCatching {
                sm.registerListener(sensorListener, accel, SensorManager.SENSOR_DELAY_UI)
                shakeRegistered = true
            }
        } else {
            runCatching { sm.unregisterListener(sensorListener) }
            shakeState.reset()
            shakeRegistered = false
        }
    }

    companion object {
        private const val TAG = "PanicStopController"
    }
}
