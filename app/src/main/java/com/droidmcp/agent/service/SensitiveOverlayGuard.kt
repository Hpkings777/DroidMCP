package com.droidmcp.agent.service

import com.droidmcp.agent.accessibility.McpAccessibilityService
import com.droidmcp.agent.data.db.BlockedPackageEntity
import com.droidmcp.agent.data.db.PolicyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monitors the live foreground package against both the user's Privacy Shield blocked list
 * (password managers, banking/UPI apps) and Android system security dialogs (PermissionController,
 * PackageInstaller, CredentialManager, BiometricPrompt).
 *
 * When [isSensitiveForeground] is `true`, BOTH [DynamicAgentOverlayController] and
 * [com.droidmcp.agent.ui.fx.ToolActionFxOverlayController] completely detach their
 * `TYPE_APPLICATION_OVERLAY` windows from `WindowManager` (`removeViewImmediate`) so Android's
 * tapjacking guard (`FLAG_WINDOW_IS_OBSCURED` / `filterTouchesWhenObscured`) NEVER drops the
 * human user's own touches.
 */
@Singleton
class SensitiveOverlayGuard internal constructor(
    foregroundPackageFlow: Flow<String?>,
    blockedPackagesFlow: Flow<List<BlockedPackageEntity>>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    @Inject
    constructor(
        policyRepository: PolicyRepository
    ) : this(
        foregroundPackageFlow = McpAccessibilityService.currentForegroundPackage,
        blockedPackagesFlow = policyRepository.blockedPackages
    )

    val isSensitiveForeground: StateFlow<Boolean> = combine(
        foregroundPackageFlow,
        blockedPackagesFlow
    ) { pkg, blocked ->
        isSensitivePackage(pkg, blocked)
    }
        .distinctUntilChanged()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = false
        )

    companion object {
        /**
         * System security / permission / installer / biometric UI packages that enforce
         * `filterTouchesWhenObscured = true` on Android and must NEVER have any overlay above them.
         */
        val SYSTEM_SECURITY_PACKAGES: Set<String> = setOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.credentialmanager",
            "com.google.android.gms.auth",
            "com.android.settings.biometrics",
            "com.samsung.android.biometrics.app.setting",
            "com.samsung.android.authfw",
            "com.miui.permcenter",
            "com.miui.securitycenter",
            "com.oplus.securitypermission",
            "com.coloros.securitypermission",
            "com.android.systemui.biometrics"
        )

        fun isSensitivePackage(
            packageName: String?,
            blockedPackages: List<BlockedPackageEntity>
        ): Boolean {
            if (packageName.isNullOrBlank()) return false
            val lower = packageName.trim().lowercase()
            if (lower in SYSTEM_SECURITY_PACKAGES) return true
            if (SYSTEM_SECURITY_PACKAGES.any { sec -> lower.startsWith("$sec.") }) return true

            return blockedPackages.any { entry ->
                if (entry.resolvedPrivacyMode() != com.droidmcp.agent.domain.AppPrivacyMode.BLOCKED) return@any false
                val pattern = entry.packageName.trim().lowercase()
                if (pattern.isEmpty()) return@any false
                lower == pattern || (pattern.endsWith(".*") && lower.startsWith(pattern.removeSuffix("*")))
            }
        }
    }
}
