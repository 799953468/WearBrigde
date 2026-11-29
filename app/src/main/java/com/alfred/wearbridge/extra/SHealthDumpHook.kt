package com.alfred.wearbridge.extra

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.os.Build
import android.util.Base64
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Samsung Health data export hook.
 *
 * Samsung stores watch data in `SecureHealthData.db`, opened encrypted through its own
 * `com.samsung.android.database.sqlite.SQLiteDatabase` (libsecsqlite).
 * After it opens the database, this hook grabs the decrypted SQLiteDatabase object and exports all tables as
 * JSONL into Samsung Health's private directory, which the module app then reads as root.
 *
 * Output directory: `/data/data/com.sec.android.app.shealth/files/watchsleepdnd/dump/`
 *  - meta.json            export time, database path
 *  - schema.sql           CREATE statements for all tables
 *  - tables.txt           table names + row counts
 *  - rows/<table>.jsonl   one JSON object per line
 *  - errors.txt           export failure details
 */
object SHealthDumpHook {

    private const val TAG = "[WatchSleepDnd]"
    private const val SAMSUNG_HEALTH_PKG = "com.sec.android.app.shealth"
    private const val SECURE_DB = "SecureHealthData.db"
    private const val ACTION_DUMP = "com.alfred.watchsleepdnd.ACTION_DUMP_SHEALTH"
    private const val ROW_LIMIT = 200_000
    private const val BLOB_INLINE_LIMIT = 4096
    private const val DEBOUNCE_MS = 15_000L

    private val dumping = AtomicBoolean(false)
    private val lastTriggerAt = AtomicLong(0L)
    @Volatile private var app: Application? = null
    @Volatile private var dbClass: Class<*>? = null

    /** Path and decryption key captured when Samsung Health opens SecureHealthData.db itself. */
    @Volatile private var securePath: String? = null
    @Volatile private var secureKey: ByteArray? = null

    /** Marks that the current thread is opening the database with the captured key, so our own open does not re-trigger the hook. */
    private val openingSelf = ThreadLocal<Boolean>()

