package com.droidmcp.agent.mcp

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class MacroStep(
    val tool: String,
    val argsJson: String,
    val label: String
)

/**
 * Records real user UI interactions via [com.droidmcp.agent.accessibility.McpAccessibilityService]
 * into replayable MCP tool steps ("Teach by Example" Recorded Macros).
 */
@Singleton
class MacroRecorder @Inject constructor() {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordedSteps = MutableStateFlow<List<MacroStep>>(emptyList())
    val recordedSteps: StateFlow<List<MacroStep>> = _recordedSteps.asStateFlow()

    @Volatile
    private var lastRecordedPackage: String? = null

    @Volatile
    private var lastClickKey: String? = null

    @Volatile
    private var lastClickElapsedMs: Long = 0L

    fun startRecording() {
        lastRecordedPackage = null
        lastClickKey = null
        lastClickElapsedMs = 0L
        _recordedSteps.value = emptyList()
        _isRecording.value = true
        isRecordingActive = true
        activeRecorder = this
    }

    fun stopRecording(): List<MacroStep> {
        _isRecording.value = false
        isRecordingActive = false
        val captured = _recordedSteps.value
        return captured
    }

    fun cancelRecording() {
        _isRecording.value = false
        isRecordingActive = false
        _recordedSteps.value = emptyList()
    }

    fun recordAppSwitch(packageName: String, ownPackageName: String) {
        if (!_isRecording.value) return
        val pkg = packageName.trim()
        if (pkg.isEmpty() || pkg == ownPackageName || pkg == lastRecordedPackage) return
        if (pkg == "com.android.systemui" || pkg.contains("inputmethod") || pkg.contains("launcher")) return

        lastRecordedPackage = pkg
        val args = buildJsonObject { put("package_name", pkg) }
        appendStep(
            MacroStep(
                tool = "launch_app",
                argsJson = args.toString(),
                label = "Open ${pkg.substringAfterLast('.')}"
            )
        )
    }

    fun recordClick(
        text: String?,
        contentDescription: String?,
        viewIdResourceName: String?
    ) {
        if (!_isRecording.value) return
        val cleanText = text?.trim()?.take(80).orEmpty()
        val cleanDesc = contentDescription?.trim()?.take(80).orEmpty()
        val cleanId = viewIdResourceName?.substringAfterLast('/')?.trim()?.take(80).orEmpty()

        val (argKey, argVal, label) = when {
            cleanText.isNotEmpty() -> Triple("text", cleanText, "Tap '$cleanText'")
            cleanDesc.isNotEmpty() -> Triple("desc", cleanDesc, "Tap '$cleanDesc'")
            cleanId.isNotEmpty() -> Triple("id", cleanId, "Tap #$cleanId")
            else -> return
        }

        val dedupKey = "$argKey:$argVal"
        val now = SystemClock.elapsedRealtime()
        if (dedupKey == lastClickKey && (now - lastClickElapsedMs) < CLICK_DEDUP_MS) {
            return
        }
        lastClickKey = dedupKey
        lastClickElapsedMs = now

        val args = buildJsonObject { put(argKey, argVal) }
        appendStep(
            MacroStep(
                tool = "click_node",
                argsJson = args.toString(),
                label = label
            )
        )
    }

    fun recordTextInput(text: String) {
        if (!_isRecording.value) return
        val clean = text.trim().take(200)
        if (clean.isEmpty()) return
        val args = buildJsonObject {
            put("text", clean)
            put("clear_existing", true)
        }
        val step = MacroStep(
            tool = "input_text",
            argsJson = args.toString(),
            label = "Type '${clean.take(28)}'"
        )
        val current = _recordedSteps.value.toMutableList()
        // Coalesce consecutive keystroke events on the same input field into one clean step
        if (current.lastOrNull()?.tool == "input_text") {
            current[current.lastIndex] = step
        } else if (current.size < MAX_MACRO_STEPS) {
            current.add(step)
        }
        _recordedSteps.value = current
    }

    private fun appendStep(step: MacroStep) {
        val current = _recordedSteps.value
        if (current.size >= MAX_MACRO_STEPS) return
        _recordedSteps.value = current + step
    }

    companion object {
        const val MAX_MACRO_STEPS = 12
        private const val CLICK_DEDUP_MS = 280L

        private val json = Json { ignoreUnknownKeys = true }

        @Volatile
        var isRecordingActive: Boolean = false
            private set

        @Volatile
        var activeRecorder: MacroRecorder? = null
            private set

        fun encodeSteps(steps: List<MacroStep>): String = json.encodeToString(steps)

        fun decodeSteps(raw: String): List<MacroStep> =
            runCatching { json.decodeFromString<List<MacroStep>>(raw) }.getOrDefault(emptyList())

        fun parseStepArgs(argsJson: String): JsonObject =
            runCatching { json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull()
                ?: JsonObject(emptyMap())
    }
}
