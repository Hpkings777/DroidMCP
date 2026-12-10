package com.droidmcp.agent.service

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.droidmcp.agent.data.config.SecureConfigStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@HiltWorker
class WatchdogWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val configStore: SecureConfigStore,
    private val okHttpClient: OkHttpClient
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val cfg = configStore.awaitLoadedConfig()
        if (!cfg.serviceDesiredRunning) {
            return Result.success()
        }

        val healthy = pingLocalHealth(okHttpClient, cfg.localPort)
        if (!healthy) {
            Log.w(TAG, "Local MCP /health unreachable on :${cfg.localPort}; restarting foreground service")
            runCatching {
                val restartIntent = Intent(appContext, McpHostForegroundService::class.java).apply {
                    action = McpHostForegroundService.ACTION_START
                }
                ContextCompat.startForegroundService(appContext, restartIntent)
            }.onFailure { err ->
                Log.e(TAG, "Failed to restart McpHostForegroundService from Watchdog: ${err.message}", err)
                return Result.retry()
            }
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "WatchdogWorker"
        const val UNIQUE_WORK_NAME = "droidmcp_server_watchdog"

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES)
                .addTag(UNIQUE_WORK_NAME)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        fun isScheduled(context: Context): Boolean {
            return runCatching {
                val infos = WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork(UNIQUE_WORK_NAME)
                    .get()
                infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
            }.getOrDefault(false)
        }

        fun pingLocalHealth(client: OkHttpClient, port: Int): Boolean {
            return runCatching {
                val req = Request.Builder()
                    .url("http://127.0.0.1:$port/health")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    resp.isSuccessful
                }
            }.getOrDefault(false)
        }
    }
}
