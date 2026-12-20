package com.alfred.wearbridge.data.compat

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatManifestCodec
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.TrippedRecord
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.contract.PackageNames
import io.github.libxposed.service.XposedService
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/** Pure-JVM key-value abstraction over [SharedPreferences] for testing without Android stubs. */
interface CompatKeyValueStore {
    fun allEntries(): Map<String, Any?>
    fun getString(key: String): String?
    fun getInt(key: String, defaultValue: Int = 0): Int
    fun getLong(key: String, defaultValue: Long = 0L): Long
    fun edit(block: CompatKeyValueEditor.() -> Unit)
}

interface CompatKeyValueEditor {
    fun putString(key: String, value: String)
    fun putInt(key: String, value: Int)
    fun putLong(key: String, value: Long)
    fun remove(key: String)
}

/** [CompatKeyValueStore] backed by Android [SharedPreferences]. */
class SharedPrefsKeyValueStore(
    private val prefs: SharedPreferences,
) : CompatKeyValueStore {
    override fun allEntries(): Map<String, Any?> = prefs.all
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun getInt(key: String, defaultValue: Int): Int = prefs.getInt(key, defaultValue)
    override fun getLong(key: String, defaultValue: Long): Long = prefs.getLong(key, defaultValue)

    override fun edit(block: CompatKeyValueEditor.() -> Unit) {
        val editor = prefs.edit()
        val wrapper = object : CompatKeyValueEditor {
            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }

            override fun putInt(key: String, value: Int) {
                editor.putInt(key, value)
            }

            override fun putLong(key: String, value: Long) {
                editor.putLong(key, value)
            }

            override fun remove(key: String) {
                editor.remove(key)
            }
        }
        wrapper.block()
        editor.apply()
    }
}

/** Pure-JVM abstraction over libxposed [XposedService] remote file & preference primitives. */
interface RemoteCompatBackend {
    fun remotePreferences(group: String): CompatKeyValueStore
    fun writeRemoteFile(name: String, bytes: ByteArray)
    fun listRemoteFiles(): List<String>
    fun deleteRemoteFile(name: String): Boolean
    fun getScope(): List<String>
}

/** Production [RemoteCompatBackend] backed by libxposed API 102 [XposedService]. */
class XposedServiceRemoteBackend(
    private val service: XposedService,
) : RemoteCompatBackend {
    override fun remotePreferences(group: String): CompatKeyValueStore =
        SharedPrefsKeyValueStore(service.getRemotePreferences(group))

    override fun writeRemoteFile(name: String, bytes: ByteArray) {
        val pfd = service.openRemoteFile(name)
        pfd.use { descriptor ->
            FileOutputStream(descriptor.fileDescriptor).use { out ->
                out.channel.truncate(0L)
                out.write(bytes)
                out.flush()
                descriptor.fileDescriptor.sync()
            }
        }
    }

    override fun listRemoteFiles(): List<String> = service.listRemoteFiles().toList()

    override fun deleteRemoteFile(name: String): Boolean = service.deleteRemoteFile(name)

    override fun getScope(): List<String> = try {
        service.scope
    } catch (_: Throwable) {
        emptyList()
    }
}

/** Result of publishing a [PackageScanManifest] to local + remote storage. */
data class ManifestPublishResult(
    val generation: Long,
    val remotePublished: Boolean,
    val usedPrefsFallback: Boolean,
    val filePointer: String?,
)

/**
 * Manages authoritative local persistence (`filesDir/compat/<pkg>.json` + `compat_state`) and
 * tear-free atomic publishing to libxposed remote storage (`compat_<pkg>_<gen>.json` +
 * `RemotePreferences("compat_index")`), with automatic `PREFS:` fallback and orphan RemoteFile GC.
 */
