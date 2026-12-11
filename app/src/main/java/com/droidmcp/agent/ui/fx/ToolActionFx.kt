package com.droidmcp.agent.ui.fx

import androidx.compose.runtime.Immutable
import com.droidmcp.agent.data.config.SecureConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class FxRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

enum class NavCueKind {
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS,
    QUICK_SETTINGS
}

enum class SystemPulseKind {
    FLASHLIGHT,
    VOLUME,
    BRIGHTNESS,
    MEDIA,
    NOTIFICATION_REPLY
}

/**
 * Timed visual-effect tokens rendered by [ToolActionFxCanvas] inside a permanently
 * non-touchable full-screen hardware overlay.
 *
 * All coordinates are expressed in screen pixels matching Android Accessibility coordinates.
 * Timings are tuned to ~520–900ms with 3-phase choreography (Impact -> Expressive Mid -> Organic Decay)
 * so every action registers clearly without adding any latency to MCP tool execution.
 */
sealed interface ToolActionFx {
    val id: Long
    val startedAtNanos: Long
    val durationMs: Long

    @Immutable
    data class TapRipple(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 620L,
        val x: Float,
        val y: Float
    ) : ToolActionFx

    @Immutable
    data class DoubleTapRipple(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 760L,
        val x: Float,
        val y: Float,
        val secondRippleDelayMs: Long = 130L
    ) : ToolActionFx

    @Immutable
    data class LongPressCharge(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 1_000L,
        val holdDurationMs: Long = 650L,
        val x: Float,
        val y: Float
    ) : ToolActionFx

    @Immutable
    data class SwipeComet(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 680L,
        val startX: Float,
        val startY: Float,
        val controlX: Float,
        val controlY: Float,
        val endX: Float,
        val endY: Float
    ) : ToolActionFx

    @Immutable
    data class PerceptionAura(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 860L,
        val highlightBounds: List<FxRect> = emptyList()
    ) : ToolActionFx

    @Immutable
    data class ScreenshotShutter(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 520L,
        val cropRect: FxRect? = null
    ) : ToolActionFx

    @Immutable
    data class InputFieldShimmer(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 700L,
        val bounds: FxRect
    ) : ToolActionFx

    @Immutable
    data class NavGestureCue(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 520L,
        val kind: NavCueKind
    ) : ToolActionFx

    @Immutable
    data class SystemMicroPulse(
        override val id: Long,
        override val startedAtNanos: Long,
        override val durationMs: Long = 600L,
        val kind: SystemPulseKind,
        val intensity: Float = 1f
    ) : ToolActionFx
}

/**
 * Zero-overhead, lock-free event bus feeding [ToolActionFxCanvas].
 *
 * When [activeEffects] is empty, the overlay canvas stops its `withFrameNanos` clock completely
 * (0% CPU / 0 recompositions while idle). Respects [AgentConfig.actionVisualFxEnabled].
 */
