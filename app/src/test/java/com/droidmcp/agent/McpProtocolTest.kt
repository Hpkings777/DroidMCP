package com.droidmcp.agent

import com.droidmcp.agent.accessibility.DeviceToolExecutor
import com.droidmcp.agent.accessibility.McpContentItem
import com.droidmcp.agent.accessibility.ToolExecutionResult
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.mcp.McpJsonRpcHandler
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.mcp.configureMcpRoutes
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.AuditSink
import com.droidmcp.agent.security.HitlPrompter
import com.droidmcp.agent.security.PolicyProvider
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val testToken = "test_super_secret_bearer_token_32bytes_ok"

    private fun buildHandler(
        config: AgentConfig = AgentConfig(
            mcpBearerToken = testToken,
            executionTier = ExecutionTier.FULL_AUTONOMOUS
        )
    ): McpJsonRpcHandler {
        val fakeExecutor = object : DeviceToolExecutor {
            override fun getForegroundPackage(): String = "com.example.demo"
            override suspend fun executeTool(toolName: String, args: JsonObject): ToolExecutionResult {
                return ToolExecutionResult(
                    isError = false,
                    content = listOf(McpContentItem(type = "text", text = """{"tool":"$toolName","ok":true}""")),
                    summary = "Executed $toolName"
                )
            }
        }
        val fakePolicy = object : PolicyProvider {
            override suspend fun getToolPolicy(toolName: String): ToolPolicyEntity? = null
            override suspend fun isPackageBlocked(packageName: String?): Boolean = false
        }
        val fakeAudit = object : AuditSink {
            override suspend fun record(
                toolName: String,
                method: String,
                sanitizedArgs: String,
                responsePreview: String,
                status: String,
                durationMs: Long,
                clientIp: String
            ) = Unit
        }
        val fakeHitl = object : HitlPrompter {
            override suspend fun requestApproval(request: HitlRequest): HitlDecision = HitlDecision.ALLOW_ONCE
        }
        val acl = AccessControlEngine(
            configProvider = { config },
            policyProvider = fakePolicy,
            auditSink = fakeAudit,
            hitlPrompter = fakeHitl,
            toolExecutor = fakeExecutor
        )
        return McpJsonRpcHandler(acl, fakePolicy)
    }

    @Test
    fun healthEndpointIsUnauthenticatedAndReturnsOk() = testApplication {
        val cfg = AgentConfig(mcpBearerToken = testToken)
        application {
            configureMcpRoutes(configProvider = { cfg }, rpcHandler = buildHandler(cfg))
        }
        val resp = client.get("/health")
        assertEquals(HttpStatusCode.OK, resp.status)
        val body = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        assertEquals("ok", body["status"]?.jsonPrimitive?.content)
        assertNotNull(body["uptime_sec"])
    }

    @Test
    fun bearerTokenAuthRejectsMissingAndMismatchedTokensWith401() = testApplication {
        val cfg = AgentConfig(mcpBearerToken = testToken)
        application {
            configureMcpRoutes(configProvider = { cfg }, rpcHandler = buildHandler(cfg))
        }

        val noAuth = client.post("/mcp") {
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, noAuth.status)

        val wrongAuth = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer wrong_token_value")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, wrongAuth.status)

        val evilOrigin = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header(HttpHeaders.Origin, "https://attacker.example.com")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, evilOrigin.status)
    }

    @Test
    fun streamableHttpInitializeToolsListAndToolsCallSucceed() = testApplication {
        val cfg = AgentConfig(
            mcpBearerToken = testToken,
            executionTier = ExecutionTier.FULL_AUTONOMOUS
        )
        application {
            configureMcpRoutes(configProvider = { cfg }, rpcHandler = buildHandler(cfg))
        }

        // 1. initialize
        val initResp = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header(HttpHeaders.Origin, "https://my-agent.ngrok-free.app")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}""")
        }
        assertEquals(HttpStatusCode.OK, initResp.status)
        val sessionId = requireNotNull(initResp.headers["Mcp-Session-Id"])
        assertFalse(sessionId.isBlank())
        val initJson = json.parseToJsonElement(initResp.bodyAsText()).jsonObject
        val result = initJson["result"]!!.jsonObject
        assertEquals("2025-03-26", result["protocolVersion"]?.jsonPrimitive?.content)
        assertEquals("DroidMCP", result["serverInfo"]?.jsonObject?.get("name")?.jsonPrimitive?.content)

        // 2. notifications/initialized -> 202 Accepted
        val notifResp = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", sessionId)
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        }
        assertEquals(HttpStatusCode.Accepted, notifResp.status)

        // 3. tools/list schema validity
        val listResp = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", sessionId)
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        }
        assertEquals(HttpStatusCode.OK, listResp.status)
        val tools = json.parseToJsonElement(listResp.bodyAsText())
            .jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(McpToolCatalog.allTools.size, tools.size)
        for (toolElem in tools) {
            val toolObj = toolElem.jsonObject
            assertNotNull(toolObj["name"]?.jsonPrimitive?.content)
            assertNotNull(toolObj["description"]?.jsonPrimitive?.content)
            val schema = toolObj["inputSchema"]!!.jsonObject
            assertEquals("object", schema["type"]?.jsonPrimitive?.content)
            assertNotNull(schema["properties"]?.jsonObject)
        }

        // 4. tools/call routing
        val callResp = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", sessionId)
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_device_state","arguments":{}}}""")
        }
        assertEquals(HttpStatusCode.OK, callResp.status)
        val callJson = json.parseToJsonElement(callResp.bodyAsText()).jsonObject["result"]!!.jsonObject
        assertFalse(callJson["isError"]!!.jsonPrimitive.boolean)
        val textContent = callJson["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(textContent.contains("get_device_state"))
    }

    @Test
    fun legacySseEndpointAdvertisesMessagesUrlAndRoutesJsonRpc() {
        val cfg = AgentConfig(
            mcpBearerToken = testToken,
            executionTier = ExecutionTier.FULL_AUTONOMOUS
        )
        val freePort = java.net.ServerSocket(0).use { it.localPort }
        val server = com.droidmcp.agent.mcp.McpHttpServer(
            configProvider = { cfg },
            rpcHandler = buildHandler(cfg)
        )
        assertTrue(server.start(port = freePort, bindAllInterfaces = false).isSuccess)

        val httpClient = okhttp3.OkHttpClient.Builder()
            .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        try {
            val sseReq = okhttp3.Request.Builder()
                .url("http://127.0.0.1:$freePort/sse")
                .header("Authorization", "Bearer $testToken")
                .header("Accept", "text/event-stream")
                .build()

            httpClient.newCall(sseReq).execute().use { sseResp ->
                assertEquals(200, sseResp.code)
                val source = requireNotNull(sseResp.body).source()

                var endpointPath: String? = null
                while (endpointPath == null) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        endpointPath = line.removePrefix("data:").trim()
                    }
                }
                val resolvedEndpoint = requireNotNull(endpointPath)
                assertTrue(resolvedEndpoint.startsWith("/messages?sessionId="))

                // Send JSON-RPC ping to /messages while SSE stream is open
                val mediaType = "application/json; charset=utf-8".toMediaType()
                val msgReq = okhttp3.Request.Builder()
                    .url("http://127.0.0.1:$freePort$resolvedEndpoint")
                    .header("Authorization", "Bearer $testToken")
                    .post("""{"jsonrpc":"2.0","id":99,"method":"ping"}""".toRequestBody(mediaType))
                    .build()
                httpClient.newCall(msgReq).execute().use { postResp ->
                    assertEquals(202, postResp.code)
                }

                // Read streamed JSON-RPC response frame over SSE
                var streamedJson: String? = null
                while (streamedJson == null) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        val candidate = line.removePrefix("data:").trim()
                        if (candidate.startsWith("{")) {
                            streamedJson = candidate
                        }
                    }
                }
                val rpcBody = json.parseToJsonElement(requireNotNull(streamedJson)).jsonObject
                assertEquals("2.0", rpcBody["jsonrpc"]?.jsonPrimitive?.content)
                assertNotNull(rpcBody["result"])
            }
        } finally {
            server.stop()
            httpClient.dispatcher.executorService.shutdown()
        }
    }
}
