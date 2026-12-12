package com.droidmcp.agent.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.os.Process as AndroidOsProcess
import android.os.SystemClock
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Minimal process abstraction for unit testing [NgrokTunnelManager]'s state machine, graceful
 * SIGTERM -> SIGKILL teardown, PID tracking, and retry discipline.
 */
interface ManagedProcess {
    val inputStream: InputStream
    val isAlive: Boolean
    val pid: Long? get() = null
    fun waitFor(): Int
    fun waitFor(timeoutMs: Long): Boolean {
        if (!isAlive) return true
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        while (isAlive && System.nanoTime() < deadline) {
            runCatching { Thread.sleep(10L) }
        }
        return !isAlive
    }

    /** Sends graceful SIGTERM so ngrok can deregister its cloud edge endpoint cleanly. */
    fun destroy()

    /** Escalates to SIGKILL only when the process fails to exit after SIGTERM timeout. */
    fun destroyForcibly() {
        destroy()
    }
}

fun interface NgrokProcessLauncher {
    fun launch(args: List<String>, env: Map<String, String>): ManagedProcess
}

fun interface NgrokUrlPoller {
    fun poll(): Pair<String, Long>?
}

fun interface NgrokDynamicUrlPoller {
    fun poll(apiUrl: String): Pair<String, Long>?
}

fun interface NgrokOrphanSweeper {
    suspend fun sweep(cacheDir: File, excludePid: Long?)
}

enum class NgrokErrorKind {
    POOLING_UNSUPPORTED,
    ENDPOINT_CONFLICT,
    PERMANENT_CONFIG,
    TRANSIENT
}

data class NgrokErrorClassification(
    val kind: NgrokErrorKind,
    val code: String?,
    val detail: String
)

/**
 * Official Ngrok v3 outbound tunnel provider with production Android hardening:
 *
 * - **Graceful teardown (`SIGTERM` -> wait -> `SIGKILL`)**: Gives `libngrok.so` up to 1.8s to
 *   cleanly close its cloud edge session so restarts never leave ghost endpoints (`ERR_NGROK_6030`
 *   / `ERR_NGROK_334`).
 * - **Serialized lifecycle & orphan PID sweeping**: All starts, stops, and network reconnects are
 *   serialized through a [Mutex] with monotonic generation guards, cancelling and joining prior
 *   supervisors and sweeping any orphaned `libngrok.so` process belonging to this app UID before
 *   spawning a new tunnel.
 * - **Direct JSON log parsing + dynamic local `web_addr`**: Extracts `started tunnel` URLs and
 *   `starting web service` addresses directly from `--log=stdout --log-format=json` instead of
 *   relying solely on hardcoded `127.0.0.1:4040`.
 * - **Smart Endpoint Pooling & Error Classification**: Supports optional `--pooling-enabled` with
 *   automatic fallback on `ERR_NGROK_18019`, cooldown + actionable `dashboard.ngrok.com/endpoints`
 *   messaging on `ERR_NGROK_6030`/`ERR_NGROK_334`, immediate stop on permanent config errors
 *   (`ERR_NGROK_105`/`ERR_NGROK_108`), and jittered exponential backoff for transient drops.
 * - **Android Go DNS Bypass & Network Transition Resilience**: Writes owner-only
 *   `cacheDir/ngrok/ngrok_android.yml` with `dns_resolver_ips` (never `authtoken`) and refreshes
 *   DNS + probes/recycles sessions cleanly on Wi-Fi <-> Cellular transitions.
 */
