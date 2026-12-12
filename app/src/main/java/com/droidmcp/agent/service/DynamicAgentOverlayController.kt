package com.droidmcp.agent.service

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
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
import com.droidmcp.agent.domain.PillAnchorPosition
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hardware-native compact overlay host for the unified [AgentPill] composable.
 *
 * Architectural guarantees:
 * 1. **Zero horizontal touch-blocking**: Applies [WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE]
 *    during all passive states (`Idle`, `Executing`, `Done`, `Error`) so 100% of taps across the
 *    top bar pass straight through to underlying apps. Touch interception is enabled ONLY on
 *    discrete entry into `AwaitingHitl` — zero per-frame `WindowManager.updateViewLayout` churn.
 * 2. **Clean below-status-bar anchor**: Places the overlay strictly below `max(statusBarTop, cutoutSafeTop)`
 *    plus the user-configured fine Y-offset (default `4.dp`) using `FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`
 *    so `TYPE_APPLICATION_OVERLAY` never clips behind the system status bar on any OEM.
 * 3. **Screenshot invisibility**: Reacts instantaneously to [AgentActivityBus.temporarilyHidden]
 *    by dropping `composeView.alpha = 0f` during `take_screenshot` capture so the pill never
 *    obscures top UI elements read by connected AI models.
 */
