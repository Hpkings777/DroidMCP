package com.droidmcp.agent.data.db

import com.droidmcp.agent.domain.McpToolSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PolicyRepository @Inject constructor(
    private val toolPolicyDao: ToolPolicyDao,
    private val blockedPackageDao: BlockedPackageDao
) {
    val toolPolicies: Flow<List<ToolPolicyEntity>> = toolPolicyDao.observeAll()
    val enabledToolCount: Flow<Int> = toolPolicyDao.observeEnabledCount()
    val blockedPackages: Flow<List<BlockedPackageEntity>> = blockedPackageDao.observeAll()

    suspend fun ensureSeeded(toolCatalog: List<McpToolSpec>) {
        val seedPolicies = toolCatalog.map { spec ->
            ToolPolicyEntity(
                toolName = spec.name,
                category = spec.category.name,
                description = spec.description,
                requiredPermission = spec.requiredPermission,
                enabled = spec.defaultEnabled,
                requiresHitl = spec.defaultRequiresHitl
            )
        }
        toolPolicyDao.insertIfAbsent(seedPolicies)
        blockedPackageDao.insertIfAbsent(DefaultBlockedPackages.entries)
    }

    suspend fun getPolicy(toolName: String): ToolPolicyEntity? = toolPolicyDao.getByName(toolName)

    suspend fun getAllPolicies(): List<ToolPolicyEntity> = toolPolicyDao.getAll()

    suspend fun setToolEnabled(toolName: String, enabled: Boolean) {
        toolPolicyDao.updateEnabled(toolName, enabled)
    }

    suspend fun setToolRequiresHitl(toolName: String, requiresHitl: Boolean) {
        toolPolicyDao.updateRequiresHitl(toolName, requiresHitl)
    }

    suspend fun resetToolPoliciesToDefaults(toolCatalog: List<McpToolSpec>) {
        toolCatalog.forEach { spec ->
            toolPolicyDao.upsert(
                ToolPolicyEntity(
                    toolName = spec.name,
                    category = spec.category.name,
                    description = spec.description,
                    requiredPermission = spec.requiredPermission,
                    enabled = spec.defaultEnabled,
                    requiresHitl = spec.defaultRequiresHitl
                )
            )
        }
    }

    suspend fun requireHitlOnMutatingTools(toolCatalog: List<McpToolSpec>) {
        toolCatalog.forEach { spec ->
            if (spec.isMutating) {
                toolPolicyDao.updateRequiresHitl(spec.name, true)
            }
        }
    }

    suspend fun isPackageBlocked(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (blockedPackageDao.isBlocked(packageName)) return true
        val lower = packageName.lowercase()
        val enabled = blockedPackageDao.getEnabledPackages()
        return enabled.any { entry ->
            val pattern = entry.packageName.lowercase()
            lower == pattern || (pattern.endsWith(".*") && lower.startsWith(pattern.removeSuffix("*")))
        }
    }

    suspend fun addBlockedPackage(packageName: String, label: String) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank()) return
        val cleanLabel = label.trim().ifBlank { cleanPkg }
        blockedPackageDao.upsert(
            BlockedPackageEntity(
                packageName = cleanPkg,
                label = cleanLabel,
                enabled = true,
                isDefault = false
            )
        )
    }

    suspend fun setBlockedPackageEnabled(packageName: String, enabled: Boolean) {
        blockedPackageDao.updateEnabled(packageName, enabled)
    }

    suspend fun removeBlockedPackage(packageName: String) {
        blockedPackageDao.deleteByPackageName(packageName)
    }
}

@Singleton
class AuditRepository @Inject constructor(
    private val auditLogDao: AuditLogDao
) {
    private val prettyJson = Json { prettyPrint = true }

    val recentLogs: Flow<List<AuditLogEntity>> = auditLogDao.observeRecent(250)

    suspend fun record(
        toolName: String,
        method: String,
        sanitizedArgs: String,
        responsePreview: String,
        status: String,
        durationMs: Long,
        clientIp: String
    ) {
        auditLogDao.insert(
            AuditLogEntity(
                timestampMs = System.currentTimeMillis(),
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs.take(2000),
                responsePreview = responsePreview.take(4000),
                status = status,
                durationMs = durationMs,
                clientIp = clientIp
            )
        )
        auditLogDao.pruneOldLogs()
    }

    suspend fun clearAll() {
        auditLogDao.clearAll()
    }

    suspend fun exportAsJson(): String {
        val logs = auditLogDao.getRecent(500)
        return prettyJson.encodeToString(logs)
    }

    suspend fun exportAsCsv(): String {
        val logs = auditLogDao.getRecent(500)
        return formatAsCsv(logs)
    }

    companion object {
        const val CSV_HEADER = "id,timestamp_ms,tool_name,method,status,duration_ms,client_ip,sanitized_args,response_preview"

        fun formatAsCsv(logs: List<AuditLogEntity>): String = buildString {
            appendLine(CSV_HEADER)
            for (log in logs) {
                append(log.id).append(',')
                append(log.timestampMs).append(',')
                append(escapeCsvCell(log.toolName)).append(',')
                append(escapeCsvCell(log.method)).append(',')
                append(escapeCsvCell(log.status)).append(',')
                append(log.durationMs).append(',')
                append(escapeCsvCell(log.clientIp)).append(',')
                append(escapeCsvCell(log.sanitizedArgs)).append(',')
                appendLine(escapeCsvCell(log.responsePreview))
            }
        }

        fun escapeCsvCell(value: String): String {
            val normalized = value.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
            // Neutralize spreadsheet formula triggers if cell starts with =, +, -, @
            val safe = if (normalized.isNotEmpty() && normalized[0] in charArrayOf('=', '+', '-', '@')) {
                "'$normalized"
            } else {
                normalized
            }
            val needsQuoting = safe.contains(',') || safe.contains('"') || safe.contains('\n')
            return if (needsQuoting) {
                "\"${safe.replace("\"", "\"\"")}\""
            } else {
                safe
            }
        }
    }
}
