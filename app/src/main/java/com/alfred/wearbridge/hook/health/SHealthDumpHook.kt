package com.alfred.wearbridge.hook.health

import android.app.Application
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabaseLockedException
import android.os.Build
import android.os.Bundle
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthQueueCodec
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookConfig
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Samsung Health (`com.sec.android.app.shealth:remote`) encrypted database exporter.
 *
 * Scoped exclusively to `:remote` (the persistent process that owns `SecureHealthData.db`):
 * - Captures the decryption key when Samsung Health opens `SecureHealthData.db`, with cold-wake
 *   fallback via Samsung Health's own `KeyManager` (no foreground UI needed unless PIN-locked).
 * - Hooks `GenericDatabaseManager` and `DataChangeBroadcastManager` to detect watch/cloud sync
 *   writes for tracked health types and trigger trailing-edge debounced queue-only auto-exports.
 * - Hooks `SleepDataProvider.call` (`__wearbridge_dump__`) for headless root wake + synchronous
 *   status return, while preserving `ACTION_DUMP` broadcast as a fallback.
 * - Emits `ACTION_HEALTH_DUMP_READY` via [BridgeEmitter] after every successful export.
 */
internal object SHealthDumpHook {
    private const val SAMSUNG_SQLITE_CLASS = "com.samsung.android.database.sqlite.SQLiteDatabase"

    /**
     * Samsung's sqlite wrapper was renamed to `SecSQLiteDatabase` in Samsung Health 6.30 while
     * keeping the same `openSecureDatabase(String, CursorFactory, int, ErrorHandler, byte[])`
     * shape; the legacy [SAMSUNG_SQLITE_CLASS] name covers older releases. Without the alias
     * the class never loads, the open hooks never install and every headless dump dies at
     * `openOwnDatabase` with "failed to open own secure database handle".
     */
    private const val SAMSUNG_SEC_SQLITE_CLASS =
        "com.samsung.android.database.sqlite.SecSQLiteDatabase"
    private const val GENERIC_DB_MANAGER_CLASS =
        "com.samsung.android.service.health.data.GenericDatabaseManager"
    private const val DATA_CHANGE_MANAGER_CLASS =
        "com.samsung.android.service.health.data.DataChangeBroadcastManager"
    private const val KEY_MANAGER_CLASS = "com.samsung.android.service.health.security.KeyManager"
    private const val SLEEP_DATA_PROVIDER_CLASS =
        "com.samsung.android.app.shealth.tracker.sleep.provider.SleepDataProvider"

    private const val CREATE_IF_NECESSARY = 16
    private const val ROW_LIMIT = 200_000
    private const val BLOB_INLINE_LIMIT = 4096
    private const val PROVIDER_WAIT_TIMEOUT_MS = 15_000L
    private const val APP_READY_TIMEOUT_MS = 10_000L
    private const val KEY_INIT_ATTEMPTS = 3
    private const val KEY_INIT_RETRY_MS = 300L
    private const val DB_LOCK_MAX_RETRIES = 3
    private const val DB_LOCK_BASE_DELAY_MS = 200L

