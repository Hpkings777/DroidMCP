package com.droidmcp.agent.service

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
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
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.security.AgentActivityBus
import com.droidmcp.agent.security.HitlPrompter
import com.droidmcp.agent.tunnel.TunnelManager
import com.droidmcp.agent.ui.theme.AgentPill
import com.droidmcp.agent.ui.theme.CutoutAnchorGeometry
import com.example.ui.theme.DroidMcpTheme
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Hardware-native Dynamic Island overlay host for the unified [AgentPill] composable.
 *
 * Architectural guarantees:
 * 1. **Zero horizontal touch-blocking**: Applies [WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE]
 *    during all passive states (`Idle`, `Executing`, `Done`, `Error`) so 100% of taps across the
 *    status bar and top app bars pass straight through to underlying apps. Touch interception is
 *    enabled ONLY on discrete entry into interactive states (`AwaitingHitl`) — zero per-frame
 *    `WindowManager.updateViewLayout` calls or resize stutter.
 * 2. **Front-camera cutout / status-bar Dynamic Island anchor**: Inspects `WindowInsets.displayCutout`
 *    (`boundingRectTop`) on API 30+ (with `status_bar_height` fallback on API 29) and uses
 *    `FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS` + `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` so
 *    the OLED black Island hugs the physical front-camera punch-hole instead of floating down into
 *    app headers, back buttons, or search bars.
 */
