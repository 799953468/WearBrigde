package com.alfred.wearbridge.hook.health

import android.app.Application
import android.database.Cursor
import android.os.Build
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthQueueCodec
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Samsung Health (`com.sec.android.app.shealth`) encrypted database exporter.
 *
 * Captures the decryption key when Samsung Health opens `SecureHealthData.db`, opens an
 * independent handle, exports tables and builds `mihealth_queue.json` into a staging directory
 * before atomically swapping it into `watchsleepdnd/dump`, and publishes the queue files to
 * external storage for the companion app's root sync bridge.
 */
internal object SHealthDumpHook {
    private const val SAMSUNG_SQLITE_CLASS = "com.samsung.android.database.sqlite.SQLiteDatabase"
    private const val CREATE_IF_NECESSARY = 16
    private const val ROW_LIMIT = 200_000
    private const val BLOB_INLINE_LIMIT = 4096
    private const val DEBOUNCE_MS = 15_000L

    private val dumping = AtomicBoolean(false)
    private val lastTriggerAt = AtomicLong(0L)
    private val openingSelf = ThreadLocal<Boolean>()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-SHealthDump").apply { isDaemon = true }
    }

    @Volatile
    private var app: Application? = null

    @Volatile
    private var dbClass: Class<*>? = null

    @Volatile
    private var securePath: String? = null

    @Volatile
    private var secureKey: ByteArray? = null

    fun install(target: HookTarget, application: Application) {
        if (target.packageName != PackageNames.SHEALTH) return
        app = application

        val clazz = Reflect.loadClassOrNull(SAMSUNG_SQLITE_CLASS, target.classLoader)
        if (clazz == null) {
            HookLog.i("Samsung SQLiteDatabase not found, dump hook skipped")
            return
        }
        dbClass = clazz

        for (methodName in listOf("openSecureDatabase", "openDatabase", "openOrCreateDatabase")) {
            for (method in Reflect.findMethods(clazz, methodName)) {
                safely("hook $methodName") {
                    HookRuntime.hook(method).intercept { chain ->
                        safely("rememberSecureOpen") { rememberSecureOpen(chain.args) }
                        try {
                            chain.proceed()
                        } finally {
                            safely("onDatabaseOpened") { onDatabaseOpened(chain.args) }
                        }
                    }
                }
            }
        }

        HookDsl.registerExportedReceiver(
            context = application,
            action = HealthBridgeContract.ACTION_DUMP,
            logLabel = "SHealth dump",
        ) { _, _ ->
            HookLog.i("dump requested by broadcast")
            triggerDump(isBroadcast = true)
        }
        HookLog.i("Samsung Health dump hook installed in ${target.processName}")
    }

    /** Copies the path and key before Samsung Health opens the DB (it may zero the array after). */
    private fun rememberSecureOpen(args: List<Any?>) {
        if (openingSelf.get() == true) return
        val path = extractPath(args) ?: return
        if (!path.endsWith(HealthBridgeContract.SHEALTH_SECURE_DB)) return
        val key = args.filterIsInstance<ByteArray>().firstOrNull() ?: return
        if (key.isEmpty()) return
        securePath = path
        secureKey = key.copyOf()
        HookLog.i("captured secure key (${key.size} bytes) for $path")
    }

    private fun onDatabaseOpened(args: List<Any?>) {
        if (openingSelf.get() == true) return
        val path = extractPath(args) ?: return
        if (!path.endsWith(HealthBridgeContract.SHEALTH_SECURE_DB)) return
        HookLog.i("secure database opened: $path")
        triggerDump(isBroadcast = false)
    }

    private fun extractPath(args: List<Any?>): String? = when (val first = args.firstOrNull()) {
        is String -> first
        is File -> first.path
        else -> null
    }

    private fun openOwnDatabase(): Any? {
        val clazz = dbClass ?: return null
        val path = securePath ?: run {
            HookLog.i("no secure db path captured yet")
            return null
        }
        val key = secureKey ?: run {
            HookLog.i("no secure db key captured yet")
            return null
        }
        openingSelf.set(true)
        return try {
            val handle = Reflect.callStaticMethod(
                clazz,
                "openSecureDatabase",
                path,
                null,
                CREATE_IF_NECESSARY,
                null,
                key,
            )
            HookLog.i("opened own secure database handle: $path")
            handle
        } catch (t: Throwable) {
            HookLog.e("open own secure database failed", t)
            null
        } finally {
            openingSelf.set(false)
        }
    }

    private fun triggerDump(isBroadcast: Boolean) {
        val now = System.currentTimeMillis()
        if (!isBroadcast && !tryClaimDebounceWindow(now)) {
            HookLog.i("dump skipped (debounce)")
            return
        }
        if (isBroadcast) {
            lastTriggerAt.set(now)
        }
        if (!dumping.compareAndSet(false, true)) {
            HookLog.i("dump already running")
            return
        }
        val context = app ?: run {
            dumping.set(false)
            return
        }
        executor.execute {
            try {
                dumpAll(context)
            } catch (t: Throwable) {
                HookLog.e("dump failed", t)
            } finally {
                dumping.set(false)
            }
        }
    }

    /** Atomically verifies and advances [lastTriggerAt] for automatic DB-open triggers. */
    private fun tryClaimDebounceWindow(nowMs: Long): Boolean {
        while (true) {
            val prev = lastTriggerAt.get()
            if (nowMs - prev < DEBOUNCE_MS) return false
            if (lastTriggerAt.compareAndSet(prev, nowMs)) return true
        }
    }

    private fun dumpAll(context: Application) {
        val db = openOwnDatabase() ?: run {
            HookLog.i("no usable secure database handle, dump aborted")
            return
        }
        try {
            dumpAllFrom(context, db)
        } finally {
            safely("close own secure handle") { Reflect.callMethod(db, "close") }
        }
    }

    private fun dumpAllFrom(context: Application, db: Any) {
        val stagingDir = File(context.filesDir, HealthBridgeContract.DUMP_STAGING_SUBDIR)
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        val rowsDir = File(stagingDir, "rows").apply { mkdirs() }

        val meta = JSONObject().apply {
            put("dumpedAt", isoNow())
            put("package", context.packageName)
            put("dbPath", runOrNull { Reflect.callMethod(db, "getPath") })
            put("sdkInt", Build.VERSION.SDK_INT)
            put("model", Build.MODEL)
        }
        File(stagingDir, HealthBridgeContract.META_FILE_NAME).writeText(meta.toString(2), Charsets.UTF_8)

        val errors = StringBuilder()
        val tables = ArrayList<Pair<String, String>>()

        SHealthDbReader.rawQuery(
            db,
            "SELECT name, sql FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'sqlite_%' ORDER BY name",
        ).use { c ->
            while (c.moveToNext()) {
                tables.add(c.getString(0) to (c.getString(1) ?: ""))
            }
        }

        File(stagingDir, HealthBridgeContract.SCHEMA_FILE_NAME)
            .bufferedWriter(Charsets.UTF_8)
            .use { writer ->
                for ((_, sql) in tables) {
                    if (sql.isNotBlank()) {
                        writer.write(sql)
                        writer.write(";\n\n")
                    }
                }
            }

        File(stagingDir, HealthBridgeContract.TABLES_FILE_NAME)
            .bufferedWriter(Charsets.UTF_8)
            .use { summary ->
                for ((table, _) in tables) {
                    try {
                        val count = queryLong(db, "SELECT COUNT(*) FROM ${quoteIdent(table)}") ?: -1L
                        summary.write("$table\t$count\n")
                        summary.flush()
                        exportTable(db, rowsDir, table)
                    } catch (t: Throwable) {
                        errors.append("$table: $t\n")
                        HookLog.e("export table $table failed", t)
                    }
                }
            }

        try {
            val queueData = SHealthDbReader.buildQueueData(db)
            val queueFile = File(stagingDir, HealthBridgeContract.QUEUE_FILE_NAME)
            queueFile.writeText(HealthQueueCodec.encodeQueue(queueData).toString(), Charsets.UTF_8)
            val stats = queueData.stats(bytes = queueFile.length())
            val statsJson = HealthQueueCodec.encodeStats(stats)
            File(stagingDir, HealthBridgeContract.QUEUE_STATS_FILE_NAME)
                .writeText(statsJson.toString(2), Charsets.UTF_8)
            HookLog.i("mi health queue built: $statsJson")
        } catch (t: Throwable) {
            errors.append("queue: $t\n")
            HookLog.e("build mi health queue failed", t)
        }

        if (errors.isNotEmpty()) {
            File(stagingDir, HealthBridgeContract.ERRORS_FILE_NAME)
                .writeText(errors.toString(), Charsets.UTF_8)
        }
        File(stagingDir, HealthBridgeContract.DONE_FILE_NAME).writeText(isoNow(), Charsets.UTF_8)

        val finalDir = File(context.filesDir, HealthBridgeContract.DUMP_SUBDIR)
        swapStagingIntoFinal(stagingDir, finalDir)
        publishQueue(context, finalDir)
        HookLog.i("dump finished: ${finalDir.absolutePath}")
    }

    private fun swapStagingIntoFinal(stagingDir: File, finalDir: File) {
        val backupDir = File(finalDir.parentFile, "${finalDir.name}_prev")
        if (backupDir.exists()) backupDir.deleteRecursively()
        val hadPrev = finalDir.exists() && finalDir.renameTo(backupDir)
        if (!hadPrev && finalDir.exists()) {
            finalDir.deleteRecursively()
        }
        if (stagingDir.renameTo(finalDir)) {
            if (backupDir.exists()) backupDir.deleteRecursively()
        } else {
            // Fallback if rename across mounts/states fails: copy files then clean up.
            stagingDir.copyRecursively(finalDir, overwrite = true)
            stagingDir.deleteRecursively()
            if (backupDir.exists()) backupDir.deleteRecursively()
        }
    }

    private fun publishQueue(context: Application, outDir: File) = safely("publish queue") {
        val pubDir = context.getExternalFilesDir(HealthBridgeContract.DIR_NAME) ?: return@safely
        pubDir.mkdirs()
        val files = arrayOf(
            HealthBridgeContract.QUEUE_FILE_NAME,
            HealthBridgeContract.QUEUE_STATS_FILE_NAME,
            HealthBridgeContract.DONE_FILE_NAME,
        )
        for (name in files) {
            val src = File(outDir, name)
            if (src.exists()) src.copyTo(File(pubDir, name), overwrite = true)
        }
        HookLog.i("queue published: ${pubDir.absolutePath}")
    }

    private fun exportTable(db: Any, rowsDir: File, table: String) {
        val file = File(rowsDir, table.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".jsonl")
        val cursor = SHealthDbReader.rawQuery(db, "SELECT * FROM ${quoteIdent(table)} LIMIT $ROW_LIMIT")
        var rows = 0
        FileOutputStream(file).use { fos ->
            BufferedWriter(OutputStreamWriter(fos, Charsets.UTF_8), 1 shl 16).use { writer ->
                val columns = cursor.columnNames
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val obj = JSONObject()
                        for ((index, column) in columns.withIndex()) {
                            obj.put(column, columnValue(c, index))
                        }
                        writer.write(obj.toString())
                        writer.write("\n")
                        rows++
                    }
                }
            }
        }
        if (rows == 0) file.delete()
    }

    private fun columnValue(cursor: Cursor, index: Int): Any? = when (cursor.getType(index)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
        Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
        Cursor.FIELD_TYPE_BLOB -> {
            val blob = cursor.getBlob(index) ?: return JSONObject.NULL
            if (blob.size <= BLOB_INLINE_LIMIT) {
                Base64.getEncoder().encodeToString(blob)
            } else {
                "<blob:${blob.size}>"
            }
        }
        else -> null
    }

    private fun queryLong(db: Any, sql: String): Long? =
        SHealthDbReader.rawQuery(db, sql).use { if (it.moveToFirst()) it.getLong(0) else null }

    private fun quoteIdent(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    private fun isoNow(): String = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
}
