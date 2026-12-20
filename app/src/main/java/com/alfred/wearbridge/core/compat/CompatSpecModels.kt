package com.alfred.wearbridge.core.compat

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.PriorityQueue

/** Kind of target symbol described by a [HookPointSpec] or [ResolvedMemberDescriptor]. */
enum class MemberKind {
    CLASS,
    METHOD,
    CONSTRUCTOR,
    FIELD,
    METHOD_GROUP,
    ;

    companion object {
        fun fromName(name: String?): MemberKind? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Role a resolved symbol plays inside a hook unit. */
enum class PointRole {
    HOOK_TARGET,
    REFLECT_CALL,
    REFLECT_FIELD,
    CALLER_ALLOWLIST,
}

/** Compatibility criticality of a [HookPointSpec]. */
enum class PointImportance {
    /** Missing or ambiguous -> unit becomes [StaticUnitStatus.INCOMPATIBLE_STATIC]. */
    REQUIRED,

    /**
     * Crash-prevention guard coupled to a spoof (e.g., `SupportApi.initialize`,
     * `EnableSystemDndKt` on SDK >= 36). Missing -> parent spoof refuses to install.
     */
    SAFETY_GUARD,

    /** Missing -> unit still activates in [StaticUnitStatus.DEGRADED]. */
    OPTIONAL_CAPABILITY,

    /** Legacy-version-only hook (e.g., SHM 1.3 ECG TNC); missing still yields AVAILABLE. */
    OPTIONAL_LEGACY,
}

/** Host process filter for a [HookUnitSpec]. */
enum class ProcessScope {
    MAIN_ONLY,
    ALL_PROCESSES,
    NON_MAIN_ONLY,
    EXACT_SUFFIX,
}

/** Lifecycle phase in which a [HookUnitSpec] installs hooks. */
enum class InstallPhase {
    EARLY_PACKAGE_READY,
    AFTER_APP_CREATE,
    BOTH,
}

/** Whether a unit's config switch is evaluated at install time or per invocation. */
enum class ConfigGatingMode {
    INSTALL_TIME,
    LIVE_PER_CALL,
}

/** Expected candidate count for static resolution. */
enum class MatchCardinality {
    /** Strictly 1 match; 0 -> missing, >1 -> AMBIGUOUS (never guesses). */
    EXACT_ONE,

    /** All matches within `[minMatches, maxMatches]` (for [MemberKind.METHOD_GROUP] / allowlists). */
    ALL_MATCHING,
}

/** Behavior when WearBridge hook-body code fails on an invocation. */
enum class FailOpenMode {
    /** Delegate to original host method (`chain.proceed()`) or return its result. */
    PROCEED_ORIGINAL,

    /**
     * Invoke a unit-supplied error fallback (e.g., error `Bundle` for synthetic
     * `ContentProvider.call` methods like `__wearbridge_dump__`) without forwarding synthetic
     * method names into host `chain.proceed()`.
     */
    CUSTOM_FALLBACK,
}

/** Optional JVM modifier constraint for [ResolutionStrategy.DexStructuralSignature]. */
enum class ModifierConstraint {
    ANY,
    STATIC_ONLY,
    NON_STATIC_ONLY,
}

/**
 * Typed unit-to-package requirement under a user-facing [FeatureSpec].
 * Handles WearBridge's 3-plugin watch family and optional companion packages (like `SPAY_GEAR`).
 */
sealed interface FeatureUnitRequirement {
    val referencedUnitIds: Set<String>

    /**
     * Evaluates [unitIds] across whichever package(s) in [packages] are currently installed;
     * uninstalled sibling plugins never taint readiness.
     */
    data class PackageFamilyAnyInstalled(
        val unitIds: Set<String>,
        val packages: Set<String>,
    ) : FeatureUnitRequirement {
        override val referencedUnitIds: Set<String> get() = unitIds
    }

    /**
     * Ignored when [packageName] is `NOT_INSTALLED` (e.g. `SPAY_GEAR` under
     * `wearable_device_unlock`). When installed, degradation/failure downgrades the feature.
     */
    data class OptionalIfPackageUninstalled(
        val unitId: String,
        val packageName: String,
    ) : FeatureUnitRequirement {
        override val referencedUnitIds: Set<String> get() = setOf(unitId)
    }

    /** Required unit on a specific target package (e.g. `deskclock.alarm.bridge` on DeskClock). */
    data class RequiredOnPackage(
        val unitId: String,
        val packageName: String,
    ) : FeatureUnitRequirement {
        override val referencedUnitIds: Set<String> get() = setOf(unitId)
    }
}

/** User-facing feature specification aggregating one or more [HookUnitSpec]s across packages. */
data class FeatureSpec(
    val featureId: String,
    val displayName: String,
    val configSwitchKey: String?,
    val requirements: List<FeatureUnitRequirement>,
)

/** Exact JVM symbol coordinate used by Tier 1 and Tier 2 strategies. */
data class ExactSymbolTarget(
    val owner: String,
    val name: String = "",
    val descriptor: String = "",
    val isStatic: Boolean? = null,
)

/** Version-bounded R8 symbol mapping entry (only fires inside `[minVersionCode, maxVersionCode]` and optional [versionNamePrefix]). */
data class VersionProfileEntry(
    val packageName: String? = null,
    val minVersionCode: Long = 0L,
    val maxVersionCode: Long = Long.MAX_VALUE,
    val versionNamePrefix: String? = null,
    val target: ExactSymbolTarget,
)

/** 4-tier progressive resolution strategy for locating a [HookPointSpec]. */
sealed interface ResolutionStrategy {
    val kind: StrategyKind

    /** Tier 1: Exact unobfuscated class/member name + JVM descriptor. */
    data class ExactSymbol(
        val target: ExactSymbolTarget,
    ) : ResolutionStrategy {
        override val kind: StrategyKind = StrategyKind.EXACT
    }

    /** Tier 2: Explicit `longVersionCode`-bounded R8 mapping table. */
    data class VersionProfiledMap(
        val profiles: List<VersionProfileEntry>,
    ) : ResolutionStrategy {
        override val kind: StrategyKind = StrategyKind.VERSION_PROFILE
    }

    /** Tier 3: Declarative static DEX structural/bytecode signature (Companion DexKit only). */
    data class DexStructuralSignature(
        val searchPackages: List<String> = emptyList(),
        val anchorRef: String? = null,
        val ownerClassName: String? = null,
        val superClass: String? = null,
        val interfaces: List<String> = emptyList(),
        val modifierConstraint: ModifierConstraint = ModifierConstraint.ANY,
        val returnType: String? = null,
        val returnTypeSuffix: String? = null,
        val paramTypes: List<String>? = null,
        val usingStrings: List<String> = emptyList(),
        val usingNumbers: List<Long> = emptyList(),
        val invokedMethods: List<String> = emptyList(),
        val callerMethods: List<String> = emptyList(),
        val fieldTypes: List<String> = emptyList(),
        val minFieldCount: Int = 0,
        val methodNameCandidates: List<String> = emptyList(),
    ) : ResolutionStrategy {
        override val kind: StrategyKind = StrategyKind.DEX_SIGNATURE
    }

    /** Tier 4: In-process runtime structural discovery (e.g., APEX Bluetooth `RemoteDevices`). */
    data class RuntimeProbe(
        val probeId: String,
        val description: String = "",
    ) : ResolutionStrategy {
        override val kind: StrategyKind = StrategyKind.RUNTIME_PROBE
    }
}

/** Post-match verification guard run before accepting any strategy match. */
sealed interface MemberValidator {
    data class ReturnTypeIs(val descriptor: String) : MemberValidator
    data class ReturnTypeSuffix(val suffix: String) : MemberValidator
    data class ParamCount(
        val exact: Int? = null,
        val min: Int? = null,
        val max: Int? = null,
    ) : MemberValidator

    data class HasEnumConstant(val constantName: String) : MemberValidator
    data class DeclaringClassMinFields(
        val minFields: Int,
        val requiredFieldTypes: Set<String> = emptySet(),
    ) : MemberValidator

    data class StaticModifier(val isStatic: Boolean) : MemberValidator
}

/** Circuit-breaker threshold policy for a [HookUnitSpec]. */
data class CircuitBreakerPolicy(
    val installFailureThreshold: Int = 1,
    val linkageFatalThreshold: Int = 1,
    val structuralFatalThreshold: Int = 2,
    val logicFailureThreshold: Int = 5,
    val windowMs: Long = 60_000L,
    val resetOnSuccess: Boolean = true,
) {
    init {
        require(installFailureThreshold >= 1) { "installFailureThreshold must be >= 1" }
        require(linkageFatalThreshold >= 1) { "linkageFatalThreshold must be >= 1" }
        require(structuralFatalThreshold >= 1) { "structuralFatalThreshold must be >= 1" }
        require(logicFailureThreshold >= 1) { "logicFailureThreshold must be >= 1" }
        require(windowMs > 0L) { "windowMs must be > 0" }
    }

    companion object {
        val DEFAULT = CircuitBreakerPolicy()
    }
}

/** Declarative specification of a single class/method/ctor/field/method-group target. */
data class HookPointSpec(
    val pointId: String,
    val kind: MemberKind,
    val role: PointRole,
    val importance: PointImportance,
    val allowInProcessFallback: Boolean,
    val cardinality: MatchCardinality = if (kind == MemberKind.METHOD_GROUP || role == PointRole.CALLER_ALLOWLIST) {
        MatchCardinality.ALL_MATCHING
    } else {
        MatchCardinality.EXACT_ONE
    },
    val minMatches: Int = 1,
    val maxMatches: Int = 32,
    val failOpenMode: FailOpenMode = FailOpenMode.PROCEED_ORIGINAL,
    val strategies: List<ResolutionStrategy>,
    val postValidators: List<MemberValidator> = emptyList(),
)

/**
 * Atomic unit of static scanning, compatibility evaluation, hook installation, and circuit-breaking
 * within a target package (or package family), process scope, and lifecycle phase.
 */
data class HookUnitSpec(
    val unitId: String,
    val featureId: String,
    val targetPackages: Set<String>,
    val processScope: ProcessScope,
    val processSuffix: String? = null,
    val installPhase: InstallPhase,
    val requireFirstPackage: Boolean = true,
    val configSwitchKey: String? = null,
    val configGatingMode: ConfigGatingMode = ConfigGatingMode.LIVE_PER_CALL,
    val minSdk: Int = 34,
    val maxSdk: Int = Int.MAX_VALUE,
    val dependsOnUnits: Set<String> = emptySet(),
    val points: List<HookPointSpec>,
    val breakerPolicy: CircuitBreakerPolicy = CircuitBreakerPolicy.DEFAULT,
) {
    /** True when this unit should execute in [processName] of [packageName]. */
    fun matchesProcess(packageName: String, processName: String): Boolean = when (processScope) {
        ProcessScope.ALL_PROCESSES -> true
        ProcessScope.MAIN_ONLY -> processName == packageName
        ProcessScope.NON_MAIN_ONLY -> processName != packageName
        ProcessScope.EXACT_SUFFIX -> {
            val suffix = processSuffix.orEmpty()
            suffix.isNotEmpty() && processName == "$packageName$suffix"
        }
    }

    /** True when every REQUIRED and SAFETY_GUARD point allows safe in-process fallback. */
    fun allRequiredAllowInProcessFallback(): Boolean = points
        .filter { it.importance == PointImportance.REQUIRED || it.importance == PointImportance.SAFETY_GUARD }
        .all { it.allowInProcessFallback }
}

/**
 * Validated registry of all [FeatureSpec]s and [HookUnitSpec]s.
 *
 * Enforces structural invariants (unique IDs, valid anchor order, DAG dependency graph, and
 * no `EARLY_PACKAGE_READY -> AFTER_APP_CREATE` phase inversion) and computes a deterministic
 * 8-hex-character [specRevision] so dev/debug builds auto-invalidate stale scan caches.
 */
class HookSpecRegistry(
    val features: List<FeatureSpec>,
    val units: List<HookUnitSpec>,
) {
    private val unitsById: Map<String, HookUnitSpec> = units.associateBy { it.unitId }
    private val featuresById: Map<String, FeatureSpec> = features.associateBy { it.featureId }
    private val orderedUnits: List<HookUnitSpec>

    /** Deterministic 8-hex SHA-256 over canonical spec definitions (used in `fastKey` `r=...`). */
    val specRevision: String

    init {
        orderedUnits = validateAndSort()
        specRevision = computeSpecRevision(orderedUnits)
    }

    fun unitById(unitId: String): HookUnitSpec? = unitsById[unitId]

    fun featureById(featureId: String): FeatureSpec? = featuresById[featureId]

    /** All registered units in deterministic dependency-first topological order. */
    fun topologicalUnits(): List<HookUnitSpec> = orderedUnits

    /** Units targeting [packageName] in topological order. */
    fun unitsForPackage(packageName: String): List<HookUnitSpec> =
        orderedUnits.filter { packageName in it.targetPackages }

    private fun validateAndSort(): List<HookUnitSpec> {
        val seenUnitIds = HashSet<String>(units.size)
        for (unit in units) {
            require(unit.unitId.isNotBlank()) { "HookUnitSpec.unitId must not be blank" }
            require(seenUnitIds.add(unit.unitId)) { "Duplicate HookUnitSpec.unitId: ${unit.unitId}" }
            require(unit.featureId.isNotBlank()) { "HookUnitSpec(${unit.unitId}).featureId must not be blank" }
            require(unit.targetPackages.isNotEmpty()) {
                "HookUnitSpec(${unit.unitId}).targetPackages must not be empty"
            }
            if (unit.processScope == ProcessScope.EXACT_SUFFIX) {
                require(!unit.processSuffix.isNullOrBlank()) {
                    "HookUnitSpec(${unit.unitId}) requires non-blank processSuffix for EXACT_SUFFIX"
                }
            }
            require(unit.minSdk <= unit.maxSdk) {
                "HookUnitSpec(${unit.unitId}) invalid SDK range ${unit.minSdk}..${unit.maxSdk}"
            }

            val seenPoints = LinkedHashSet<String>(unit.points.size)
            for (point in unit.points) {
                require(point.pointId.isNotBlank()) {
                    "HookUnitSpec(${unit.unitId}) has blank pointId"
                }
                require(seenPoints.add(point.pointId)) {
                    "Duplicate pointId '${point.pointId}' in unit '${unit.unitId}'"
                }
                require(point.minMatches >= 0 && point.minMatches <= point.maxMatches) {
                    "Invalid match bounds ${point.minMatches}..${point.maxMatches} on ${unit.unitId}.${point.pointId}"
                }
                require(point.strategies.isNotEmpty()) {
                    "HookPointSpec ${unit.unitId}.${point.pointId} must declare at least one strategy"
                }
                for (strategy in point.strategies) {
                    if (strategy is ResolutionStrategy.DexStructuralSignature && strategy.anchorRef != null) {
                        val anchor = strategy.anchorRef
                        require(anchor != point.pointId && anchor in seenPoints) {
                            "Invalid anchorRef '$anchor' on ${unit.unitId}.${point.pointId}: " +
                                "anchor must reference an earlier pointId in the same unit"
                        }
                    }
                    if (strategy is ResolutionStrategy.VersionProfiledMap) {
                        for (profile in strategy.profiles) {
                            require(profile.minVersionCode <= profile.maxVersionCode) {
                                "Invalid VersionProfileEntry range on ${unit.unitId}.${point.pointId}"
                            }
                        }
                    }
                }
            }
        }

        // Validate dependencies, phase-inversion invariant, and DAG acyclicity via Kahn's algorithm.
        val inDegree = HashMap<String, Int>(units.size)
        val dependents = HashMap<String, MutableList<String>>(units.size)
        for (unit in units) {
            inDegree[unit.unitId] = 0
            dependents[unit.unitId] = ArrayList()
        }

        for (unit in units) {
            for (depId in unit.dependsOnUnits) {
                require(depId != unit.unitId) { "Self-dependency on unit '${unit.unitId}'" }
                val dep = unitsById[depId]
                    ?: throw IllegalArgumentException(
                        "Unit '${unit.unitId}' depends on unknown unit '$depId'",
                    )
                if (unit.installPhase == InstallPhase.EARLY_PACKAGE_READY) {
                    require(dep.installPhase == InstallPhase.EARLY_PACKAGE_READY) {
                        "Phase inversion: EARLY_PACKAGE_READY unit '${unit.unitId}' cannot depend on " +
                            "${dep.installPhase} unit '${dep.unitId}'"
                    }
                }
                dependents.getValue(depId).add(unit.unitId)
                inDegree[unit.unitId] = inDegree.getValue(unit.unitId) + 1
            }
        }

        val ready = PriorityQueue<String>()
        for ((id, deg) in inDegree) {
            if (deg == 0) ready.add(id)
        }
        val sorted = ArrayList<HookUnitSpec>(units.size)
        while (ready.isNotEmpty()) {
            val id = ready.poll()!!
            sorted.add(unitsById.getValue(id))
            for (next in dependents.getValue(id)) {
                val updated = inDegree.getValue(next) - 1
                inDegree[next] = updated
                if (updated == 0) ready.add(next)
            }
        }
        if (sorted.size != units.size) {
            val cycleNodes = inDegree.filterValues { it > 0 }.keys.sorted()
            throw IllegalArgumentException("Dependency cycle detected among units: $cycleNodes")
        }

        // Validate FeatureSpecs.
        val seenFeatureIds = HashSet<String>(features.size)
        for (feature in features) {
            require(feature.featureId.isNotBlank()) { "FeatureSpec.featureId must not be blank" }
            require(seenFeatureIds.add(feature.featureId)) {
                "Duplicate FeatureSpec.featureId: ${feature.featureId}"
            }
            for (req in feature.requirements) {
                require(req.referencedUnitIds.isNotEmpty()) {
                    "FeatureSpec(${feature.featureId}) has requirement with empty unitIds"
                }
                for (unitId in req.referencedUnitIds) {
                    require(unitId in unitsById) {
                        "FeatureSpec(${feature.featureId}) references unknown unitId '$unitId'"
                    }
                }
                if (req is FeatureUnitRequirement.PackageFamilyAnyInstalled) {
                    require(req.packages.isNotEmpty()) {
                        "FeatureSpec(${feature.featureId}) PackageFamilyAnyInstalled requires non-empty packages"
                    }
                }
            }
        }

        return sorted
    }

    companion object {
        /** Empty baseline registry for Phase 0 before feature hooks are migrated in Phases 2-4. */
        val EMPTY = HookSpecRegistry(emptyList(), emptyList())

        internal fun computeSpecRevision(orderedUnits: List<HookUnitSpec>): String {
            val canonical = buildString(1024) {
                for (unit in orderedUnits.sortedBy { it.unitId }) {
                    append("U|").append(unit.unitId)
                    append('|').append(unit.featureId)
                    append('|').append(unit.targetPackages.sorted().joinToString(","))
                    append('|').append(unit.processScope.name)
                    append('|').append(unit.processSuffix.orEmpty())
                    append('|').append(unit.installPhase.name)
                    append('|').append(unit.requireFirstPackage)
                    append('|').append(unit.configSwitchKey.orEmpty())
                    append('|').append(unit.configGatingMode.name)
                    append('|').append(unit.minSdk).append("..").append(unit.maxSdk)
                    append('|').append(unit.dependsOnUnits.sorted().joinToString(","))
                    append('\n')
                    for (point in unit.points) {
                        append("  P|").append(point.pointId)
                        append('|').append(point.kind.name)
                        append('|').append(point.role.name)
                        append('|').append(point.importance.name)
                        append('|').append(point.allowInProcessFallback)
                        append('|').append(point.cardinality.name)
                        append('|').append(point.minMatches).append("..").append(point.maxMatches)
                        append('|').append(point.failOpenMode.name)
                        append('\n')
                        for (strategy in point.strategies) {
                            append("    S|").append(canonicalStrategy(strategy)).append('\n')
                        }
                        for (validator in point.postValidators) {
                            append("    V|").append(canonicalValidator(validator)).append('\n')
                        }
                    }
                }
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(StandardCharsets.UTF_8))
            return buildString(8) {
                for (i in 0 until 4) {
                    val b = digest[i].toInt() and 0xFF
                    append(HEX_CHARS[b ushr 4])
                    append(HEX_CHARS[b and 0x0F])
                }
            }
        }

        private fun canonicalStrategy(strategy: ResolutionStrategy): String = when (strategy) {
            is ResolutionStrategy.ExactSymbol ->
                "EXACT:${strategy.target.owner}#${strategy.target.name}:${strategy.target.descriptor}:${strategy.target.isStatic}"
            is ResolutionStrategy.VersionProfiledMap ->
                "VPROF:" + strategy.profiles.joinToString(";") { p ->
                    "${p.packageName.orEmpty()}[${p.minVersionCode}..${p.maxVersionCode}:${p.versionNamePrefix.orEmpty()}]=" +
                        "${p.target.owner}#${p.target.name}:${p.target.descriptor}:${p.target.isStatic}"
                }
            is ResolutionStrategy.DexStructuralSignature ->
                "DEX:pkg=${strategy.searchPackages.joinToString(",")};" +
                    "anc=${strategy.anchorRef.orEmpty()};" +
                    "own=${strategy.ownerClassName.orEmpty()};" +
                    "sup=${strategy.superClass.orEmpty()};" +
                    "ifc=${strategy.interfaces.joinToString(",")};" +
                    "mod=${strategy.modifierConstraint.name};" +
                    "ret=${strategy.returnType.orEmpty()};" +
                    "rsuf=${strategy.returnTypeSuffix.orEmpty()};" +
                    "prm=${strategy.paramTypes?.joinToString(",") ?: "*"};" +
                    "str=${strategy.usingStrings.joinToString(",")};" +
                    "num=${strategy.usingNumbers.joinToString(",")};" +
                    "inv=${strategy.invokedMethods.joinToString(",")};" +
                    "clr=${strategy.callerMethods.joinToString(",")};" +
                    "fld=${strategy.fieldTypes.joinToString(",")};" +
                    "mfc=${strategy.minFieldCount};" +
                    "nam=${strategy.methodNameCandidates.joinToString(",")}"
            is ResolutionStrategy.RuntimeProbe ->
                "PROBE:${strategy.probeId}"
        }

        private fun canonicalValidator(validator: MemberValidator): String = when (validator) {
            is MemberValidator.ReturnTypeIs -> "RET:${validator.descriptor}"
            is MemberValidator.ReturnTypeSuffix -> "RETSUF:${validator.suffix}"
            is MemberValidator.ParamCount -> "PCNT:${validator.exact}:${validator.min}:${validator.max}"
            is MemberValidator.HasEnumConstant -> "ENUM:${validator.constantName}"
            is MemberValidator.DeclaringClassMinFields ->
                "FLDS:${validator.minFields}:${validator.requiredFieldTypes.sorted().joinToString(",")}"
            is MemberValidator.StaticModifier -> "STATIC:${validator.isStatic}"
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}
