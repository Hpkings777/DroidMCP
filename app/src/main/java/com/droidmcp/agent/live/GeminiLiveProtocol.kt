package com.droidmcp.agent.live

import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.McpToolSpec
import com.droidmcp.agent.domain.VoiceBehaviorPreset
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * Pure, deterministic protocol codec for Gemini Live (`BidiGenerateContent` v1beta WebSocket API)
 * and `/v1beta/models` Live model discovery.
 *
 * Uses `java.util.Base64` (API 26+) so every codec method is 100% unit-testable on the JVM without
 * Android framework stubs.
 */
object GeminiLiveProtocol {

    const val MODELS_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100"
    const val WS_BASE_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val DEFAULT_VOICE_NAME = "Aoede"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Keys present in JSON Schema Draft 7 / MCP tool schemas that Gemini's OpenAPI Schema subset
     * rejects during `BidiGenerateContentSetup`.
     */
    private val UNSUPPORTED_SCHEMA_KEYS = setOf(
        "additionalProperties",
        "\$schema",
        "\$id",
        "\$defs",
        "definitions",
        "default",
        "title",
        "examples",
        "minLength",
        "maxLength",
        "minimum",
        "maximum",
        "exclusiveMinimum",
        "exclusiveMaximum",
        "pattern",
        "const",
        "oneOf",
        "anyOf",
        "allOf"
    )

    fun buildWebSocketUrl(apiKey: String): String = "$WS_BASE_URL?key=${apiKey.trim()}"

