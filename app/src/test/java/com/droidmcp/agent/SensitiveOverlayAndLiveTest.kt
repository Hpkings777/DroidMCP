package com.droidmcp.agent

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.data.db.BlockedPackageEntity
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.live.GeminiLiveProtocol
import com.droidmcp.agent.live.GeminiLiveServerEvent
import com.droidmcp.agent.live.GeminiToolResponseItem
import com.droidmcp.agent.mcp.McpPromptCatalog
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.service.SensitiveOverlayGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SensitiveOverlayAndLiveTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun sensitiveOverlayGuardDetectsPrivacyShieldAndSystemSecurityDialogs() = runBlocking {
        val blocked = listOf(
            BlockedPackageEntity(packageName = "com.x8bit.bitwarden", label = "Bitwarden", enabled = true),
            BlockedPackageEntity(packageName = "com.bank.*", label = "Banking Wildcard", enabled = true),
            BlockedPackageEntity(packageName = "com.disabled.vault", label = "Disabled Vault", enabled = false)
        )

        // Privacy Shield exact & wildcard matches
        assertTrue(SensitiveOverlayGuard.isSensitivePackage("com.x8bit.bitwarden", blocked))
        assertTrue(SensitiveOverlayGuard.isSensitivePackage("com.bank.mobile", blocked))
        assertFalse("Disabled blocked entry must not suspend overlays", SensitiveOverlayGuard.isSensitivePackage("com.disabled.vault", blocked))

        // Android system security / biometric / permission dialogs
        assertTrue(SensitiveOverlayGuard.isSensitivePackage("com.google.android.permissioncontroller", blocked))
        assertTrue(SensitiveOverlayGuard.isSensitivePackage("com.android.packageinstaller", blocked))
        assertTrue(SensitiveOverlayGuard.isSensitivePackage("com.android.credentialmanager", blocked))
        assertTrue(SensitiveOverlayGuard.isSensitivePackage("com.android.systemui.biometrics", blocked))

        // Normal everyday apps must NOT suspend overlays
        assertFalse(SensitiveOverlayGuard.isSensitivePackage("com.android.chrome", blocked))
        assertFalse(SensitiveOverlayGuard.isSensitivePackage("com.android.settings", blocked))
        assertFalse(SensitiveOverlayGuard.isSensitivePackage(null, blocked))

        // Reactive StateFlow transitions: normal -> sensitive -> normal
        val fgFlow = MutableStateFlow<String?>("com.android.chrome")
        val blockedFlow = MutableStateFlow(blocked)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val guard = SensitiveOverlayGuard(fgFlow, blockedFlow, scope)
            assertFalse(guard.isSensitiveForeground.value)

            fgFlow.value = "com.x8bit.bitwarden"
            assertTrue(withTimeout(2_000L) { guard.isSensitiveForeground.first { it } })

            fgFlow.value = "com.android.chrome"
            assertFalse(withTimeout(2_000L) { guard.isSensitiveForeground.first { !it } })

            fgFlow.value = "com.google.android.permissioncontroller"
            assertTrue(withTimeout(2_000L) { guard.isSensitiveForeground.first { it } })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sanitizeSchemaStripsUnsupportedKeysAndSanitizesEntireMcpToolCatalog() {
        val dirtySchema = buildJsonObject {
            put("\$schema", "http://json-schema.org/draft-07/schema#")
            put("type", "object")
            put("additionalProperties", false)
            putJsonObject("properties") {
                putJsonObject("query") {
                    put("type", "string")
                    put("description", "Search text")
                    put("default", "")
                    put("minLength", 1)
                }
                putJsonObject("direction") {
                    put("type", "string")
                    put("enum", buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive("up"))
                        add(kotlinx.serialization.json.JsonPrimitive("down"))
                    })
                }
            }
            put("required", buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive("query"))
                add(kotlinx.serialization.json.JsonPrimitive("non_existent_key"))
            })
        }

        val clean = GeminiLiveProtocol.sanitizeSchemaForGemini(dirtySchema)
        assertEquals("OBJECT", clean["type"]?.jsonPrimitive?.content)
        assertFalse(clean.containsKey("additionalProperties"))
        assertFalse(clean.containsKey("\$schema"))

        val props = clean["properties"]!!.jsonObject
        val queryProp = props["query"]!!.jsonObject
        assertEquals("STRING", queryProp["type"]?.jsonPrimitive?.content)
        assertFalse(queryProp.containsKey("default"))
        assertFalse(queryProp.containsKey("minLength"))

        val required = clean["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("query"), required)

        // Verify ALL tools in McpToolCatalog sanitize cleanly with zero unsupported keys
        val policies = McpToolCatalog.allTools.map { spec ->
            ToolPolicyEntity(
                toolName = spec.name,
                category = spec.category.name,
                description = spec.description,
                requiredPermission = spec.requiredPermission,
                enabled = spec.name != "reboot_device_fake",
                requiresHitl = spec.defaultRequiresHitl
            )
        }
        val declarations = GeminiLiveProtocol.buildFunctionDeclarations(McpToolCatalog.allTools, policies)
        assertTrue("Expected non-empty declarations", declarations.size >= 15)

        fun assertNoForbiddenKeys(obj: JsonObject) {
            assertFalse("Found additionalProperties in $obj", obj.containsKey("additionalProperties"))
            assertFalse("Found \$schema in $obj", obj.containsKey("\$schema"))
            assertFalse("Found default in $obj", obj.containsKey("default"))
            obj.values.forEach { el ->
                if (el is JsonObject) assertNoForbiddenKeys(el)
            }
        }
        declarations.forEach { decl ->
            val obj = decl.jsonObject
            assertTrue(obj["name"]?.jsonPrimitive?.content?.isNotBlank() == true)
            (obj["parameters"] as? JsonObject)?.let { params ->
                assertNoForbiddenKeys(params)
                // If parameters is included, properties must be non-empty
                assertTrue(params["properties"]!!.jsonObject.isNotEmpty())
            }
        }

        // Verify disabled tools are excluded from Gemini declarations
        val disabledPolicies = policies.map {
            if (it.toolName == "take_screenshot") it.copy(enabled = false) else it
        }
        val filteredDecls = GeminiLiveProtocol.buildFunctionDeclarations(McpToolCatalog.allTools, disabledPolicies)
        assertFalse(filteredDecls.any { it.jsonObject["name"]?.jsonPrimitive?.content == "take_screenshot" })
    }

    @Test
    fun geminiLiveProtocolEncodesSetupAudioTextToolResponseAndParsesServerEvents() {
        val decls = GeminiLiveProtocol.buildFunctionDeclarations(McpToolCatalog.allTools.take(3), emptyList())
        val setupJson = GeminiLiveProtocol.buildSetupMessage(
            modelId = "gemini-2.5-flash-native-audio-preview-12-2025",
            systemInstruction = GeminiLiveProtocol.buildGeminiSystemInstruction(McpPromptCatalog.SERVER_INSTRUCTIONS),
            functionDeclarations = decls
        )
        val setupRoot = json.parseToJsonElement(setupJson).jsonObject["setup"]!!.jsonObject
        assertEquals(
            "models/gemini-2.5-flash-native-audio-preview-12-2025",
            setupRoot["model"]?.jsonPrimitive?.content
        )
        assertTrue(setupRoot.containsKey("inputAudioTranscription"))
        assertTrue(setupRoot.containsKey("outputAudioTranscription"))
        assertEquals(
            "AUDIO",
            setupRoot["generationConfig"]!!.jsonObject["responseModalities"]!!.jsonArray[0].jsonPrimitive.content
        )

        // Realtime audio chunk & audioStreamEnd
        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6)
        val audioFrame = json.parseToJsonElement(GeminiLiveProtocol.buildRealtimeAudioMessage(pcm)).jsonObject
        val audioObj = audioFrame["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", audioObj["mimeType"]?.jsonPrimitive?.content)
        assertArrayEquals(pcm, Base64.getDecoder().decode(audioObj["data"]!!.jsonPrimitive.content))

        val endFrame = json.parseToJsonElement(GeminiLiveProtocol.buildAudioStreamEndMessage()).jsonObject
        assertEquals(true, endFrame["realtimeInput"]!!.jsonObject["audioStreamEnd"]?.jsonPrimitive?.content?.toBoolean())

        // Silent text turn
        val textFrame = json.parseToJsonElement(GeminiLiveProtocol.buildClientTextMessage("Open Settings")).jsonObject
        assertEquals(true, textFrame["clientContent"]!!.jsonObject["turnComplete"]?.jsonPrimitive?.content?.toBoolean())

        // Tool response frame
        val respFrame = json.parseToJsonElement(
            GeminiLiveProtocol.buildToolResponseMessage(
                listOf(
                    GeminiToolResponseItem(
                        id = "call_99",
                        name = "get_device_info",
                        response = buildJsonObject { put("ok", true); put("battery", 88) }
                    )
                )
            )
        ).jsonObject
        val fnResp = respFrame["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("call_99", fnResp["id"]?.jsonPrimitive?.content)
        assertEquals("get_device_info", fnResp["name"]?.jsonPrimitive?.content)

        // Parse server events: setupComplete, audio, transcriptions, interrupted, toolCall, toolCallCancellation
        assertEquals(
            listOf(GeminiLiveServerEvent.SetupComplete),
            GeminiLiveProtocol.parseServerEvents("""{"setupComplete":{}}""")
        )

        val audioB64 = Base64.getEncoder().encodeToString(byteArrayOf(10, 20, 30, 40))
        val mixedEvents = GeminiLiveProtocol.parseServerEvents(
            """
            {
              "serverContent": {
                "inputTranscription": {"text": "check battery"},
                "outputTranscription": {"text": "Your battery is 88 percent."},
                "modelTurn": {
                  "parts": [
                    {"inlineData": {"mimeType": "audio/pcm;rate=24000", "data": "$audioB64"}}
                  ]
                },
                "turnComplete": true
              }
            }
            """.trimIndent()
        )
        assertTrue(mixedEvents.any { it is GeminiLiveServerEvent.InputTranscript && it.text == "check battery" })
        assertTrue(mixedEvents.any { it is GeminiLiveServerEvent.OutputTranscript && it.text == "Your battery is 88 percent." })
        val chunkEvent = mixedEvents.filterIsInstance<GeminiLiveServerEvent.AudioChunk>().single()
        assertArrayEquals(byteArrayOf(10, 20, 30, 40), chunkEvent.pcm24kBytes)
        assertTrue(mixedEvents.any { it is GeminiLiveServerEvent.TurnComplete })

        val toolEvents = GeminiLiveProtocol.parseServerEvents(
            """{"toolCall":{"functionCalls":[{"id":"fc_1","name":"click_node","args":{"text":"Allow"}}]}}"""
        )
        val tc = toolEvents.filterIsInstance<GeminiLiveServerEvent.ToolCall>().single()
        assertEquals("fc_1", tc.calls.single().id)
        assertEquals("click_node", tc.calls.single().name)
        assertEquals("Allow", tc.calls.single().args["text"]?.jsonPrimitive?.content)

        val cancelEvents = GeminiLiveProtocol.parseServerEvents(
            """{"toolCallCancellation":{"ids":["fc_1"]}}"""
        )
        val cancel = cancelEvents.filterIsInstance<GeminiLiveServerEvent.ToolCallCancellation>().single()
        assertEquals(listOf("fc_1"), cancel.ids)

        val interruptEvents = GeminiLiveProtocol.parseServerEvents(
            """{"serverContent":{"interrupted":true}}"""
        )
        assertTrue(interruptEvents.contains(GeminiLiveServerEvent.Interrupted))
    }

    @Test
    fun parseLiveModelsFiltersBidiGenerateContentAndRanksNewestNativeAudioFirst() {
        val payload = """
            {
              "models": [
                {
                  "name": "models/gemini-1.5-pro",
                  "displayName": "Gemini 1.5 Pro",
                  "supportedGenerationMethods": ["generateContent", "countTokens"]
                },
                {
                  "name": "models/gemini-2.0-flash-live-001",
                  "displayName": "Gemini 2.0 Flash Live",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                },
                {
                  "name": "models/gemini-2.5-flash-native-audio-preview-12-2025",
                  "displayName": "Gemini 2.5 Flash Native Audio",
                  "supportedGenerationMethods": ["bidiGenerateContent", "generateContent"]
                },
                {
                  "name": "models/text-embedding-004",
                  "displayName": "Text Embedding",
                  "supportedGenerationMethods": ["embedContent"]
                }
              ]
            }
        """.trimIndent()

        val models = GeminiLiveProtocol.parseLiveModelsResponse(payload)
        assertEquals(2, models.size)
        assertEquals("gemini-2.5-flash-native-audio-preview-12-2025", models[0].id)
        assertTrue(models[0].isRecommended)
        assertEquals("gemini-2.0-flash-live-001", models[1].id)
        assertFalse(models[1].isRecommended)
    }

    @Test
    fun secureConfigStoreEncryptsAndPersistsGeminiApiKeyAndLiveModel() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureConfigStore(context)
        store.awaitLoadedConfig()

        store.updateGeminiApiKey("AIzaSyTestLiveKey1234567890")
        store.updateGeminiLiveModel("models/gemini-2.5-flash-native-audio-preview-12-2025")
        store.updateGeminiLiveFloatDockEnabled(false)

        val cfg = store.awaitLoadedConfig()
        assertEquals("AIzaSyTestLiveKey1234567890", cfg.geminiApiKey)
        assertEquals("gemini-2.5-flash-native-audio-preview-12-2025", cfg.geminiLiveModel)
        assertFalse(cfg.geminiLiveFloatDockEnabled)

        store.updateGeminiLiveFloatDockEnabled(true)
        assertTrue(store.awaitLoadedConfig().geminiLiveFloatDockEnabled)

        // Verify redaction helper protects keys from ever leaking into error messages
        val redacted = GeminiLiveProtocol.redactApiKey(
            "Handshake failed for ?key=AIzaSyTestLiveKey1234567890",
            cfg.geminiApiKey
        )
        assertFalse(redacted.contains("AIzaSyTestLiveKey1234567890"))
        assertTrue(redacted.contains("[REDACTED_KEY]"))
    }

    @Test
    fun allMcpToolCatalogSchemasPassStrictRecursiveGeminiLiveValidator() {
        val forbiddenKeys = setOf(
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
            "pattern",
            "const",
            "oneOf",
            "anyOf",
            "allOf"
        )

        val declarations = GeminiLiveProtocol.buildFunctionDeclarations(
            allTools = McpToolCatalog.allTools,
            policies = emptyList()
        )
        assertEquals(McpToolCatalog.allTools.size, declarations.size)

        fun validateSchemaNode(path: String, node: JsonObject) {
            forbiddenKeys.forEach { bad ->
                assertFalse("Forbidden key '$bad' found at $path", node.containsKey(bad))
            }
            val nodeType = node["type"]?.jsonPrimitive?.content.orEmpty()
            assertTrue("Schema at $path must have uppercase type, got '$nodeType'", nodeType.isNotEmpty() && nodeType == nodeType.uppercase())

            if (node.containsKey("enum")) {
                assertEquals("enum is only allowed on STRING schemas ($path)", "STRING", nodeType)
            }

            if (nodeType == "ARRAY") {
                val items = node["items"] as? JsonObject
                assertTrue("ARRAY at $path MUST have a non-null items object (prevents WS 1007)", items != null)
                validateSchemaNode("$path.items", items!!)
            }

            if (nodeType == "OBJECT") {
                val props = node["properties"] as? JsonObject
                assertTrue(
                    "OBJECT at $path MUST have non-empty properties (Gemini Live rejects empty OBJECTs)",
                    props != null && props.isNotEmpty()
                )
                props!!.forEach { (propName, propVal) ->
                    assertTrue("Property $path.$propName must be a JsonObject", propVal is JsonObject)
                    validateSchemaNode("$path.properties[$propName]", propVal.jsonObject)
                }
            }
        }

        declarations.forEach { declEl ->
            val decl = declEl.jsonObject
            val toolName = decl["name"]!!.jsonPrimitive.content
            val params = decl["parameters"] as? JsonObject
            if (params != null) {
                validateSchemaNode("$toolName.parameters", params)
            }
        }

        // Explicitly verify batch_actions.steps.items and its converted arguments field
        val batchDecl = declarations.first { it.jsonObject["name"]?.jsonPrimitive?.content == "batch_actions" }.jsonObject
        val stepsSchema = batchDecl["parameters"]!!.jsonObject["properties"]!!.jsonObject["steps"]!!.jsonObject
        assertEquals("ARRAY", stepsSchema["type"]?.jsonPrimitive?.content)
        val stepItems = stepsSchema["items"]!!.jsonObject
        assertEquals("OBJECT", stepItems["type"]?.jsonPrimitive?.content)
        val stepItemProps = stepItems["properties"]!!.jsonObject
        assertEquals("STRING", stepItemProps["tool"]!!.jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("STRING", stepItemProps["arguments"]!!.jsonObject["type"]?.jsonPrimitive?.content)
        assertTrue(
            stepItemProps["arguments"]!!.jsonObject["description"]!!.jsonPrimitive.content
                .contains("JSON object string", ignoreCase = true)
        )

        // Verify fallback synthesis for arbitrary broken ARRAY (missing items) & non-STRING enum
        val brokenSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("bare_list") {
                    put("type", "array")
                }
                putJsonObject("empty_bag") {
                    put("type", "object")
                    put("description", "Arbitrary metadata")
                }
                putJsonObject("int_enum") {
                    put("type", "integer")
                    put("enum", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(1)) })
                }
            }
        }
        val fixed = GeminiLiveProtocol.sanitizeSchemaForGemini(brokenSchema)
        validateSchemaNode("synthetic", fixed)
        val fixedProps = fixed["properties"]!!.jsonObject
        assertEquals("STRING", fixedProps["bare_list"]!!.jsonObject["items"]!!.jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("STRING", fixedProps["empty_bag"]!!.jsonObject["type"]?.jsonPrimitive?.content)
        assertFalse("enum must be stripped from INTEGER", fixedProps["int_enum"]!!.jsonObject.containsKey("enum"))
    }

    @Test
    fun normalizeToolCallArgsParsesStringifiedBatchArgumentsBackIntoJsonObject() {
        val batchSpec = McpToolCatalog.find("batch_actions")!!
        val rawFromGemini = buildJsonObject {
            put("stop_on_error", true)
            put("steps", buildJsonArray {
                add(buildJsonObject {
                    put("tool", "click_node")
                    put("arguments", """{"text":"Search","index":0}""")
                })
            })
        }

        val normalized = GeminiLiveProtocol.normalizeToolCallArgs(rawFromGemini, batchSpec.inputSchema)
        val step0 = normalized["steps"]!!.jsonArray[0].jsonObject
        val parsedArgs = step0["arguments"] as? JsonObject
        assertTrue("Stringified arguments must be parsed back into JsonObject", parsedArgs != null)
        assertEquals("Search", parsedArgs!!["text"]?.jsonPrimitive?.content)
        assertEquals("0", parsedArgs["index"]?.jsonPrimitive?.content)
    }

    @Test
    fun floatingLiveDockVisibilityAndKeyboardFocusFlagsRespectSensitiveGuardAndScreenState() {
        // Active session outside GeminiLiveScreen, overlay granted, non-sensitive app -> SHOW
        assertTrue(
            com.droidmcp.agent.service.GeminiLiveFloatingDockController.shouldShowFloatingDock(
                isLiveSessionActive = true,
                floatDockEnabled = true,
                isInGeminiLiveScreen = false,
                isSensitiveForeground = false,
                canDrawOverlays = true
            )
        )

        // Inside GeminiLiveScreen -> HIDE (no duplicate dock)
        assertFalse(
            com.droidmcp.agent.service.GeminiLiveFloatingDockController.shouldShowFloatingDock(
                isLiveSessionActive = true,
                floatDockEnabled = true,
                isInGeminiLiveScreen = true,
                isSensitiveForeground = false,
                canDrawOverlays = true
            )
        )

        // Password manager / banking app / system permission dialog -> MUST HIDE (zero touch-blocking!)
        assertFalse(
            com.droidmcp.agent.service.GeminiLiveFloatingDockController.shouldShowFloatingDock(
                isLiveSessionActive = true,
                floatDockEnabled = true,
                isInGeminiLiveScreen = false,
                isSensitiveForeground = true,
                canDrawOverlays = true
            )
        )

        // User disabled Float Controls Over Apps -> HIDE
        assertFalse(
            com.droidmcp.agent.service.GeminiLiveFloatingDockController.shouldShowFloatingDock(
                isLiveSessionActive = true,
                floatDockEnabled = false,
                isInGeminiLiveScreen = false,
                isSensitiveForeground = false,
                canDrawOverlays = true
            )
        )

        // Live session ended -> HIDE
        assertFalse(
            com.droidmcp.agent.service.GeminiLiveFloatingDockController.shouldShowFloatingDock(
                isLiveSessionActive = false,
                floatDockEnabled = true,
                isInGeminiLiveScreen = false,
                isSensitiveForeground = false,
                canDrawOverlays = true
            )
        )

        // WindowManager flags: FLAG_NOT_FOCUSABLE set at rest, cleared only while TEXT prompt is expanded
        val restingFlags = com.droidmcp.agent.service.GeminiLiveFloatingDockController.computeFloatingDockFlags(false)
        assertTrue((restingFlags and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((restingFlags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)

        val typingFlags = com.droidmcp.agent.service.GeminiLiveFloatingDockController.computeFloatingDockFlags(true)
        assertEquals(0, typingFlags and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertTrue((typingFlags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)
    }
}
