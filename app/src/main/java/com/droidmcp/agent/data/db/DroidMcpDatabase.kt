package com.droidmcp.agent.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ToolPolicyEntity::class,
        BlockedPackageEntity::class,
        AuditLogEntity::class,
        MacroEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class DroidMcpDatabase : RoomDatabase() {
    abstract fun toolPolicyDao(): ToolPolicyDao
    abstract fun blockedPackageDao(): BlockedPackageDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun macroDao(): MacroDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `macros` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `stepsJson` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `blocked_packages` ADD COLUMN `privacyMode` TEXT NOT NULL DEFAULT 'BLOCKED'")
                db.execSQL("ALTER TABLE `audit_logs` ADD COLUMN `tapX` INTEGER")
                db.execSQL("ALTER TABLE `audit_logs` ADD COLUMN `tapY` INTEGER")
            }
        }
    }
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
