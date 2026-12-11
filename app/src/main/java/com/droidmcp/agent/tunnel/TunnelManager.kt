package com.droidmcp.agent.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.mcp.McpSecurityValidator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates all outbound [TunnelProvider] implementations behind a single [TunnelState] flow,
 * managing provider switching, Android network reconnect events, persistent app-scoped SSH keys,
 * redacted diagnostic ring logs, and public-tunnel Bearer authentication guardrails.
 */
@Singleton
class TunnelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ngrokProvider: NgrokTunnelManager,
    private val cloudflareProvider: CloudflareTunnelProvider,
    private val localhostOnlyProvider: LocalhostOnlyTunnelProvider,
    private val logBuffer: TunnelLogBuffer,
    okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sshIdentityStore = SshIdentityStore {
        File(context.noBackupFilesDir, "droidmcp_ssh")
    }
    private val sshTransport = JschSshTransport(
        identityStore = sshIdentityStore,
        logBuffer = logBuffer
    )

    private val pinggyProvider = SshTunnelProvider(
        spec = SshTunnelProvider.PINGGY_SPEC,
        okHttpClient = okHttpClient,
        transport = sshTransport,
        logBuffer = logBuffer
    )
    private val localhostRunProvider = SshTunnelProvider(
        spec = SshTunnelProvider.LOCALHOST_RUN_SPEC,
        okHttpClient = okHttpClient,
        transport = sshTransport,
        logBuffer = logBuffer
    )
    private val serveoProvider = SshTunnelProvider(
        spec = SshTunnelProvider.SERVEO_SPEC,
        okHttpClient = okHttpClient,
        transport = sshTransport,
        logBuffer = logBuffer
    )

    private val providers: Map<TunnelProviderType, TunnelProvider> = mapOf(
        TunnelProviderType.NGROK to ngrokProvider,
        TunnelProviderType.SSH_PINGGY to pinggyProvider,
        TunnelProviderType.SSH_LOCALHOST_RUN to localhostRunProvider,
        TunnelProviderType.SSH_SERVEO to serveoProvider,
        TunnelProviderType.CLOUDFLARE to cloudflareProvider,
        TunnelProviderType.LOCALHOST_ONLY to localhostOnlyProvider
    )

    private val _activeProviderType = MutableStateFlow(TunnelProviderType.NGROK)
    val activeProviderType: StateFlow<TunnelProviderType> = _activeProviderType.asStateFlow()

    private val _guardrailError = MutableStateFlow<TunnelState.Error?>(null)

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    val logs: StateFlow<List<String>> = logBuffer.lines

    private var stateForwardJob: Job? = null
    private var networkCallbackRegistered = false

    @Volatile
    private var desiredRunning = false
    @Volatile
    private var lastObservedNetwork: Network? = null
    @Volatile
    private var lastObservedDns: List<String> = emptyList()

    private val connectivityManager: ConnectivityManager? by lazy {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (!desiredRunning) return
            val switchedNetwork = lastObservedNetwork != null && lastObservedNetwork != network
            lastObservedNetwork = network
            when (val current = providers[_activeProviderType.value]) {
                is NgrokTunnelManager -> {
                    if (switchedNetwork || _state.value !is TunnelState.Online) {
                        logBuffer.append(
                            LOG_SOURCE,
                            if (switchedNetwork) "Network interface switched; verifying Ngrok tunnel" else "Network available; nudging NGROK"
                        )
                        current.onNetworkChanged(networkLost = false)
                    }
                }
                is CloudflareTunnelProvider -> {
                    if (_state.value !is TunnelState.Online) {
                        logBuffer.append(LOG_SOURCE, "Network available; nudging CLOUDFLARE")
                        current.reconnectIfNeeded()
                    }
                }
                is SshTunnelProvider -> {
                    if (_state.value !is TunnelState.Online) {
                        logBuffer.append(LOG_SOURCE, "Network available; nudging ${_activeProviderType.value}")
                        current.reconnectIfNeeded()
                    }
                }
                else -> Unit
            }
        }

        override fun onLost(network: Network) {
            if (!desiredRunning) return
            val wasActive = lastObservedNetwork == null || lastObservedNetwork == network
            if (wasActive) {
                lastObservedNetwork = connectivityManager?.activeNetwork
                logBuffer.append(LOG_SOURCE, "Active network lost; notifying ${_activeProviderType.value}")
                when (val current = providers[_activeProviderType.value]) {
                    is NgrokTunnelManager -> current.onNetworkChanged(networkLost = true)
                    is CloudflareTunnelProvider -> current.reconnectIfNeeded()
                    is SshTunnelProvider -> current.reconnectIfNeeded()
                    else -> Unit
                }
            }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (!desiredRunning) return
            val dnsIps = linkProperties.dnsServers
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                .mapNotNull { it.hostAddress }
                .distinct()
            val dnsChanged = dnsIps.isNotEmpty() && lastObservedDns.isNotEmpty() && dnsIps != lastObservedDns
            if (dnsIps.isNotEmpty()) {
                lastObservedDns = dnsIps
            }
            if (dnsChanged) {
                logBuffer.append(LOG_SOURCE, "Link DNS changed (${dnsIps.joinToString(",")}); refreshing ${_activeProviderType.value}")
                when (val current = providers[_activeProviderType.value]) {
                    is NgrokTunnelManager -> current.onNetworkChanged(networkLost = false)
                    else -> Unit
                }
            }
        }
    }

    init {
        attachStateForwarder(TunnelProviderType.NGROK)
    }

    fun isNgrokBinaryAvailable(): Boolean = ngrokProvider.isBinaryAvailable()

    fun isCloudflareBinaryAvailable(): Boolean = cloudflareProvider.isBinaryAvailable()

    fun isProviderAvailable(type: TunnelProviderType): Boolean =
        providers[type]?.isAvailable() ?: false

    fun clearLogs() = logBuffer.clear()

    fun exportLogs(): String = logBuffer.exportText()

    fun start(
        providerType: TunnelProviderType,
        port: Int,
        authToken: String = "",
        customDomain: String = "",
        mcpBearerToken: String = "",
        poolingEnabled: Boolean = false
    ) {
        if (_activeProviderType.value != providerType) {
            providers[_activeProviderType.value]?.stop()
            _activeProviderType.value = providerType
            attachStateForwarder(providerType)
        }

        if (providerType == TunnelProviderType.LOCALHOST_ONLY) {
            desiredRunning = false
            _guardrailError.value = null
            unregisterNetworkCallbackIfNeeded()
            localhostOnlyProvider.start(TunnelLaunchConfig(localPort = port))
            _state.value = localhostOnlyProvider.state.value
            return
        }

        // Public Tunnel Security Guardrail: refuse to expose MCP publicly without strong Bearer auth.
        // Guardrail error is latched in _guardrailError so provider.stop() emitting Disconnected
        // can NEVER race with or overwrite the error state.
        val authError = McpSecurityValidator.validatePublicTunnelAuth(mcpBearerToken)
        if (authError != null) {
            desiredRunning = false
            val errorState = TunnelState.Error(authError)
            _guardrailError.value = errorState
            _state.value = errorState
            providers[providerType]?.stop()
            logBuffer.append(LOG_SOURCE, "Blocked ${providerType.shortLabel}: $authError", isError = true)
            return
        }

        _guardrailError.value = null
        desiredRunning = true
        lastObservedNetwork = runCatching { connectivityManager?.activeNetwork }.getOrNull()
        registerNetworkCallbackIfNeeded()
        logBuffer.append(LOG_SOURCE, "Starting ${providerType.displayName} for 127.0.0.1:$port")
        providers[providerType]?.start(
            TunnelLaunchConfig(
                localPort = port,
                authToken = authToken,
                customDomain = customDomain,
                mcpBearerToken = mcpBearerToken,
                poolingEnabled = poolingEnabled
            )
        )
    }

    fun stop() {
        desiredRunning = false
        lastObservedNetwork = null
        lastObservedDns = emptyList()
        _guardrailError.value = null
        providers.values.forEach { it.stop() }
        unregisterNetworkCallbackIfNeeded()
        _state.value = TunnelState.Disconnected
        logBuffer.append(LOG_SOURCE, "Tunnel stopped")
    }

    private fun attachStateForwarder(type: TunnelProviderType) {
        stateForwardJob?.cancel()
        val target = providers[type] ?: localhostOnlyProvider
        _state.value = _guardrailError.value ?: target.state.value
        stateForwardJob = scope.launch {
            combine(target.state, _guardrailError) { providerState, guardrail ->
                guardrail ?: providerState
            }.collect { effectiveState ->
                _state.value = effectiveState
            }
        }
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
        private const val LOG_SOURCE = "TunnelManager"
    }
}