@Singleton
class DynamicAgentOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val activityBus: AgentActivityBus,
    private val tunnelManager: TunnelManager,
    private val configStore: SecureConfigStore
) : HitlPrompter {

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var interactivityObserverJob: Job? = null

    private val _isOverlayAttached = MutableStateFlow(false)
    val isOverlayAttached: StateFlow<Boolean> = _isOverlayAttached.asStateFlow()

    private val _cutoutGeometry = MutableStateFlow(CutoutAnchorGeometry.Default)

    suspend fun attachIfPermitted() = withContext(Dispatchers.Main) {
        if (composeView != null) return@withContext
        if (!Settings.canDrawOverlays(context)) {
            _isOverlayAttached.value = false
            return@withContext
        }
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val owner = OverlayLifecycleOwner().apply { onCreate(); onResume() }

            val density = context.resources.displayMetrics.density
            val screenWidthPx = currentScreenWidthPx(wm)
            val geometry = resolveCutoutGeometry(wm, screenWidthPx, density)
            _cutoutGeometry.value = geometry

            val maxOverlayWidthPx = (OVERLAY_CONTAINER_WIDTH_DP * density).toInt()
            val fixedWidthPx = minOf(maxOverlayWidthPx, screenWidthPx).coerceAtLeast(1)
            val initiallyInteractive = isInteractivePillState(activityBus.pillState.value)

            val params = WindowManager.LayoutParams(
                fixedWidthPx,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                computeOverlayWindowFlags(isInteractive = initiallyInteractive),
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = geometry.horizontalOffsetPx
                y = geometry.topOffsetPx
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            val view = ComposeView(context).apply {
                clipChildren = false
                clipToPadding = false
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    DroidMcpTheme {
                        val state by activityBus.pillState.collectAsState()
                        val tunnel by tunnelManager.state.collectAsState()
                        val cfg by configStore.config.collectAsState()
                        val anchor by _cutoutGeometry.collectAsState()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer { clip = false },
                            contentAlignment = Alignment.TopCenter
                        ) {
                            AgentPill(
                                state = state,
                                tunnelState = tunnel,
                                tunnelProvider = cfg.tunnelProvider,
                                isVisible = true,
                                cutoutGeometry = anchor
                            )
                        }
                    }
                }
            }

            wm.addView(view, params)
            windowManager = wm
            composeView = view
            lifecycleOwner = owner
            layoutParams = params
            _isOverlayAttached.value = true

            startInteractivityObserver()
        }.onFailure { err ->
            _isOverlayAttached.value = false
            Log.w(TAG, "Unable to attach DynamicAgentPill overlay: ${err.message}")
        }
    }

    private fun startInteractivityObserver() {
        interactivityObserverJob?.cancel()
        interactivityObserverJob = mainScope.launch {
            activityBus.pillState
                .map { isInteractivePillState(it) }
                .distinctUntilChanged()
                .collect { interactive ->
                    applyInteractivityFlags(interactive)
                }
        }
    }

    private fun applyInteractivityFlags(isInteractive: Boolean) {
        val wm = windowManager ?: return
        val view = composeView ?: return
        val params = layoutParams ?: return
        val targetFlags = computeOverlayWindowFlags(isInteractive)

        // Refresh cutout geometry cleanly on discrete state transitions (handles device rotation too)
        val density = context.resources.displayMetrics.density
        val screenWidthPx = currentScreenWidthPx(wm)
        val updatedGeometry = resolveCutoutGeometry(wm, screenWidthPx, density)
        val maxOverlayWidthPx = (OVERLAY_CONTAINER_WIDTH_DP * density).toInt()
        val targetWidthPx = minOf(maxOverlayWidthPx, screenWidthPx).coerceAtLeast(1)

        val changed = params.flags != targetFlags ||
            params.y != updatedGeometry.topOffsetPx ||
            params.x != updatedGeometry.horizontalOffsetPx ||
            params.width != targetWidthPx

        if (changed) {
            params.flags = targetFlags
            params.x = updatedGeometry.horizontalOffsetPx
            params.y = updatedGeometry.topOffsetPx
            params.width = targetWidthPx
            _cutoutGeometry.value = updatedGeometry
            runCatching { wm.updateViewLayout(view, params) }
                .onFailure { err -> Log.w(TAG, "updateViewLayout failed: ${err.message}") }
        }
    }

    fun detach() {
        interactivityObserverJob?.cancel()
        interactivityObserverJob = null
        val view = composeView ?: run {
            _isOverlayAttached.value = false
            return
        }
        val wm = windowManager
        val owner = lifecycleOwner
        composeView = null
        windowManager = null
        lifecycleOwner = null
        layoutParams = null
        _isOverlayAttached.value = false
        runCatching {
            view.post {
                runCatching { wm?.removeViewImmediate(view) }
                runCatching { owner?.onDestroy() }
            }
        }
    }

    override suspend fun requestApproval(request: HitlRequest): HitlDecision {
        attachIfPermitted()
        val deferred = CompletableDeferred<HitlDecision>()
        activityBus.setAwaitingHitl(request) { decision ->
            if (!deferred.isCompleted) {
                deferred.complete(decision)
            }
        }
        return try {
            deferred.await()
        } finally {
            if (activityBus.pillState.value is AgentPillState.AwaitingHitl) {
                activityBus.setIdle()
            }
        }
    }

    private fun currentScreenWidthPx(wm: WindowManager): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.width()
        } else {
            context.resources.displayMetrics.widthPixels
        }
    }

    private fun resolveCutoutGeometry(
        wm: WindowManager,
        screenWidthPx: Int,
        density: Float
    ): CutoutAnchorGeometry {
        var topCutoutRect: Rect? = null
        var statusBarHeightPx = 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowInsets = wm.currentWindowMetrics.windowInsets
            statusBarHeightPx = windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            val cutout = windowInsets.displayCutout
            if (cutout != null) {
                val rect = cutout.boundingRectTop
                if (!rect.isEmpty && rect.width() > 0 && rect.height() > 0) {
                    topCutoutRect = rect
                }
            }
        }
        if (statusBarHeightPx <= 0) {
            val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            statusBarHeightPx = if (resId > 0) {
                context.resources.getDimensionPixelSize(resId)
            } else {
                (DEFAULT_STATUS_BAR_DP * density).toInt()
            }
        }

        return computeCutoutAnchor(
            screenWidthPx = screenWidthPx,
            statusBarHeightPx = statusBarHeightPx,
            topCutoutRect = topCutoutRect,
            density = density
        )
    }

    private class OverlayLifecycleOwner :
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
        private const val TAG = "DynamicAgentOverlay"
        private const val OVERLAY_CONTAINER_WIDTH_DP = 372f
        private const val DEFAULT_STATUS_BAR_DP = 32f

        /**
         * Only interactive states (`AwaitingHitl`) intercept touch events. All passive states
         * (`Idle`, `Executing`, `Done`, `Error`) pass 100% of taps straight through to apps beneath.
         */
        fun isInteractivePillState(state: AgentPillState): Boolean =
            state is AgentPillState.AwaitingHitl

        /**
         * Builds the `WindowManager.LayoutParams` flags for the Dynamic Island overlay.
         * - Always includes `FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_NOT_TOUCH_MODAL`
         *   so the window can sit cleanly inside the top status bar / display cutout without stealing focus.
         * - Adds `FLAG_NOT_TOUCHABLE` for passive states to completely eliminate horizontal touch-blocking.
         */
        fun computeOverlayWindowFlags(isInteractive: Boolean): Int {
            val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            return if (isInteractive) base else base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        /**
         * Pure geometric anchor calculation aligning the OLED Dynamic Island around a centered
         * front-camera punch-hole (`topCutoutRect`), or vertically centered inside the status bar
         * when no centered punch-hole is present.
         */
        fun computeCutoutAnchor(
            screenWidthPx: Int,
            statusBarHeightPx: Int,
            topCutoutRect: Rect?,
            density: Float
        ): CutoutAnchorGeometry {
            val safeDensity = density.coerceAtLeast(1f)
            val safeScreenWidth = screenWidthPx.coerceAtLeast(1)

            if (topCutoutRect != null && !topCutoutRect.isEmpty &&
                topCutoutRect.width() > 0 && topCutoutRect.height() > 0
            ) {
                val centerDeltaPx = topCutoutRect.centerX() - (safeScreenWidth / 2)
                val isRoughlyCentered = abs(centerDeltaPx) <= (safeScreenWidth * 0.14f) &&
                    topCutoutRect.width() <= (safeScreenWidth * 0.45f)

                if (isRoughlyCentered) {
                    val cutoutWidthDp = (topCutoutRect.width() / safeDensity).coerceIn(18f, 120f)
                    val cutoutHeightDp = (topCutoutRect.height() / safeDensity).coerceIn(20f, 36f)
                    val idleCapsuleHeightDp = (cutoutHeightDp + 6f).coerceIn(28f, 38f)
                    val idleHeightPx = (idleCapsuleHeightDp * safeDensity).toInt()
                    val minTopPx = (2f * safeDensity).toInt()
                    val alignedTopPx = (topCutoutRect.centerY() - (idleHeightPx / 2)).coerceAtLeast(minTopPx)
                    val maxShiftPx = (10f * safeDensity).toInt()
                    val clampedShiftPx = centerDeltaPx.coerceIn(-maxShiftPx, maxShiftPx)

                    return CutoutAnchorGeometry(
                        topOffsetPx = alignedTopPx,
                        horizontalOffsetPx = clampedShiftPx,
                        cutoutWidthDp = cutoutWidthDp,
                        cutoutHeightDp = cutoutHeightDp,
                        idleCapsuleHeightDp = idleCapsuleHeightDp,
                        hasCenterCutout = true
                    )
                }
            }

            // Graceful fallback: center compact micro-capsule vertically inside the status bar
            val fallbackCapsuleHeightDp = 24f
            val fallbackCapsuleHeightPx = (fallbackCapsuleHeightDp * safeDensity).toInt()
            val effectiveStatusBarPx = statusBarHeightPx.coerceAtLeast((DEFAULT_STATUS_BAR_DP * safeDensity).toInt())
            val minTopPx = (4f * safeDensity).toInt()
            val centeredTopPx = ((effectiveStatusBarPx - fallbackCapsuleHeightPx) / 2).coerceAtLeast(minTopPx)

            return CutoutAnchorGeometry(
                topOffsetPx = centeredTopPx,
                horizontalOffsetPx = 0,
                cutoutWidthDp = 0f,
                cutoutHeightDp = 0f,
                idleCapsuleHeightDp = fallbackCapsuleHeightDp,
                hasCenterCutout = false
            )
        }
    }
}

/**
 * Compatibility alias delegating directly to the single-source-of-truth [AgentPill].
 */
@Composable
fun DynamicAgentPill(
    state: AgentPillState,
    modifier: Modifier = Modifier,
    tunnelState: TunnelState = TunnelState.Disconnected,
    tunnelProvider: TunnelProviderType = TunnelProviderType.NGROK,
    isVisible: Boolean = true,
    reducedMotionOverride: Boolean? = null,
    cutoutGeometry: CutoutAnchorGeometry = CutoutAnchorGeometry.Default
) {
    AgentPill(
        state = state,
        modifier = modifier,
        tunnelState = tunnelState,
        tunnelProvider = tunnelProvider,
        isVisible = isVisible,
        reducedMotionOverride = reducedMotionOverride,
        cutoutGeometry = cutoutGeometry
    )
}
