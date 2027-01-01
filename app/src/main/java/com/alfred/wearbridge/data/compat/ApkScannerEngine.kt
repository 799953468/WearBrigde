package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.ApkFileStat
import com.alfred.wearbridge.core.compat.adaptation.VariantProbeRule
import com.alfred.wearbridge.core.compat.ApkFingerprint
import com.alfred.wearbridge.core.compat.ApkFingerprintCalculator
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.HookAvailabilityPolicy
import com.alfred.wearbridge.core.compat.HookPointSpec
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.HookUnitSpec
import com.alfred.wearbridge.core.compat.MatchCardinality
import com.alfred.wearbridge.core.compat.MemberKind
import com.alfred.wearbridge.core.compat.MemberValidator
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.PointImportance
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.PointRole
import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.ResolvedMemberDescriptor
import com.alfred.wearbridge.core.compat.ResolvedPointRecord
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.ScannedUnitResult
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.StrategyKind
import com.alfred.wearbridge.data.shell.ShellExecutor
import java.io.File

/** Installed target package metadata passed into [ApkScannerEngine]. */
data class InstalledPackageInput(
    val packageName: String,
    val longVersionCode: Long,
    val versionName: String,
    val lastUpdateTime: Long,
    val sourceDir: String,
    val splitSourceDirs: List<String> = emptyList(),
    val splitNames: List<String> = emptyList(),
) {
    val allApkPaths: List<String>
        get() = buildList(1 + splitSourceDirs.size) {
            add(sourceDir)
            addAll(splitSourceDirs)
        }
}

/** Prepared APK set ready for scanning plus canonical original-path stats for `fastKey`. */
sealed interface PreparedApkAccess {
    data class Ready(
        val scanApkPaths: List<String>,
        val originalStats: List<ApkFileStat>,
        val cleanup: () -> Unit = {},
    ) : PreparedApkAccess

    data class Unreadable(
        val originalStats: List<ApkFileStat>,
        val detail: String,
    ) : PreparedApkAccess
}

/**
 * Abstracts direct vs Root-staged APK file access so [ApkScannerEngine] can be unit-tested on
 * pure JVM with fake [ShellExecutor] and temp directories.
 */
interface ApkAccessProvider {
    /**
     * Collects canonical original-path stats (whole Unix seconds) without copying APK bytes.
     * Used for fast fingerprint checks (`computeCurrentFastKey`, cache-hit fast path).
     */
    fun statOriginalApks(input: InstalledPackageInput): List<ApkFileStat> =
        input.allApkPaths.map { ApkFileStat.fromPath(it) }

    fun prepare(input: InstalledPackageInput): PreparedApkAccess
}

/**
 * Default [ApkAccessProvider]:
 * - Uses direct read access when all APKs are readable (`File.canRead() == true`), which is the
 *   normal Android 14+ path for `<queries>`-visible packages.
 * - Falls back transparently to Root staging (`ShellExecutor`) when any APK is unreadable:
 *   collects `stat -c '%s %Y'` on the **original** APK paths (whole Unix seconds, matching
 *   `ApkFileStat.fromFile` in `onPackageReady`), copies APKs to `stagingRoot/<pkg>/` (`chown` +
 *   `chmod 600`), and deletes staged files in `cleanup()`.
 * - Returns [PreparedApkAccess.Unreadable] when non-Root cannot read the APKs.
 */
