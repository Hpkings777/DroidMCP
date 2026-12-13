package com.droidmcp.agent.service

import android.app.Notification
import android.app.RemoteInput
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.droidmcp.agent.domain.NotificationSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class McpNotificationListenerService : NotificationListenerService() {

    @Volatile
    private var lastCopiedOtpCode: String? = null

    @Volatile
    private var lastCopiedOtpAtMs: Long = 0L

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

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null || !otpAutoCopyEnabled) return
        if (sbn.isOngoing || sbn.packageName == packageName) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val otp = NotificationSmartRules.extractOtpCode(title, body) ?: return

        val now = System.currentTimeMillis()
        if (otp == lastCopiedOtpCode && (now - lastCopiedOtpAtMs) < OTP_DEDUP_WINDOW_MS) {
            return
        }
        lastCopiedOtpCode = otp
        lastCopiedOtpAtMs = now
        copyOtpToClipboard(otp)
    }

    private fun copyOtpToClipboard(code: String) {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val clip = ClipData.newPlainText("OTP Code", code)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            cm.setPrimaryClip(clip)
            _lastCopiedOtpAtMs.value = System.currentTimeMillis()
            Log.i(TAG, "Smart notification rule auto-copied 6-digit OTP to sensitive clipboard")
        }.onFailure { err ->
            Log.w(TAG, "Failed auto-copying OTP: ${err.message}")
        }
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
                    isClearable = sbn.isClearable,
                    canReply = findReplyAction(sbn.notification) != null
                )
            }
    }

    fun dismissNotifications(
        key: String? = null,
        packageName: String? = null,
        allClearable: Boolean = false
    ): Result<Int> {
        return runCatching {
            val active = activeNotifications.orEmpty()
            when {
                !key.isNullOrBlank() -> {
                    val target = active.firstOrNull { it.key == key }
                        ?: throw IllegalArgumentException("No active notification matches key '$key'.")
                    if (!target.isClearable) {
                        throw IllegalStateException("Notification '$key' is ongoing/non-clearable.")
                    }
                    cancelNotification(target.key)
                    1
                }
                !packageName.isNullOrBlank() -> {
                    val targets = active.filter {
                        it.packageName.equals(packageName, ignoreCase = true) && it.isClearable
                    }
                    targets.forEach { cancelNotification(it.key) }
                    targets.size
                }
                allClearable -> {
                    val clearableCount = active.count { it.isClearable }
                    cancelAllNotifications()
                    clearableCount
                }
                else -> throw IllegalArgumentException("Provide 'key', 'package_name', or 'all_clearable=true'.")
            }
        }
    }

    fun replyToNotification(key: String, replyText: String): Result<String> {
        return runCatching {
            if (key.isBlank()) throw IllegalArgumentException("Missing notification 'key'.")
            if (replyText.isBlank()) throw IllegalArgumentException("Missing reply 'text'.")
            val active = activeNotifications.orEmpty()
            val sbn = active.firstOrNull { it.key == key }
                ?: throw IllegalArgumentException("No active notification found for key '$key'.")
            val (action, remoteInput) = findReplyAction(sbn.notification)
                ?: throw IllegalStateException("Notification '${sbn.packageName}' does not expose an inline RemoteInput reply action.")

            val replyIntent = Intent()
            val bundle = Bundle().apply {
                putCharSequence(remoteInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), replyIntent, bundle)
            action.actionIntent.send(applicationContext, 0, replyIntent)
            sbn.packageName.orEmpty()
        }
    }

    private fun findReplyAction(notification: Notification?): Pair<Notification.Action, RemoteInput>? {
        val actions = notification?.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val textInput = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull()
            if (textInput != null && action.actionIntent != null) {
                return action to textInput
            }
        }
        return null
    }

    companion object {
        private const val TAG = "McpNotifListener"
        private const val OTP_DEDUP_WINDOW_MS = 30_000L

        @Volatile
        var otpAutoCopyEnabled: Boolean = true

        @Volatile
        var instance: McpNotificationListenerService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _lastCopiedOtpAtMs = MutableStateFlow(0L)
        val lastCopiedOtpAtMs: StateFlow<Long> = _lastCopiedOtpAtMs.asStateFlow()
    }
}
