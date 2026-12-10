package com.droidmcp.agent.tunnel

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import dagger.hilt.android.qualifiers.ApplicationContext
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

fun interface CloudflareProcessLauncher {
    fun launch(args: List<String>, env: Map<String, String>): ManagedProcess
}

/**
 * Provisioned ephemeral Quick Tunnel credentials returned by `POST https://api.trycloudflare.com/tunnel`.
 */
data class QuickTunnelCredentials(
    val id: String,
    val hostname: String,
    val accountTag: String,
    val secret: String
)

fun interface QuickTunnelProvisioner {
    fun provision(): QuickTunnelCredentials
}

fun interface CloudflareEdgeResolver {
    fun resolveEdgeIpv4Addresses(): List<String>
}

/**
 * Cloudflare Tunnel (`cloudflared`) outbound provider using Android's API 29+ W^X-compliant
 * `applicationInfo.nativeLibraryDir/libcloudflared.so` execution pattern.
 *
 * ### Android Go DNS Bypass:
 * Static `linux-arm64` Go binaries hardcode `/etc/resolv.conf` (absent on Android) and fail with
 * `lookup ... on [::1]:53: connection refused` for both `api.trycloudflare.com` and
 * `_v2-origintunneld._tcp.argotunnel.com` SRV lookups.
 *
 * To run reliably on Android 10–16 without root:
 * 1. **Quick Tunnels**: Provisions credentials from Kotlin/OkHttp (`POST https://api.trycloudflare.com/tunnel`,
 *    using Android's native Bionic DNS), writes `quick_creds.json` + `quick_config.yml`
 *    (`protocol: http2`, `ingress -> http://127.0.0.1:<port>`) to `cacheDir`, resolves
 *    `region1.v2.argotunnel.com` & `region2.v2.argotunnel.com` IPv4 addresses via
 *    [InetAddress.getAllByName], and passes each as a separate `--edge <ip>:7844` flag.
 * 2. **Named Tunnels**: Injects `TUNNEL_TOKEN` strictly via child process environment (never argv)
 *    alongside Java-resolved `--edge <ip>:7844 --edge-ip-version 4 --no-autoupdate --protocol http2`.
 * 3. **Online Gating**: Only transitions to [TunnelState.Online] after observing
 *    `Registered tunnel connection` in `cloudflared` output or a passing `/health` probe.
 */
