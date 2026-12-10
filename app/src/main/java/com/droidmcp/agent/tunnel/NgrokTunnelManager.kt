package com.droidmcp.agent.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import android.util.Log
import com.droidmcp.agent.domain.TunnelState
import dagger.hilt.android.qualifiers.ApplicationContext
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
import java.io.InputStreamReader
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

@Singleton
class NgrokTunnelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    @Volatile
    private var desiredRunning = false
    @Volatile
    private var activePort = 8765
    @Volatile
    private var activeAuthToken = ""
    @Volatile
    private var activeCustomDomain = ""

    private var process: Process? = null
    private var supervisorJob: Job? = null
    private var networkCallbackRegistered = false

    private val connectivityManager: ConnectivityManager? by lazy {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (desiredRunning && _state.value !is TunnelState.Online) {
                Log.i(TAG, "Network available; scheduling Ngrok reconnect")
                restartTunnelLoop()
            }
        }
    }

    fun getNgrokBinaryFile(): File = File(context.applicationInfo.nativeLibraryDir, "libngrok.so")

    fun isBinaryAvailable(): Boolean {
        val file = getNgrokBinaryFile()
        return file.exists() && file.canExecute()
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
        registerNetworkCallbackIfNeeded()
        restartTunnelLoop()
    }

    fun stop() {
        desiredRunning = false
        supervisorJob?.cancel()
        supervisorJob = null
        destroyProcess()
        unregisterNetworkCallbackIfNeeded()
        _state.value = TunnelState.Disconnected
    }

    private fun restartTunnelLoop() {
        supervisorJob?.cancel()
        destroyProcess()
        supervisorJob = scope.launch {
            var backoffMs = 2_000L
            while (isActive && desiredRunning) {
                _state.value = TunnelState.Connecting
                val binary = getNgrokBinaryFile()
                if (!binary.exists() || !binary.canExecute()) {
                    _state.value = TunnelState.BinaryMissing
                    return@launch
                }

                val args = buildList {
                    add(binary.absolutePath)
                    add("http")
                    add(activePort.toString())
                    add("--authtoken")
                    add(activeAuthToken)
                    add("--log=stdout")
                    add("--log-format=json")
                    if (activeCustomDomain.isNotBlank()) {
                        add("--domain")
                        add(activeCustomDomain)
                    }
                }

                val proc = runCatching {
                    val pb = ProcessBuilder(args).redirectErrorStream(true)
                    pb.environment()["HOME"] = context.cacheDir.absolutePath
                    pb.environment()["TMPDIR"] = context.cacheDir.absolutePath
                    pb.start()
                }.getOrElse { err ->
                    _state.value = TunnelState.Error("Failed to launch libngrok.so: ${err.message}")
                    delay(backoffMs)
                    backoffMs = min(backoffMs * 2, 60_000L)
                    continue
                }

                process = proc

                // Drain stdout JSON logs in parallel so process never blocks on pipe buffer
                val logDrainJob = launch {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                            var line: String? = null
                            while (isActive && reader.readLine().also { line = it } != null) {
                                val text = line.orEmpty()
                                if (text.contains("\"lvl\":\"eror\"") || text.contains("ERR_NGROK")) {
                                    Log.w(TAG, "ngrok error: $text")
                                }
                            }
                        }
                    }
                }

                // Poll local Ngrok inspection API http://127.0.0.1:4040/api/tunnels
                val pollJob = launch {
                    delay(1_200L)
                    while (isActive && proc.isAlive) {
                        val polled = pollPublicTunnelUrl()
                        if (polled != null) {
                            backoffMs = 2_000L
                            val currentOnline = _state.value as? TunnelState.Online
                            _state.value = TunnelState.Online(
                                publicUrl = polled.first,
                                latencyMs = polled.second,
                                startedAtMs = currentOnline?.startedAtMs ?: System.currentTimeMillis()
                            )
                        }
                        delay(4_000L)
                    }
                }

                val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
                pollJob.cancel()
                logDrainJob.cancel()
                destroyProcess()

                if (!desiredRunning) break
                _state.value = TunnelState.Error("Tunnel exited (code=$exitCode). Retrying in ${backoffMs / 1000}s...")
                delay(backoffMs)
                backoffMs = min(backoffMs * 2, 60_000L)
            }
        }
    }

    private fun pollPublicTunnelUrl(): Pair<String, Long>? {
        return runCatching {
            val start = SystemClock.elapsedRealtime()
            val req = Request.Builder()
                .url(NGROK_API_URL)
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val latency = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
                val body = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val tunnels = root["tunnels"]?.jsonArray ?: return null
                val httpsUrl = tunnels.firstNotNullOfOrNull { item ->
                    val url = item.jsonObject["public_url"]?.jsonPrimitive?.content
                    url?.takeIf { it.startsWith("https://") }
                } ?: tunnels.firstOrNull()?.jsonObject?.get("public_url")?.jsonPrimitive?.content
                if (httpsUrl != null) httpsUrl to latency else null
            }
        }.getOrNull()
    }

    private fun destroyProcess() {
        runCatching { process?.destroy() }
        runCatching { process?.destroyForcibly() }
        process = null
    }

    private fun registerNetworkCallbackIfNeeded() {
        if (networkCallbackRegistered) return
        runCatching {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager?.registerNetworkCallback(req, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkCallbackIfNeeded() {
        if (!networkCallbackRegistered) return
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        networkCallbackRegistered = false
    }

    companion object {
        private const val TAG = "NgrokTunnelManager"
        private const val NGROK_API_URL = "http://127.0.0.1:4040/api/tunnels"
    }
}
