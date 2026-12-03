package com.khayali.kni.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        HostOverrideEntity::class,
        TrafficEntity::class,
        DnsProfileEntity::class,
        DnsHistoryEntity::class,
        DnsCacheEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class KniDatabase : RoomDatabase() {
    abstract fun hostOverrideDao(): HostOverrideDao
    abstract fun trafficDao(): TrafficDao
    abstract fun dnsProfileDao(): DnsProfileDao
    abstract fun dnsHistoryDao(): DnsHistoryDao
    abstract fun dnsCacheDao(): DnsCacheDao

    companion object {
        /** Adds Phase 2 rule metadata without discarding existing Phase 1A mappings. */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN backupIps TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN expiresAt INTEGER")
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN failoverEnabled INTEGER NOT NULL DEFAULT 1")
            }
        }

        /** Adds DNS Profiles, History and TTL Cache without recreating Phase 1A/2 tables. */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS dns_profiles (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        profileKey TEXT NOT NULL,
                        name TEXT NOT NULL,
                        protocol TEXT NOT NULL,
                        serverAddress TEXT,
                        port INTEGER NOT NULL,
                        dohUrl TEXT,
                        tlsHostname TEXT,
                        bootstrapIps TEXT NOT NULL DEFAULT '',
                        timeoutMs INTEGER NOT NULL DEFAULT 3000,
                        retries INTEGER NOT NULL DEFAULT 1,
                        failoverEnabled INTEGER NOT NULL DEFAULT 1,
                        strictMode INTEGER NOT NULL DEFAULT 0,
                        dnssecEnabled INTEGER NOT NULL DEFAULT 0,
                        enabled INTEGER NOT NULL DEFAULT 0,
                        isPrimary INTEGER NOT NULL DEFAULT 0,
                        isBackup INTEGER NOT NULL DEFAULT 0,
                        builtIn INTEGER NOT NULL DEFAULT 0,
                        lastStatus TEXT NOT NULL DEFAULT 'NEVER_TESTED',
                        lastError TEXT,
                        lastTestAt INTEGER,
                        notes TEXT,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )""",
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_dns_profiles_profileKey ON dns_profiles(profileKey)",
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_dns_profiles_enabled_isPrimary_isBackup ON dns_profiles(enabled, isPrimary, isBackup)",
                )
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS dns_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        queryName TEXT NOT NULL,
                        queryType INTEGER NOT NULL,
                        responseCode INTEGER,
                        responseText TEXT NOT NULL,
                        ttlSeconds INTEGER,
                        profileId INTEGER,
                        profileName TEXT NOT NULL,
                        resolverAddress TEXT NOT NULL,
                        transport TEXT NOT NULL,
                        elapsedMs INTEGER NOT NULL,
                        cacheHit INTEGER NOT NULL,
                        validationStatus TEXT NOT NULL,
                        sourceUid INTEGER,
                        failureReason TEXT
                    )""",
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_dns_history_timestamp ON dns_history(timestamp)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_dns_history_queryName ON dns_history(queryName)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_dns_history_profileId ON dns_history(profileId)")
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS dns_cache (
                        queryName TEXT NOT NULL,
                        queryType INTEGER NOT NULL,
                        responseCode INTEGER NOT NULL,
                        answersText TEXT NOT NULL,
                        ttlSeconds INTEGER NOT NULL,
                        profileId INTEGER,
                        profileName TEXT NOT NULL,
                        resolverAddress TEXT NOT NULL,
                        transport TEXT NOT NULL,
                        validationStatus TEXT NOT NULL,
                        storedAt INTEGER NOT NULL,
                        expiresAt INTEGER NOT NULL,
                        PRIMARY KEY(queryName, queryType)
                    )""",
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_dns_cache_expiresAt ON dns_cache(expiresAt)")
            }
        }

        /** Adds local traffic Favorite/Remark metadata without deleting existing records. */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE traffic ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE traffic ADD COLUMN remark TEXT")
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_traffic_favorite_createdAt ON traffic(favorite, createdAt)",
                )
            }
        }

        /** Adds nullable TLS ClientHello metadata without changing existing captured traffic. */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE traffic ADD COLUMN tlsVersion TEXT")
                database.execSQL("ALTER TABLE traffic ADD COLUMN tlsSni TEXT")
                database.execSQL("ALTER TABLE traffic ADD COLUMN tlsAlpn TEXT")
                database.execSQL("ALTER TABLE traffic ADD COLUMN tlsCipherSuites TEXT")
                database.execSQL("ALTER TABLE traffic ADD COLUMN tlsHandshakeStatus TEXT")
            }
        }

        /** Adds bounded WebSocket frame/message JSON without altering existing traffic. */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE traffic ADD COLUMN webSocketDataJson TEXT")
            }
        }
    }
}
