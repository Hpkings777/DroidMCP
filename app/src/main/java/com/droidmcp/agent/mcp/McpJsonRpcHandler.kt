package com.droidmcp.agent.mcp

import com.droidmcp.agent.accessibility.McpContentItem
import com.droidmcp.agent.domain.TokenScope
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.JsonRpcErrorException
import com.droidmcp.agent.security.PolicyProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class McpJsonRpcHandler(
    private val accessControlEngine: AccessControlEngine,
    private val policyProvider: PolicyProvider
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun handleMessage(
        rawBody: String,
        clientIp: String = "127.0.0.1",
        tokenScope: TokenScope = TokenScope.FULL_CONTROL,
        onToolEvent: (String) -> Unit = {}
    ): JsonObject? {
        val parsed = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull()
            ?: return errorResponse(JsonNull, -32700, "Parse error: invalid JSON payload")

        val id = parsed["id"]
        val method = parsed["method"]?.jsonPrimitive?.content
            ?: return errorResponse(id ?: JsonNull, -32600, "Invalid Request: missing 'method'")
        val params = parsed["params"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: buildJsonObject {}

        // Notifications (no 'id' field) do not return a JSON-RPC response body
        if (id == null || method.startsWith("notifications/")) {
            return null
        }

        return when (method) {
            "initialize" -> handleInitialize(id, params)
            "ping" -> successResponse(id, buildJsonObject {})
            "tools/list" -> handleToolsList(id)
            "tools/call" -> handleToolsCall(id, params, clientIp, tokenScope, onToolEvent)
            "resources/list" -> successResponse(id, buildJsonObject {
                put("resources", McpPromptCatalog.listResourcesJson())
            })
            "resources/read" -> handleResourceRead(id, params)
            "prompts/list" -> successResponse(id, buildJsonObject {
                put("prompts", McpPromptCatalog.listPromptsJson())
            })
            "prompts/get" -> handlePromptGet(id, params)
            else -> errorResponse(id, -32601, "Method not found: $method")
        }
    }

    private fun handleInitialize(id: JsonElement, params: JsonObject): JsonObject {
        val requestedVersion = params["protocolVersion"]?.jsonPrimitive?.content
        val negotiatedVersion = when (requestedVersion) {
            "2026-07-28", "2025-03-26", "2024-11-05" -> requestedVersion
            else -> DEFAULT_PROTOCOL_VERSION
        }
        val result = buildJsonObject {
            put("protocolVersion", negotiatedVersion)
            putJsonObject("capabilities") {
                putJsonObject("tools") {
                    put("listChanged", true)
                }
                putJsonObject("prompts") {
                    put("listChanged", false)
                }
                putJsonObject("resources") {
                    put("subscribe", false)
                    put("listChanged", false)
                }
            }
            putJsonObject("serverInfo") {
                put("name", "DroidMCP")
                put("version", "1.1.0")
            }
            put("instructions", McpPromptCatalog.SERVER_INSTRUCTIONS)
        }
        return successResponse(id, result)
    }

    private fun handlePromptGet(id: JsonElement, params: JsonObject): JsonObject {
        val name = params["name"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (name.isBlank()) {
            return errorResponse(id, -32602, "Invalid params: missing prompt 'name'")
        }
        val arguments = params["arguments"]?.let { runCatching { it.jsonObject }.getOrNull() }
        val payload = McpPromptCatalog.getPromptJson(name, arguments)
            ?: return errorResponse(id, -32602, "Unknown MCP prompt: $name")
        return successResponse(id, payload)
    }

    private fun handleResourceRead(id: JsonElement, params: JsonObject): JsonObject {
        val uri = params["uri"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (uri.isBlank()) {
            return errorResponse(id, -32602, "Invalid params: missing resource 'uri'")
        }
        val payload = McpPromptCatalog.readResourceJson(uri)
            ?: return errorResponse(id, -32602, "Unknown MCP resource: $uri")
        return successResponse(id, payload)
    }

    private suspend fun handleToolsList(id: JsonElement): JsonObject {
        val toolsArray = buildJsonArray {
            for (spec in McpToolCatalog.allTools) {
                val policy = policyProvider.getToolPolicy(spec.name)
                val enabled = policy?.enabled ?: spec.defaultEnabled
                if (!enabled) continue
                add(buildJsonObject {
                    put("name", spec.name)
                    put("description", spec.description)
                    put("inputSchema", spec.inputSchema)
                })
            }
        }
        return successResponse(id, buildJsonObject { put("tools", toolsArray) })
    }

    private suspend fun handleToolsCall(
        id: JsonElement,
        params: JsonObject,
        clientIp: String,
        tokenScope: TokenScope,
        onToolEvent: (String) -> Unit
    ): JsonObject {
        val toolName = params["name"]?.jsonPrimitive?.content
            ?: return errorResponse(id, -32602, "Invalid params: missing tool 'name'")
        val arguments = params["arguments"]?.let { runCatching { it.jsonObject }.getOrNull() }
            ?: buildJsonObject {}

        onToolEvent(toolName)
        val outcome = accessControlEngine.evaluateAndExecute(
            toolName = toolName,
            args = arguments,
            clientIp = clientIp,
            method = "tools/call",
            tokenScope = tokenScope
        )

        return outcome.fold(
            onSuccess = { exec ->
                val result = buildJsonObject {
                    put("isError", exec.isError)
                    put("content", buildJsonArray {
                        exec.content.forEach { item: McpContentItem ->
                            add(buildJsonObject {
                                put("type", item.type)
                                item.text?.let { put("text", it) }
                                item.data?.let { put("data", it) }
                                item.mimeType?.let { put("mimeType", it) }
                            })
                        }
                    })
                }
                successResponse(id, result)
            },
            onFailure = { throwable ->
                val rpc = throwable as? JsonRpcErrorException
                errorResponse(
                    id = id,
                    code = rpc?.code ?: AccessControlEngine.ERR_INTERNAL,
                    message = rpc?.message ?: (throwable.message ?: "Internal server error")
                )
            }
        )
    }

    companion object {
        const val DEFAULT_PROTOCOL_VERSION = "2025-03-26"

        fun successResponse(id: JsonElement, result: JsonObject): JsonObject = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }

        fun errorResponse(id: JsonElement, code: Int, message: String): JsonObject = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }
    }
}
