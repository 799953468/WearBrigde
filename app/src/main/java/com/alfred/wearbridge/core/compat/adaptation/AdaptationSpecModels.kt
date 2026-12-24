package com.alfred.wearbridge.core.compat.adaptation

/** High-level grouping for supported apps in WearBridge's adaptation matrix. */
enum class AppCategory {
    SAMSUNG_CORE,
    SAMSUNG_ECOSYSTEM,
    WATCH_COMPANION,
    PLATFORM_SYSTEM,
    OEM_INTEGRATION,
    ;

    companion object {
        fun fromName(name: String?): AppCategory? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Requirement classification distinguishing mandatory Samsung base vs feature/ROM-optional apps. */
enum class RequirementTier {
    REQUIRED,
    REQUIRED_FAMILY_ANY,
    FEATURE_OPTIONAL,
    ROM_ENHANCEMENT,
    INFO_REFERENCE,
    ;

    companion object {
        fun fromName(name: String?): RequirementTier? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Platform where the target software executes. */
enum class HostPlatform {
    PHONE_ANDROID,
    WEAR_OS,
    ;

    companion object {
        fun fromName(name: String?): HostPlatform? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** System/ROM applicability constraint for an app or capability note. */
enum class RomApplicability {
    ANY_ANDROID_14_PLUS,
    XIAOMI_HYPEROS_MIUI,
    REQUIRES_GMS,
    ;

    companion object {
        fun fromName(name: String?): RomApplicability? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Degree of static bytecode verification available for a target app. */
enum class VerificationDepth {
    FULL_DEXKIT,
    HYBRID_WITH_PROBES,
    RUNTIME_OR_VERSION_ONLY,
    ;

    companion object {
        fun fromName(name: String?): VerificationDepth? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Severity of an [IncompatibleVersionRule] match. */
enum class RuleSeverity {
    BLOCKING,
    DEGRADED_WARNING,
    ;

    companion object {
        fun fromName(name: String?): RuleSeverity? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Actionable remediation hint surfaced by the evaluator for UI quick-fix controls. */
enum class RemediationAction {
    INSTALL_APP,
    OPEN_STORE,
    REQUEST_LSP_SCOPE,
    REMOVE_LSP_SCOPE,
    RESET_CIRCUIT_BREAKER,
    REPAIR_SPAY_DB,
    OPEN_WATCH_PLUGIN,
    RESCAN_APK,
    OPEN_APP_INFO,
    ;

    companion object {
        fun fromName(name: String?): RemediationAction? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Unified 14-state fused adaptation status combining Layer 1 (version/variant/ROM), Layer 2 (DexKit), and Layer 3 (scope/runtime). */
enum class AppAdaptationState {
    NOT_APPLICABLE_ROM,
    NOT_INSTALLED_SIBLING,
    NOT_INSTALLED_OPTIONAL,
    NOT_INSTALLED_REQUIRED,
    WATCH_NOT_CONNECTED,
    UNSUPPORTED_VARIANT,
    INCOMPATIBLE_VERSION,
    RUNTIME_CIRCUIT_OPEN,
    INCOMPATIBLE_BYTECODE,
    MISSING_LSPOSED_SCOPE,
    PENDING_VERIFICATION,
    COMPATIBLE_DEGRADED,
    COMPATIBLE_BEYOND_TESTED,
    COMPATIBLE_VERIFIED,
    ;

    companion object {
        fun fromName(name: String?): AppAdaptationState? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Layer-1 version-range evaluation outcome. */
enum class VersionRangeMatchStatus {
    IN_TESTED_RANGE,
    ABOVE_TESTED_MAX,
    BELOW_MIN,
    DENYLIST_BLOCKING,
    DENYLIST_WARNING,
    UNSPECIFIED,
    ;

    companion object {
        fun fromName(name: String?): VersionRangeMatchStatus? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Lower or upper version boundary supporting `versionName`, `versionCode`, or both. */
data class VersionBound(
    val versionName: String? = null,
    val versionCode: Long? = null,
    val inclusive: Boolean = true,
) {
    val isEmpty: Boolean
        get() = versionName.isNullOrBlank() && (versionCode == null || versionCode <= 0L)
}

/** Known incompatible or degraded version rule with optional remediation guidance. */
data class IncompatibleVersionRule(
    val id: String,
    val matchPrefix: String? = null,
    val minBound: VersionBound? = null,
    val maxBound: VersionBound? = null,
    val variantId: String? = null,
    val severity: RuleSeverity,
    val reason: String,
    val remediationAction: RemediationAction? = null,
    val affectedFeatureIds: Set<String> = emptySet(),
)

/** Informational note attached to a version interval or app variant (e.g. SHM 1.5.4+ SA 2.0). */
data class VersionBehaviorNote(
    val minBound: VersionBound? = null,
    val maxBound: VersionBound? = null,
    val variantId: String? = null,
    val note: String,
)

/** Declarative version adaptation range for a [SupportedAppSpec] or [AppVariantSpec]. */
data class VersionRangeSpec(
    val minSupported: VersionBound? = null,
    val testedMin: VersionBound? = null,
    val testedMax: VersionBound? = null,
    val recommendedPattern: String? = null,
    val versionNameRegex: String? = null,
    val denylist: List<IncompatibleVersionRule> = emptyList(),
    val behaviorNotes: List<VersionBehaviorNote> = emptyList(),
) {
    /** Concise human-readable range summary for UI cards and diagnostic reports. */
    fun displaySummary(): String {
        val parts = ArrayList<String>(3)
        if (!recommendedPattern.isNullOrBlank()) {
            parts.add("推荐 $recommendedPattern")
        }
        val minText = minSupported?.versionName?.takeIf { it.isNotBlank() }
        val maxText = testedMax?.versionName?.takeIf { it.isNotBlank() }
        val testedMinText = testedMin?.versionName?.takeIf { it.isNotBlank() }
        when {
            minText != null && maxText != null -> parts.add("已测 $minText ~ $maxText")
            testedMinText != null && maxText != null -> parts.add("已测 $testedMinText ~ $maxText")
            minText != null -> parts.add("最低 $minText+")
            maxText != null -> parts.add("已测至 $maxText")
        }
        return parts.joinToString(" · ").ifEmpty { "不限版本（动态校验）" }
    }
}

/** Declarative probe distinguishing app channels/vendors sharing the same package name. */
sealed interface VariantProbeRule {
    data class HasProviderClass(val className: String) : VariantProbeRule
    data class HasAuthority(val authority: String) : VariantProbeRule
    data class HasMetaData(val key: String, val expected: String? = null) : VariantProbeRule
    data class SigningCertSha256In(val digests: Set<String>) : VariantProbeRule
    data class DexClassOrStringExists(
        val className: String? = null,
        val stringLiteral: String? = null,
    ) : VariantProbeRule
    data class VersionNameMatches(val regex: String) : VariantProbeRule
}

/** Channel or OEM variant descriptor (e.g. Samsung Health Global vs CN; Xiaomi vs AOSP DeskClock). */
data class AppVariantSpec(
    val variantId: String,
    val displayLabel: String,
    val supported: Boolean = true,
    val probes: List<VariantProbeRule> = emptyList(),
    val versionRangeOverride: VersionRangeSpec? = null,
    val variantHint: String? = null,
)

/** Single inspectable software entry in [AdaptationCatalog], uniquely keyed by [appId]. */
data class SupportedAppSpec(
    val appId: String,
    val packageName: String,
    val displayName: String,
    val familyId: String? = null,
    val category: AppCategory,
    val tier: RequirementTier,
    val platform: HostPlatform = HostPlatform.PHONE_ANDROID,
    val romApplicability: RomApplicability = RomApplicability.ANY_ANDROID_14_PLUS,
    val requiresLsposedScope: Boolean = false,
    val requiresRootForFullFeature: Boolean = false,
    val minAndroidSdk: Int = 34,
    val verificationDepth: VerificationDepth = VerificationDepth.RUNTIME_OR_VERSION_ONLY,
    val roleSummary: String = "",
    val dependsOnAppIds: Set<String> = emptySet(),
    val affectedFeatureIds: Set<String> = emptySet(),
    val linkedConfigSwitchKeys: Set<String> = emptySet(),
    val linkedHookUnitIds: Set<String> = emptySet(),
    val legacyHookNames: Set<String> = emptySet(),
    val versionRange: VersionRangeSpec = VersionRangeSpec(),
    val variants: List<AppVariantSpec> = emptyList(),
)

/** Footer informational note for capabilities that do not require an extra companion package. */
data class CapabilityNote(
    val id: String,
    val title: String,
    val summary: String,
    val romApplicability: RomApplicability = RomApplicability.ANY_ANDROID_14_PLUS,
)

/** Root adaptation catalog loaded from built-in baseline JSON and optional remote overlay. */
data class AdaptationCatalog(
    val catalogSchemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val catalogVersion: String = "1.0.0",
    val minModuleVersionCode: Int = 1,
    val apps: List<SupportedAppSpec> = emptyList(),
    val notes: List<CapabilityNote> = emptyList(),
) {
    fun appById(appId: String): SupportedAppSpec? = apps.firstOrNull { it.appId == appId }

    fun appsByPackage(packageName: String): List<SupportedAppSpec> =
        apps.filter { it.packageName == packageName }

    fun appsByFamily(familyId: String): List<SupportedAppSpec> =
        apps.filter { it.familyId == familyId }

    /** All phone-side package names that declare `requiresLsposedScope == true`. */
    fun scopedPackageNames(): Set<String> = apps
        .filter { it.platform == HostPlatform.PHONE_ANDROID && it.requiresLsposedScope }
        .mapTo(LinkedHashSet()) { it.packageName }

    /** All phone-side package names inspected via `PackageManager`. */
    fun inspectedPhonePackages(): Set<String> = apps
        .filter { it.platform == HostPlatform.PHONE_ANDROID }
        .mapTo(LinkedHashSet()) { it.packageName }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        val EMPTY = AdaptationCatalog()
    }
}

/** Final fused evaluation snapshot for one [SupportedAppSpec] on the current device. */
data class AppAdaptationEvaluation(
    val appId: String,
    val spec: SupportedAppSpec,
    val installed: Boolean,
    val installedVersionName: String? = null,
    val installedVersionCode: Long? = null,
    val detectedVariantId: String? = null,
    val detectedVariantLabel: String? = null,
    val versionMatchStatus: VersionRangeMatchStatus = VersionRangeMatchStatus.UNSPECIFIED,
    val state: AppAdaptationState,
    val layer1Summary: String,
    val layer2Summary: String,
    val layer3Summary: String,
    val reason: String? = null,
    val activeNotes: List<String> = emptyList(),
    val remediationActions: List<RemediationAction> = emptyList(),
    val hiddenOnCurrentDevice: Boolean = false,
)