    /**
     * Recursively sanitizes an MCP JSON Schema into Gemini Live's strict OpenAPI Schema subset:
     * - Strips unsupported JSON Schema keywords (`additionalProperties`, `$schema`, `default`, etc.)
     * - Uppercases `type` (`"object"` -> `"OBJECT"`, `"string"` -> `"STRING"`, etc.)
     * - Guarantees every `ARRAY` node has a valid sanitized `items` schema (synthesizing a fallback
     *   if omitted so Gemini never rejects with `items: missing field`, HTTP/WS 1007)
     * - Converts any nested `OBJECT` with zero/missing `properties` into `STRING` (with a
     *   `"(JSON object string)"` hint) because Gemini Live rejects empty-property nested OBJECTs
     * - Retains `enum` strictly on `STRING` types
     * - Filters `required` to keys actually present in `properties`
     */
    fun sanitizeSchemaForGemini(
        schema: JsonObject,
        isTopLevel: Boolean = true
    ): JsonObject {
        val rawType = schema["type"]?.jsonPrimitive?.content?.trim().orEmpty()
        val geminiType = mapGeminiSchemaType(rawType)
        val rawProps = schema["properties"] as? JsonObject

        val sanitizedProps: JsonObject? = if (rawProps != null && rawProps.isNotEmpty()) {
            buildJsonObject {
                rawProps.forEach { (key, value) ->
                    if (value is JsonObject) {
                        put(key, sanitizeSchemaForGemini(value, isTopLevel = false))
                    }
                }
            }.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        // Gemini Live rejects nested OBJECT schemas with empty/missing properties (e.g. arbitrary dict)
        val convertedEmptyNestedObject = !isTopLevel && geminiType == "OBJECT" && sanitizedProps == null
        val effectiveType = if (convertedEmptyNestedObject) "STRING" else geminiType

        val baseDescription = schema["description"]?.jsonPrimitive?.content?.trim().orEmpty()
        val effectiveDescription = if (convertedEmptyNestedObject) {
            when {
                baseDescription.isEmpty() -> "JSON object string (e.g. \"{}\")"
                baseDescription.contains("JSON object string", ignoreCase = true) -> baseDescription
                else -> "$baseDescription (JSON object string)"
            }
        } else {
            baseDescription
        }

        return buildJsonObject {
            if (effectiveType.isNotEmpty()) {
                put("type", effectiveType)
            }
            if (effectiveDescription.isNotBlank()) {
                put("description", effectiveDescription)
            }

            // Gemini only supports enum on STRING schemas
            if (effectiveType == "STRING") {
                (schema["enum"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { enumArr ->
                    val enumValues = enumArr.mapNotNull { el ->
                        runCatching { el.jsonPrimitive.content }.getOrNull()
                    }
                    if (enumValues.isNotEmpty()) {
                        put("enum", buildJsonArray {
                            enumValues.forEach { add(JsonPrimitive(it)) }
                        })
                    }
                }
            }

            if (effectiveType == "OBJECT" && sanitizedProps != null) {
                put("properties", sanitizedProps)
                (schema["required"] as? JsonArray)?.let { reqArr ->
                    val validReq = reqArr.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
                        .filter { it in sanitizedProps }
                    if (validReq.isNotEmpty()) {
                        put("required", buildJsonArray {
                            validReq.forEach { add(JsonPrimitive(it)) }
                        })
                    }
                }
            }

            if (effectiveType == "ARRAY") {
                val rawItems = schema["items"] as? JsonObject
                val sanitizedItems = if (rawItems != null) {
                    sanitizeSchemaForGemini(rawItems, isTopLevel = false)
                } else {
                    buildJsonObject { put("type", "STRING") }
                }
                put("items", sanitizedItems)
            }

            // Copy any other safe primitive fields not explicitly stripped or already handled
            schema.forEach { (k, v) ->
                if (k !in UNSUPPORTED_SCHEMA_KEYS &&
                    k != "type" &&
                    k != "description" &&
                    k != "properties" &&
                    k != "required" &&
                    k != "items" &&
                    k != "enum"
                ) {
                    if (v is JsonPrimitive) {
                        put(k, v)
                    }
                }
            }
        }
    }

    /**
     * Transparently deserializes stringified JSON objects back into [JsonObject]s whenever a tool's
     * MCP schema expects an `object` (for example `batch_actions.steps[].arguments` which Gemini
     * Live sends as a JSON string after schema sanitization).
     */
    fun normalizeToolCallArgs(args: JsonObject, toolSchema: JsonObject?): JsonObject {
        if (toolSchema == null || args.isEmpty()) return args
        return normalizeObjectBySchema(args, toolSchema)
    }

    private fun normalizeObjectBySchema(obj: JsonObject, schema: JsonObject): JsonObject {
        val schemaProps = schema["properties"] as? JsonObject ?: return obj
        var changed = false
        val normalized = buildJsonObject {
            obj.forEach { (key, value) ->
                val propSchema = schemaProps[key] as? JsonObject
                val updated = normalizeElementBySchema(value, propSchema)
                if (updated !== value) changed = true
                put(key, updated)
            }
        }
        return if (changed) normalized else obj
    }

    private fun normalizeElementBySchema(element: JsonElement, schema: JsonObject?): JsonElement {
        if (schema == null) return element
        val expectedType = schema["type"]?.jsonPrimitive?.content?.lowercase().orEmpty()
        return when (expectedType) {
            "object" -> {
                val parsedObj: JsonObject? = when (element) {
                    is JsonObject -> element
                    is JsonPrimitive -> {
                        if (element.isString) {
                            val trimmed = element.content.trim()
                            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                                runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }
                    else -> null
                }
                if (parsedObj != null) normalizeObjectBySchema(parsedObj, schema) else element
            }
            "array" -> {
                val itemSchema = schema["items"] as? JsonObject
                if (element is JsonArray && itemSchema != null) {
                    buildJsonArray {
                        element.forEach { item ->
                            add(normalizeElementBySchema(item, itemSchema))
                        }
                    }
                } else {
                    element
                }
            }
            else -> element
        }
    }

    private fun mapGeminiSchemaType(rawType: String): String = when (rawType.lowercase()) {
        "object" -> "OBJECT"
        "string" -> "STRING"
        "integer" -> "INTEGER"
        "number" -> "NUMBER"
        "boolean" -> "BOOLEAN"
        "array" -> "ARRAY"
        "" -> "OBJECT"
        else -> rawType.uppercase()
    }

    /**
     * Generates Gemini Live `functionDeclarations` from the currently enabled tools in
     * [com.droidmcp.agent.mcp.McpToolCatalog].
     */
    fun buildFunctionDeclarations(
        allTools: List<McpToolSpec>,
        policies: List<ToolPolicyEntity>
    ): JsonArray {
        val policyByName = policies.associateBy { it.toolName }
        return buildJsonArray {
            allTools.forEach { spec ->
                val enabled = policyByName[spec.name]?.enabled ?: spec.defaultEnabled
                if (!enabled) return@forEach
                add(
                    buildJsonObject {
                        put("name", spec.name)
                        put("description", spec.description.take(512))
                        val sanitizedParams = sanitizeSchemaForGemini(spec.inputSchema, isTopLevel = true)
                        val hasProps = (sanitizedParams["properties"] as? JsonObject)?.isNotEmpty() == true
                        if (hasProps) {
                            put("parameters", sanitizedParams)
                        }
                    }
                )
            }
        }
    }

    /**
     * Builds the initial `BidiGenerateContentSetup` payload sent immediately upon WebSocket open.
     */
    fun buildSetupMessage(
        modelId: String,
        systemInstruction: String,
        functionDeclarations: JsonArray,
        voiceName: String = DEFAULT_VOICE_NAME,
        resumptionHandle: String? = null
    ): String {
        val cleanModel = modelId.trim().removePrefix("models/")
        val fullModel = "models/$cleanModel"
        val cleanHandle = resumptionHandle?.trim()?.takeIf { it.isNotBlank() }

        val payload = buildJsonObject {
            putJsonObject("setup") {
                put("model", fullModel)
                putJsonObject("generationConfig") {
                    putJsonArray("responseModalities") {
                        add(JsonPrimitive("AUDIO"))
                    }
                    putJsonObject("speechConfig") {
                        putJsonObject("voiceConfig") {
                            putJsonObject("prebuiltVoiceConfig") {
                                put("voiceName", voiceName)
                            }
                        }
                    }
                }
                putJsonObject("sessionResumption") {
                    if (cleanHandle != null) {
                        put("handle", cleanHandle)
                    }
                }
                putJsonObject("inputAudioTranscription") {}
                putJsonObject("outputAudioTranscription") {}
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") {
                        add(
                            buildJsonObject {
                                put("text", systemInstruction)
                            }
                        )
                    }
                }
                if (functionDeclarations.isNotEmpty()) {
                    putJsonArray("tools") {
                        add(
                            buildJsonObject {
                                put("functionDeclarations", functionDeclarations)
                            }
                        )
                    }
                }
            }
        }
        return json.encodeToString(payload)
    }

    /**
     * Builds a `realtimeInput` audio chunk message for 16 kHz 16-bit PCM mono microphone frames.
     */
    fun buildRealtimeAudioMessage(pcm16kBytes: ByteArray): String {
        val b64 = Base64.getEncoder().encodeToString(pcm16kBytes)
        val payload = buildJsonObject {
            putJsonObject("realtimeInput") {
                putJsonObject("audio") {
                    put("mimeType", "audio/pcm;rate=16000")
                    put("data", b64)
                }
            }
        }
        return json.encodeToString(payload)
    }

    /**
     * Signals server VAD that the user muted/paused microphone input so the turn flushes cleanly.
     */
    fun buildAudioStreamEndMessage(): String {
        val payload = buildJsonObject {
            putJsonObject("realtimeInput") {
                put("audioStreamEnd", true)
            }
        }
        return json.encodeToString(payload)
    }

    /**
     * Streams a JPEG visual frame via `realtimeInput.video` (used for real screenshot vision).
     */
    fun buildRealtimeVideoMessage(jpegBytes: ByteArray): String {
        val b64 = Base64.getEncoder().encodeToString(jpegBytes)
        val payload = buildJsonObject {
            putJsonObject("realtimeInput") {
                putJsonObject("video") {
                    put("mimeType", "image/jpeg")
                    put("data", b64)
                }
            }
        }
        return json.encodeToString(payload)
    }

    /**
     * Sends a silent text turn via `realtimeInput.text` (preferred by Gemini 3.1+ and 4.x Live models).
     */
    fun buildRealtimeTextMessage(text: String): String {
        val payload = buildJsonObject {
            putJsonObject("realtimeInput") {
                put("text", text)
            }
        }
        return json.encodeToString(payload)
    }

    /**
     * Sends a silent text turn (`clientContent` with `turnComplete = true`) for Gemini 2.x Live models.
     */
    fun buildClientTextMessage(text: String): String {
        val payload = buildJsonObject {
            putJsonObject("clientContent") {
                putJsonArray("turns") {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            putJsonArray("parts") {
                                add(
                                    buildJsonObject {
                                        put("text", text)
                                    }
                                )
                            }
                        }
                    )
                }
                put("turnComplete", true)
            }
        }
        return json.encodeToString(payload)
    }

