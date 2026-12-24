package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationEvaluation
import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.platform.DeviceProfile
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Environment metadata attached to exported compatibility diagnostics (strictly non-PII). */
data class CompatDiagnosticEnv(
    val moduleVersionName: String,
    val moduleVersionCode: Int,
    val xposedApiVersion: Int,
    val androidSdkInt: Int,
    val deviceModel: String,
    val specRevision: String,
    val romProfile: DeviceProfile? = null,
)

/** Exported diagnostic bundle (both structured JSON and concise Markdown summary). */
data class CompatDiagnosticBundle(
    val fileName: String,
    val json: String,
    val markdownSummary: String,
)

/**
 * Pure-JVM builder for one-click compatibility diagnostic dumps.
 *
 * Explicitly excludes all user PII, Wi-Fi passwords/SSIDs, Bluetooth MACs/deviceIds, health
 * records, and account identifiers, while preserving everything needed to adapt new APK versions
 * (APK versions, split names, LSPosed scope status, failed/ambiguous signatures, candidate hints,
 * and sanitized runtime fault stack tops).
 */
object DiagnosticDumpBuilder {

    private const val MAX_STORED_FILES = 5
    private const val DIAGNOSTICS_SUBDIR = "diagnostics"

    private val FILE_TS_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC)

    // Defensive scrubber for MAC addresses, hex tokens, and password-like key/value pairs in messages.
    private val MAC_REGEX = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")
    private val SECRET_KV_REGEX = Regex(
        "(?i)(password|passwd|psk|preSharedKey|token|secret|access_token|refresh_token)\\s*[:=]\\s*[^,;\\s\\]}]+",
    )

    fun build(
        env: CompatDiagnosticEnv,
        state: HookCompatUiState,
        manifests: Map<String, PackageScanManifest>,
        filterPackageName: String? = null,
        generatedAtMs: Long = System.currentTimeMillis(),
        adaptationState: AppAdaptationUiState? = null,
    ): CompatDiagnosticBundle {
        val packagesToInclude = if (filterPackageName != null) {
            listOfNotNull(state.packages[filterPackageName])
        } else {
            state.packages.values.toList()
        }
        val adaptationsToInclude = if (adaptationState == null) {
            emptyList()
        } else if (filterPackageName != null) {
            adaptationState.evaluations.filter { it.spec.packageName == filterPackageName }
        } else {
            adaptationState.evaluations
        }

        val json = buildJson(env, packagesToInclude, manifests, adaptationState, adaptationsToInclude, generatedAtMs)
        val md = buildMarkdown(env, packagesToInclude, manifests, adaptationState, adaptationsToInclude, generatedAtMs)
        val ts = FILE_TS_FORMATTER.format(Instant.ofEpochMilli(generatedAtMs))
        val suffix = filterPackageName?.replace('.', '_')?.let { "_$it" }.orEmpty()
        val fileName = "wearbridge_compat_diag_${ts}${suffix}.json"
        return CompatDiagnosticBundle(
            fileName = fileName,
            json = json,
            markdownSummary = md,
        )
    }

    /**
     * Writes [bundle] into `<cacheDir>/diagnostics/<fileName>` (matching `res/xml/file_paths.xml`
     * `compat_diagnostics` `<cache-path>`) and keeps only the latest [MAX_STORED_FILES] dumps.
     */
    fun writeToCache(cacheDir: File, bundle: CompatDiagnosticBundle): File {
        val dir = File(cacheDir, DIAGNOSTICS_SUBDIR)
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, bundle.fileName)
        outFile.writeText(bundle.json, StandardCharsets.UTF_8)
        pruneOldFiles(dir)
        return outFile
    }

    internal fun scrubText(raw: String, maxLen: Int = 512): String {
        val noMac = MAC_REGEX.replace(raw, "[REDACTED_MAC]")
        val noSecrets = SECRET_KV_REGEX.replace(noMac) { m -> "${m.groupValues[1]}=[REDACTED]" }
        return if (noSecrets.length <= maxLen) noSecrets else noSecrets.take(maxLen) + "…"
    }

    private fun buildJson(
        env: CompatDiagnosticEnv,
        packages: List<PackageCompatUiSummary>,
        manifests: Map<String, PackageScanManifest>,
        adaptationState: AppAdaptationUiState?,
        adaptations: List<AppAdaptationEvaluation>,
        generatedAtMs: Long,
    ): String = buildString(4096) {
        val effectiveRom = env.romProfile ?: adaptationState?.romProfile
        append('{')
        PureJson.appendKey(this, "schemaVersion", first = true); append(CompatIndexKeys.SCHEMA_VERSION)
        PureJson.appendKey(this, "generatedAtMs"); append(generatedAtMs)
        if (adaptationState != null && adaptationState.catalogVersion.isNotBlank()) {
            PureJson.appendKey(this, "catalogVersion"); PureJson.appendString(this, adaptationState.catalogVersion)
        }
        PureJson.appendKey(this, "environment")
        append('{')
        PureJson.appendKey(this, "moduleVersionName", first = true); PureJson.appendString(this, env.moduleVersionName)
        PureJson.appendKey(this, "moduleVersionCode"); append(env.moduleVersionCode)
        PureJson.appendKey(this, "xposedApiVersion"); append(env.xposedApiVersion)
        PureJson.appendKey(this, "androidSdkInt"); append(env.androidSdkInt)
        PureJson.appendKey(this, "deviceModel"); PureJson.appendString(this, scrubText(env.deviceModel, 128))
        PureJson.appendKey(this, "specRevision"); PureJson.appendString(this, env.specRevision)
        effectiveRom?.let { rom ->
            PureJson.appendKey(this, "romFamily"); PureJson.appendString(this, rom.romFamily.name)
            PureJson.appendKey(this, "romProfile"); PureJson.appendString(this, scrubText(rom.displayLabel, 128))
        }
        append('}')

        PureJson.appendKey(this, "packages")
        append('[')
        packages.forEachIndexed { idx, pkg ->
            if (idx > 0) append(',')
            appendPackageJson(this, pkg, manifests[pkg.packageName])
        }
        append(']')

        if (adaptationState != null) {
            PureJson.appendKey(this, "adaptations")
            append('[')
            adaptations.forEachIndexed { idx, item ->
                if (idx > 0) append(',')
                appendAdaptationJson(this, item)
            }
            append(']')
        }
        append('}')
    }

    private fun appendAdaptationJson(sb: StringBuilder, item: AppAdaptationEvaluation) {
        sb.append('{')
        PureJson.appendKey(sb, "appId", first = true); PureJson.appendString(sb, item.appId)
        PureJson.appendKey(sb, "packageName"); PureJson.appendString(sb, item.spec.packageName)
        PureJson.appendKey(sb, "installed"); sb.append(item.installed)
        item.installedVersionName?.let { PureJson.appendKey(sb, "versionName"); PureJson.appendString(sb, it) }
        item.installedVersionCode?.let { PureJson.appendKey(sb, "longVersionCode"); sb.append(it) }
        item.detectedVariantId?.let { PureJson.appendKey(sb, "detectedVariant"); PureJson.appendString(sb, it) }
        PureJson.appendKey(sb, "versionMatchStatus"); PureJson.appendString(sb, item.versionMatchStatus.name)
        PureJson.appendKey(sb, "adaptationState"); PureJson.appendString(sb, item.state.name)
        PureJson.appendKey(sb, "hiddenOnCurrentDevice"); sb.append(item.hiddenOnCurrentDevice)
        item.reason?.let { PureJson.appendKey(sb, "reason"); PureJson.appendString(sb, scrubText(it, 256)) }
        sb.append('}')
    }

    private fun appendPackageJson(
        sb: StringBuilder,
        pkg: PackageCompatUiSummary,
        manifest: PackageScanManifest?,
    ) {
        sb.append('{')
        PureJson.appendKey(sb, "packageName", first = true); PureJson.appendString(sb, pkg.packageName)
        PureJson.appendKey(sb, "installed"); sb.append(pkg.installed)
        pkg.versionName?.let { PureJson.appendKey(sb, "versionName"); PureJson.appendString(sb, it) }
        pkg.longVersionCode?.let { PureJson.appendKey(sb, "longVersionCode"); sb.append(it) }
        pkg.inLspScope?.let { PureJson.appendKey(sb, "inLspScope"); sb.append(it) }
        PureJson.appendKey(sb, "overallState"); PureJson.appendString(sb, pkg.overallState.name)
        pkg.scanMode?.let { PureJson.appendKey(sb, "scanMode"); PureJson.appendString(sb, it.name) }
        pkg.scanFallbackReason?.let { PureJson.appendKey(sb, "scanFallbackReason"); PureJson.appendString(sb, it.name) }
        PureJson.appendKey(sb, "splitNames")
        sb.append('[')
        manifest?.fingerprint?.splitNames.orEmpty().forEachIndexed { i, s ->
            if (i > 0) sb.append(',')
            PureJson.appendString(sb, s)
        }
        sb.append(']')

        PureJson.appendKey(sb, "units")
        sb.append('[')
        pkg.units.forEachIndexed { uIdx, unit ->
            if (uIdx > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "unitId", first = true); PureJson.appendString(sb, unit.unitId)
            PureJson.appendKey(sb, "featureId"); PureJson.appendString(sb, unit.featureId)
            PureJson.appendKey(sb, "effectiveState"); PureJson.appendString(sb, unit.effectiveState.name)
            unit.staticStatus?.let { PureJson.appendKey(sb, "staticStatus"); PureJson.appendString(sb, it.name) }
            unit.summaryReason?.let { PureJson.appendKey(sb, "summaryReason"); PureJson.appendString(sb, scrubText(it, 256)) }
            unit.override?.let { PureJson.appendKey(sb, "override"); PureJson.appendString(sb, it.name) }
            PureJson.appendKey(sb, "resetGen"); sb.append(unit.resetGen)

            // Include failed/ambiguous/deferred points with full candidate hints.
            PureJson.appendKey(sb, "points")
            sb.append('[')
            var firstPt = true
            for ((pointId, rec) in unit.points) {
                if (rec.status == PointResolveStatus.RESOLVED && unit.effectiveState == HookAvailabilityState.AVAILABLE) {
                    continue
                }
                if (!firstPt) sb.append(',')
                firstPt = false
                sb.append('{')
                PureJson.appendKey(sb, "pointId", first = true); PureJson.appendString(sb, pointId)
                PureJson.appendKey(sb, "status"); PureJson.appendString(sb, rec.status.name)
                rec.strategyUsed?.let { PureJson.appendKey(sb, "strategyUsed"); PureJson.appendString(sb, it.name) }
                PureJson.appendKey(sb, "candidatesFound"); sb.append(rec.candidatesFound)
                rec.diagnosticHint?.let { PureJson.appendKey(sb, "diagnosticHint"); PureJson.appendString(sb, scrubText(it, 320)) }
                sb.append('}')
            }
            sb.append(']')
            sb.append('}')
        }
        sb.append(']')

        PureJson.appendKey(sb, "recentFaults")
        sb.append('[')
        pkg.recentFaults.take(10).forEachIndexed { fIdx, fault ->
            if (fIdx > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "unitId", first = true); PureJson.appendString(sb, fault.payload.unitId)
            fault.payload.pointId?.let { PureJson.appendKey(sb, "pointId"); PureJson.appendString(sb, it) }
            PureJson.appendKey(sb, "processName"); PureJson.appendString(sb, fault.processName)
            PureJson.appendKey(sb, "phase"); PureJson.appendString(sb, fault.payload.phase.name)
            PureJson.appendKey(sb, "tripped"); sb.append(fault.payload.tripped)
            PureJson.appendKey(sb, "errorClass"); PureJson.appendString(sb, fault.payload.errorClass)
            PureJson.appendKey(sb, "errorMessage"); PureJson.appendString(sb, scrubText(fault.payload.errorMessage, 256))
            PureJson.appendKey(sb, "stackTop"); PureJson.appendString(sb, scrubText(fault.payload.stackTop, 512))
            PureJson.appendKey(sb, "failureCount"); sb.append(fault.payload.failureCount)
            PureJson.appendKey(sb, "timestampMs"); sb.append(fault.timestampMs)
            sb.append('}')
        }
        sb.append(']')
        sb.append('}')
    }

    private fun buildMarkdown(
        env: CompatDiagnosticEnv,
        packages: List<PackageCompatUiSummary>,
        manifests: Map<String, PackageScanManifest>,
        adaptationState: AppAdaptationUiState?,
        adaptations: List<AppAdaptationEvaluation>,
        generatedAtMs: Long,
    ): String = buildString(1024) {
        val effectiveRom = env.romProfile ?: adaptationState?.romProfile
        appendLine("# WearBridge Compatibility Diagnostic Report")
        val catPart = adaptationState?.catalogVersion?.takeIf { it.isNotBlank() }?.let { " · catalog=$it" }.orEmpty()
        appendLine("- Module: ${env.moduleVersionName} (${env.moduleVersionCode}) · spec=${env.specRevision}$catPart")
        val romPart = effectiveRom?.let { " · ${scrubText(it.displayLabel, 96)}" }.orEmpty()
        appendLine("- Environment: Android SDK ${env.androidSdkInt} · libxposed API ${env.xposedApiVersion} · ${scrubText(env.deviceModel, 128)}$romPart")
        appendLine("- Generated: ${Instant.ofEpochMilli(generatedAtMs)}")
        appendLine()
        if (adaptations.isNotEmpty()) {
            appendLine("## Software Adaptation Summary")
            for (item in adaptations) {
                if (item.hiddenOnCurrentDevice) continue
                val ver = item.installedVersionName?.let { "v$it" } ?: "not_installed"
                val variant = item.detectedVariantId?.let { " [$it]" }.orEmpty()
                appendLine(
                    "- `${item.appId}` (${item.spec.packageName}): $ver$variant · " +
                        "${item.state.name} (${item.versionMatchStatus.name})",
                )
            }
            appendLine()
        }
        for (pkg in packages) {
            if (!pkg.installed && pkg.recentFaults.isEmpty()) continue
            val ver = if (pkg.installed) "${pkg.versionName ?: "?"} (${pkg.longVersionCode ?: -1L})" else "NOT_INSTALLED"
            val scopeStr = when (pkg.inLspScope) {
                true -> "scoped"
                false -> "NOT_SCOPED"
                null -> "scope_unknown"
            }
            val modeStr = listOfNotNull(pkg.scanMode?.name, pkg.scanFallbackReason?.name).joinToString("/")
            appendLine("## ${pkg.displayName} (`${pkg.packageName}`)")
            appendLine("- Version: $ver · LSPosed: $scopeStr · State: ${pkg.overallState.name}" +
                if (modeStr.isNotEmpty()) " · Scan: $modeStr" else "")
            val splits = manifests[pkg.packageName]?.fingerprint?.splitNames.orEmpty()
            if (splits.isNotEmpty()) {
                appendLine("- Splits (${splits.size}): ${splits.joinToString(", ")}")
            }
            val nonHealthy = pkg.units.filter { it.effectiveState != HookAvailabilityState.AVAILABLE }
            for (unit in nonHealthy) {
                appendLine("  - **${unit.unitId}**: `${unit.effectiveState.name}` (${scrubText(unit.summaryReason.orEmpty(), 160)})")
                for ((pid, rec) in unit.points) {
                    if (rec.status != PointResolveStatus.RESOLVED) {
                        appendLine("    - `$pid`: ${rec.status.name} (candidates=${rec.candidatesFound}) ${scrubText(rec.diagnosticHint.orEmpty(), 180)}")
                    }
                }
            }
            for (fault in pkg.recentFaults.take(5)) {
                appendLine(
                    "  - Fault `${fault.payload.unitId}` (${fault.payload.phase.name}, tripped=${fault.payload.tripped}): " +
                        "${fault.payload.errorClass}: ${scrubText(fault.payload.errorMessage, 160)}",
                )
            }
            appendLine()
        }
    }

    private fun pruneOldFiles(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("wearbridge_compat_diag_") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        for (stale in files.drop(MAX_STORED_FILES)) {
            stale.delete()
        }
    }
}
