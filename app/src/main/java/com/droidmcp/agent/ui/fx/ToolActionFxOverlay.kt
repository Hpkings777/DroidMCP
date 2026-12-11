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
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Permanently non-touchable, full-screen GPU-accelerated Action Visual FX overlay controller.
 *
 * Key architectural guarantees:
 * 1. **100% pass-through**: Permanently carries [WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE]
 *    and [WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE]. It can NEVER intercept or block user taps.
 * 2. **Zero per-action window churn**: Attached once when the MCP service starts (or auto-attached
 *    when overlay permission is granted / toggle enabled) and detached on stop.
 * 3. **Exact OEM coordinate alignment**: [ToolActionFxCanvas] subtracts `view.getLocationOnScreen`
 *    into a pre-allocated `IntArray(2)` so Accessibility coordinates land pixel-accurately on all
 *    OEMs, status-bar heights, and display cutouts.
 * 4. **0% idle CPU**: [ToolActionFxCanvas] halts its `withFrameNanos` clock completely whenever
 *    [ToolActionFxBus.activeEffects] is empty.
 */
@Singleton
class ToolActionFxOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fxBus: ToolActionFxBus
) {
    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: FxOverlayLifecycleOwner? = null

    private val _isAttached = MutableStateFlow(false)
    val isAttached: StateFlow<Boolean> = _isAttached.asStateFlow()

    suspend fun attachIfPermitted() = withContext(Dispatchers.Main) {
        if (composeView != null) return@withContext
        if (!Settings.canDrawOverlays(context)) {
            _isAttached.value = false
            return@withContext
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

    fun detach() {
        fxBus.clear()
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
        runCatching {
            view.post {
                runCatching { wm?.removeViewImmediate(view) }
                runCatching { owner?.onDestroy() }
            }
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