@Singleton
class NgrokTunnelManager internal constructor(
    private val binaryFileProvider: () -> File,
    private val cacheDirProvider: () -> File,
    private val processLauncher: NgrokProcessLauncher,
    private val urlPoller: NgrokUrlPoller,
    private val dynamicUrlPoller: NgrokDynamicUrlPoller? = null,
    private val dnsServersProvider: () -> List<String> = { DEFAULT_FALLBACK_DNS_IPS },
    private val orphanSweeper: NgrokOrphanSweeper? = null,
    private val logBuffer: TunnelLogBuffer = TunnelLogBuffer(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialBackoffMs: Long = TunnelBackoff.INITIAL_MS,
    private val maxBackoffMs: Long = TunnelBackoff.MAX_MS,
    private val pollInitialDelayMs: Long = 1_200L,
    private val pollIntervalMs: Long = 4_000L,
    private val onlinePollIntervalMs: Long = DEFAULT_ONLINE_POLL_INTERVAL_MS,
    private val connectTimeoutWatchdogMs: Long = DEFAULT_CONNECT_TIMEOUT_WATCHDOG_MS,
    private val gracefulShutdownTimeoutMs: Long = DEFAULT_GRACEFUL_SHUTDOWN_TIMEOUT_MS,
    private val conflictCooldownMs: Long = DEFAULT_CONFLICT_COOLDOWN_MS,
    private val maxConflictRetries: Int = DEFAULT_MAX_CONFLICT_RETRIES,
    private val jitterFactor: Double = 0.20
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
        dynamicUrlPoller = defaultDynamicUrlPoller(okHttpClient),
        dnsServersProvider = defaultDnsServersProvider(context),
        orphanSweeper = defaultOrphanSweeper(logBuffer, DEFAULT_GRACEFUL_SHUTDOWN_TIMEOUT_MS),
        logBuffer = logBuffer
    )

    override val type: TunnelProviderType = TunnelProviderType.NGROK

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lifecycleMutex = Mutex()
    private val lifecycleGeneration = AtomicLong(0L)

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
    @Volatile
    private var activePoolingEnabled = false
    @Volatile
    private var lastDnsIps: List<String> = emptyList()

    private val activeApiUrlRef = AtomicReference(DEFAULT_NGROK_API_URL)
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
            customDomain = config.customDomain,
            poolingEnabled = config.poolingEnabled
        )
    }

    fun start(
        port: Int,
        authToken: String,
        customDomain: String = "",
        poolingEnabled: Boolean = false
    ) {
        activePort = port
        activeAuthToken = authToken.trim()
        activeCustomDomain = sanitizeCustomDomain(customDomain)
        activePoolingEnabled = poolingEnabled

        if (!isBinaryAvailable()) {
            desiredRunning = false
            lifecycleGeneration.incrementAndGet()
            logBuffer.append(LOG_SOURCE, "libngrok.so missing or non-executable in nativeLibraryDir", isError = true)
            _state.value = TunnelState.BinaryMissing
            scope.launch { lifecycleMutex.withLock { stopSupervisorLocked() } }
            return
        }
        if (activeAuthToken.isBlank()) {
            desiredRunning = false
            lifecycleGeneration.incrementAndGet()
            val errMsg = "Configure your Ngrok Authtoken in System → Server & Tunnel Config first."
            logBuffer.append(LOG_SOURCE, errMsg, isError = true)
            _state.value = TunnelState.Error(errMsg)
            scope.launch { lifecycleMutex.withLock { stopSupervisorLocked() } }
            return
        }

        desiredRunning = true
        val gen = lifecycleGeneration.incrementAndGet()
        scope.launch {
            restartTunnelLoopSerialized(gen)
        }
    }

    override fun stop() {
        desiredRunning = false
        lifecycleGeneration.incrementAndGet()
        _state.value = TunnelState.Disconnected
        scope.launch {
            lifecycleMutex.withLock {
                stopSupervisorLocked()
            }
        }
    }

    /**
     * Deterministic suspend teardown used by tests or callers that need to await graceful exit.
     */
    internal suspend fun stopAndAwait() {
        desiredRunning = false
        lifecycleGeneration.incrementAndGet()
        _state.value = TunnelState.Disconnected
        lifecycleMutex.withLock {
            stopSupervisorLocked()
        }
    }

    internal fun reconnectIfNeeded() {
        if (desiredRunning && _state.value !is TunnelState.Online) {
            val gen = lifecycleGeneration.incrementAndGet()
            scope.launch {
                restartTunnelLoopSerialized(gen)
            }
        }
    }

    /**
     * Handles Android network switches (Wi-Fi <-> Cellular, link loss, or DNS change).
     * Even if [_state] currently claims [TunnelState.Online], refreshes `dns_resolver_ips` and
     * verifies/recycles the session so stale sockets or old carrier DNS never hang silently.
     */
    internal fun onNetworkChanged(networkLost: Boolean = false) {
        if (!desiredRunning) return
        scope.launch {
            val currentDns = runCatching { dnsServersProvider() }.getOrDefault(DEFAULT_FALLBACK_DNS_IPS)
            val dnsChanged = lastDnsIps.isNotEmpty() && currentDns != lastDnsIps
            val currentState = _state.value

            if (currentState !is TunnelState.Online) {
                logBuffer.append(LOG_SOURCE, "Network transition while ${currentState::class.simpleName}; reconnecting cleanly")
                val gen = lifecycleGeneration.incrementAndGet()
                restartTunnelLoopSerialized(gen)
                return@launch
            }

            // Refresh ngrok_android.yml with updated DNS resolver IPs
            val cacheDir = cacheDirProvider()
            runCatching { writeAndroidDnsConfigFile(cacheDir, currentDns) }

            val apiHealthy = runCatching { pollActiveApi(activeApiUrlRef.get()) != null }.getOrDefault(false)
            if (networkLost || dnsChanged || !apiHealthy) {
                val reason = when {
                    networkLost -> "active network lost"
                    dnsChanged -> "DNS resolvers changed (${currentDns.joinToString(",")})"
                    else -> "local ngrok inspection API health check failed"
                }
                logBuffer.append(LOG_SOURCE, "Network transition ($reason); restarting Ngrok session cleanly")
                val gen = lifecycleGeneration.incrementAndGet()
                restartTunnelLoopSerialized(gen)
            }
        }
    }

    private suspend fun restartTunnelLoopSerialized(targetGen: Long) {
        lifecycleMutex.withLock {
            if (lifecycleGeneration.get() != targetGen || !desiredRunning) {
                return
            }
            stopSupervisorLocked()
            if (lifecycleGeneration.get() != targetGen || !desiredRunning) {
                return
            }
            supervisorJob = launchSupervisorLoop(targetGen)
        }
    }

    private suspend fun stopSupervisorLocked() {
        val jobToStop = supervisorJob
        supervisorJob = null
        val procToStop = process
        process = null

        jobToStop?.cancel()
        if (procToStop != null) {
            terminateProcessGracefully(procToStop)
        }
        deletePidFile(cacheDirProvider())
        jobToStop?.join()
    }

    private fun launchSupervisorLoop(myGen: Long): Job = scope.launch {
        var backoffMs = initialBackoffMs
        var runtimePoolingEnabled = activePoolingEnabled
        var consecutiveConflictCount = 0

        while (isActive && desiredRunning && lifecycleGeneration.get() == myGen) {
            emitStateIfCurrent(myGen, TunnelState.Connecting)
            val binary = getNgrokBinaryFile()
            if (!binary.exists() || !binary.canExecute()) {
                logBuffer.append(LOG_SOURCE, "Binary unavailable: ${binary.absolutePath}", isError = true)
                emitStateIfCurrent(myGen, TunnelState.BinaryMissing)
                return@launch
            }

            val secrets = listOf(activeAuthToken)
            val cacheDir = cacheDirProvider()

            // Sweep any orphaned libngrok.so left behind by crashes, APK updates, or killed services
            runCatching {
                orphanSweeper?.sweep(cacheDir, null)
            }.onFailure { err ->
                logBuffer.append(LOG_SOURCE, "Orphan sweep warning: ${err.message}")
            }

            if (!isActive || !desiredRunning || lifecycleGeneration.get() != myGen) break

            val dnsIps = runCatching { dnsServersProvider() }.getOrDefault(DEFAULT_FALLBACK_DNS_IPS)
            lastDnsIps = dnsIps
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
                "Launching libngrok.so for :$activePort " +
                    "(pooling=$runtimePoolingEnabled, dns=${dnsIps.joinToString(",")})"
            )

            val args = buildCommandArgs(
                binaryPath = binary.absolutePath,
                port = activePort,
                customDomain = activeCustomDomain,
                configFilePath = configFile?.absolutePath.orEmpty(),
                poolingEnabled = runtimePoolingEnabled
            )
            val env = buildEnvironment(
                cacheDirPath = cacheDir.absolutePath,
                authToken = activeAuthToken
            )

            val launchStartedElapsed = SystemClock.elapsedRealtime()
            val proc = runCatching {
                processLauncher.launch(args, env)
            }.getOrElse { err ->
                val safeMsg = redactSecrets(err.message.orEmpty(), activeAuthToken)
                logBuffer.append(LOG_SOURCE, "Launch failed: $safeMsg", secretsToRedact = secrets, isError = true)
                emitStateIfCurrent(myGen, TunnelState.Error("Failed to launch libngrok.so: $safeMsg"))
                delay(computeJitteredDelay(backoffMs))
                backoffMs = min(backoffMs * 2, maxBackoffMs)
                continue
            }

            process = proc
            proc.pid?.let { writePidFile(cacheDir, it) }
            activeApiUrlRef.set(DEFAULT_NGROK_API_URL)

            val lastErrorRef = AtomicReference<String?>(null)
            val lastErrorCodeRef = AtomicReference<String?>(null)
            val lastOutputRef = AtomicReference<String?>(null)
            val onlineViaLogs = AtomicBoolean(false)
            val everConfirmedViaApi = AtomicBoolean(false)
            val watchdogTripped = AtomicBoolean(false)

            // Drain ALL merged stdout/stderr JSON lines: extract public URL, dynamic web_addr & live errors immediately
            val logDrainJob = launch {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        var line: String? = null
                        while (isActive && reader.readLine().also { line = it } != null) {
                            val text = redactSecrets(line.orEmpty(), activeAuthToken).trim()
                            if (text.isEmpty()) continue

                            // 1. Dynamic local web service address (e.g. 127.0.0.1:4040 or 127.0.0.1:4041)
                            parseWebServiceApiUrl(text)?.let { detectedApiUrl ->
                                if (activeApiUrlRef.getAndSet(detectedApiUrl) != detectedApiUrl) {
                                    logBuffer.append(LOG_SOURCE, "Detected local ngrok API at $detectedApiUrl")
                                }
                            }

                            // 2. Direct JSON 'started tunnel' URL detection (no :4040 dependency!)
                            parseStartedTunnelUrl(text)?.let { publicUrl ->
                                backoffMs = initialBackoffMs
                                consecutiveConflictCount = 0
                                onlineViaLogs.set(true)
                                val latencyMs = (SystemClock.elapsedRealtime() - launchStartedElapsed).coerceIn(1L, 30_000L)
                                val currentOnline = _state.value as? TunnelState.Online
                                if (currentOnline?.publicUrl != publicUrl) {
                                    logBuffer.append(LOG_SOURCE, "Online (JSON log) at $publicUrl (${latencyMs}ms)")
                                }
                                emitStateIfCurrent(
                                    myGen,
                                    TunnelState.Online(
                                        publicUrl = publicUrl,
                                        latencyMs = currentOnline?.latencyMs ?: latencyMs,
                                        startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                                    )
                                )
                            }

                            // 3. Filter routine /api/tunnels & /api/status poll noise from TunnelLogBuffer
                            if (isRoutineLocalApiLogLine(text)) {
                                continue
                            }

                            // 4. Error / diagnostic extraction
                            val extractedErr = extractNgrokDiagnostic(text)
                            val extractedCode = extractNgrokErrorCode(extractedErr ?: text)
                            val isErrLine = extractedErr != null ||
                                extractedCode != null ||
                                text.contains("\"lvl\":\"eror\"", ignoreCase = true) ||
                                text.contains("\"lvl\":\"crit\"", ignoreCase = true) ||
                                text.contains("ERROR:", ignoreCase = true)

                            logBuffer.append(
                                LOG_SOURCE,
                                text,
                                secretsToRedact = secrets,
                                isError = isErrLine
                            )
                            lastOutputRef.set(text.take(180))
                            if (extractedCode != null) {
                                lastErrorCodeRef.set(extractedCode)
                            }
                            if (extractedErr != null) {
                                lastErrorRef.set(extractedErr)
                            }

                            // 5. Live session reconnect failures while libngrok.so stays alive (prevent stuck orange Connecting)
                            val liveSessionErr = extractLiveSessionReconnectError(text)
                            if (liveSessionErr != null && _state.value !is TunnelState.Online) {
                                emitStateIfCurrent(myGen, TunnelState.Error(liveSessionErr))
                            }
                        }
                    }
                }
            }

            // Connect-timeout watchdog: if libngrok.so stays stuck without coming Online, recycle cleanly
            val connectWatchdogJob = launch {
                if (connectTimeoutWatchdogMs <= 0L) return@launch
                delay(connectTimeoutWatchdogMs)
                if (isActive && proc.isAlive && lifecycleGeneration.get() == myGen && _state.value !is TunnelState.Online) {
                    watchdogTripped.set(true)
                    val sec = (connectTimeoutWatchdogMs / 1000L).coerceAtLeast(1L)
                    val msg = "Ngrok connect watchdog (${sec}s) elapsed without an active tunnel; refreshing DNS and restarting..."
                    logBuffer.append(LOG_SOURCE, msg, isError = true)
                    emitStateIfCurrent(myGen, TunnelState.Error(msg))
                    terminateProcessGracefully(proc)
                }
            }

            // Poll detected local Ngrok inspection API (fallback URL source + latency / liveness check)
            val pollJob = launch {
                delay(pollInitialDelayMs)
                while (isActive && proc.isAlive && lifecycleGeneration.get() == myGen) {
                    val polled = pollActiveApi(activeApiUrlRef.get())
                    if (polled != null) {
                        everConfirmedViaApi.set(true)
                        backoffMs = initialBackoffMs
                        consecutiveConflictCount = 0
                        val currentOnline = _state.value as? TunnelState.Online
                        if (currentOnline?.publicUrl != polled.first) {
                            logBuffer.append(LOG_SOURCE, "Online at ${polled.first} (${polled.second}ms)")
                        }
                        emitStateIfCurrent(
                            myGen,
                            TunnelState.Online(
                                publicUrl = polled.first,
                                latencyMs = polled.second,
                                startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                            )
                        )
                        delay(onlinePollIntervalMs)
                    } else {
                        if (_state.value is TunnelState.Online && everConfirmedViaApi.get()) {
                            logBuffer.append(
                                LOG_SOURCE,
                                "Local ngrok API reported no active tunnel; downgrading from Online to Connecting",
                                isError = true
                            )
                            emitStateIfCurrent(myGen, TunnelState.Connecting)
                        }
                        val nextDelay = if (_state.value is TunnelState.Online) onlinePollIntervalMs else pollIntervalMs
                        delay(nextDelay)
                    }
                }
            }

            val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
            connectWatchdogJob.cancel()
            pollJob.cancel()
            withTimeoutOrNull(250L) { logDrainJob.join() }
            logDrainJob.cancel()

            if (process === proc) {
                terminateProcessGracefully(proc)
                process = null
            }
            deletePidFile(cacheDir)

            if (!isActive || !desiredRunning || lifecycleGeneration.get() != myGen) break

            if (watchdogTripped.get()) {
                delay(250L)
                continue
            }

            val rawDetail = lastErrorRef.get() ?: lastOutputRef.get().orEmpty()
            val classification = classifyNgrokError(
                detail = rawDetail,
                explicitCode = lastErrorCodeRef.get()
            )

            when (classification.kind) {
                NgrokErrorKind.POOLING_UNSUPPORTED -> {
                    if (runtimePoolingEnabled) {
                        runtimePoolingEnabled = false
                        val notice = "Endpoint pooling unsupported by plan (${classification.code ?: "ERR_NGROK_18019"}); " +
                            "retrying automatically without --pooling-enabled."
                        logBuffer.append(LOG_SOURCE, notice, secretsToRedact = secrets, isError = false)
                        delay(150L)
                        continue
                    }
                    // Already disabled; treat as permanent config error to avoid infinite loop
                    desiredRunning = false
                    val errMessage = formatPermanentError(classification)
                    logBuffer.append(LOG_SOURCE, errMessage, secretsToRedact = secrets, isError = true)
                    emitStateIfCurrent(myGen, TunnelState.Error(errMessage))
                    break
                }

                NgrokErrorKind.PERMANENT_CONFIG -> {
                    desiredRunning = false
                    val errMessage = formatPermanentError(classification)
                    logBuffer.append(LOG_SOURCE, errMessage, secretsToRedact = secrets, isError = true)
                    emitStateIfCurrent(myGen, TunnelState.Error(errMessage))
                    break
                }

                NgrokErrorKind.ENDPOINT_CONFLICT -> {
                    consecutiveConflictCount++
                    val code = classification.code ?: "ERR_NGROK_6030"
                    if (consecutiveConflictCount > maxConflictRetries) {
                        desiredRunning = false
                        val persistentMsg = "Endpoint conflict ($code): domain is still held by another active endpoint. " +
                            "Check dashboard.ngrok.com/endpoints to stop other agents/Cloud Endpoints, or enable Endpoint Pooling."
                        logBuffer.append(LOG_SOURCE, persistentMsg, secretsToRedact = secrets, isError = true)
                        emitStateIfCurrent(myGen, TunnelState.Error(persistentMsg))
                        break
                    }
                    val waitMs = maxOf(conflictCooldownMs, computeJitteredDelay(backoffMs))
                    val waitSec = (waitMs / 1000L).coerceAtLeast(1L)
                    val conflictMsg = "Endpoint conflict ($code): waiting ${waitSec}s for prior session to clear " +
                        "(attempt $consecutiveConflictCount/$maxConflictRetries). " +
                        "If persistent, check dashboard.ngrok.com/endpoints or enable Endpoint Pooling."
                    logBuffer.append(LOG_SOURCE, conflictMsg, secretsToRedact = secrets, isError = true)
                    emitStateIfCurrent(myGen, TunnelState.Error(conflictMsg))
                    delay(waitMs)
                    backoffMs = min(backoffMs * 2, maxBackoffMs)
                }

                NgrokErrorKind.TRANSIENT -> {
                    val waitMs = computeJitteredDelay(backoffMs)
                    val retrySec = (waitMs / 1000L).coerceAtLeast(1L)
                    val errMessage = formatExitError(exitCode, rawDetail.ifBlank { null }, retrySec)
                    logBuffer.append(LOG_SOURCE, errMessage, secretsToRedact = secrets, isError = true)
                    emitStateIfCurrent(myGen, TunnelState.Error(errMessage))
                    delay(waitMs)
                    backoffMs = min(backoffMs * 2, maxBackoffMs)
                }
            }
        }
    }

    private fun emitStateIfCurrent(myGen: Long, newState: TunnelState) {
        if (lifecycleGeneration.get() == myGen) {
            _state.value = newState
        }
    }

    private fun pollActiveApi(apiUrl: String): Pair<String, Long>? {
        val dynamic = dynamicUrlPoller
        return if (dynamic != null) {
            dynamic.poll(apiUrl)
        } else {
            urlPoller.poll()
        }
    }

    /**
     * Graceful shutdown: sends SIGTERM first, waits up to [gracefulShutdownTimeoutMs] for ngrok
     * to cleanly close its cloud edge session, and only escalates to SIGKILL if still alive.
     */
    internal fun terminateProcessGracefully(proc: ManagedProcess) {
        if (!proc.isAlive) return
        runCatching { proc.destroy() }
        val exitedCleanly = runCatching { proc.waitFor(gracefulShutdownTimeoutMs) }.getOrDefault(false)
        if (!exitedCleanly && proc.isAlive) {
            logBuffer.append(
                LOG_SOURCE,
                "libngrok.so still alive after SIGTERM (${gracefulShutdownTimeoutMs}ms); escalating to SIGKILL"
            )
            runCatching { proc.destroyForcibly() }
            runCatching { proc.waitFor(FORCE_KILL_WAIT_MS) }
        }
    }

    private fun computeJitteredDelay(baseMs: Long): Long {
        if (jitterFactor <= 0.0 || baseMs <= 50L) return baseMs.coerceAtLeast(1L)
        val delta = (baseMs * jitterFactor).roundToLong().coerceAtLeast(1L)
        val offset = Random.nextLong(-delta, delta + 1L)
        return (baseMs + offset).coerceIn(1L, maxBackoffMs)
    }

    companion object {
        private const val LOG_SOURCE = "Ngrok"
        const val DEFAULT_NGROK_API_URL = "http://127.0.0.1:4040/api/tunnels"
        const val ENV_NGROK_AUTHTOKEN = "NGROK_AUTHTOKEN"
        const val ANDROID_CONFIG_FILENAME = "ngrok_android.yml"
        const val PID_FILENAME = "ngrok.pid"
        const val DEFAULT_GRACEFUL_SHUTDOWN_TIMEOUT_MS = 1_800L
        const val FORCE_KILL_WAIT_MS = 400L
        const val DEFAULT_CONFLICT_COOLDOWN_MS = 6_000L
        const val DEFAULT_MAX_CONFLICT_RETRIES = 3
        const val DEFAULT_ONLINE_POLL_INTERVAL_MS = 18_000L
        const val DEFAULT_CONNECT_TIMEOUT_WATCHDOG_MS = 24_000L
        private const val POSIX_SIGTERM = 15

        val DEFAULT_FALLBACK_DNS_IPS = listOf("1.1.1.1", "8.8.8.8")
        private val json = Json { ignoreUnknownKeys = true }
        private val ERR_NGROK_REGEX = Regex("ERR_NGROK_\\d+", RegexOption.IGNORE_CASE)

        private val PERMANENT_ERROR_CODES = setOf(
            "ERR_NGROK_105", // Invalid authtoken
            "ERR_NGROK_106", // Authtoken format invalid
            "ERR_NGROK_107", // Authtoken revoked / account suspended
            "ERR_NGROK_108", // Simultaneous ngrok agent session limit reached
            "ERR_NGROK_121", // Agent version unsupported
            "ERR_NGROK_302", // Domain / feature requires paid plan
            "ERR_NGROK_320", // Invalid domain / subdomain
            "ERR_NGROK_323", // Domain not reserved on account
            "ERR_NGROK_15002", // Endpoint domain not bound / invalid
            "ERR_NGROK_15003" // Reserved domain mismatch
        )

        private val CONFLICT_ERROR_CODES = setOf(
            "ERR_NGROK_6030", // Multiple endpoints without pooling enabled
            "ERR_NGROK_334"   // Endpoint already online
        )

        private const val CODE_POOLING_UNSUPPORTED = "ERR_NGROK_18019"

        /**
         * Sanitizes a user-supplied custom domain by stripping schemes (`https://`, `http://`),
         * paths/query/fragments, whitespace, and trailing slashes/dots.
         */
        fun sanitizeCustomDomain(raw: String): String = SecureConfigStore.sanitizeDomainHost(raw)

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
                appendLine("crl_noverify: true")
                appendLine("update_check: false")
                appendLine("connect_timeout: 15s")
                appendLine("heartbeat_interval: 15s")
                appendLine("heartbeat_tolerance: 20s")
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

        internal fun pidFile(cacheDir: File): File = File(File(cacheDir, "ngrok"), PID_FILENAME)

        internal fun writePidFile(cacheDir: File, pid: Long) {
            runCatching {
                val file = pidFile(cacheDir)
                file.parentFile?.mkdirs()
                file.writeText(pid.toString(), Charsets.UTF_8)
            }
        }

        internal fun readPidFile(cacheDir: File): Long? {
            return runCatching {
                val file = pidFile(cacheDir)
                if (file.exists()) file.readText(Charsets.UTF_8).trim().toLongOrNull() else null
            }.getOrNull()
        }

        internal fun deletePidFile(cacheDir: File) {
            runCatching {
                val file = pidFile(cacheDir)
                if (file.exists()) file.delete()
            }
        }

        /**
         * Builds the ngrok CLI argv list. Intentionally excludes `--authtoken` so secrets never
         * leak into `/proc/<pid>/cmdline` or crash reports.
         */
        fun buildCommandArgs(
            binaryPath: String,
            port: Int,
            customDomain: String = "",
            configFilePath: String = "",
            poolingEnabled: Boolean = false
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
            val cleanDomain = sanitizeCustomDomain(customDomain)
            if (cleanDomain.isNotBlank()) {
                add("--domain")
                add(cleanDomain)
            }
            if (poolingEnabled) {
                add("--pooling-enabled")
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
         * Parses ngrok's `--log=stdout --log-format=json` `started tunnel` event and extracts the
         * public tunnel URL directly without depending on `127.0.0.1:4040`.
         */
        fun parseStartedTunnelUrl(line: String): String? {
            val trimmed = line.trim()
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
            val msg = obj["msg"]?.jsonPrimitive?.content.orEmpty()
            val url = obj["url"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (url.isBlank()) return null
            val isTunnelEvent = msg.equals("started tunnel", ignoreCase = true) ||
                obj["obj"]?.jsonPrimitive?.content.equals("tunnels", ignoreCase = true)
            if (!isTunnelEvent) return null
            if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                return null
            }
            return url.trimEnd('/')
        }

        /**
         * Parses ngrok's `starting web service` JSON event to discover the actual local inspection
         * API address (e.g. `127.0.0.1:4040` or `127.0.0.1:4041` if `:4040` was busy).
         */
        fun parseWebServiceApiUrl(line: String): String? {
            val trimmed = line.trim()
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
            val msg = obj["msg"]?.jsonPrimitive?.content.orEmpty()
            if (!msg.contains("starting web service", ignoreCase = true)) return null
            val addr = obj["addr"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (addr.isBlank()) return null
            val cleanAddr = addr.removePrefix("http://").removePrefix("https://").trimEnd('/')
            return "http://$cleanAddr/api/tunnels"
        }

        /**
         * Identifies routine `lvl=info` local API polling lines (`pg="/api/tunnels"` or `"/api/status"`
         * with `msg="start"`/`"end"`) so they don't flood [TunnelLogBuffer].
         */
        fun isRoutineLocalApiLogLine(line: String): Boolean {
            val trimmed = line.trim()
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return false
            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return false
            val lvl = obj["lvl"]?.jsonPrimitive?.content.orEmpty().lowercase()
            if (lvl != "info" && lvl != "dbug" && lvl != "debug") return false
            val pg = obj["pg"]?.jsonPrimitive?.content.orEmpty()
            val msg = obj["msg"]?.jsonPrimitive?.content.orEmpty().lowercase()
            val isLocalApiPath = pg.equals("/api/tunnels", ignoreCase = true) ||
                pg.equals("/api/status", ignoreCase = true)
            if (!isLocalApiPath) return false
            return msg == "start" || msg == "end" || msg.isBlank()
        }

        /**
         * Extracts actionable live session reconnect errors (`failed to reconnect session`,
         * `tunnels.session`, `csess`) emitted while `libngrok.so` stays alive retrying internally,
         * preventing the UI from staying stuck in an opaque Connecting state.
         */
        fun extractLiveSessionReconnectError(line: String): String? {
            val trimmed = line.trim()
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
            val lvl = obj["lvl"]?.jsonPrimitive?.content.orEmpty().lowercase()
            if (lvl != "eror" && lvl != "error" && lvl != "crit") return null
            val msg = obj["msg"]?.jsonPrimitive?.content?.trim().orEmpty()
            val err = obj["err"]?.jsonPrimitive?.content?.trim().orEmpty()
            val objField = obj["obj"]?.jsonPrimitive?.content?.trim().orEmpty().lowercase()
            val isSessionReconnect = msg.contains("failed to reconnect session", ignoreCase = true) ||
                objField == "tunnels.session" ||
                objField == "csess"
            if (!isSessionReconnect) return null
            val summary = when {
                err.isNotBlank() && err != "<nil>" && msg.isNotBlank() -> "$msg: $err"
                err.isNotBlank() && err != "<nil>" -> err
                msg.isNotBlank() -> msg
                else -> "Ngrok session reconnect failed"
            }
            return summary.take(200)
        }

        fun extractNgrokErrorCode(text: String?): String? {
            if (text.isNullOrBlank()) return null
            return ERR_NGROK_REGEX.find(text)?.value?.uppercase()
        }

        /**
         * Classifies Ngrok failures into permanent config errors, pooling-unsupported fallback,
         * endpoint conflicts (ERR_NGROK_6030 / ERR_NGROK_334), or transient network drops.
         */
        fun classifyNgrokError(detail: String, explicitCode: String? = null): NgrokErrorClassification {
            val clean = detail.trim()
            val code = (explicitCode ?: extractNgrokErrorCode(clean))?.uppercase()
            val lower = clean.lowercase()

            return when {
                code == CODE_POOLING_UNSUPPORTED ||
                    (lower.contains("pooling") && (lower.contains("not allowed") || lower.contains("upgrade") || lower.contains("not enabled on your account"))) -> {
                    NgrokErrorClassification(NgrokErrorKind.POOLING_UNSUPPORTED, code ?: CODE_POOLING_UNSUPPORTED, clean)
                }

                code in CONFLICT_ERROR_CODES ||
                    lower.contains("has multiple endpoints") ||
                    lower.contains("endpoint is already online") -> {
                    NgrokErrorClassification(NgrokErrorKind.ENDPOINT_CONFLICT, code ?: "ERR_NGROK_6030", clean)
                }

                code in PERMANENT_ERROR_CODES ||
                    lower.contains("authentication failed") ||
                    lower.contains("invalid authtoken") ||
                    lower.contains("limited to 1 simultaneous ngrok agent") ||
                    lower.contains("is not a valid domain") -> {
                    NgrokErrorClassification(NgrokErrorKind.PERMANENT_CONFIG, code, clean)
                }

                else -> {
                    NgrokErrorClassification(NgrokErrorKind.TRANSIENT, code, clean)
                }
            }
        }

        internal fun formatPermanentError(classification: NgrokErrorClassification): String {
            return when (classification.code) {
                "ERR_NGROK_105", "ERR_NGROK_106", "ERR_NGROK_107" ->
                    "Invalid Ngrok Authtoken (${classification.code}). Update your authtoken in System → Server & Tunnel Config."
                "ERR_NGROK_108" ->
                    "Ngrok simultaneous agent limit reached (ERR_NGROK_108). Stop another active session at dashboard.ngrok.com/agents and retry."
                "ERR_NGROK_302", "ERR_NGROK_320", "ERR_NGROK_323", "ERR_NGROK_15002", "ERR_NGROK_15003" ->
                    "Invalid or unreserved Ngrok domain (${classification.code}): ${classification.detail.ifBlank { "check your custom domain setting." }}"
                else -> {
                    val codeTag = classification.code?.let { " ($it)" }.orEmpty()
                    val detail = classification.detail.ifBlank { "Check your Ngrok settings." }
                    "Ngrok configuration error$codeTag: $detail"
                }
            }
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
                        return (if (msg.isNotBlank()) "$msg: $err" else err).take(200)
                    }
                    if ((lvl == "eror" || lvl == "error" || lvl == "crit") && msg.isNotBlank()) {
                        return msg.take(200)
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
            return if (isDiagnostic) trimmed.take(200) else null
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

        private fun extractProcessPid(realProcess: java.lang.Process): Long? {
            // Try Java 9+ / Android API 34+ Process.pid()
            val viaMethod = runCatching {
                val method = realProcess.javaClass.getMethod("pid")
                (method.invoke(realProcess) as? Number)?.toLong()
            }.getOrNull()
            if (viaMethod != null && viaMethod > 0L) return viaMethod

            // Fallback for Android UNIXProcess / ProcessImpl private 'pid' field
            return runCatching {
                var cls: Class<*>? = realProcess.javaClass
                while (cls != null) {
                    val field = runCatching { cls.getDeclaredField("pid") }.getOrNull()
                    if (field != null) {
                        field.isAccessible = true
                        val value = (field.get(realProcess) as? Number)?.toLong()
                        if (value != null && value > 0L) return@runCatching value
                    }
                    cls = cls.superclass
                }
                null
            }.getOrNull()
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
            val resolvedPid = extractProcessPid(realProcess)
            object : ManagedProcess {
                override val inputStream: InputStream = realProcess.inputStream
                override val isAlive: Boolean get() = realProcess.isAlive
                override val pid: Long? = resolvedPid
                override fun waitFor(): Int = realProcess.waitFor()
                override fun waitFor(timeoutMs: Long): Boolean =
                    realProcess.waitFor(timeoutMs, TimeUnit.MILLISECONDS)

                override fun destroy() {
                    // Graceful SIGTERM only — caller escalates to destroyForcibly() after timeout
                    runCatching { realProcess.destroy() }
                }

                override fun destroyForcibly() {
                    runCatching { realProcess.destroyForcibly() }
                }
            }
        }

        private fun defaultOrphanSweeper(
            logBuffer: TunnelLogBuffer,
            gracefulTimeoutMs: Long
        ): NgrokOrphanSweeper = NgrokOrphanSweeper { cacheDir, excludePid ->
            val myPid = AndroidOsProcess.myPid().toLong()
            val myUid = AndroidOsProcess.myUid()
            val candidatePids = linkedSetOf<Long>()

            readPidFile(cacheDir)?.let { storedPid ->
                if (storedPid > 0L && storedPid != myPid && storedPid != excludePid) {
                    if (isOurLibNgrokProcess(storedPid, myUid)) {
                        candidatePids.add(storedPid)
                    }
                }
            }

            // Scan /proc for any orphaned libngrok.so process owned by our app UID
            runCatching {
                File("/proc").listFiles()?.forEach { dir ->
                    val pid = dir.name.toLongOrNull() ?: return@forEach
                    if (pid <= 0L || pid == myPid || pid == excludePid) return@forEach
                    if (isOurLibNgrokProcess(pid, myUid)) {
                        candidatePids.add(pid)
                    }
                }
            }

            for (orphanPid in candidatePids) {
                logBuffer.append(LOG_SOURCE, "Sweeping orphaned libngrok.so (pid=$orphanPid) with graceful SIGTERM")
                runCatching { AndroidOsProcess.sendSignal(orphanPid.toInt(), POSIX_SIGTERM) }
                val deadline = SystemClock.elapsedRealtime() + gracefulTimeoutMs
                while (SystemClock.elapsedRealtime() < deadline && isOurLibNgrokProcess(orphanPid, myUid)) {
                    delay(50L)
                }
                if (isOurLibNgrokProcess(orphanPid, myUid)) {
                    logBuffer.append(LOG_SOURCE, "Orphan libngrok.so (pid=$orphanPid) ignored SIGTERM; escalating to SIGKILL")
                    runCatching { AndroidOsProcess.killProcess(orphanPid.toInt()) }
                    delay(100L)
                }
            }
            deletePidFile(cacheDir)
        }

        private fun isOurLibNgrokProcess(pid: Long, expectedUid: Int): Boolean {
            return runCatching {
                val procDir = File("/proc/$pid")
                if (!procDir.exists()) return@runCatching false
                val cmdline = File(procDir, "cmdline").readBytes()
                    .toString(Charsets.UTF_8)
                    .replace('\u0000', ' ')
                if (!cmdline.contains("libngrok.so")) return@runCatching false
                val statusLines = File(procDir, "status").readLines()
                val uidLine = statusLines.firstOrNull { it.startsWith("Uid:") } ?: return@runCatching false
                val uid = uidLine.removePrefix("Uid:").trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
                uid == expectedUid
            }.getOrDefault(false)
        }

        private fun defaultUrlPoller(okHttpClient: OkHttpClient): NgrokUrlPoller {
            val dynamic = defaultDynamicUrlPoller(okHttpClient)
            return NgrokUrlPoller { dynamic.poll(DEFAULT_NGROK_API_URL) }
        }

        private fun defaultDynamicUrlPoller(okHttpClient: OkHttpClient): NgrokDynamicUrlPoller =
            NgrokDynamicUrlPoller { apiUrl ->
                runCatching {
                    val start = SystemClock.elapsedRealtime()
                    val req = Request.Builder()
                        .url(apiUrl)
                        .get()
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@NgrokDynamicUrlPoller null
                        val latency = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
                        val body = resp.body?.string().orEmpty()
                        val root = json.parseToJsonElement(body).jsonObject
                        val tunnels = root["tunnels"]?.jsonArray ?: return@NgrokDynamicUrlPoller null
                        val httpsUrl = tunnels.firstNotNullOfOrNull { item ->
                            val url = item.jsonObject["public_url"]?.jsonPrimitive?.content
                            url?.takeIf { it.startsWith("https://") }
                        } ?: tunnels.firstOrNull()?.jsonObject?.get("public_url")?.jsonPrimitive?.content
                        if (httpsUrl != null) httpsUrl.trimEnd('/') to latency else null
                    }
                }.getOrNull()
            }
    }
}
