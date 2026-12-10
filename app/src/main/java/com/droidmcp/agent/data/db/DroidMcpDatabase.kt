package com.droidmcp.agent.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ToolPolicyEntity::class,
        BlockedPackageEntity::class,
        AuditLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class DroidMcpDatabase : RoomDatabase() {
    abstract fun toolPolicyDao(): ToolPolicyDao
    abstract fun blockedPackageDao(): BlockedPackageDao
    abstract fun auditLogDao(): AuditLogDao
}

object DefaultBlockedPackages {
    val entries: List<BlockedPackageEntity> = listOf(
        BlockedPackageEntity("com.google.android.apps.nbu.paisa.user", "Google Pay (India)", true, true),
        BlockedPackageEntity("com.google.android.apps.walletnfcrel", "Google Wallet", true, true),
        BlockedPackageEntity("com.phonepe.app", "PhonePe", true, true),
        BlockedPackageEntity("net.one97.paytm", "Paytm", true, true),
        BlockedPackageEntity("com.android.vending", "Google Play Billing", true, true),
        BlockedPackageEntity("com.google.android.apps.authenticator2", "Google Authenticator", true, true),
        BlockedPackageEntity("com.authy.authy", "Twilio Authy", true, true),
        BlockedPackageEntity("com.azure.authenticator", "Microsoft Authenticator", true, true),
        BlockedPackageEntity("com.onepassword.android", "1Password", true, true),
        BlockedPackageEntity("com.x8bit.bitwarden", "Bitwarden", true, true),
        BlockedPackageEntity("com.lastpass.lpandroid", "LastPass", true, true),
        BlockedPackageEntity("com.chase.sig.android", "Chase Mobile", true, true),
        BlockedPackageEntity("com.infonow.bofa", "Bank of America", true, true),
        BlockedPackageEntity("com.wf.wellsfargomobile", "Wells Fargo Mobile", true, true),
        BlockedPackageEntity("com.paypal.android.p2pmobile", "PayPal", true, true),
        BlockedPackageEntity("com.venmo", "Venmo", true, true),
        BlockedPackageEntity("com.squareup.cash", "Cash App", true, true),
        BlockedPackageEntity("in.org.npci.upiapp", "BHIM UPI", true, true),
        BlockedPackageEntity("com.csam.icici.bank.imobile", "iMobile Pay", true, true),
        BlockedPackageEntity("com.sbi.lotusintouch", "YONO SBI", true, true)
    )
}
