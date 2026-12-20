package com.alfred.wearbridge.hook.compat

import android.os.ParcelFileDescriptor
import com.alfred.wearbridge.core.compat.CacheMissReason
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatManifestCodec
import com.alfred.wearbridge.core.compat.JvmDescriptorParser
import com.alfred.wearbridge.core.compat.MemberKind
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.ResolvedMemberDescriptor
import com.alfred.wearbridge.core.compat.ResolvedPointRecord
import com.alfred.wearbridge.core.compat.TrippedRecord
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.runOrNull
import java.io.FileInputStream
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Abstraction over libxposed read-only remote storage (`RemotePreferences` + `openRemoteFile`)
 * so [FastManifestLoader] can be unit-tested on pure JVM without framework mocks.
 */
internal interface CompatRemoteReader {
    fun readIndexInt(key: String, defaultValue: Int): Int
    fun readIndexString(key: String): String?
    fun readRemoteFileText(fileName: String): String?
    fun readPrefsFallbackText(groupName: String): String?
}

/** Live libxposed API 102 read-only implementation backed by [HookRuntime]. */
internal object XposedCompatRemoteReader : CompatRemoteReader {
    const val KEY_MANIFEST_JSON = "manifest_json"

    override fun readIndexInt(key: String, defaultValue: Int): Int =
        runOrNull { HookRuntime.compatIndexPrefs()?.getInt(key, defaultValue) } ?: defaultValue

    override fun readIndexString(key: String): String? =
        runOrNull { HookRuntime.compatIndexPrefs()?.getString(key, null) }

    override fun readRemoteFileText(fileName: String): String? {
        val pfd: ParcelFileDescriptor = HookRuntime.openRemoteFileOrNull(fileName) ?: return null
        return runOrNull {
            pfd.use { fd ->
                FileInputStream(fd.fileDescriptor).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
        }
    }

    override fun readPrefsFallbackText(groupName: String): String? =
        runOrNull { HookRuntime.remotePreferencesOrNull(groupName)?.getString(KEY_MANIFEST_JSON, null) }
}

/** Result of loading a package's pre-scanned [PackageScanManifest] inside a hooked process. */
internal sealed interface ManifestLoadOutcome {
    data class Hit(
        val manifest: PackageScanManifest,
        val fromPrefsFallback: Boolean,
    ) : ManifestLoadOutcome

