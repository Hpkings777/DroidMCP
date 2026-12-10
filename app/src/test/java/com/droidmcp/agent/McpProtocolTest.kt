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

    @Test
    fun rateLimiterIgnoresSpoofedXForwardedForAndReturns429() = testApplication {
        val cfg = AgentConfig(
            mcpBearerToken = testToken,
            executionTier = ExecutionTier.FULL_AUTONOMOUS,
            rateLimitRpm = 2
        )
        application {
            configureMcpRoutes(configProvider = { cfg }, rpcHandler = buildHandler(cfg))
        }

        // Rotate spoofed X-Forwarded-For on every request; direct peer must still be rate-limited at 2 rpm
        val statuses = (1..3).map { idx ->
            client.post("/mcp") {
                header(HttpHeaders.Authorization, "Bearer $testToken")
                header("X-Forwarded-For", "203.0.113.$idx")
                contentType(ContentType.Application.Json)
                setBody("""{"jsonrpc":"2.0","id":$idx,"method":"ping"}""")
            }.status
        }
        assertEquals(HttpStatusCode.OK, statuses[0])
        assertEquals(HttpStatusCode.OK, statuses[1])
        assertEquals(HttpStatusCode.TooManyRequests, statuses[2])
    }

    @Test
    fun sseEndpointsEnforceAuthOriginAndRateLimitBeforeStreamUpgrade() = testApplication {
        val cfg = AgentConfig(
            mcpBearerToken = testToken,
            executionTier = ExecutionTier.FULL_AUTONOMOUS,
            rateLimitRpm = 1
        )
        application {
            configureMcpRoutes(configProvider = { cfg }, rpcHandler = buildHandler(cfg))
        }

        // Unauthenticated GET /sse and GET /mcp must return 401 before opening an SSE stream
        assertEquals(HttpStatusCode.Unauthorized, client.get("/sse").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/mcp").status)

        // Evil Origin on GET /sse and GET /mcp must return 403 before opening an SSE stream
        val badOriginSse = client.get("/sse") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header(HttpHeaders.Origin, "https://evil.attacker.invalid")
        }
        assertEquals(HttpStatusCode.Forbidden, badOriginSse.status)

        val badOriginMcp = client.get("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header(HttpHeaders.Origin, "https://evil.attacker.invalid")
        }
        assertEquals(HttpStatusCode.Forbidden, badOriginMcp.status)

        // Exhaust the 1 rpm budget with a POST /mcp, then GET /sse must return 429 before upgrading
        val postResp = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.OK, postResp.status)

        val rateLimitedSse = client.get("/sse") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
        }
        assertEquals(HttpStatusCode.TooManyRequests, rateLimitedSse.status)
    }

    @Test
    fun sshTunnelOriginsAreAcceptedByDnsRebindingProtection() {
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://abc123.lhr.life"))
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://node.localhost.run"))
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://agent.serveo.net"))
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://agent.serveousercontent.com"))
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://rnxyz.a.free.pinggy.link"))
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://node.a.pinggy.io"))
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://gentle-river.trycloudflare.com"))
        assertTrue(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://pixel9.tailnet-abc.ts.net"))
        assertTrue(
            com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin(
                originHeader = "https://mcp.mycustom.dev",
                extraAllowedDomains = listOf("mcp.mycustom.dev")
            )
        )
        assertFalse(com.droidmcp.agent.mcp.McpSecurityValidator.isAllowedOrigin("https://evil.example.com"))
    }

    @Test
    fun publicTunnelAuthGuardrailAndFailedAuthBruteForceLimiterProtectEndpoints() = testApplication {
        assertNotNull(com.droidmcp.agent.mcp.McpSecurityValidator.validatePublicTunnelAuth(""))
        assertNotNull(com.droidmcp.agent.mcp.McpSecurityValidator.validatePublicTunnelAuth("short_token"))
        assertEquals(null, com.droidmcp.agent.mcp.McpSecurityValidator.validatePublicTunnelAuth(testToken))

        val cfg = AgentConfig(
            mcpBearerToken = testToken,
            executionTier = ExecutionTier.FULL_AUTONOMOUS,
            rateLimitRpm = 10
        )
        application {
            configureMcpRoutes(
                configProvider = { cfg },
                rpcHandler = buildHandler(cfg),
                authFailureLimiter = com.droidmcp.agent.mcp.SlidingWindowRateLimiter(maxRequestsPerMinute = 2)
            )
        }

        // First two bad tokens -> 401; third -> 429 brute-force throttle
        val bad1 = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer wrong_1")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
        }
        val bad2 = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer wrong_2")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")
        }
        val bad3 = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer wrong_3")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":3,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, bad1.status)
        assertEquals(HttpStatusCode.Unauthorized, bad2.status)
        assertEquals(HttpStatusCode.TooManyRequests, bad3.status)

        // Legitimate Bearer token owner is NOT starved by failed-auth brute-force attempts
        val good = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":4,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.OK, good.status)
    }

    @Test
    fun reverseTunnelLoopbackIsolatesAuthenticatedSessionsWhileRejectingSpoofedSessionIds() = testApplication {
        val cfg = AgentConfig(
            mcpBearerToken = testToken,
            tunnelProvider = com.droidmcp.agent.domain.TunnelProviderType.SSH_PINGGY,
            executionTier = ExecutionTier.FULL_AUTONOMOUS,
            rateLimitRpm = 2
        )
        application {
            configureMcpRoutes(configProvider = { cfg }, rpcHandler = buildHandler(cfg))
        }

        // Create two legitimate server-issued sessions (each consumes 1 peer init call)
        val initA = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"A","version":"1"}}}""")
        }
        val initB = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":2,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"B","version":"1"}}}""")
        }
        assertEquals(HttpStatusCode.OK, initA.status)
        assertEquals(HttpStatusCode.OK, initB.status)
        val sessionA = requireNotNull(initA.headers["Mcp-Session-Id"])
        val sessionB = requireNotNull(initB.headers["Mcp-Session-Id"])

        // Spoofed unknown session IDs must fall back to the exhausted shared peer bucket -> 429
        val spoofed = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", "spoofed-unregistered-session")
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":3,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.TooManyRequests, spoofed.status)

        // Authenticated Session A gets its own tunnel-session bucket (2 rpm) and hits 429 on 3rd call
        val a1 = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", sessionA)
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":4,"method":"ping"}""")
        }
        val a2 = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", sessionA)
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":5,"method":"ping"}""")
        }
        val a3 = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", sessionA)
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":6,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.OK, a1.status)
        assertEquals("tunnel-session", a1.headers["X-DroidMCP-RateLimit-Scope"])
        assertEquals(HttpStatusCode.OK, a2.status)
        assertEquals(HttpStatusCode.TooManyRequests, a3.status)

        // Meanwhile, authenticated Session B behind the same 127.0.0.1 tunnel is NOT starved by Session A
        val b1 = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $testToken")
            header("Mcp-Session-Id", sessionB)
            contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":7,"method":"ping"}""")
        }
        assertEquals(HttpStatusCode.OK, b1.status)
        assertEquals("tunnel-session", b1.headers["X-DroidMCP-RateLimit-Scope"])
    }
}

