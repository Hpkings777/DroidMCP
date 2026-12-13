package com.droidmcp.agent.data.db

import com.droidmcp.agent.domain.AppPrivacyMode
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

    suspend fun getPackagePrivacyMode(packageName: String?): AppPrivacyMode {
        if (packageName.isNullOrBlank()) return AppPrivacyMode.FULL_CONTROL
        val lower = packageName.trim().lowercase()
        val enabled = blockedPackageDao.getEnabledPackages()
        var matchedMode: AppPrivacyMode = AppPrivacyMode.FULL_CONTROL
        for (entry in enabled) {
            val pattern = entry.packageName.trim().lowercase()
            if (pattern.isEmpty()) continue
            val matches = lower == pattern || (pattern.endsWith(".*") && lower.startsWith(pattern.removeSuffix("*")))
            if (matches) {
                val mode = entry.resolvedPrivacyMode()
                if (mode == AppPrivacyMode.BLOCKED) return AppPrivacyMode.BLOCKED
                if (mode == AppPrivacyMode.READ_ONLY) matchedMode = AppPrivacyMode.READ_ONLY
            }
        }
        return matchedMode
    }

    suspend fun isPackageBlocked(packageName: String?): Boolean {
        return getPackagePrivacyMode(packageName) == AppPrivacyMode.BLOCKED
    }

    suspend fun addBlockedPackage(
        packageName: String,
        label: String,
        mode: AppPrivacyMode = AppPrivacyMode.BLOCKED
    ) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank()) return
        val cleanLabel = label.trim().ifBlank { cleanPkg }
        blockedPackageDao.upsert(
            BlockedPackageEntity(
                packageName = cleanPkg,
                label = cleanLabel,
                enabled = mode != AppPrivacyMode.FULL_CONTROL,
                isDefault = false,
                privacyMode = mode.name
            )
        )
    }

    suspend fun setBlockedPackageEnabled(packageName: String, enabled: Boolean) {
        blockedPackageDao.updatePrivacyMode(
            packageName = packageName,
            privacyMode = if (enabled) AppPrivacyMode.BLOCKED.name else AppPrivacyMode.FULL_CONTROL.name,
            enabled = enabled
        )
    }

    suspend fun setPackagePrivacyMode(packageName: String, mode: AppPrivacyMode) {
        blockedPackageDao.updatePrivacyMode(
            packageName = packageName,
            privacyMode = mode.name,
            enabled = mode != AppPrivacyMode.FULL_CONTROL
        )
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
        clientIp: String,
        tapX: Int? = null,
        tapY: Int? = null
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
                clientIp = clientIp,
                tapX = tapX,
                tapY = tapY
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

@Singleton
class MacroRepository @Inject constructor(
    private val macroDao: MacroDao
) {
    val macros: Flow<List<MacroEntity>> = macroDao.observeAll()

    suspend fun getAll(): List<MacroEntity> = macroDao.getAll()

    suspend fun findByName(name: String): MacroEntity? = macroDao.findByName(name.trim())

    suspend fun saveMacro(
        name: String,
        description: String,
        steps: List<com.droidmcp.agent.mcp.MacroStep>
    ): Long {
        val cleanName = name.trim().take(60)
        require(cleanName.isNotEmpty()) { "Macro name cannot be empty." }
        require(steps.isNotEmpty()) { "Macro must contain at least one step." }
        val existing = macroDao.findByName(cleanName)
        val entity = MacroEntity(
            id = existing?.id ?: 0L,
            name = cleanName,
            description = description.trim().take(200),
            stepsJson = com.droidmcp.agent.mcp.MacroRecorder.encodeSteps(steps),
            createdAtMs = System.currentTimeMillis()
        )
        return macroDao.upsert(entity)
    }

    suspend fun deleteMacro(id: Long) {
        macroDao.deleteById(id)
    }
}
