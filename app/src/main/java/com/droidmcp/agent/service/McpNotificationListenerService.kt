package com.droidmcp.agent.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.droidmcp.agent.domain.NotificationSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class McpNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        if (instance === this) {
            instance = null
        }
        super.onListenerDisconnected()
    }

    fun snapshotActiveNotifications(limit: Int = 25): List<NotificationSnapshot> {
        val safeLimit = limit.coerceIn(1, 100)
        val active: Array<StatusBarNotification> = runCatching { activeNotifications }.getOrNull()
            ?: return emptyList()
        return active
            .sortedByDescending { it.postTime }
            .take(safeLimit)
            .map { sbn ->
                val extras = sbn.notification?.extras
                NotificationSnapshot(
                    key = sbn.key,
                    packageName = sbn.packageName.orEmpty(),
                    title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                    text = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                        ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                    subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty(),
                    postTimeMs = sbn.postTime,
                    isOngoing = sbn.isOngoing,
                    isClearable = sbn.isClearable
                )
            }
    }

    companion object {
        @Volatile
        var instance: McpNotificationListenerService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
