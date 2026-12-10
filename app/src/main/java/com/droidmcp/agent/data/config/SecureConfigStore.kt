package com.droidmcp.agent.data.config

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.WakeLockMode
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

private val Context.droidMcpDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "droidmcp_secure_config"
)

@Singleton
class SecureConfigStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureRandom = SecureRandom()

    private val aead: Aead by lazy { createAead() }

    private val _config = MutableStateFlow(AgentConfig())
    val config: StateFlow<AgentConfig> = _config.asStateFlow()

    init {
        scope.launch {
            initializeAndCollect()
        }
    }

    private fun createAead(): Aead {
        AeadConfig.register()
        return runCatching {
            AndroidKeysetManager.Builder()
                .withSharedPref(context, KEYSET_NAME, PREF_FILE_NAME)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
                .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }.getOrElse { error ->
            Log.w(TAG, "AndroidKeystore unavailable, falling back to Tink software keyset: ${error.message}")
            KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
                .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }
    }

    private suspend fun initializeAndCollect() {
        val currentPrefs = context.droidMcpDataStore.data.first()
        if (currentPrefs[KEY_BEARER_TOKEN_ENC].isNullOrBlank()) {
            val freshToken = generateSecureBearerToken()
            context.droidMcpDataStore.edit { prefs ->
                prefs[KEY_BEARER_TOKEN_ENC] = encrypt(freshToken, AAD_BEARER)
            }
        }

        context.droidMcpDataStore.data.collect { prefs ->
            val bearer = decryptOrNull(prefs[KEY_BEARER_TOKEN_ENC], AAD_BEARER).orEmpty()
            val ngrokToken = decryptOrNull(prefs[KEY_NGROK_TOKEN_ENC], AAD_NGROK).orEmpty()
            _config.value = AgentConfig(
                mcpBearerToken = bearer,
                localPort = prefs[KEY_LOCAL_PORT] ?: DEFAULT_PORT,
                bindAllInterfaces = prefs[KEY_BIND_ALL_INTERFACES] ?: false,
                ngrokAuthToken = ngrokToken,
                ngrokCustomDomain = prefs[KEY_NGROK_CUSTOM_DOMAIN].orEmpty(),
                ngrokAutoStart = prefs[KEY_NGROK_AUTO_START] ?: false,
                wakeLockMode = prefs[KEY_WAKE_LOCK_MODE]
                    ?.let { runCatching { WakeLockMode.valueOf(it) }.getOrNull() }
                    ?: WakeLockMode.ACTIVE_SESSION,
                executionTier = prefs[KEY_EXECUTION_TIER]
                    ?.let { runCatching { ExecutionTier.valueOf(it) }.getOrNull() }
                    ?: ExecutionTier.GUARDED_CONTROL,
                hitlTimeoutSec = prefs[KEY_HITL_TIMEOUT_SEC] ?: DEFAULT_HITL_TIMEOUT_SEC,
                serviceDesiredRunning = prefs[KEY_SERVICE_DESIRED_RUNNING] ?: false
            )
        }
    }

    suspend fun awaitLoadedConfig(): AgentConfig {
        val current = _config.value
        if (current.mcpBearerToken.isNotBlank()) return current
        val prefs = context.droidMcpDataStore.data.first()
        var bearer = decryptOrNull(prefs[KEY_BEARER_TOKEN_ENC], AAD_BEARER).orEmpty()
        if (bearer.isBlank()) {
            bearer = generateSecureBearerToken()
            context.droidMcpDataStore.edit { it[KEY_BEARER_TOKEN_ENC] = encrypt(bearer, AAD_BEARER) }
        }
        val loaded = AgentConfig(
            mcpBearerToken = bearer,
            localPort = prefs[KEY_LOCAL_PORT] ?: DEFAULT_PORT,
            bindAllInterfaces = prefs[KEY_BIND_ALL_INTERFACES] ?: false,
            ngrokAuthToken = decryptOrNull(prefs[KEY_NGROK_TOKEN_ENC], AAD_NGROK).orEmpty(),
            ngrokCustomDomain = prefs[KEY_NGROK_CUSTOM_DOMAIN].orEmpty(),
            ngrokAutoStart = prefs[KEY_NGROK_AUTO_START] ?: false,
            wakeLockMode = prefs[KEY_WAKE_LOCK_MODE]
                ?.let { runCatching { WakeLockMode.valueOf(it) }.getOrNull() }
                ?: WakeLockMode.ACTIVE_SESSION,
            executionTier = prefs[KEY_EXECUTION_TIER]
                ?.let { runCatching { ExecutionTier.valueOf(it) }.getOrNull() }
                ?: ExecutionTier.GUARDED_CONTROL,
            hitlTimeoutSec = prefs[KEY_HITL_TIMEOUT_SEC] ?: DEFAULT_HITL_TIMEOUT_SEC,
            serviceDesiredRunning = prefs[KEY_SERVICE_DESIRED_RUNNING] ?: false
        )
        _config.value = loaded
        return loaded
    }

    fun generateSecureBearerToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    suspend fun rotateBearerToken(): String {
        val newToken = generateSecureBearerToken()
        context.droidMcpDataStore.edit { prefs ->
            prefs[KEY_BEARER_TOKEN_ENC] = encrypt(newToken, AAD_BEARER)
        }
        return newToken
    }

    suspend fun updateNetworkSettings(localPort: Int, bindAllInterfaces: Boolean) {
        val clampedPort = localPort.coerceIn(1024, 65535)
        context.droidMcpDataStore.edit { prefs ->
            prefs[KEY_LOCAL_PORT] = clampedPort
            prefs[KEY_BIND_ALL_INTERFACES] = bindAllInterfaces
        }
    }

    suspend fun updateNgrokSettings(
        authToken: String,
        customDomain: String,
        autoStart: Boolean
    ) {
        val cleanToken = authToken.trim()
        val cleanDomain = customDomain.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')
        context.droidMcpDataStore.edit { prefs ->
            if (cleanToken.isBlank()) {
                prefs.remove(KEY_NGROK_TOKEN_ENC)
            } else {
                prefs[KEY_NGROK_TOKEN_ENC] = encrypt(cleanToken, AAD_NGROK)
            }
            prefs[KEY_NGROK_CUSTOM_DOMAIN] = cleanDomain
            prefs[KEY_NGROK_AUTO_START] = autoStart
        }
    }

    suspend fun updateWakeLockMode(mode: WakeLockMode) {
        context.droidMcpDataStore.edit { prefs ->
            prefs[KEY_WAKE_LOCK_MODE] = mode.name
        }
    }

    suspend fun updateExecutionTier(tier: ExecutionTier) {
        context.droidMcpDataStore.edit { prefs ->
            prefs[KEY_EXECUTION_TIER] = tier.name
        }
    }

    suspend fun updateHitlTimeoutSec(seconds: Int) {
        val clamped = seconds.coerceIn(5, 120)
        context.droidMcpDataStore.edit { prefs ->
            prefs[KEY_HITL_TIMEOUT_SEC] = clamped
        }
    }

    suspend fun setServiceDesiredRunning(running: Boolean) {
        context.droidMcpDataStore.edit { prefs ->
            prefs[KEY_SERVICE_DESIRED_RUNNING] = running
        }
    }

    private fun encrypt(plaintext: String, aad: ByteArray): String {
        val cipherBytes = aead.encrypt(plaintext.toByteArray(Charsets.UTF_8), aad)
        return Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
    }

    private fun decryptOrNull(encodedCipher: String?, aad: ByteArray): String? {
        if (encodedCipher.isNullOrBlank()) return null
        return runCatching {
            val cipherBytes = Base64.decode(encodedCipher, Base64.NO_WRAP)
            String(aead.decrypt(cipherBytes, aad), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val TAG = "SecureConfigStore"
        private const val KEYSET_NAME = "droidmcp_tink_keyset"
        private const val PREF_FILE_NAME = "droidmcp_tink_prefs"
        private const val MASTER_KEY_URI = "android-keystore://droidmcp_master_key_v1"

        private val AAD_BEARER = "droidmcp.bearer.v1".toByteArray(Charsets.UTF_8)
        private val AAD_NGROK = "droidmcp.ngrok.v1".toByteArray(Charsets.UTF_8)

        const val DEFAULT_PORT = 8765
        const val DEFAULT_HITL_TIMEOUT_SEC = 15

        private val KEY_BEARER_TOKEN_ENC = stringPreferencesKey("mcp_bearer_token_enc")
        private val KEY_LOCAL_PORT = intPreferencesKey("local_port")
        private val KEY_BIND_ALL_INTERFACES = booleanPreferencesKey("bind_all_interfaces")
        private val KEY_NGROK_TOKEN_ENC = stringPreferencesKey("ngrok_auth_token_enc")
        private val KEY_NGROK_CUSTOM_DOMAIN = stringPreferencesKey("ngrok_custom_domain")
        private val KEY_NGROK_AUTO_START = booleanPreferencesKey("ngrok_auto_start")
        private val KEY_WAKE_LOCK_MODE = stringPreferencesKey("wake_lock_mode")
        private val KEY_EXECUTION_TIER = stringPreferencesKey("execution_tier")
        private val KEY_HITL_TIMEOUT_SEC = intPreferencesKey("hitl_timeout_sec")
        private val KEY_SERVICE_DESIRED_RUNNING = booleanPreferencesKey("service_desired_running")
    }
}