class DefaultApkAccessProvider(
    private val stagingRootDir: File,
    private val appUid: Int,
    private val shell: ShellExecutor?,
) : ApkAccessProvider {

    override fun statOriginalApks(input: InstalledPackageInput): List<ApkFileStat> {
        val paths = input.allApkPaths
        val directStats = paths.map { ApkFileStat.fromPath(it) }
        if (directStats.all { it.sizeBytes >= 0L && it.mtimeSec >= 0L }) {
            return directStats
        }
        if (shell == null) return directStats
        val commands = buildList(paths.size + 2) {
            add("echo '$STAT_START'")
            paths.forEach { add("stat -c '%s %Y' ${shellQuote(it)}") }
            add("echo '$STAT_END'")
        }
        val result = shell.exec(*commands.toTypedArray(), timeoutSec = 10L)
        if (!result.ok) return directStats
        val parsed = parseRootStatOutput(result.text, paths)
        return if (parsed.size == paths.size) parsed else directStats
    }

    override fun prepare(input: InstalledPackageInput): PreparedApkAccess {
        val paths = input.allApkPaths
        val allDirectlyReadable = paths.isNotEmpty() && paths.all { path ->
            val f = File(path)
            f.isFile && f.canRead()
        }
        if (allDirectlyReadable) {
            return PreparedApkAccess.Ready(
                scanApkPaths = paths,
                originalStats = paths.map { ApkFileStat.fromPath(it) },
            )
        }

        if (shell == null) {
            return PreparedApkAccess.Unreadable(
                originalStats = paths.map { ApkFileStat.fromPath(it) },
                detail = "Target APK unreadable and no Root shell available",
            )
        }

        val stageDir = File(stagingRootDir, input.packageName)
        try {
            if (stageDir.exists()) stageDir.deleteRecursively()
            stageDir.mkdirs()
        } catch (t: Throwable) {
            return PreparedApkAccess.Unreadable(
                originalStats = paths.map { ApkFileStat.fromPath(it) },
                detail = "Failed to create staging dir: ${t.message}",
            )
        }

        val commands = ArrayList<String>(paths.size * 4 + 2)
        val stagedPaths = ArrayList<String>(paths.size)
        commands.add("echo '$STAT_START'")
        paths.forEachIndexed { idx, origPath ->
            val escapedOrig = shellQuote(origPath)
            commands.add("stat -c '%s %Y' $escapedOrig")
        }
        commands.add("echo '$STAT_END'")
        paths.forEachIndexed { idx, origPath ->
            val stagedFile = File(stageDir, "apk_$idx.apk")
            stagedPaths.add(stagedFile.absolutePath)
            val escapedOrig = shellQuote(origPath)
            val escapedDst = shellQuote(stagedFile.absolutePath)
            commands.add("cp $escapedOrig $escapedDst")
            commands.add("chown $appUid:$appUid $escapedDst")
            commands.add("chmod 600 $escapedDst")
        }

        val result = shell.exec(*commands.toTypedArray(), timeoutSec = 30L)
        if (!result.ok) {
            stageDir.deleteRecursively()
            return PreparedApkAccess.Unreadable(
                originalStats = paths.map { ApkFileStat.fromPath(it) },
                detail = "Root APK staging failed (code=${result.code}): ${result.text.take(200)}",
            )
        }

        val parsedStats = parseRootStatOutput(result.text, paths)
        val allStagedReadable = stagedPaths.all { File(it).isFile && File(it).canRead() }
        if (!allStagedReadable || parsedStats.size != paths.size) {
            stageDir.deleteRecursively()
            return PreparedApkAccess.Unreadable(
                originalStats = paths.map { ApkFileStat.fromPath(it) },
                detail = "Root staged APK verification failed",
            )
        }

        return PreparedApkAccess.Ready(
            scanApkPaths = stagedPaths,
            originalStats = parsedStats,
            cleanup = { stageDir.deleteRecursively() },
        )
    }

    companion object {
        internal const val STAT_START = "__WB_COMPAT_STAT_START__"
        internal const val STAT_END = "__WB_COMPAT_STAT_END__"

        internal fun parseRootStatOutput(output: String, originalPaths: List<String>): List<ApkFileStat> {
            val lines = output.lines().map { it.trim() }
            val startIdx = lines.indexOf(STAT_START)
            val endIdx = lines.indexOf(STAT_END)
            if (startIdx < 0 || endIdx <= startIdx) return emptyList()
            val statLines = lines.subList(startIdx + 1, endIdx).filter { it.isNotEmpty() }
            if (statLines.size != originalPaths.size) return emptyList()
            val result = ArrayList<ApkFileStat>(originalPaths.size)
            for (i in originalPaths.indices) {
                val parts = statLines[i].split(Regex("\\s+"))
                val size = parts.getOrNull(0)?.toLongOrNull() ?: return emptyList()
                val mtimeSec = parts.getOrNull(1)?.toLongOrNull() ?: return emptyList()
                result.add(ApkFileStat(path = originalPaths[i], sizeBytes = size, mtimeSec = mtimeSec))
            }
            return result
        }

        private fun shellQuote(path: String): String = "'${path.replace("'", "'\\''")}'"
    }
}

