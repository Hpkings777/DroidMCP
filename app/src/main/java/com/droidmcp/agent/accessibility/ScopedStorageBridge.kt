package com.droidmcp.agent.accessibility

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Policy-compliant Scoped Storage file & media bridge (Android 10+ / API 29+).
 * Never requests legacy `READ_EXTERNAL_STORAGE` or broad `READ_MEDIA_*` permissions.
 */
@Singleton
class ScopedStorageBridge @Inject constructor(
    @ApplicationContext private val context: Context
) {

    fun saveFileToDownloads(args: JsonObject): ToolExecutionResult {
        val rawName = args.stringArg("filename")?.trim().orEmpty()
        val safeName = sanitizeFilename(rawName)
            ?: return errorResult("Provide a valid 'filename' (no path separators or '..').")

        val content = args.stringArg("content")
            ?: return errorResult("Missing required argument: 'content'.")
        val isBase64 = args.boolArg("is_base64", false)
        val mimeType = args.stringArg("mime_type")?.trim()?.takeIf { it.isNotBlank() }
            ?: guessMimeType(safeName)

        val bytes = try {
            if (isBase64) {
                Base64.decode(content, Base64.DEFAULT)
            } else {
                content.toByteArray(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            return errorResult("Invalid file content encoding: ${e.message}")
        }

        if (bytes.size > MAX_SAVE_BYTES) {
            return errorResult("File exceeds 5 MB safety limit (${bytes.size} bytes).")
        }

        return runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/DroidMCP")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
            }
            val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return errorResult("Failed creating entry in Downloads via MediaStore.")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: return errorResult("Failed opening output stream for Downloads file.")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, doneValues, null, null)
                }
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }

            textResult(
                buildJsonObject {
                    put("success", true)
                    put("filename", safeName)
                    put("mime_type", mimeType)
                    put("bytes_written", bytes.size)
                    put("relative_path", "${Environment.DIRECTORY_DOWNLOADS}/DroidMCP/$safeName")
                    put("content_uri", uri.toString())
                }.toString(),
                "Saved $safeName (${bytes.size} bytes) to Downloads/DroidMCP"
            )
        }.getOrElse { err ->
            errorResult("Failed saving file to Downloads: ${err.message}")
        }
    }

    fun getLatestMediaInfo(args: JsonObject): ToolExecutionResult {
        val collection = args.stringArg("collection")?.trim()?.lowercase() ?: "downloads"
        val limit = args.intArg("limit", 10).coerceIn(1, 30)

        val targets: List<Pair<String, Uri>> = when (collection) {
            "downloads" -> listOf("downloads" to MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            "images" -> listOf("images" to MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            "all" -> listOf(
                "downloads" to MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "images" to MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            )
            else -> return errorResult("Invalid collection '$collection'. Use 'downloads', 'images', or 'all'.")
        }

        val items = mutableListOf<JsonObject>()
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED
        )

        for ((kind, uri) in targets) {
            runCatching {
                resolver.query(
                    uri,
                    projection,
                    null,
                    null,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val dateIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    var taken = 0
                    while (cursor.moveToNext() && taken < limit) {
                        val id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                        val modifiedSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        items.add(
                            buildJsonObject {
                                put("collection", kind)
                                put("id", id)
                                put("display_name", name)
                                put("mime_type", mime)
                                put("size_bytes", size)
                                put("date_modified_sec", modifiedSec)
                                put("content_uri", Uri.withAppendedPath(uri, id.toString()).toString())
                            }
                        )
                        taken++
                    }
                }
            }
        }

        val payload = buildJsonObject {
            put("collection", collection)
            put("count", items.size)
            put("items", buildJsonArray { items.take(limit).forEach { add(it) } })
        }
        return textResult(payload.toString(), "Found ${items.size} $collection media items")
    }

    private fun textResult(text: String, summary: String) = ToolExecutionResult(
        isError = false,
        content = listOf(McpContentItem(type = "text", text = text)),
        summary = summary
    )

    private fun errorResult(message: String) = ToolExecutionResult(
        isError = true,
        content = listOf(McpContentItem(type = "text", text = message)),
        summary = message
    )

    private fun JsonObject.stringArg(key: String): String? =
        this[key]?.jsonPrimitive?.content?.takeIf { it != "null" }

    private fun JsonObject.boolArg(key: String, default: Boolean): Boolean =
        this[key]?.jsonPrimitive?.booleanOrNull ?: default

    private fun JsonObject.intArg(key: String, default: Int): Int =
        this[key]?.jsonPrimitive?.intOrNull ?: default

    companion object {
        private const val MAX_SAVE_BYTES = 5 * 1024 * 1024 // 5 MB

        private val SAFE_FILENAME_REGEX = Regex("""^[A-Za-z0-9][A-Za-z0-9._\-\s]{0,119}$""")

        fun sanitizeFilename(raw: String): String? {
            val clean = raw.trim()
            if (clean.isEmpty() || clean.contains('/') || clean.contains('\\') || clean.contains("..")) {
                return null
            }
            if (!SAFE_FILENAME_REGEX.matches(clean)) return null
            return clean
        }

        fun guessMimeType(filename: String): String = when (filename.substringAfterLast('.', "").lowercase()) {
            "txt", "log", "md" -> "text/plain"
            "json" -> "application/json"
            "csv" -> "text/csv"
            "html", "htm" -> "text/html"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }
}
