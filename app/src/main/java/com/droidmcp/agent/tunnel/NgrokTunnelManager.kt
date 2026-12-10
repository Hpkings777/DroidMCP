package com.droidmcp.agent.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Minimal process abstraction for unit testing [NgrokTunnelManager]'s state machine & retry loop.
 */
interface ManagedProcess {
    val inputStream: InputStream
    val isAlive: Boolean
    fun waitFor(): Int
    fun destroy()
}

fun interface NgrokProcessLauncher {
    fun launch(args: List<String>, env: Map<String, String>): ManagedProcess
}

fun interface NgrokUrlPoller {
    fun poll(): Pair<String, Long>?
}

/**
 * Official Ngrok v3 outbound tunnel provider.
 *
 * ### Why `nativeLibraryDir/libngrok.so` is used (Android API 29+ W^X):
 * - On Android 10+ (API 29+), SELinux `execute_no_trans` / W^X policies prohibit `execve()` on files
 *   extracted into writable app data directories (`/data/data/.../files` or `cacheDir`).
 * - Official `ngrok-java` JNI fails on Android ART (`UnsatisfiedLinkError: Bad JNI version returned
 *   from JNI_OnLoad: JNI_VERSION_1_8` instead of `JNI_VERSION_1_6`) without custom Rust+NDK forks.
 * - Bundling the official ARM64 ngrok v3 binary as `jniLibs/arm64-v8a/libngrok.so` allows Android's
 *   PackageManager to extract it into the read-only executable `applicationInfo.nativeLibraryDir`.
 *
 * ### Android Go DNS Bypass:
 * - Static `linux-arm64` Go binaries read `/etc/resolv.conf` (absent on Android) and fall back to
 *   `[::1]:53: connection refused` when resolving `connect.ngrok-agent.com`.
 * - Before launching `libngrok.so`, we generate an owner-only `cacheDir/ngrok/ngrok_android.yml`
 *   with `version: "2"` and `dns_resolver_ips` populated from Android's active `LinkProperties`
 *   IPv4 DNS servers + `1.1.1.1` / `8.8.8.8`, and pass it via `--config`.
 *
 * ### Secret handling:
 * - The Ngrok authtoken is NEVER passed on the command line (`argv` is readable via `/proc/<pid>/cmdline`)
 *   and NEVER written into `ngrok_android.yml`.
 * - Instead, it is injected strictly via the child process environment (`NGROK_AUTHTOKEN`), with
 *   `HOME` and `TMPDIR` sandboxed to `cacheDir`, and all stdout/error logs scrubbed before logging.
 */
