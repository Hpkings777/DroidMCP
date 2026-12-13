package com.droidmcp.agent.mcp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.util.Log
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.ScopedBearerToken
import com.droidmcp.agent.domain.ServerMetrics
import com.droidmcp.agent.domain.TokenScope
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import io.ktor.util.AttributeKey
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Per-peer sliding window rate limiter.
 *
 * - Set [maxRequestsPerMinute] <= 0 for unlimited mode (requests are still counted for RPM metrics).
 * - Always keyed on the direct TCP peer address (never trusting spoofable `X-Forwarded-For` headers).
 */
class SlidingWindowRateLimiter(
    maxRequestsPerMinute: Int = 120,
    private val windowMs: Long = 60_000L,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private val limit = AtomicInteger(maxRequestsPerMinute)
    private val buckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

    fun currentLimit(): Int = limit.get()

    fun updateLimit(maxRequestsPerMinute: Int) {
        limit.set(maxRequestsPerMinute)
    }

    fun allow(clientKey: String): Boolean {
        val now = nowMs()
        val currentMax = limit.get()
        val queue = buckets.computeIfAbsent(clientKey) { ArrayDeque() }
        synchronized(queue) {
            while (true) {
                val oldest = queue.peekFirst() ?: break
                if (now - oldest > windowMs) queue.pollFirst() else break
            }
            if (currentMax > 0 && queue.size >= currentMax) {
                return false
            }
            queue.addLast(now)
            return true
        }
    }

    fun currentGlobalRpm(): Int {
        val now = nowMs()
        var total = 0
        for (queue in buckets.values) {
            synchronized(queue) {
                while (true) {
                    val oldest = queue.peekFirst() ?: break
                    if (now - oldest > windowMs) queue.pollFirst() else break
                }
                total += queue.size
            }
        }
        return total
    }
}

class McpSessionRegistry {
    private val sseChannels = ConcurrentHashMap<String, Channel<ServerSentEvent>>()
    private val streamableSessions = ConcurrentHashMap<String, Long>()

    fun registerSseSession(): Pair<String, Channel<ServerSentEvent>> {
        val id = UUID.randomUUID().toString()
        val channel = Channel<ServerSentEvent>(capacity = 64)
        sseChannels[id] = channel
        return id to channel
    }

    fun removeSseSession(sessionId: String) {
        sseChannels.remove(sessionId)?.close()
    }

    fun getSseChannel(sessionId: String): Channel<ServerSentEvent>? = sseChannels[sessionId]

    fun touchStreamableSession(existingId: String?): String {
        val id = existingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        streamableSessions[id] = System.currentTimeMillis()
        return id
    }

    fun removeStreamableSession(sessionId: String) {
        streamableSessions.remove(sessionId)
    }

    fun hasActiveStreamableSession(sessionId: String?): Boolean {
        if (sessionId.isNullOrBlank()) return false
        val touchedAt = streamableSessions[sessionId] ?: return false
        val cutoff = System.currentTimeMillis() - 15 * 60 * 1_000L
        return touchedAt >= cutoff
    }

    fun activeSessionCount(): Int {
        val cutoff = System.currentTimeMillis() - 15 * 60 * 1_000L
        streamableSessions.entries.removeIf { it.value < cutoff }
        return sseChannels.size + streamableSessions.size
    }

    fun closeAll() {
        sseChannels.values.forEach { it.close() }
        sseChannels.clear()
        streamableSessions.clear()
    }
}

object McpSecurityValidator {
    const val MIN_PUBLIC_TUNNEL_TOKEN_LENGTH = 16
    const val DEFAULT_AUTH_FAILURE_LIMIT_RPM = 20

    fun verifyBearerToken(authHeader: String?, expectedToken: String): Boolean {
        return resolveBearerTokenScope(authHeader, expectedToken, emptyList()) != null
    }

    /**
     * Constant-time verification against the primary full-control Bearer token and all
     * active scoped Bearer tokens (`READ_ONLY` or `FULL_CONTROL`).
     */
    fun resolveBearerTokenScope(
        authHeader: String?,
        primaryToken: String,
        scopedTokens: List<ScopedBearerToken> = emptyList()
    ): TokenScope? {
        if (authHeader.isNullOrBlank()) return null
        if (!authHeader.startsWith("Bearer ", ignoreCase = false)) return null
        val provided = authHeader.removePrefix("Bearer ").trim()
        return resolveTokenStringScope(provided, primaryToken, scopedTokens)
    }

