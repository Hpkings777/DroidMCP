package com.droidmcp.agent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ToolPolicyDao {
    @Query("SELECT * FROM tool_policies ORDER BY category ASC, toolName ASC")
    fun observeAll(): Flow<List<ToolPolicyEntity>>

    @Query("SELECT * FROM tool_policies")
    suspend fun getAll(): List<ToolPolicyEntity>

    @Query("SELECT * FROM tool_policies WHERE toolName = :toolName LIMIT 1")
    suspend fun getByName(toolName: String): ToolPolicyEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(policies: List<ToolPolicyEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(policy: ToolPolicyEntity)

    @Query("UPDATE tool_policies SET enabled = :enabled WHERE toolName = :toolName")
    suspend fun updateEnabled(toolName: String, enabled: Boolean)

    @Query("UPDATE tool_policies SET requiresHitl = :requiresHitl WHERE toolName = :toolName")
    suspend fun updateRequiresHitl(toolName: String, requiresHitl: Boolean)

    @Query("SELECT COUNT(*) FROM tool_policies WHERE enabled = 1")
    fun observeEnabledCount(): Flow<Int>
}

@Dao
interface BlockedPackageDao {
    @Query("SELECT * FROM blocked_packages ORDER BY label ASC")
    fun observeAll(): Flow<List<BlockedPackageEntity>>

    @Query("SELECT * FROM blocked_packages WHERE enabled = 1")
    suspend fun getEnabledPackages(): List<BlockedPackageEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM blocked_packages WHERE packageName = :packageName AND enabled = 1)")
    suspend fun isBlocked(packageName: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(packages: List<BlockedPackageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BlockedPackageEntity)

    @Query("UPDATE blocked_packages SET enabled = :enabled WHERE packageName = :packageName")
    suspend fun updateEnabled(packageName: String, enabled: Boolean)

    @Query("UPDATE blocked_packages SET privacyMode = :privacyMode, enabled = :enabled WHERE packageName = :packageName")
    suspend fun updatePrivacyMode(packageName: String, privacyMode: String, enabled: Boolean)

    @Query("DELETE FROM blocked_packages WHERE packageName = :packageName")
    suspend fun deleteByPackageName(packageName: String)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 250): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 500): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: AuditLogEntity): Long

    @Query("DELETE FROM audit_logs")
    suspend fun clearAll()

    @Query("DELETE FROM audit_logs WHERE id NOT IN (SELECT id FROM audit_logs ORDER BY timestampMs DESC LIMIT 1000)")
    suspend fun pruneOldLogs()
}

@Dao
interface MacroDao {
    @Query("SELECT * FROM macros ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<MacroEntity>>

    @Query("SELECT * FROM macros ORDER BY createdAtMs DESC")
    suspend fun getAll(): List<MacroEntity>

    @Query("SELECT * FROM macros WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findByName(name: String): MacroEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(macro: MacroEntity): Long

    @Query("DELETE FROM macros WHERE id = :id")
    suspend fun deleteById(id: Long)
}