    data class Miss(
        val reason: CacheMissReason,
        val expectedFastKey: String,
    ) : ManifestLoadOutcome
}

/** Per-`(packageName, unitId)` control-plane entries from `RemotePreferences("compat_index")`. */
internal data class UnitControlState(
    val trippedRecord: TrippedRecord?,
    val override: UnitOverride?,
    val resetGen: Int,
)

/** Concrete reflection objects bound from a [ResolvedPointRecord] via [JvmDescriptorParser]. */
internal data class BoundPointMembers(
    val classes: List<Class<*>>,
    val methods: List<Method>,
    val constructors: List<Constructor<*>>,
    val fields: List<Field>,
    val classNames: Set<String>,
)

/**
 * Zero-JNI, zero-DEX-parsing fast manifest reader for hooked target processes (<5ms budget).
 *
 * Reads `RemotePreferences("compat_index")`, validates `schema_version` + `fastKey`, opens the
 * immutable `compat_<pkg>_<gen>.json` RemoteFile (or `PREFS:` fallback), and binds resolved
 * descriptors directly via [JvmDescriptorParser].
 */
internal class FastManifestLoader(
    private val reader: CompatRemoteReader = XposedCompatRemoteReader,
) {
    fun loadManifest(packageName: String, expectedFastKey: String): ManifestLoadOutcome {
        val schemaVersion = reader.readIndexInt(CompatIndexKeys.KEY_SCHEMA_VERSION, -1)
        if (schemaVersion != CompatIndexKeys.SCHEMA_VERSION) {
            return ManifestLoadOutcome.Miss(CacheMissReason.MISSING_INDEX, expectedFastKey)
        }

        val indexedFp = reader.readIndexString(CompatIndexKeys.fpKey(packageName))
        val indexedFile = reader.readIndexString(CompatIndexKeys.fileKey(packageName))
        if (indexedFp.isNullOrBlank() || indexedFile.isNullOrBlank()) {
            return ManifestLoadOutcome.Miss(CacheMissReason.MISSING_INDEX, expectedFastKey)
        }

        if (expectedFastKey.isNotEmpty() && indexedFp != expectedFastKey) {
            return ManifestLoadOutcome.Miss(CacheMissReason.FP_MISMATCH, expectedFastKey)
        }

        val isPrefsFallback = indexedFile.startsWith(CompatIndexKeys.PREFS_FALLBACK_PREFIX)
        val rawJson = if (isPrefsFallback) {
            val group = indexedFile.removePrefix(CompatIndexKeys.PREFS_FALLBACK_PREFIX)
            reader.readPrefsFallbackText(group)
        } else {
            reader.readRemoteFileText(indexedFile)
        } ?: return ManifestLoadOutcome.Miss(CacheMissReason.FILE_OPEN_ERROR, expectedFastKey)

        val manifest = CompatManifestCodec.decode(rawJson)
            ?: return ManifestLoadOutcome.Miss(CacheMissReason.FILE_OPEN_ERROR, expectedFastKey)

        if (expectedFastKey.isNotEmpty() && manifest.fingerprint.fastKey != expectedFastKey) {
            return ManifestLoadOutcome.Miss(CacheMissReason.FP_MISMATCH, expectedFastKey)
        }

        return ManifestLoadOutcome.Hit(manifest = manifest, fromPrefsFallback = isPrefsFallback)
    }

    fun readUnitControl(packageName: String, unitId: String): UnitControlState {
        val trippedRaw = reader.readIndexString(CompatIndexKeys.trippedKey(packageName, unitId))
        val overrideRaw = reader.readIndexString(CompatIndexKeys.overrideKey(packageName, unitId))
        val resetGen = reader.readIndexInt(CompatIndexKeys.resetGenKey(packageName, unitId), 0)
        return UnitControlState(
            trippedRecord = TrippedRecord.parse(trippedRaw),
            override = UnitOverride.fromName(overrideRaw),
            resetGen = resetGen,
        )
    }

    fun bindPoint(record: ResolvedPointRecord, classLoader: ClassLoader): BoundPointMembers {
        val classes = ArrayList<Class<*>>()
        val methods = ArrayList<Method>()
        val constructors = ArrayList<Constructor<*>>()
        val fields = ArrayList<Field>()
        val classNames = LinkedHashSet<String>()

        for (member in record.members) {
            bindMember(member, classLoader, classes, methods, constructors, fields, classNames)
        }
        return BoundPointMembers(
            classes = classes,
            methods = methods,
            constructors = constructors,
            fields = fields,
            classNames = classNames,
        )
    }

    private fun bindMember(
        member: ResolvedMemberDescriptor,
        classLoader: ClassLoader,
        classes: MutableList<Class<*>>,
        methods: MutableList<Method>,
        constructors: MutableList<Constructor<*>>,
        fields: MutableList<Field>,
        classNames: MutableSet<String>,
    ) {
        when (member.kind) {
            MemberKind.CLASS -> {
                if (member.owner.isNotBlank()) classNames.add(member.owner)
                JvmDescriptorParser.bindClass(member, classLoader)?.let(classes::add)
            }
            MemberKind.METHOD -> {
                JvmDescriptorParser.bindMethod(member, classLoader)?.let(methods::add)
            }
            MemberKind.CONSTRUCTOR -> {
                JvmDescriptorParser.bindConstructor(member, classLoader)?.let(constructors::add)
            }
            MemberKind.FIELD -> {
                JvmDescriptorParser.bindField(member, classLoader)?.let(fields::add)
            }
            MemberKind.METHOD_GROUP -> Unit
        }
    }
}