class CompatRemoteStore(
    private val localDir: File,
    private val localStateStore: CompatKeyValueStore,
) {
    @Volatile
    private var remoteBackend: RemoteCompatBackend? = null

    private val lock = Any()

    fun attachRemoteBackend(backend: RemoteCompatBackend?) {
        synchronized(lock) {
            remoteBackend = backend
        }
    }

    fun hasRemoteBackend(): Boolean = remoteBackend != null

    fun currentScope(): Set<String>? {
        val backend = remoteBackend ?: return null
        return try {
            backend.getScope().toSet()
        } catch (_: Throwable) {
            null
        }
    }

    /** Allocates the next monotonic generation number for [packageName]. */
    fun nextGeneration(packageName: String): Long = synchronized(lock) {
        val key = localGenKey(packageName)
        val next = localStateStore.getLong(key, 0L) + 1L
        localStateStore.edit { putLong(key, next) }
        next
    }

    /** Loads the locally persisted [PackageScanManifest] for [packageName], if valid. */
    fun loadLocalManifest(packageName: String): PackageScanManifest? {
        val file = localManifestFile(packageName)
        if (!file.isFile) return null
        return try {
            val json = file.readText(StandardCharsets.UTF_8)
            CompatManifestCodec.decode(json)
        } catch (_: Throwable) {
            null
        }
    }

    /** Loads all locally persisted manifests keyed by package name. */
    fun loadAllLocalManifests(): Map<String, PackageScanManifest> {
        val result = LinkedHashMap<String, PackageScanManifest>()
        for (pkg in PackageNames.ALL_HOOK_SCOPES) {
            loadLocalManifest(pkg)?.let { result[pkg] = it }
        }
        return result
    }

    /**
     * Atomically writes [manifest] to local mirror first, then publishes to libxposed remote
     * storage (if bound) using the tear-free generation commit protocol:
     * 1. Write `compat_<pkg>_<gen>.json` (`truncate(0)` + write + `fd.sync()`).
     * 2. Commit `file:<pkg>`, `fp:<pkg>`, and prune stale `tripped:<pkg>:*` in `compat_index`.
     * 3. Delete remote generations `<= gen - 2` (retaining `gen - 1` grace file).
     */
    fun saveAndPublishManifest(manifest: PackageScanManifest): ManifestPublishResult = synchronized(lock) {
        val pkg = manifest.fingerprint.packageName
        val json = CompatManifestCodec.encode(manifest)
        val bytes = json.toByteArray(StandardCharsets.UTF_8)

        writeLocalManifestAtomically(pkg, bytes)
        localStateStore.edit {
            val existingGen = localStateStore.getLong(localGenKey(pkg), 0L)
            if (manifest.generation > existingGen) {
                putLong(localGenKey(pkg), manifest.generation)
            }
            pruneStaleLocalTrips(pkg, manifest.fingerprint.fastKey)
        }

        val backend = remoteBackend ?: return ManifestPublishResult(
            generation = manifest.generation,
            remotePublished = false,
            usedPrefsFallback = false,
            filePointer = null,
        )

        return publishManifestToRemoteLocked(backend, manifest, json, bytes)
    }

    /** Removes local + remote cache state for an uninstalled package. */
    fun removePackage(packageName: String) {
        synchronized(lock) {
            try {
                localManifestFile(packageName).delete()
            } catch (_: Throwable) {
            }
            localStateStore.edit {
                remove(localGenKey(packageName))
                val tripPrefix = "tripped:$packageName:"
                for (k in localStateStore.allEntries().keys) {
                    if (k.startsWith(tripPrefix)) remove(k)
                }
            }
            val backend = remoteBackend ?: return
            try {
                val index = backend.remotePreferences(CompatIndexKeys.PREFS_NAME)
                val tripPrefix = "tripped:$packageName:"
                index.edit {
                    remove(CompatIndexKeys.fileKey(packageName))
                    remove(CompatIndexKeys.fpKey(packageName))
                    for (k in index.allEntries().keys) {
                        if (k.startsWith(tripPrefix)) remove(k)
                    }
                }
                for (fileName in backend.listRemoteFiles()) {
                    val parsed = parseCompatFileName(fileName)
                    if (parsed?.first == packageName) {
                        backend.deleteRemoteFile(fileName)
                    }
                }
            } catch (t: Throwable) {
                logWarn("removePackage($packageName) remote cleanup failed", t)
            }
        }
    }

    // ---- Control-plane state (tripped / override / reset_gen) ----

    fun loadAllTrippedRecords(): Map<Pair<String, String>, TrippedRecord> {
        val result = LinkedHashMap<Pair<String, String>, TrippedRecord>()
        for ((key, value) in localStateStore.allEntries()) {
            if (!key.startsWith("tripped:")) continue
            val raw = value as? String ?: continue
            val parsedKey = splitScopedUnitKey(key, "tripped:") ?: continue
            val record = TrippedRecord.parse(raw) ?: continue
            result[parsedKey] = record
        }
        return result
    }

    fun loadAllOverrides(): Map<Pair<String, String>, UnitOverride> {
        val result = LinkedHashMap<Pair<String, String>, UnitOverride>()
        for ((key, value) in localStateStore.allEntries()) {
            if (!key.startsWith("override:")) continue
            val override = UnitOverride.fromName(value as? String) ?: continue
            val parsedKey = splitScopedUnitKey(key, "override:") ?: continue
            result[parsedKey] = override
        }
        return result
    }

    fun loadAllResetGens(): Map<Pair<String, String>, Int> {
        val result = LinkedHashMap<Pair<String, String>, Int>()
        for ((key, value) in localStateStore.allEntries()) {
            if (!key.startsWith("reset_gen:")) continue
            val gen = (value as? Number)?.toInt() ?: continue
            val parsedKey = splitScopedUnitKey(key, "reset_gen:") ?: continue
            result[parsedKey] = gen
        }
        return result
    }

    fun saveTrippedRecord(packageName: String, unitId: String, record: TrippedRecord) = synchronized(lock) {
        val key = CompatIndexKeys.trippedKey(packageName, unitId)
        val encoded = record.encode()
        localStateStore.edit { putString(key, encoded) }
        remoteBackend?.let { backend ->
            runSafely("publish tripped $packageName:$unitId") {
                backend.remotePreferences(CompatIndexKeys.PREFS_NAME).edit {
                    putInt(CompatIndexKeys.KEY_SCHEMA_VERSION, CompatIndexKeys.SCHEMA_VERSION)
                    putString(key, encoded)
                }
            }
        }
    }

    /** Increments `reset_gen:<pkg>:<unitId>` and clears `tripped:<pkg>:<unitId>` locally + remotely. */
    fun resetCircuitBreaker(packageName: String, unitId: String): Int = synchronized(lock) {
        val resetKey = CompatIndexKeys.resetGenKey(packageName, unitId)
        val tripKey = CompatIndexKeys.trippedKey(packageName, unitId)
        val nextResetGen = localStateStore.getInt(resetKey, 0) + 1
        localStateStore.edit {
            putInt(resetKey, nextResetGen)
            remove(tripKey)
        }
        remoteBackend?.let { backend ->
            runSafely("publish reset_gen $packageName:$unitId") {
                backend.remotePreferences(CompatIndexKeys.PREFS_NAME).edit {
                    putInt(CompatIndexKeys.KEY_SCHEMA_VERSION, CompatIndexKeys.SCHEMA_VERSION)
                    putInt(resetKey, nextResetGen)
                    remove(tripKey)
                }
            }
        }
        nextResetGen
    }

    fun setUnitOverride(packageName: String, unitId: String, override: UnitOverride?) = synchronized(lock) {
        val key = CompatIndexKeys.overrideKey(packageName, unitId)
        localStateStore.edit {
            if (override == null) remove(key) else putString(key, override.name)
        }
        remoteBackend?.let { backend ->
            runSafely("publish override $packageName:$unitId") {
                backend.remotePreferences(CompatIndexKeys.PREFS_NAME).edit {
                    putInt(CompatIndexKeys.KEY_SCHEMA_VERSION, CompatIndexKeys.SCHEMA_VERSION)
                    if (override == null) remove(key) else putString(key, override.name)
                }
            }
        }
    }

    /**
     * Re-publishes all locally cached manifests and control-plane keys (`tripped`, `override`,
     * `reset_gen`) to the bound [XposedService], then runs [gcOrphanRemoteFiles].
     */
    fun syncAllToRemote(installedPackages: Set<String>) {
        synchronized(lock) {
            val backend = remoteBackend ?: return
            val manifests = loadAllLocalManifests()
            for ((pkg, manifest) in manifests) {
                if (pkg !in installedPackages) continue
                val json = CompatManifestCodec.encode(manifest)
                publishManifestToRemoteLocked(
                    backend = backend,
                    manifest = manifest,
                    json = json,
                    bytes = json.toByteArray(StandardCharsets.UTF_8),
                )
            }
            runSafely("sync control plane to remote") {
                val index = backend.remotePreferences(CompatIndexKeys.PREFS_NAME)
                index.edit {
                    putInt(CompatIndexKeys.KEY_SCHEMA_VERSION, CompatIndexKeys.SCHEMA_VERSION)
                    for ((pair, rec) in loadAllTrippedRecords()) {
                        putString(CompatIndexKeys.trippedKey(pair.first, pair.second), rec.encode())
                    }
                    for ((pair, ov) in loadAllOverrides()) {
                        putString(CompatIndexKeys.overrideKey(pair.first, pair.second), ov.name)
                    }
                    for ((pair, rg) in loadAllResetGens()) {
                        putInt(CompatIndexKeys.resetGenKey(pair.first, pair.second), rg)
                    }
                }
            }
            gcOrphanRemoteFilesLocked(backend, installedPackages)
        }
    }

    /** Cleans up orphan `compat_*.json` remote files left behind by crashes or uninstalled packages. */
    fun gcOrphanRemoteFiles(installedPackages: Set<String>): Int = synchronized(lock) {
        val backend = remoteBackend ?: return 0
        gcOrphanRemoteFilesLocked(backend, installedPackages)
    }

    private fun publishManifestToRemoteLocked(
        backend: RemoteCompatBackend,
        manifest: PackageScanManifest,
        json: String,
        bytes: ByteArray,
    ): ManifestPublishResult {
        val pkg = manifest.fingerprint.packageName
        val gen = manifest.generation
        val fileName = CompatIndexKeys.remoteFileName(pkg, gen)

        var usedFallback = false
        var filePointer: String? = null

        try {
            backend.writeRemoteFile(fileName, bytes)
            filePointer = fileName
        } catch (t: Throwable) {
            logWarn("openRemoteFile write failed for $fileName, attempting PREFS fallback", t)
            if (bytes.size <= MAX_PREFS_FALLBACK_BYTES) {
                try {
                    val fallbackGroup = CompatIndexKeys.prefsFallbackGroup(pkg)
                    backend.remotePreferences(fallbackGroup).edit {
                        putString(KEY_FALLBACK_MANIFEST_JSON, json)
                    }
                    filePointer = "${CompatIndexKeys.PREFS_FALLBACK_PREFIX}$fallbackGroup"
                    usedFallback = true
                } catch (fallbackErr: Throwable) {
                    logWarn("PREFS fallback also failed for $pkg", fallbackErr)
                    return ManifestPublishResult(gen, remotePublished = false, usedPrefsFallback = false, filePointer = null)
                }
            } else {
                logWarn("Manifest for $pkg (${bytes.size}B) exceeds PREFS fallback cap", null)
                return ManifestPublishResult(gen, remotePublished = false, usedPrefsFallback = false, filePointer = null)
            }
        }

        // Step 2: Atomic control-plane commit in RemotePreferences("compat_index").
        val resolvedPointer = filePointer
        try {
            val index = backend.remotePreferences(CompatIndexKeys.PREFS_NAME)
            val existingEntries = index.allEntries()
            val tripPrefix = "tripped:$pkg:"
            index.edit {
                putInt(CompatIndexKeys.KEY_SCHEMA_VERSION, CompatIndexKeys.SCHEMA_VERSION)
                putString(CompatIndexKeys.fileKey(pkg), resolvedPointer)
                putString(CompatIndexKeys.fpKey(pkg), manifest.fingerprint.fastKey)
                // Prune stale trips whose fastKey no longer matches this APK version.
                for ((k, v) in existingEntries) {
                    if (!k.startsWith(tripPrefix)) continue
                    val rec = TrippedRecord.parse(v as? String)
                    if (rec == null || rec.fastKey != manifest.fingerprint.fastKey) {
                        remove(k)
                    }
                }
            }
        } catch (t: Throwable) {
            logWarn("commit compat_index failed for $pkg", t)
            return ManifestPublishResult(gen, remotePublished = false, usedPrefsFallback = usedFallback, filePointer = filePointer)
        }

        // Step 3: Delete remote generations <= gen - 2 (keep gen - 1 as concurrent-boot grace file).
        if (!usedFallback) {
            runSafely("prune old generations for $pkg") {
                for (remoteName in backend.listRemoteFiles()) {
                    val parsed = parseCompatFileName(remoteName) ?: continue
                    if (parsed.first == pkg && parsed.second <= gen - 2L) {
                        backend.deleteRemoteFile(remoteName)
                    }
                }
            }
        }

        return ManifestPublishResult(
            generation = gen,
            remotePublished = true,
            usedPrefsFallback = usedFallback,
            filePointer = filePointer,
        )
    }

    private fun gcOrphanRemoteFilesLocked(
        backend: RemoteCompatBackend,
        installedPackages: Set<String>,
    ): Int {
        var deleted = 0
        runSafely("gcOrphanRemoteFiles") {
            val index = backend.remotePreferences(CompatIndexKeys.PREFS_NAME)
            val allowedFiles = HashSet<String>()
            for (pkg in installedPackages) {
                if (pkg !in PackageNames.ALL_HOOK_SCOPES) continue
                val pointer = index.getString(CompatIndexKeys.fileKey(pkg)) ?: continue
                if (pointer.startsWith(CompatIndexKeys.PREFS_FALLBACK_PREFIX)) continue
                allowedFiles.add(pointer)
                val parsed = parseCompatFileName(pointer)
                if (parsed != null && parsed.second > 1L) {
                    // Retain gen - 1 grace file for in-flight readers.
                    allowedFiles.add(CompatIndexKeys.remoteFileName(parsed.first, parsed.second - 1L))
                }
            }
            for (remoteName in backend.listRemoteFiles()) {
                if (parseCompatFileName(remoteName) == null) continue
                if (remoteName !in allowedFiles) {
                    if (backend.deleteRemoteFile(remoteName)) {
                        deleted++
                    }
                }
            }
        }
        return deleted
    }

    private fun CompatKeyValueEditor.pruneStaleLocalTrips(pkg: String, currentFastKey: String) {
        val prefix = "tripped:$pkg:"
        for ((k, v) in localStateStore.allEntries()) {
            if (!k.startsWith(prefix)) continue
            val rec = TrippedRecord.parse(v as? String)
            if (rec == null || rec.fastKey != currentFastKey) {
                remove(k)
            }
        }
    }

    private fun writeLocalManifestAtomically(packageName: String, bytes: ByteArray) {
        if (!localDir.exists()) localDir.mkdirs()
        val target = localManifestFile(packageName)
        val tmp = File(localDir, "$packageName.json.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun localManifestFile(packageName: String): File = File(localDir, "$packageName.json")

    private fun localGenKey(packageName: String): String = "gen:$packageName"

    private fun runSafely(label: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            logWarn("$label failed", t)
        }
    }

    private fun logWarn(msg: String, t: Throwable?) {
        try {
            if (t != null) Log.w(TAG, msg, t) else Log.w(TAG, msg)
        } catch (_: Throwable) {
            // Pure-JVM unit tests have no Android Log stub.
        }
    }

    companion object {
        private const val TAG = "CompatRemoteStore"
        const val LOCAL_STATE_PREFS = "compat_state"
        const val KEY_FALLBACK_MANIFEST_JSON = "manifest_json"
        const val MAX_PREFS_FALLBACK_BYTES = 65_536

        private val COMPAT_FILE_REGEX = Regex("^compat_(.+)_(\\d+)\\.json$")

        fun create(context: Context): CompatRemoteStore {
            val app = context.applicationContext
            val dir = File(app.filesDir, "compat")
            val prefs = app.getSharedPreferences(LOCAL_STATE_PREFS, Context.MODE_PRIVATE)
            return CompatRemoteStore(
                localDir = dir,
                localStateStore = SharedPrefsKeyValueStore(prefs),
            )
        }

        internal fun parseCompatFileName(fileName: String): Pair<String, Long>? {
            val match = COMPAT_FILE_REGEX.matchEntire(fileName) ?: return null
            val pkg = match.groupValues[1]
            val gen = match.groupValues[2].toLongOrNull() ?: return null
            return pkg to gen
        }

        internal fun splitScopedUnitKey(fullKey: String, prefix: String): Pair<String, String>? {
            if (!fullKey.startsWith(prefix)) return null
            val rest = fullKey.substring(prefix.length)
            val sep = rest.indexOf(':')
            if (sep <= 0 || sep >= rest.lastIndex) return null
            return rest.substring(0, sep) to rest.substring(sep + 1)
        }
    }
}