    /**
     * Returns true when [modelId] is a Gemini 3.1+ or 4.x+ Live model supporting `realtimeInput.text`.
     */
    fun usesRealtimeInputText(modelId: String): Boolean {
        val lower = modelId.lowercase().removePrefix("models/")
        val match = VERSION_REGEX.find(lower) ?: return false
        val major = match.groupValues[1].toIntOrNull() ?: return false
        val minor = match.groupValues[2].toIntOrNull() ?: 0
        return major >= 4 || (major == 3 && minor >= 1)
    }

    /**
     * Builds the optimal silent text prompt payload for the active model generation:
     * `realtimeInput.text` for 3.1+/4.x models, `clientContent` for 2.x models.
     */
    fun buildTextTurnMessage(text: String, modelId: String): String =
        if (usesRealtimeInputText(modelId)) {
            buildRealtimeTextMessage(text)
        } else {
            buildClientTextMessage(text)
        }

    /**
     * Sends `toolResponse.functionResponses[]` back to Gemini with matching call `id` and `name`.
     */
    fun buildToolResponseMessage(responses: List<GeminiToolResponseItem>): String {
        val payload = buildJsonObject {
            putJsonObject("toolResponse") {
                putJsonArray("functionResponses") {
                    responses.forEach { item ->
                        add(
                            buildJsonObject {
                                put("id", item.id)
                                put("name", item.name)
                                put("response", item.response)
                            }
                        )
                    }
                }
            }
        }
        return json.encodeToString(payload)
    }

