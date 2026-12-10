package com.droidmcp.agent.tunnel

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.jcraft.jsch.Channel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.Properties

/**
 * Endpoint definition for a free, zero-binary SSH reverse-tunnel gateway.
 */
data class SshGatewaySpec(
    val providerType: TunnelProviderType,
    val host: String,
    val port: Int = 22,
    val username: String,
    val remoteBindHost: String = "",
    val remotePort: Int = 80,
    val execCommand: String? = null
)

/**
 * Handle to an active SSH reverse-tunnel session, abstracting JSch for clean unit testing.
 */
interface SshTunnelSessionHandle {
    val stdout: InputStream
    fun isConnected(): Boolean
    fun close()
}

/**
 * Pluggable transport layer so unit tests can simulate SSH stream lines, disconnects, and errors
 * without opening external network sockets.
 */
fun interface SshTransport {
    fun openSession(spec: SshGatewaySpec, localPort: Int): SshTunnelSessionHandle
}

/**
 * Pure-JVM SSH reverse-tunnel transport built on maintained JSch (`com.github.mwiede:jsch`).
 * Requires zero native binaries, zero `.so` injection, and zero user accounts.
 */
class JschSshTransport(
    private val connectTimeoutMs: Int = 12_000,
    private val serverAliveIntervalMs: Int = 15_000
) : SshTransport {

    override fun openSession(spec: SshGatewaySpec, localPort: Int): SshTunnelSessionHandle {
        val jsch = JSch()
        val session: Session = jsch.getSession(spec.username, spec.host, spec.port).apply {
            val config = Properties().apply {
                // Public ephemeral tunnel gateways (localhost.run / serveo.net) rotate edge host keys.
                put("StrictHostKeyChecking", "no")
                put("PreferredAuthentications", "none,keyboard-interactive,password,publickey")
                put("ConnectTimeout", (connectTimeoutMs / 1000).coerceAtLeast(5).toString())
            }
            setConfig(config)
            setPassword("")
            userInfo = EmptyPasswordUserInfo()
            setServerAliveInterval(serverAliveIntervalMs)
            setServerAliveCountMax(3)
        }

        session.connect(connectTimeoutMs)
        try {
            if (spec.remoteBindHost.isNotBlank()) {
                session.setPortForwardingR(spec.remoteBindHost, spec.remotePort, "127.0.0.1", localPort)
            } else {
                session.setPortForwardingR(spec.remotePort, "127.0.0.1", localPort)
            }

            val channel: Channel = if (!spec.execCommand.isNullOrBlank()) {
                (session.openChannel("exec") as ChannelExec).apply {
                    setCommand(spec.execCommand)
                    setPty(false)
                }
            } else {
                (session.openChannel("shell") as ChannelShell).apply {
                    setPty(false)
                }
            }

            val input = channel.inputStream
            channel.connect(connectTimeoutMs)

            return object : SshTunnelSessionHandle {
                override val stdout: InputStream = input
                override fun isConnected(): Boolean = session.isConnected && channel.isConnected && !channel.isClosed
                override fun close() {
                    runCatching { channel.disconnect() }
                    runCatching { session.disconnect() }
                }
            }
        } catch (t: Throwable) {
            runCatching { session.disconnect() }
            throw t
        }
    }

    private class EmptyPasswordUserInfo : UserInfo {
        override fun getPassphrase(): String? = null
        override fun getPassword(): String = ""
        override fun promptPassword(message: String?): Boolean = true
        override fun promptPassphrase(message: String?): Boolean = false
        override fun promptYesNo(message: String?): Boolean = true
        override fun showMessage(message: String?) = Unit
    }
}

/**
 * Pure-JVM SSH Reverse Tunnel provider (`localhost.run` / `serveo.net`).
 *
 * Keeps full parity with [NgrokTunnelManager] robustness:
 * - Supervisor loop with 2s -> 60s exponential backoff
 * - Parallel stdout drain so SSH channel pipe never stalls
 * - Lightweight OkHttp `/health` latency probe once the public URL is assigned
 * - Zero native binaries or `.so` extraction required (works on every Android ABI and API 29+ W^X)
 */