    fun install(lpparam: XC_LoadPackage.LoadPackageParam, application: Application) {
        if (lpparam.packageName != SAMSUNG_HEALTH_PKG) return
        app = application

        val cl = lpparam.classLoader
        val clazz = XposedHelpers.findClassIfExists(
            "com.samsung.android.database.sqlite.SQLiteDatabase", cl
        )
        if (clazz == null) {
            log("Samsung SQLiteDatabase not found, dump hook skipped")
            return
        }
        dbClass = clazz

        val hook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCatching { rememberSecureOpen(param) }
                    .onFailure { log("rememberSecureOpen failed: $it") }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                runCatching { onDatabaseOpened(param) }
                    .onFailure { log("onDatabaseOpened failed: $it") }
            }
        }

        for (method in listOf("openSecureDatabase", "openDatabase", "openOrCreateDatabase")) {
            runCatching { XposedBridge.hookAllMethods(clazz, method, hook) }
                .onFailure { log("hook $method failed: $it") }
        }

        registerDumpReceiver(application)
        log("Samsung Health dump hook installed in ${lpparam.processName}")
    }

    /** Copies the path and key before Samsung Health opens the database (it may zero the byte[] afterwards). */
    private fun rememberSecureOpen(param: XC_MethodHook.MethodHookParam) {
        if (openingSelf.get() == true) return
        val path = when (val first = param.args.firstOrNull()) {
            is String -> first
            is File -> first.path
            else -> return
        }
        if (!path.endsWith(SECURE_DB)) return
        val key = param.args.filterIsInstance<ByteArray>().firstOrNull() ?: return
        if (key.isEmpty()) return
        securePath = path
        secureKey = key.copyOf()
        log("captured secure key (${key.size} bytes) for $path")
    }

    private fun onDatabaseOpened(param: XC_MethodHook.MethodHookParam) {
        if (openingSelf.get() == true) return
        val path = when (val first = param.args.firstOrNull()) {
            is String -> first
            is File -> first.path
            else -> return
        }
        if (!path.endsWith(SECURE_DB)) return
        log("secure database opened: $path")
        // Do not reuse Samsung's own handle: it may be closed immediately. Open our own with the captured key.
        triggerDump("open")
    }

    /** Opens a handle held only by this module, using the captured key. */
    private fun openOwnDatabase(): Any? {
        val clazz = dbClass ?: return null
        val path = securePath ?: run {
            log("no secure db path captured yet")
            return null
        }
        val key = secureKey ?: run {
            log("no secure db key captured yet")
            return null
        }
        openingSelf.set(true)
        try {
            val handle = XposedHelpers.callStaticMethod(
                clazz, "openSecureDatabase", path, null, 16 /* CREATE_IF_NECESSARY */, null, key
            )
            log("opened own secure database handle: $path")
            return handle
        } catch (t: Throwable) {
            log("open own secure database failed: $t")
            return null
        } finally {
            openingSelf.set(false)
        }
    }

    private fun registerDumpReceiver(application: Application) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                log("dump requested by broadcast")
                triggerDump("broadcast")
            }
        }
        val filter = IntentFilter(ACTION_DUMP)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                application.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                application.registerReceiver(receiver, filter)
            }
        }.onFailure { log("register dump receiver failed: $it") }
    }

    private fun triggerDump(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastTriggerAt.get() < DEBOUNCE_MS && reason == "open") {
            log("dump skipped (debounce)")
            return
        }
        lastTriggerAt.set(now)
        if (!dumping.compareAndSet(false, true)) {
            log("dump already running")
            return
        }
        val ctx = app ?: run {
            dumping.set(false)
            return
        }
        Thread({
            try {
                dumpAll(ctx)
            } catch (t: Throwable) {
                log("dump failed: $t")
            } finally {
                dumping.set(false)
            }
        }, "WatchSleepDnd-Dump").start()
    }

    private fun dumpAll(context: Application) {
        val db = openOwnDatabase() ?: run {
            log("no usable secure database handle, dump aborted")
            return
        }
        try {
            dumpAllFrom(context, db)
        } finally {
            runCatching { XposedHelpers.callMethod(db, "close") }
                .onFailure { log("close own handle failed: $it") }
        }
    }

    private fun dumpAllFrom(context: Application, db: Any) {
        val outDir = File(context.filesDir, "watchsleepdnd/dump")
        if (outDir.exists()) outDir.deleteRecursively()
        val rowsDir = File(outDir, "rows").apply { mkdirs() }

        val meta = JSONObject().apply {
            put("dumpedAt", isoNow())
            put("package", context.packageName)
            put("dbPath", runCatching { XposedHelpers.callMethod(db, "getPath") }.getOrNull())
            put("sdkInt", Build.VERSION.SDK_INT)
            put("model", Build.MODEL)
        }
        File(outDir, "meta.json").writeText(meta.toString(2), Charsets.UTF_8)

        val errors = StringBuilder()
        val tables = mutableListOf<Pair<String, String>>()

        val schemaCursor = rawQuery(
            db,
            "SELECT name, sql FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'sqlite_%' ORDER BY name"
        )
        schemaCursor.use { c ->
            while (c.moveToNext()) {
                tables.add(c.getString(0) to (c.getString(1) ?: ""))
            }
        }

        File(outDir, "schema.sql").bufferedWriter(Charsets.UTF_8).use { w ->
            tables.forEach { (_, sql) ->
                if (sql.isNotBlank()) {
                    w.write(sql)
                    w.write(";\n\n")
                }
            }
        }

        File(outDir, "tables.txt").bufferedWriter(Charsets.UTF_8).use { summary ->
            for ((table, _) in tables) {
                try {
                    val count = queryLong(db, "SELECT COUNT(*) FROM ${quoteIdent(table)}") ?: -1
                    summary.write("$table\t$count\n")
                    summary.flush()
                    exportTable(db, rowsDir, table)
                } catch (t: Throwable) {
                    errors.append("$table: $t\n")
                    log("export table $table failed: $t")
                }
            }
        }
        if (errors.isNotEmpty()) {
            File(outDir, "errors.txt").writeText(errors.toString(), Charsets.UTF_8)
        }
        runCatching {
            val stats = MiHealthQueue.build(db, File(outDir, "mihealth_queue.json"))
            File(outDir, "queue_stats.json").writeText(stats.toString(2), Charsets.UTF_8)
            log("mi health queue built: $stats")
        }.onFailure {
            errors.append("queue: $it\n")
            log("build mi health queue failed: $it")
        }
        File(outDir, "done").writeText(isoNow(), Charsets.UTF_8)
        publishQueue(context, outDir)
        log("dump finished: ${outDir.absolutePath}")
    }

    /** Copies to external storage: root commands from the module app cannot read the app's private directory, so the queue is taken from here. */
    private fun publishQueue(context: Application, outDir: File) {
        runCatching {
            val pubDir = context.getExternalFilesDir("watchsleepdnd") ?: return@runCatching
            pubDir.mkdirs()
            for (name in arrayOf("mihealth_queue.json", "queue_stats.json", "done")) {
                val src = File(outDir, name)
                if (src.exists()) src.copyTo(File(pubDir, name), overwrite = true)
            }
            log("queue published: ${pubDir.absolutePath}")
        }.onFailure { log("publish queue failed: $it") }
    }

    private fun exportTable(db: Any, rowsDir: File, table: String) {
        val file = File(rowsDir, table.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".jsonl")
        val cursor = rawQuery(db, "SELECT * FROM ${quoteIdent(table)} LIMIT $ROW_LIMIT")
        FileOutputStream(file).use { fos ->
            BufferedWriter(OutputStreamWriter(fos, Charsets.UTF_8), 1 shl 16).use { writer ->
                val columns = cursor.columnNames
                var rows = 0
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
                if (rows == 0) file.delete()
            }
        }
    }

    private fun columnValue(cursor: Cursor, index: Int): Any? {
        return when (cursor.getType(index)) {
            Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
            Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
            Cursor.FIELD_TYPE_BLOB -> {
                val blob = cursor.getBlob(index) ?: return JSONObject.NULL
                if (blob.size <= BLOB_INLINE_LIMIT) {
                    Base64.encodeToString(blob, Base64.NO_WRAP)
                } else {
                    "<blob:${blob.size}>"
                }
            }
            else -> null
        }
    }

    private fun queryLong(db: Any, sql: String): Long? {
        val cursor = rawQuery(db, sql)
        return cursor.use { if (it.moveToFirst()) it.getLong(0) else null }
    }

    private fun rawQuery(db: Any, sql: String): Cursor =
        XposedHelpers.callMethod(db, "rawQuery", sql, emptyArray<String>()) as Cursor

    private fun quoteIdent(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    private fun isoNow(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date())

    private fun log(msg: String) {
        XposedBridge.log("$TAG $msg")
    }
}
