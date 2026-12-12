package com.droidmcp.agent.service

import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Dedicated `TYPE_APPLICATION_OVERLAY` controller for the Floating Gemini Live Control Dock.
 *
 * Architectural guarantees:
 * 1. **Tight `WRAP_CONTENT × WRAP_CONTENT` window bounds**: Never occupies `MATCH_PARENT`, and
 *    keeps `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN` at rest so 100%
 *    of touches outside the compact floating dock pass straight through to underlying apps.
 * 2. **Dynamic keyboard focus for quick `TEXT` prompt**: Clears `FLAG_NOT_FOCUSABLE` ONLY while
 *    the 1-line inline text field is expanded, then restores `FLAG_NOT_FOCUSABLE` immediately on
 *    send/dismiss.
 * 3. **Zero-obstruction over sensitive apps (`SensitiveOverlayGuard`)**: Completely removes the
 *    window from `WindowManager` (`removeViewImmediate`) whenever a Privacy Shield app or Android
 *    permission/credential/biometric prompt is in the foreground, and re-attaches automatically
 *    after leaving.
 * 4. **Screenshot invisibility**: Drops `alpha = 0f` whenever [AgentActivityBus.temporarilyHidden]
 *    is active during `take_screenshot`.
 * 5. **Draggable & Collapsible**: Smoothly drags across safe screen bounds and collapses into a
 *    compact 56dp optical-glass Live orb so it never blocks another app's bottom navigation bar.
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

    private var monitorJob: Job? = null
    private var visibilityJob: Job? = null
    private var focusJob: Job? = null

    private val _inGeminiLiveScreen = MutableStateFlow(false)
    private val _collapsed = MutableStateFlow(false)
    private val _textInputExpanded = MutableStateFlow(false)
    private val _isAttached = MutableStateFlow(false)
    val isAttached: StateFlow<Boolean> = _isAttached.asStateFlow()

    // Persisted drag offset within the current session (x = offset from center, y = offset up from bottom)
    private var savedOffsetX: Int? = null
    private var savedOffsetY: Int? = null

    /**
     * Called by [MainActivity] when entering/leaving the full-screen Gemini Live route or when
     * the activity moves to background (`ON_STOP`) so the floating dock automatically appears the
     * moment the user leaves DroidMCP's Live screen for another app.
     */
    fun setInGeminiLiveScreen(inLiveScreen: Boolean) {
        _inGeminiLiveScreen.value = inLiveScreen
        if (inLiveScreen) {
            _textInputExpanded.value = false
        }
    }

    /**
     * Starts reactive monitoring of Live session state, user preference, screen context, and
     * [SensitiveOverlayGuard]. Idempotent and safe to call multiple times.
     */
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
            val (minY, maxY, maxX) = computeSafeBounds(wm, density)
            val initialX = (savedOffsetX ?: 0).coerceIn(-maxX, maxX)
            val initialY = (savedOffsetY ?: minY).coerceIn(minY, maxY)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                computeFloatingDockFlags(needsKeyboardFocus = _textInputExpanded.value),
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                x = initialX
                y = initialY
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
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
                    val cfg by configStore.config.collectAsState()
                    DroidMcpTheme(darkTheme = cfg.darkTheme) {
                        val liveState by geminiLiveController.get().uiState.collectAsState()
                        val collapsed by _collapsed.collectAsState()
                        val textExpanded by _textInputExpanded.collectAsState()
                        val hidden by activityBus.temporarilyHidden.collectAsState()

                        FloatingGeminiLiveDockContent(
                            liveState = liveState,
                            collapsed = collapsed,
                            textInputExpanded = textExpanded,
                            onToggleCollapsed = {
                                _collapsed.value = !_collapsed.value
                                if (_collapsed.value) _textInputExpanded.value = false
                            },
                            onSetTextInputExpanded = { expanded ->
                                _textInputExpanded.value = expanded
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
                            onOpenLiveScreen = { openFullLiveScreen() },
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

            startWindowObservers()
            Log.d(TAG, "Attached Floating Gemini Live Dock (x=$initialX, y=$initialY)")
        }.onFailure { err ->
            _isAttached.value = false
            Log.w(TAG, "Unable to attach Floating Gemini Live Dock: ${err.message}")
        }
    }

    private fun startWindowObservers() {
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
        val targetFlags = computeFloatingDockFlags(needsKeyboardFocus)
        if (params.flags != targetFlags) {
            params.flags = targetFlags
            params.softInputMode = if (needsKeyboardFocus) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
            }
            runCatching { wm.updateViewLayout(view, params) }
                .onFailure { Log.w(TAG, "Failed updating floating dock flags: ${it.message}") }
        }
    }

    private fun updateDragPosition(dxPx: Float, dyPx: Float) {
        val wm = windowManager ?: return
        val view = composeView ?: return
        val params = layoutParams ?: return
        val density = context.resources.displayMetrics.density
        val (minY, maxY, maxX) = computeSafeBounds(wm, density)

        // Gravity.BOTTOM measures y upward from the bottom edge -> subtract dyPx!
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
        // Gently snap near center horizontally when expanded so it feels crisp and intentional
        if (!_collapsed.value && kotlin.math.abs(targetX) < (24 * density).toInt()) {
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

    private fun openFullLiveScreen() {
        runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_GEMINI_LIVE, true)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            Log.w(TAG, "Failed opening Gemini Live screen from floating dock: ${err.message}")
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
        val maxY = (screenH - topInset - (132 * density).toInt()).coerceAtLeast(minY + 1)
        val halfDockWidthPx = if (_collapsed.value) (38 * density).toInt() else (140 * density).toInt()
        val maxX = ((screenW / 2) - halfDockWidthPx - (8 * density).toInt()).coerceAtLeast(0)
        return Triple(minY, maxY, maxX)
    }

    private data class Quad(val w: Int, val h: Int, val top: Int, val bottom: Int)

    private fun unregisterConfigCallbacks() {
        val cb = configCallbacks ?: return
        configCallbacks = null
        runCatching { context.applicationContext.unregisterComponentCallbacks(cb) }
    }

    private fun removeWindowNow() {
        unregisterConfigCallbacks()
        visibilityJob?.cancel()
        visibilityJob = null
        focusJob?.cancel()
        focusJob = null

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
        Log.d(TAG, "Detached Floating Gemini Live Dock (removeViewImmediate)")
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
        private const val TAG = "GeminiLiveFloatDock"

        /**
         * Pure visibility predicate for unit testing and deterministic attachment/detachment.
         * Guarantees zero overlay presence on sensitive apps, when disabled, when Live is idle,
         * or while the user is already inside [com.droidmcp.agent.ui.screens.GeminiLiveScreen].
         */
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
         * Tight non-blocking flags at rest; clears `FLAG_NOT_FOCUSABLE` ONLY while the inline
         * quick-prompt text input is expanded so the IME opens cleanly.
         */
        fun computeFloatingDockFlags(needsKeyboardFocus: Boolean): Int {
            val base = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            return if (needsKeyboardFocus) {
                base
            } else {
                base or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
        }
    }
}