@Singleton
class CloudflareTunnelProvider internal constructor(
    private val binaryFileProvider: () -> File,
    private val cacheDirProvider: () -> File,
    private val processLauncher: CloudflareProcessLauncher,
    private val okHttpClient: OkHttpClient,
    private val quickTunnelProvisioner: QuickTunnelProvisioner = defaultQuickTunnelProvisioner(okHttpClient),
    private val edgeResolver: CloudflareEdgeResolver = defaultEdgeResolver(),
    private val logBuffer: TunnelLogBuffer = TunnelLogBuffer(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialBackoffMs: Long = TunnelBackoff.INITIAL_MS,
    private val maxBackoffMs: Long = TunnelBackoff.MAX_MS,
    private val latencyProbeIntervalMs: Long = 15_000L
) : TunnelProvider {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        logBuffer: TunnelLogBuffer
    ) : this(
        binaryFileProvider = { File(context.applicationInfo.nativeLibraryDir, BINARY_NAME) },
        cacheDirProvider = { context.cacheDir },
        processLauncher = defaultProcessLauncher(),
        okHttpClient = okHttpClient,
        quickTunnelProvisioner = defaultQuickTunnelProvisioner(okHttpClient),
        edgeResolver = defaultEdgeResolver(),
        logBuffer = logBuffer
    )

    override val type: TunnelProviderType = TunnelProviderType.CLOUDFLARE

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    @Volatile
    private var desiredRunning = false
    @Volatile
    private var activePort = 8765
    @Volatile
    private var activeTunnelToken = ""
    @Volatile
    private var activeHostname = ""

    private var process: ManagedProcess? = null
    private var supervisorJob: Job? = null

    fun getCloudflaredBinaryFile(): File = binaryFileProvider()

    fun isBinaryAvailable(): Boolean {
        val file = getCloudflaredBinaryFile()
        return file.exists() && file.canExecute()
    }

    override fun isAvailable(): Boolean = isBinaryAvailable()

    override fun start(config: TunnelLaunchConfig) {
        activePort = config.localPort
        activeTunnelToken = config.authToken.trim()
        activeHostname = normalizeHostname(config.customDomain)

        if (!isBinaryAvailable()) {
            desiredRunning = false
            logBuffer.append(LOG_SOURCE, "Binary missing at ${getCloudflaredBinaryFile().absolutePath}", isError = true)
            _state.value = TunnelState.BinaryMissing
            return
        }

        desiredRunning = true
        restartTunnelLoop()
    }

    override fun stop() {
        desiredRunning = false
        supervisorJob?.cancel()
        supervisorJob = null
        destroyProcess()
        _state.value = TunnelState.Disconnected
    }

    internal fun reconnectIfNeeded() {
        if (desiredRunning && _state.value !is TunnelState.Online) {
            restartTunnelLoop()
        }
    }

    private fun restartTunnelLoop() {
        supervisorJob?.cancel()
        destroyProcess()
        supervisorJob = scope.launch {
            var backoffMs = initialBackoffMs
            while (isActive && desiredRunning) {
                _state.value = TunnelState.Connecting
                val binary = getCloudflaredBinaryFile()
                if (!binary.exists() || !binary.canExecute()) {
                    _state.value = TunnelState.BinaryMissing
                    return@launch
                }

                val isNamedTunnel = activeTunnelToken.isNotBlank()
                val secretsToScrub = mutableListOf<String>()
                if (activeTunnelToken.isNotBlank()) secretsToScrub.add(activeTunnelToken)

                // Step 1: Resolve Cloudflare edge IPv4 addresses via Android/Java DNS to bypass Go /etc/resolv.conf
                val edgeIpv4s = runCatching { edgeResolver.resolveEdgeIpv4Addresses() }.getOrElse { err ->
                    logBuffer.append(LOG_SOURCE, "Edge DNS lookup failed: ${err.message}", isError = true)
                    emptyList()
                }
                if (edgeIpv4s.isEmpty()) {
                    val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                    _state.value = TunnelState.Error(
                        "Cloudflare: Unable to resolve argotunnel.com edge IPs. Check internet connectivity. Retrying in ${retrySec}s..."
                    )
                    delay(backoffMs)
                    backoffMs = min(backoffMs * 2L, maxBackoffMs)
                    continue
                }
                logBuffer.append(LOG_SOURCE, "Resolved ${edgeIpv4s.size} edge IPv4s: ${edgeIpv4s.joinToString(", ")}")

                // Step 2: Prepare launch args (Quick Tunnel via OkHttp API + config.yml, or Named Tunnel via env)
                var expectedHostname = activeHostname
                var launchArgs: List<String>
                var launchEnv: Map<String, String>

                if (isNamedTunnel) {
                    launchArgs = buildCommandArgs(
                        binaryPath = binary.absolutePath,
                        port = activePort,
                        namedTunnel = true,
                        edgeIpv4s = edgeIpv4s
                    )
                    launchEnv = buildEnvironment(
                        cacheDirPath = cacheDirProvider().absolutePath,
                        tunnelToken = activeTunnelToken
                    )
                    logBuffer.append(LOG_SOURCE, "Starting Named Cloudflare Tunnel with ${edgeIpv4s.size} --edge flags (http2)")
                } else {
                    val provisioned = runCatching {
                        quickTunnelProvisioner.provision()
                    }.getOrElse { err ->
                        val msg = err.message?.take(140) ?: "Quick Tunnel API request failed"
                        logBuffer.append(LOG_SOURCE, "Quick Tunnel provisioning failed: $msg", isError = true)
                        val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                        _state.value = TunnelState.Error("Cloudflare Quick Tunnel API: $msg. Retrying in ${retrySec}s...")
                        delay(backoffMs)
                        backoffMs = min(backoffMs * 2L, maxBackoffMs)
                        continue
                    }
                    secretsToScrub.add(provisioned.secret)
                    expectedHostname = normalizeHostname(provisioned.hostname)

                    val configFile = runCatching {
                        writeQuickTunnelFiles(
                            cacheDir = cacheDirProvider(),
                            creds = provisioned,
                            localPort = activePort
                        )
                    }.getOrElse { err ->
                        val msg = err.message?.take(140) ?: "Failed writing cloudflared config"
                        logBuffer.append(LOG_SOURCE, msg, secretsToScrub, isError = true)
                        val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                        _state.value = TunnelState.Error("Cloudflare config error: $msg. Retrying in ${retrySec}s...")
                        delay(backoffMs)
                        backoffMs = min(backoffMs * 2L, maxBackoffMs)
                        continue
                    }

                    launchArgs = buildCommandArgs(
                        binaryPath = binary.absolutePath,
                        port = activePort,
                        namedTunnel = false,
                        edgeIpv4s = edgeIpv4s,
                        configFilePath = configFile.absolutePath,
                        tunnelId = provisioned.id
                    )
                    launchEnv = buildEnvironment(
                        cacheDirPath = cacheDirProvider().absolutePath,
                        tunnelToken = ""
                    )
                    logBuffer.append(
                        LOG_SOURCE,
                        "Provisioned Quick Tunnel https://$expectedHostname (id=${provisioned.id.take(8)}...); launching cloudflared http2"
                    )
                }

                val proc = runCatching {
                    processLauncher.launch(launchArgs, launchEnv)
                }.getOrElse { err ->
                    val safeMsg = redactAll(err.message.orEmpty(), secretsToScrub)
                    logBuffer.append(LOG_SOURCE, "Launch failed: $safeMsg", secretsToScrub, isError = true)
                    val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                    _state.value = TunnelState.Error("Failed to launch $BINARY_NAME: $safeMsg. Retrying in ${retrySec}s...")
                    delay(backoffMs)
                    backoffMs = min(backoffMs * 2L, maxBackoffMs)
                    continue
                }

                process = proc
                val resolvedUrlRef = AtomicReference<String?>(null)
                val lastOutputRef = AtomicReference<String?>(null)
                val lastErrorRef = AtomicReference<String?>(null)
                val probeJobRef = AtomicReference<Job?>(null)

                fun markOnline(url: String, initialLatencyMs: Long = 0L) {
                    if (resolvedUrlRef.getAndSet(url) == url) return
                    backoffMs = initialBackoffMs
                    logBuffer.append(LOG_SOURCE, "Tunnel registered & online: $url")
                    val currentOnline = _state.value as? TunnelState.Online
                    _state.value = TunnelState.Online(
                        publicUrl = url,
                        latencyMs = initialLatencyMs.takeIf { it > 0L } ?: (currentOnline?.latencyMs ?: 0L),
                        startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                    )
                    probeJobRef.getAndSet(
                        launch {
                            while (isActive && desiredRunning && proc.isAlive) {
                                val rtt = probeTunnelHealthLatency(url)
                                if (rtt != null) {
                                    val cur = _state.value as? TunnelState.Online
                                    if (cur != null && cur.publicUrl == url) {
                                        _state.value = cur.copy(latencyMs = rtt)
                                    }
                                }
                                delay(latencyProbeIntervalMs)
                            }
                        }
                    )?.cancel()
                }

                // If we already know the expected HTTPS hostname, also verify via /health as secondary
                // readiness confirmation (only marks Online if /health actually returns 200 OK!)
                val candidateUrl = expectedHostname.takeIf { it.isNotBlank() }?.let { "https://$it" }
                val readinessProbeJob = if (candidateUrl != null) {
                    launch {
                        delay(3_000L)
                        while (isActive && desiredRunning && proc.isAlive && resolvedUrlRef.get() == null) {
                            val rtt = probeTunnelHealthLatency(candidateUrl)
                            if (rtt != null) {
                                markOnline(candidateUrl, rtt)
                                break
                            }
                            delay(2_500L)
                        }
                    }
                } else null

                val drainJob = launch {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                            var line: String? = null
                            while (isActive && reader.readLine().also { line = it } != null) {
                                val safeLine = redactAll(line.orEmpty(), secretsToScrub)
                                if (safeLine.isNotBlank()) {
                                    val isErr = isCloudflaredErrorLine(safeLine)
                                    logBuffer.append(LOG_SOURCE, safeLine, secretsToScrub, isError = isErr)
                                    lastOutputRef.set(safeLine.trim().take(160))
                                    if (isErr) {
                                        lastErrorRef.set(safeLine.trim().take(160))
                                    }
                                }
                                val detectedUrl = parseTunnelUrlFromLine(
                                    line = safeLine,
                                    configuredHostname = expectedHostname,
                                    isNamedTunnel = isNamedTunnel || expectedHostname.isNotBlank()
                                )
                                if (detectedUrl != null) {
                                    markOnline(detectedUrl)
                                }
                            }
                        }
                    }
                }

                val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
                readinessProbeJob?.cancel()
                probeJobRef.getAndSet(null)?.cancel()
                withTimeoutOrNull(150L) { drainJob.join() }
                drainJob.cancel()
                destroyProcess()

                if (!desiredRunning) break
                val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                val diag = lastErrorRef.get() ?: lastOutputRef.get()
                logBuffer.append(
                    LOG_SOURCE,
                    "Process exited (code=$exitCode)${if (!diag.isNullOrBlank()) ": $diag" else ""}",
                    secretsToScrub,
                    isError = true
                )
                _state.value = TunnelState.Error(
                    if (!diag.isNullOrBlank()) {
                        "Cloudflare (code=$exitCode): $diag. Retrying in ${retrySec}s..."
                    } else {
                        "Cloudflare tunnel exited (code=$exitCode). Retrying in ${retrySec}s..."
                    }
                )
                delay(backoffMs)
                backoffMs = min(backoffMs * 2L, maxBackoffMs)
            }
        }
    }

    private fun probeTunnelHealthLatency(publicUrl: String): Long? {
        if (!publicUrl.startsWith("https://")) return null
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

    private fun destroyProcess() {
        runCatching { process?.destroy() }
        process = null
    }

    companion object {
        private const val LOG_SOURCE = "Cloudflare"
        const val BINARY_NAME = "libcloudflared.so"
        const val ENV_TUNNEL_TOKEN = "TUNNEL_TOKEN"
        const val QUICK_TUNNEL_API_URL = "https://api.trycloudflare.com/tunnel"
        val EDGE_DISCOVERY_HOSTS = listOf(
            "region1.v2.argotunnel.com",
            "region2.v2.argotunnel.com"
        )
        const val EDGE_PORT = 7844
        private const val MAX_EDGE_FLAGS = 6

        private val json = Json { ignoreUnknownKeys = true }

        private val QUICK_TUNNEL_URL_REGEX = Regex(
            """https://[a-zA-Z0-9][a-zA-Z0-9.-]*\.trycloudflare\.com(?::\d+)?""",
            RegexOption.IGNORE_CASE
        )

        /**
         * Builds the `cloudflared` CLI argv list.
         * - Intentionally NEVER places `--token` on the command line (Named Tunnel secrets flow
         *   exclusively via [ENV_TUNNEL_TOKEN]).
         * - Passes each Java-resolved Cloudflare edge IPv4 as a separate `--edge <ip>:7844` flag
         *   (never comma-separated) along with `--edge-ip-version 4 --no-autoupdate --protocol http2`
         *   so `cloudflared` bypasses Go's broken `/etc/resolv.conf` lookup on Android.
         */
        fun buildCommandArgs(
            binaryPath: String,
            port: Int,
            namedTunnel: Boolean,
            edgeIpv4s: List<String> = emptyList(),
            configFilePath: String = "",
            tunnelId: String = ""
        ): List<String> = buildList {
            add(binaryPath)
            add("tunnel")
            add("--no-autoupdate")
            if (edgeIpv4s.isNotEmpty() || configFilePath.isNotBlank()) {
                add("--edge-ip-version")
                add("4")
                add("--protocol")
                add("http2")
                edgeIpv4s.distinct().take(MAX_EDGE_FLAGS).forEach { ip ->
                    val cleanIp = ip.trim()
                    if (cleanIp.isNotBlank()) {
                        add("--edge")
                        add(if (cleanIp.contains(":")) cleanIp else "$cleanIp:$EDGE_PORT")
                    }
                }
            }
            when {
                configFilePath.isNotBlank() -> {
                    add("--config")
                    add(configFilePath)
                    add("run")
                    if (tunnelId.isNotBlank()) {
                        add(tunnelId)
                    }
                }
                namedTunnel -> {
                    add("run")
                }
                else -> {
                    add("--url")
                    add("http://127.0.0.1:$port")
                }
            }
        }

        /**
         * Writes Quick Tunnel `quick_creds.json` (0600) and `quick_config.yml` (`protocol: http2`,
         * `ingress -> http://127.0.0.1:<port>`) inside `cacheDir/cloudflared`.
         */
        fun writeQuickTunnelFiles(
            cacheDir: File,
            creds: QuickTunnelCredentials,
            localPort: Int
        ): File {
            val workDir = File(cacheDir, "cloudflared").apply { mkdirs() }
            val credsFile = File(workDir, "quick_creds.json")
            val configFile = File(workDir, "quick_config.yml")

            val credsJson = buildJsonObject {
                put("AccountTag", creds.accountTag)
                put("TunnelSecret", creds.secret)
                put("TunnelID", creds.id)
            }.toString()
            credsFile.writeText(credsJson, Charsets.UTF_8)
            restrictToOwnerOnly(credsFile)

            val yaml = buildString {
                appendLine("tunnel: ${creds.id}")
                appendLine("credentials-file: ${credsFile.absolutePath}")
                appendLine("protocol: http2")
                appendLine("ingress:")
                appendLine("  - service: http://127.0.0.1:$localPort")
            }
            configFile.writeText(yaml, Charsets.UTF_8)
            restrictToOwnerOnly(configFile)
            return configFile
        }

        /**
         * Parses the JSON response from `POST https://api.trycloudflare.com/tunnel`.
         */
        fun parseQuickTunnelResponse(body: String): QuickTunnelCredentials {
            val root = json.parseToJsonElement(body).jsonObject
            val payload = root["result"]?.jsonObject ?: root
            val id = payload["id"]?.jsonPrimitive?.content?.trim().orEmpty()
            val hostname = payload["hostname"]?.jsonPrimitive?.content?.trim().orEmpty()
            val accountTag = payload["account_tag"]?.jsonPrimitive?.content?.trim().orEmpty()
            val secret = payload["secret"]?.jsonPrimitive?.content?.trim().orEmpty()
            require(id.isNotBlank() && hostname.isNotBlank() && accountTag.isNotBlank() && secret.isNotBlank()) {
                "Incomplete Quick Tunnel response from api.trycloudflare.com"
            }
            return QuickTunnelCredentials(
                id = id,
                hostname = hostname,
                accountTag = accountTag,
                secret = secret
            )
        }

        /**
         * Decodes a Cloudflare Named Tunnel base64 token (`{"a":"...","t":"...","s":"..."}`).
         */
        fun decodeNamedTunnelToken(token: String): QuickTunnelCredentials? {
            return runCatching {
                val decoded = String(Base64.decode(token.trim(), Base64.DEFAULT), Charsets.UTF_8)
                val obj = json.parseToJsonElement(decoded).jsonObject
                val accountTag = obj["a"]?.jsonPrimitive?.content?.trim().orEmpty()
                val tunnelId = obj["t"]?.jsonPrimitive?.content?.trim().orEmpty()
                val secret = obj["s"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (accountTag.isBlank() || tunnelId.isBlank() || secret.isBlank()) return null
                QuickTunnelCredentials(
                    id = tunnelId,
                    hostname = "",
                    accountTag = accountTag,
                    secret = secret
                )
            }.getOrNull()
        }

        /**
         * Builds the sandboxed environment map for `cloudflared`, injecting `TUNNEL_TOKEN` via env
         * when Named Tunnel mode is used and isolating `HOME` / `TMPDIR` to app `cacheDir`.
         */
        fun buildEnvironment(
            cacheDirPath: String,
            tunnelToken: String
        ): Map<String, String> = buildMap {
            put("HOME", cacheDirPath)
            put("TMPDIR", cacheDirPath)
            val cleanToken = tunnelToken.trim()
            if (cleanToken.isNotBlank()) {
                put(ENV_TUNNEL_TOKEN, cleanToken)
            }
        }

        fun normalizeHostname(raw: String): String = raw.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')

        fun redactSecrets(text: String, secret: String): String {
            if (secret.isBlank() || text.isBlank()) return text
            return text.replace(secret, "[REDACTED]")
        }

        private fun redactAll(text: String, secrets: Collection<String>): String {
            var current = text
            for (secret in secrets) {
                current = redactSecrets(current, secret)
            }
            return current
        }

        /**
         * Extracts the Quick Tunnel (`trycloudflare.com` HTTPS) URL or detects a registered
         * tunnel connection (mapping to the provisioned Quick Tunnel or Named Tunnel hostname).
         */
        fun parseTunnelUrlFromLine(
            line: String,
            configuredHostname: String = "",
            isNamedTunnel: Boolean = false
        ): String? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null

            val quickMatch = QUICK_TUNNEL_URL_REGEX.find(trimmed)?.value
            if (quickMatch != null) {
                return quickMatch.trimEnd('/')
            }

            if (isNamedTunnel) {
                val lower = trimmed.lowercase()
                val registered = lower.contains("registered tunnel connection") ||
                    (lower.contains("connection ") && lower.contains(" registered"))
                if (registered) {
                    val cleanHost = normalizeHostname(configuredHostname)
                    if (cleanHost.isNotBlank()) {
                        return "https://$cleanHost"
                    }
                    return "https://cloudflare-named-tunnel.local"
                }
            }

            return null
        }

        private fun isCloudflaredErrorLine(line: String): Boolean {
            val lower = line.lowercase()
            return lower.contains(" err ") ||
                lower.contains("error") ||
                lower.contains("failed to") ||
                lower.contains("unauthorized") ||
                lower.contains("invalid token") ||
                lower.contains("connection refused") ||
                lower.contains("lookup ")
        }

        private fun restrictToOwnerOnly(file: File) {
            runCatching {
                file.setReadable(false, false)
                file.setWritable(false, false)
                file.setExecutable(false, false)
                file.setReadable(true, true)
                file.setWritable(true, true)
            }
        }

        private fun defaultQuickTunnelProvisioner(okHttpClient: OkHttpClient): QuickTunnelProvisioner =
            QuickTunnelProvisioner {
                val req = Request.Builder()
                    .url(QUICK_TUNNEL_API_URL)
                    .header("Accept", "application/json")
                    .header("User-Agent", "cloudflared/2025.4.0")
                    .post("".toRequestBody("application/json".toMediaType()))
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: ${body.take(120)}")
                    }
                    parseQuickTunnelResponse(body)
                }
            }

        private fun defaultEdgeResolver(): CloudflareEdgeResolver = CloudflareEdgeResolver {
            val resolved = LinkedHashSet<String>()
            for (host in EDGE_DISCOVERY_HOSTS) {
                runCatching {
                    InetAddress.getAllByName(host)
                        .filterIsInstance<Inet4Address>()
                        .mapNotNull { it.hostAddress }
                        .forEach { resolved.add(it) }
                }
            }
            resolved.take(MAX_EDGE_FLAGS)
        }

        private fun defaultProcessLauncher(): CloudflareProcessLauncher = CloudflareProcessLauncher { args, env ->
            val pb = ProcessBuilder(args).redirectErrorStream(true)
            pb.environment().putAll(env)
            val realProcess = pb.start()
            object : ManagedProcess {
                override val inputStream: InputStream = realProcess.inputStream
                override val isAlive: Boolean get() = realProcess.isAlive
                override fun waitFor(): Int = realProcess.waitFor()
                override fun destroy() {
                    runCatching { realProcess.destroy() }
                    runCatching { realProcess.destroyForcibly() }
                }
            }
        }
    }
}
