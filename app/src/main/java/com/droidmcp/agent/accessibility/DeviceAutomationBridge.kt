package com.droidmcp.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.security.AgentActivityBus
import com.droidmcp.agent.security.SensitiveDataRedactor
import com.droidmcp.agent.service.GeminiLiveFloatingDockController
import com.droidmcp.agent.service.McpNotificationListenerService
import com.droidmcp.agent.ui.fx.FxRect
import com.droidmcp.agent.ui.fx.NavCueKind
import com.droidmcp.agent.ui.fx.SystemPulseKind
import com.droidmcp.agent.ui.fx.ToolActionFxBus
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Serializable
data class McpContentItem(
    val type: String,
    val text: String? = null,
    val data: String? = null,
    val mimeType: String? = null
)

data class ToolExecutionResult(
    val isError: Boolean,
    val content: List<McpContentItem>,
    val summary: String
)

interface DeviceToolExecutor {
    fun getForegroundPackage(): String?
    suspend fun executeTool(toolName: String, args: JsonObject): ToolExecutionResult
}

@Singleton
class DeviceAutomationBridge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val treeSerializer: AccessibilityTreeSerializer,
    private val systemDeviceTools: SystemDeviceTools,
    private val scopedStorageBridge: ScopedStorageBridge,
    private val macroRepository: com.droidmcp.agent.data.db.MacroRepository,
    private val configStore: SecureConfigStore,
    private val actionFxBus: ToolActionFxBus,
    private val activityBus: AgentActivityBus,
    private val floatingDockController: Lazy<GeminiLiveFloatingDockController>
) : DeviceToolExecutor {

    private val json = Json {
        encodeDefaults = true
        prettyPrint = false
        ignoreUnknownKeys = true
    }

    override fun getForegroundPackage(): String? {
        val svc = McpAccessibilityService.instance
        val livePkg = runCatching { svc?.rootInActiveWindow?.packageName?.toString() }.getOrNull()
        return livePkg?.takeIf { it.isNotBlank() }
            ?: McpAccessibilityService.currentForegroundPackage.value
    }

    override suspend fun executeTool(toolName: String, args: JsonObject): ToolExecutionResult {
        return when (toolName) {
            "get_current_activity" -> getCurrentActivity()
            "extract_screen_text" -> extractScreenText(args)
            "get_accessibility_tree" -> getAccessibilityTree(args)
            "find_nodes" -> findNodes(args)
            "wait_for_element" -> waitForElement(args)
            "wait_for_idle" -> waitForIdle(args)
            "wait_for_ui" -> waitForUi(args)
            "take_screenshot" -> takeScreenshot(args)
            "click_node" -> performClickNode(args)
            "clear_and_type" -> performClearAndType(args)
            "tap" -> performTap(args)
            "double_tap" -> performDoubleTap(args)
            "long_press" -> performLongPress(args)
            "swipe" -> performSwipe(args)
            "scroll_to" -> performScrollTo(args)
            "input_text" -> performInputText(args)
            "press_key" -> performPressKey(args)
            "launch_app" -> launchApp(args)
            "open_url" -> openUrl(args)
            "open_uri" -> systemDeviceTools.openUri(args).also {
                if (!it.isError) invalidateUiTreeState()
            }
            "open_system_settings" -> systemDeviceTools.openSystemSettings(args).also {
                if (!it.isError) invalidateUiTreeState()
            }
            "open_panel" -> performOpenPanel(args)
            "media_control" -> systemDeviceTools.mediaControl(args).also {
                if (!it.isError) actionFxBus.emitSystemPulse(SystemPulseKind.MEDIA)
            }
            "set_volume" -> systemDeviceTools.setVolume(args).also {
                if (!it.isError) {
                    val pct = args.intArgOrNull("level_percent")
                    val muted = args.boolArgOrNull("mute") == true
                    val fraction = when {
                        muted -> 0.08f
                        pct != null -> (pct.coerceIn(0, 100) / 100f)
                        else -> 0.55f
                    }
                    actionFxBus.emitSystemPulse(SystemPulseKind.VOLUME, fraction)
                }
            }
            "toggle_flashlight" -> systemDeviceTools.toggleFlashlight(args).also {
                if (!it.isError) {
                    val requestedOn = args.boolArgOrNull("enabled")
                        ?: (it.summary.contains("ON", ignoreCase = true))
                    actionFxBus.emitSystemPulse(
                        SystemPulseKind.FLASHLIGHT,
                        if (requestedOn) 1f else 0.35f
                    )
                }
            }
            "set_brightness" -> systemDeviceTools.setBrightness(args).also {
                if (!it.isError) {
                    val pct = args.intArgOrNull("level_percent")
                    val fraction = if (pct != null) (pct.coerceIn(0, 100) / 100f) else 0.65f
                    actionFxBus.emitSystemPulse(SystemPulseKind.BRIGHTNESS, fraction)
                }
            }
            "wake_screen" -> systemDeviceTools.wakeScreen(args)
            "get_device_state" -> getDeviceState()
            "read_notifications" -> readNotifications(args)
            "dismiss_notification" -> systemDeviceTools.dismissNotification(args)
            "reply_notification", "reply_to_notification" -> systemDeviceTools.replyNotification(args).also {
                if (!it.isError) actionFxBus.emitSystemPulse(SystemPulseKind.NOTIFICATION_REPLY)
            }
            "set_alarm_or_timer" -> systemDeviceTools.setAlarmOrTimer(args)
            "share_content" -> systemDeviceTools.shareContent(args)
            "haptic_feedback" -> systemDeviceTools.hapticFeedback(args)
            "show_toast" -> systemDeviceTools.showToast(args)
            "clipboard_io" -> clipboardIo(args)
            "list_installed_apps" -> listInstalledApps(args)
            "list_macros" -> listMacros()
            "get_latest_media_info" -> scopedStorageBridge.getLatestMediaInfo(args)
            "save_file_to_downloads" -> scopedStorageBridge.saveFileToDownloads(args)
            else -> errorResult("Unknown MCP tool: $toolName")
        }
    }

    private fun requireAccessibilityService(): McpAccessibilityService? =
        McpAccessibilityService.instance

    private fun invalidateUiTreeState() {
        treeSerializer.invalidateTreeCache()
        McpAccessibilityService.bumpUiEventVersion()
    }

    private fun getCurrentActivity(): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service in Android Settings.")
        val windows = svc.getFilteredWindows()
        val activeWindow = windows.firstOrNull {
            it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        } ?: windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val keyboardVisible = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        val fgPkg = getForegroundPackage() ?: "unknown"
        val windowTitle = activeWindow?.title?.toString()?.takeIf { it.isNotBlank() } ?: ""
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

        val playbookHint = com.droidmcp.agent.mcp.AppPlaybookCatalog.formatCompactHint(fgPkg)
        val payload = buildJsonObject {
            put("foreground_package", fgPkg)
            put("window_title", windowTitle)
            put("keyboard_visible", keyboardVisible)
            put("window_count", windows.size)
            put("screen_interactive", pm?.isInteractive ?: true)
            put("device_locked", km?.isKeyguardLocked ?: false)
            if (playbookHint != null) {
                put("app_playbook", playbookHint)
            }
        }
        return textResult(
            text = payload.toString(),
            summary = "$fgPkg${if (windowTitle.isNotBlank()) " ($windowTitle)" else ""}"
        )
    }

    private suspend fun capturePostActionDelta(
        beforeVersion: Long,
        beforePackage: String?
    ): Pair<Boolean, String> {
        delay(95L)
        val afterVersion = McpAccessibilityService.currentUiEventVersion()
        val afterPackage = getForegroundPackage() ?: "unknown"
        val changed = afterVersion != beforeVersion || afterPackage != (beforePackage ?: "unknown")
        return changed to afterPackage
    }

    private suspend fun waitForUi(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val waitText = args.stringArg("wait_for_text")?.trim()?.takeIf { it.isNotBlank() }
        val waitPkg = args.stringArg("wait_for_package")?.trim()?.takeIf { it.isNotBlank() }
        val waitIdle = args.boolArg("wait_until_idle", waitText == null && waitPkg == null)
        val stableMs = args.longArg("stable_ms", 450L).coerceIn(100L, 3_000L)
        val timeoutMs = args.longArg("timeout_ms", 5_000L).coerceIn(500L, 15_000L)

        val startedMs = System.currentTimeMillis()
        val deadlineMs = startedMs + timeoutMs
        var lastVersion = McpAccessibilityService.currentUiEventVersion()
        var stableSinceMs = startedMs

        while (System.currentTimeMillis() <= deadlineMs) {
            val activePkg = getForegroundPackage() ?: "unknown"
            val pkgOk = waitPkg == null || activePkg.equals(waitPkg, ignoreCase = true)
            var textOk = waitText == null
            if (pkgOk && waitText != null) {
                val matched = withContext(Dispatchers.Default) {
                    val raw = treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 22)
                    val tree = treeSerializer.serialize(raw, activePkg, interactiveOnly = false, maxDepth = 22)
                    treeSerializer.findMatchingNodes(tree, waitText, "any").isNotEmpty()
                }
                textOk = matched
            }

            val currentVersion = McpAccessibilityService.currentUiEventVersion()
            if (currentVersion != lastVersion) {
                lastVersion = currentVersion
                stableSinceMs = System.currentTimeMillis()
            }
            val idleOk = !waitIdle || (System.currentTimeMillis() - stableSinceMs) >= stableMs

            if (pkgOk && textOk && idleOk) {
                val elapsed = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                val payload = buildJsonObject {
                    put("matched", true)
                    put("elapsed_ms", elapsed)
                    put("active_package", activePkg)
                    if (waitText != null) put("wait_for_text", waitText)
                    if (waitPkg != null) put("wait_for_package", waitPkg)
                    if (waitIdle) put("idle_settled", true)
                }
                return textResult(payload.toString(), "UI condition met in ${elapsed}ms ($activePkg)")
            }
            delay(160L)
        }

        val activePkg = getForegroundPackage() ?: "unknown"
        val elapsed = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
        val timeoutPayload = buildJsonObject {
            put("matched", false)
            put("timed_out", true)
            put("elapsed_ms", elapsed)
            put("active_package", activePkg)
            if (waitText != null) put("wait_for_text", waitText)
            if (waitPkg != null) put("wait_for_package", waitPkg)
        }
        return ToolExecutionResult(
            isError = true,
            content = listOf(McpContentItem(type = "text", text = timeoutPayload.toString())),
            summary = "Timed out after ${elapsed}ms waiting for UI ($activePkg)"
        )
    }

    private suspend fun listMacros(): ToolExecutionResult {
        val macros = macroRepository.getAll()
        val payload = buildJsonObject {
            put("count", macros.size)
            put("macros", buildJsonArray {
                macros.forEach { m ->
                    val steps = com.droidmcp.agent.mcp.MacroRecorder.decodeSteps(m.stepsJson)
                    add(
                        buildJsonObject {
                            put("id", m.id)
                            put("name", m.name)
                            put("description", m.description)
                            put("step_count", steps.size)
                            put("steps_preview", steps.joinToString(" -> ") { it.label })
                        }
                    )
                }
            })
        }
        return textResult(payload.toString(), "Found ${macros.size} recorded macros")
    }

    private suspend fun extractScreenText(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service in Android Settings.")
        val maxLines = args.intArg("max_lines", 120).coerceIn(1, 300)
        val forceRefresh = args.boolArg("force_refresh", false)

        val autoMask = configStore.config.value.autoMaskSensitiveData
        val (lines, fgPkg, cacheHit) = withContext(Dispatchers.Default) {
            val (rawNodes, hit) = treeSerializer.getOrCaptureRawRoots(
                maxDepth = 24,
                eventVersion = McpAccessibilityService.currentUiEventVersion(),
                forceRefresh = forceRefresh
            ) {
                treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 24)
            }
            val safeNodes = if (autoMask) SensitiveDataRedactor.redactRawNodes(rawNodes) else rawNodes
            val fg = getForegroundPackage()
            val tree = treeSerializer.serialize(
                rawRoots = safeNodes,
                foregroundPackage = fg,
                interactiveOnly = false,
                maxDepth = 24
            )
            Triple(treeSerializer.extractScreenTextLines(tree, maxLines), fg, hit)
        }
        actionFxBus.emitPerceptionAura()

        val payload = buildJsonObject {
            put("foreground_package", fgPkg ?: "unknown")
            put("line_count", lines.size)
            put("cached", cacheHit)
            put("lines", buildJsonArray { lines.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }
        return textResult(
            text = payload.toString(),
            summary = "Extracted ${lines.size} text lines (${fgPkg ?: "unknown"})"
        )
    }

    private suspend fun getAccessibilityTree(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service in Android Settings.")
        val interactiveOnly = args.boolArg("interactive_only", true)
        val maxDepth = args.intArg("max_depth", 20).coerceIn(1, 50)
        val forceRefresh = args.boolArg("force_refresh", false)

        val autoMask = configStore.config.value.autoMaskSensitiveData
        val (payload, cacheHit) = withContext(Dispatchers.Default) {
            val (rawNodes, hit) = treeSerializer.getOrCaptureRawRoots(
                maxDepth = maxDepth,
                eventVersion = McpAccessibilityService.currentUiEventVersion(),
                forceRefresh = forceRefresh
            ) {
                treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), maxDepth)
            }
            val safeNodes = if (autoMask) SensitiveDataRedactor.redactRawNodes(rawNodes) else rawNodes
            val serialized = treeSerializer.serialize(
                rawRoots = safeNodes,
                foregroundPackage = getForegroundPackage(),
                interactiveOnly = interactiveOnly,
                maxDepth = maxDepth
            )
            serialized to hit
        }
        actionFxBus.emitPerceptionAura()
        val cacheNote = if (cacheHit) " [cached]" else ""
        return textResult(
            text = json.encodeToString(payload),
            summary = "Captured ${payload.totalNodes} UI nodes (${payload.foregroundPackage ?: "unknown"})$cacheNote"
        )
    }

    private suspend fun findNodes(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val query = args.stringArg("query").orEmpty()
        if (query.isBlank()) return errorResult("Missing required argument: 'query'.")
        val matchBy = args.stringArg("match_by") ?: "any"
        val forceRefresh = args.boolArg("force_refresh", false)
        val autoMask = configStore.config.value.autoMaskSensitiveData

        val (tree, matches) = withContext(Dispatchers.Default) {
            val (rawNodes, _) = treeSerializer.getOrCaptureRawRoots(
                maxDepth = 25,
                eventVersion = McpAccessibilityService.currentUiEventVersion(),
                forceRefresh = forceRefresh
            ) {
                treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 25)
            }
            val safeNodes = if (autoMask) SensitiveDataRedactor.redactRawNodes(rawNodes) else rawNodes
            val serialized = treeSerializer.serialize(
                rawRoots = safeNodes,
                foregroundPackage = getForegroundPackage(),
                interactiveOnly = false,
                maxDepth = 25
            )
            serialized to treeSerializer.findMatchingNodes(serialized, query, matchBy)
        }
        actionFxBus.emitPerceptionAura(matches.map { it.bounds.toFxRect() })

        val body = buildJsonObject {
            put("query", query)
            put("match_by", matchBy)
            put("foreground_package", tree.foregroundPackage ?: "unknown")
            put("count", matches.size)
            put("matches", json.parseToJsonElement(json.encodeToString(matches)))
            if (matches.isEmpty()) {
                val nearby = treeSerializer.collectNearbyClickableNodes(tree)
                put("nearby_clickable_nodes", json.parseToJsonElement(json.encodeToString(nearby)))
            }
        }
        return textResult(body.toString(), "Found ${matches.size} nodes matching '$query'")
    }

    private suspend fun waitForElement(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val query = args.stringArg("query").orEmpty()
        if (query.isBlank()) return errorResult("Missing required argument: 'query'.")
        val matchBy = args.stringArg("match_by") ?: "any"
        val timeoutMs = args.longArg("timeout_ms", 5_000L).coerceIn(250L, 30_000L)
        val pollMs = args.longArg("poll_interval_ms", 250L).coerceIn(100L, 2_000L)

        var lastTree: AccessibilityTreePayload? = null
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() <= deadline) {
            val (tree, matches) = withContext(Dispatchers.Default) {
                val rawNodes = treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 25)
                val serialized = treeSerializer.serialize(
                    rawRoots = rawNodes,
                    foregroundPackage = getForegroundPackage(),
                    interactiveOnly = false,
                    maxDepth = 25
                )
                serialized to treeSerializer.findMatchingNodes(serialized, query, matchBy)
            }
            lastTree = tree
            if (matches.isNotEmpty()) {
                actionFxBus.emitPerceptionAura(matches.map { it.bounds.toFxRect() })
                val payload = buildJsonObject {
                    put("found", true)
                    put("query", query)
                    put("foreground_package", tree.foregroundPackage ?: "unknown")
                    put("matches", json.parseToJsonElement(json.encodeToString(matches)))
                }
                return textResult(payload.toString(), "Element '$query' appeared (${matches.size} match)")
            }
            delay(pollMs)
        }
        val nearby = lastTree?.let { treeSerializer.collectNearbyClickableNodes(it) }.orEmpty()
        val timeoutPayload = buildJsonObject {
            put("found", false)
            put("query", query)
            put("timeout_ms", timeoutMs)
            put("foreground_package", lastTree?.foregroundPackage ?: getForegroundPackage() ?: "unknown")
            put("nearby_clickable_nodes", json.parseToJsonElement(json.encodeToString(nearby)))
        }
        return ToolExecutionResult(
            isError = true,
            content = listOf(McpContentItem(type = "text", text = timeoutPayload.toString())),
            summary = "Timed out waiting for '$query' after ${timeoutMs}ms"
        )
    }

    private suspend fun waitForIdle(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val stableMs = args.longArg("stable_ms", 500L).coerceIn(100L, 3_000L)
        val timeoutMs = args.longArg("timeout_ms", 5_000L).coerceIn(stableMs, 15_000L)
        val pollMs = args.longArg("poll_interval_ms", 150L).coerceIn(50L, 500L)

        val outcome = awaitTreeIdle(
            stableMs = stableMs,
            timeoutMs = timeoutMs,
            pollIntervalMs = pollMs,
            nowMs = { SystemClock.elapsedRealtime() },
            sleepFn = { delay(it) },
            snapshotFingerprint = {
                withContext(Dispatchers.Default) {
                    val rawNodes = treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 20)
                    val tree = treeSerializer.serialize(
                        rawRoots = rawNodes,
                        foregroundPackage = getForegroundPackage(),
                        interactiveOnly = false,
                        maxDepth = 20
                    )
                    computeTreeFingerprint(tree)
                }
            }
        )

        val payload = buildJsonObject {
            put("idle", outcome.idle)
            put("stable_ms", stableMs)
            put("elapsed_ms", outcome.elapsedMs)
            put("polls", outcome.polls)
        }
        return if (outcome.idle) {
            textResult(payload.toString(), "UI idle for ${stableMs}ms (elapsed ${outcome.elapsedMs}ms)")
        } else {
            ToolExecutionResult(
                isError = true,
                content = listOf(McpContentItem(type = "text", text = payload.toString())),
                summary = "UI did not stabilize for ${stableMs}ms within ${timeoutMs}ms"
            )
        }
    }

    private suspend fun takeScreenshot(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val scale = args.floatArg("scale", 0.5f).coerceIn(0.2f, 1.0f)
        val quality = args.intArg("quality", 75).coerceIn(30, 100)
        val format = args.stringArg("format")?.lowercase() ?: "jpeg"
        val redactStatusBar = args.boolArg("redact_status_bar", false)
        val crop = parseCropRect(args)
        val maxDimension = args.intArgOrNull("max_dimension")?.coerceIn(128, 4096)

        // Zero-flicker Android 14+ per-window capture: SurfaceFlinger renders only the active
        // target app window, automatically excluding DroidMCP overlays with zero alpha blink.
        val windowCaptureResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            svc.findActiveAppWindowId()?.let { windowId ->
                svc.captureWindowScreenshotBitmap(windowId)
            }
        } else {
            null
        }

        val captureResult = if (windowCaptureResult != null && windowCaptureResult.isSuccess) {
            windowCaptureResult
        } else {
            // Fallback for Android 11-13 or multi-window / secure window edge cases
            activityBus.setTemporarilyHidden(true)
            try {
                delay(48L)
                svc.captureScreenshotBitmap()
            } finally {
                activityBus.setTemporarilyHidden(false)
            }
        }
        val rawBitmap = captureResult.getOrElse { err ->
            return errorResult("ERR_SCREENSHOT_FAILED: ${err.message}")
        }

        // CRITICAL: Emit viewfinder shutter strictly AFTER bitmap capture so FX never appear inside screenshot
        actionFxBus.emitScreenshotShutter(
            cropRect = crop?.let {
                FxRect(
                    left = it.x.toFloat(),
                    top = it.y.toFloat(),
                    right = (it.x + it.width).toFloat(),
                    bottom = (it.y + it.height).toFloat()
                )
            }
        )

        val statusBarHeightPx = if (redactStatusBar) getStatusBarHeightPx() else 0
        val autoMask = configStore.config.value.autoMaskSensitiveData
        val passwordRects = if (autoMask) {
            withContext(Dispatchers.Default) {
                val rawNodes = treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 24)
                SensitiveDataRedactor.collectPasswordRects(rawNodes)
            }
        } else {
            emptyList()
        }

        return withContext(Dispatchers.Default) {
            val dm = context.resources.displayMetrics
            val maskedBitmap = if (passwordRects.isNotEmpty()) {
                val masked = SensitiveDataRedactor.maskRectsOnBitmap(
                    source = rawBitmap,
                    rects = passwordRects,
                    screenWidthPx = dm.widthPixels,
                    screenHeightPx = dm.heightPixels
                )
                if (masked !== rawBitmap) rawBitmap.recycle()
                masked
            } else {
                rawBitmap
            }
            encodeScreenshotBitmap(
                rawBitmap = maskedBitmap,
                scale = scale,
                quality = quality,
                format = format,
                redactStatusBar = redactStatusBar,
                statusBarHeightPx = statusBarHeightPx,
                crop = crop,
                maxDimension = maxDimension
            )
        }
    }

    /**
     * Captures a compact JPEG frame for the opt-in token-protected Live Browser Mirror.
     * Always applies password-field masking when [AgentConfig.autoMaskSensitiveData] is enabled.
     */
    suspend fun captureMirrorJpegBytes(): ByteArray? {
        val svc = McpAccessibilityService.instance ?: return null
        val windowCapture = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            svc.findActiveAppWindowId()?.let { svc.captureWindowScreenshotBitmap(it) }
        } else {
            null
        }
        val rawBitmap = (if (windowCapture != null && windowCapture.isSuccess) windowCapture else svc.captureScreenshotBitmap())
            .getOrNull() ?: return null

        val autoMask = configStore.config.value.autoMaskSensitiveData
        val passwordRects = if (autoMask) {
            withContext(Dispatchers.Default) {
                val rawNodes = treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 20)
                SensitiveDataRedactor.collectPasswordRects(rawNodes)
            }
        } else {
            emptyList()
        }

        return withContext(Dispatchers.Default) {
            val dm = context.resources.displayMetrics
            val masked = if (passwordRects.isNotEmpty()) {
                val m = SensitiveDataRedactor.maskRectsOnBitmap(rawBitmap, passwordRects, dm.widthPixels, dm.heightPixels)
                if (m !== rawBitmap) rawBitmap.recycle()
                m
            } else {
                rawBitmap
            }
            try {
                val targetW = (masked.width * 0.45f).roundToInt().coerceIn(240, 720)
                val targetH = ((masked.height.toFloat() / masked.width.coerceAtLeast(1)) * targetW)
                    .roundToInt().coerceIn(240, 1280)
                val scaled = Bitmap.createScaledBitmap(masked, targetW, targetH, true)
                try {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
                    out.toByteArray()
                } finally {
                    if (scaled !== masked) scaled.recycle()
                }
            } finally {
                if (!masked.isRecycled) masked.recycle()
            }
        }
    }

    private suspend fun performClickNode(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val explicitNodeId = args.stringArg("node_id")?.trim()
        val textQuery = args.stringArg("text")?.trim()
        val descQuery = args.stringArg("desc")?.trim()
        val idQuery = args.stringArg("id")?.trim()
        val index = args.intArg("index", 0).coerceAtLeast(0)
        val forceRefresh = args.boolArg("force_refresh", false)

        if (!explicitNodeId.isNullOrBlank()) {
            val bounds = treeSerializer.resolveBounds(explicitNodeId)
            if (bounds != null && bounds.width > 0 && bounds.height > 0) {
                val x = bounds.centerX.toFloat()
                val y = bounds.centerY.toFloat()
                val beforeVer = McpAccessibilityService.currentUiEventVersion()
                val beforePkg = getForegroundPackage()
                actionFxBus.emitTap(x, y)
                val ok = dispatchSimpleTap(svc, x, y)
                if (ok) invalidateUiTreeState()
                return if (ok) {
                    val (screenChanged, activePkg) = capturePostActionDelta(beforeVer, beforePkg)
                    textResult(
                        buildJsonObject {
                            put("success", true)
                            put("node_id", explicitNodeId)
                            put("x", bounds.centerX)
                            put("y", bounds.centerY)
                            put("screen_changed", screenChanged)
                            put("active_package", activePkg)
                        }.toString(),
                        "Clicked node $explicitNodeId"
                    )
                } else {
                    errorResult("Click gesture cancelled on node $explicitNodeId.")
                }
            }
        }

        val (query, matchBy) = when {
            !textQuery.isNullOrBlank() -> textQuery to "text"
            !descQuery.isNullOrBlank() -> descQuery to "desc"
            !idQuery.isNullOrBlank() -> idQuery to "id"
            else -> return errorResult("Provide 'node_id', 'text', 'desc', or 'id' for click_node.")
        }

        val (tree, resolvedPair) = withContext(Dispatchers.Default) {
            val (rawNodes, _) = treeSerializer.getOrCaptureRawRoots(
                maxDepth = 25,
                eventVersion = McpAccessibilityService.currentUiEventVersion(),
                forceRefresh = forceRefresh
            ) {
                treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 25)
            }
            val serialized = treeSerializer.serialize(
                rawRoots = rawNodes,
                foregroundPackage = getForegroundPackage(),
                interactiveOnly = false,
                maxDepth = 25
            )
            serialized to treeSerializer.findClickableTarget(serialized, query, matchBy, index)
        }

        if (resolvedPair == null) {
            val nearby = treeSerializer.collectNearbyClickableNodes(tree)
            val missPayload = buildJsonObject {
                put("success", false)
                put("query", query)
                put("match_by", matchBy)
                put("foreground_package", tree.foregroundPackage ?: "unknown")
                put("nearby_clickable_nodes", json.parseToJsonElement(json.encodeToString(nearby)))
            }
            return ToolExecutionResult(
                isError = true,
                content = listOf(McpContentItem(type = "text", text = missPayload.toString())),
                summary = "Could not find clickable node matching '$query'"
            )
        }

        val (matchedNode, tapNode) = resolvedPair
        val x = tapNode.bounds.centerX.toFloat()
        val y = tapNode.bounds.centerY.toFloat()
        actionFxBus.emitTap(x, y)

        val beforeVer = McpAccessibilityService.currentUiEventVersion()
        val beforePkg = getForegroundPackage()
        // Try native ACTION_CLICK on live node first, then gesture tap fallback for universal OEM support
        val liveNode = findLiveNodeMatchingBounds(svc.getAllWindowRoots(), tapNode.bounds)
        val clickedViaAction = liveNode?.isClickable == true && liveNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val ok = if (clickedViaAction) true else dispatchSimpleTap(svc, x, y)
        if (ok) invalidateUiTreeState()

        return if (ok) {
            val (screenChanged, activePkg) = capturePostActionDelta(beforeVer, beforePkg)
            val payload = buildJsonObject {
                put("success", true)
                put("matched_node_id", matchedNode.node_id)
                put("tapped_node_id", tapNode.node_id)
                put("used_ancestor", matchedNode.node_id != tapNode.node_id)
                put("method", if (clickedViaAction) "ACTION_CLICK" else "GESTURE_TAP")
                put("x", tapNode.bounds.centerX)
                put("y", tapNode.bounds.centerY)
                put("screen_changed", screenChanged)
                put("active_package", activePkg)
            }
            textResult(payload.toString(), "Clicked '$query' (${tapNode.node_id})")
        } else {
            errorResult("Click gesture cancelled for '$query' at (${tapNode.bounds.centerX}, ${tapNode.bounds.centerY}).")
        }
    }

    private suspend fun performClearAndType(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val text = args.stringArg("text")
            ?: return errorResult("Missing required argument: 'text'.")
        val query = args.stringArg("query")?.trim()
        val imeAction = args.stringArg("ime_action")?.trim()?.lowercase() ?: "none"

        var resolvedNodeId = args.stringArg("node_id")?.trim()
        if (resolvedNodeId.isNullOrBlank() && !query.isNullOrBlank()) {
            val matched = withContext(Dispatchers.Default) {
                val rawNodes = treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 25)
                val tree = treeSerializer.serialize(
                    rawRoots = rawNodes,
                    foregroundPackage = getForegroundPackage(),
                    interactiveOnly = false,
                    maxDepth = 25
                )
                treeSerializer.findMatchingNodes(tree, query, "any")
                    .firstOrNull { it.editable }
                    ?: treeSerializer.findMatchingNodes(tree, query, "any").firstOrNull()
            }
            resolvedNodeId = matched?.node_id
        }

        val inputRes = performInputText(
            buildJsonObject {
                put("text", text)
                if (!resolvedNodeId.isNullOrBlank()) put("node_id", resolvedNodeId)
                put("clear_existing", true)
            }
        )
        if (inputRes.isError) return inputRes

        var imeDispatched = false
        if (imeAction in setOf("enter", "search", "send")) {
            delay(80L)
            val focused = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                imeDispatched = focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                if (imeDispatched) invalidateUiTreeState()
            }
        }

        val payload = buildJsonObject {
            put("success", true)
            put("length", text.length)
            put("cleared", true)
            put("ime_action", imeAction)
            put("ime_dispatched", imeDispatched)
        }
        return textResult(
            payload.toString(),
            "Cleared & typed ${text.length} chars${if (imeDispatched) " + $imeAction" else ""}"
        )
    }

    private fun performOpenPanel(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val panel = args.stringArg("panel")?.trim()?.lowercase().orEmpty()
        val (globalAction, navCue) = when (panel) {
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS to NavCueKind.NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS to NavCueKind.QUICK_SETTINGS
            else -> return errorResult("Invalid panel '$panel'. Use 'notifications' or 'quick_settings'.")
        }
        actionFxBus.emitNavCue(navCue)
        val ok = svc.performGlobalAction(globalAction)
        if (ok) invalidateUiTreeState()
        return if (ok) {
            textResult("""{"success":true,"panel":"$panel"}""", "Opened $panel panel")
        } else {
            errorResult("Failed expanding '$panel' panel.")
        }
    }

    private suspend fun dispatchSimpleTap(svc: McpAccessibilityService, x: Float, y: Float): Boolean {
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 0.5f, y + 0.5f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return floatingDockController.get().withAgentGesturePassthrough(listOf(x to y)) {
            svc.dispatchGestureSuspend(gesture)
        }
    }

    private fun resolveTargetPoint(args: JsonObject): Pair<Float, Float>? {
        val nodeId = args.stringArg("node_id")
        if (!nodeId.isNullOrBlank()) {
            val bounds = treeSerializer.resolveBounds(nodeId) ?: return null
            return bounds.centerX.toFloat() to bounds.centerY.toFloat()
        }
        val x = args.intArgOrNull("x") ?: return null
        val y = args.intArgOrNull("y") ?: return null
        return x.toFloat() to y.toFloat()
    }

    private suspend fun performTap(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val (x, y) = resolveTargetPoint(args)
            ?: return errorResult("Provide either a valid cached 'node_id' or numeric ('x', 'y') coordinates.")

        val beforeVer = McpAccessibilityService.currentUiEventVersion()
        val beforePkg = getForegroundPackage()
        actionFxBus.emitTap(x, y)
        val ok = dispatchSimpleTap(svc, x, y)
        if (ok) invalidateUiTreeState()
        return if (ok) {
            val (screenChanged, activePkg) = capturePostActionDelta(beforeVer, beforePkg)
            val res = buildJsonObject {
                put("success", true)
                put("x", x.roundToInt())
                put("y", y.roundToInt())
                args.stringArg("node_id")?.let { put("node_id", it) }
                put("screen_changed", screenChanged)
                put("active_package", activePkg)
            }
            textResult(res.toString(), "Tapped (${x.roundToInt()}, ${y.roundToInt()})")
        } else {
            errorResult("Gesture cancelled at (${x.roundToInt()}, ${y.roundToInt()})")
        }
    }

    private suspend fun performDoubleTap(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val (x, y) = resolveTargetPoint(args)
            ?: return errorResult("Provide either a valid cached 'node_id' or numeric ('x', 'y') coordinates.")
        val intervalMs = args.longArg("interval_ms", 110L).coerceIn(50L, 400L)

        actionFxBus.emitDoubleTap(x, y, intervalMs)
        val path1 = Path().apply { moveTo(x, y); lineTo(x + 0.5f, y) }
        val path2 = Path().apply { moveTo(x, y); lineTo(x - 0.5f, y + 0.5f) }
        val stroke1 = GestureDescription.StrokeDescription(path1, 0L, 45L)
        val stroke2 = GestureDescription.StrokeDescription(path2, 45L + intervalMs, 45L)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke1)
            .addStroke(stroke2)
            .build()
        val ok = floatingDockController.get().withAgentGesturePassthrough(listOf(x to y)) {
            svc.dispatchGestureSuspend(gesture)
        }
        if (ok) invalidateUiTreeState()
        return if (ok) {
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("x", x.roundToInt())
                    put("y", y.roundToInt())
                }.toString(),
                "Double-tapped (${x.roundToInt()}, ${y.roundToInt()})"
            )
        } else {
            errorResult("Double-tap gesture cancelled.")
        }
    }

    private suspend fun performLongPress(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val (x, y) = resolveTargetPoint(args)
            ?: return errorResult("Provide either a valid cached 'node_id' or numeric ('x', 'y') coordinates.")
        val durationMs = args.longArg("duration_ms", 650L).coerceIn(300L, 3_000L)

        actionFxBus.emitLongPress(x, y, durationMs)
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 0.5f, y + 0.5f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = floatingDockController.get().withAgentGesturePassthrough(listOf(x to y)) {
            svc.dispatchGestureSuspend(gesture, timeoutMs = durationMs + 3_000L)
        }
        if (ok) invalidateUiTreeState()
        return if (ok) {
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("x", x.roundToInt())
                    put("y", y.roundToInt())
                    put("duration_ms", durationMs)
                }.toString(),
                "Long-pressed (${x.roundToInt()}, ${y.roundToInt()}) for ${durationMs}ms"
            )
        } else {
            errorResult("Long-press gesture cancelled.")
        }
    }

    private suspend fun performSwipe(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val (screenW, screenH) = getDisplayDimensions()
        val durationMs = args.longArg("duration_ms", 320L).coerceIn(120L, 2_000L)
        val direction = args.stringArg("direction")?.lowercase()

        val (startX, startY, endX, endY) = when (direction) {
            "up" -> Quad(screenW * 0.5f, screenH * 0.76f, screenW * 0.5f, screenH * 0.24f)
            "down" -> Quad(screenW * 0.5f, screenH * 0.26f, screenW * 0.5f, screenH * 0.76f)
            "left" -> Quad(screenW * 0.84f, screenH * 0.5f, screenW * 0.16f, screenH * 0.5f)
            "right" -> Quad(screenW * 0.16f, screenH * 0.5f, screenW * 0.84f, screenH * 0.5f)
            else -> {
                val sx = args.intArgOrNull("start_x")?.toFloat()
                val sy = args.intArgOrNull("start_y")?.toFloat()
                val ex = args.intArgOrNull("end_x")?.toFloat()
                val ey = args.intArgOrNull("end_y")?.toFloat()
                if (sx == null || sy == null || ex == null || ey == null) {
                    return errorResult("Provide 'direction' (up|down|left|right) or explicit start_x, start_y, end_x, end_y.")
                }
                Quad(sx, sy, ex, ey)
            }
        }

        // Subtle natural Bezier arc so UI gesture detectors treat swipe as organic input
        val controlX = (startX + endX) / 2f + if (direction == "up" || direction == "down") 14f else 0f
        val controlY = (startY + endY) / 2f + if (direction == "left" || direction == "right") 14f else 0f
        actionFxBus.emitSwipe(
            startX = startX,
            startY = startY,
            controlX = controlX,
            controlY = controlY,
            endX = endX,
            endY = endY,
            gestureDurationMs = durationMs
        )
        val path = Path().apply {
            moveTo(startX, startY)
            quadTo(controlX, controlY, endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = floatingDockController.get().withAgentGesturePassthrough(
            listOf(startX to startY, controlX to controlY, endX to endY)
        ) {
            svc.dispatchGestureSuspend(gesture, timeoutMs = durationMs + 3_000L)
        }
        if (ok) invalidateUiTreeState()
        return if (ok) {
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("direction", direction ?: "custom")
                    put("start_x", startX.roundToInt())
                    put("start_y", startY.roundToInt())
                    put("end_x", endX.roundToInt())
                    put("end_y", endY.roundToInt())
                    put("duration_ms", durationMs)
                }.toString(),
                "Swiped ${direction ?: "custom"} (${durationMs}ms)"
            )
        } else {
            errorResult("Swipe gesture cancelled.")
        }
    }

    private suspend fun performScrollTo(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val query = args.stringArg("query").orEmpty().trim()
        if (query.isBlank()) return errorResult("Missing required argument: 'query'.")
        val matchBy = args.stringArg("match_by") ?: "any"
        val scrollDirection = args.stringArg("direction")?.lowercase()?.takeIf { it == "up" || it == "down" } ?: "down"
        val maxAttempts = args.intArg("max_attempts", 5).coerceIn(1, 5)
        val (screenW, screenH) = getDisplayDimensions()

        // Scrolling "down" through content requires swiping finger "up" (and vice versa).
        val swipeDirection = if (scrollDirection == "up") "down" else "up"
        var lastTree: AccessibilityTreePayload? = null

        val result = executeScrollToLoop(
            maxAttempts = maxAttempts,
            screenWidth = screenW,
            screenHeight = screenH,
            findCandidate = {
                withContext(Dispatchers.Default) {
                    val rawNodes = treeSerializer.fromAccessibilityNodes(svc.getAllWindowRoots(), 25)
                    val tree = treeSerializer.serialize(
                        rawRoots = rawNodes,
                        foregroundPackage = getForegroundPackage(),
                        interactiveOnly = false,
                        maxDepth = 25
                    )
                    lastTree = tree
                    treeSerializer.findMatchingNodes(tree, query, matchBy)
                        .firstOrNull { isNodeVisibleInViewport(it.bounds, screenW, screenH) }
                }
            },
            performScrollStep = {
                val swipeRes = performSwipe(
                    buildJsonObject {
                        put("direction", swipeDirection)
                        put("duration_ms", 320)
                    }
                )
                !swipeRes.isError
            },
            settleDelay = { delay(350L) }
        )

        return if (result.found && result.matchedNode != null) {
            actionFxBus.emitPerceptionAura(listOf(result.matchedNode.bounds.toFxRect()))
            val payload = buildJsonObject {
                put("found", true)
                put("query", query)
                put("direction", scrollDirection)
                put("attempts", result.attempts)
                put("node", json.parseToJsonElement(json.encodeToString(result.matchedNode)))
            }
            textResult(
                payload.toString(),
                "Scrolled to '$query' (${result.matchedNode.node_id}) in ${result.attempts} attempt(s)"
            )
        } else {
            val nearby = lastTree?.let { treeSerializer.collectNearbyClickableNodes(it) }.orEmpty()
            val payload = buildJsonObject {
                put("found", false)
                put("query", query)
                put("direction", scrollDirection)
                put("attempts", result.attempts)
                put("foreground_package", lastTree?.foregroundPackage ?: getForegroundPackage() ?: "unknown")
                put("nearby_clickable_nodes", json.parseToJsonElement(json.encodeToString(nearby)))
            }
            ToolExecutionResult(
                isError = true,
                content = listOf(McpContentItem(type = "text", text = payload.toString())),
                summary = "Could not find '$query' after ${result.attempts} scroll attempt(s)"
            )
        }
    }

    private suspend fun performInputText(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val text = args.stringArg("text")
            ?: return errorResult("Missing required argument: 'text'.")
        val nodeId = args.stringArg("node_id")
        val clearExisting = args.boolArg("clear_existing", false)

        // Focus target node if specified
        var targetNode: AccessibilityNodeInfo? = null
        if (!nodeId.isNullOrBlank()) {
            val bounds = treeSerializer.resolveBounds(nodeId)
            if (bounds != null) {
                targetNode = findLiveNodeMatchingBounds(svc.getAllWindowRoots(), bounds)
                if (targetNode != null) {
                    targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    // Fallback tap to focus custom view / WebView input
                    val tapX = bounds.centerX.toFloat()
                    val tapY = bounds.centerY.toFloat()
                    val tapPath = Path().apply {
                        moveTo(tapX, tapY)
                    }
                    floatingDockController.get().withAgentGesturePassthrough(listOf(tapX to tapY)) {
                        svc.dispatchGestureSuspend(
                            GestureDescription.Builder()
                                .addStroke(GestureDescription.StrokeDescription(tapPath, 0L, 45L))
                                .build()
                        )
                    }
                }
                delay(150L)
            }
        }

        if (targetNode == null) {
            targetNode = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findFirstEditableNode(svc.getAllWindowRoots())
        }

        if (targetNode == null) {
            return errorResult("No focused or editable input node found. Tap an input field or pass 'node_id'.")
        }

        val targetRect = Rect()
        runCatching { targetNode.getBoundsInScreen(targetRect) }
        if (targetRect.width() > 0 && targetRect.height() > 0) {
            actionFxBus.emitInputShimmer(
                FxRect(
                    left = targetRect.left.toFloat(),
                    top = targetRect.top.toFloat(),
                    right = targetRect.right.toFloat(),
                    bottom = targetRect.bottom.toFloat()
                )
            )
        }

        if (clearExisting) {
            val clearArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
        }

        val setTextBundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setTextSucceeded = targetNode.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            setTextBundle
        )

        val methodUsed: String
        val succeeded: Boolean
        if (setTextSucceeded) {
            methodUsed = "ACTION_SET_TEXT"
            succeeded = true
        } else {
            // Automatic fallback for WebViews / Flutter / Compose / Canvas editors
            withContext(Dispatchers.Main) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("droidmcp_input", text))
            }
            delay(80L)
            succeeded = targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            methodUsed = "CLIPBOARD_PASTE_FALLBACK"
        }

        val beforeVer = McpAccessibilityService.currentUiEventVersion()
        val beforePkg = getForegroundPackage()
        if (succeeded) invalidateUiTreeState()
        return if (succeeded) {
            val (screenChanged, activePkg) = capturePostActionDelta(beforeVer, beforePkg)
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("method", methodUsed)
                    put("length", text.length)
                    put("screen_changed", screenChanged)
                    put("active_package", activePkg)
                }.toString(),
                "Entered ${text.length} chars via $methodUsed"
            )
        } else {
            errorResult("Target node rejected both ACTION_SET_TEXT and ACTION_PASTE.")
        }
    }

    private fun performPressKey(args: JsonObject): ToolExecutionResult {
        val svc = requireAccessibilityService()
            ?: return errorResult("ERR_ACCESSIBILITY_DISABLED: Enable DroidMCP Accessibility Service.")
        val key = args.stringArg("key")?.lowercase()
            ?: return errorResult("Missing required argument: 'key'.")

        if (key == "enter") {
            val focused = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val ok = if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            } else {
                false
            }
            if (ok) invalidateUiTreeState()
            return if (ok) {
                textResult("""{"success":true,"key":"enter"}""", "Pressed IME Enter")
            } else {
                errorResult("Could not dispatch IME Enter on current focused input.")
            }
        }

        val globalAction = when (key) {
            "back" -> {
                actionFxBus.emitNavCue(NavCueKind.BACK)
                AccessibilityService.GLOBAL_ACTION_BACK
            }
            "home" -> {
                actionFxBus.emitNavCue(NavCueKind.HOME)
                AccessibilityService.GLOBAL_ACTION_HOME
            }
            "recents" -> {
                actionFxBus.emitNavCue(NavCueKind.RECENTS)
                AccessibilityService.GLOBAL_ACTION_RECENTS
            }
            "notifications" -> {
                actionFxBus.emitNavCue(NavCueKind.NOTIFICATIONS)
                AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            }
            "quick_settings" -> {
                actionFxBus.emitNavCue(NavCueKind.QUICK_SETTINGS)
                AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            }
            "power_dialog" -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
            "lock_screen" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            else -> return errorResult("Unsupported key '$key'.")
        }
        val ok = svc.performGlobalAction(globalAction)
        if (ok) invalidateUiTreeState()
        return if (ok) {
            textResult("""{"success":true,"key":"$key"}""", "Dispatched global key '$key'")
        } else {
            errorResult("Global action '$key' returned false.")
        }
    }

    private fun NodeBounds.toFxRect(): FxRect = FxRect(
        left = left.toFloat(),
        top = top.toFloat(),
        right = right.toFloat(),
        bottom = bottom.toFloat()
    )

    private fun launchApp(args: JsonObject): ToolExecutionResult {
        val pkg = args.stringArg("package_name")?.trim().orEmpty()
        if (pkg.isBlank()) return errorResult("Missing required argument: 'package_name'.")
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return errorResult("ERR_PACKAGE_NOT_FOUND: No launchable activity for '$pkg'.")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            context.startActivity(launchIntent)
            invalidateUiTreeState()
            textResult("""{"success":true,"package_name":"$pkg"}""", "Launched $pkg")
        }.getOrElse { err ->
            errorResult("Failed launching '$pkg': ${err.message}")
        }
    }

    private fun openUrl(args: JsonObject): ToolExecutionResult {
        val rawUrl = args.stringArg("url")?.trim().orEmpty()
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        if (uri == null || (scheme != "http" && scheme != "https")) {
            return errorResult("ERR_INVALID_URL: Only http:// and https:// URLs are permitted.")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            invalidateUiTreeState()
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("url", rawUrl)
                }.toString(),
                "Opened $rawUrl"
            )
        }.getOrElse { err ->
            errorResult("Failed opening URL: ${err.message}")
        }
    }

    private fun getDeviceState(): ToolExecutionResult {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
        val networkType = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val (w, h) = getDisplayDimensions()
        val orientation = if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            "landscape"
        } else {
            "portrait"
        }

        val payload = buildJsonObject {
            put("battery_percent", batteryPct)
            put("is_charging", isCharging)
            put("network", networkType)
            put("screen_interactive", pm?.isInteractive ?: true)
            put("device_locked", km?.isKeyguardLocked ?: false)
            put("orientation", orientation)
            put("display_width", w)
            put("display_height", h)
            put("foreground_package", getForegroundPackage() ?: "unknown")
            put("accessibility_connected", McpAccessibilityService.isConnected.value)
            put("notification_listener_connected", McpNotificationListenerService.isConnected.value)
            put("android_release", Build.VERSION.RELEASE)
            put("sdk_int", Build.VERSION.SDK_INT)
            put("device_model", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("uptime_sec", SystemClock.elapsedRealtime() / 1000L)
        }
        return textResult(
            payload.toString(),
            "Battery $batteryPct% • $networkType • ${w}x${h}"
        )
    }

    private fun readNotifications(args: JsonObject): ToolExecutionResult {
        val listener = McpNotificationListenerService.instance
            ?: return errorResult("ERR_NOTIFICATION_LISTENER_DISABLED: Enable DroidMCP Notification Bridge in Android Notification Access settings.")
        val limit = args.intArg("limit", 25).coerceIn(1, 100)
        val items = listener.snapshotActiveNotifications(limit)
        val unreadSummary = com.droidmcp.agent.service.NotificationSmartRules.summarizeUnreadNotifications(items)
        val payload = buildJsonObject {
            put("count", items.size)
            put("unread_summary", unreadSummary)
            put("notifications", json.parseToJsonElement(json.encodeToString(items)))
        }
        return textResult(payload.toString(), unreadSummary)
    }

    private suspend fun clipboardIo(args: JsonObject): ToolExecutionResult {
        val action = args.stringArg("action")?.lowercase() ?: "read"
        return withContext(Dispatchers.Main) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            when (action) {
                "read" -> {
                    val text = cm.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    textResult(
                        buildJsonObject {
                            put("action", "read")
                            put("text", text)
                        }.toString(),
                        "Read clipboard (${text.length} chars)"
                    )
                }

                "write" -> {
                    val text = args.stringArg("text")
                        ?: return@withContext errorResult("Missing 'text' argument for clipboard write.")
                    cm.setPrimaryClip(ClipData.newPlainText("droidmcp_clip", text))
                    textResult(
                        buildJsonObject {
                            put("action", "write")
                            put("success", true)
                            put("length", text.length)
                        }.toString(),
                        "Wrote ${text.length} chars to clipboard"
                    )
                }

                else -> errorResult("Invalid clipboard action '$action'. Use 'read' or 'write'.")
            }
        }
    }

    private suspend fun listInstalledApps(args: JsonObject): ToolExecutionResult {
        val includeSystem = args.boolArg("include_system", false)
        val query = args.stringArg("query")?.trim()?.lowercase().orEmpty()

        val apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }
            resolved
                .map { info ->
                    val appInfo = info.activityInfo.applicationInfo
                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    Triple(
                        info.activityInfo.packageName,
                        info.loadLabel(pm).toString(),
                        isSystem
                    )
                }
                .distinctBy { it.first }
                .filter { (pkg, label, isSystem) ->
                    (includeSystem || !isSystem) &&
                        (query.isBlank() ||
                            pkg.lowercase().contains(query) ||
                            label.lowercase().contains(query))
                }
                .sortedBy { it.second.lowercase() }
        }

        val payload = buildJsonObject {
            put("count", apps.size)
            put("apps", buildJsonArray {
                apps.forEach { (pkg, label, isSystem) ->
                    add(buildJsonObject {
                        put("package_name", pkg)
                        put("label", label)
                        put("is_system", isSystem)
                    })
                }
            })
        }
        return textResult(payload.toString(), "Listed ${apps.size} installed apps")
    }

    private fun getDisplayDimensions(): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    private fun getStatusBarHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val topInset = wm.currentWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars()).top
            if (topInset > 0) return topInset
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else 72
    }

    private fun findLiveNodeMatchingBounds(
        roots: List<AccessibilityNodeInfo>,
        target: NodeBounds
    ): AccessibilityNodeInfo? {
        val rect = Rect()
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            node.getBoundsInScreen(rect)
            if (rect.left == target.left && rect.top == target.top &&
                rect.right == target.right && rect.bottom == target.bottom
            ) {
                return node
            }
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                val found = search(child)
                if (found != null) return found
            }
            return null
        }
        for (root in roots) {
            search(root)?.let { return it }
        }
        return null
    }

    private fun findFirstEditableNode(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isEditable && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                search(child)?.let { return it }
            }
            return null
        }
        for (root in roots) {
            search(root)?.let { return it }
        }
        return null
    }

    private fun textResult(text: String, summary: String) = ToolExecutionResult(
        isError = false,
        content = listOf(McpContentItem(type = "text", text = text)),
        summary = summary
    )

    private fun errorResult(message: String) = ToolExecutionResult(
        isError = true,
        content = listOf(McpContentItem(type = "text", text = message)),
        summary = message
    )

    private fun JsonObject.stringArg(key: String): String? =
        this[key]?.jsonPrimitive?.content?.takeIf { it != "null" }

    private fun JsonObject.boolArg(key: String, default: Boolean): Boolean =
        this[key]?.jsonPrimitive?.booleanOrNull ?: default

    private fun JsonObject.boolArgOrNull(key: String): Boolean? =
        this[key]?.jsonPrimitive?.booleanOrNull

    private fun JsonObject.intArg(key: String, default: Int): Int =
        this[key]?.jsonPrimitive?.intOrNull ?: default

    private fun JsonObject.intArgOrNull(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull

    private fun JsonObject.longArg(key: String, default: Long): Long =
        this[key]?.jsonPrimitive?.longOrNull ?: default

    private fun JsonObject.floatArg(key: String, default: Float): Float =
        this[key]?.jsonPrimitive?.floatOrNull ?: default

    private data class Quad(val sx: Float, val sy: Float, val ex: Float, val ey: Float)

    data class WaitForIdleOutcome(
        val idle: Boolean,
        val elapsedMs: Long,
        val polls: Int
    )

    data class ScrollToOutcome(
        val found: Boolean,
        val attempts: Int,
        val matchedNode: SerializedUiNode?
    )

    data class ScreenshotCropRect(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    companion object {
        fun parseCropRect(args: JsonObject): ScreenshotCropRect? {
            val cropObj = args["crop"] as? JsonObject ?: return null
            val x = cropObj["x"]?.jsonPrimitive?.intOrNull ?: return null
            val y = cropObj["y"]?.jsonPrimitive?.intOrNull ?: return null
            val w = cropObj["width"]?.jsonPrimitive?.intOrNull ?: return null
            val h = cropObj["height"]?.jsonPrimitive?.intOrNull ?: return null
            if (w <= 0 || h <= 0) return null
            return ScreenshotCropRect(x = x, y = y, width = w, height = h)
        }

        fun cropBitmap(source: Bitmap, crop: ScreenshotCropRect): Pair<Bitmap, Int> {
            val safeX = crop.x.coerceIn(0, (source.width - 1).coerceAtLeast(0))
            val safeY = crop.y.coerceIn(0, (source.height - 1).coerceAtLeast(0))
            val safeW = crop.width.coerceIn(1, (source.width - safeX).coerceAtLeast(1))
            val safeH = crop.height.coerceIn(1, (source.height - safeY).coerceAtLeast(1))
            if (safeX == 0 && safeY == 0 && safeW == source.width && safeH == source.height) {
                return source to 0
            }
            return Bitmap.createBitmap(source, safeX, safeY, safeW, safeH) to safeY
        }

        fun computeTreeFingerprint(payload: AccessibilityTreePayload): String {
            val sb = StringBuilder(256)
            sb.append(payload.foregroundPackage.orEmpty()).append('|').append(payload.totalNodes).append('|')
            fun walk(node: SerializedUiNode) {
                sb.append(node.className).append(':')
                    .append(node.text.orEmpty()).append(':')
                    .append(node.contentDescription.orEmpty()).append(':')
                    .append(node.bounds.left).append(',')
                    .append(node.bounds.top).append(',')
                    .append(node.bounds.right).append(',')
                    .append(node.bounds.bottom).append(';')
                node.children.forEach { walk(it) }
            }
            payload.roots.forEach { walk(it) }
            return sb.toString()
        }

        suspend fun awaitTreeIdle(
            stableMs: Long,
            timeoutMs: Long,
            pollIntervalMs: Long,
            nowMs: () -> Long,
            sleepFn: suspend (Long) -> Unit,
            snapshotFingerprint: suspend () -> String
        ): WaitForIdleOutcome {
            val startedAt = nowMs()
            var lastFingerprint = snapshotFingerprint()
            var stableSince = startedAt
            var polls = 1

            while (true) {
                val now = nowMs()
                val elapsed = (now - startedAt).coerceAtLeast(0L)
                if (now - stableSince >= stableMs) {
                    return WaitForIdleOutcome(idle = true, elapsedMs = elapsed, polls = polls)
                }
                if (elapsed >= timeoutMs) {
                    return WaitForIdleOutcome(idle = false, elapsedMs = elapsed, polls = polls)
                }
                sleepFn(pollIntervalMs)
                val current = snapshotFingerprint()
                polls++
                val afterPoll = nowMs()
                if (current != lastFingerprint) {
                    lastFingerprint = current
                    stableSince = afterPoll
                }
            }
        }

        fun isNodeVisibleInViewport(bounds: NodeBounds, screenWidth: Int, screenHeight: Int): Boolean {
            if (bounds.width <= 0 || bounds.height <= 0) return false
            val verticalMargin = (screenHeight * 0.04f).roundToInt()
            val insideX = bounds.right > 0 && bounds.left < screenWidth
            val insideY = bounds.centerY in verticalMargin..(screenHeight - verticalMargin)
            return insideX && insideY
        }

        suspend fun executeScrollToLoop(
            maxAttempts: Int,
            screenWidth: Int,
            screenHeight: Int,
            findCandidate: suspend () -> SerializedUiNode?,
            performScrollStep: suspend () -> Boolean,
            settleDelay: suspend () -> Unit
        ): ScrollToOutcome {
            val clampedMax = maxAttempts.coerceIn(1, 5)
            val initial = findCandidate()
            if (initial != null && isNodeVisibleInViewport(initial.bounds, screenWidth, screenHeight)) {
                return ScrollToOutcome(found = true, attempts = 0, matchedNode = initial)
            }
            var attempts = 0
            while (attempts < clampedMax) {
                attempts++
                val scrolled = performScrollStep()
                if (!scrolled) {
                    return ScrollToOutcome(found = false, attempts = attempts, matchedNode = null)
                }
                settleDelay()
                val found = findCandidate()
                if (found != null && isNodeVisibleInViewport(found.bounds, screenWidth, screenHeight)) {
                    return ScrollToOutcome(found = true, attempts = attempts, matchedNode = found)
                }
            }
            return ScrollToOutcome(found = false, attempts = attempts, matchedNode = null)
        }

        fun redactStatusBarOnBitmap(source: Bitmap, statusBarHeightPx: Int): Bitmap {
            val clampedHeight = statusBarHeightPx.coerceIn(0, source.height)
            if (clampedHeight <= 0 || source.width <= 0) return source
            val mutable = if (source.isMutable) {
                source
            } else {
                source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
            }
            val blackRow = IntArray(mutable.width) { Color.BLACK }
            for (y in 0 until clampedHeight) {
                mutable.setPixels(blackRow, 0, mutable.width, 0, y, mutable.width, 1)
            }
            return mutable
        }

        fun encodeScreenshotBitmap(
            rawBitmap: Bitmap,
            scale: Float,
            quality: Int,
            format: String,
            redactStatusBar: Boolean,
            statusBarHeightPx: Int,
            crop: ScreenshotCropRect? = null,
            maxDimension: Int? = null
        ): ToolExecutionResult {
            var croppedBitmap: Bitmap? = null
            var redactedBitmap: Bitmap? = null
            var scaledBitmap: Bitmap? = null
            try {
                val (workingBitmap, effectiveCropTop) = if (crop != null) {
                    cropBitmap(rawBitmap, crop).also { (bmp, _) ->
                        if (bmp !== rawBitmap) croppedBitmap = bmp
                    }
                } else {
                    rawBitmap to 0
                }
                val wasCropped = crop != null

                val adjustedStatusBarPx = if (redactStatusBar && statusBarHeightPx > 0) {
                    (statusBarHeightPx - effectiveCropTop).coerceAtLeast(0)
                } else {
                    0
                }
                val preparedBitmap = if (adjustedStatusBarPx > 0) {
                    redactStatusBarOnBitmap(workingBitmap, adjustedStatusBarPx).also {
                        if (it !== workingBitmap) redactedBitmap = it
                    }
                } else {
                    workingBitmap
                }

                var targetW = (preparedBitmap.width * scale).roundToInt().coerceAtLeast(1)
                var targetH = (preparedBitmap.height * scale).roundToInt().coerceAtLeast(1)
                if (maxDimension != null && maxDimension > 0) {
                    val longest = maxOf(targetW, targetH)
                    if (longest > maxDimension) {
                        val capFactor = maxDimension.toFloat() / longest.toFloat()
                        targetW = (targetW * capFactor).roundToInt().coerceAtLeast(1)
                        targetH = (targetH * capFactor).roundToInt().coerceAtLeast(1)
                    }
                }

                val needsScale = targetW != preparedBitmap.width || targetH != preparedBitmap.height
                val outputBitmap = if (needsScale) {
                    Bitmap.createScaledBitmap(preparedBitmap, targetW, targetH, true).also {
                        scaledBitmap = it
                    }
                } else {
                    preparedBitmap
                }

                val stream = ByteArrayOutputStream()
                val (compressFormat, mimeType, effectiveQuality) = when (format.lowercase()) {
                    "png" -> Triple(Bitmap.CompressFormat.PNG, "image/png", 100)
                    "webp" -> {
                        val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            Bitmap.CompressFormat.WEBP_LOSSY
                        } else {
                            @Suppress("DEPRECATION")
                            Bitmap.CompressFormat.WEBP
                        }
                        Triple(fmt, "image/webp", quality)
                    }
                    else -> Triple(Bitmap.CompressFormat.JPEG, "image/jpeg", quality)
                }
                outputBitmap.compress(compressFormat, effectiveQuality, stream)
                val bytes = stream.toByteArray()
                val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)

                val metaJson = buildJsonObject {
                    put("width", outputBitmap.width)
                    put("height", outputBitmap.height)
                    put("original_width", rawBitmap.width)
                    put("original_height", rawBitmap.height)
                    put("mimeType", mimeType)
                    put("bytes", bytes.size)
                    put("redact_status_bar", redactStatusBar)
                    put("cropped", wasCropped)
                    if (crop != null) {
                        put("crop_x", crop.x)
                        put("crop_y", crop.y)
                        put("crop_width", workingBitmap.width)
                        put("crop_height", workingBitmap.height)
                    }
                }.toString()

                return ToolExecutionResult(
                    isError = false,
                    content = listOf(
                        McpContentItem(type = "image", data = base64, mimeType = mimeType),
                        McpContentItem(type = "text", text = metaJson)
                    ),
                    summary = "Captured ${outputBitmap.width}x${outputBitmap.height} $mimeType (${bytes.size / 1024} KB)"
                )
            } finally {
                val recycled = HashSet<Bitmap>()
                fun safeRecycle(bmp: Bitmap?) {
                    if (bmp != null && recycled.add(bmp) && !bmp.isRecycled) {
                        bmp.recycle()
                    }
                }
                safeRecycle(scaledBitmap)
                safeRecycle(redactedBitmap)
                safeRecycle(croppedBitmap)
                safeRecycle(rawBitmap)
            }
        }
    }
}