@Singleton
class ToolActionFxBus internal constructor(
    private val isEnabledProvider: () -> Boolean,
    private val nanoClock: () -> Long
) {
    @Inject
    constructor(configStore: SecureConfigStore) : this(
        isEnabledProvider = { configStore.config.value.actionVisualFxEnabled },
        nanoClock = { System.nanoTime() }
    )

    private val idCounter = AtomicLong(1L)
    private val _activeEffects = MutableStateFlow<List<ToolActionFx>>(emptyList())
    val activeEffects: StateFlow<List<ToolActionFx>> = _activeEffects.asStateFlow()

    fun emitTap(x: Float, y: Float) {
        emit { id, now -> ToolActionFx.TapRipple(id = id, startedAtNanos = now, x = x, y = y) }
    }

    fun emitDoubleTap(x: Float, y: Float, intervalMs: Long = 130L) {
        val clampedInterval = intervalMs.coerceIn(50L, 350L)
        emit { id, now ->
            ToolActionFx.DoubleTapRipple(
                id = id,
                startedAtNanos = now,
                durationMs = clampedInterval + 630L,
                x = x,
                y = y,
                secondRippleDelayMs = clampedInterval
            )
        }
    }

    fun emitLongPress(x: Float, y: Float, holdDurationMs: Long) {
        val clampedHold = holdDurationMs.coerceIn(250L, 3_000L)
        emit { id, now ->
            ToolActionFx.LongPressCharge(
                id = id,
                startedAtNanos = now,
                durationMs = clampedHold + 350L,
                holdDurationMs = clampedHold,
                x = x,
                y = y
            )
        }
    }

    fun emitSwipe(
        startX: Float,
        startY: Float,
        controlX: Float,
        controlY: Float,
        endX: Float,
        endY: Float,
        gestureDurationMs: Long
    ) {
        val visualDuration = (gestureDurationMs + 320L).coerceIn(560L, 1_650L)
        emit { id, now ->
            ToolActionFx.SwipeComet(
                id = id,
                startedAtNanos = now,
                durationMs = visualDuration,
                startX = startX,
                startY = startY,
                controlX = controlX,
                controlY = controlY,
                endX = endX,
                endY = endY
            )
        }
    }

    fun emitPerceptionAura(highlightBounds: List<FxRect> = emptyList()) {
        val capped = highlightBounds.take(MAX_HIGHLIGHT_BOXES)
        emit { id, now ->
            ToolActionFx.PerceptionAura(
                id = id,
                startedAtNanos = now,
                highlightBounds = capped
            )
        }
    }

    /**
     * MUST only be called AFTER screenshot capture completes so the shutter graphics
     * never appear inside the captured bitmap.
     */
    fun emitScreenshotShutter(cropRect: FxRect? = null) {
        emit { id, now ->
            ToolActionFx.ScreenshotShutter(
                id = id,
                startedAtNanos = now,
                cropRect = cropRect
            )
        }
    }

    fun emitInputShimmer(bounds: FxRect) {
        if (bounds.width <= 0f || bounds.height <= 0f) return
        emit { id, now ->
            ToolActionFx.InputFieldShimmer(
                id = id,
                startedAtNanos = now,
                bounds = bounds
            )
        }
    }

    fun emitNavCue(kind: NavCueKind) {
        emit { id, now ->
            ToolActionFx.NavGestureCue(
                id = id,
                startedAtNanos = now,
                kind = kind
            )
        }
    }

    fun emitSystemPulse(kind: SystemPulseKind, intensity: Float = 1f) {
        val clamped = intensity.coerceIn(0f, 1f)
        val duration = when (kind) {
            SystemPulseKind.FLASHLIGHT -> 600L
            SystemPulseKind.VOLUME, SystemPulseKind.BRIGHTNESS -> 580L
            SystemPulseKind.MEDIA -> 640L
            SystemPulseKind.NOTIFICATION_REPLY -> 600L
        }
        emit { id, now ->
            ToolActionFx.SystemMicroPulse(
                id = id,
                startedAtNanos = now,
                durationMs = duration,
                kind = kind,
                intensity = clamped
            )
        }
    }

    fun pruneExpired(nowNanos: Long = nanoClock()) {
        _activeEffects.update { current ->
            if (current.isEmpty()) return@update current
            val alive = current.filter { fx ->
                val elapsedMs = (nowNanos - fx.startedAtNanos) / 1_000_000L
                elapsedMs < fx.durationMs
            }
            if (alive.size == current.size) current else alive
        }
    }

    fun clear() {
        _activeEffects.value = emptyList()
    }

    private inline fun emit(factory: (id: Long, startedAtNanos: Long) -> ToolActionFx) {
        if (!isEnabledProvider()) return
        val now = nanoClock()
        val fx = factory(idCounter.getAndIncrement(), now)
        _activeEffects.update { current ->
            val alive = current.filter { existing ->
                val elapsedMs = (now - existing.startedAtNanos) / 1_000_000L
                elapsedMs < existing.durationMs
            }
            (alive + fx).takeLast(MAX_CONCURRENT_EFFECTS)
        }
    }

    companion object {
        const val MAX_CONCURRENT_EFFECTS = 12
        const val MAX_HIGHLIGHT_BOXES = 6
    }
}