/**
 * Pure-JVM static APK scanner executing the 4-tier resolution strategy chain defined in
 * [HookSpecRegistry] and producing an immutable [PackageScanManifest].
 */
class ApkScannerEngine(
    private val registry: HookSpecRegistry,
    private val dexQueryEngine: DexQueryEngine,
    private val apkAccessProvider: ApkAccessProvider,
    private val moduleVersionCode: Int,
    private val androidSdkInt: Int,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val variantProbesProvider: (packageName: String) -> List<VariantProbeRule> = { emptyList() },
) {

    fun scanPackage(input: InstalledPackageInput, generation: Long): PackageScanManifest {
        val startedAt = clockMs()
        val unitsForPackage = registry.unitsForPackage(input.packageName)

        val access = apkAccessProvider.prepare(input)
        return when (access) {
            is PreparedApkAccess.Unreadable -> {
                val fingerprint = buildFingerprint(input, access.originalStats)
                buildFallbackManifest(
                    fingerprint = fingerprint,
                    units = unitsForPackage,
                    generation = generation,
                    startedAt = startedAt,
                    reason = ScanFallbackReason.APK_UNREADABLE,
                    detail = access.detail,
                )
            }
            is PreparedApkAccess.Ready -> {
                try {
                    val fingerprint = buildFingerprint(input, access.originalStats)
                    if (unitsForPackage.isEmpty()) {
                        return PackageScanManifest(
                            schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
                            generation = generation,
                            scannedAtMs = clockMs(),
                            scanDurationMs = (clockMs() - startedAt).coerceAtLeast(0L),
                            scanMode = ScanMode.DEXKIT_STATIC,
                            scanFallbackReason = null,
                            fingerprint = fingerprint,
                            units = emptyMap(),
                        )
                    }

                    when (val opened = dexQueryEngine.open(access.scanApkPaths)) {
                        is DexSessionOpenResult.Fallback -> {
                            buildFallbackManifest(
                                fingerprint = fingerprint,
                                units = unitsForPackage,
                                generation = generation,
                                startedAt = startedAt,
                                reason = opened.reason,
                                detail = opened.detail,
                            )
                        }
                        is DexSessionOpenResult.Opened -> {
                            opened.session.use { session ->
                                val scannedUnits = evaluateAllUnits(
                                    units = unitsForPackage,
                                    packageName = input.packageName,
                                    longVersionCode = input.longVersionCode,
                                    versionName = input.versionName,
                                    session = session,
                                )
                                val (observedClasses, observedStrings) = evaluateDexVariantProbes(
                                    packageName = input.packageName,
                                    session = session,
                                )
                                PackageScanManifest(
                                    schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
                                    generation = generation,
                                    scannedAtMs = clockMs(),
                                    scanDurationMs = (clockMs() - startedAt).coerceAtLeast(0L),
                                    scanMode = ScanMode.DEXKIT_STATIC,
                                    scanFallbackReason = null,
                                    fingerprint = fingerprint,
                                    units = scannedUnits,
                                    dexObservedClasses = observedClasses,
                                    dexObservedStrings = observedStrings,
                                )
                            }
                        }
                    }
                } finally {
                    try {
                        access.cleanup()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun evaluateDexVariantProbes(
        packageName: String,
        session: DexQuerySession,
    ): Pair<Set<String>, Set<String>> {
        val probes = variantProbesProvider(packageName)
            .filterIsInstance<VariantProbeRule.DexClassOrStringExists>()
        if (probes.isEmpty()) return emptySet<String>() to emptySet()
        val observedClasses = LinkedHashSet<String>()
        val observedStrings = LinkedHashSet<String>()
        for (probe in probes) {
            val className = probe.className?.trim()?.takeIf { it.isNotEmpty() }
            if (className != null && session.findExactClass(className) != null) {
                observedClasses.add(className)
            }
            val stringLiteral = probe.stringLiteral?.trim()?.takeIf { it.isNotEmpty() }
            if (stringLiteral != null && session.hasStringLiteral(stringLiteral)) {
                observedStrings.add(stringLiteral)
            }
        }
        return observedClasses to observedStrings
    }

    private fun buildFingerprint(
        input: InstalledPackageInput,
        stats: List<ApkFileStat>,
    ): ApkFingerprint = ApkFingerprintCalculator.buildFingerprint(
        packageName = input.packageName,
        longVersionCode = input.longVersionCode,
        versionName = input.versionName,
        lastUpdateTime = input.lastUpdateTime,
        apkStats = stats,
        splitNames = input.splitNames,
        moduleVersionCode = moduleVersionCode,
        scanSchemaVersion = CompatIndexKeys.SCHEMA_VERSION,
        specRevision = registry.specRevision,
        androidSdkInt = androidSdkInt,
    )

    private fun buildFallbackManifest(
        fingerprint: ApkFingerprint,
        units: List<HookUnitSpec>,
        generation: Long,
        startedAt: Long,
        reason: ScanFallbackReason,
        detail: String,
    ): PackageScanManifest {
        val depStatuses = HashMap<String, StaticUnitStatus>(units.size)
        val scannedUnits = LinkedHashMap<String, ScannedUnitResult>(units.size)
        for (unit in units) {
            val pointResults = LinkedHashMap<String, ResolvedPointRecord>(unit.points.size)
            for (point in unit.points) {
                pointResults[point.pointId] = if (point.allowInProcessFallback || hasRuntimeProbe(point)) {
                    ResolvedPointRecord(
                        status = PointResolveStatus.RUNTIME_DEFERRED,
                        strategyUsed = StrategyKind.RUNTIME_PROBE,
                        candidatesFound = 0,
                        diagnosticHint = "${reason.name}: deferred to runtime ClassLoader ($detail)",
                        members = emptyList(),
                    )
                } else {
                    ResolvedPointRecord(
                        status = missingStatusFor(point.importance),
                        strategyUsed = null,
                        candidatesFound = 0,
                        diagnosticHint = "${reason.name}: static DEX unavailable ($detail)",
                        members = emptyList(),
                    )
                }
            }
            val evaluation = HookAvailabilityPolicy.evaluateStaticUnitStatus(
                spec = unit,
                pointResults = pointResults,
                androidSdkInt = androidSdkInt,
                dependencyStatuses = depStatuses,
            )
            depStatuses[unit.unitId] = evaluation.status
            scannedUnits[unit.unitId] = ScannedUnitResult(
                unitId = unit.unitId,
                featureId = unit.featureId,
                status = evaluation.status,
                summaryReason = evaluation.summaryReason,
                points = pointResults,
            )
        }
        return PackageScanManifest(
            schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            generation = generation,
            scannedAtMs = clockMs(),
            scanDurationMs = (clockMs() - startedAt).coerceAtLeast(0L),
            scanMode = ScanMode.REFLECT_ONLY_FALLBACK,
            scanFallbackReason = reason,
            fingerprint = fingerprint,
            units = scannedUnits,
        )
    }

    private fun evaluateAllUnits(
        units: List<HookUnitSpec>,
        packageName: String,
        longVersionCode: Long,
        versionName: String,
        session: DexQuerySession,
    ): Map<String, ScannedUnitResult> {
        val depStatuses = HashMap<String, StaticUnitStatus>(units.size)
        val results = LinkedHashMap<String, ScannedUnitResult>(units.size)

        for (unit in units) {
            if (androidSdkInt !in unit.minSdk..unit.maxSdk) {
                val eval = HookAvailabilityPolicy.evaluateStaticUnitStatus(
                    spec = unit,
                    pointResults = emptyMap(),
                    androidSdkInt = androidSdkInt,
                    dependencyStatuses = depStatuses,
                )
                depStatuses[unit.unitId] = eval.status
                results[unit.unitId] = ScannedUnitResult(
                    unitId = unit.unitId,
                    featureId = unit.featureId,
                    status = eval.status,
                    summaryReason = eval.summaryReason,
                    points = emptyMap(),
                )
                continue
            }

            val pointResults = LinkedHashMap<String, ResolvedPointRecord>(unit.points.size)
            for (point in unit.points) {
                pointResults[point.pointId] = resolvePoint(
                    point = point,
                    packageName = packageName,
                    longVersionCode = longVersionCode,
                    versionName = versionName,
                    resolvedSoFar = pointResults,
                    session = session,
                )
            }

            val evaluation = HookAvailabilityPolicy.evaluateStaticUnitStatus(
                spec = unit,
                pointResults = pointResults,
                androidSdkInt = androidSdkInt,
                dependencyStatuses = depStatuses,
            )
            depStatuses[unit.unitId] = evaluation.status
            results[unit.unitId] = ScannedUnitResult(
                unitId = unit.unitId,
                featureId = unit.featureId,
                status = evaluation.status,
                summaryReason = evaluation.summaryReason,
                points = pointResults,
            )
        }
        return results
    }

    private fun resolvePoint(
        point: HookPointSpec,
        packageName: String,
        longVersionCode: Long,
        versionName: String,
        resolvedSoFar: Map<String, ResolvedPointRecord>,
        session: DexQuerySession,
    ): ResolvedPointRecord {
        var lastAmbiguous: ResolvedPointRecord? = null
        val diagnostics = ArrayList<String>()

        for (strategy in point.strategies) {
            when (strategy) {
                is ResolutionStrategy.ExactSymbol -> {
                    val outcome = evaluateCandidates(
                        point = point,
                        strategyKind = StrategyKind.EXACT,
                        descriptors = queryExact(point, strategy.target, session),
                    )
                    when (outcome.status) {
                        PointResolveStatus.RESOLVED -> return outcome
                        PointResolveStatus.AMBIGUOUS -> lastAmbiguous = outcome
                        else -> diagnostics.add("EXACT(0)")
                    }
                }

                is ResolutionStrategy.VersionProfiledMap -> {
                    val matchingProfiles = strategy.profiles.filter { p ->
                        (p.packageName == null || p.packageName == packageName) &&
                            longVersionCode in p.minVersionCode..p.maxVersionCode &&
                            (p.versionNamePrefix == null || versionName.startsWith(p.versionNamePrefix))
                    }
                    if (matchingProfiles.isEmpty()) {
                        diagnostics.add("VERSION_PROFILE(out_of_range:$versionName/$longVersionCode)")
                        continue
                    }
                    val allDescriptors = LinkedHashSet<ResolvedMemberDescriptor>()
                    for (profile in matchingProfiles) {
                        allDescriptors.addAll(queryExact(point, profile.target, session))
                    }
                    val outcome = evaluateCandidates(
                        point = point,
                        strategyKind = StrategyKind.VERSION_PROFILE,
                        descriptors = allDescriptors.toList(),
                    )
                    when (outcome.status) {
                        PointResolveStatus.RESOLVED -> return outcome
                        PointResolveStatus.AMBIGUOUS -> lastAmbiguous = outcome
                        else -> diagnostics.add("VERSION_PROFILE(0)")
                    }
                }

                is ResolutionStrategy.DexStructuralSignature -> {
                    val anchorOwner = strategy.anchorRef?.let { ref ->
                        val anchorRecord = resolvedSoFar[ref]
                        if (anchorRecord == null ||
                            anchorRecord.status != PointResolveStatus.RESOLVED ||
                            anchorRecord.members.isEmpty()
                        ) {
                            diagnostics.add("DEX_SIGNATURE(missing_anchor:$ref)")
                            return@let MISSING_ANCHOR_SENTINEL
                        }
                        anchorRecord.members[0].owner
                    }
                    if (anchorOwner == MISSING_ANCHOR_SENTINEL) continue

                    val outcome = evaluateCandidates(
                        point = point,
                        strategyKind = StrategyKind.DEX_SIGNATURE,
                        descriptors = queryStructural(point, strategy, anchorOwner, session),
                    )
                    when (outcome.status) {
                        PointResolveStatus.RESOLVED -> return outcome
                        PointResolveStatus.AMBIGUOUS -> lastAmbiguous = outcome
                        else -> diagnostics.add("DEX_SIGNATURE(0)")
                    }
                }

                is ResolutionStrategy.RuntimeProbe -> {
                    return ResolvedPointRecord(
                        status = PointResolveStatus.RUNTIME_DEFERRED,
                        strategyUsed = StrategyKind.RUNTIME_PROBE,
                        candidatesFound = 0,
                        diagnosticHint = strategy.description.ifBlank { "Deferred to runtime probe: ${strategy.probeId}" },
                        members = emptyList(),
                    )
                }
            }
        }

        if (lastAmbiguous != null) return lastAmbiguous

        return ResolvedPointRecord(
            status = missingStatusFor(point.importance),
            strategyUsed = null,
            candidatesFound = 0,
            diagnosticHint = diagnostics.joinToString(" -> ").ifBlank { "No strategy matched" },
            members = emptyList(),
        )
    }

    private fun queryExact(
        point: HookPointSpec,
        target: com.alfred.wearbridge.core.compat.ExactSymbolTarget,
        session: DexQuerySession,
    ): List<ResolvedMemberDescriptor> = when (point.kind) {
        MemberKind.CLASS -> {
            val candidate = session.findExactClass(target.owner) ?: return emptyList()
            if (!validateClassCandidate(candidate, point.postValidators)) return emptyList()
            listOf(ResolvedMemberDescriptor(kind = MemberKind.CLASS, owner = candidate.owner))
        }
        MemberKind.METHOD, MemberKind.METHOD_GROUP -> {
            session.findExactMethods(
                owner = target.owner,
                name = target.name,
                descriptor = target.descriptor,
                isStatic = target.isStatic,
            ).filter { validateMethodCandidate(it, point.postValidators) }
                .map { toMethodDescriptor(it, point.role) }
                .distinct()
        }
        MemberKind.CONSTRUCTOR -> {
            session.findExactConstructors(
                owner = target.owner,
                descriptor = target.descriptor,
            ).filter { validateMethodCandidate(it, point.postValidators) }
                .map {
                    ResolvedMemberDescriptor(
                        kind = MemberKind.CONSTRUCTOR,
                        owner = it.owner,
                        name = "<init>",
                        descriptor = it.descriptor,
                        isStatic = false,
                    )
                }
        }
        MemberKind.FIELD -> {
            session.findExactFields(
                owner = target.owner,
                name = target.name,
                descriptor = target.descriptor,
                isStatic = target.isStatic,
            ).filter { validateFieldCandidate(it, point.postValidators) }
                .map {
                    ResolvedMemberDescriptor(
                        kind = MemberKind.FIELD,
                        owner = it.owner,
                        name = it.name,
                        descriptor = it.descriptor,
                        isStatic = it.isStatic,
                    )
                }
        }
    }

    private fun queryStructural(
        point: HookPointSpec,
        signature: ResolutionStrategy.DexStructuralSignature,
        anchorOwner: String?,
        session: DexQuerySession,
    ): List<ResolvedMemberDescriptor> = when (point.kind) {
        MemberKind.CLASS -> {
            if (point.role == PointRole.CALLER_ALLOWLIST && signature.invokedMethods.isNotEmpty()) {
                // Caller allowlists may be expressed via methods invoking a target symbol.
                session.findMethods(signature, anchorOwner, isConstructor = false)
                    .filter { validateMethodCandidate(it, point.postValidators) }
                    .map { ResolvedMemberDescriptor(kind = MemberKind.CLASS, owner = it.owner) }
                    .distinct()
            } else {
                session.findClasses(signature, anchorOwner)
                    .filter { validateClassCandidate(it, point.postValidators) }
                    .map { ResolvedMemberDescriptor(kind = MemberKind.CLASS, owner = it.owner) }
                    .distinct()
            }
        }
        MemberKind.METHOD, MemberKind.METHOD_GROUP -> {
            session.findMethods(signature, anchorOwner, isConstructor = false)
                .filter { validateMethodCandidate(it, point.postValidators) }
                .map { toMethodDescriptor(it, point.role) }
                .distinct()
        }
        MemberKind.CONSTRUCTOR -> {
            session.findMethods(signature, anchorOwner, isConstructor = true)
                .filter { validateMethodCandidate(it, point.postValidators) }
                .map {
                    ResolvedMemberDescriptor(
                        kind = MemberKind.CONSTRUCTOR,
                        owner = it.owner,
                        name = "<init>",
                        descriptor = it.descriptor,
                        isStatic = false,
                    )
                }
                .distinct()
        }
        MemberKind.FIELD -> {
            session.findFields(signature, anchorOwner)
                .filter { validateFieldCandidate(it, point.postValidators) }
                .map {
                    ResolvedMemberDescriptor(
                        kind = MemberKind.FIELD,
                        owner = it.owner,
                        name = it.name,
                        descriptor = it.descriptor,
                        isStatic = it.isStatic,
                    )
                }
                .distinct()
        }
    }

    private fun toMethodDescriptor(
        candidate: DexMethodCandidate,
        role: PointRole,
    ): ResolvedMemberDescriptor = if (role == PointRole.CALLER_ALLOWLIST) {
        ResolvedMemberDescriptor(kind = MemberKind.CLASS, owner = candidate.owner)
    } else {
        ResolvedMemberDescriptor(
            kind = MemberKind.METHOD,
            owner = candidate.owner,
            name = candidate.name,
            descriptor = candidate.descriptor,
            isStatic = candidate.isStatic,
        )
    }

    private fun evaluateCandidates(
        point: HookPointSpec,
        strategyKind: StrategyKind,
        descriptors: List<ResolvedMemberDescriptor>,
    ): ResolvedPointRecord {
        val count = descriptors.size
        return when (point.cardinality) {
            MatchCardinality.EXACT_ONE -> when {
                count == 1 -> ResolvedPointRecord(
                    status = PointResolveStatus.RESOLVED,
                    strategyUsed = strategyKind,
                    candidatesFound = 1,
                    members = descriptors,
                )
                count > 1 -> ResolvedPointRecord(
                    status = PointResolveStatus.AMBIGUOUS,
                    strategyUsed = strategyKind,
                    candidatesFound = count,
                    diagnosticHint = "Expected 1 match via ${strategyKind.name}, found $count: ${formatSample(descriptors)}",
                    members = emptyList(),
                )
                else -> ResolvedPointRecord(
                    status = missingStatusFor(point.importance),
                    strategyUsed = null,
                    candidatesFound = 0,
                    members = emptyList(),
                )
            }

            MatchCardinality.ALL_MATCHING -> when {
                count in point.minMatches..point.maxMatches -> ResolvedPointRecord(
                    status = PointResolveStatus.RESOLVED,
                    strategyUsed = strategyKind,
                    candidatesFound = count,
                    members = descriptors,
                )
                count > point.maxMatches -> ResolvedPointRecord(
                    status = PointResolveStatus.AMBIGUOUS,
                    strategyUsed = strategyKind,
                    candidatesFound = count,
                    diagnosticHint = "Matched $count candidates (> maxMatches=${point.maxMatches}): ${formatSample(descriptors)}",
                    members = emptyList(),
                )
                else -> ResolvedPointRecord(
                    status = missingStatusFor(point.importance),
                    strategyUsed = null,
                    candidatesFound = count,
                    members = emptyList(),
                )
            }
        }
    }

    private fun validateClassCandidate(
        candidate: DexClassCandidate,
        validators: List<MemberValidator>,
    ): Boolean = validators.all { v ->
        when (v) {
            is MemberValidator.HasEnumConstant -> v.constantName in candidate.enumConstants
            is MemberValidator.DeclaringClassMinFields ->
                candidate.fieldCount >= v.minFields &&
                    v.requiredFieldTypes.all { req -> matchesFieldType(candidate.fieldTypeDescriptors, req) }
            else -> true
        }
    }

    private fun validateMethodCandidate(
        candidate: DexMethodCandidate,
        validators: List<MemberValidator>,
    ): Boolean = validators.all { v ->
        when (v) {
            is MemberValidator.ReturnTypeIs ->
                candidate.returnTypeDescriptor == v.descriptor ||
                    matchesBinaryToDescriptor(v.descriptor, candidate.returnTypeDescriptor)
            is MemberValidator.ReturnTypeSuffix ->
                descriptorEndsWith(candidate.returnTypeDescriptor, v.suffix)
            is MemberValidator.ParamCount -> {
                (v.exact == null || candidate.paramCount == v.exact) &&
                    (v.min == null || candidate.paramCount >= v.min) &&
                    (v.max == null || candidate.paramCount <= v.max)
            }
            is MemberValidator.HasEnumConstant -> v.constantName in candidate.returnTypeEnumConstants
            is MemberValidator.DeclaringClassMinFields ->
                candidate.declaringClassFieldCount >= v.minFields &&
                    v.requiredFieldTypes.all { req -> matchesFieldType(candidate.declaringClassFieldTypes, req) }
            is MemberValidator.StaticModifier -> candidate.isStatic == v.isStatic
        }
    }

    private fun validateFieldCandidate(
        candidate: DexFieldCandidate,
        validators: List<MemberValidator>,
    ): Boolean = validators.all { v ->
        when (v) {
            is MemberValidator.ReturnTypeIs ->
                candidate.descriptor == v.descriptor ||
                    matchesBinaryToDescriptor(v.descriptor, candidate.descriptor)
            is MemberValidator.ReturnTypeSuffix ->
                descriptorEndsWith(candidate.descriptor, v.suffix)
            is MemberValidator.DeclaringClassMinFields ->
                candidate.declaringClassFieldCount >= v.minFields &&
                    v.requiredFieldTypes.all { req -> matchesFieldType(candidate.declaringClassFieldTypes, req) }
            is MemberValidator.StaticModifier -> candidate.isStatic == v.isStatic
            else -> true
        }
    }

    private fun matchesFieldType(actualDescriptors: Set<String>, expected: String): Boolean {
        if (expected in actualDescriptors) return true
        val normalized = toJvmObjectDescriptorIfBinary(expected)
        return normalized != null && normalized in actualDescriptors
    }

    private fun matchesBinaryToDescriptor(expected: String, actualDescriptor: String): Boolean {
        val asDesc = toJvmObjectDescriptorIfBinary(expected) ?: return false
        return actualDescriptor == asDesc
    }

    private fun toJvmObjectDescriptorIfBinary(name: String): String? {
        if (name.isBlank() || name.startsWith("L") || name.startsWith("[")) return null
        return "L${name.replace('.', '/')};"
    }

    private fun descriptorEndsWith(descriptor: String, suffix: String): Boolean {
        if (descriptor.endsWith(suffix)) return true
        if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
            val binary = descriptor.substring(1, descriptor.length - 1).replace('/', '.')
            return binary.endsWith(suffix)
        }
        return false
    }

    private fun hasRuntimeProbe(point: HookPointSpec): Boolean =
        point.strategies.any { it is ResolutionStrategy.RuntimeProbe }

    private fun missingStatusFor(importance: PointImportance): PointResolveStatus = when (importance) {
        PointImportance.REQUIRED -> PointResolveStatus.MISSING_REQUIRED
        PointImportance.SAFETY_GUARD -> PointResolveStatus.MISSING_GUARD
        PointImportance.OPTIONAL_CAPABILITY, PointImportance.OPTIONAL_LEGACY -> PointResolveStatus.MISSING_OPTIONAL
    }

    private fun formatSample(descriptors: List<ResolvedMemberDescriptor>): String =
        descriptors.take(5).joinToString(", ") { d ->
            when (d.kind) {
                MemberKind.CLASS -> d.owner
                else -> "${d.owner}#${d.name}${d.descriptor}"
            }
        }

    companion object {
        private const val MISSING_ANCHOR_SENTINEL = "__WB_MISSING_ANCHOR__"
    }
}
