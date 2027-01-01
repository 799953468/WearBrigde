package com.alfred.wearbridge.core.compat

/**
 * Shared key naming and constants for `RemotePreferences("compat_index")`,
 * immutable per-package RemoteFiles (`compat_<pkg>_<gen>.json`), and uplink broadcasts.
 */
object CompatIndexKeys {
    const val PREFS_NAME = "compat_index"
    const val SCHEMA_VERSION = 1
    const val MAX_REPORT_PAYLOAD_BYTES = 32_768
    const val PREFS_FALLBACK_PREFIX = "PREFS:"

    const val KEY_SCHEMA_VERSION = "schema_version"

    fun fileKey(packageName: String): String = "file:$packageName"

    fun fpKey(packageName: String): String = "fp:$packageName"

    fun trippedKey(packageName: String, unitId: String): String = "tripped:$packageName:$unitId"

    fun overrideKey(packageName: String, unitId: String): String = "override:$packageName:$unitId"

    fun resetGenKey(packageName: String, unitId: String): String = "reset_gen:$packageName:$unitId"

    fun remoteFileName(packageName: String, generation: Long): String =
        "compat_${packageName}_${generation}.json"

    fun prefsFallbackGroup(packageName: String): String =
        "compat_pkg_${packageName.replace('.', '_')}"
}

/** Static scan result of a [HookUnitSpec] stored inside [PackageScanManifest]. */
enum class StaticUnitStatus {
    AVAILABLE,
    DEGRADED,
    INCOMPATIBLE_STATIC,
    SDK_UNSUPPORTED,
    ;