    private val earlyInstalled = AtomicBoolean(false)
    private val appReady = CountDownLatch(1)
    private val dumping = AtomicBoolean(false)
    private val openingSelf = ThreadLocal<Boolean>()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-SHealthDump").apply { isDaemon = true }
    }
    private val debounceExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "WearBridge-SHealthDebounce").apply { isDaemon = true }
    }

    @Volatile
    private var app: Application? = null

    @Volatile
    private var dbClass: Class<*>? = null

    @Volatile
    private var securePath: String? = null

    @Volatile
    private var secureKey: ByteArray? = null

    private val autoDumpScheduler = AutoDumpScheduler(
        schedule = { delayMs, task ->
            val future = debounceExecutor.schedule(task, delayMs, TimeUnit.MILLISECONDS)
            val cancel: () -> Unit = { future.cancel(false) }
            cancel
        },
        onFire = { onAutoDumpTimerFired() },
    )

    private sealed interface KeyResolution {
        data class Ready(val path: String, val key: ByteArray) : KeyResolution
        data object Locked : KeyResolution
        data class Unavailable(val reason: String) : KeyResolution
    }

    private sealed interface DumpOutcome {
        data class Success(
            val dumpedAt: String,
            val queueBytes: Long,
            val recordCount: Int,
            val mode: String,
        ) : DumpOutcome

        data class KeyLocked(val reason: String) : DumpOutcome
        data class Error(val message: String) : DumpOutcome
    }

    /**
     * Installs ContentProvider and SQLite open hooks during `onPackageReady` (before
     * `Application.onCreate()` and `publishContentProviders()`), preventing the cold-start race
     * where a `content call` binder thread invokes `SleepDataProvider.call` before `afterAppCreate`.
     */
    fun installEarly(target: HookTarget) {
        if (target.packageName != PackageNames.SHEALTH) return
        if (target.processName != HealthBridgeContract.SHEALTH_REMOTE_PROCESS) return
        if (!earlyInstalled.compareAndSet(false, true)) return

        val clazz = loadSamsungSqliteClass(target.classLoader)
        if (clazz != null) {
            dbClass = clazz
            installDatabaseOpenHooks(clazz)
            HookLog.i("Samsung SQLite wrapper loaded during early install: ${clazz.simpleName}")
        } else {
            HookLog.i("Samsung SQLiteDatabase/SecSQLiteDatabase not found during early install")
        }
        installSleepProviderHook(target.classLoader)
        HookLog.i("Samsung Health early hooks installed in ${target.processName}")
    }

    fun install(target: HookTarget, application: Application) {
        if (target.packageName != PackageNames.SHEALTH) return
        if (target.processName != HealthBridgeContract.SHEALTH_REMOTE_PROCESS) {
            HookLog.i("SHealth dump hook skipped in ${target.processName} (remote only)")
            return
        }
        app = application
        try {
            if (dbClass == null) {
                val clazz = loadSamsungSqliteClass(target.classLoader)
                if (clazz == null) {
                    HookLog.i("Samsung SQLiteDatabase/SecSQLiteDatabase not found, dump hook skipped")
                    return
                }
                dbClass = clazz
                installDatabaseOpenHooks(clazz)
                HookLog.i("Samsung SQLite wrapper loaded: ${clazz.simpleName}")
            }

            if (earlyInstalled.compareAndSet(false, true)) {
                installSleepProviderHook(target.classLoader)
            }
            installDataChangeHooks(target.classLoader)

            HookDsl.registerExportedReceiver(
                context = application,
                action = HealthBridgeContract.ACTION_DUMP,
                logLabel = "SHealth dump",
            ) { _, intent ->
                if (!HookConfig.current().miHealthSync) {
                    HookLog.i("dump broadcast ignored (miHealthSync disabled)")
                    return@registerExportedReceiver
                }
                val mode = normalizeMode(intent?.getStringExtra(HealthBridgeContract.EXTRA_DUMP_MODE))
                HookLog.i("dump requested by broadcast (mode=$mode)")
                submitDump(application, mode = mode, auto = false)
            }
            HookLog.i("Samsung Health dump hook installed in ${target.processName}")
        } finally {
            appReady.countDown()
        }
    }

    /** Resolves Samsung's sqlite wrapper across its rename (see [SAMSUNG_SEC_SQLITE_CLASS]). */
    private fun loadSamsungSqliteClass(loader: ClassLoader): Class<*>? =
        Reflect.loadClassOrNull(SAMSUNG_SQLITE_CLASS, loader)
            ?: Reflect.loadClassOrNull(SAMSUNG_SEC_SQLITE_CLASS, loader)

    private fun installDatabaseOpenHooks(clazz: Class<*>) {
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
    }

    private fun installDataChangeHooks(loader: ClassLoader) {
        val dbMgrCls = Reflect.loadClassOrNull(GENERIC_DB_MANAGER_CLASS, loader)
        if (dbMgrCls != null) {
            val insertedMethod = Reflect.findMatchingMethod(dbMgrCls) {
                it.name == "notifyDataInserted" &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == String::class.java
            }
            if (insertedMethod != null) {
                safely("hook GenericDatabaseManager.notifyDataInserted") {
                    HookRuntime.hook(insertedMethod).intercept { chain ->
                        val result = chain.proceed()
                        safely("onNotifyDataInserted") {
                            onTrackedDataChanged(chain.args.getOrNull(0) as? String)
                        }
                        result
                    }
                }
            }

            val changedMethod = Reflect.findMatchingMethod(dbMgrCls) {
                it.name == "notifyDataChanged" &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[1] == String::class.java
            }
            if (changedMethod != null) {
                safely("hook GenericDatabaseManager.notifyDataChanged") {
                    HookRuntime.hook(changedMethod).intercept { chain ->
                        val result = chain.proceed()
                        safely("onNotifyDataChanged") {
                            onTrackedDataChanged(chain.args.getOrNull(1) as? String)
                        }
                        result
                    }
                }
            }
            HookLog.i(
                "GenericDatabaseManager change hooks: " +
                    "insert=${insertedMethod != null}, change=${changedMethod != null}",
            )
        }

        val broadcastMgrCls = Reflect.loadClassOrNull(DATA_CHANGE_MANAGER_CLASS, loader)
        if (broadcastMgrCls != null) {
            val insertEvent = Reflect.findMatchingMethod(broadcastMgrCls) {
                it.name == "broadcastInsertEvent" && it.parameterCount == 2
            }
            if (insertEvent != null) {
                safely("hook DataChangeBroadcastManager.broadcastInsertEvent") {
                    HookRuntime.hook(insertEvent).intercept { chain ->
                        val result = chain.proceed()
                        safely("onBroadcastInsertEvent") {
                            onTrackedDataChanged(extractManifestDataType(chain.args.getOrNull(0)))
                        }
                        result
                    }
                }
            }

            val updateEvent = Reflect.findMatchingMethod(broadcastMgrCls) {
                it.name == "broadcastUpdateEvent" && it.parameterCount == 1
            }
            if (updateEvent != null) {
                safely("hook DataChangeBroadcastManager.broadcastUpdateEvent") {
                    HookRuntime.hook(updateEvent).intercept { chain ->
                        val result = chain.proceed()
                        safely("onBroadcastUpdateEvent") {
                            onTrackedDataChanged(extractManifestDataType(chain.args.getOrNull(0)))
                        }
                        result
                    }
                }
            }
            HookLog.i(
                "DataChangeBroadcastManager hooks: " +
                    "insert=${insertEvent != null}, update=${updateEvent != null}",
            )
        }
    }

    private fun installSleepProviderHook(loader: ClassLoader) {
        val providerCls = Reflect.loadClassOrNull(SLEEP_DATA_PROVIDER_CLASS, loader) ?: run {
            HookLog.i("SleepDataProvider not found, headless provider hook skipped")
            return
        }
        val callMethod = runOrNull {
            Reflect.findMethodExact(
                providerCls,
                "call",
                String::class.java,
                String::class.java,
                Bundle::class.java,
            )
        } ?: run {
            HookLog.i("SleepDataProvider.call(String,String,Bundle) not found")
            return
        }
        safely("hook SleepDataProvider.call") {
            HookRuntime.hook(callMethod).intercept { chain ->
                val method = chain.args.getOrNull(0) as? String
                if (method != HealthBridgeContract.METHOD_DUMP) {
                    chain.proceed()
                } else {
                    val mode = normalizeMode(chain.args.getOrNull(1) as? String)
                    HookLog.i("headless dump requested via SleepDataProvider (mode=$mode)")
                    handleProviderDump(mode)
                }
            }
            HookLog.i("SleepDataProvider headless dump hook installed")
        }
    }

    private fun handleProviderDump(mode: String): Bundle {
        val ready = try {
            appReady.await(APP_READY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        val application = app
        if (!ready || application == null) {
            return makeBundle(
                ok = false,
                status = HealthBridgeContract.STATUS_ERROR,
                error = "Samsung Health remote application not ready",
            )
        }
        if (!HookConfig.current().miHealthSync) {
            return makeBundle(
                ok = false,
                status = HealthBridgeContract.STATUS_ERROR,
                error = "miHealthSync disabled",
            )
        }
        val future = submitDump(application, mode = mode, auto = false)
            ?: return makeBundle(ok = false, status = HealthBridgeContract.STATUS_BUSY)

        return try {
            val outcome: DumpOutcome = future.get(PROVIDER_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                ?: DumpOutcome.Error("dump task returned null")
            when (outcome) {
                is DumpOutcome.Success -> makeBundle(
                    ok = true,
                    status = HealthBridgeContract.STATUS_OK,
                    dumpedAt = outcome.dumpedAt,
                    queueBytes = outcome.queueBytes,
                    recordCount = outcome.recordCount,
                )
                is DumpOutcome.KeyLocked -> makeBundle(
                    ok = false,
                    status = HealthBridgeContract.STATUS_KEY_LOCKED,
                    error = outcome.reason,
                )
                is DumpOutcome.Error -> makeBundle(
                    ok = false,
                    status = HealthBridgeContract.STATUS_ERROR,
                    error = outcome.message,
                )
            }
        } catch (_: TimeoutException) {
            HookLog.i("headless dump still running after ${PROVIDER_WAIT_TIMEOUT_MS}ms; returning started")
            makeBundle(ok = true, status = HealthBridgeContract.STATUS_STARTED)
        } catch (t: Throwable) {
            HookLog.e("headless dump wait failed", t)
            makeBundle(
                ok = false,
                status = HealthBridgeContract.STATUS_ERROR,
                error = t.message ?: t.toString(),
            )
        }
    }

    private fun onTrackedDataChanged(dataType: String?) {
        val config = HookConfig.current()
        if (!shouldRunAutoDump(config.miHealthSync, config.healthAutoSync, HookCapabilities.isHealthSinkReady(app))) {
            return
        }
        if (autoDumpScheduler.onDataChanged(dataType)) {
            HookLog.i("tracked SHealth change ($dataType) -> auto-dump scheduled")
        }
    }

    private fun onAutoDumpTimerFired() {
        val context = app ?: return
        val config = HookConfig.current()
        if (!config.miHealthSync || !config.healthAutoSync) {
            HookLog.i("auto-dump skipped (config disabled)")
            return
        }
        if (!HookCapabilities.isHealthSinkReady(context)) {
            HookLog.i("auto-dump skipped (health sink not ready)")
            return
        }
        HookLog.i("debounced auto-dump firing (mode=${HealthBridgeContract.DUMP_MODE_QUEUE})")
        submitDump(context, mode = HealthBridgeContract.DUMP_MODE_QUEUE, auto = true)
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
        val config = HookConfig.current()
        if (shouldRunAutoDump(config.miHealthSync, config.healthAutoSync, HookCapabilities.isHealthSinkReady(app))) {
            autoDumpScheduler.scheduleRawTrigger()
        }
    }

    internal fun shouldRunAutoDump(
        miHealthSync: Boolean,
        healthAutoSync: Boolean,
        healthSinkReady: Boolean,
    ): Boolean = miHealthSync && healthAutoSync && healthSinkReady

    internal fun shouldProceedWithDump(
        auto: Boolean,
        healthSinkReady: Boolean,
    ): Boolean = !auto || healthSinkReady

    private fun extractManifestDataType(manifest: Any?): String? {
        if (manifest == null) return null
        val rootId = runOrNull { Reflect.callMethod(manifest, "getImportRootId") as? String }
        if (!rootId.isNullOrBlank()) return rootId
        return runOrNull { Reflect.getObjectField(manifest, "id") as? String }
    }

    private fun extractPath(args: List<Any?>): String? = when (val first = args.firstOrNull()) {
        is String -> first
        is File -> first.path
        else -> null
    }

    private fun normalizeMode(raw: String?): String =
        if (raw == HealthBridgeContract.DUMP_MODE_FULL) {
            HealthBridgeContract.DUMP_MODE_FULL
        } else {
            HealthBridgeContract.DUMP_MODE_QUEUE
        }

    private fun submitDump(
        context: Application,
        mode: String,
        auto: Boolean,
    ): Future<DumpOutcome>? {
        if (auto && !shouldProceedWithDump(auto = true, healthSinkReady = HookCapabilities.isHealthSinkReady(context))) {
            HookLog.i("auto-dump skipped before execution (health sink not ready)")
            return null
        }
        if (!dumping.compareAndSet(false, true)) {
            HookLog.i("dump already running")
            return null
        }
        return executor.submit<DumpOutcome> {
            try {
                val outcome = executeDump(context, mode = mode)
                if (outcome is DumpOutcome.Success) {
                    if (!auto) {
                        autoDumpScheduler.recordExternalDump()
                    }
                    BridgeEmitter.sendHealthDumpReady(
                        ctx = context,
                        dumpedAt = outcome.dumpedAt,
                        queueBytes = outcome.queueBytes,
                        recordCount = outcome.recordCount,
                        auto = auto,
                        mode = outcome.mode,
                    )
                }
                outcome
            } catch (t: Throwable) {
                HookLog.e("dump failed", t)
                DumpOutcome.Error(t.message ?: t.toString())
            } finally {
                dumping.set(false)
            }
        }
    }

    private fun executeDump(context: Application, mode: String): DumpOutcome {
        val resolution = resolveSecureKey(context)
        val (path, key) = when (resolution) {
            is KeyResolution.Ready -> resolution.path to resolution.key
            is KeyResolution.Locked -> {
                HookLog.i("secure key requires user password/PIN unlock")
                return DumpOutcome.KeyLocked("Samsung Health PIN/password unlock required")
            }
            is KeyResolution.Unavailable -> {
                HookLog.i("secure key unavailable: ${resolution.reason}")
                return DumpOutcome.Error(resolution.reason)
            }
        }

        return retryOnDbLocked("dump($mode)") {
            val db = openOwnDatabase(path, key)
                ?: throw IllegalStateException("failed to open own secure database handle")
            try {
                if (mode == HealthBridgeContract.DUMP_MODE_FULL) {
                    dumpFullFrom(context, db)
                } else {
                    dumpQueueOnlyFrom(context, db)
                }
            } finally {
                safely("close own secure handle") { Reflect.callMethod(db, "close") }
            }
        }
    }

    /**
     * Returns the cached decryption key or retrieves it headlessly from Samsung Health's
     * `KeyManager` (Android Keystore / FileKeyRetriever) on a cold `:remote` wake.
     */
    private fun resolveSecureKey(context: Application): KeyResolution {
        val cachedKey = secureKey
        if (cachedKey != null && cachedKey.isNotEmpty()) {
            val path = securePath ?: context.getDatabasePath(HealthBridgeContract.SHEALTH_SECURE_DB).path
            return KeyResolution.Ready(path, cachedKey.copyOf())
        }

        val dbFile = context.getDatabasePath(HealthBridgeContract.SHEALTH_SECURE_DB)
        if (!dbFile.exists()) {
            return KeyResolution.Unavailable("SecureHealthData.db not found")
        }

        val keyMgrCls = Reflect.loadClassOrNull(KEY_MANAGER_CLASS, context.classLoader)
            ?: return KeyResolution.Unavailable("KeyManager class not found")

        val keyMgr = runOrNull { Reflect.callStaticMethod(keyMgrCls, "getInstance") }
            ?: runOrNull {
                Reflect.findPublicConstructor(keyMgrCls, Context::class.java).newInstance(context)
            }
            ?: return KeyResolution.Unavailable("KeyManager instance unavailable")

        val passwordNeeded = runOrNull {
            Reflect.callMethod(keyMgr, "isUserPasswordNeeded") as? Boolean
        } == true
        if (passwordNeeded) {
            return KeyResolution.Locked
        }

        var available = runOrNull { Reflect.callMethod(keyMgr, "isKeyAvailable") as? Boolean } == true
        if (!available) {
            for (attempt in 1..KEY_INIT_ATTEMPTS) {
                safely("KeyManager.initialize attempt $attempt") {
                    Reflect.callMethod(keyMgr, "initialize")
                }
                available = runOrNull {
                    Reflect.callMethod(keyMgr, "isKeyAvailable") as? Boolean
                } == true
                if (available) break
                if (attempt < KEY_INIT_ATTEMPTS) {
                    try {
                        Thread.sleep(KEY_INIT_RETRY_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }

        if (!available) {
            val lockedAfterInit = runOrNull {
                Reflect.callMethod(keyMgr, "isUserPasswordNeeded") as? Boolean
            } == true
            return if (lockedAfterInit) {
                KeyResolution.Locked
            } else {
                KeyResolution.Unavailable("KeyManager key not available (device may still be locked)")
            }
        }

        val key = runOrNull { Reflect.callMethod(keyMgr, "getDbKey") as? ByteArray }
        if (key == null || key.isEmpty()) {
            return KeyResolution.Unavailable("KeyManager.getDbKey returned empty")
        }

        securePath = dbFile.path
        secureKey = key.copyOf()
        HookLog.i("acquired secure key headlessly via KeyManager (${key.size} bytes)")
        return KeyResolution.Ready(dbFile.path, key)
    }

    private fun openOwnDatabase(path: String, key: ByteArray): Any? {
        val clazz = dbClass ?: return null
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
        } finally {
            openingSelf.set(false)
        }
    }

    /** Fast background export: queries only the 9 Mi Health tables and atomically updates queue files. */
    private fun dumpQueueOnlyFrom(context: Application, db: Any): DumpOutcome.Success {
        val stagingDir = File(context.filesDir, HealthBridgeContract.DUMP_STAGING_SUBDIR)
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        val dumpedAt = isoNow()
        val meta = buildMetaJson(context, db, dumpedAt, HealthBridgeContract.DUMP_MODE_QUEUE)
        File(stagingDir, HealthBridgeContract.META_FILE_NAME)
            .writeText(meta.toString(2), Charsets.UTF_8)

        val queueData = SHealthDbReader.buildQueueData(db)
        val queueFile = File(stagingDir, HealthBridgeContract.QUEUE_FILE_NAME)
        queueFile.writeText(HealthQueueCodec.encodeQueueToString(queueData), Charsets.UTF_8)
        val stats = queueData.stats(bytes = queueFile.length())
        val statsJson = HealthQueueCodec.encodeStats(stats)
        File(stagingDir, HealthBridgeContract.QUEUE_STATS_FILE_NAME)
            .writeText(statsJson.toString(2), Charsets.UTF_8)
        File(stagingDir, HealthBridgeContract.DONE_FILE_NAME).writeText(dumpedAt, Charsets.UTF_8)
        HookLog.i("mi health queue built (fast): $statsJson")

        val finalDir = File(context.filesDir, HealthBridgeContract.DUMP_SUBDIR).apply { mkdirs() }
        val updatedFiles = arrayOf(
            HealthBridgeContract.META_FILE_NAME,
            HealthBridgeContract.QUEUE_FILE_NAME,
            HealthBridgeContract.QUEUE_STATS_FILE_NAME,
            HealthBridgeContract.DONE_FILE_NAME,
        )
        for (name in updatedFiles) {
            moveFileAtomically(File(stagingDir, name), File(finalDir, name))
        }
        stagingDir.deleteRecursively()

        publishQueue(context, finalDir)
        HookLog.i("fast queue dump finished: ${finalDir.absolutePath}")
        return DumpOutcome.Success(
            dumpedAt = dumpedAt,
            queueBytes = stats.bytes,
            recordCount = stats.totalRecords,
            mode = HealthBridgeContract.DUMP_MODE_QUEUE,
        )
    }

    /** Full diagnostic export: exports all tables to JSONL files under `rows/` plus `mihealth_queue.json`. */
    private fun dumpFullFrom(context: Application, db: Any): DumpOutcome.Success {
        val stagingDir = File(context.filesDir, HealthBridgeContract.DUMP_STAGING_SUBDIR)
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        val rowsDir = File(stagingDir, "rows").apply { mkdirs() }

        val dumpedAt = isoNow()
        val meta = buildMetaJson(context, db, dumpedAt, HealthBridgeContract.DUMP_MODE_FULL)
        File(stagingDir, HealthBridgeContract.META_FILE_NAME)
            .writeText(meta.toString(2), Charsets.UTF_8)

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

        var queueBytes = 0L
        var recordCount = 0
        try {
            val queueData = SHealthDbReader.buildQueueData(db)
            val queueFile = File(stagingDir, HealthBridgeContract.QUEUE_FILE_NAME)
            queueFile.writeText(HealthQueueCodec.encodeQueueToString(queueData), Charsets.UTF_8)
            val stats = queueData.stats(bytes = queueFile.length())
            queueBytes = stats.bytes
            recordCount = stats.totalRecords
            val statsJson = HealthQueueCodec.encodeStats(stats)
            File(stagingDir, HealthBridgeContract.QUEUE_STATS_FILE_NAME)
                .writeText(statsJson.toString(2), Charsets.UTF_8)
            HookLog.i("mi health queue built (full): $statsJson")
        } catch (t: Throwable) {
            errors.append("queue: $t\n")
            HookLog.e("build mi health queue failed", t)
        }

        if (errors.isNotEmpty()) {
            File(stagingDir, HealthBridgeContract.ERRORS_FILE_NAME)
                .writeText(errors.toString(), Charsets.UTF_8)
        }
        File(stagingDir, HealthBridgeContract.DONE_FILE_NAME).writeText(dumpedAt, Charsets.UTF_8)

        val finalDir = File(context.filesDir, HealthBridgeContract.DUMP_SUBDIR)
        swapStagingIntoFinal(stagingDir, finalDir)
        publishQueue(context, finalDir)
        HookLog.i("full dump finished: ${finalDir.absolutePath}")
        return DumpOutcome.Success(
            dumpedAt = dumpedAt,
            queueBytes = queueBytes,
            recordCount = recordCount,
            mode = HealthBridgeContract.DUMP_MODE_FULL,
        )
    }

    private fun buildMetaJson(
        context: Application,
        db: Any,
        dumpedAt: String,
        mode: String,
    ): JSONObject = JSONObject().apply {
        put("dumpedAt", dumpedAt)
        put("mode", mode)
        put("package", context.packageName)
        put("dbPath", runOrNull { Reflect.callMethod(db, "getPath") })
        put("sdkInt", Build.VERSION.SDK_INT)
        put("model", Build.MODEL)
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
            stagingDir.copyRecursively(finalDir, overwrite = true)
            stagingDir.deleteRecursively()
            if (backupDir.exists()) backupDir.deleteRecursively()
        }
    }

    private fun moveFileAtomically(src: File, dst: File) {
        if (!src.exists()) return
        dst.parentFile?.mkdirs()
        if (src.renameTo(dst)) return
        src.copyTo(dst, overwrite = true)
        src.delete()
    }

    private fun publishQueue(context: Application, outDir: File) = safely("publish queue") {
        val pubDir = context.getExternalFilesDir(HealthBridgeContract.DIR_NAME) ?: return@safely
        pubDir.mkdirs()
        // Publish queue & stats before `done` so readers observing `done` always see complete data.
        val files = arrayOf(
            HealthBridgeContract.QUEUE_FILE_NAME,
            HealthBridgeContract.QUEUE_STATS_FILE_NAME,
            HealthBridgeContract.DONE_FILE_NAME,
        )
        for (name in files) {
            val src = File(outDir, name)
            if (!src.exists()) continue
            val dst = File(pubDir, name)
            val tmp = File(pubDir, "$name.tmp")
            src.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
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

    private fun <T> retryOnDbLocked(label: String, block: () -> T): T {
        var lastError: Throwable? = null
        for (attempt in 1..DB_LOCK_MAX_RETRIES) {
            try {
                return block()
            } catch (t: Throwable) {
                if (!isDbLockedError(t) || attempt == DB_LOCK_MAX_RETRIES) {
                    throw t
                }
                lastError = t
                val delayMs = DB_LOCK_BASE_DELAY_MS shl (attempt - 1)
                HookLog.i("$label hit DB lock (attempt $attempt/$DB_LOCK_MAX_RETRIES), retrying in ${delayMs}ms")
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw t
                }
            }
        }
        throw lastError ?: IllegalStateException("$label failed")
    }

    internal fun isDbLockedError(t: Throwable): Boolean =
        generateSequence(t) { it.cause?.takeIf { c -> c !== it } }.take(8).any { cause ->
            cause is SQLiteDatabaseLockedException ||
                // Legacy Samsung SQLite throws com.samsung.android.database.sqlite.SQLiteDatabaseLockedException,
                // while SecSQLite (Samsung Health 6.30+) throws SecSQLiteLockedException.
                cause.javaClass.simpleName.contains("DatabaseLocked", ignoreCase = true) ||
                cause.javaClass.simpleName.contains("SQLiteLocked", ignoreCase = true)
        }

    private fun makeBundle(
        ok: Boolean,
        status: String,
        dumpedAt: String? = null,
        queueBytes: Long? = null,
        recordCount: Int? = null,
        error: String? = null,
    ): Bundle = Bundle().apply {
        putBoolean(HealthBridgeContract.BUNDLE_OK, ok)
        putString(HealthBridgeContract.BUNDLE_STATUS, status)
        if (dumpedAt != null) putString(HealthBridgeContract.BUNDLE_DUMPED_AT, dumpedAt)
        if (queueBytes != null) putLong(HealthBridgeContract.BUNDLE_QUEUE_BYTES, queueBytes)
        if (recordCount != null) putInt(HealthBridgeContract.BUNDLE_RECORD_COUNT, recordCount)
        if (error != null) putString(HealthBridgeContract.BUNDLE_ERROR, error)
    }

    private fun queryLong(db: Any, sql: String): Long? =
        SHealthDbReader.rawQuery(db, sql).use { if (it.moveToFirst()) it.getLong(0) else null }

    private fun quoteIdent(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    private fun isoNow(): String = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
}
