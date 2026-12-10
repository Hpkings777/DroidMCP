package com.droidmcp.agent.tunnel

import android.content.Context
import android.os.SystemClock
import android.util.Log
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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

fun interface CloudflareProcessLauncher {
    fun launch(args: List<String>, env: Map<String, String>): ManagedProcess
}

/**
 * Cloudflare Tunnel (`cloudflared`) outbound provider using the Android API 29+ W^X-compliant
 * `applicationInfo.nativeLibraryDir/libcloudflared.so` execution pattern.
 *
 * Supports two modes seamlessly:
 * 1. **Zero-Account Quick Tunnel** (default when [TunnelLaunchConfig.authToken] is blank):
 *    Runs `libcloudflared.so tunnel --no-autoupdate --url http://127.0.0.1:<port>` and parses the
 *    assigned `https://<random>.trycloudflare.com` URL from stdout/stderr.
 * 2. **Named Tunnel** (when an optional Cloudflare Tunnel Token is configured):
 *    Runs `libcloudflared.so tunnel --no-autoupdate run` with the secret token passed **strictly
 *    via the `TUNNEL_TOKEN` environment variable** (never in argv), honoring static subdomains
 *    and Cloudflare Access policies.
 */
@Singleton
class CloudflareTunnelProvider internal constructor(
    private val binaryFileProvider: () -> File,
    private val cacheDirProvider: () -> File,
    private val processLauncher: CloudflareProcessLauncher,
    private val okHttpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialBackoffMs: Long = TunnelBackoff.INITIAL_MS,
    private val maxBackoffMs: Long = TunnelBackoff.MAX_MS,
    private val latencyProbeIntervalMs: Long = 15_000L
) : TunnelProvider {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient
    ) : this(
        binaryFileProvider = { File(context.applicationInfo.nativeLibraryDir, BINARY_NAME) },
        cacheDirProvider = { context.cacheDir },
        processLauncher = defaultProcessLauncher(),
        okHttpClient = okHttpClient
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
                val args = buildCommandArgs(
                    binaryPath = binary.absolutePath,
                    port = activePort,
                    namedTunnel = isNamedTunnel
                )
                val env = buildEnvironment(
                    cacheDirPath = cacheDirProvider().absolutePath,
                    tunnelToken = activeTunnelToken
                )

                val proc = runCatching {
                    processLauncher.launch(args, env)
                }.getOrElse { err ->
                    val safeMsg = redactSecrets(err.message.orEmpty(), activeTunnelToken)
                    _state.value = TunnelState.Error("Failed to launch $BINARY_NAME: $safeMsg")
                    delay(backoffMs)
                    backoffMs = min(backoffMs * 2L, maxBackoffMs)
                    continue
                }

                process = proc
                val resolvedUrlRef = AtomicReference<String?>(null)
                val lastErrorRef = AtomicReference<String?>(null)
                val probeJobRef = AtomicReference<Job?>(null)

                val drainJob = launch {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                            var line: String? = null
                            while (isActive && reader.readLine().also { line = it } != null) {
                                val safeLine = redactSecrets(line.orEmpty(), activeTunnelToken)
                                val detectedUrl = parseTunnelUrlFromLine(
                                    line = safeLine,
                                    configuredHostname = activeHostname,
                                    isNamedTunnel = isNamedTunnel
                                )
                                if (detectedUrl != null && resolvedUrlRef.getAndSet(detectedUrl) != detectedUrl) {
                                    backoffMs = initialBackoffMs
                                    val currentOnline = _state.value as? TunnelState.Online
                                    _state.value = TunnelState.Online(
                                        publicUrl = detectedUrl,
                                        latencyMs = currentOnline?.latencyMs ?: 0L,
                                        startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                                    )
                                    probeJobRef.getAndSet(
                                        launch {
                                            while (isActive && desiredRunning && proc.isAlive) {
                                                val rtt = probeTunnelHealthLatency(detectedUrl)
                                                if (rtt != null) {
                                                    val cur = _state.value as? TunnelState.Online
                                                    if (cur != null && cur.publicUrl == detectedUrl) {
                                                        _state.value = cur.copy(latencyMs = rtt)
                                                    }
                                                }
                                                delay(latencyProbeIntervalMs)
                                            }
                                        }
                                    )?.cancel()
                                } else if (isCloudflaredErrorLine(safeLine)) {
                                    lastErrorRef.set(safeLine.trim().take(140))
                                    runCatching { Log.w(TAG, "cloudflared: $safeLine") }
                                }
                            }
                        }
                    }
                }

                val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
                probeJobRef.getAndSet(null)?.cancel()
                drainJob.cancel()
                destroyProcess()

                if (!desiredRunning) break
                val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                val diag = lastErrorRef.get()
                _state.value = TunnelState.Error(
                    if (!diag.isNullOrBlank()) {
                        "Cloudflare: $diag. Retrying in ${retrySec}s..."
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
        private const val TAG = "CloudflareTunnel"
        const val BINARY_NAME = "libcloudflared.so"
        const val ENV_TUNNEL_TOKEN = "TUNNEL_TOKEN"

        private val QUICK_TUNNEL_URL_REGEX = Regex(
            """https://[a-zA-Z0-9][a-zA-Z0-9.-]*\.trycloudflare\.com(?::\d+)?""",
            RegexOption.IGNORE_CASE
        )

        /**
         * Builds the `cloudflared` CLI argv list.
         * Intentionally NEVER places `--token` on the command line so secrets cannot leak into
         * `/proc/<pid>/cmdline`; Named Tunnel tokens are passed via [ENV_TUNNEL_TOKEN].
         */
        fun buildCommandArgs(
            binaryPath: String,
            port: Int,
            namedTunnel: Boolean
        ): List<String> = buildList {
            add(binaryPath)
            add("tunnel")
            add("--no-autoupdate")
            if (namedTunnel) {
                add("run")
            } else {
                add("--url")
                add("http://127.0.0.1:$port")
            }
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

        /**
         * Extracts the Quick Tunnel (`trycloudflare.com` HTTPS) URL or detects a registered
         * Named Tunnel connection (mapping to the user's configured static hostname).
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
                lower.contains("invalid token")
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
