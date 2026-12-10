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
 * ### Secret handling:
 * - The Ngrok authtoken is NEVER passed on the command line (`argv` is readable via `/proc/<pid>/cmdline`).
 * - Instead, it is injected strictly via the child process environment (`NGROK_AUTHTOKEN`), with
 *   `HOME` and `TMPDIR` sandboxed to `cacheDir`, and all stdout/error logs scrubbed before logging.
 */
@Singleton
class NgrokTunnelManager internal constructor(
    private val binaryFileProvider: () -> File,
    private val cacheDirProvider: () -> File,
    private val processLauncher: NgrokProcessLauncher,
    private val urlPoller: NgrokUrlPoller,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialBackoffMs: Long = TunnelBackoff.INITIAL_MS,
    private val maxBackoffMs: Long = TunnelBackoff.MAX_MS,
    private val pollInitialDelayMs: Long = 1_200L,
    private val pollIntervalMs: Long = 4_000L
) : TunnelProvider {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient
    ) : this(
        binaryFileProvider = { File(context.applicationInfo.nativeLibraryDir, "libngrok.so") },
        cacheDirProvider = { context.cacheDir },
        processLauncher = defaultProcessLauncher(),
        urlPoller = defaultUrlPoller(okHttpClient)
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
            _state.value = TunnelState.BinaryMissing
            return
        }
        if (activeAuthToken.isBlank()) {
            desiredRunning = false
            _state.value = TunnelState.Error("Configure your Ngrok Authtoken in Settings first.")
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
                    _state.value = TunnelState.BinaryMissing
                    return@launch
                }

                val args = buildCommandArgs(
                    binaryPath = binary.absolutePath,
                    port = activePort,
                    customDomain = activeCustomDomain
                )
                val env = buildEnvironment(
                    cacheDirPath = cacheDirProvider().absolutePath,
                    authToken = activeAuthToken
                )

                val proc = runCatching {
                    processLauncher.launch(args, env)
                }.getOrElse { err ->
                    val safeMsg = redactSecrets(err.message.orEmpty(), activeAuthToken)
                    _state.value = TunnelState.Error("Failed to launch libngrok.so: $safeMsg")
                    delay(backoffMs)
                    backoffMs = min(backoffMs * 2, maxBackoffMs)
                    continue
                }

                process = proc

                // Drain stdout JSON logs in parallel so process never blocks on pipe buffer
                val logDrainJob = launch {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                            var line: String? = null
                            while (isActive && reader.readLine().also { line = it } != null) {
                                val text = redactSecrets(line.orEmpty(), activeAuthToken)
                                if (text.contains("\"lvl\":\"eror\"") || text.contains("ERR_NGROK")) {
                                    runCatching { Log.w(TAG, "ngrok error: $text") }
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
                logDrainJob.cancel()
                destroyProcess()

                if (!desiredRunning) break
                _state.value = TunnelState.Error(
                    "Tunnel exited (code=$exitCode). Retrying in ${(backoffMs / 1000).coerceAtLeast(1)}s..."
                )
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
        private const val TAG = "NgrokTunnelManager"
        private const val NGROK_API_URL = "http://127.0.0.1:4040/api/tunnels"
        const val ENV_NGROK_AUTHTOKEN = "NGROK_AUTHTOKEN"
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Builds the ngrok CLI argv list. Intentionally excludes `--authtoken` so secrets never
         * leak into `/proc/<pid>/cmdline` or crash reports.
         */
        fun buildCommandArgs(
            binaryPath: String,
            port: Int,
            customDomain: String = ""
        ): List<String> = buildList {
            add(binaryPath)
            add("http")
            add(port.toString())
            add("--log=stdout")
            add("--log-format=json")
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
