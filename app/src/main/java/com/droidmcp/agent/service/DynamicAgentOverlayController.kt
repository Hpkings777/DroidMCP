package com.droidmcp.agent.service

import android.content.Context
import android.graphics.PixelFormat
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
import com.example.ui.theme.DroidMcpTheme
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * System overlay host for the unified [AgentPill] composable.
 *
 * Renders the exact same [AgentPill] component used in-app (one source of truth), preserves
 * `WindowManager.LayoutParams` non-focusable/lock-screen flags, computes a safe top anchor below
 * status bar & display cutout insets, and exposes [isOverlayAttached] so the in-app Activity
 * never duplicates the pill when the system overlay is active.
 */
@Singleton
class DynamicAgentOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val activityBus: AgentActivityBus,
    private val tunnelManager: TunnelManager,
    private val configStore: SecureConfigStore
) : HitlPrompter {

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private val _isOverlayAttached = MutableStateFlow(false)
    val isOverlayAttached: StateFlow<Boolean> = _isOverlayAttached.asStateFlow()

    suspend fun attachIfPermitted() = withContext(Dispatchers.Main) {
        if (composeView != null) return@withContext
        if (!Settings.canDrawOverlays(context)) {
            _isOverlayAttached.value = false
            return@withContext
        }
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val owner = OverlayLifecycleOwner().apply { onCreate(); onResume() }
            val safeTopOffsetPx = computeSafeTopOffsetPx(wm)

            val density = context.resources.displayMetrics.density
            val maxOverlayWidthPx = (OVERLAY_CONTAINER_WIDTH_DP * density).toInt()
            val screenWidthPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                wm.currentWindowMetrics.bounds.width()
            } else {
                context.resources.displayMetrics.widthPixels
            }
            val fixedWidthPx = minOf(maxOverlayWidthPx, screenWidthPx).coerceAtLeast(1)

            val params = WindowManager.LayoutParams(
                fixedWidthPx,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = safeTopOffsetPx
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm.isCrossWindowBlurEnabled) {
                    blurBehindRadius = 24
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
                                isVisible = true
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
        }.onFailure { err ->
            _isOverlayAttached.value = false
            Log.w(TAG, "Unable to attach DynamicAgentPill overlay: ${err.message}")
        }
    }

    fun detach() {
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
            activityBus.setIdle()
        }
    }

    private fun computeSafeTopOffsetPx(wm: WindowManager): Int {
        val extraMarginPx = (8f * context.resources.displayMetrics.density).toInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = wm.currentWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                )
            if (insets.top > 0) return insets.top + extraMarginPx
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarPx = if (resId > 0) context.resources.getDimensionPixelSize(resId) else 36
        return statusBarPx + extraMarginPx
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
        private const val OVERLAY_CONTAINER_WIDTH_DP = 376f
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
    reducedMotionOverride: Boolean? = null
) {
    AgentPill(
        state = state,
        modifier = modifier,
        tunnelState = tunnelState,
        tunnelProvider = tunnelProvider,
        isVisible = isVisible,
        reducedMotionOverride = reducedMotionOverride
    )
}