    /**
     * Parses incoming WebSocket server frames (text or UTF-8 binary JSON) into structured events.
     * Note: a single server frame may contain multiple signals (e.g. audio + outputTranscription +
     * turnComplete), so this returns an ordered list of [GeminiLiveServerEvent]s.
     */
    fun parseServerEvents(rawJson: String): List<GeminiLiveServerEvent> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return emptyList()

        val events = mutableListOf<GeminiLiveServerEvent>()

        // Explicit server error frame
        (root["error"] as? JsonObject)?.let { errObj ->
            val msg = errObj["message"]?.jsonPrimitive?.content ?: errObj.toString()
            events.add(GeminiLiveServerEvent.ServerError(msg))
            return events
        }

        if (root.containsKey("setupComplete")) {
            events.add(GeminiLiveServerEvent.SetupComplete)
        }

        (root["sessionResumptionUpdate"] as? JsonObject)?.let { resumeObj ->
            val newHandle = resumeObj["newHandle"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
            val resumable = resumeObj["resumable"]?.jsonPrimitive?.booleanOrNull ?: (newHandle != null)
            events.add(
                GeminiLiveServerEvent.SessionResumptionUpdate(
                    newHandle = newHandle,
                    resumable = resumable
                )
            )
        }

        (root["goAway"] as? JsonObject)?.let { goAway ->
            events.add(GeminiLiveServerEvent.GoAway(goAway["timeLeft"]?.jsonPrimitive?.content))
        }

        (root["toolCallCancellation"] as? JsonObject)?.let { cancelObj ->
            val ids = (cancelObj["ids"] as? JsonArray)
                ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
                .orEmpty()
            if (ids.isNotEmpty()) {
                events.add(GeminiLiveServerEvent.ToolCallCancellation(ids))
            }
        }

        (root["toolCall"] as? JsonObject)?.let { toolCallObj ->
            val calls = (toolCallObj["functionCalls"] as? JsonArray)?.mapNotNull { el ->
                val callObj = el as? JsonObject ?: return@mapNotNull null
                val name = callObj["name"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (name.isBlank()) return@mapNotNull null
                val id = callObj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
                    .ifBlank { "call_${System.nanoTime()}" }
                val args = (callObj["args"] as? JsonObject) ?: JsonObject(emptyMap())
                GeminiFunctionCall(id = id, name = name, args = args)
            }.orEmpty()
            if (calls.isNotEmpty()) {
                events.add(GeminiLiveServerEvent.ToolCall(calls))
            }
        }

        (root["serverContent"] as? JsonObject)?.let { content ->
            if (content["interrupted"]?.jsonPrimitive?.booleanOrNull == true) {
                events.add(GeminiLiveServerEvent.Interrupted)
            }

            (content["inputTranscription"] as? JsonObject)?.get("text")?.jsonPrimitive?.content
                ?.takeIf { it.isNotEmpty() }
                ?.let { events.add(GeminiLiveServerEvent.InputTranscript(it)) }

            (content["outputTranscription"] as? JsonObject)?.get("text")?.jsonPrimitive?.content
                ?.takeIf { it.isNotEmpty() }
                ?.let { events.add(GeminiLiveServerEvent.OutputTranscript(it)) }

            (content["modelTurn"] as? JsonObject)?.let { turn ->
                (turn["parts"] as? JsonArray)?.forEach { partEl ->
                    val part = partEl as? JsonObject ?: return@forEach
                    (part["inlineData"] as? JsonObject)?.let { inline ->
                        val mime = inline["mimeType"]?.jsonPrimitive?.content.orEmpty()
                        val b64 = inline["data"]?.jsonPrimitive?.content.orEmpty()
                        if (b64.isNotBlank() && (mime.startsWith("audio/", ignoreCase = true) || mime.isBlank())) {
                            runCatching { Base64.getDecoder().decode(b64) }.getOrNull()?.let { bytes ->
                                if (bytes.isNotEmpty()) {
                                    events.add(GeminiLiveServerEvent.AudioChunk(bytes))
                                }
                            }
                        }
                    }
                    part["text"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { txt ->
                        events.add(GeminiLiveServerEvent.ModelText(txt))
                    }
                }
            }

            if (content["turnComplete"]?.jsonPrimitive?.booleanOrNull == true) {
                events.add(GeminiLiveServerEvent.TurnComplete)
            }
        }

        return events
    }

    /**
     * Parses `GET /v1beta/models`, filtering strictly for models supporting `bidiGenerateContent`
     * and sorting newest / recommended native-audio Live models first.
     */
    fun parseLiveModelsResponse(rawJson: String): List<GeminiLiveModelInfo> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return emptyList()
        val modelsArray = root["models"] as? JsonArray ?: return emptyList()

        val rawList = modelsArray.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val methods = (obj["supportedGenerationMethods"] as? JsonArray)
                ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
                .orEmpty()
            if (methods.none { it.equals("bidiGenerateContent", ignoreCase = true) }) {
                return@mapNotNull null
            }
            val fullName = obj["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val id = fullName.removePrefix("models/")
            if (id.isBlank()) return@mapNotNull null
            val displayName = obj["displayName"]?.jsonPrimitive?.content?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: id
            val description = obj["description"]?.jsonPrimitive?.content?.trim().orEmpty()
            GeminiLiveModelInfo(
                id = id,
                displayName = displayName,
                description = description,
                isRecommended = false
            )
        }

        val sorted = rawList.sortedWith(
            compareByDescending<GeminiLiveModelInfo> { modelPriorityScore(it.id) }
                .thenBy { it.id }
        )

        return sorted.mapIndexed { idx, info ->
            info.copy(isRecommended = idx == 0)
        }
    }

    private val VERSION_REGEX = Regex("""(?:gemini[-_])?(\d+)\.(\d+)""")

    internal fun modelPriorityScore(id: String): Int {
        val lower = id.lowercase()
        var score = 0
        val versionMatch = VERSION_REGEX.find(lower)
        val major = versionMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minor = versionMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
        score += when {
            major >= 4 -> 800 + minor * 20
            major == 3 && minor >= 1 -> 700 + (minor - 1) * 20
            major == 3 -> 600
            major == 2 && minor >= 5 -> 400
            major == 2 -> 200
            else -> 0
        }
        if (lower.contains("native-audio")) score += 120
        if (lower.contains("flash")) score += 80
        if (lower.contains("live")) score += 50
        if (lower.contains("latest")) score += 30
        if (lower.contains("preview") || lower.contains("exp")) score += 10
        if (lower.contains("thinking")) score -= 25
        return score
    }

    fun buildGeminiSystemInstruction(
        mcpInstructions: String,
        preset: VoiceBehaviorPreset = VoiceBehaviorPreset.FAST_BRIEF,
        customInstructions: String = "",
        personalMemory: List<String> = emptyList()
    ): String = buildString {
        appendLine("You are DroidMCP Voice Control, an on-device voice & action assistant controlling this Android phone directly.")
        appendLine("When the user asks you to perform any action or check anything on the phone, immediately invoke the appropriate Android tool(s) rather than guessing.")
        appendLine("When you call take_screenshot, the captured screen image is streamed directly to your visual input right before the tool response so you can inspect it directly.")
        appendLine("Never read raw JSON, node IDs, or package names aloud unless the user explicitly asks.")
        if (preset.directive.isNotBlank()) {
            appendLine()
            appendLine("[BEHAVIOR STYLE: ${preset.label}]")
            appendLine(preset.directive)
        }
        val cleanCustom = customInstructions.trim()
        if (cleanCustom.isNotEmpty()) {
            appendLine()
            appendLine("[CUSTOM USER INSTRUCTIONS]")
            appendLine(cleanCustom)
        }
        val cleanMemory = personalMemory.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanMemory.isNotEmpty()) {
            appendLine()
            appendLine("[PERSONAL MEMORY — FACTS ABOUT THE USER]")
            cleanMemory.forEach { fact ->
                appendLine("- $fact")
            }
        }
        appendLine()
        append(mcpInstructions.trim())
    }.trim()

    fun redactApiKey(text: String, apiKey: String): String {
        val clean = apiKey.trim()
        if (clean.isEmpty() || text.isEmpty()) return text
        return text.replace(clean, "[REDACTED_KEY]")
    }
}
