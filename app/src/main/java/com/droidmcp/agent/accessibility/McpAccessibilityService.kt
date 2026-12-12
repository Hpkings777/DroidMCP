package com.droidmcp.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
        rootInActiveWindow?.packageName?.toString()?.let { pkg ->
            if (pkg.isNotBlank()) _currentForegroundPackage.value = pkg
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                bumpUiEventVersion()
                val activePkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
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
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                bumpUiEventVersion()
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

    fun getAllWindowRoots(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            val windowList = windows
            if (!windowList.isNullOrEmpty()) {
                for (window in windowList) {
                    val root = window.root
                    if (root != null) {
                        result.add(root)
                    }
                }
            }
        }
        if (result.isEmpty()) {
            rootInActiveWindow?.let { result.add(it) }
        }
        return result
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
            object : TakeScreenshotCallback {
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
                        else -> "Screenshot failed (code=$errorCode)"
                    }
                    deferred.complete(Result.failure(IllegalStateException(reason)))
                }
            }
        )
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: Result.failure(IllegalStateException("Screenshot capture timed out after ${timeoutMs}ms"))
    }

    companion object {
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
