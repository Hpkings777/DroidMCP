package com.droidmcp.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

class McpAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        resolveActiveNonOverlayPackage()?.let { pkg ->
            if (pkg.isNotBlank()) _currentForegroundPackage.value = pkg
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val recorder = if (com.droidmcp.agent.mcp.MacroRecorder.isRecordingActive) {
            com.droidmcp.agent.mcp.MacroRecorder.activeRecorder
        } else {
            null
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                bumpUiEventVersion()
                val activePkg = resolveActiveNonOverlayPackage()
                    ?: event.packageName?.toString()
                val clsName = event.className?.toString().orEmpty()
                if (activePkg == "com.android.systemui") {
                    val isSecurityPrompt = clsName.contains("Biometric", ignoreCase = true) ||
                        clsName.contains("Credential", ignoreCase = true) ||
                        clsName.contains("AuthContainer", ignoreCase = true) ||
                        clsName.contains("Permission", ignoreCase = true)
                    if (isSecurityPrompt) {
                        _currentForegroundPackage.value = "com.android.systemui.biometrics"
                    }
                } else if (!activePkg.isNullOrBlank()) {
                    _currentForegroundPackage.value = activePkg
                    if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                        recorder?.recordAppSwitch(activePkg, packageName)
                    }
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                bumpUiEventVersion()
                if (recorder != null && event.packageName?.toString() != packageName) {
                    val src = runCatching { event.source }.getOrNull()
                    val text = src?.text?.toString()
                        ?: event.text.firstOrNull()?.toString()
                    val desc = src?.contentDescription?.toString()
                        ?: event.contentDescription?.toString()
                    val resId = src?.viewIdResourceName
                    recorder.recordClick(text = text, contentDescription = desc, viewIdResourceName = resId)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                bumpUiEventVersion()
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                bumpUiEventVersion()
                if (recorder != null && event.packageName?.toString() != packageName) {
                    val typed = event.text.joinToString("").trim()
                    if (typed.isNotEmpty()) {
                        recorder.recordTextInput(typed)
                    }
                }
            }
        }
    }

    override fun onInterrupt() {
        // Required override; service remains bound.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        _isConnected.value = false
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isConnected.value = false
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /**
     * Returns all accessibility windows EXCLUDING DroidMCP's own floating HUD, dynamic pill,
     * and action-FX overlay windows so connected agents never inspect or click DroidMCP overlays.
     */
    fun getFilteredWindows(): List<AccessibilityWindowInfo> {
        val ownPkg = packageName
        return runCatching {
            windows.orEmpty().filterNot { window ->
                val winPkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
                val winTitle = runCatching { window.title?.toString() }.getOrNull()
                shouldExcludeWindow(
                    packageName = winPkg,
                    ownPackageName = ownPkg,
                    windowType = window.type,
                    windowTitle = winTitle
                )
            }
        }.getOrDefault(emptyList())
    }

    fun getAllWindowRoots(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        for (window in getFilteredWindows()) {
            val root = runCatching { window.root }.getOrNull()
            if (root != null) {
                result.add(root)
            }
        }
        if (result.isEmpty()) {
            rootInActiveWindow?.let { activeRoot ->
                val win = runCatching { activeRoot.window }.getOrNull()
                val excluded = win != null && shouldExcludeWindow(
                    packageName = activeRoot.packageName?.toString(),
                    ownPackageName = packageName,
                    windowType = win.type,
                    windowTitle = runCatching { win.title?.toString() }.getOrNull()
                )
                if (!excluded) {
                    result.add(activeRoot)
                }
            }
        }
        return result
    }

    /**
     * Finds the active non-overlay `TYPE_APPLICATION` window ID for zero-flicker Android 14+
     * per-window screenshot capture (`takeScreenshotOfWindow`).
     */
    fun findActiveAppWindowId(): Int? {
        val filtered = getFilteredWindows()
        val appWindow = filtered.firstOrNull {
            it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        } ?: filtered.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        return appWindow?.id
    }

    private fun resolveActiveNonOverlayPackage(): String? {
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        if (activeRoot != null) {
            val win = runCatching { activeRoot.window }.getOrNull()
            val excluded = win != null && shouldExcludeWindow(
                packageName = activeRoot.packageName?.toString(),
                ownPackageName = packageName,
                windowType = win.type,
                windowTitle = runCatching { win.title?.toString() }.getOrNull()
            )
            if (!excluded) {
                activeRoot.packageName?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        val appWindow = getFilteredWindows().firstOrNull {
            it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        } ?: getFilteredWindows().firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        return runCatching { appWindow?.root?.packageName?.toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    suspend fun dispatchGestureSuspend(
        gesture: GestureDescription,
        timeoutMs: Long = 5_000L
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    deferred.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    deferred.complete(false)
                }
            },
            null
        )
        if (!dispatched) return false
        return withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
    }

    /**
     * Android 14+ (API 34+) zero-flicker per-window capture: SurfaceFlinger renders strictly the
     * target application window, automatically excluding all `TYPE_APPLICATION_OVERLAY` HUDs and
     * pills with zero alpha-hiding blink and zero settle delay.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    suspend fun captureWindowScreenshotBitmap(
        windowId: Int,
        timeoutMs: Long = 6_000L
    ): Result<Bitmap> {
        val deferred = CompletableDeferred<Result<Bitmap>>()
        takeScreenshotOfWindow(
            windowId,
            mainExecutor,
            createScreenshotCallback(deferred)
        )
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: Result.failure(IllegalStateException("Window screenshot capture timed out after ${timeoutMs}ms"))
    }

    suspend fun captureScreenshotBitmap(timeoutMs: Long = 6_000L): Result<Bitmap> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return Result.failure(
                UnsupportedOperationException("Zero-prompt Accessibility screenshot requires Android 11+ (API 30+).")
            )
        }
        val deferred = CompletableDeferred<Result<Bitmap>>()
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            createScreenshotCallback(deferred)
        )
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: Result.failure(IllegalStateException("Screenshot capture timed out after ${timeoutMs}ms"))
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun createScreenshotCallback(
        deferred: CompletableDeferred<Result<Bitmap>>
    ): TakeScreenshotCallback = object : TakeScreenshotCallback {
        override fun onSuccess(screenshot: ScreenshotResult) {
            val hardwareBuffer = screenshot.hardwareBuffer
            val colorSpace = screenshot.colorSpace
            var wrapped: Bitmap? = null
            try {
                wrapped = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                if (wrapped == null) {
                    deferred.complete(Result.failure(IllegalStateException("Failed to wrap hardware buffer")))
                } else {
                    val softwareCopy = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                    if (softwareCopy == null) {
                        deferred.complete(Result.failure(IllegalStateException("Failed to copy bitmap to software memory")))
                    } else {
                        deferred.complete(Result.success(softwareCopy))
                    }
                }
            } catch (e: Exception) {
                deferred.complete(Result.failure(e))
            } finally {
                wrapped?.recycle()
                runCatching { hardwareBuffer.close() }
            }
        }

        override fun onFailure(errorCode: Int) {
            val reason = when (errorCode) {
                ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "Internal screenshot error"
                ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "Accessibility screenshot capability not granted"
                ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "Screenshot rate limit hit; retry in 1s"
                ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "Invalid display ID"
                ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "Invalid window ID"
                ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "Target window is marked FLAG_SECURE"
                else -> "Screenshot failed (code=$errorCode)"
            }
            deferred.complete(Result.failure(IllegalStateException(reason)))
        }
    }

    companion object {
        const val OVERLAY_TITLE_VOICE_HUD = "DroidMCP_VoiceControl_HUD"
        const val OVERLAY_TITLE_DYNAMIC_PILL = "DroidMCP_DynamicPill"
        const val OVERLAY_TITLE_ACTION_FX = "DroidMCP_ActionFx"

        val OWN_OVERLAY_TITLES: Set<String> = setOf(
            OVERLAY_TITLE_VOICE_HUD,
            OVERLAY_TITLE_DYNAMIC_PILL,
            OVERLAY_TITLE_ACTION_FX
        )

        /**
         * Pure filter predicate determining whether an accessibility window belongs to DroidMCP's
         * own overlay chrome and must be invisible to agent perception tools (`get_accessibility_tree`,
         * `find_nodes`, `extract_screen_text`, `get_current_activity`).
         */
        fun shouldExcludeWindow(
            packageName: String?,
            ownPackageName: String,
            windowType: Int,
            windowTitle: String?
        ): Boolean {
            val cleanTitle = windowTitle?.trim().orEmpty()
            if (cleanTitle in OWN_OVERLAY_TITLES) return true
            if (packageName.isNullOrBlank() || packageName != ownPackageName) return false
            return windowType != AccessibilityWindowInfo.TYPE_APPLICATION
        }

        @Volatile
        var instance: McpAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _currentForegroundPackage = MutableStateFlow<String?>(null)
        val currentForegroundPackage: StateFlow<String?> = _currentForegroundPackage.asStateFlow()

        private val uiEventVersionCounter = java.util.concurrent.atomic.AtomicLong(0L)

        fun currentUiEventVersion(): Long = uiEventVersionCounter.get()

        fun bumpUiEventVersion(): Long = uiEventVersionCounter.incrementAndGet()
    }
}
