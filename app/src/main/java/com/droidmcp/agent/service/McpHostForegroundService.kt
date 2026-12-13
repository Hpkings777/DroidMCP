package com.droidmcp.agent.service

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.data.db.PolicyRepository
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.domain.WakeLockMode
import com.droidmcp.agent.live.GeminiLiveSessionController
import com.droidmcp.agent.live.GeminiLiveUiState
import com.droidmcp.agent.live.LiveSessionStatus
import com.droidmcp.agent.mcp.McpHttpServer
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.security.PanicStopController
import com.droidmcp.agent.tunnel.TunnelManager
import com.droidmcp.agent.ui.fx.ToolActionFxOverlayController
import com.example.MainActivity
import com.example.R
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class McpHostForegroundService : Service() {

    @Inject lateinit var configStore: SecureConfigStore
    @Inject lateinit var policyRepository: PolicyRepository
    @Inject lateinit var mcpHttpServer: McpHttpServer
    @Inject lateinit var tunnelManager: TunnelManager
    @Inject lateinit var overlayController: DynamicAgentOverlayController
    @Inject lateinit var actionFxOverlayController: ToolActionFxOverlayController
    @Inject lateinit var floatingDockController: GeminiLiveFloatingDockController
    @Inject lateinit var geminiLiveController: Lazy<GeminiLiveSessionController>
    @Inject lateinit var panicStopController: PanicStopController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var explicitlyStopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        observeNotificationUpdates()
        floatingDockController.startMonitoring()
        mcpHttpServer.onActiveCallListener = { active ->
            val mode = configStore.config.value.wakeLockMode
            if (mode == WakeLockMode.ACTIVE_SESSION) {
                if (active) acquireLocks() else releaseLocks()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PANIC_STOP -> {
                panicStopController.triggerPanicStop("Notification STOP ALL")
                updateOngoingNotification()
                return START_STICKY
            }

            ACTION_STOP -> {
                explicitlyStopped = true
                serviceScope.launch {
                    configStore.setServiceDesiredRunning(false)
                    stopEverything()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_ROTATE_TOKEN -> {
                serviceScope.launch {
                    configStore.rotateBearerToken()
                    updateOngoingNotification()
                }
                return START_STICKY
            }

            ACTION_START_LIVE -> {
                explicitlyStopped = false
                val liveState = geminiLiveController.get().uiState.value
                startForegroundCompat(
                    notification = buildNotification(
                        statusLine = formatLiveNotificationLine(liveState),
                        liveState = liveState
                    ),
                    includeMicrophone = true
                )
                serviceScope.launch {
                    policyRepository.ensureSeeded(McpToolCatalog.allTools)
                    val cfg = configStore.awaitLoadedConfig()
                    overlayController.attachIfPermitted()
                    floatingDockController.startMonitoring()
                    if (cfg.actionVisualFxEnabled && !actionFxOverlayController.isArmed.value) {
                        actionFxOverlayController.attachIfPermitted()
                    }
                    updateOngoingNotification()
                }
                return START_STICKY
            }

            ACTION_LIVE_START_FROM_NOTIF -> {
                geminiLiveController.get().startSession(voiceEnabled = true)
                return START_STICKY
            }

            ACTION_LIVE_MUTE_TOGGLE -> {
                geminiLiveController.get().toggleMicMute()
                updateOngoingNotification()
                return START_STICKY
            }

            ACTION_LIVE_STOP -> {
                serviceScope.launch {
                    geminiLiveController.get().stopSession()
                    val serverRunning = mcpHttpServer.metrics.value.isRunning
                    val desired = configStore.config.value.serviceDesiredRunning
                    if (!serverRunning && !desired) {
                        explicitlyStopped = true
                        overlayController.detach()
                        actionFxOverlayController.detach()
                        floatingDockController.stopMonitoring()
                        releaseLocks()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        updateOngoingNotification()
                    }
                }
                return START_STICKY
            }

            else -> {
                explicitlyStopped = false
                startForegroundCompat(buildNotification("Starting DroidMCP Engine..."))
                serviceScope.launch {
                    policyRepository.ensureSeeded(McpToolCatalog.allTools)
                    val cfg = configStore.awaitLoadedConfig()
                    configStore.setServiceDesiredRunning(true)

                    applyWakeLockPolicy(cfg.wakeLockMode)
                    mcpHttpServer.start(cfg.localPort, cfg.bindAllInterfaces, cfg.rateLimitRpm)
                    overlayController.attachIfPermitted()
                    if (cfg.actionVisualFxEnabled) {
                        actionFxOverlayController.attachIfPermitted()
                    }
                    WatchdogWorker.schedulePeriodic(applicationContext)

                    val canAutoStartTunnel = cfg.ngrokAutoStart &&
                        cfg.mcpBearerToken.trim().length >= 16 &&
                        when (cfg.tunnelProvider) {
                            TunnelProviderType.NGROK -> cfg.ngrokAuthToken.isNotBlank()
                            TunnelProviderType.SSH_PINGGY,
                            TunnelProviderType.SSH_LOCALHOST_RUN,
                            TunnelProviderType.SSH_SERVEO,
                            TunnelProviderType.CLOUDFLARE -> true
                            TunnelProviderType.LOCALHOST_ONLY -> false
                        }
                    if (canAutoStartTunnel) {
                        val (providerToken, providerDomain) = when (cfg.tunnelProvider) {
                            TunnelProviderType.CLOUDFLARE -> cfg.cloudflareTunnelToken to cfg.cloudflareHostname
                            else -> cfg.ngrokAuthToken to cfg.ngrokCustomDomain
                        }
                        tunnelManager.start(
                            providerType = cfg.tunnelProvider,
                            port = cfg.localPort,
                            authToken = providerToken,
                            customDomain = providerDomain,
                            mcpBearerToken = cfg.mcpBearerToken,
                            poolingEnabled = cfg.ngrokPoolingEnabled
                        )
                    }
                    updateOngoingNotification()
                    DroidMcpTileService.requestTileSync(applicationContext)
                }
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!explicitlyStopped && configStore.config.value.serviceDesiredRunning) {
            scheduleImmediateRestart()
        }
    }

    override fun onDestroy() {
        val shouldRestart = !explicitlyStopped && configStore.config.value.serviceDesiredRunning
        stopEverything()
        serviceScope.cancel()
        if (shouldRestart) {
            scheduleImmediateRestart()
        }
        super.onDestroy()
    }

    private fun stopEverything() {
        panicStopController.updateShakeMonitoring(enabled = false, sessionOrServerActive = false)
        mcpHttpServer.onActiveCallListener = null
        mcpHttpServer.stop()
        tunnelManager.stop()
        geminiLiveController.get().stopSession()
        overlayController.detach()
        actionFxOverlayController.detach()
        floatingDockController.stopMonitoring()
        releaseLocks()
        DroidMcpTileService.requestTileSync(applicationContext)
    }

    private fun observeNotificationUpdates() {
        serviceScope.launch {
            combine(
                configStore.config,
                mcpHttpServer.metrics,
                tunnelManager.state,
                policyRepository.enabledToolCount,
                geminiLiveController.get().uiState
            ) { cfg, metrics, tunnel, enabledCount, live ->
                val providerLabel = cfg.tunnelProvider.shortLabel
                val tunnelLabel = when (tunnel) {
                    is TunnelState.Online -> "$providerLabel Online"
                    is TunnelState.Connecting -> "$providerLabel Connecting"
                    is TunnelState.BinaryMissing -> "Local Only"
                    is TunnelState.Error -> "Tunnel Retry"
                    TunnelState.Disconnected -> "Local Only"
                }
                val portLabel = if (metrics.isRunning) "Local :${cfg.localPort}" else "Standby :${cfg.localPort}"
                val summary = if (live.isActiveForNotification()) {
                    val liveLine = formatLiveNotificationLine(live)
                    if (metrics.isRunning) "$liveLine • $portLabel" else liveLine
                } else {
                    "$portLabel • $tunnelLabel • $enabledCount Tools Active"
                }
                summary to live
            }.collect { (summary, live) ->
                val active = mcpHttpServer.metrics.value.isRunning || live.isActiveForNotification()
                panicStopController.updateShakeMonitoring(
                    enabled = configStore.config.value.shakePanicStopEnabled,
                    sessionOrServerActive = active && !explicitlyStopped
                )
                if (!explicitlyStopped && active) {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(summary, live))
                }
            }
        }

        // React to WakeLockMode, rate limit, Shake Panic Stop & Action Visual FX toggle dynamically while running
        serviceScope.launch {
            configStore.config.collect { cfg ->
                val liveActive = geminiLiveController.get().uiState.value.isActiveForNotification()
                val active = mcpHttpServer.metrics.value.isRunning || liveActive
                panicStopController.updateShakeMonitoring(
                    enabled = cfg.shakePanicStopEnabled,
                    sessionOrServerActive = active && !explicitlyStopped
                )
                if (active) {
                    if (mcpHttpServer.metrics.value.isRunning) {
                        applyWakeLockPolicy(cfg.wakeLockMode)
                        mcpHttpServer.updateRateLimitRpm(cfg.rateLimitRpm)
                    }
                    if (!overlayController.isOverlayAttached.value) {
                        overlayController.attachIfPermitted()
                    }
                    if (cfg.actionVisualFxEnabled) {
                        if (!actionFxOverlayController.isArmed.value) {
                            actionFxOverlayController.attachIfPermitted()
                        }
                    } else if (actionFxOverlayController.isArmed.value || actionFxOverlayController.isAttached.value) {
                        actionFxOverlayController.detach()
                    }
                }
            }
        }
    }

    private fun updateOngoingNotification() {
        val cfg = configStore.config.value
        val live = geminiLiveController.get().uiState.value
        val providerLabel = cfg.tunnelProvider.shortLabel
        val tunnelLabel = when (tunnelManager.state.value) {
            is TunnelState.Online -> "$providerLabel Online"
            is TunnelState.Connecting -> "$providerLabel Connecting"
            else -> "Local Only"
        }
        val text = if (live.isActiveForNotification()) {
            formatLiveNotificationLine(live)
        } else {
            "Local :${cfg.localPort} • $tunnelLabel • ${McpToolCatalog.allTools.size} Tools Ready"
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text, live))
    }

    private fun formatLiveNotificationLine(live: GeminiLiveUiState): String {
        val phase = when (live.status) {
            LiveSessionStatus.CONNECTING -> "Connecting…"
            LiveSessionStatus.LISTENING -> if (live.micMuted) "Ready (Mic Muted)" else "Listening"
            LiveSessionStatus.SPEAKING -> "Speaking"
            LiveSessionStatus.EXECUTING_TOOL -> "Running ${live.activeToolName ?: "tool"}"
            LiveSessionStatus.PAUSED -> "Paused"
            LiveSessionStatus.ERROR -> "Error"
            LiveSessionStatus.IDLE -> "Standby"
        }
        return "Voice Control • $phase"
    }

    private fun GeminiLiveUiState.isActiveForNotification(): Boolean =
        isConnected || status == LiveSessionStatus.CONNECTING

    private fun applyWakeLockPolicy(mode: WakeLockMode) {
        when (mode) {
            WakeLockMode.ALWAYS_ON -> acquireLocks()
            WakeLockMode.ACTIVE_SESSION, WakeLockMode.DISABLED -> releaseLocks()
        }
    }

    @Synchronized
    private fun acquireLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidMCP::ServerWakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(10 * 60 * 60 * 1000L)
            }
        }
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "DroidMCP::WifiLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
        isWakeLockHeld = wakeLock?.isHeld == true
    }

    @Synchronized
    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        isWakeLockHeld = false
    }

    private fun scheduleImmediateRestart() {
        runCatching {
            val restartIntent = Intent(applicationContext, BootAndUpdateReceiver::class.java).apply {
                action = BootAndUpdateReceiver.ACTION_RESTART_SERVICE
            }
            val pending = PendingIntent.getBroadcast(
                applicationContext,
                RESTART_REQUEST_CODE,
                restartIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val triggerAt = SystemClock.elapsedRealtime() + 1_500L
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            Log.i(TAG, "Scheduled AlarmManager self-heal restart in +1500ms")
        }.onFailure { err ->
            Log.e(TAG, "Failed scheduling AlarmManager restart: ${err.message}")
        }
    }

    private fun startForegroundCompat(
        notification: Notification,
        includeMicrophone: Boolean = false
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMicPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val fgsType = if (includeMicrophone && hasMicPermission) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            try {
                startForeground(NOTIFICATION_ID, notification, fgsType)
            } catch (se: SecurityException) {
                Log.w(TAG, "Falling back to SPECIAL_USE foreground service type: ${se.message}")
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(
        statusLine: String,
        liveState: GeminiLiveUiState? = null
    ): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val activeLiveState = liveState?.takeIf { it.isActiveForNotification() }
        val title = when {
            activeLiveState != null && mcpHttpServer.metrics.value.isRunning -> "DroidMCP + Voice Control"
            activeLiveState != null -> "Voice Control Active"
            else -> "DroidMCP Server Active"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_droidmcp)
            .setContentTitle(title)
            .setContentText(statusLine)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPending)

        val panicStopPending = PendingIntent.getService(
            this,
            6,
            Intent(this, McpHostForegroundService::class.java).apply { action = ACTION_PANIC_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (activeLiveState != null) {
            val mutePending = PendingIntent.getService(
                this,
                3,
                Intent(this, McpHostForegroundService::class.java).apply { action = ACTION_LIVE_MUTE_TOGGLE },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val stopLivePending = PendingIntent.getService(
                this,
                4,
                Intent(this, McpHostForegroundService::class.java).apply { action = ACTION_LIVE_STOP },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val muteLabel = if (activeLiveState.micMuted) "Unmute Mic" else "Mute Mic"
            builder.addAction(0, muteLabel, mutePending)
            builder.addAction(0, "Stop Voice", stopLivePending)
            builder.addAction(0, "STOP ALL", panicStopPending)
        } else {
            val stopPending = PendingIntent.getService(
                this,
                1,
                Intent(this, McpHostForegroundService::class.java).apply { action = ACTION_STOP },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val startVoicePending = PendingIntent.getService(
                this,
                5,
                Intent(this, McpHostForegroundService::class.java).apply { action = ACTION_LIVE_START_FROM_NOTIF },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Start Voice", startVoicePending)
            builder.addAction(0, "STOP ALL", panicStopPending)
            builder.addAction(0, "Stop Server", stopPending)
        }

        return builder.build()
    }

    companion object {
        private const val TAG = "McpHostForegroundService"
        const val CHANNEL_ID = "droidmcp_server_channel"
        const val NOTIFICATION_ID = 4201
        private const val RESTART_REQUEST_CODE = 4299

        const val ACTION_START = "com.droidmcp.agent.ACTION_START_MCP"
        const val ACTION_STOP = "com.droidmcp.agent.ACTION_STOP_MCP"
        const val ACTION_PANIC_STOP = "com.droidmcp.agent.ACTION_PANIC_STOP"
        const val ACTION_ROTATE_TOKEN = "com.droidmcp.agent.ACTION_ROTATE_TOKEN"
        const val ACTION_START_LIVE = "com.droidmcp.agent.ACTION_START_LIVE"
        const val ACTION_LIVE_START_FROM_NOTIF = "com.droidmcp.agent.ACTION_LIVE_START_FROM_NOTIF"
        const val ACTION_LIVE_MUTE_TOGGLE = "com.droidmcp.agent.ACTION_LIVE_MUTE_TOGGLE"
        const val ACTION_LIVE_STOP = "com.droidmcp.agent.ACTION_LIVE_STOP"

        @Volatile
        var isWakeLockHeld: Boolean = false
            private set

        fun startService(context: Context) {
            val intent = Intent(context, McpHostForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startLiveSession(context: Context) {
            val intent = Intent(context, McpHostForegroundService::class.java).apply {
                action = ACTION_START_LIVE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopService(context: Context) {
            runCatching {
                val intent = Intent(context, McpHostForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }
    }
}
