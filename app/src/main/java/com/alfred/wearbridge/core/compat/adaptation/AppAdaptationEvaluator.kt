package com.alfred.wearbridge.core.compat.adaptation

import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.version.FlexibleVersionComparator

/** Layer-1 installed Android package metadata gathered from `PackageManager` or test fakes. */
data class InstalledAppFact(
    val installed: Boolean,
    val versionName: String? = null,
    val longVersionCode: Long? = null,
    val providerClasses: Set<String> = emptySet(),
    val providerAuthorities: Set<String> = emptySet(),
    val metaData: Map<String, String> = emptyMap(),
    val signingCertSha256s: Set<String> = emptySet(),
    val dexObservedClasses: Set<String> = emptySet(),
    val dexObservedStrings: Set<String> = emptySet(),
)

/** Layer-1/3 telemetry snapshot for a Wear OS companion app (e.g. WatchLink / WearDirtyFrag). */
data class WatchCompanionFact(
    val connected: Boolean = false,
    val appVersion: String? = null,
    val appVersionCode: Long? = null,
    val protocolVersion: Int = 0,
    val certVerified: Boolean = true,
    val securityError: String? = null,
    val lastKnownVersion: String? = null,
    val watchSdk: Int = 0,
)

/** Layer-2 DexKit static bytecode scan summary for one target package. */
data class StaticScanFact(
    val scanned: Boolean = false,
    val isScanning: Boolean = false,
    val scanMode: ScanMode? = null,
    val scanFallbackReason: ScanFallbackReason? = null,
    val unitStatuses: Map<String, StaticUnitStatus> = emptyMap(),
    val summaryReason: String? = null,
)

/** Layer-3 LSPosed scope & live runtime telemetry snapshot for one target package. */
data class RuntimeTelemetryFact(
    val moduleActive: Boolean = false,
    val inLspScope: Boolean? = null,
    val trippedUnitIds: Set<String> = emptySet(),
    val runtimeObservedUnits: Int = 0,
    val runtimeInstalledHooks: Int = 0,
    val runtimeDegraded: Boolean = false,
    val trippedReason: String? = null,
)

/** Complete evaluation input for a single [SupportedAppSpec]. */
data class AppAdaptationInput(
    val deviceProfile: DeviceProfile,
    val gmsAvailable: Boolean = true,
    val installedFact: InstalledAppFact? = null,
    val watchCompanionFact: WatchCompanionFact? = null,
    val staticScanFact: StaticScanFact = StaticScanFact(),
    val runtimeFact: RuntimeTelemetryFact = RuntimeTelemetryFact(),
    val hasInstalledSiblingInFamily: Boolean = false,
)

/**
 * Pure-JVM 3-layer fusion evaluator producing deterministic [AppAdaptationEvaluation] snapshots:
 * - Layer 1: ROM applicability, install & sibling-family status, vendor/channel variant probes,
 *   Android SDK floor, and [VersionRangeSpec] matching.
 * - Layer 2: Companion DexKit static bytecode scan ([StaticScanFact]).
 * - Layer 3: LSPosed scope membership, active module check, runtime install observations, and
 *   [CircuitBreakerEngine] trip state ([RuntimeTelemetryFact]).
 */
object AppAdaptationEvaluator {

    private const val MI_HEALTH_PACKAGE = "com.mi.health"
    private const val WATCHLINK_EXPECTED_PROTOCOL_VERSION = 2

    /** Evaluates an entire [AdaptationCatalog] and resolves cross-family sibling presence automatically. */
    fun evaluateCatalog(
        catalog: AdaptationCatalog,
        deviceProfile: DeviceProfile,
        gmsAvailable: Boolean = true,
        installedByPackage: Map<String, InstalledAppFact> = emptyMap(),
        watchCompanionByAppId: Map<String, WatchCompanionFact> = emptyMap(),
        staticScanByPackage: Map<String, StaticScanFact> = emptyMap(),
        runtimeByPackage: Map<String, RuntimeTelemetryFact> = emptyMap(),
    ): List<AppAdaptationEvaluation> {
        val installedFamilyMembers = HashMap<String, MutableSet<String>>()
        for (spec in catalog.apps) {
            val fam = spec.familyId ?: continue
            if (spec.platform != HostPlatform.PHONE_ANDROID) continue
            val fact = installedByPackage[spec.packageName]
            if (fact?.installed == true) {
                val variant = detectVariant(spec, fact)
                if (variant == null || variant.supported) {
                    installedFamilyMembers.getOrPut(fam) { HashSet() }.add(spec.appId)
                }
            }
        }

        return catalog.apps.map { spec ->
            val familyInstalled = spec.familyId?.let { installedFamilyMembers[it] }.orEmpty()
            val hasSibling = familyInstalled.any { it != spec.appId }
            evaluate(
                spec = spec,
                input = AppAdaptationInput(
                    deviceProfile = deviceProfile,
                    gmsAvailable = gmsAvailable,
                    installedFact = if (spec.platform == HostPlatform.PHONE_ANDROID) {
                        installedByPackage[spec.packageName]
                    } else {
                        null
                    },
                    watchCompanionFact = if (spec.platform == HostPlatform.WEAR_OS) {
                        watchCompanionByAppId[spec.appId]
                    } else {
                        null
                    },
                    staticScanFact = staticScanByPackage[spec.packageName] ?: StaticScanFact(),
                    runtimeFact = runtimeByPackage[spec.packageName] ?: RuntimeTelemetryFact(),
                    hasInstalledSiblingInFamily = hasSibling,
                ),
            )
        }
    }

