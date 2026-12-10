package com.droidmcp.agent.mcp

import androidx.compose.runtime.Immutable
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

enum class McpClientPreset(
    val displayName: String,
    val fileHint: String
) {
    OPENCODE("OpenCode", "opencode.json"),
    CLAUDE_DESKTOP("Claude", "claude_desktop_config.json"),
    CURSOR("Cursor", ".cursor/mcp.json")
}

@Immutable
class QrMatrix(
    val size: Int,
    val modules: BooleanArray
) {
    operator fun get(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        return modules[y * size + x]
    }
}

object QrCodeMatrixEncoder {
    fun encode(content: String): QrMatrix? {
        if (content.isBlank()) return null
        return runCatching {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            // Request minimal module size (0x0) so ZXing returns 1 bit per QR module with zero blur/upscaling artifacts.
            val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
            val width = bitMatrix.width
            val height = bitMatrix.height
            val side = maxOf(width, height)
            val modules = BooleanArray(side * side)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    modules[y * side + x] = bitMatrix.get(x, y)
                }
            }
            QrMatrix(size = side, modules = modules)
        }.getOrNull()
    }
}

object McpClientPresets {
    private val prettyJson = Json { prettyPrint = true }
    private val compactJson = Json { prettyPrint = false }

    fun buildConfigJson(
        preset: McpClientPreset,
        endpointBase: String,
        bearerToken: String
    ): String {
        val cleanBase = endpointBase.trimEnd('/')
        val mcpUrl = "$cleanBase/mcp"
        val authHeader = "Bearer $bearerToken"

        val obj: JsonObject = when (preset) {
            McpClientPreset.OPENCODE -> buildJsonObject {
                putJsonObject("mcp") {
                    putJsonObject("droidmcp-android") {
                        put("type", "remote")
                        put("url", mcpUrl)
                        putJsonObject("headers") {
                            put("Authorization", authHeader)
                        }
                        put("enabled", true)
                    }
                }
            }

            McpClientPreset.CLAUDE_DESKTOP -> buildJsonObject {
                putJsonObject("mcpServers") {
                    putJsonObject("droidmcp-android") {
                        put("url", mcpUrl)
                        put("transport", "streamable-http")
                        putJsonObject("headers") {
                            put("Authorization", authHeader)
                        }
                    }
                }
            }

            McpClientPreset.CURSOR -> buildJsonObject {
                putJsonObject("mcpServers") {
                    putJsonObject("droidmcp-android") {
                        put("url", mcpUrl)
                        putJsonObject("headers") {
                            put("Authorization", authHeader)
                        }
                    }
                }
            }
        }
        return prettyJson.encodeToString(JsonObject.serializer(), obj)
    }

    /**
     * Generates a QR pairing payload. Defaults to URL-only so shoulder-surfing or
     * screenshots never accidentally expose the Bearer token unless the user explicitly opts in.
     */
    fun buildQrPairingPayload(
        endpointBase: String,
        bearerToken: String,
        includeToken: Boolean = false
    ): String {
        val mcpUrl = "${endpointBase.trimEnd('/')}/mcp"
        if (!includeToken) return mcpUrl
        val obj = buildJsonObject {
            put("url", mcpUrl)
            put("transport", "streamable-http")
            put("token", bearerToken)
        }
        return compactJson.encodeToString(JsonObject.serializer(), obj)
    }
}
