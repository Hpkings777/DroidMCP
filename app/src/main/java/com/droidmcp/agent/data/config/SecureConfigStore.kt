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
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.domain.TunnelProviderType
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
class SecureConfigStore internal constructor(
    private val context: Context,
    private val dataStore: DataStore<Preferences>
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(context, context.droidMcpDataStore)

    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.IO)
    private val secureRandom = SecureRandom()

    private val aead: Aead by lazy { createAead() }

    private val _config = MutableStateFlow(AgentConfig())
    val config: StateFlow<AgentConfig> = _config.asStateFlow()

    init {
        scope.launch {
            initializeAndCollect()
        }
    }

    internal suspend fun close() {
        scopeJob.cancel()
        scopeJob.join()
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

    private fun mapPreferences(prefs: Preferences, bearerOverride: String? = null): AgentConfig {
        val bearer = bearerOverride ?: decryptOrNull(prefs[KEY_BEARER_TOKEN_ENC], AAD_BEARER).orEmpty()
        val ngrokToken = decryptOrNull(prefs[KEY_NGROK_TOKEN_ENC], AAD_NGROK).orEmpty()
        val cloudflareToken = decryptOrNull(prefs[KEY_CLOUDFLARE_TOKEN_ENC], AAD_CLOUDFLARE).orEmpty()
        val geminiApiKey = decryptOrNull(prefs[KEY_GEMINI_API_KEY_ENC], AAD_GEMINI).orEmpty()
        val provider = prefs[KEY_TUNNEL_PROVIDER]
            ?.let { runCatching { TunnelProviderType.valueOf(it) }.getOrNull() }
            ?: TunnelProviderType.NGROK
        return AgentConfig(
            mcpBearerToken = bearer,
            localPort = prefs[KEY_LOCAL_PORT] ?: DEFAULT_PORT,
            bindAllInterfaces = prefs[KEY_BIND_ALL_INTERFACES] ?: false,
            tunnelProvider = provider,
            ngrokAuthToken = ngrokToken,
            ngrokCustomDomain = prefs[KEY_NGROK_CUSTOM_DOMAIN].orEmpty(),
            ngrokPoolingEnabled = prefs[KEY_NGROK_POOLING_ENABLED] ?: false,
            cloudflareTunnelToken = cloudflareToken,
            cloudflareHostname = prefs[KEY_CLOUDFLARE_HOSTNAME].orEmpty(),
            ngrokAutoStart = prefs[KEY_NGROK_AUTO_START] ?: false,
            rateLimitRpm = sanitizeRateLimitRpm(prefs[KEY_RATE_LIMIT_RPM] ?: DEFAULT_RATE_LIMIT_RPM),
            wakeLockMode = prefs[KEY_WAKE_LOCK_MODE]
                ?.let { runCatching { WakeLockMode.valueOf(it) }.getOrNull() }
                ?: WakeLockMode.ACTIVE_SESSION,
            executionTier = prefs[KEY_EXECUTION_TIER]
                ?.let { runCatching { ExecutionTier.valueOf(it) }.getOrNull() }
                ?: ExecutionTier.GUARDED_CONTROL,
            hitlTimeoutSec = prefs[KEY_HITL_TIMEOUT_SEC] ?: DEFAULT_HITL_TIMEOUT_SEC,
            serviceDesiredRunning = prefs[KEY_SERVICE_DESIRED_RUNNING] ?: false,
            actionVisualFxEnabled = prefs[KEY_ACTION_VISUAL_FX] ?: true,
            pillAnchorPosition = prefs[KEY_PILL_ANCHOR_POSITION]
                ?.let { runCatching { PillAnchorPosition.valueOf(it) }.getOrNull() }
                ?: PillAnchorPosition.TOP_CENTER,
            pillOffsetYDp = (prefs[KEY_PILL_OFFSET_Y_DP] ?: DEFAULT_PILL_OFFSET_Y_DP).coerceIn(0, 48),
            darkTheme = prefs[KEY_DARK_THEME] ?: true,
            geminiApiKey = geminiApiKey,
            geminiLiveModel = prefs[KEY_GEMINI_LIVE_MODEL].orEmpty(),
            geminiLiveVoiceName = prefs[KEY_GEMINI_LIVE_VOICE_NAME]?.takeIf { it.isNotBlank() } ?: DEFAULT_VOICE_NAME,
            geminiLiveFloatDockEnabled = prefs[KEY_GEMINI_LIVE_FLOAT_DOCK] ?: true
        )
    }

    private suspend fun initializeAndCollect() {
        val currentPrefs = dataStore.data.first()
        if (currentPrefs[KEY_BEARER_TOKEN_ENC].isNullOrBlank()) {
            val freshToken = generateSecureBearerToken()
            dataStore.edit { prefs ->
                prefs[KEY_BEARER_TOKEN_ENC] = encrypt(freshToken, AAD_BEARER)
            }
        }

        dataStore.data.collect { prefs ->
            _config.value = mapPreferences(prefs)
        }
    }

    suspend fun awaitLoadedConfig(): AgentConfig {
        val prefs = dataStore.data.first()
        var bearer = decryptOrNull(prefs[KEY_BEARER_TOKEN_ENC], AAD_BEARER).orEmpty()
        if (bearer.isBlank()) {
            bearer = generateSecureBearerToken()
            dataStore.edit { it[KEY_BEARER_TOKEN_ENC] = encrypt(bearer, AAD_BEARER) }
        }
        val loaded = mapPreferences(prefs, bearerOverride = bearer)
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
        dataStore.edit { prefs ->
            prefs[KEY_BEARER_TOKEN_ENC] = encrypt(newToken, AAD_BEARER)
        }
        return newToken
    }

    suspend fun updateNetworkSettings(localPort: Int, bindAllInterfaces: Boolean) {
        val clampedPort = localPort.coerceIn(1024, 65535)
        dataStore.edit { prefs ->
            prefs[KEY_LOCAL_PORT] = clampedPort
            prefs[KEY_BIND_ALL_INTERFACES] = bindAllInterfaces
        }
    }

    suspend fun updateTunnelProvider(provider: TunnelProviderType) {
        dataStore.edit { prefs ->
            prefs[KEY_TUNNEL_PROVIDER] = provider.name
        }
    }

    suspend fun updateRateLimitRpm(rpm: Int) {
        val sanitized = sanitizeRateLimitRpm(rpm)
        dataStore.edit { prefs ->
            prefs[KEY_RATE_LIMIT_RPM] = sanitized
        }
    }

    suspend fun updateNgrokSettings(
        authToken: String,
        customDomain: String,
        autoStart: Boolean,
        poolingEnabled: Boolean = false
    ) {
        val cleanToken = authToken.trim()
        val cleanDomain = sanitizeDomainHost(customDomain)
        dataStore.edit { prefs ->
            if (cleanToken.isBlank()) {
                prefs.remove(KEY_NGROK_TOKEN_ENC)
            } else {
                prefs[KEY_NGROK_TOKEN_ENC] = encrypt(cleanToken, AAD_NGROK)
            }
            prefs[KEY_NGROK_CUSTOM_DOMAIN] = cleanDomain
            prefs[KEY_NGROK_AUTO_START] = autoStart
            prefs[KEY_NGROK_POOLING_ENABLED] = poolingEnabled
        }
    }

    suspend fun updateNgrokPoolingEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NGROK_POOLING_ENABLED] = enabled
        }
    }

    suspend fun updateCloudflareSettings(
        tunnelToken: String,
        hostname: String
    ) {
        val cleanToken = tunnelToken.trim()
        val cleanHost = hostname.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')
        dataStore.edit { prefs ->
            if (cleanToken.isBlank()) {
                prefs.remove(KEY_CLOUDFLARE_TOKEN_ENC)
            } else {
                prefs[KEY_CLOUDFLARE_TOKEN_ENC] = encrypt(cleanToken, AAD_CLOUDFLARE)
            }
            prefs[KEY_CLOUDFLARE_HOSTNAME] = cleanHost
        }
    }

    suspend fun updateWakeLockMode(mode: WakeLockMode) {
        dataStore.edit { prefs ->
            prefs[KEY_WAKE_LOCK_MODE] = mode.name
        }
    }

    suspend fun updateExecutionTier(tier: ExecutionTier) {
        dataStore.edit { prefs ->
            prefs[KEY_EXECUTION_TIER] = tier.name
        }
    }

    suspend fun updateHitlTimeoutSec(seconds: Int) {
        val clamped = seconds.coerceIn(5, 120)
        dataStore.edit { prefs ->
            prefs[KEY_HITL_TIMEOUT_SEC] = clamped
        }
    }

    suspend fun setServiceDesiredRunning(running: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SERVICE_DESIRED_RUNNING] = running
        }
    }

    suspend fun updateActionVisualFxEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_ACTION_VISUAL_FX] = enabled
        }
    }

    suspend fun updatePillPosition(position: PillAnchorPosition, offsetYDp: Int) {
        val clampedY = offsetYDp.coerceIn(0, 48)
        dataStore.edit { prefs ->
            prefs[KEY_PILL_ANCHOR_POSITION] = position.name
            prefs[KEY_PILL_OFFSET_Y_DP] = clampedY
        }
    }

    suspend fun updateDarkTheme(darkTheme: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DARK_THEME] = darkTheme
        }
    }

    suspend fun updateGeminiApiKey(apiKey: String) {
        val clean = apiKey.trim()
        dataStore.edit { prefs ->
            if (clean.isBlank()) {
                prefs.remove(KEY_GEMINI_API_KEY_ENC)
            } else {
                prefs[KEY_GEMINI_API_KEY_ENC] = encrypt(clean, AAD_GEMINI)
            }
        }
    }

    suspend fun updateGeminiLiveModel(modelId: String) {
        val clean = modelId.trim().removePrefix("models/")
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_LIVE_MODEL] = clean
        }
    }

    suspend fun updateGeminiLiveVoiceName(voiceName: String) {
        val clean = voiceName.trim().ifBlank { DEFAULT_VOICE_NAME }
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_LIVE_VOICE_NAME] = clean
        }
    }

    suspend fun updateGeminiLiveFloatDockEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_LIVE_FLOAT_DOCK] = enabled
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
        private val AAD_CLOUDFLARE = "droidmcp.cloudflare.v1".toByteArray(Charsets.UTF_8)
        private val AAD_GEMINI = "droidmcp.gemini.v1".toByteArray(Charsets.UTF_8)

        const val DEFAULT_PORT = 8765
        const val DEFAULT_HITL_TIMEOUT_SEC = 15
        const val DEFAULT_RATE_LIMIT_RPM = 120
        const val DEFAULT_PILL_OFFSET_Y_DP = 4
        const val DEFAULT_VOICE_NAME = "Aoede"
        val ALLOWED_RATE_LIMIT_PRESETS = listOf(60, 120, 300, 0)

        fun sanitizeRateLimitRpm(rpm: Int): Int = when {
            rpm <= 0 -> 0
            else -> rpm.coerceIn(10, 10_000)
        }

        fun sanitizeDomainHost(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val withoutScheme = trimmed
                .replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")
                .trim()
            val hostOnly = withoutScheme
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .trim()
                .trimEnd('.', '/')
            return hostOnly.filterNot { it.isWhitespace() }
        }

        private val KEY_BEARER_TOKEN_ENC = stringPreferencesKey("mcp_bearer_token_enc")
        private val KEY_LOCAL_PORT = intPreferencesKey("local_port")
        private val KEY_BIND_ALL_INTERFACES = booleanPreferencesKey("bind_all_interfaces")
        private val KEY_TUNNEL_PROVIDER = stringPreferencesKey("tunnel_provider")
        private val KEY_NGROK_TOKEN_ENC = stringPreferencesKey("ngrok_auth_token_enc")
        private val KEY_NGROK_CUSTOM_DOMAIN = stringPreferencesKey("ngrok_custom_domain")
        private val KEY_NGROK_POOLING_ENABLED = booleanPreferencesKey("ngrok_pooling_enabled")
        private val KEY_CLOUDFLARE_TOKEN_ENC = stringPreferencesKey("cloudflare_tunnel_token_enc")
        private val KEY_CLOUDFLARE_HOSTNAME = stringPreferencesKey("cloudflare_hostname")
        private val KEY_NGROK_AUTO_START = booleanPreferencesKey("ngrok_auto_start")
        private val KEY_RATE_LIMIT_RPM = intPreferencesKey("rate_limit_rpm")
        private val KEY_WAKE_LOCK_MODE = stringPreferencesKey("wake_lock_mode")
        private val KEY_EXECUTION_TIER = stringPreferencesKey("execution_tier")
        private val KEY_HITL_TIMEOUT_SEC = intPreferencesKey("hitl_timeout_sec")
        private val KEY_SERVICE_DESIRED_RUNNING = booleanPreferencesKey("service_desired_running")
        private val KEY_ACTION_VISUAL_FX = booleanPreferencesKey("action_visual_fx_enabled")
        private val KEY_PILL_ANCHOR_POSITION = stringPreferencesKey("pill_anchor_position")
        private val KEY_PILL_OFFSET_Y_DP = intPreferencesKey("pill_offset_y_dp")
        private val KEY_DARK_THEME = booleanPreferencesKey("dark_theme")
        private val KEY_GEMINI_API_KEY_ENC = stringPreferencesKey("gemini_api_key_enc")
        private val KEY_GEMINI_LIVE_MODEL = stringPreferencesKey("gemini_live_model")
        private val KEY_GEMINI_LIVE_VOICE_NAME = stringPreferencesKey("gemini_live_voice_name")
        private val KEY_GEMINI_LIVE_FLOAT_DOCK = booleanPreferencesKey("gemini_live_float_dock_enabled")
    }
}