    /** Evaluates a single [SupportedAppSpec] against its 3-layer [input]. */
    fun evaluate(
        spec: SupportedAppSpec,
        input: AppAdaptationInput,
    ): AppAdaptationEvaluation {
        if (spec.platform == HostPlatform.WEAR_OS) {
            return evaluateWearCompanion(spec, input)
        }

        val fact = input.installedFact
        val isXiaomiRom = input.deviceProfile.isXiaomiRom

        // 1. ROM applicability gate: hide Xiaomi-exclusive items completely on non-Xiaomi ROMs,
        // except when an unsupported same-package variant (e.g. AOSP DeskClock) was mistakenly
        // ticked in LSPosed scope — surface REMOVE_LSP_SCOPE so the user can cleanly untick it.
        if (spec.romApplicability == RomApplicability.XIAOMI_HYPEROS_MIUI && !isXiaomiRom) {
            if (fact != null && fact.installed && spec.requiresLsposedScope && input.runtimeFact.inLspScope == true) {
                val matchedVariant = detectVariant(spec, fact)
                if (matchedVariant != null && !matchedVariant.supported) {
                    return AppAdaptationEvaluation(
                        appId = spec.appId,
                        spec = spec,
                        installed = true,
                        installedVersionName = fact.versionName,
                        installedVersionCode = fact.longVersionCode,
                        detectedVariantId = matchedVariant.variantId,
                        detectedVariantLabel = matchedVariant.displayLabel,
                        versionMatchStatus = VersionRangeMatchStatus.UNSPECIFIED,
                        state = AppAdaptationState.UNSUPPORTED_VARIANT,
                        layer1Summary = "检测到 ${matchedVariant.displayLabel}（非适配发行版）",
                        layer2Summary = "已跳过 DexKit 扫描",
                        layer3Summary = "当前已勾选 LSPosed 作用域，建议取消勾选",
                        reason = matchedVariant.variantHint ?: "检测到非适配发行版，已自动跳过，建议在 LSPosed 取消勾选",
                        remediationActions = listOf(RemediationAction.REMOVE_LSP_SCOPE),
                        hiddenOnCurrentDevice = false,
                    )
                }
            }
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = false,
                state = AppAdaptationState.NOT_APPLICABLE_ROM,
                layer1Summary = "仅小米 MIUI / HyperOS 系统适用",
                layer2Summary = "不适用",
                layer3Summary = "无需配置",
                reason = "当前系统（${input.deviceProfile.displayLabel}）不适用此小米专属项",
                hiddenOnCurrentDevice = true,
            )
        }

        // 2. Uninstalled phone app branches (never promoted to NOT_INSTALLED_REQUIRED by legacy switches).
        if (fact == null || !fact.installed) {
            val hideMiHealthOnNonXiaomi = !isXiaomiRom && spec.packageName == MI_HEALTH_PACKAGE
            if (spec.familyId != null && input.hasInstalledSiblingInFamily) {
                return AppAdaptationEvaluation(
                    appId = spec.appId,
                    spec = spec,
                    installed = false,
                    state = AppAdaptationState.NOT_INSTALLED_SIBLING,
                    layer1Summary = "同系列已有其他已安装软件满足需求",
                    layer2Summary = "无需扫描",
                    layer3Summary = "无需配置",
                    hiddenOnCurrentDevice = false,
                )
            }
            val isRequired = spec.tier == RequirementTier.REQUIRED ||
                spec.tier == RequirementTier.REQUIRED_FAMILY_ANY
            return if (isRequired) {
                AppAdaptationEvaluation(
                    appId = spec.appId,
                    spec = spec,
                    installed = false,
                    state = AppAdaptationState.NOT_INSTALLED_REQUIRED,
                    layer1Summary = "未安装（必需软件）",
                    layer2Summary = if (spec.requiresLsposedScope) "安装后自动扫描" else "无需字节码扫描",
                    layer3Summary = if (spec.requiresLsposedScope) "安装后需勾选 LSPosed 作用域" else "无需作用域",
                    reason = "缺少必需软件：${spec.displayName}",
                    remediationActions = listOf(RemediationAction.INSTALL_APP, RemediationAction.OPEN_STORE),
                    hiddenOnCurrentDevice = false,
                )
            } else {
                AppAdaptationEvaluation(
                    appId = spec.appId,
                    spec = spec,
                    installed = false,
                    state = AppAdaptationState.NOT_INSTALLED_OPTIONAL,
                    layer1Summary = "未安装（按需可选）",
                    layer2Summary = "未安装",
                    layer3Summary = "未安装",
                    remediationActions = listOf(RemediationAction.OPEN_STORE),
                    hiddenOnCurrentDevice = hideMiHealthOnNonXiaomi,
                )
            }
        }

