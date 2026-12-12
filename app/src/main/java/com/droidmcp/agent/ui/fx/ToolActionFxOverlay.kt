package com.droidmcp.agent.ui.fx

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.service.SensitiveOverlayGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Zero-surface-when-idle, non-touchable GPU-accelerated Action Visual FX overlay controller.
 *
 * Key architectural guarantees:
 * 1. **Zero obscured pixels while idle**: NEVER holds a `MATCH_PARENT` `TYPE_APPLICATION_OVERLAY`
 *    window when [ToolActionFxBus.activeEffects] is empty. Attaches on-demand when an effect is
 *    emitted and removes itself via `removeViewImmediate` 250ms after effects complete — completely
 *    eliminating Android tapjacking (`FLAG_WINDOW_IS_OBSCURED`) interference in password managers,
 *    banking/UPI apps, and system permission dialogs.
 * 2. **Sensitive app suspension**: Never attaches over Privacy Shield or Android security dialogs
 *    ([SensitiveOverlayGuard.isSensitiveForeground]); if a sensitive app appears mid-effect, clears
 *    effects and detaches immediately.
 * 3. **Exact OEM coordinate alignment**: [ToolActionFxCanvas] subtracts `view.getLocationOnScreen`
 *    into a pre-allocated `IntArray(2)` so Accessibility coordinates land pixel-accurately.
 */
