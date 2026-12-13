package com.droidmcp.agent.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.droidmcp.agent.domain.AppPrivacyMode
import kotlinx.serialization.Serializable

@Entity(tableName = "tool_policies")
data class ToolPolicyEntity(
    @PrimaryKey val toolName: String,
    val category: String,
    val description: String,
    val requiredPermission: String,
    val enabled: Boolean,
    val requiresHitl: Boolean
)

@Entity(tableName = "blocked_packages")
data class BlockedPackageEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val enabled: Boolean = true,
    val isDefault: Boolean = false,
    val privacyMode: String = AppPrivacyMode.BLOCKED.name
) {
    fun resolvedPrivacyMode(): AppPrivacyMode {
        val parsed = runCatching { AppPrivacyMode.valueOf(privacyMode) }.getOrNull()
        if (parsed == AppPrivacyMode.READ_ONLY) return AppPrivacyMode.READ_ONLY
        if (!enabled) return AppPrivacyMode.FULL_CONTROL
        return parsed ?: AppPrivacyMode.BLOCKED
    }
}

@Serializable
@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val toolName: String,
    val method: String,
    val sanitizedArgs: String,
    val responsePreview: String,
    val status: String,
    val durationMs: Long,
    val clientIp: String,
    val tapX: Int? = null,
    val tapY: Int? = null
)

@Serializable
@Entity(tableName = "macros")
data class MacroEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val description: String = "",
    val stepsJson: String,
    val createdAtMs: Long = System.currentTimeMillis()
)