    fun resolveTokenStringScope(
        providedToken: String?,
        primaryToken: String,
        scopedTokens: List<ScopedBearerToken> = emptyList()
    ): TokenScope? {
        val cleanProvided = providedToken?.trim().orEmpty()
        if (cleanProvided.isBlank()) return null
        val providedBytes = cleanProvided.toByteArray(Charsets.UTF_8)

        if (primaryToken.isNotBlank()) {
            val expectedBytes = primaryToken.toByteArray(Charsets.UTF_8)
            if (MessageDigest.isEqual(expectedBytes, providedBytes)) {
                return TokenScope.FULL_CONTROL
            }
        }
        for (scoped in scopedTokens) {
            if (scoped.token.isBlank()) continue
            val scopedBytes = scoped.token.toByteArray(Charsets.UTF_8)
            if (MessageDigest.isEqual(scopedBytes, providedBytes)) {
                return scoped.scope
            }
        }
        return null
    }

    /**
     * Public tunnel guardrail: blocks exposing MCP over any public internet tunnel unless a
     * non-blank, high-entropy Bearer token is configured. Returns `null` when valid, or an
     * actionable error message explaining why launch was blocked.
     */
    fun validatePublicTunnelAuth(bearerToken: String?): String? {
        val clean = bearerToken?.trim().orEmpty()
        return when {
            clean.isBlank() ->
                "Security guardrail: MCP Bearer token is missing. Generate or rotate a Bearer token before starting a public tunnel."
            clean.length < MIN_PUBLIC_TUNNEL_TOKEN_LENGTH ->
                "Security guardrail: MCP Bearer token must be at least $MIN_PUBLIC_TUNNEL_TOKEN_LENGTH characters before starting a public tunnel."
            else -> null
        }
    }

    /**
     * Resolves the spoof-proof rate-limit & audit client key directly from the TCP peer address.
     * Untrusted client headers such as `X-Forwarded-For` are intentionally ignored so callers
     * cannot rotate spoofed headers to evade per-minute rate limits.
     */
    fun resolvePeerAddress(remoteAddress: String?): String {
        val normalized = remoteAddress?.trim().orEmpty()
        return normalized.ifBlank { "unknown" }
    }

    fun isLoopbackAddress(remoteAddress: String?): Boolean {
        val normalized = remoteAddress?.trim()?.lowercase().orEmpty()
        return normalized == "127.0.0.1" ||
            normalized == "::1" ||
            normalized == "[::1]" ||
            normalized == "0:0:0:0:0:0:0:1" ||
            normalized == "localhost"
    }

    /**
     * Formats an audit-display client IP. For loopback reverse-tunnel traffic (`127.0.0.1`),
     * appends a sanitized, non-authoritative forwarded hint (`CF-Connecting-IP` / `X-Forwarded-For`)
     * for operator visibility while keeping the real TCP peer address intact.
     */
    fun formatAuditClientIp(remoteAddress: String?, forwardedHeader: String?): String {
        val peer = resolvePeerAddress(remoteAddress)
        if (!isLoopbackAddress(peer) || forwardedHeader.isNullOrBlank()) return peer
        val firstHop = forwardedHeader.substringBefore(',').trim()
            .filter { it.isLetterOrDigit() || it == '.' || it == ':' }
            .take(45)
        return if (firstHop.isNotBlank()) "$peer [via $firstHop]" else peer
    }

    fun isAllowedOrigin(
        originHeader: String?,
        customDomain: String = "",
        extraAllowedDomains: Collection<String> = emptyList()
    ): Boolean {
        if (originHeader.isNullOrBlank()) return true
        val uri = runCatching { URI(originHeader) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]") {
            return true
        }
        if (host.endsWith(".ngrok-free.app") ||
            host.endsWith(".ngrok.app") ||
            host.endsWith(".ngrok.io") ||
            host.endsWith(".ngrok-free.dev") ||
            host.endsWith(".lhr.life") ||
            host.endsWith(".localhost.run") ||
            host.endsWith(".serveo.net") ||
            host.endsWith(".serveousercontent.com") ||
            host.endsWith(".pinggy.link") ||
            host.endsWith(".a.pinggy.io") ||
            host.endsWith(".pinggy.io") ||
            host.endsWith(".pinggy.online") ||
            host.endsWith(".trycloudflare.com") ||
            host.endsWith(".ts.net")
        ) {
            return true
        }
        val cleanCustom = customDomain.trim().lowercase()
        if (cleanCustom.isNotBlank() && host == cleanCustom) {
            return true
        }
        if (extraAllowedDomains.any { domain ->
                val clean = domain.trim().lowercase()
                clean.isNotBlank() && host == clean
            }
        ) {
            return true
        }
        return false
    }
}

