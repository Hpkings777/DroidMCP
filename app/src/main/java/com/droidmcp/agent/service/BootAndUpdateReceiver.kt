package com.droidmcp.agent.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.droidmcp.agent.data.config.SecureConfigStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class BootAndUpdateReceiver : BroadcastReceiver() {

    @Inject
    lateinit var configStore: SecureConfigStore

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val allowed = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_RESTART_SERVICE

        if (!allowed) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val cfg = configStore.awaitLoadedConfig()
                if (cfg.serviceDesiredRunning) {
                    Log.i(TAG, "Auto-starting McpHostForegroundService on $action")
                    val startIntent = Intent(context, McpHostForegroundService::class.java).apply {
                        this.action = McpHostForegroundService.ACTION_START
                    }
                    ContextCompat.startForegroundService(context, startIntent)
                    WatchdogWorker.schedulePeriodic(context)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed handling $action: ${e.message}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "BootAndUpdateReceiver"
        const val ACTION_RESTART_SERVICE = "com.droidmcp.agent.ACTION_RESTART_SERVICE"
    }
}