    companion object {
        fun fromName(name: String?): StaticUnitStatus? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Effective availability state shared between hooked runtime and Companion UI. */
enum class HookAvailabilityState {
    AVAILABLE,
    DEGRADED,
    INCOMPATIBLE_STATIC,
    RUNTIME_FAILED,
    USER_DISABLED,
    PENDING_SCAN,
    NOT_INSTALLED,
    ;

    companion object {
        fun fromName(name: String?): HookAvailabilityState? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Resolution status of an individual [HookPointSpec] inside [PackageScanManifest]. */
enum class PointResolveStatus {
    RESOLVED,
    MISSING_REQUIRED,
    MISSING_GUARD,
    MISSING_OPTIONAL,
    AMBIGUOUS,
    RUNTIME_DEFERRED,
    ;

    companion object {
        fun fromName(name: String?): PointResolveStatus? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Which strategy tier resolved a point. */
enum class StrategyKind {
    EXACT,
    VERSION_PROFILE,
    DEX_SIGNATURE,
    RUNTIME_PROBE,
    ;

    companion object {
        fun fromName(name: String?): StrategyKind? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Mode used by Companion scanner to produce a [PackageScanManifest]. */
enum class ScanMode {
    DEXKIT_STATIC,
    REFLECT_ONLY_FALLBACK,
    ;

    companion object {
        fun fromName(name: String?): ScanMode? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Reason why a package scan fell back to [ScanMode.REFLECT_ONLY_FALLBACK]. */
enum class ScanFallbackReason {
    DEX_STRIPPED_APK,
    APK_UNREADABLE,
    DEXKIT_INIT_ERROR,
    ;

    companion object {
        fun fromName(name: String?): ScanFallbackReason? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Developer/manual override persisted in `compat_index` (`override:<pkg>:<unitId>`). */
enum class UnitOverride {
    FORCE_DISABLE,
    FORCE_ENABLE,
    ;

    companion object {
        fun fromName(name: String?): UnitOverride? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Uplink broadcast report kind (`ACTION_HOOK_COMPAT_REPORT`). */
enum class CompatReportType {
    INSTALL_SUMMARY,
    RUNTIME_FAULT,
    CACHE_MISS,
    ;

    companion object {
        fun fromName(name: String?): CompatReportType? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Lifecycle phase in which a runtime hook fault occurred. */
enum class FaultPhase {
    INSTALL,
    INVOCATION,
    RUNTIME_PROBE,
    ;

    companion object {
        fun fromName(name: String?): FaultPhase? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Why a hooked process observed a cache miss during startup. */
enum class CacheMissReason {
    MISSING_INDEX,
    FP_MISMATCH,
    FILE_OPEN_ERROR,
    ;

    companion object {
        fun fromName(name: String?): CacheMissReason? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/**
 * Persisted value for `tripped:<pkg>:<unitId>` in `RemotePreferences("compat_index")`.
 *
 * Wire format: `"$fastKey|$resetGen|$reasonCode|$timestampMs"`.
 * Because [fastKey] itself contains `|`, [parse] splits strictly on the last 3 `|` delimiters.
 */
data class TrippedRecord(
    val fastKey: String,
    val resetGen: Int,
    val reasonCode: String,
    val timestampMs: Long,
) {
    fun matches(currentFastKey: String, currentResetGen: Int): Boolean =
        fastKey == currentFastKey && resetGen == currentResetGen

    fun encode(): String {
        val safeReason = reasonCode.replace('|', '_')
        return "$fastKey|$resetGen|$safeReason|$timestampMs"
    }

    companion object {
        fun parse(raw: String?): TrippedRecord? {
            if (raw.isNullOrBlank()) return null
            val last = raw.lastIndexOf('|')
            if (last <= 0) return null
            val secondLast = raw.lastIndexOf('|', last - 1)
            if (secondLast <= 0) return null
            val thirdLast = raw.lastIndexOf('|', secondLast - 1)
            if (thirdLast <= 0) return null

            val fastKey = raw.substring(0, thirdLast)
            val resetGen = raw.substring(thirdLast + 1, secondLast).toIntOrNull() ?: return null
            val reasonCode = raw.substring(secondLast + 1, last)
            val timestampMs = raw.substring(last + 1).toLongOrNull() ?: return null
            if (fastKey.isEmpty()) return null
            return TrippedRecord(
                fastKey = fastKey,
                resetGen = resetGen,
                reasonCode = reasonCode,
                timestampMs = timestampMs,
            )
        }
    }
}

/** Complete APK + module + spec + SDK fingerprint stored inside [PackageScanManifest]. */
data class ApkFingerprint(
    val packageName: String,
    val longVersionCode: Long,
    val versionName: String,
    val lastUpdateTime: Long,
    val apkSetHash: String,
    val splitNames: List<String>,
    val moduleVersionCode: Int,
    val scanSchemaVersion: Int,
    val specRevision: String,
    val androidSdkInt: Int,
    val fastKey: String,
)

/**
 * Concrete resolved JVM symbol stored in [PackageScanManifest].
 *
 * [kind] is strictly one of `{CLASS, METHOD, CONSTRUCTOR, FIELD}` (a `METHOD_GROUP` point
 * resolves to a list of `METHOD` descriptors; a `CALLER_ALLOWLIST` resolves to `CLASS` descriptors).
 * For `FIELD`, [descriptor] carries the JVM field type descriptor (e.g. `Landroid/content/Context;`).
 */
data class ResolvedMemberDescriptor(
    val kind: MemberKind,
    val owner: String,
    val name: String = "",
    val descriptor: String = "",
    val isStatic: Boolean = false,
) {
    init {
        require(kind != MemberKind.METHOD_GROUP) {
            "ResolvedMemberDescriptor.kind must be CLASS, METHOD, CONSTRUCTOR, or FIELD"
        }
    }
}

/** Static resolution outcome for a single [HookPointSpec]. */
data class ResolvedPointRecord(
    val status: PointResolveStatus,
    val strategyUsed: StrategyKind? = null,
    val candidatesFound: Int = 0,
    val diagnosticHint: String? = null,
    val members: List<ResolvedMemberDescriptor> = emptyList(),
)

/** Static resolution outcome for a single [HookUnitSpec]. */
data class ScannedUnitResult(
    val unitId: String,
    val featureId: String,
    val status: StaticUnitStatus,
    val summaryReason: String? = null,
    val points: Map<String, ResolvedPointRecord> = emptyMap(),
)

/** Immutable per-package scan snapshot published to `compat_<pkg>_<gen>.json`. */
data class PackageScanManifest(
    val schemaVersion: Int = CompatIndexKeys.SCHEMA_VERSION,
    val generation: Long,
    val scannedAtMs: Long,
    val scanDurationMs: Long,
    val scanMode: ScanMode,
    val scanFallbackReason: ScanFallbackReason? = null,
    val fingerprint: ApkFingerprint,
    val units: Map<String, ScannedUnitResult>,
    val dexObservedClasses: Set<String> = emptySet(),
    val dexObservedStrings: Set<String> = emptySet(),
)

/** Single unit entry in an [InstallSummaryPayload]. */
data class InstallSummaryUnit(
    val unitId: String,
    val state: HookAvailabilityState,
    val installedHooks: Int,
    val elapsedMs: Long,
    val fallbackUsed: Boolean,
)

/** Uplink payload for [CompatReportType.INSTALL_SUMMARY]. */
data class InstallSummaryPayload(
    val units: List<InstallSummaryUnit>,
)

/** Uplink payload for [CompatReportType.RUNTIME_FAULT]. */
data class RuntimeFaultPayload(
    val unitId: String,
    val pointId: String?,
    val phase: FaultPhase,
    val tripped: Boolean,
    val errorClass: String,
    val errorMessage: String,
    val stackTop: String,
    val failureCount: Int,
    val resetGen: Int,
)

/** Uplink payload for [CompatReportType.CACHE_MISS]. */
data class CacheMissPayload(
    val reason: CacheMissReason,
    val expectedFastKey: String,
)
