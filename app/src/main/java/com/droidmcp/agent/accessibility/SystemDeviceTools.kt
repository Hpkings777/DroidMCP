package com.droidmcp.agent.accessibility

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import com.droidmcp.agent.service.McpNotificationListenerService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Modular Android phone, media, hardware, notification, and system-intent utilities invoked by
 * [DeviceAutomationBridge]. Keeps hardware and intent tools cleanly separated from Accessibility
 * gesture/tree code while using zero-permission or policy-compliant Android APIs.
 */
@Singleton
class SystemDeviceTools internal constructor(
    private val context: Context,
    private val canWriteSettingsProvider: () -> Boolean
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context = context,
        canWriteSettingsProvider = { Settings.System.canWrite(context) }
    )

    @Volatile
    private var lastTorchState: Boolean = false

    fun mediaControl(args: JsonObject): ToolExecutionResult {
        val action = args.stringArg("action")?.trim()?.lowercase().orEmpty()
        val keyCode = when (action) {
            "play_pause", "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return errorResult(
                "Invalid media action '$action'. Use play_pause, play, pause, next, previous, or stop."
            )
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return errorResult("AudioManager unavailable on this device.")

        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0))

        return textResult(
            buildJsonObject {
                put("success", true)
                put("action", action)
                put("music_active", am.isMusicActive)
            }.toString(),
            "Media control: $action"
        )
    }

    fun setVolume(args: JsonObject): ToolExecutionResult {
        val streamName = args.stringArg("stream")?.trim()?.lowercase() ?: "media"
        val streamType = when (streamName) {
            "media", "music" -> AudioManager.STREAM_MUSIC
            "ring", "ringer" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification", "notifications" -> AudioManager.STREAM_NOTIFICATION
            "voice", "call" -> AudioManager.STREAM_VOICE_CALL
            else -> return errorResult(
                "Unsupported audio stream '$streamName'. Use media, ring, alarm, notification, or voice."
            )
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return errorResult("AudioManager unavailable on this device.")

        val levelPercent = args.intArgOrNull("level_percent")
        val mute = args.boolArgOrNull("mute")
        val direction = args.stringArg("direction")?.trim()?.lowercase()
        if (levelPercent == null && mute == null && direction.isNullOrBlank()) {
            return errorResult("Provide 'level_percent' (0-100), 'direction' ('up'/'down'), and/or 'mute' (true/false).")
        }

        val maxVol = am.getStreamMaxVolume(streamType).coerceAtLeast(1)
        val minVol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { am.getStreamMinVolume(streamType) }.getOrDefault(0)
        } else {
            0
        }

        return runCatching {
            if (mute != null) {
                am.adjustStreamVolume(
                    streamType,
                    if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                    0
                )
            }
            if (levelPercent != null) {
                val clampedPct = levelPercent.coerceIn(0, 100)
                val targetIndex = (minVol + ((maxVol - minVol) * (clampedPct / 100f))).roundToInt()
                    .coerceIn(minVol, maxVol)
                am.setStreamVolume(streamType, targetIndex, 0)
            } else if (!direction.isNullOrBlank()) {
                val current = am.getStreamVolume(streamType)
                val step = ((maxVol - minVol) * 0.15f).roundToInt().coerceAtLeast(1)
                val targetIndex = when (direction) {
                    "up", "raise", "increase" -> (current + step).coerceIn(minVol, maxVol)
                    "down", "lower", "decrease" -> (current - step).coerceIn(minVol, maxVol)
                    else -> return errorResult("Unsupported direction '$direction'. Use 'up' or 'down'.")
                }
                am.setStreamVolume(streamType, targetIndex, 0)
            }
            val currentVol = am.getStreamVolume(streamType)
            val effectivePct = if (maxVol > 0) ((currentVol * 100f) / maxVol).roundToInt() else 0
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("stream", streamName)
                    put("volume_index", currentVol)
                    put("max_index", maxVol)
                    put("level_percent", effectivePct)
                    if (mute != null) put("muted", mute)
                }.toString(),
                "Set $streamName volume to $effectivePct%"
            )
        }.getOrElse { err ->
            errorResult("Failed adjusting '$streamName' volume: ${err.message}")
        }
    }

    fun toggleFlashlight(args: JsonObject): ToolExecutionResult {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return errorResult("CameraManager unavailable on this device.")
        val requested = args.boolArgOrNull("enabled")
        val targetState = requested ?: !lastTorchState

        return runCatching {
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facingBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && facingBack
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return errorResult("No camera flash unit found on this device.")

            cm.setTorchMode(cameraId, targetState)
            lastTorchState = targetState
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("enabled", targetState)
                    put("camera_id", cameraId)
                }.toString(),
                "Flashlight ${if (targetState) "ON" else "OFF"}"
            )
        }.getOrElse { err ->
            errorResult("Failed toggling flashlight: ${err.message}")
        }
    }

    fun setBrightness(args: JsonObject): ToolExecutionResult {
        val levelPercent = args.intArgOrNull("level_percent")
        val autoMode = args.boolArgOrNull("auto")
        if (levelPercent == null && autoMode == null) {
            return errorResult("Provide 'level_percent' (0-100) and/or 'auto' (true/false).")
        }

        if (!canWriteSettingsProvider()) {
            val openPrompt = args.boolArg("open_settings_if_denied", false)
            if (openPrompt) {
                runCatching {
                    val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
            }
            val payload = buildJsonObject {
                put("success", false)
                put("error", "ERR_WRITE_SETTINGS_REQUIRED")
                put("message", "Grant 'Modify system settings' permission to DroidMCP to change screen brightness.")
                put("settings_action", Settings.ACTION_MANAGE_WRITE_SETTINGS)
                put("opened_settings", openPrompt)
            }
            return ToolExecutionResult(
                isError = true,
                content = listOf(McpContentItem(type = "text", text = payload.toString())),
                summary = "Modify system settings permission required for brightness"
            )
        }

        return runCatching {
            val resolver = context.contentResolver
            if (autoMode != null) {
                val modeValue = if (autoMode) {
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                } else {
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                }
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, modeValue)
            }
            var appliedValue: Int? = null
            if (levelPercent != null) {
                val clamped = levelPercent.coerceIn(0, 100)
                if (autoMode == null) {
                    Settings.System.putInt(
                        resolver,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                    )
                }
                val raw = ((clamped / 100f) * 255f).roundToInt().coerceIn(1, 255)
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, raw)
                appliedValue = clamped
            }
            textResult(
                buildJsonObject {
                    put("success", true)
                    if (appliedValue != null) put("level_percent", appliedValue)
                    if (autoMode != null) put("auto", autoMode)
                }.toString(),
                when {
                    appliedValue != null -> "Set brightness to $appliedValue%"
                    autoMode == true -> "Enabled adaptive brightness"
                    else -> "Disabled adaptive brightness"
                }
            )
        }.getOrElse { err ->
            errorResult("Failed updating brightness: ${err.message}")
        }
    }

    fun openSystemSettings(args: JsonObject): ToolExecutionResult {
        val panel = args.stringArg("panel")?.trim()?.lowercase() ?: "main"
        val packageName = args.stringArg("package_name")?.trim()
        val intent = resolveSettingsIntent(panel, packageName)
            ?: return errorResult(
                "Unsupported settings panel '$panel'. Use wifi, bluetooth, battery, accessibility, display, sound, location, notifications, app_details, or main."
            )

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("panel", panel)
                    put("action", intent.action.orEmpty())
                }.toString(),
                "Opened $panel settings"
            )
        }.getOrElse { err ->
            errorResult("Failed opening '$panel' settings: ${err.message}")
        }
    }

    fun wakeScreen(args: JsonObject): ToolExecutionResult {
        val keepAwakeSec = args.intArg("keep_awake_sec", 5).coerceIn(1, 60)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return errorResult("PowerManager unavailable on this device.")
        val wasInteractive = pm.isInteractive

        return runCatching {
            @Suppress("DEPRECATION")
            val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP
            val lock = pm.newWakeLock(flags, "DroidMCP::AgentWakeScreen")
            lock.setReferenceCounted(false)
            lock.acquire(keepAwakeSec * 1_000L)
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("was_interactive", wasInteractive)
                    put("keep_awake_sec", keepAwakeSec)
                }.toString(),
                "Woke screen for ${keepAwakeSec}s"
            )
        }.getOrElse { err ->
            errorResult("Failed waking screen: ${err.message}")
        }
    }

    fun dismissNotification(args: JsonObject): ToolExecutionResult {
        val listener = McpNotificationListenerService.instance
            ?: return errorResult("ERR_NOTIFICATION_LISTENER_DISABLED: Enable DroidMCP Notification Access in Android Settings.")
        val key = args.stringArg("key")
        val pkg = args.stringArg("package_name")
        val allClearable = args.boolArg("all_clearable", false)

        return listener.dismissNotifications(key = key, packageName = pkg, allClearable = allClearable).fold(
            onSuccess = { count ->
                textResult(
                    buildJsonObject {
                        put("success", true)
                        put("dismissed_count", count)
                    }.toString(),
                    "Dismissed $count notification(s)"
                )
            },
            onFailure = { err ->
                errorResult("Failed dismissing notification: ${err.message}")
            }
        )
    }

    fun replyNotification(args: JsonObject): ToolExecutionResult {
        val listener = McpNotificationListenerService.instance
            ?: return errorResult("ERR_NOTIFICATION_LISTENER_DISABLED: Enable DroidMCP Notification Access in Android Settings.")
        val key = args.stringArg("key").orEmpty()
        val text = args.stringArg("text").orEmpty()
        if (key.isBlank() || text.isBlank()) {
            return errorResult("Both 'key' and non-empty 'text' are required for reply_notification.")
        }

        return listener.replyToNotification(key = key, replyText = text).fold(
            onSuccess = { pkg ->
                textResult(
                    buildJsonObject {
                        put("success", true)
                        put("package_name", pkg)
                        put("length", text.length)
                    }.toString(),
                    "Replied to notification ($pkg)"
                )
            },
            onFailure = { err ->
                errorResult("Failed replying to notification: ${err.message}")
            }
        )
    }

    fun setAlarmOrTimer(args: JsonObject): ToolExecutionResult {
        val type = args.stringArg("type")?.trim()?.lowercase().orEmpty()
        val label = args.stringArg("label")?.trim().orEmpty()
        val skipUi = args.boolArg("skip_ui", true)

        val intent = when (type) {
            "alarm" -> {
                val hour = args.intArgOrNull("hour")
                val minute = args.intArgOrNull("minute")
                if (hour == null || minute == null || hour !in 0..23 || minute !in 0..59) {
                    return errorResult("Alarm requires valid 'hour' (0-23) and 'minute' (0-59).")
                }
                Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
                    if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            "timer" -> {
                val durationSec = args.intArgOrNull("duration_sec")
                if (durationSec == null || durationSec !in 1..86_400) {
                    return errorResult("Timer requires 'duration_sec' between 1 and 86400.")
                }
                Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, durationSec)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
                    if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            else -> return errorResult("Invalid 'type': use 'alarm' or 'timer'.")
        }

        return runCatching {
            context.startActivity(intent)
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("type", type)
                    if (label.isNotBlank()) put("label", label)
                    put("skip_ui", skipUi)
                }.toString(),
                "Scheduled $type${if (label.isNotBlank()) " ($label)" else ""}"
            )
        }.getOrElse { err ->
            errorResult("Failed scheduling $type: ${err.message}")
        }
    }

    fun shareContent(args: JsonObject): ToolExecutionResult {
        val text = args.stringArg("text").orEmpty()
        if (text.isBlank()) return errorResult("Missing required argument: 'text'.")
        val subject = args.stringArg("subject")?.trim()
        val targetPackage = args.stringArg("target_package")?.trim()

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (!subject.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (!targetPackage.isNullOrBlank()) setPackage(targetPackage)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launchIntent = if (targetPackage.isNullOrBlank()) {
            Intent.createChooser(sendIntent, "Share via DroidMCP").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            sendIntent
        }

        return runCatching {
            context.startActivity(launchIntent)
            textResult(
                buildJsonObject {
                    put("success", true)
                    put("length", text.length)
                    if (!targetPackage.isNullOrBlank()) put("target_package", targetPackage)
                }.toString(),
                "Opened share sheet (${text.length} chars)"
            )
        }.getOrElse { err ->
            errorResult("Failed sharing content: ${err.message}")
        }
    }

    fun hapticFeedback(args: JsonObject): ToolExecutionResult {
        val pattern = args.stringArg("pattern")?.trim()?.lowercase() ?: "tick"
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return errorResult("Vibrator service unavailable on this device.")

        if (!vibrator.hasVibrator()) {
            return textResult("""{"success":false,"reason":"no_vibrator"}""", "Device has no vibrator")
        }

        val effect = when (pattern) {
            "tick" -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            "confirm", "click" -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            "double" -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
            "heavy" -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            else -> return errorResult("Unsupported haptic pattern '$pattern'. Use tick, confirm, double, or heavy.")
        }
        vibrator.vibrate(effect)
        return textResult(
            buildJsonObject {
                put("success", true)
                put("pattern", pattern)
            }.toString(),
            "Triggered '$pattern' haptic"
        )
    }

    suspend fun showToast(args: JsonObject): ToolExecutionResult {
        val message = args.stringArg("message")?.trim().orEmpty()
        if (message.isBlank()) return errorResult("Missing required argument: 'message'.")
        val longDuration = args.boolArg("long_duration", false)
        val clipped = message.take(200)
        withContext(Dispatchers.Main.immediate) {
            Toast.makeText(
                context,
                clipped,
                if (longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            ).show()
        }
        return textResult(
            buildJsonObject {
                put("success", true)
                put("message", clipped)
            }.toString(),
            "Displayed toast"
        )
    }

    fun openUri(args: JsonObject): ToolExecutionResult {
        val uriRaw = args.stringArg("uri")?.trim().orEmpty()
        val actionRaw = args.stringArg("action")?.trim().orEmpty()
        val targetPackage = args.stringArg("package_name")?.trim().orEmpty()

        val validation = validateSafeUriAndAction(uriRaw, actionRaw)
        if (validation.isFailure) {
            return errorResult(validation.exceptionOrNull()?.message ?: "Unsafe URI or intent action blocked.")
        }
        val (resolvedAction, validatedUri) = validation.getOrThrow()

        return runCatching {
            val intent = Intent(resolvedAction).apply {
                if (validatedUri != null) {
                    data = Uri.parse(validatedUri)
                }
                if (targetPackage.isNotBlank()) {
                    setPackage(targetPackage)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            textResult(
                buildJsonObject {
                    put("opened", true)
                    put("action", resolvedAction)
                    if (validatedUri != null) put("uri", validatedUri)
                    if (targetPackage.isNotBlank()) put("package_name", targetPackage)
                }.toString(),
                "Opened ${validatedUri ?: resolvedAction}"
            )
        }.getOrElse { err ->
            errorResult("Failed to open URI/intent: ${err.message}")
        }
    }

    private fun resolveSettingsIntent(panel: String, packageName: String?): Intent? {
        return when (panel) {
            "main", "settings" -> Intent(Settings.ACTION_SETTINGS)
            "wifi", "wi-fi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth", "bt" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "battery" -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "sound", "volume" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "location", "gps" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "notifications" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName?.ifBlank { null } ?: context.packageName)
            }
            "app_details" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                val targetPkg = packageName?.ifBlank { null } ?: context.packageName
                data = Uri.parse("package:$targetPkg")
            }
            else -> null
        }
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

    companion object {
        val ALLOWED_URI_SCHEMES: Set<String> = setOf(
            "https", "http", "mailto", "tel", "geo", "sms", "smsto", "market", "android-app"
        )

        val ALLOWED_INTENT_ACTIONS: Map<String, String> = mapOf(
            "ACTION_VIEW" to Intent.ACTION_VIEW,
            "ACTION_DIAL" to Intent.ACTION_DIAL,
            "ACTION_SENDTO" to Intent.ACTION_SENDTO,
            "ACTION_SETTINGS" to Settings.ACTION_SETTINGS,
            "ACTION_WIFI_SETTINGS" to Settings.ACTION_WIFI_SETTINGS,
            "ACTION_BLUETOOTH_SETTINGS" to Settings.ACTION_BLUETOOTH_SETTINGS
        )

        private val SETTINGS_ONLY_ACTIONS = setOf(
            Settings.ACTION_SETTINGS,
            Settings.ACTION_WIFI_SETTINGS,
            Settings.ACTION_BLUETOOTH_SETTINGS
        )

        /**
         * Validates that a requested URI scheme and Android Intent action strictly belong to the
         * safe allowlist (blocking file://, content://, javascript:, intent:, and arbitrary actions).
         */
        fun validateSafeUriAndAction(
            uriRaw: String,
            actionRaw: String = ""
        ): Result<Pair<String, String?>> {
            val cleanActionKey = actionRaw.trim().uppercase()
            val resolvedAction = if (cleanActionKey.isEmpty()) {
                Intent.ACTION_VIEW
            } else {
                ALLOWED_INTENT_ACTIONS[cleanActionKey]
                    ?: return Result.failure(
                        IllegalArgumentException(
                            "Intent action '$actionRaw' is not allowlisted. Allowed: ${ALLOWED_INTENT_ACTIONS.keys.joinToString(", ")}"
                        )
                    )
            }

            val cleanUri = uriRaw.trim()
            if (cleanUri.isEmpty()) {
                return if (resolvedAction in SETTINGS_ONLY_ACTIONS) {
                    Result.success(resolvedAction to null)
                } else {
                    Result.failure(
                        IllegalArgumentException("Missing 'uri' parameter for action $resolvedAction.")
                    )
                }
            }

            val colonIdx = cleanUri.indexOf(':')
            if (colonIdx <= 0) {
                return Result.failure(
                    IllegalArgumentException("URI '$cleanUri' must include an explicit scheme (e.g. https:, geo:, tel:).")
                )
            }
            val scheme = cleanUri.substring(0, colonIdx).lowercase()
            if (scheme !in ALLOWED_URI_SCHEMES) {
                return Result.failure(
                    IllegalArgumentException(
                        "URI scheme '$scheme:' is blocked for security. Allowed schemes: ${ALLOWED_URI_SCHEMES.joinToString(", ")}"
                    )
                )
            }

            return Result.success(resolvedAction to cleanUri)
        }
    }
}
