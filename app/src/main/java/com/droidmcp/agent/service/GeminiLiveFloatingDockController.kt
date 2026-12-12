package com.droidmcp.agent.service

import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.droidmcp.agent.accessibility.McpAccessibilityService
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.live.GeminiLiveSessionController
import com.droidmcp.agent.live.LiveSessionStatus
import com.droidmcp.agent.security.AgentActivityBus
import com.droidmcp.agent.ui.screens.FloatingGeminiLiveDockContent
import com.example.MainActivity
import com.example.ui.theme.DroidMcpTheme
import dagger.Lazy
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.function.Consumer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dedicated `TYPE_APPLICATION_OVERLAY` controller for the Floating Voice Control HUD.
 *
 * Architectural guarantees:
 * 1. **Invisible to Agent, Normal to User**:
 *    - Window tagged with [McpAccessibilityService.OVERLAY_TITLE_VOICE_HUD] so accessibility tools
 *      never inspect or read HUD nodes.
 *    - Android 14+ per-window screenshots exclude it automatically without alpha blinking.
 *    - During coordinate gestures (`tap`, `swipe`, `scroll_to`) that intersect the HUD's live
 *      screen [Rect], [withAgentGesturePassthrough] transiently applies `FLAG_NOT_TOUCHABLE`
 *      for the exact gesture duration (never touching `alpha` or visibility!).
 * 2. **Android 12+ Hardware Cross-Window Blur**:
 *    - Enables `FLAG_BLUR_BEHIND` + `blurBehindRadius` when `wm.isCrossWindowBlurEnabled` is true,
 *      clipped cleanly to the capsule/orb silhouette via [ViewOutlineProvider], with a clean
 *      frosted glass fallback on older devices or when blur is disabled.
 * 3. **Zero-obstruction over sensitive apps (`SensitiveOverlayGuard`)**:
 *    - Removes the window immediately (`removeViewImmediate`) over Privacy Shield apps and system
 *      permission/credential/biometric dialogs, re-attaching automatically afterward.
 */
