package com.droidmcp.agent.di

import android.content.Context
import androidx.room.Room
import com.droidmcp.agent.accessibility.DeviceAutomationBridge
import com.droidmcp.agent.accessibility.DeviceToolExecutor
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.data.db.AuditLogDao
import com.droidmcp.agent.data.db.BlockedPackageDao
import com.droidmcp.agent.data.db.DroidMcpDatabase
import com.droidmcp.agent.data.db.MacroDao
import com.droidmcp.agent.data.db.PolicyRepository
import com.droidmcp.agent.data.db.ToolPolicyDao
import com.droidmcp.agent.domain.AppPrivacyMode
import com.droidmcp.agent.mcp.McpHttpServer
import com.droidmcp.agent.mcp.McpJsonRpcHandler
import com.droidmcp.agent.mcp.McpTrafficBus
import com.droidmcp.agent.mcp.MirrorFrameResult
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.AgentActivityBus
import com.droidmcp.agent.security.AuditSink
import com.droidmcp.agent.security.HitlPrompter
import com.droidmcp.agent.security.PolicyProvider
import com.droidmcp.agent.security.RoomAuditSink
import com.droidmcp.agent.security.RoomPolicyProvider
import com.droidmcp.agent.service.DynamicAgentOverlayController
import com.droidmcp.agent.service.SensitiveOverlayGuard
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): DroidMcpDatabase =
        Room.databaseBuilder(
            context,
            DroidMcpDatabase::class.java,
            "droidmcp_database.db"
        )
            .addMigrations(
                DroidMcpDatabase.MIGRATION_1_2,
                DroidMcpDatabase.MIGRATION_2_3
            )
            .fallbackToDestructiveMigration(dropAllTables = false)
            .build()

    @Provides
    fun provideToolPolicyDao(db: DroidMcpDatabase): ToolPolicyDao = db.toolPolicyDao()

    @Provides
    fun provideBlockedPackageDao(db: DroidMcpDatabase): BlockedPackageDao = db.blockedPackageDao()

    @Provides
    fun provideAuditLogDao(db: DroidMcpDatabase): AuditLogDao = db.auditLogDao()

    @Provides
    fun provideMacroDao(db: DroidMcpDatabase): MacroDao = db.macroDao()

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun provideDeviceToolExecutor(bridge: DeviceAutomationBridge): DeviceToolExecutor = bridge

    @Provides
    @Singleton
    fun providePolicyProvider(provider: RoomPolicyProvider): PolicyProvider = provider

    @Provides
    @Singleton
    fun provideAuditSink(sink: RoomAuditSink): AuditSink = sink

    @Provides
    @Singleton
    fun provideHitlPrompter(controller: DynamicAgentOverlayController): HitlPrompter = controller

    @Provides
    @Singleton
    fun provideAccessControlEngine(
        configStore: SecureConfigStore,
        policyProvider: PolicyProvider,
        auditSink: AuditSink,
        hitlPrompter: HitlPrompter,
        toolExecutor: DeviceToolExecutor,
        activityBus: AgentActivityBus,
        trafficBus: McpTrafficBus,
        macroRepository: com.droidmcp.agent.data.db.MacroRepository
    ): AccessControlEngine = AccessControlEngine(
        configProvider = { configStore.config.value },
        policyProvider = policyProvider,
        auditSink = auditSink,
        hitlPrompter = hitlPrompter,
        toolExecutor = toolExecutor,
        activityBus = activityBus,
        trafficBus = trafficBus,
        macroLookup = { name -> macroRepository.findByName(name) }
    )

    @Provides
    @Singleton
    fun provideMcpJsonRpcHandler(
        accessControlEngine: AccessControlEngine,
        policyProvider: PolicyProvider
    ): McpJsonRpcHandler = McpJsonRpcHandler(accessControlEngine, policyProvider)

    @Provides
    @Singleton
    fun provideMcpHttpServer(
        configStore: SecureConfigStore,
        rpcHandler: McpJsonRpcHandler,
        policyRepository: PolicyRepository,
        bridge: DeviceAutomationBridge
    ): McpHttpServer = McpHttpServer(
        configProvider = { configStore.config.value },
        rpcHandler = rpcHandler,
        mirrorFrameProvider = {
            val fg = bridge.getForegroundPackage()
            val isSystemSensitive = !fg.isNullOrBlank() && fg in SensitiveOverlayGuard.SYSTEM_SECURITY_PACKAGES
            val privacyMode = if (!fg.isNullOrBlank()) {
                policyRepository.getPackagePrivacyMode(fg)
            } else {
                AppPrivacyMode.FULL_CONTROL
            }
            if (isSystemSensitive || privacyMode == AppPrivacyMode.BLOCKED) {
                MirrorFrameResult.PrivacyBlocked
            } else {
                val bytes = bridge.captureMirrorJpegBytes()
                if (bytes != null && bytes.isNotEmpty()) {
                    MirrorFrameResult.Frame(bytes)
                } else {
                    MirrorFrameResult.Unavailable
                }
            }
        }
    )
}