@Singleton
class ToolActionFxOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fxBus: ToolActionFxBus,
    private val sensitiveOverlayGuard: SensitiveOverlayGuard,
    private val configStore: SecureConfigStore
) {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: FxOverlayLifecycleOwner? = null
    private var demandObserverJob: Job? = null
    private var idleDetachJob: Job? = null

    @Volatile
    private var armed: Boolean = false

    private val _isAttached = MutableStateFlow(false)
    /** True ONLY while a `WindowManager` surface is physically attached (false whenever idle). */
    val isAttached: StateFlow<Boolean> = _isAttached.asStateFlow()

    private val _isArmed = MutableStateFlow(false)
    /** True while on-demand FX overlay monitoring is active with overlay permission granted. */
    val isArmed: StateFlow<Boolean> = _isArmed.asStateFlow()

    suspend fun attachIfPermitted() = withContext(Dispatchers.Main) {
        if (!Settings.canDrawOverlays(context)) {
            armed = false
            _isArmed.value = false
            removeWindowNow()
            return@withContext
        }
        armed = true
        _isArmed.value = true
        ensureDemandObserver()

        // If an effect is already active right now and foreground is not sensitive, attach immediately
        if (fxBus.activeEffects.value.isNotEmpty() &&
            configStore.config.value.actionVisualFxEnabled &&
            !sensitiveOverlayGuard.isSensitiveForeground.value
        ) {
            attachWindowNow()
        }
    }

    private fun ensureDemandObserver() {
        if (demandObserverJob?.isActive == true) return
        demandObserverJob = mainScope.launch {
            combine(
                fxBus.activeEffects,
                sensitiveOverlayGuard.isSensitiveForeground,
                configStore.config
            ) { effects, isSensitive, cfg ->
                Triple(effects.isNotEmpty(), isSensitive, cfg.actionVisualFxEnabled)
            }.collect { (hasEffects, isSensitive, fxEnabled) ->
                if (!armed || !fxEnabled || isSensitive) {
                    idleDetachJob?.cancel()
                    idleDetachJob = null
                    if (isSensitive && hasEffects) {
                        fxBus.clear()
                    }
                    removeWindowNow()
                } else if (hasEffects) {
                    idleDetachJob?.cancel()
                    idleDetachJob = null
                    if (Settings.canDrawOverlays(context)) {
                        attachWindowNow()
                    }
                } else {
                    // Effects drained — remove WindowManager surface after 250ms settle so 0px remain obscured
                    if (composeView != null && idleDetachJob?.isActive != true) {
                        idleDetachJob = mainScope.launch {
                            delay(IDLE_DETACH_DELAY_MS)
                            if (fxBus.activeEffects.value.isEmpty()) {
                                removeWindowNow()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun attachWindowNow() {
        if (composeView != null) return
        if (!Settings.canDrawOverlays(context)) {
            _isAttached.value = false
            return
        }
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val owner = FxOverlayLifecycleOwner().apply { onCreate(); onResume() }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                OVERLAY_FLAGS,
                PixelFormat.TRANSLUCENT
            ).apply {
                title = com.droidmcp.agent.accessibility.McpAccessibilityService.OVERLAY_TITLE_ACTION_FX
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            val view = ComposeView(context).apply {
                isClickable = false
                isFocusable = false
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    ToolActionFxCanvas(fxBus = fxBus)
                }
            }

            wm.addView(view, params)
            windowManager = wm
            composeView = view
            lifecycleOwner = owner
            _isAttached.value = true
        }.onFailure { err ->
            _isAttached.value = false
            Log.w(TAG, "Unable to attach Action Visual FX overlay: ${err.message}")
        }
    }

    private fun removeWindowNow() {
        val view = composeView ?: run {
            _isAttached.value = false
            return
        }
        val wm = windowManager
        val owner = lifecycleOwner
        composeView = null
        windowManager = null
        lifecycleOwner = null
        _isAttached.value = false
        runCatching { wm?.removeViewImmediate(view) }
            .onFailure {
                runCatching {
                    view.post {
                        runCatching { wm?.removeViewImmediate(view) }
                    }
                }
            }
        runCatching { owner?.onDestroy() }
    }

    fun detach() {
        armed = false
        _isArmed.value = false
        demandObserverJob?.cancel()
        demandObserverJob = null
        idleDetachJob?.cancel()
        idleDetachJob = null
        fxBus.clear()
        mainScope.launch {
            removeWindowNow()
        }
    }

    private class FxOverlayLifecycleOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        ViewModelStoreOwner {
        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store

        fun onCreate() {
            savedStateController.performRestore(null)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun onResume() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun onDestroy() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }

    companion object {
        private const val TAG = "ToolActionFxOverlay"
        const val IDLE_DETACH_DELAY_MS = 250L

        /**
         * Permanently non-touchable and non-focusable full-screen overlay flags so user touches
         * ALWAYS pass directly through to underlying apps.
         */
        const val OVERLAY_FLAGS: Int =
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        /**
         * Converts raw Android Accessibility screen coordinates into overlay-local Canvas pixels
         * by subtracting the host view's `getLocationOnScreen` origin.
         */
        fun mapScreenPointToCanvas(
            screenX: Float,
            screenY: Float,
            viewOriginX: Int,
            viewOriginY: Int
        ): Offset = Offset(screenX - viewOriginX.toFloat(), screenY - viewOriginY.toFloat())
    }
}

/**
 * Pure draw-phase Compose canvas rendering Apple-caliber optical visual cues for live MCP actions.
 *
 * Uses zero per-frame heap allocations ([FxDrawScratch]), aligns screen coordinates via
 * `view.getLocationOnScreen`, and halts its Choreographer clock whenever [ToolActionFxBus.activeEffects]
 * is empty (0% idle CPU).
 */
@Composable
fun ToolActionFxCanvas(
    fxBus: ToolActionFxBus,
    modifier: Modifier = Modifier,
    reducedMotionOverride: Boolean? = null,
    nanoClock: () -> Long = { System.nanoTime() },
    animateFrames: Boolean = true
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val reducedMotion = reducedMotionOverride ?: remember(context) { isReducedMotion(context) }
    val effects by fxBus.activeEffects.collectAsState()
    val hasActiveEffects = effects.isNotEmpty()
    var frameNowNanos by remember { mutableLongStateOf(nanoClock()) }

    val scratch = remember { FxDrawScratch() }

    LaunchedEffect(hasActiveEffects, animateFrames) {
        if (!hasActiveEffects || !animateFrames) return@LaunchedEffect
        while (true) {
            withFrameNanos { it }
            val now = nanoClock()
            frameNowNanos = now
            fxBus.pruneExpired(now)
            if (fxBus.activeEffects.value.isEmpty()) break
        }
    }

    if (!hasActiveEffects) return

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("tool_action_fx_canvas")
    ) {
        // Exact OEM screen-to-canvas alignment (zero allocation: writes into pre-allocated IntArray(2))
        scratch.screenOrigin[0] = 0
        scratch.screenOrigin[1] = 0
        runCatching { hostView.getLocationOnScreen(scratch.screenOrigin) }
        val offsetX = -scratch.screenOrigin[0].toFloat()
        val offsetY = -scratch.screenOrigin[1].toFloat()

        val now = if (animateFrames) frameNowNanos else nanoClock()
        for (i in effects.indices) {
            val fx = effects[i]
            val elapsedMs = ((now - fx.startedAtNanos).coerceAtLeast(0L)) / 1_000_000f
            val durationMs = fx.durationMs.coerceAtLeast(1L).toFloat()
            val progress = (elapsedMs / durationMs).coerceIn(0f, 1f)
            if (progress >= 1f) continue

            when (fx) {
                is ToolActionFx.TapRipple -> drawOpticalTapRipple(
                    center = ToolActionFxOverlayController.mapScreenPointToCanvas(
                        fx.x, fx.y, scratch.screenOrigin[0], scratch.screenOrigin[1]
                    ),
                    elapsedMs = elapsedMs,
                    durationMs = durationMs,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.DoubleTapRipple -> drawOpticalDoubleTap(
                    fx = fx,
                    center = ToolActionFxOverlayController.mapScreenPointToCanvas(
                        fx.x, fx.y, scratch.screenOrigin[0], scratch.screenOrigin[1]
                    ),
                    elapsedMs = elapsedMs,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.LongPressCharge -> drawOpticalLongPress(
                    fx = fx,
                    center = ToolActionFxOverlayController.mapScreenPointToCanvas(
                        fx.x, fx.y, scratch.screenOrigin[0], scratch.screenOrigin[1]
                    ),
                    elapsedMs = elapsedMs,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.SwipeComet -> drawOpticalSwipeComet(
                    fx = fx,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    progress = progress,
                    reducedMotion = reducedMotion,
                    scratch = scratch
                )

                is ToolActionFx.PerceptionAura -> drawOpticalPerceptionAura(
                    fx = fx,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    elapsedMs = elapsedMs,
                    progress = progress,
                    reducedMotion = reducedMotion,
                    scratch = scratch
                )

                is ToolActionFx.ScreenshotShutter -> drawOpticalScreenshotShutter(
                    fx = fx,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    progress = progress,
                    reducedMotion = reducedMotion,
                    scratch = scratch
                )

                is ToolActionFx.InputFieldShimmer -> drawOpticalInputShimmer(
                    fx = fx,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    progress = progress,
                    reducedMotion = reducedMotion,
                    scratch = scratch
                )

                is ToolActionFx.NavGestureCue -> drawOpticalNavCue(
                    kind = fx.kind,
                    progress = progress,
                    reducedMotion = reducedMotion,
                    scratch = scratch
                )

                is ToolActionFx.SystemMicroPulse -> drawOpticalSystemMicroPulse(
                    fx = fx,
                    progress = progress,
                    reducedMotion = reducedMotion
                )
            }
        }
    }
}

private fun isReducedMotion(context: Context): Boolean {
    return runCatching {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f
        )
        scale <= 0.05f
    }.getOrDefault(false)
}