sealed interface MirrorFrameResult {
    data class Frame(val jpegBytes: ByteArray) : MirrorFrameResult
    data object PrivacyBlocked : MirrorFrameResult
    data object Unavailable : MirrorFrameResult
}

private val ATTR_TOKEN_SCOPE = AttributeKey<TokenScope>("DroidMcpTokenScope")

internal fun buildPrivacyBlankJpegBytes(): ByteArray {
    return runCatching {
        val bmp = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            canvas.drawColor(AndroidColor.rgb(12, 16, 24))
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AndroidColor.rgb(226, 232, 240)
                textSize = 22f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AndroidColor.rgb(148, 163, 184)
                textSize = 14f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("PRIVACY SHIELD ACTIVE", 240f, 126f, titlePaint)
            canvas.drawText("Mirroring paused while protected app is visible", 240f, 154f, subPaint)
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 78, baos)
            baos.toByteArray()
        } finally {
            bmp.recycle()
        }
    }.getOrElse {
        // Minimal valid 1x1 dark JPEG fallback for headless JVM unit tests
        byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46,
            0x49, 0x46, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0xFF.toByte(), 0xD9.toByte()
        )
    }
}

private fun buildMirrorViewerHtml(initialToken: String?): String {
    val safeToken = initialToken.orEmpty().replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "")
    return """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8"/>
          <meta name="viewport" content="width=device-width,initial-scale=1"/>
          <title>DroidMCP Live Mirror</title>
          <style>
            :root { color-scheme: dark; }
            body { margin:0; background:#090d14; color:#e2e8f0; font-family:ui-monospace,SFMono-Regular,Menlo,monospace; display:flex; flex-direction:column; align-items:center; min-height:100vh; padding:16px; box-sizing:border-box; }
            .bar { width:100%; max-width:460px; display:flex; justify-content:space-between; align-items:center; padding:10px 14px; border-radius:14px; background:rgba(20,27,40,0.88); border:1px solid rgba(148,163,184,0.22); margin-bottom:12px; font-size:12px; }
            .dot { width:8px; height:8px; border-radius:999px; background:#34d399; display:inline-block; margin-right:8px; }
            .stage { max-width:460px; width:100%; border-radius:20px; overflow:hidden; border:1px solid rgba(148,163,184,0.25); background:#0c1018; box-shadow:0 20px 60px rgba(0,0,0,0.55); }
            img { width:100%; height:auto; display:block; }
          </style>
        </head>
        <body>
          <div class="bar">
            <div><span class="dot" id="dot"></span>DroidMCP Live Mirror</div>
            <div id="status">Connecting...</div>
          </div>
          <div class="stage"><img id="frame" alt="Live Android Mirror"/></div>
          <script>
            const token = "$safeToken" || new URLSearchParams(location.search).get("token") || "";
            const img = document.getElementById("frame");
            const status = document.getElementById("status");
            const dot = document.getElementById("dot");
            async function poll() {
              try {
                const res = await fetch("/mirror/frame?t=" + Date.now(), {
                  headers: token ? { "Authorization": "Bearer " + token } : {}
                });
                if (!res.ok) {
                  dot.style.background = "#f87171";
                  status.textContent = "HTTP " + res.status;
                } else {
                  const shielded = res.headers.get("X-DroidMCP-Privacy-Shield") === "active";
                  const blob = await res.blob();
                  const url = URL.createObjectURL(blob);
                  if (img.dataset.prev) URL.revokeObjectURL(img.dataset.prev);
                  img.src = url;
                  img.dataset.prev = url;
                  dot.style.background = shielded ? "#fbbf24" : "#34d399";
                  status.textContent = shielded ? "Privacy Shield Active" : ("Live • " + new Date().toLocaleTimeString());
                }
              } catch (e) {
                dot.style.background = "#f87171";
                status.textContent = "Disconnected";
              }
              setTimeout(poll, 1400);
            }
            poll();
          </script>
        </body>
        </html>
    """.trimIndent()
}

