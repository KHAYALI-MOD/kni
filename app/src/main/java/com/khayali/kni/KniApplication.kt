package com.khayali.kni

import android.app.Application
import androidx.room.Room
import com.khayali.kni.db.KniDatabase
import com.khayali.kni.dns.DnsNetworkBinding
import com.khayali.kni.dns.DnsProfileEngine
import com.khayali.kni.dns.DnsWireTransport
import com.khayali.kni.dns.DnsResolverEngine
import com.khayali.kni.net.DefaultOutboundConnectionManager
import com.khayali.kni.net.HostOverrideEngine
import com.khayali.kni.net.ResolutionPipeline
import com.khayali.kni.http.HttpRequestEngine
import com.khayali.kni.tls.AndroidCaMaterialStore
import com.khayali.kni.tls.AndroidKeyStoreAesKeyProvider
import com.khayali.kni.tls.AesGcmPrivateKeyProtector
import com.khayali.kni.tls.CertificateAuthorityManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class KniApplication : Application() {
    private val databaseLock = Any()

    @Volatile
    private var databaseInstance: KniDatabase? = null

    val database: KniDatabase
        get() = synchronized(databaseLock) {
            databaseInstance ?: Room.databaseBuilder(
                applicationContext,
                KniDatabase::class.java,
                "kni.db",
            )
                .addMigrations(KniDatabase.MIGRATION_1_2, KniDatabase.MIGRATION_2_3, KniDatabase.MIGRATION_3_4, KniDatabase.MIGRATION_4_5, KniDatabase.MIGRATION_5_6)
                .build()
                .also { databaseInstance = it }
        }

    val hostOverrideEngine: HostOverrideEngine
        get() = HostOverrideEngine(database.hostOverrideDao())

    /** Local root CA management. The root private key is encrypted before it reaches app storage. */
    val certificateAuthorityManager: CertificateAuthorityManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        CertificateAuthorityManager(
            store = AndroidCaMaterialStore(applicationContext),
            privateKeyProtector = AesGcmPrivateKeyProtector(AndroidKeyStoreAesKeyProvider()),
        )
    }

    /** Physical underlay binding installed only while the optional VPN Capture mode is active. */
    val dnsNetworkBinding = DnsNetworkBinding()

    // Construction is side-effect free: Room reads/seeding occur only inside a worker/query path.
    val dnsProfileEngine: DnsProfileEngine by lazy {
        DnsProfileEngine(database.dnsProfileDao())
    }

    val dnsResolverEngine: DnsResolverEngine by lazy {
        DnsResolverEngine(
            profileEngine = dnsProfileEngine,
            profileDao = database.dnsProfileDao(),
            historyDao = database.dnsHistoryDao(),
            cacheDao = database.dnsCacheDao(),
            transport = DnsWireTransport(dnsNetworkBinding),
            networkBinding = dnsNetworkBinding,
        )
    }

    val resolutionPipeline: ResolutionPipeline
        get() = ResolutionPipeline(hostOverrideEngine, dnsResolverEngine)

    val outboundConnectionManager: DefaultOutboundConnectionManager
        get() = DefaultOutboundConnectionManager(resolutionPipeline)

    /** Manual Compose/Repeat requests use the shared Host Override and DNS resolution path. */
    val httpRequestEngine: HttpRequestEngine by lazy {
        HttpRequestEngine(outboundConnectionManager, database.trafficDao())
    }

    /**
     * Exports a consistent SQLite snapshot. Room is checkpointed and closed before
     * the database files are copied, so the backup does not omit committed WAL data.
     */
    fun exportDatabaseBackup(output: OutputStream) = synchronized(databaseLock) {
        val active = database
        active.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { cursor ->
            if (cursor.moveToFirst() && cursor.getInt(0) != 0) {
                throw IOException("SQLite WAL checkpoint is busy; stop database activity and retry")
            }
        }
        active.close()
        databaseInstance = null

        val dbFile = getDatabasePath(DATABASE_NAME)
        if (!dbFile.isFile || dbFile.length() == 0L) {
            throw IOException("KNI database file is missing or empty")
        }

        ZipOutputStream(output.buffered()).use { zip ->
            addZipFile(zip, dbFile, DATABASE_NAME)
            val walFile = File(dbFile.parentFile, "$DATABASE_NAME-wal")
            if (walFile.isFile && walFile.length() > 0L) {
                addZipFile(zip, walFile, "$DATABASE_NAME-wal")
            }
        }
    }

    /**
     * Replaces the current local database from a KNI backup ZIP.
     * Supports Phase 1A (Room v1), Phase 2 (Room v2), Phase 3 (Room v3) and current Room v6 backups.
     * Older databases run the explicit 1 -> 2 -> 3 -> 4 -> 5 -> 6 migration chain when opened.
     */
    fun importDatabaseBackup(input: InputStream) = synchronized(databaseLock) {
        val staging = File(cacheDir, "kni-db-import").apply {
            deleteRecursively()
            mkdirs()
        }
        val stagedFiles = linkedMapOf<String, File>()
        var totalBytes = 0L
        val allowedNames = setOf(DATABASE_NAME, "$DATABASE_NAME-wal", "$DATABASE_NAME-shm")

        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val name = entry.name.replace('\\', '/').substringAfterLast('/')
                        require(name in allowedNames) {
                            "Backup ZIP contains an unexpected file: $name"
                        }
                        require(name !in stagedFiles) {
                            "Backup ZIP contains a duplicate file: $name"
                        }
                        val staged = File(staging, name)
                        FileOutputStream(staged).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                totalBytes += count
                                require(totalBytes <= MAX_BACKUP_BYTES) {
                                    "Database backup exceeds the 100 MiB import limit"
                                }
                                output.write(buffer, 0, count)
                            }
                        }
                        stagedFiles[name] = staged
                    }
                    zip.closeEntry()
                }
            }

            val stagedDb = stagedFiles[DATABASE_NAME]
                ?: throw IOException("Backup ZIP does not contain $DATABASE_NAME")
            require(stagedDb.length() >= SQLITE_HEADER.size) { "Database backup is truncated" }
            val header = ByteArray(SQLITE_HEADER.size)
            FileInputStream(stagedDb).use { stream ->
                if (stream.read(header) != header.size) throw IOException("Could not read SQLite database header")
            }
            require(header.contentEquals(SQLITE_HEADER)) { "Selected file is not a SQLite database" }

            val destination = getDatabasePath(DATABASE_NAME)
            val destinationFiles = listOf(
                destination,
                File(destination.parentFile, "$DATABASE_NAME-wal"),
                File(destination.parentFile, "$DATABASE_NAME-shm"),
                File(destination.parentFile, "$DATABASE_NAME-journal"),
            )
            val rollback = File(cacheDir, "kni-db-rollback").apply {
                deleteRecursively()
                mkdirs()
            }
            val previousFiles = mutableListOf<Pair<File, File>>()

            databaseInstance?.close()
            databaseInstance = null

            destinationFiles.forEach { current ->
                if (current.isFile) {
                    val backup = File(rollback, current.name)
                    current.copyTo(backup, overwrite = true)
                    previousFiles += current to backup
                }
                current.delete()
            }

            try {
                stagedFiles.forEach { (name, source) ->
                    source.copyTo(File(destination.parentFile, name), overwrite = true)
                }

                val imported = database
                imported.openHelper.writableDatabase
                imported.hostOverrideDao().getAll()
                imported.trafficDao().latest(1)
            } catch (error: Exception) {
                databaseInstance?.close()
                databaseInstance = null
                destinationFiles.forEach { it.delete() }
                previousFiles.forEach { (target, backup) ->
                    if (backup.exists()) backup.copyTo(target, overwrite = true)
                }
                throw IOException(
                    "Database import or Room migration failed; the previous local database was restored",
                    error,
                )
            } finally {
                rollback.deleteRecursively()
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun addZipFile(zip: ZipOutputStream, file: File, entryName: String) {
        zip.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { input -> input.copyTo(zip) }
        zip.closeEntry()
    }

    companion object {
        private const val DATABASE_NAME = "kni.db"
        private const val MAX_BACKUP_BYTES = 100L * 1024L * 1024L
        private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    }
}