class SshTunnelProvider(
    private val spec: SshGatewaySpec,
    private val okHttpClient: OkHttpClient,
    private val transport: SshTransport = JschSshTransport(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialBackoffMs: Long = TunnelBackoff.INITIAL_MS,
    private val maxBackoffMs: Long = TunnelBackoff.MAX_MS,
    private val latencyProbeIntervalMs: Long = 15_000L
) : TunnelProvider {

    override val type: TunnelProviderType = spec.providerType

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    @Volatile
    private var desiredRunning = false
    @Volatile
    private var activePort = 8765
    @Volatile
    private var activeSession: SshTunnelSessionHandle? = null

    private var supervisorJob: Job? = null

    override fun isAvailable(): Boolean = true

    override fun start(config: TunnelLaunchConfig) {
        activePort = config.localPort
        desiredRunning = true
        restartLoop()
    }

    override fun stop() {
        desiredRunning = false
        supervisorJob?.cancel()
        supervisorJob = null
        closeActiveSession()
        _state.value = TunnelState.Disconnected
    }

    internal fun reconnectIfNeeded() {
        if (desiredRunning && _state.value !is TunnelState.Online) {
            restartLoop()
        }
    }

    private fun restartLoop() {
        supervisorJob?.cancel()
        closeActiveSession()
        supervisorJob = scope.launch {
            var backoffMs = initialBackoffMs
            while (isActive && desiredRunning) {
                _state.value = TunnelState.Connecting

                val session = runCatching {
                    transport.openSession(spec, activePort)
                }.getOrElse { err ->
                    if (!desiredRunning) break
                    val msg = err.message?.take(120) ?: "SSH connection failed"
                    runCatching { Log.w(TAG, "${spec.host} connect error: $msg") }
                    _state.value = TunnelState.Error(
                        "${spec.host}: $msg. Retrying in ${(backoffMs / 1000).coerceAtLeast(1)}s..."
                    )
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2L).coerceAtMost(maxBackoffMs)
                    continue
                }

                activeSession = session
                var resolvedPublicUrl: String? = null
                var probeJob: Job? = null

                try {
                    BufferedReader(InputStreamReader(session.stdout)).use { reader ->
                        var line: String? = null
                        while (isActive && desiredRunning && reader.readLine().also { line = it } != null) {
                            val text = line.orEmpty()
                            val parsed = parseTunnelUrlFromLine(text)
                            if (parsed != null && parsed != resolvedPublicUrl) {
                                resolvedPublicUrl = parsed
                                backoffMs = initialBackoffMs
                                val currentOnline = _state.value as? TunnelState.Online
                                _state.value = TunnelState.Online(
                                    publicUrl = parsed,
                                    latencyMs = currentOnline?.latencyMs ?: 0L,
                                    startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                                )

                                probeJob?.cancel()
                                probeJob = launch {
                                    while (isActive && desiredRunning && session.isConnected()) {
                                        val rtt = probeTunnelHealthLatency(parsed)
                                        if (rtt != null) {
                                            val cur = _state.value as? TunnelState.Online
                                            if (cur != null && cur.publicUrl == parsed) {
                                                _state.value = cur.copy(latencyMs = rtt)
                                            }
                                        }
                                        delay(latencyProbeIntervalMs)
                                    }
                                }
                            }
                        }
                    }
                } catch (err: Exception) {
                    if (desiredRunning) {
                        runCatching { Log.w(TAG, "${spec.host} stream interrupted: ${err.message}") }
                    }
                } finally {
                    probeJob?.cancel()
                    closeActiveSession()
                }

                if (!desiredRunning) break
                _state.value = TunnelState.Error(
                    "${spec.host} tunnel disconnected. Retrying in ${(backoffMs / 1000).coerceAtLeast(1)}s..."
                )
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(maxBackoffMs)
            }
        }
    }

    private fun probeTunnelHealthLatency(publicUrl: String): Long? {
        return runCatching {
            val start = SystemClock.elapsedRealtime()
            val req = Request.Builder()
                .url("${publicUrl.trimEnd('/')}/health")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
            }
        }.getOrNull()
    }

    private fun closeActiveSession() {
        val current = activeSession
        activeSession = null
        runCatching { current?.close() }
    }

    companion object {
        private const val TAG = "SshTunnelProvider"
        private val json = Json { ignoreUnknownKeys = true }

        // Matches public HTTPS tunnel URLs emitted by localhost.run (*.lhr.life / *.localhost.run)
        // and serveo.net (*.serveo.net / *.serveousercontent.com) while ignoring docs/status links.
        private val TUNNEL_URL_REGEX = Regex(
            """https://[a-zA-Z0-9][a-zA-Z0-9.-]*\.(?:lhr\.life|localhost\.run|serveo\.net|serveousercontent\.com)(?::\d+)?""",
            RegexOption.IGNORE_CASE
        )

        val LOCALHOST_RUN_SPEC = SshGatewaySpec(
            providerType = TunnelProviderType.SSH_LOCALHOST_RUN,
            host = "localhost.run",
            port = 22,
            username = "nokey",
            remotePort = 80,
            execCommand = "-- --output json"
        )

        val SERVEO_SPEC = SshGatewaySpec(
            providerType = TunnelProviderType.SSH_SERVEO,
            host = "serveo.net",
            port = 22,
            username = "droidmcp",
            remotePort = 80,
            execCommand = null
        )

        /**
         * Extracts the assigned public HTTPS URL from either a `localhost.run --output json`
         * frame (`{"address":"abc.lhr.life",...}` / `{"public_url":"https://..."}`) or a
         * human-readable banner line from `localhost.run` / `serveo.net`.
         */
        fun parseTunnelUrlFromLine(line: String): String? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null

            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
                if (obj != null) {
                    val directUrl = obj["public_url"]?.jsonPrimitive?.content?.trim()
                    if (!directUrl.isNullOrBlank() && directUrl.startsWith("https://", ignoreCase = true)) {
                        return directUrl.trimEnd('/')
                    }
                    val address = obj["address"]?.jsonPrimitive?.content?.trim()
                    if (!address.isNullOrBlank()) {
                        val normalized = if (address.startsWith("https://", ignoreCase = true)) {
                            address
                        } else if (address.startsWith("http://", ignoreCase = true)) {
                            "https://${address.removePrefix("http://")}"
                        } else {
                            "https://$address"
                        }
                        if (isValidTunnelHost(normalized)) {
                            return normalized.trimEnd('/')
                        }
                    }
                }
            }

            // Strip ANSI escape sequences before regex matching
            val clean = trimmed.replace(ANSI_REGEX, "")
            val match = TUNNEL_URL_REGEX.find(clean)?.value ?: return null
            return match.trimEnd('/')
        }

        private val ANSI_REGEX = Regex("""\u001B\[[0-9;]*[a-zA-Z]""")

        private fun isValidTunnelHost(url: String): Boolean {
            val lower = url.lowercase()
            return !lower.contains("admin.localhost.run") &&
                !lower.contains("docs.") &&
                TUNNEL_URL_REGEX.matches(url.trimEnd('/'))
        }
    }
}