fun Application.configureMcpRoutes(
    configProvider: () -> AgentConfig,
    rpcHandler: McpJsonRpcHandler,
    rateLimiter: SlidingWindowRateLimiter = SlidingWindowRateLimiter(configProvider().rateLimitRpm),
    sessionRegistry: McpSessionRegistry = McpSessionRegistry(),
    startedAtMs: Long = System.currentTimeMillis(),
    onRequestMetric: (rpm: Int, activeSessions: Int, toolName: String?) -> Unit = { _, _, _ -> },
    onActiveCallChanged: (Boolean) -> Unit = {},
    authFailureLimiter: SlidingWindowRateLimiter = SlidingWindowRateLimiter(
        McpSecurityValidator.DEFAULT_AUTH_FAILURE_LIMIT_RPM
    ),
    mirrorFrameProvider: (suspend () -> MirrorFrameResult)? = null
) {
    install(ContentNegotiation) {
        json(Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        })
    }
    install(SSE)

    // Shared ceiling for concurrent authenticated sessions arriving over a 127.0.0.1 reverse tunnel.
    val tunnelLoopbackCeilingLimiter = SlidingWindowRateLimiter(
        maxRequestsPerMinute = rateLimiter.currentLimit().let { if (it > 0) it * 2 else 0 }
    )

    suspend fun enforceSecurity(call: ApplicationCall): String? {
        val cfg = configProvider()
        val peerAddress = McpSecurityValidator.resolvePeerAddress(call.request.local.remoteAddress)

        val origin = call.request.header(HttpHeaders.Origin)
        val extraDomains = listOfNotNull(cfg.cloudflareHostname.takeIf { it.isNotBlank() })
        if (!McpSecurityValidator.isAllowedOrigin(origin, cfg.ngrokCustomDomain, extraDomains)) {
            call.respondText(
                text = """{"error":"Forbidden: Origin rejected by DNS rebinding protection"}""",
                contentType = ContentType.Application.Json,
                status = HttpStatusCode.Forbidden
            )
            return null
        }

        val authHeader = call.request.header(HttpHeaders.Authorization)
        val resolvedScope = McpSecurityValidator.resolveBearerTokenScope(
            authHeader = authHeader,
            primaryToken = cfg.mcpBearerToken,
            scopedTokens = cfg.scopedTokens
        )
        if (resolvedScope == null) {
            if (!authFailureLimiter.allow("authfail:$peerAddress")) {
                call.response.header(HttpHeaders.RetryAfter, "60")
                call.respondText(
                    text = """{"error":"Too Many Requests: Failed authentication limit exceeded"}""",
                    contentType = ContentType.Application.Json,
                    status = HttpStatusCode.TooManyRequests
                )
                return null
            }
            call.response.header(HttpHeaders.WWWAuthenticate, """Bearer realm="DroidMCP"""")
            call.respondText(
                text = """{"error":"Unauthorized: Invalid or missing Bearer token"}""",
                contentType = ContentType.Application.Json,
                status = HttpStatusCode.Unauthorized
            )
            return null
        }
        call.attributes.put(ATTR_TOKEN_SCOPE, resolvedScope)
        call.response.header("X-DroidMCP-Token-Scope", resolvedScope.name)

        val activeLimit = rateLimiter.currentLimit()
        tunnelLoopbackCeilingLimiter.updateLimit(if (activeLimit > 0) activeLimit * 2 else 0)

        val incomingSessionId = call.request.header("Mcp-Session-Id")
        val isTunnelLoopback = McpSecurityValidator.isLoopbackAddress(peerAddress) && cfg.tunnelProvider.isPublicTunnel
        val useSessionScope = isTunnelLoopback && sessionRegistry.hasActiveStreamableSession(incomingSessionId)
        val rateLimitKey = if (useSessionScope) {
            "tunnel:$peerAddress:$incomingSessionId"
        } else {
            peerAddress
        }
        call.response.header("X-DroidMCP-RateLimit-Scope", if (useSessionScope) "tunnel-session" else "peer")

        val allowed = if (useSessionScope) {
            rateLimiter.allow(rateLimitKey) && tunnelLoopbackCeilingLimiter.allow("tunnel-global:$peerAddress")
        } else {
            rateLimiter.allow(rateLimitKey)
        }

        if (!allowed) {
            call.response.header(HttpHeaders.RetryAfter, "60")
            call.respondText(
                text = """{"error":"Too Many Requests: Rate limit $activeLimit req/min exceeded"}""",
                contentType = ContentType.Application.Json,
                status = HttpStatusCode.TooManyRequests
            )
            return null
        }

        return peerAddress
    }

    intercept(ApplicationCallPipeline.Plugins) {
        val normalizedPath = call.request.path().trimEnd('/')
        if (normalizedPath == "/mcp" || normalizedPath == "/sse" || normalizedPath == "/messages") {
            if (enforceSecurity(call) == null) {
                finish()
            }
        }
    }

    routing {
        // 1. Unauthenticated minimal health check for WatchdogWorker & tunnel probes
        get("/health") {
            val uptimeSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
            val body = buildJsonObject {
                put("status", "ok")
                put("uptime_sec", uptimeSec)
                put("version", "1.1.0")
                put("active_sessions", sessionRegistry.activeSessionCount())
            }.toString()
            call.respondText(body, ContentType.Application.Json, HttpStatusCode.OK)
        }

        // 2. MCP Streamable HTTP Transport (2025-03-26 / 2026-07-28)
        route("/mcp") {
            post {
                val forwarded = call.request.header("CF-Connecting-IP") ?: call.request.header("X-Forwarded-For")
                val clientIp = McpSecurityValidator.formatAuditClientIp(call.request.local.remoteAddress, forwarded)
                val sessionId = sessionRegistry.touchStreamableSession(call.request.header("Mcp-Session-Id"))
                call.response.header("Mcp-Session-Id", sessionId)

                val rawBody = call.receiveText()
                val tokenScope = call.attributes.getOrNull(ATTR_TOKEN_SCOPE) ?: TokenScope.FULL_CONTROL
                var activeTool: String? = null
                onActiveCallChanged(true)
                val responseJson = try {
                    rpcHandler.handleMessage(rawBody, clientIp, tokenScope) { tool ->
                        activeTool = tool
                    }
                } finally {
                    onActiveCallChanged(false)
                }
                onRequestMetric(rateLimiter.currentGlobalRpm(), sessionRegistry.activeSessionCount(), activeTool)

                if (responseJson == null) {
                    call.respondText("", ContentType.Application.Json, HttpStatusCode.Accepted)
                } else {
                    call.respondText(responseJson.toString(), ContentType.Application.Json, HttpStatusCode.OK)
                }
            }

            delete {
                call.request.header("Mcp-Session-Id")?.let { sessionRegistry.removeStreamableSession(it) }
                onRequestMetric(rateLimiter.currentGlobalRpm(), sessionRegistry.activeSessionCount(), null)
                call.respondText("""{"closed":true}""", ContentType.Application.Json, HttpStatusCode.OK)
            }

            sse {
                val (sessionId, channel) = sessionRegistry.registerSseSession()
                onRequestMetric(rateLimiter.currentGlobalRpm(), sessionRegistry.activeSessionCount(), null)
                try {
                    send(ServerSentEvent(event = "connected", data = """{"sessionId":"$sessionId"}"""))
                    for (event in channel) {
                        send(event)
                    }
                } finally {
                    sessionRegistry.removeSseSession(sessionId)
                    onRequestMetric(rateLimiter.currentGlobalRpm(), sessionRegistry.activeSessionCount(), null)
                }
            }
        }

        // 3. Legacy MCP HTTP+SSE Transport (2024-11-05)
        route("/sse") {
            sse {
                val (sessionId, channel) = sessionRegistry.registerSseSession()
                onRequestMetric(rateLimiter.currentGlobalRpm(), sessionRegistry.activeSessionCount(), null)
                try {
                    send(ServerSentEvent(event = "endpoint", data = "/messages?sessionId=$sessionId"))
                    for (event in channel) {
                        send(event)
                    }
                } finally {
                    sessionRegistry.removeSseSession(sessionId)
                    onRequestMetric(rateLimiter.currentGlobalRpm(), sessionRegistry.activeSessionCount(), null)
                }
            }
        }

        post("/messages") {
            val forwarded = call.request.header("CF-Connecting-IP") ?: call.request.header("X-Forwarded-For")
            val clientIp = McpSecurityValidator.formatAuditClientIp(call.request.local.remoteAddress, forwarded)
            val sessionId = call.request.queryParameters["sessionId"].orEmpty()
            val channel = sessionRegistry.getSseChannel(sessionId)
            val rawBody = call.receiveText()
            val tokenScope = call.attributes.getOrNull(ATTR_TOKEN_SCOPE) ?: TokenScope.FULL_CONTROL

            var activeTool: String? = null
            onActiveCallChanged(true)
            val responseJson = try {
                rpcHandler.handleMessage(rawBody, clientIp, tokenScope) { tool ->
                    activeTool = tool
                }
            } finally {
                onActiveCallChanged(false)
            }
            onRequestMetric(rateLimiter.currentGlobalRpm(), sessionRegistry.activeSessionCount(), activeTool)

            if (responseJson != null && channel != null) {
                channel.trySend(ServerSentEvent(event = "message", data = responseJson.toString()))
                call.respondText("""{"accepted":true,"sessionId":"$sessionId"}""", ContentType.Application.Json, HttpStatusCode.Accepted)
            } else if (responseJson != null) {
                // Direct JSON fallback if client invokes /messages without an active SSE listener
                call.respondText(responseJson.toString(), ContentType.Application.Json, HttpStatusCode.OK)
            } else {
                call.respondText("", ContentType.Application.Json, HttpStatusCode.Accepted)
            }
        }

        // 4. Opt-in Token-Protected Live Browser Mirror (auto-blanks over Privacy Shield apps)
        get("/mirror") {
            val cfg = configProvider()
            if (!cfg.liveBrowserMirrorEnabled) {
                call.respondText(
                    """{"error":"Live Browser Mirror is disabled in DroidMCP Settings"}""",
                    ContentType.Application.Json,
                    HttpStatusCode.NotFound
                )
                return@get
            }
            val authScope = McpSecurityValidator.resolveBearerTokenScope(
                call.request.header(HttpHeaders.Authorization),
                cfg.mcpBearerToken,
                cfg.scopedTokens
            ) ?: McpSecurityValidator.resolveTokenStringScope(
                call.request.queryParameters["token"],
                cfg.mcpBearerToken,
                cfg.scopedTokens
            )
            if (authScope == null) {
                call.response.header(HttpHeaders.WWWAuthenticate, """Bearer realm="DroidMCP-Mirror"""")
                call.respondText(
                    """{"error":"Unauthorized: Provide Authorization Bearer header or ?token=<token>"}""",
                    ContentType.Application.Json,
                    HttpStatusCode.Unauthorized
                )
                return@get
            }
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondText(
                buildMirrorViewerHtml(call.request.queryParameters["token"]),
                ContentType.Text.Html,
                HttpStatusCode.OK
            )
        }

        get("/mirror/frame") {
            val cfg = configProvider()
            if (!cfg.liveBrowserMirrorEnabled) {
                call.respondText(
                    """{"error":"Live Browser Mirror is disabled"}""",
                    ContentType.Application.Json,
                    HttpStatusCode.NotFound
                )
                return@get
            }
            val authScope = McpSecurityValidator.resolveBearerTokenScope(
                call.request.header(HttpHeaders.Authorization),
                cfg.mcpBearerToken,
                cfg.scopedTokens
            ) ?: McpSecurityValidator.resolveTokenStringScope(
                call.request.queryParameters["token"],
                cfg.mcpBearerToken,
                cfg.scopedTokens
            )
            if (authScope == null) {
                call.response.header(HttpHeaders.WWWAuthenticate, """Bearer realm="DroidMCP-Mirror"""")
                call.respondText(
                    """{"error":"Unauthorized"}""",
                    ContentType.Application.Json,
                    HttpStatusCode.Unauthorized
                )
                return@get
            }
            call.response.header(HttpHeaders.CacheControl, "no-store, no-cache, must-revalidate")
            val result = mirrorFrameProvider?.invoke() ?: MirrorFrameResult.Unavailable
            when (result) {
                is MirrorFrameResult.Frame -> {
                    call.response.header("X-DroidMCP-Privacy-Shield", "clear")
                    call.respondBytes(result.jpegBytes, ContentType.Image.JPEG, HttpStatusCode.OK)
                }
                MirrorFrameResult.PrivacyBlocked -> {
                    call.response.header("X-DroidMCP-Privacy-Shield", "active")
                    call.respondBytes(buildPrivacyBlankJpegBytes(), ContentType.Image.JPEG, HttpStatusCode.OK)
                }
                MirrorFrameResult.Unavailable -> {
                    call.respondText(
                        """{"error":"Mirror capture unavailable (enable Accessibility Service)"}""",
                        ContentType.Application.Json,
                        HttpStatusCode.ServiceUnavailable
                    )
                }
            }
        }
    }
}

class McpHttpServer(
    private val configProvider: () -> AgentConfig,
    private val rpcHandler: McpJsonRpcHandler,
    private val mirrorFrameProvider: (suspend () -> MirrorFrameResult)? = null
) {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var rateLimiter = SlidingWindowRateLimiter()
    private val sessionRegistry = McpSessionRegistry()
    private val totalRequestsCounter = AtomicLong(0L)

    private val _metrics = MutableStateFlow(ServerMetrics())
    val metrics: StateFlow<ServerMetrics> = _metrics.asStateFlow()

    var onActiveCallListener: ((Boolean) -> Unit)? = null

    fun updateRateLimitRpm(rpm: Int) {
        rateLimiter.updateLimit(rpm)
    }

    @Synchronized
    fun start(
        port: Int,
        bindAllInterfaces: Boolean,
        rateLimitRpm: Int = configProvider().rateLimitRpm
    ): Result<Unit> {
        if (server != null) {
            rateLimiter.updateLimit(rateLimitRpm)
            return Result.success(Unit)
        }
        val host = if (bindAllInterfaces) "0.0.0.0" else "127.0.0.1"
        val startTime = System.currentTimeMillis()
        rateLimiter = SlidingWindowRateLimiter(maxRequestsPerMinute = rateLimitRpm)
        return runCatching {
            val engine = embeddedServer(CIO, port = port, host = host) {
                configureMcpRoutes(
                    configProvider = configProvider,
                    rpcHandler = rpcHandler,
                    rateLimiter = rateLimiter,
                    sessionRegistry = sessionRegistry,
                    startedAtMs = startTime,
                    onRequestMetric = { rpm, activeSessions, toolName ->
                        val total = totalRequestsCounter.incrementAndGet()
                        _metrics.update {
                            it.copy(
                                requestsPerMinute = rpm,
                                totalRequests = total,
                                activeSessions = activeSessions,
                                lastActiveTool = toolName ?: it.lastActiveTool
                            )
                        }
                    },
                    onActiveCallChanged = { active ->
                        onActiveCallListener?.invoke(active)
                    },
                    mirrorFrameProvider = mirrorFrameProvider
                )
            }
            engine.start(wait = false)
            server = engine
            _metrics.value = ServerMetrics(
                isRunning = true,
                startedAtMs = startTime,
                port = port,
                bindAllInterfaces = bindAllInterfaces,
                requestsPerMinute = 0,
                totalRequests = totalRequestsCounter.get(),
                activeSessions = 0,
                lastActiveTool = null,
                lastError = null
            )
            runCatching { Log.i(TAG, "Ktor CIO MCP server started on http://$host:$port (rateLimit=$rateLimitRpm rpm)") }
            Unit
        }.onFailure { err ->
            runCatching { Log.e(TAG, "Failed to start Ktor MCP server: ${err.message}", err) }
            _metrics.update { it.copy(isRunning = false, lastError = err.message) }
        }
    }

    @Synchronized
    fun stop() {
        runCatching {
            sessionRegistry.closeAll()
            server?.stop(gracePeriodMillis = 300, timeoutMillis = 1500)
        }
        server = null
        _metrics.update {
            it.copy(
                isRunning = false,
                activeSessions = 0,
                requestsPerMinute = 0
            )
        }
        runCatching { Log.i(TAG, "Ktor CIO MCP server stopped") }
    }

    companion object {
        private const val TAG = "McpHttpServer"
    }
}
