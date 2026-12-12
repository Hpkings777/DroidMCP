package com.droidmcp.agent.live

import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.McpToolSpec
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
     * Recursively sanitizes an MCP JSON Schema into Gemini's supported OpenAPI Schema subset.
     * - Strips unsupported keys (`additionalProperties`, `$schema`, `default`, etc.)
     * - Uppercases `type` (`"object"` -> `"OBJECT"`, `"string"` -> `"STRING"`, etc.)
     * - Omits empty `properties: {}` on object schemas (which Gemini Live rejects)
     * - Filters `required` to keys actually present in `properties`
     */
    fun sanitizeSchemaForGemini(schema: JsonObject): JsonObject {
        val rawType = schema["type"]?.jsonPrimitive?.content?.trim().orEmpty()
        val geminiType = mapGeminiSchemaType(rawType)
        val rawProps = (schema["properties"] as? JsonObject)

        return buildJsonObject {
            if (geminiType.isNotEmpty()) {
                put("type", geminiType)
            }
            schema["description"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let {
                put("description", it)
            }
            (schema["enum"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { enumArr ->
                put("enum", buildJsonArray {
                    enumArr.forEach { el ->
                        val str = runCatching { el.jsonPrimitive.content }.getOrNull()
                        if (str != null) add(JsonPrimitive(str))
                    }
                })
            }

            if (rawProps != null && rawProps.isNotEmpty()) {
                val sanitizedProps = buildJsonObject {
                    rawProps.forEach { (key, value) ->
                        if (value is JsonObject) {
                            put(key, sanitizeSchemaForGemini(value))
                        }
                    }
                }
                if (sanitizedProps.isNotEmpty()) {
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
            }

            (schema["items"] as? JsonObject)?.let { itemSchema ->
                put("items", sanitizeSchemaForGemini(itemSchema))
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
                        val sanitizedParams = sanitizeSchemaForGemini(spec.inputSchema)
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
        voiceName: String = DEFAULT_VOICE_NAME
    ): String {
        val cleanModel = modelId.trim().removePrefix("models/")
        val fullModel = "models/$cleanModel"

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
     * Sends a silent text turn (`clientContent` with `turnComplete = true`) for text-only testing.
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

    private fun modelPriorityScore(id: String): Int {
        val lower = id.lowercase()
        var score = 0
        if (lower.contains("2.5")) score += 400
        else if (lower.contains("2.0")) score += 200
        if (lower.contains("native-audio")) score += 120
        if (lower.contains("flash")) score += 80
        if (lower.contains("live")) score += 50
        if (lower.contains("latest")) score += 30
        if (lower.contains("preview") || lower.contains("exp")) score += 10
        if (lower.contains("thinking")) score -= 25
        return score
    }

    fun buildGeminiSystemInstruction(mcpInstructions: String): String = """
You are DroidMCP Live, an on-device voice & action assistant controlling this Android phone directly.
Speak concisely, naturally, and confirm completed actions in 1–2 short spoken sentences.
When the user asks you to perform any action or check anything on the phone, immediately invoke the appropriate Android tool(s) rather than guessing.
Never read raw JSON, node IDs, or package names aloud unless the user explicitly asks.

$mcpInstructions
""".trim()

    fun redactApiKey(text: String, apiKey: String): String {
        val clean = apiKey.trim()
        if (clean.isEmpty() || text.isEmpty()) return text
        return text.replace(clean, "[REDACTED_KEY]")
    }
}