@Singleton
class DynamicAgentOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val activityBus: AgentActivityBus,
    private val tunnelManager: TunnelManager,
    private val configStore: SecureConfigStore,
    private val sensitiveOverlayGuard: SensitiveOverlayGuard
) : HitlPrompter {

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var layoutObserverJob: Job? = null
    private var visibilityObserverJob: Job? = null
    private var sensitiveObserverJob: Job? = null
    private var configCallbacks: ComponentCallbacks? = null

    @Volatile
    private var desiredAttached: Boolean = false

    private val _isOverlayAttached = MutableStateFlow(false)
    val isOverlayAttached: StateFlow<Boolean> = _isOverlayAttached.asStateFlow()

    private val _anchorGeometry = MutableStateFlow(CutoutAnchorGeometry.Default)

    suspend fun attachIfPermitted() = withContext(Dispatchers.Main) {
        if (!Settings.canDrawOverlays(context)) {
            desiredAttached = false
            _isOverlayAttached.value = false
            removeWindowNow()
            return@withContext
        }
        desiredAttached = true
        ensureSensitiveObserver()
        if (sensitiveOverlayGuard.isSensitiveForeground.value) {
            // Suspend completely over password managers, banking apps & system security prompts
            removeWindowNow()
            return@withContext
        }
        attachWindowNow()
    }

    private fun ensureSensitiveObserver() {
        if (sensitiveObserverJob?.isActive == true) return
        sensitiveObserverJob = mainScope.launch {
            sensitiveOverlayGuard.isSensitiveForeground.collect { isSensitive ->
                if (isSensitive) {
                    if (composeView != null) {
                        Log.d(TAG, "Suspending AgentPill overlay over sensitive app (removeViewImmediate)")
                        removeWindowNow()
                    }
                } else if (desiredAttached && composeView == null && Settings.canDrawOverlays(context)) {
                    Log.d(TAG, "Resuming AgentPill overlay after leaving sensitive app")
                    attachWindowNow()
                }
            }
        }
    }

    private fun attachWindowNow() {
        if (composeView != null) return
        if (!Settings.canDrawOverlays(context)) {
            _isOverlayAttached.value = false
            return
        }
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val owner = OverlayLifecycleOwner().apply { onCreate(); onResume() }

            val cfg = configStore.config.value
            val density = context.resources.displayMetrics.density
            val screenWidthPx = currentScreenWidthPx(wm)
            val geometry = resolveOverlayAnchor(wm, screenWidthPx, density, cfg.pillAnchorPosition, cfg.pillOffsetYDp)
            _anchorGeometry.value = geometry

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
                title = com.droidmcp.agent.accessibility.McpAccessibilityService.OVERLAY_TITLE_DYNAMIC_PILL
                gravity = gravityForPosition(cfg.pillAnchorPosition)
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
                alpha = if (activityBus.temporarilyHidden.value) 0f else 1f
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    val liveCfg by configStore.config.collectAsState()
                    DroidMcpTheme(darkTheme = liveCfg.darkTheme) {
                        val state by activityBus.pillState.collectAsState()
                        val hidden by activityBus.temporarilyHidden.collectAsState()
                        val tunnel by tunnelManager.state.collectAsState()
                        val anchor by _anchorGeometry.collectAsState()
                        val alignment = when (liveCfg.pillAnchorPosition) {
                            PillAnchorPosition.TOP_LEFT -> Alignment.TopStart
                            PillAnchorPosition.TOP_RIGHT -> Alignment.TopEnd
                            PillAnchorPosition.TOP_CENTER -> Alignment.TopCenter
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    clip = false
                                    alpha = if (hidden) 0f else 1f
                                },
                            contentAlignment = alignment
                        ) {
                            AgentPill(
                                state = state,
                                tunnelState = tunnel,
                                tunnelProvider = liveCfg.tunnelProvider,
                                isVisible = !hidden,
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

            startObservers()
        }.onFailure { err ->
            _isOverlayAttached.value = false
            Log.w(TAG, "Unable to attach DynamicAgentPill overlay: ${err.message}")
        }
    }

    private fun startObservers() {
        layoutObserverJob?.cancel()
        layoutObserverJob = mainScope.launch {
            combine(
                activityBus.pillState.map { isInteractivePillState(it) }.distinctUntilChanged(),
                configStore.config.map { it.pillAnchorPosition to it.pillOffsetYDp }.distinctUntilChanged()
            ) { interactive, (position, offsetYDp) ->
                Triple(interactive, position, offsetYDp)
            }.collect { (interactive, position, offsetYDp) ->
                applyWindowLayout(interactive, position, offsetYDp)
            }
        }

        visibilityObserverJob?.cancel()
        visibilityObserverJob = mainScope.launch {
            activityBus.temporarilyHidden.collect { hidden ->
                composeView?.alpha = if (hidden) 0f else 1f
            }
        }

        registerConfigCallbacks()
    }

    private fun registerConfigCallbacks() {
        unregisterConfigCallbacks()
        val cb = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                recomputeLayoutForCurrentDisplay()
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        }
        configCallbacks = cb
        runCatching { context.applicationContext.registerComponentCallbacks(cb) }
    }

    private fun unregisterConfigCallbacks() {
        val cb = configCallbacks ?: return
        configCallbacks = null
        runCatching { context.applicationContext.unregisterComponentCallbacks(cb) }
    }

    /**
     * Recomputes overlay anchor, width, and insets immediately when orientation or display
     * metrics change — even while the pill is resting in `Idle`.
     */
    internal fun recomputeLayoutForCurrentDisplay() {
        mainScope.launch {
            val cfg = configStore.config.value
            val interactive = isInteractivePillState(activityBus.pillState.value)
            applyWindowLayout(interactive, cfg.pillAnchorPosition, cfg.pillOffsetYDp)
        }
    }

    private fun applyWindowLayout(
        isInteractive: Boolean,
        position: PillAnchorPosition,
        offsetYDp: Int
    ) {
        val wm = windowManager ?: return
        val view = composeView ?: return
        val params = layoutParams ?: return
        val targetFlags = computeOverlayWindowFlags(isInteractive)
        val targetGravity = gravityForPosition(position)

        val density = context.resources.displayMetrics.density
        val screenWidthPx = currentScreenWidthPx(wm)
        val updatedGeometry = resolveOverlayAnchor(wm, screenWidthPx, density, position, offsetYDp)
        val maxOverlayWidthPx = (OVERLAY_CONTAINER_WIDTH_DP * density).toInt()
        val targetWidthPx = minOf(maxOverlayWidthPx, screenWidthPx).coerceAtLeast(1)

        val changed = params.flags != targetFlags ||
            params.gravity != targetGravity ||
            params.y != updatedGeometry.topOffsetPx ||
            params.x != updatedGeometry.horizontalOffsetPx ||
            params.width != targetWidthPx

        if (changed) {
            params.flags = targetFlags
            params.gravity = targetGravity
            params.x = updatedGeometry.horizontalOffsetPx
            params.y = updatedGeometry.topOffsetPx
            params.width = targetWidthPx
            _anchorGeometry.value = updatedGeometry
            runCatching { wm.updateViewLayout(view, params) }
                .onFailure { err -> Log.w(TAG, "updateViewLayout failed: ${err.message}") }
        }
    }

    private fun removeWindowNow() {
        unregisterConfigCallbacks()
        layoutObserverJob?.cancel()
        layoutObserverJob = null
        visibilityObserverJob?.cancel()
        visibilityObserverJob = null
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
        desiredAttached = false
        sensitiveObserverJob?.cancel()
        sensitiveObserverJob = null
        mainScope.launch {
            removeWindowNow()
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

    private fun resolveOverlayAnchor(
        wm: WindowManager,
        screenWidthPx: Int,
        density: Float,
        position: PillAnchorPosition,
        offsetYDp: Int
    ): CutoutAnchorGeometry {
        var topCutoutSafeInsetPx = 0
        var statusBarHeightPx = 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowInsets = wm.currentWindowMetrics.windowInsets
            statusBarHeightPx = windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            val cutout = windowInsets.displayCutout
            if (cutout != null) {
                topCutoutSafeInsetPx = cutout.safeInsetTop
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

        return computeBelowStatusBarAnchor(
            screenWidthPx = screenWidthPx,
            statusBarHeightPx = statusBarHeightPx,
            topCutoutSafeInsetPx = topCutoutSafeInsetPx,
            density = density,
            anchorPosition = position,
            offsetYDp = offsetYDp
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
        private const val OVERLAY_CONTAINER_WIDTH_DP = 356f
        private const val DEFAULT_STATUS_BAR_DP = 32f
        private const val EDGE_MARGIN_DP = 10f

        /**
         * Only interactive states (`AwaitingHitl`) intercept touch events. All passive states
         * (`Idle`, `Executing`, `Done`, `Error`) pass 100% of taps straight through to apps beneath.
         */
        fun isInteractivePillState(state: AgentPillState): Boolean =
            state is AgentPillState.AwaitingHitl

        fun gravityForPosition(position: PillAnchorPosition): Int = when (position) {
            PillAnchorPosition.TOP_LEFT -> Gravity.TOP or Gravity.START
            PillAnchorPosition.TOP_RIGHT -> Gravity.TOP or Gravity.END
            PillAnchorPosition.TOP_CENTER -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
        }

        /**
         * Builds the `WindowManager.LayoutParams` flags for the compact overlay.
         * - Always includes `FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_NOT_TOUCH_MODAL`
         *   so `params.y` uses exact physical screen coordinates from y=0 without OEM double-offsetting.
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
         * Anchors the compact overlay cleanly BELOW the system status bar / display cutout
         * (`max(statusBarHeightPx, topCutoutSafeInsetPx) + offsetYDp`) so `TYPE_APPLICATION_OVERLAY`
         * never clips behind the status bar while staying compact and out of the way.
         */
        fun computeBelowStatusBarAnchor(
            screenWidthPx: Int,
            statusBarHeightPx: Int,
            topCutoutSafeInsetPx: Int = 0,
            density: Float,
            anchorPosition: PillAnchorPosition = PillAnchorPosition.TOP_CENTER,
            offsetYDp: Int = 4
        ): CutoutAnchorGeometry {
            val safeDensity = density.coerceAtLeast(1f)
            val effectiveStatusBarPx = statusBarHeightPx.coerceAtLeast((DEFAULT_STATUS_BAR_DP * safeDensity).toInt())
            val safeTopInsetPx = maxOf(effectiveStatusBarPx, topCutoutSafeInsetPx.coerceAtLeast(0))
            val extraOffsetPx = (offsetYDp.coerceIn(0, 48) * safeDensity).toInt()
            val topOffsetPx = safeTopInsetPx + extraOffsetPx
            val edgeMarginPx = if (anchorPosition == PillAnchorPosition.TOP_CENTER) {
                0
            } else {
                (EDGE_MARGIN_DP * safeDensity).toInt()
            }

            return CutoutAnchorGeometry(
                topOffsetPx = topOffsetPx,
                horizontalOffsetPx = edgeMarginPx,
                cutoutWidthDp = 0f,
                cutoutHeightDp = 0f,
                idleCapsuleHeightDp = 22f,
                hasCenterCutout = false,
                anchorPosition = anchorPosition
            )
        }

        /**
         * Compatibility overload delegating to [computeBelowStatusBarAnchor].
         */
        fun computeCutoutAnchor(
            screenWidthPx: Int,
            statusBarHeightPx: Int,
            topCutoutRect: Rect?,
            density: Float,
            anchorPosition: PillAnchorPosition = PillAnchorPosition.TOP_CENTER,
            offsetYDp: Int = 4
        ): CutoutAnchorGeometry {
            val cutoutBottom = topCutoutRect?.bottom?.coerceAtLeast(0) ?: 0
            return computeBelowStatusBarAnchor(
                screenWidthPx = screenWidthPx,
                statusBarHeightPx = statusBarHeightPx,
                topCutoutSafeInsetPx = cutoutBottom,
                density = density,
                anchorPosition = anchorPosition,
                offsetYDp = offsetYDp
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