@Singleton
class GeminiLiveFloatingDockController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val geminiLiveController: Lazy<GeminiLiveSessionController>,
    private val configStore: SecureConfigStore,
    private val sensitiveOverlayGuard: SensitiveOverlayGuard,
    private val activityBus: AgentActivityBus
) {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: DockLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var configCallbacks: ComponentCallbacks? = null
    private var blurEnabledListener: Consumer<Boolean>? = null

    private var monitorJob: Job? = null
    private var visibilityJob: Job? = null
    private var focusJob: Job? = null

    private val _inGeminiLiveScreen = MutableStateFlow(false)
    private val _collapsed = MutableStateFlow(false)
    private val _textInputExpanded = MutableStateFlow(false)
    private val _crossWindowBlurEnabled = MutableStateFlow(false)
    private val _isAttached = MutableStateFlow(false)
    val isAttached: StateFlow<Boolean> = _isAttached.asStateFlow()

    @Volatile
    private var agentPassthroughActive: Boolean = false

    // Persisted drag offset within the current session (x = offset from center, y = offset up from bottom)
    private var savedOffsetX: Int? = null
    private var savedOffsetY: Int? = null

    fun setInGeminiLiveScreen(inLiveScreen: Boolean) {
        _inGeminiLiveScreen.value = inLiveScreen
        if (inLiveScreen) {
            _textInputExpanded.value = false
        }
    }

    fun startMonitoring() {
        if (monitorJob?.isActive == true) return
        monitorJob = mainScope.launch {
            combine(
                geminiLiveController.get().uiState
                    .map { it.isConnected || it.status == LiveSessionStatus.CONNECTING }
                    .distinctUntilChanged(),
                configStore.config
                    .map { it.geminiLiveFloatDockEnabled }
                    .distinctUntilChanged(),
                _inGeminiLiveScreen,
                sensitiveOverlayGuard.isSensitiveForeground
            ) { liveActive, floatEnabled, inLiveScreen, isSensitive ->
                shouldShowFloatingDock(
                    isLiveSessionActive = liveActive,
                    floatDockEnabled = floatEnabled,
                    isInGeminiLiveScreen = inLiveScreen,
                    isSensitiveForeground = isSensitive,
                    canDrawOverlays = Settings.canDrawOverlays(context)
                )
            }
                .distinctUntilChanged()
                .collect { shouldShow ->
                    if (shouldShow) {
                        attachWindowNow()
                    } else {
                        _textInputExpanded.value = false
                        removeWindowNow()
                    }
                }
        }
    }

    fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
        _textInputExpanded.value = false
        _collapsed.value = false
        mainScope.launch {
            removeWindowNow()
        }
    }

    /**
     * Returns the Floating HUD's live screen-space bounding rectangle, or `null` when detached.
     */
    fun currentScreenBounds(): Rect? {
        val view = composeView ?: return null
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        val loc = IntArray(2)
        runCatching { view.getLocationOnScreen(loc) }.onFailure { return null }
        return Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
    }

    /**
     * Runs an agent gesture [block] and, ONLY if [points] intersect the attached Floating HUD,
     * temporarily applies `FLAG_NOT_TOUCHABLE` for the duration of the gesture — letting the
     * agent's tap or swipe phase cleanly through to the app underneath with ZERO visual blink.
     */
    suspend fun <T> withAgentGesturePassthrough(
        points: List<Pair<Float, Float>>,
        block: suspend () -> T
    ): T {
        val bounds = withContext(Dispatchers.Main.immediate) { currentScreenBounds() }
        if (bounds == null || !gestureIntersectsRect(points, bounds)) {
            return block()
        }
        withContext(Dispatchers.Main.immediate) {
            agentPassthroughActive = true
            applyWindowFlags(needsKeyboardFocus = _textInputExpanded.value)
        }
        return try {
            // Brief 1-frame settle so Android InputDispatcher commits FLAG_NOT_TOUCHABLE before dispatchGesture
            delay(18L)
            block()
        } finally {
            withContext(Dispatchers.Main.immediate) {
                agentPassthroughActive = false
                applyWindowFlags(needsKeyboardFocus = _textInputExpanded.value)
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
            val owner = DockLifecycleOwner().apply { onCreate(); onResume() }
            val density = context.resources.displayMetrics.density
            val blurEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)
            } else {
                false
            }
            _crossWindowBlurEnabled.value = blurEnabled

            val (minY, maxY, maxX) = computeSafeBounds(wm, density)
            val initialX = (savedOffsetX ?: 0).coerceIn(-maxX, maxX)
            val initialY = (savedOffsetY ?: minY).coerceIn(minY, maxY)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                computeFloatingDockFlags(
                    needsKeyboardFocus = _textInputExpanded.value,
                    agentPassthrough = agentPassthroughActive,
                    crossWindowBlur = blurEnabled
                ),
                PixelFormat.TRANSLUCENT
            ).apply {
                title = McpAccessibilityService.OVERLAY_TITLE_VOICE_HUD
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                x = initialX
                y = initialY
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurEnabled) {
                    blurBehindRadius = (HUD_BLUR_RADIUS_DP * density).toInt()
                }
            }

            val view = ComposeView(context).apply {
                clipChildren = false
                clipToPadding = false
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(target: View, outline: Outline) {
                        if (target.width <= 0 || target.height <= 0) return
                        val radius = if (_collapsed.value) {
                            minOf(target.width, target.height) / 2f
                        } else {
                            (28f * density).coerceAtMost(minOf(target.width, target.height) / 2f)
                        }
                        outline.setRoundRect(0, 0, target.width, target.height, radius)
                    }
                }
                clipToOutline = true
                alpha = if (activityBus.temporarilyHidden.value) 0f else 1f
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    val cfg by configStore.config.collectAsState()
                    DroidMcpTheme(darkTheme = cfg.darkTheme) {
                        val liveState by geminiLiveController.get().uiState.collectAsState()
                        val collapsed by _collapsed.collectAsState()
                        val textExpanded by _textInputExpanded.collectAsState()
                        val hidden by activityBus.temporarilyHidden.collectAsState()
                        val hardwareBlur by _crossWindowBlurEnabled.collectAsState()

                        FloatingGeminiLiveDockContent(
                            liveState = liveState,
                            collapsed = collapsed,
                            textInputExpanded = textExpanded,
                            hardwareBlurEnabled = hardwareBlur,
                            onToggleCollapsed = {
                                val nextCollapsed = !_collapsed.value
                                _collapsed.value = nextCollapsed
                                if (nextCollapsed) _textInputExpanded.value = false
                                composeView?.post {
                                    composeView?.invalidateOutline()
                                    clampAndSnapPosition()
                                }
                            },
                            onSetTextInputExpanded = { expanded ->
                                _textInputExpanded.value = expanded
                                composeView?.post { composeView?.invalidateOutline() }
                            },
                            onToggleMicMute = { geminiLiveController.get().toggleMicMute() },
                            onTogglePause = { geminiLiveController.get().togglePause() },
                            onStopOrReconnect = {
                                val st = geminiLiveController.get().uiState.value
                                if (st.isConnected || st.status == LiveSessionStatus.CONNECTING) {
                                    geminiLiveController.get().stopSession()
                                } else {
                                    geminiLiveController.get().startSession(voiceEnabled = true)
                                }
                            },
                            onToggleSpeakerMute = { geminiLiveController.get().toggleSpeakerMute() },
                            onInterrupt = { geminiLiveController.get().interruptPlayback() },
                            onSendText = { prompt ->
                                geminiLiveController.get().sendTextPrompt(prompt)
                            },
                            onOpenLiveScreen = { openFullVoiceScreen() },
                            onDragBy = { dx, dy -> updateDragPosition(dx, dy) },
                            onDragEnd = { clampAndSnapPosition() },
                            modifier = Modifier.graphicsLayer {
                                clip = false
                                alpha = if (hidden) 0f else 1f
                            }
                        )
                    }
                }
            }

            wm.addView(view, params)
            windowManager = wm
            composeView = view
            lifecycleOwner = owner
            layoutParams = params
            _isAttached.value = true

            startWindowObservers(wm)
            Log.d(TAG, "Attached Floating Voice Control HUD (x=$initialX, y=$initialY, blur=$blurEnabled)")
        }.onFailure { err ->
            _isAttached.value = false
            Log.w(TAG, "Unable to attach Floating Voice Control HUD: ${err.message}")
        }
    }

    private fun startWindowObservers(wm: WindowManager) {
        visibilityJob?.cancel()
        visibilityJob = mainScope.launch {
            activityBus.temporarilyHidden.collect { hidden ->
                composeView?.alpha = if (hidden) 0f else 1f
            }
        }

        focusJob?.cancel()
        focusJob = mainScope.launch {
            _textInputExpanded.collect { needsFocus ->
                applyWindowFlags(needsKeyboardFocus = needsFocus)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            unregisterBlurListener()
            val listener = Consumer<Boolean> { enabled ->
                mainScope.launch {
                    _crossWindowBlurEnabled.value = enabled
                    applyWindowFlags(needsKeyboardFocus = _textInputExpanded.value)
                }
            }
            blurEnabledListener = listener
            runCatching { wm.addCrossWindowBlurEnabledListener(context.mainExecutor, listener) }
        }

        unregisterConfigCallbacks()
        val cb = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                mainScope.launch { clampAndSnapPosition() }
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        }
        configCallbacks = cb
        runCatching { context.applicationContext.registerComponentCallbacks(cb) }
    }

    private fun applyWindowFlags(needsKeyboardFocus: Boolean) {
        val wm = windowManager ?: return
        val view = composeView ?: return
        val params = layoutParams ?: return
        val blurActive = _crossWindowBlurEnabled.value && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val targetFlags = computeFloatingDockFlags(
            needsKeyboardFocus = needsKeyboardFocus,
            agentPassthrough = agentPassthroughActive,
            crossWindowBlur = blurActive
        )
        val targetSoftInput = if (needsKeyboardFocus) {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }
        val density = context.resources.displayMetrics.density
        val targetBlurRadius = if (blurActive) (HUD_BLUR_RADIUS_DP * density).toInt() else 0

        val blurChanged = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.blurBehindRadius != targetBlurRadius
        } else {
            false
        }

        if (params.flags != targetFlags || params.softInputMode != targetSoftInput || blurChanged) {
            params.flags = targetFlags
            params.softInputMode = targetSoftInput
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                params.blurBehindRadius = targetBlurRadius
            }
            runCatching { wm.updateViewLayout(view, params) }
                .onFailure { Log.w(TAG, "Failed updating floating HUD flags: ${it.message}") }
        }
    }

    private fun updateDragPosition(dxPx: Float, dyPx: Float) {
        val wm = windowManager ?: return
        val view = composeView ?: return
        val params = layoutParams ?: return
        val density = context.resources.displayMetrics.density
        val (minY, maxY, maxX) = computeSafeBounds(wm, density)

        // Gravity.BOTTOM measures y upward from the bottom edge -> subtract dyPx
        val nextX = (params.x + dxPx.roundToInt()).coerceIn(-maxX, maxX)
        val nextY = (params.y - dyPx.roundToInt()).coerceIn(minY, maxY)
        if (nextX != params.x || nextY != params.y) {
            params.x = nextX
            params.y = nextY
            savedOffsetX = nextX
            savedOffsetY = nextY
            runCatching { wm.updateViewLayout(view, params) }
        }
    }

    private fun clampAndSnapPosition() {
        val wm = windowManager ?: return
        val view = composeView ?: return
        val params = layoutParams ?: return
        val density = context.resources.displayMetrics.density
        val (minY, maxY, maxX) = computeSafeBounds(wm, density)

        var targetX = params.x.coerceIn(-maxX, maxX)
        val targetY = params.y.coerceIn(minY, maxY)
        if (!_collapsed.value && abs(targetX) < (24 * density).toInt()) {
            targetX = 0
        }
        if (targetX != params.x || targetY != params.y) {
            params.x = targetX
            params.y = targetY
            savedOffsetX = targetX
            savedOffsetY = targetY
            runCatching { wm.updateViewLayout(view, params) }
        }
    }

    private fun openFullVoiceScreen() {
        runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_GEMINI_LIVE, true)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            Log.w(TAG, "Failed opening Voice Control screen from floating HUD: ${err.message}")
        }
    }

    private fun computeSafeBounds(wm: WindowManager, density: Float): Triple<Int, Int, Int> {
        val (screenW, screenH, topInset, bottomInset) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout()
            )
            Quad(bounds.width(), bounds.height(), insets.top, insets.bottom)
        } else {
            val dm = context.resources.displayMetrics
            Quad(dm.widthPixels, dm.heightPixels, (32 * density).toInt(), (48 * density).toInt())
        }
        val minY = bottomInset + (12 * density).toInt()
        val maxY = (screenH - topInset - (128 * density).toInt()).coerceAtLeast(minY + 1)
        val halfDockWidthPx = if (_collapsed.value) (34 * density).toInt() else (136 * density).toInt()
        val maxX = ((screenW / 2) - halfDockWidthPx - (8 * density).toInt()).coerceAtLeast(0)
        return Triple(minY, maxY, maxX)
    }

    private data class Quad(val w: Int, val h: Int, val top: Int, val bottom: Int)

    private fun unregisterConfigCallbacks() {
        val cb = configCallbacks ?: return
        configCallbacks = null
        runCatching { context.applicationContext.unregisterComponentCallbacks(cb) }
    }

    private fun unregisterBlurListener() {
        val listener = blurEnabledListener ?: return
        blurEnabledListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { windowManager?.removeCrossWindowBlurEnabledListener(listener) }
        }
    }

    private fun removeWindowNow() {
        unregisterConfigCallbacks()
        unregisterBlurListener()
        visibilityJob?.cancel()
        visibilityJob = null
        focusJob?.cancel()
        focusJob = null
        agentPassthroughActive = false

        val view = composeView ?: run {
            _isAttached.value = false
            return
        }
        val wm = windowManager
        val owner = lifecycleOwner
        composeView = null
        windowManager = null
        lifecycleOwner = null
        layoutParams = null
        _isAttached.value = false

        runCatching { wm?.removeViewImmediate(view) }
            .onFailure {
                runCatching {
                    view.post { runCatching { wm?.removeViewImmediate(view) } }
                }
            }
        runCatching { owner?.onDestroy() }
        Log.d(TAG, "Detached Floating Voice Control HUD (removeViewImmediate)")
    }

    private class DockLifecycleOwner :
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
        private const val TAG = "VoiceControlFloatHud"
        private const val HUD_BLUR_RADIUS_DP = 24f

        fun shouldShowFloatingDock(
            isLiveSessionActive: Boolean,
            floatDockEnabled: Boolean,
            isInGeminiLiveScreen: Boolean,
            isSensitiveForeground: Boolean,
            canDrawOverlays: Boolean
        ): Boolean = isLiveSessionActive &&
            floatDockEnabled &&
            !isInGeminiLiveScreen &&
            !isSensitiveForeground &&
            canDrawOverlays

        /**
         * Tight non-blocking flags at rest:
         * - Clears `FLAG_NOT_FOCUSABLE` ONLY while inline silent text input is expanded.
         * - Adds `FLAG_NOT_TOUCHABLE` transiently during agent coordinate gestures intersecting HUD.
         * - Adds `FLAG_BLUR_BEHIND` when Android 12+ cross-window blur is enabled.
         */
        fun computeFloatingDockFlags(
            needsKeyboardFocus: Boolean,
            agentPassthrough: Boolean = false,
            crossWindowBlur: Boolean = false
        ): Int {
            var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (!needsKeyboardFocus) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            if (agentPassthrough) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            if (crossWindowBlur) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            }
            return flags
        }

        fun pointIntersectsRect(
            x: Float,
            y: Float,
            rect: Rect?,
            paddingPx: Int = 16
        ): Boolean {
            if (rect == null || rect.width() <= 0 || rect.height() <= 0) return false
            val pad = paddingPx.coerceAtLeast(0).toFloat()
            return x >= rect.left - pad &&
                x <= rect.right + pad &&
                y >= rect.top - pad &&
                y <= rect.bottom + pad
        }

        /**
         * Exact Liang-Barsky segment-vs-AABB intersection so swipes crossing through the HUD
         * (even when both start and end points lie outside) trigger zero-blink phase-through.
         */
        fun segmentIntersectsRect(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            rect: Rect?,
            paddingPx: Int = 16
        ): Boolean {
            if (rect == null || rect.width() <= 0 || rect.height() <= 0) return false
            val pad = paddingPx.coerceAtLeast(0).toFloat()
            val minX = rect.left - pad
            val maxX = rect.right + pad
            val minY = rect.top - pad
            val maxY = rect.bottom + pad

            val dx = x2 - x1
            val dy = y2 - y1
            var t0 = 0f
            var t1 = 1f

            val p = floatArrayOf(-dx, dx, -dy, dy)
            val q = floatArrayOf(x1 - minX, maxX - x1, y1 - minY, maxY - y1)

            for (i in 0..3) {
                if (p[i] == 0f) {
                    if (q[i] < 0f) return false
                } else {
                    val t = q[i] / p[i]
                    if (p[i] < 0f) {
                        if (t > t1) return false
                        if (t > t0) t0 = t
                    } else {
                        if (t < t0) return false
                        if (t < t1) t1 = t
                    }
                }
            }
            return t0 <= t1
        }

        fun gestureIntersectsRect(
            points: List<Pair<Float, Float>>,
            rect: Rect?,
            paddingPx: Int = 16
        ): Boolean {
            if (rect == null || points.isEmpty()) return false
            if (points.size == 1) {
                val (x, y) = points[0]
                return pointIntersectsRect(x, y, rect, paddingPx)
            }
            for (i in 0 until points.lastIndex) {
                val (x1, y1) = points[i]
                val (x2, y2) = points[i + 1]
                if (segmentIntersectsRect(x1, y1, x2, y2, rect, paddingPx)) {
                    return true
                }
            }
            return false
        }
    }
}