        // 3. Variant / channel detection for installed phone app.
        val variant = detectVariant(spec, fact)
        if (variant != null && !variant.supported) {
            val actions = if (spec.requiresLsposedScope && input.runtimeFact.inLspScope == true) {
                listOf(RemediationAction.REMOVE_LSP_SCOPE)
            } else {
                emptyList()
            }
            val l3 = if (spec.requiresLsposedScope && input.runtimeFact.inLspScope == true) {
                "已在 LSPosed 勾选，建议取消勾选"
            } else {
                "已自动跳过 Hook"
            }
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant.variantId,
                detectedVariantLabel = variant.displayLabel,
                versionMatchStatus = VersionRangeMatchStatus.UNSPECIFIED,
                state = AppAdaptationState.UNSUPPORTED_VARIANT,
                layer1Summary = "版本 ${formatVersion(fact)} · ${variant.displayLabel}（不适配）",
                layer2Summary = "已跳过静态扫描",
                layer3Summary = l3,
                reason = variant.variantHint ?: "${variant.displayLabel} 不受支持，已自动跳过",
                remediationActions = actions,
                hiddenOnCurrentDevice = false,
            )
        }

        val activeRange = variant?.versionRangeOverride ?: spec.versionRange
        val versionEval = evaluateVersionRange(
            range = activeRange,
            versionName = fact.versionName,
            versionCode = fact.longVersionCode,
            variantId = variant?.variantId,
        )
        val activeNotes = buildList {
            variant?.variantHint?.let { add(it) }
            addAll(collectActiveBehaviorNotes(activeRange, fact.versionName, fact.longVersionCode, variant?.variantId))
            versionEval.matchedRule?.let { rule ->
                if (rule.severity == RuleSeverity.DEGRADED_WARNING) add(rule.reason)
            }
        }

        val layer1Text = buildLayer1Summary(fact, variant, versionEval, input.deviceProfile.sdkInt, spec.minAndroidSdk)
        val layer2Text = buildLayer2Summary(spec, input.staticScanFact)
        val layer3Text = buildLayer3Summary(spec, input.runtimeFact)

        // 4. Highest-priority runtime safety gate: active CircuitBreaker trip.
        val relevantTrips = if (spec.linkedHookUnitIds.isNotEmpty()) {
            input.runtimeFact.trippedUnitIds.filter { it in spec.linkedHookUnitIds }
        } else {
            input.runtimeFact.trippedUnitIds.toList()
        }
        if (spec.requiresLsposedScope && relevantTrips.isNotEmpty()) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.RUNTIME_CIRCUIT_OPEN,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = input.runtimeFact.trippedReason
                    ?: "运行期触发安全熔断：${relevantTrips.joinToString(", ")}",
                activeNotes = activeNotes,
                remediationActions = listOf(RemediationAction.RESET_CIRCUIT_BREAKER, RemediationAction.RESCAN_APK),
                hiddenOnCurrentDevice = false,
            )
        }

        // 5. Layer-1 blocking checks: Android SDK floor, minSupported, or BLOCKING denylist.
        if (input.deviceProfile.sdkInt < spec.minAndroidSdk) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.INCOMPATIBLE_VERSION,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = "当前 Android SDK ${input.deviceProfile.sdkInt} 低于最低要求 ${spec.minAndroidSdk}",
                activeNotes = activeNotes,
                hiddenOnCurrentDevice = false,
            )
        }
        if (versionEval.status == VersionRangeMatchStatus.BELOW_MIN ||
            versionEval.status == VersionRangeMatchStatus.DENYLIST_BLOCKING
        ) {
            val actions = buildList {
                versionEval.matchedRule?.remediationAction?.let(::add)
                add(RemediationAction.OPEN_STORE)
            }.distinct()
            val reason = versionEval.matchedRule?.reason
                ?: "当前版本（${formatVersion(fact)}）低于最低适配版本 ${activeRange.minSupported?.versionName.orEmpty()}"
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.INCOMPATIBLE_VERSION,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = reason,
                activeNotes = activeNotes,
                remediationActions = actions,
                hiddenOnCurrentDevice = false,
            )
        }

        // 6. Non-Hook apps conclude cleanly from Layer 1.
        if (!spec.requiresLsposedScope) {
            val nonHookState = when (versionEval.status) {
                VersionRangeMatchStatus.DENYLIST_WARNING -> AppAdaptationState.COMPATIBLE_DEGRADED
                VersionRangeMatchStatus.ABOVE_TESTED_MAX -> AppAdaptationState.COMPATIBLE_BEYOND_TESTED
                else -> AppAdaptationState.COMPATIBLE_VERIFIED
            }
            val actions = listOfNotNull(versionEval.matchedRule?.remediationAction)
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = nonHookState,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = versionEval.matchedRule?.reason,
                activeNotes = activeNotes,
                remediationActions = actions,
                hiddenOnCurrentDevice = false,
            )
        }

        // 7. Layer-2 bytecode truth takes precedence over static version range.
        val relevantUnitStatuses = filterUnitStatuses(spec, input.staticScanFact.unitStatuses)
        val hasStaticIncompatible = input.staticScanFact.scanned && relevantUnitStatuses.values.any {
            it == StaticUnitStatus.INCOMPATIBLE_STATIC || it == StaticUnitStatus.SDK_UNSUPPORTED
        }
        if (hasStaticIncompatible) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.INCOMPATIBLE_BYTECODE,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = input.staticScanFact.summaryReason ?: "DexKit 静态扫描关键 Hook 符号缺失，已自动禁用",
                activeNotes = activeNotes,
                remediationActions = listOf(RemediationAction.RESCAN_APK, RemediationAction.OPEN_APP_INFO),
                hiddenOnCurrentDevice = false,
            )
        }

        // 8. Layer-3 LSPosed scope gate (before pending scan so missing scope is immediately actionable).
        if (input.runtimeFact.inLspScope == false) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.MISSING_LSPOSED_SCOPE,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = "未勾选 LSPosed 作用域",
                activeNotes = activeNotes,
                remediationActions = listOf(RemediationAction.REQUEST_LSP_SCOPE),
                hiddenOnCurrentDevice = false,
            )
        }
        if (!input.runtimeFact.moduleActive && input.runtimeFact.inLspScope == null) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.MISSING_LSPOSED_SCOPE,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = "LSPosed 模块尚未激活",
                activeNotes = activeNotes,
                remediationActions = listOf(RemediationAction.REQUEST_LSP_SCOPE),
                hiddenOnCurrentDevice = false,
            )
        }

        // 9. Pending DexKit scan.
        val expectsStaticScan = spec.verificationDepth != VerificationDepth.RUNTIME_OR_VERSION_ONLY &&
            spec.linkedHookUnitIds.isNotEmpty()
        if (input.staticScanFact.isScanning || (expectsStaticScan && !input.staticScanFact.scanned)) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.PENDING_VERIFICATION,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = if (input.staticScanFact.isScanning) "正在扫描 APK 字节码…" else "等待 DexKit 静态扫描",
                activeNotes = activeNotes,
                remediationActions = listOf(RemediationAction.RESCAN_APK),
                hiddenOnCurrentDevice = false,
            )
        }

        // 10. Available family resolution: DEGRADED vs BEYOND_TESTED vs VERIFIED.
        val hasStaticDegraded = relevantUnitStatuses.values.any { it == StaticUnitStatus.DEGRADED }
        val hasWarningRule = versionEval.status == VersionRangeMatchStatus.DENYLIST_WARNING
        val hasRuntimeDegraded = input.runtimeFact.runtimeDegraded
        val hasStaticEvidence = input.staticScanFact.scanned &&
            (relevantUnitStatuses.isNotEmpty() || input.staticScanFact.scanMode == ScanMode.REFLECT_ONLY_FALLBACK)
        val hasRuntimeEvidence = input.runtimeFact.runtimeObservedUnits > 0

        val warningActions = listOfNotNull(versionEval.matchedRule?.remediationAction)

        if (hasStaticDegraded || hasWarningRule || hasRuntimeDegraded) {
            val degradeReason = versionEval.matchedRule?.reason
                ?: input.staticScanFact.summaryReason
                ?: "部分可选 Hook 功能降级"
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = AppAdaptationState.COMPATIBLE_DEGRADED,
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = degradeReason,
                activeNotes = activeNotes,
                remediationActions = warningActions,
                hiddenOnCurrentDevice = false,
            )
        }

        if (versionEval.status == VersionRangeMatchStatus.ABOVE_TESTED_MAX) {
            val verifiedBeyond = when (spec.verificationDepth) {
                VerificationDepth.FULL_DEXKIT,
                VerificationDepth.HYBRID_WITH_PROBES,
                -> hasStaticEvidence
                VerificationDepth.RUNTIME_OR_VERSION_ONLY -> hasRuntimeEvidence
            }
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = fact.versionName,
                installedVersionCode = fact.longVersionCode,
                detectedVariantId = variant?.variantId,
                detectedVariantLabel = variant?.displayLabel,
                versionMatchStatus = versionEval.status,
                state = if (verifiedBeyond) {
                    AppAdaptationState.COMPATIBLE_BEYOND_TESTED
                } else {
                    AppAdaptationState.COMPATIBLE_DEGRADED
                },
                layer1Summary = layer1Text,
                layer2Summary = layer2Text,
                layer3Summary = layer3Text,
                reason = if (verifiedBeyond) {
                    "高于已验证版本上限，但字节码/运行态校验已通过"
                } else {
                    "高于已验证版本上限，尚无完整字节码探针覆盖"
                },
                activeNotes = activeNotes,
                hiddenOnCurrentDevice = false,
            )
        }

        // Guard against false-positive COMPATIBLE_VERIFIED for legacy hooks with zero probes and zero runtime observations.
        val unverifiedLegacyOnly = spec.linkedHookUnitIds.isEmpty() &&
            spec.legacyHookNames.isNotEmpty() &&
            !hasRuntimeEvidence &&
            versionEval.status == VersionRangeMatchStatus.UNSPECIFIED
        val finalState = if (unverifiedLegacyOnly) {
            AppAdaptationState.COMPATIBLE_DEGRADED
        } else {
            AppAdaptationState.COMPATIBLE_VERIFIED
        }

        return AppAdaptationEvaluation(
            appId = spec.appId,
            spec = spec,
            installed = true,
            installedVersionName = fact.versionName,
            installedVersionCode = fact.longVersionCode,
            detectedVariantId = variant?.variantId,
            detectedVariantLabel = variant?.displayLabel,
            versionMatchStatus = versionEval.status,
            state = finalState,
            layer1Summary = layer1Text,
            layer2Summary = layer2Text,
            layer3Summary = layer3Text,
            reason = if (unverifiedLegacyOnly) "尚未接入声明式探针且未收到运行态上报" else null,
            activeNotes = activeNotes,
            hiddenOnCurrentDevice = false,
        )
    }

    private fun evaluateWearCompanion(
        spec: SupportedAppSpec,
        input: AppAdaptationInput,
    ): AppAdaptationEvaluation {
        val watch = input.watchCompanionFact
        if (watch == null || !watch.connected) {
            val lastVer = watch?.lastKnownVersion?.takeIf { it.isNotBlank() }
            val gmsHint = if (spec.romApplicability == RomApplicability.REQUIRES_GMS && !input.gmsAvailable) {
                "未检测到可用 Google Play 服务（Data Layer 必需）"
            } else {
                null
            }
            val l1 = if (lastVer != null) "上次已知版本 v$lastVer（当前未连表）" else "手表端插件未连接"
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = lastVer != null,
                installedVersionName = lastVer,
                versionMatchStatus = VersionRangeMatchStatus.UNSPECIFIED,
                state = AppAdaptationState.WATCH_NOT_CONNECTED,
                layer1Summary = l1,
                layer2Summary = "手表端应用，无需手机端 DexKit 扫描",
                layer3Summary = gmsHint ?: "打开手表端插件后自动握手验证",
                reason = gmsHint ?: "未连接到手表伴侣插件，请在手表端打开插件",
                remediationActions = listOf(RemediationAction.OPEN_WATCH_PLUGIN),
                hiddenOnCurrentDevice = false,
            )
        }

        if (!watch.certVerified || !watch.securityError.isNullOrBlank()) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = watch.appVersion,
                installedVersionCode = watch.appVersionCode,
                versionMatchStatus = VersionRangeMatchStatus.UNSPECIFIED,
                state = AppAdaptationState.INCOMPATIBLE_VERSION,
                layer1Summary = "手表端 v${watch.appVersion.orEmpty()}（安全鉴权失败）",
                layer2Summary = "手表端应用",
                layer3Summary = watch.securityError ?: "签名证书不匹配",
                reason = watch.securityError ?: "手表端与手机端签名证书不匹配，请使用同一发布渠道版本",
                remediationActions = listOf(RemediationAction.OPEN_WATCH_PLUGIN),
                hiddenOnCurrentDevice = false,
            )
        }

        if (watch.protocolVersion > 0 && watch.protocolVersion != WATCHLINK_EXPECTED_PROTOCOL_VERSION) {
            return AppAdaptationEvaluation(
                appId = spec.appId,
                spec = spec,
                installed = true,
                installedVersionName = watch.appVersion,
                installedVersionCode = watch.appVersionCode,
                versionMatchStatus = VersionRangeMatchStatus.BELOW_MIN,
                state = AppAdaptationState.INCOMPATIBLE_VERSION,
                layer1Summary = "手表端 v${watch.appVersion.orEmpty()} · 协议 v${watch.protocolVersion}",
                layer2Summary = "手表端应用",
                layer3Summary = "需要 WatchLink v$WATCHLINK_EXPECTED_PROTOCOL_VERSION 协议",
                reason = "WatchLink 协议版本不兼容（手表 v${watch.protocolVersion}，需要 v$WATCHLINK_EXPECTED_PROTOCOL_VERSION）",
                remediationActions = listOf(RemediationAction.OPEN_WATCH_PLUGIN),
                hiddenOnCurrentDevice = false,
            )
        }

        val versionEval = evaluateVersionRange(
            range = spec.versionRange,
            versionName = watch.appVersion,
            versionCode = watch.appVersionCode,
            variantId = null,
        )
        val notes = collectActiveBehaviorNotes(spec.versionRange, watch.appVersion, watch.appVersionCode, null)
        val state = when (versionEval.status) {
            VersionRangeMatchStatus.BELOW_MIN,
            VersionRangeMatchStatus.DENYLIST_BLOCKING,
            -> AppAdaptationState.INCOMPATIBLE_VERSION
            VersionRangeMatchStatus.DENYLIST_WARNING -> AppAdaptationState.COMPATIBLE_DEGRADED
            VersionRangeMatchStatus.ABOVE_TESTED_MAX -> AppAdaptationState.COMPATIBLE_BEYOND_TESTED
            else -> AppAdaptationState.COMPATIBLE_VERIFIED
        }
        return AppAdaptationEvaluation(
            appId = spec.appId,
            spec = spec,
            installed = true,
            installedVersionName = watch.appVersion,
            installedVersionCode = watch.appVersionCode,
            versionMatchStatus = versionEval.status,
            state = state,
            layer1Summary = "手表端 v${watch.appVersion ?: "?"} · 协议 v$WATCHLINK_EXPECTED_PROTOCOL_VERSION",
            layer2Summary = "同签名 HMAC-SHA256 双向鉴权通过",
            layer3Summary = "Wear OS Data Layer 已连接",
            reason = versionEval.matchedRule?.reason,
            activeNotes = notes,
            hiddenOnCurrentDevice = false,
        )
    }

    /** Matches an installed app against [SupportedAppSpec.variants] using declared [VariantProbeRule]s. */
    fun detectVariant(spec: SupportedAppSpec, fact: InstalledAppFact): AppVariantSpec? {
        if (spec.variants.isEmpty()) return null
        var fallback: AppVariantSpec? = null
        for (variant in spec.variants) {
            if (variant.probes.isEmpty()) {
                if (fallback == null) fallback = variant
                continue
            }
            if (variant.probes.all { matchesProbe(it, fact) }) {
                return variant
            }
        }
        return fallback
    }

    private fun matchesProbe(probe: VariantProbeRule, fact: InstalledAppFact): Boolean = when (probe) {
        is VariantProbeRule.HasProviderClass -> probe.className in fact.providerClasses
        is VariantProbeRule.HasAuthority -> probe.authority in fact.providerAuthorities
        is VariantProbeRule.HasMetaData -> {
            val actual = fact.metaData[probe.key]
            if (probe.expected == null) actual != null else actual == probe.expected
        }
        is VariantProbeRule.SigningCertSha256In -> {
            val expectedLower = probe.digests.mapTo(HashSet()) { it.lowercase() }
            fact.signingCertSha256s.any { it.lowercase() in expectedLower }
        }
        is VariantProbeRule.DexClassOrStringExists -> {
            val clsOk = probe.className == null || probe.className in fact.dexObservedClasses
            val strOk = probe.stringLiteral == null || probe.stringLiteral in fact.dexObservedStrings
            clsOk && strOk
        }
        is VariantProbeRule.VersionNameMatches -> {
            val vn = fact.versionName ?: return false
            try {
                Regex(probe.regex).containsMatchIn(vn)
            } catch (_: Throwable) {
                false
            }
        }
    }

    internal data class VersionRangeEvaluation(
        val status: VersionRangeMatchStatus,
        val matchedRule: IncompatibleVersionRule? = null,
    )

    internal fun evaluateVersionRange(
        range: VersionRangeSpec,
        versionName: String?,
        versionCode: Long?,
        variantId: String?,
    ): VersionRangeEvaluation {
        var firstWarning: IncompatibleVersionRule? = null
        for (rule in range.denylist) {
            if (!matchesRule(rule, versionName, versionCode, variantId)) continue
            if (rule.severity == RuleSeverity.BLOCKING) {
                return VersionRangeEvaluation(VersionRangeMatchStatus.DENYLIST_BLOCKING, rule)
            }
            if (firstWarning == null) firstWarning = rule
        }

        range.minSupported?.takeIf { !it.isEmpty }?.let { min ->
            val meetsMin = FlexibleVersionComparator.satisfiesLowerBound(
                versionName = versionName,
                versionCode = versionCode,
                boundVersionName = min.versionName,
                boundVersionCode = min.versionCode,
                inclusive = min.inclusive,
            )
            if (meetsMin == false) {
                return VersionRangeEvaluation(VersionRangeMatchStatus.BELOW_MIN, null)
            }
        }

        if (firstWarning != null) {
            return VersionRangeEvaluation(VersionRangeMatchStatus.DENYLIST_WARNING, firstWarning)
        }

        range.testedMax?.takeIf { !it.isEmpty }?.let { max ->
            val withinMax = FlexibleVersionComparator.satisfiesUpperBound(
                versionName = versionName,
                versionCode = versionCode,
                boundVersionName = max.versionName,
                boundVersionCode = max.versionCode,
                inclusive = max.inclusive,
            )
            if (withinMax == false) {
                return VersionRangeEvaluation(VersionRangeMatchStatus.ABOVE_TESTED_MAX, null)
            }
            if (withinMax == true) {
                return VersionRangeEvaluation(VersionRangeMatchStatus.IN_TESTED_RANGE, null)
            }
        }

        range.testedMin?.takeIf { !it.isEmpty }?.let { min ->
            val meetsTestedMin = FlexibleVersionComparator.satisfiesLowerBound(
                versionName = versionName,
                versionCode = versionCode,
                boundVersionName = min.versionName,
                boundVersionCode = min.versionCode,
                inclusive = min.inclusive,
            )
            if (meetsTestedMin == true) {
                return VersionRangeEvaluation(VersionRangeMatchStatus.IN_TESTED_RANGE, null)
            }
        }

        return VersionRangeEvaluation(VersionRangeMatchStatus.UNSPECIFIED, null)
    }

    private fun matchesRule(
        rule: IncompatibleVersionRule,
        versionName: String?,
        versionCode: Long?,
        variantId: String?,
    ): Boolean {
        if (rule.variantId != null && rule.variantId != variantId) return false
        var hasCondition = false
        if (!rule.matchPrefix.isNullOrBlank()) {
            hasCondition = true
            val actualName = versionName?.takeIf { it.isNotBlank() } ?: return false
            if (!FlexibleVersionComparator.matchesPattern(actualName, rule.matchPrefix)) return false
        }
        rule.minBound?.takeIf { !it.isEmpty }?.let { min ->
            hasCondition = true
            val ok = FlexibleVersionComparator.satisfiesLowerBound(
                versionName = versionName,
                versionCode = versionCode,
                boundVersionName = min.versionName,
                boundVersionCode = min.versionCode,
                inclusive = min.inclusive,
            )
            if (ok != true) return false
        }
        rule.maxBound?.takeIf { !it.isEmpty }?.let { max ->
            hasCondition = true
            val ok = FlexibleVersionComparator.satisfiesUpperBound(
                versionName = versionName,
                versionCode = versionCode,
                boundVersionName = max.versionName,
                boundVersionCode = max.versionCode,
                inclusive = max.inclusive,
            )
            if (ok != true) return false
        }
        return hasCondition
    }

    private fun collectActiveBehaviorNotes(
        range: VersionRangeSpec,
        versionName: String?,
        versionCode: Long?,
        variantId: String?,
    ): List<String> {
        if (range.behaviorNotes.isEmpty()) return emptyList()
        val result = ArrayList<String>()
        for (item in range.behaviorNotes) {
            if (item.variantId != null && item.variantId != variantId) continue
            val minOk = item.minBound?.takeIf { !it.isEmpty }?.let { min ->
                FlexibleVersionComparator.satisfiesLowerBound(
                    versionName = versionName,
                    versionCode = versionCode,
                    boundVersionName = min.versionName,
                    boundVersionCode = min.versionCode,
                    inclusive = min.inclusive,
                ) == true
            } ?: true
            val maxOk = item.maxBound?.takeIf { !it.isEmpty }?.let { max ->
                FlexibleVersionComparator.satisfiesUpperBound(
                    versionName = versionName,
                    versionCode = versionCode,
                    boundVersionName = max.versionName,
                    boundVersionCode = max.versionCode,
                    inclusive = max.inclusive,
                ) == true
            } ?: true
            if (minOk && maxOk) result.add(item.note)
        }
        return result
    }

    private fun filterUnitStatuses(
        spec: SupportedAppSpec,
        unitStatuses: Map<String, StaticUnitStatus>,
    ): Map<String, StaticUnitStatus> {
        if (spec.linkedHookUnitIds.isEmpty()) return unitStatuses
        val filtered = unitStatuses.filterKeys { it in spec.linkedHookUnitIds }
        return filtered.ifEmpty { unitStatuses }
    }

    private fun formatVersion(fact: InstalledAppFact): String {
        val name = fact.versionName?.takeIf { it.isNotBlank() } ?: "?"
        return if (fact.longVersionCode != null && fact.longVersionCode > 0L) {
            "v$name (${fact.longVersionCode})"
        } else {
            "v$name"
        }
    }

    private fun buildLayer1Summary(
        fact: InstalledAppFact,
        variant: AppVariantSpec?,
        versionEval: VersionRangeEvaluation,
        sdkInt: Int,
        minSdk: Int,
    ): String {
        val ver = formatVersion(fact)
        val variantTag = variant?.let { " · ${it.displayLabel}" }.orEmpty()
        val statusTag = when {
            sdkInt < minSdk -> "系统版本低于 SDK $minSdk"
            versionEval.status == VersionRangeMatchStatus.IN_TESTED_RANGE -> "在已验证范围内"
            versionEval.status == VersionRangeMatchStatus.ABOVE_TESTED_MAX -> "高于已验证上限"
            versionEval.status == VersionRangeMatchStatus.BELOW_MIN -> "低于最低适配版本"
            versionEval.status == VersionRangeMatchStatus.DENYLIST_BLOCKING -> "命中已知不兼容版本"
            versionEval.status == VersionRangeMatchStatus.DENYLIST_WARNING -> "存在已知版本限制"
            else -> "已安装"
        }
        return "$ver$variantTag · $statusTag"
    }

    private fun buildLayer2Summary(spec: SupportedAppSpec, scan: StaticScanFact): String {
        if (!spec.requiresLsposedScope) return "非 Hook 依赖（无需字节码扫描）"
        if (scan.isScanning) return "DexKit 静态扫描中…"
        if (!scan.scanned) return "待 DexKit 静态扫描"
        if (scan.scanMode == ScanMode.REFLECT_ONLY_FALLBACK) {
            return when (scan.scanFallbackReason) {
                ScanFallbackReason.DEX_STRIPPED_APK -> "系统预编译包，已切运行期反射验证"
                ScanFallbackReason.APK_UNREADABLE -> "APK 无法直读，已回退运行期反射验证"
                else -> "已回退运行期反射验证"
            }
        }
        val relevant = filterUnitStatuses(spec, scan.unitStatuses)
        if (relevant.isEmpty()) return "尚未覆盖声明式 DexKit 单元"
        val ok = relevant.values.count { it == StaticUnitStatus.AVAILABLE }
        val degraded = relevant.values.count { it == StaticUnitStatus.DEGRADED }
        val bad = relevant.values.count {
            it == StaticUnitStatus.INCOMPATIBLE_STATIC || it == StaticUnitStatus.SDK_UNSUPPORTED
        }
        return when {
            bad > 0 -> "DexKit 扫描异常：$bad/${relevant.size} 单元不兼容"
            degraded > 0 -> "DexKit 扫描降级：$ok/${relevant.size} 正常，$degraded 降级"
            else -> "DexKit 静态扫描全部通过（$ok/${relevant.size} 单元）"
        }
    }

    private fun buildLayer3Summary(spec: SupportedAppSpec, runtime: RuntimeTelemetryFact): String {
        if (!spec.requiresLsposedScope) return "无需 LSPosed 作用域"
        if (runtime.trippedUnitIds.isNotEmpty()) {
            return "运行期熔断（${runtime.trippedUnitIds.size} 单元已保护性禁用）"
        }
        return when (runtime.inLspScope) {
            false -> "未勾选 LSPosed 作用域"
            true -> if (runtime.runtimeObservedUnits > 0) {
                "作用域已勾选 · 运行态已上报 ${runtime.runtimeInstalledHooks} hooks"
            } else {
                "作用域已勾选 · 等待宿主进程上报"
            }
            null -> if (runtime.moduleActive) {
                "模块已激活（作用域状态未知）"
            } else {
                "LSPosed 模块未激活"
            }
        }
    }
}
