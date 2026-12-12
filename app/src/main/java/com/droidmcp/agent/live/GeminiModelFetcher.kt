package com.droidmcp.agent.live

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches Gemini Live-compatible models (`supportedGenerationMethods` includes `bidiGenerateContent`)
 * for the user's API key using the `x-goog-api-key` header (never leaking the key in query URLs or logs).
 */
@Singleton
class GeminiModelFetcher @Inject constructor(
    baseOkHttpClient: OkHttpClient
) {
    private val httpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchLiveModels(apiKey: String): Result<List<GeminiLiveModelInfo>> =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Enter your Gemini API key first."))
            }

            runCatching {
                val request = Request.Builder()
                    .url(GeminiLiveProtocol.MODELS_ENDPOINT)
                    .header("x-goog-api-key", cleanKey)
                    .header("Accept", "application/json")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val apiMessage = extractGoogleApiError(body)
                        val friendly = when (response.code) {
                            400, 401, 403 -> "Invalid or unauthorized Gemini API key (${response.code})${apiMessage?.let { ": $it" }.orEmpty()}"
                            429 -> "Gemini API quota/rate limit exceeded (429). Try again shortly or check AI Studio quota."
                            else -> "Failed to fetch models (HTTP ${response.code})${apiMessage?.let { ": $it" }.orEmpty()}"
                        }
                        throw IllegalStateException(GeminiLiveProtocol.redactApiKey(friendly, cleanKey))
                    }

                    val liveModels = GeminiLiveProtocol.parseLiveModelsResponse(body)
                    if (liveModels.isEmpty()) {
                        throw IllegalStateException(
                            "No Voice Control (bidiGenerateContent) models were returned for this API key."
                        )
                    }
                    liveModels
                }
            }
        }

    private fun extractGoogleApiError(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content?.trim()
        }.getOrNull()
    }
}