@Singleton
class NgrokTunnelManager internal constructor(
    private val binaryFileProvider: () -> File,
    private val cacheDirProvider: () -> File,
    private val processLauncher: NgrokProcessLauncher,
    private val urlPoller: NgrokUrlPoller,
    private val dnsServersProvider: () -> List<String> = { DEFAULT_FALLBACK_DNS_IPS },
    private val logBuffer: TunnelLogBuffer = TunnelLogBuffer(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialBackoffMs: Long = TunnelBackoff.INITIAL_MS,
    private val maxBackoffMs: Long = TunnelBackoff.MAX_MS,
    private val pollInitialDelayMs: Long = 1_200L,
    private val pollIntervalMs: Long = 4_000L
) : TunnelProvider {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        logBuffer: TunnelLogBuffer
    ) : this(
        binaryFileProvider = { File(context.applicationInfo.nativeLibraryDir, "libngrok.so") },
        cacheDirProvider = { context.cacheDir },
        processLauncher = defaultProcessLauncher(),
        urlPoller = defaultUrlPoller(okHttpClient),
        dnsServersProvider = defaultDnsServersProvider(context),
        logBuffer = logBuffer
    )

    override val type: TunnelProviderType = TunnelProviderType.NGROK

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    @Volatile
    private var desiredRunning = false
    @Volatile
    private var activePort = 8765
    @Volatile
    private var activeAuthToken = ""
    @Volatile
    private var activeCustomDomain = ""

    private var process: ManagedProcess? = null
    private var supervisorJob: Job? = null

    fun getNgrokBinaryFile(): File = binaryFileProvider()

    fun isBinaryAvailable(): Boolean {
        val file = getNgrokBinaryFile()
        return file.exists() && file.canExecute()
    }

    override fun isAvailable(): Boolean = isBinaryAvailable()

    override fun start(config: TunnelLaunchConfig) {
        start(
            port = config.localPort,
            authToken = config.authToken,
            customDomain = config.customDomain
        )
    }

    fun start(port: Int, authToken: String, customDomain: String = "") {
        activePort = port
        activeAuthToken = authToken.trim()
        activeCustomDomain = customDomain.trim()

        if (!isBinaryAvailable()) {
            desiredRunning = false
            logBuffer.append(LOG_SOURCE, "libngrok.so missing or non-executable in nativeLibraryDir", isError = true)
            _state.value = TunnelState.BinaryMissing
            return
        }
        if (activeAuthToken.isBlank()) {
            desiredRunning = false
            val errMsg = "Configure your Ngrok Authtoken in Settings first."
            logBuffer.append(LOG_SOURCE, errMsg, isError = true)
            _state.value = TunnelState.Error(errMsg)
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
                val binary = getNgrokBinaryFile()
                if (!binary.exists() || !binary.canExecute()) {
                    logBuffer.append(LOG_SOURCE, "Binary unavailable: ${binary.absolutePath}", isError = true)
                    _state.value = TunnelState.BinaryMissing
                    return@launch
                }

                val secrets = listOf(activeAuthToken)
                val cacheDir = cacheDirProvider()
                val dnsIps = runCatching { dnsServersProvider() }.getOrDefault(DEFAULT_FALLBACK_DNS_IPS)
                val configFile = runCatching {
                    writeAndroidDnsConfigFile(cacheDir, dnsIps)
                }.onFailure { err ->
                    logBuffer.append(
                        LOG_SOURCE,
                        "Failed writing ngrok_android.yml: ${err.message}",
                        secretsToRedact = secrets,
                        isError = true
                    )
                }.getOrNull()

                logBuffer.append(
                    LOG_SOURCE,
                    "Launching libngrok.so for :$activePort (dns_resolver_ips=${dnsIps.joinToString(",")})"
                )

                val args = buildCommandArgs(
                    binaryPath = binary.absolutePath,
                    port = activePort,
                    customDomain = activeCustomDomain,
                    configFilePath = configFile?.absolutePath.orEmpty()
                )
                val env = buildEnvironment(
                    cacheDirPath = cacheDir.absolutePath,
                    authToken = activeAuthToken
                )

                val proc = runCatching {
                    processLauncher.launch(args, env)
                }.getOrElse { err ->
                    val safeMsg = redactSecrets(err.message.orEmpty(), activeAuthToken)
                    logBuffer.append(LOG_SOURCE, "Launch failed: $safeMsg", secretsToRedact = secrets, isError = true)
                    _state.value = TunnelState.Error("Failed to launch libngrok.so: $safeMsg")
                    delay(backoffMs)
                    backoffMs = min(backoffMs * 2, maxBackoffMs)
                    continue
                }

                process = proc
                val lastErrorRef = AtomicReference<String?>(null)
                val lastOutputRef = AtomicReference<String?>(null)

                // Drain ALL merged stdout/stderr lines so pipes never stall and every failure is captured
                val logDrainJob = launch {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                            var line: String? = null
                            while (isActive && reader.readLine().also { line = it } != null) {
                                val text = redactSecrets(line.orEmpty(), activeAuthToken).trim()
                                if (text.isEmpty()) continue
                                val extractedErr = extractNgrokDiagnostic(text)
                                val isErrLine = extractedErr != null ||
                                    text.contains("\"lvl\":\"eror\"", ignoreCase = true) ||
                                    text.contains("\"lvl\":\"crit\"", ignoreCase = true) ||
                                    text.contains("ERR_NGROK", ignoreCase = true) ||
                                    text.contains("ERROR:", ignoreCase = true)

                                logBuffer.append(
                                    LOG_SOURCE,
                                    text,
                                    secretsToRedact = secrets,
                                    isError = isErrLine
                                )
                                lastOutputRef.set(text.take(160))
                                if (extractedErr != null) {
                                    lastErrorRef.set(extractedErr)
                                }
                            }
                        }
                    }
                }

                // Poll local Ngrok inspection API http://127.0.0.1:4040/api/tunnels
                val pollJob = launch {
                    delay(pollInitialDelayMs)
                    while (isActive && proc.isAlive) {
                        val polled = urlPoller.poll()
                        if (polled != null) {
                            backoffMs = initialBackoffMs
                            val currentOnline = _state.value as? TunnelState.Online
                            if (currentOnline?.publicUrl != polled.first) {
                                logBuffer.append(LOG_SOURCE, "Online at ${polled.first} (${polled.second}ms)")
                            }
                            _state.value = TunnelState.Online(
                                publicUrl = polled.first,
                                latencyMs = polled.second,
                                startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                            )
                        }
                        delay(pollIntervalMs)
                    }
                }

                val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
                pollJob.cancel()
                withTimeoutOrNull(150L) { logDrainJob.join() }
                logDrainJob.cancel()
                destroyProcess()

                if (!desiredRunning) break
                val retrySec = (backoffMs / 1000).coerceAtLeast(1)
                val detail = lastErrorRef.get() ?: lastOutputRef.get()
                val errMessage = formatExitError(exitCode, detail, retrySec)
                logBuffer.append(LOG_SOURCE, errMessage, secretsToRedact = secrets, isError = true)
                _state.value = TunnelState.Error(errMessage)
                delay(backoffMs)
                backoffMs = min(backoffMs * 2, maxBackoffMs)
            }
        }
    }

    private fun destroyProcess() {
        runCatching { process?.destroy() }
        process = null
    }

    companion object {
        private const val LOG_SOURCE = "Ngrok"
        private const val NGROK_API_URL = "http://127.0.0.1:4040/api/tunnels"
        const val ENV_NGROK_AUTHTOKEN = "NGROK_AUTHTOKEN"
        const val ANDROID_CONFIG_FILENAME = "ngrok_android.yml"
        val DEFAULT_FALLBACK_DNS_IPS = listOf("1.1.1.1", "8.8.8.8")
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Writes an owner-only Ngrok v2 config containing ONLY `dns_resolver_ips` (never `authtoken`)
         * so Go's static DNS resolver bypasses missing `/etc/resolv.conf` (`[::1]:53`) on Android.
         */
        fun writeAndroidDnsConfigFile(cacheDir: File, dnsIps: List<String>): File {
            val ngrokDir = File(cacheDir, "ngrok").apply { mkdirs() }
            val resolvedIps = buildList {
                dnsIps.forEach { raw ->
                    val ip = raw.trim()
                    if (isValidIpv4(ip) && !ip.startsWith("127.") && ip !in this) {
                        add(ip)
                    }
                }
                DEFAULT_FALLBACK_DNS_IPS.forEach { fallback ->
                    if (fallback !in this) add(fallback)
                }
            }
            val yaml = buildString {
                appendLine("version: \"2\"")
                appendLine("dns_resolver_ips:")
                resolvedIps.forEach { ip ->
                    appendLine("  - \"$ip\"")
                }
            }
            val configFile = File(ngrokDir, ANDROID_CONFIG_FILENAME)
            configFile.writeText(yaml, Charsets.UTF_8)
            runCatching {
                configFile.setReadable(false, false)
                configFile.setWritable(false, false)
                configFile.setExecutable(false, false)
                configFile.setReadable(true, true)
                configFile.setWritable(true, true)
            }
            return configFile
        }

        /**
         * Builds the ngrok CLI argv list. Intentionally excludes `--authtoken` so secrets never
         * leak into `/proc/<pid>/cmdline` or crash reports.
         */
        fun buildCommandArgs(
            binaryPath: String,
            port: Int,
            customDomain: String = "",
            configFilePath: String = ""
        ): List<String> = buildList {
            add(binaryPath)
            add("http")
            add(port.toString())
            add("--log=stdout")
            add("--log-format=json")
            val cleanConfig = configFilePath.trim()
            if (cleanConfig.isNotBlank()) {
                add("--config")
                add(cleanConfig)
            }
            val cleanDomain = customDomain.trim()
            if (cleanDomain.isNotBlank()) {
                add("--domain")
                add(cleanDomain)
            }
        }

        /**
         * Builds the sandboxed environment map for ngrok, injecting `NGROK_AUTHTOKEN` via env
         * alongside `HOME` and `TMPDIR` confined to the app cache directory.
         */
        fun buildEnvironment(
            cacheDirPath: String,
            authToken: String
        ): Map<String, String> = buildMap {
            put("HOME", cacheDirPath)
            put("TMPDIR", cacheDirPath)
            val trimmed = authToken.trim()
            if (trimmed.isNotBlank()) {
                put(ENV_NGROK_AUTHTOKEN, trimmed)
            }
        }

        fun redactSecrets(text: String, secret: String): String {
            if (secret.isBlank() || text.isBlank()) return text
            return text.replace(secret, "[REDACTED]")
        }

        /**
         * Extracts high-signal failure descriptions from Ngrok JSON log lines (`err`/`msg`/`lvl`)
         * or plain-text CLI error lines (e.g. `ERR_NGROK_105`, DNS lookup failures, invalid config).
         */
        internal fun extractNgrokDiagnostic(line: String): String? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null

            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
                if (obj != null) {
                    val lvl = obj["lvl"]?.jsonPrimitive?.content.orEmpty().lowercase()
                    val err = obj["err"]?.jsonPrimitive?.content?.trim().orEmpty()
                    val msg = obj["msg"]?.jsonPrimitive?.content?.trim().orEmpty()
                    if (err.isNotBlank() && err != "<nil>") {
                        return (if (msg.isNotBlank()) "$msg: $err" else err).take(160)
                    }
                    if ((lvl == "eror" || lvl == "error" || lvl == "crit") && msg.isNotBlank()) {
                        return msg.take(160)
                    }
                    return null
                }
            }

            val lower = trimmed.lowercase()
            val isDiagnostic = lower.contains("err_ngrok") ||
                lower.contains("error") ||
                lower.contains("failed") ||
                lower.contains("lookup ") ||
                lower.contains("connection refused") ||
                lower.contains("permission denied") ||
                lower.contains("cannot execute") ||
                lower.contains("invalid") ||
                lower.contains("usage:")
            return if (isDiagnostic) trimmed.take(160) else null
        }

        internal fun formatExitError(exitCode: Int, detail: String?, retrySec: Long): String {
            val cleanDetail = detail?.trim().orEmpty()
            return when {
                cleanDetail.contains("[::1]:53") || cleanDetail.contains("lookup ", ignoreCase = true) ->
                    "Ngrok DNS error: $cleanDetail. Retrying in ${retrySec}s..."
                cleanDetail.isNotBlank() ->
                    "Ngrok exited (code=$exitCode): $cleanDetail. Retrying in ${retrySec}s..."
                else ->
                    "Ngrok exited (code=$exitCode). Retrying in ${retrySec}s..."
            }
        }

        private fun isValidIpv4(ip: String): Boolean {
            val parts = ip.split('.')
            if (parts.size != 4) return false
            return parts.all { part ->
                val num = part.toIntOrNull()
                num != null && num in 0..255
            }
        }

        private fun defaultDnsServersProvider(context: Context): () -> List<String> = {
            val resolved = mutableListOf<String>()
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val linkProps = cm?.activeNetwork?.let { cm.getLinkProperties(it) }
                linkProps?.dnsServers?.forEach { addr ->
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        addr.hostAddress?.let { ip ->
                            if (ip !in resolved) resolved.add(ip)
                        }
                    }
                }
            }
            DEFAULT_FALLBACK_DNS_IPS.forEach { fallback ->
                if (fallback !in resolved) resolved.add(fallback)
            }
            resolved
        }

        private fun defaultProcessLauncher(): NgrokProcessLauncher = NgrokProcessLauncher { args, env ->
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

        private fun defaultUrlPoller(okHttpClient: OkHttpClient): NgrokUrlPoller = NgrokUrlPoller {
            runCatching {
                val start = SystemClock.elapsedRealtime()
                val req = Request.Builder()
                    .url(NGROK_API_URL)
                    .get()
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@NgrokUrlPoller null
                    val latency = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
                    val body = resp.body?.string().orEmpty()
                    val root = json.parseToJsonElement(body).jsonObject
                    val tunnels = root["tunnels"]?.jsonArray ?: return@NgrokUrlPoller null
                    val httpsUrl = tunnels.firstNotNullOfOrNull { item ->
                        val url = item.jsonObject["public_url"]?.jsonPrimitive?.content
                        url?.takeIf { it.startsWith("https://") }
                    } ?: tunnels.firstOrNull()?.jsonObject?.get("public_url")?.jsonPrimitive?.content
                    if (httpsUrl != null) httpsUrl to latency else null
                }
            }.getOrNull()
        }
    }
}
