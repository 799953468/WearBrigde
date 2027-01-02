package com.alfred.wearbridge.core.watchlink

import com.alfred.wearbridge.core.health.PureJson

/**
 * Resolved watch model/firmware compatibility tier evaluated authoritatively on the phone side.
 */
enum class WatchTargetSupport {
    DISCONNECTED,
    SECURITY_ERROR,
    LEGACY_PLUGIN_MISSING_METADATA,
    UNSUPPORTED_DEVICE,
    SUPPORTED_AZJ3,
    SUPPORTED_AZL2,
}

/**
 * Minimum watch capability tier required to execute a WatchLink command or sub-action.
 */
enum class WatchCommandRequirement {
    /** Works on any Wear OS watch with the plugin connected (no root / TargetLock required). */
    ANY_CONNECTED_WATCH,

    /** Requires a locked SM-L350 target build (AZJ3 or AZL2) capable of privileged elevation. */
    PRIVILEGED_TARGET,

    /** Requires SM-L350 AZL2 (KDP rootd) specifically. */
    AZL2_ONLY,
}

/**
 * Exact locked watch firmware profile mirrored from WearDirtyFrag's `TargetLock`.
 */
data class WatchLockedTargetProfile(
    val code: String,
    val support: WatchTargetSupport,
    val model: String,
    val fingerprint: String,
    val buildDisplay: String,
    val androidRelease: String,
    val securityPatch: String,
    val kernelRelease: String,
)

/**
 * Phone-side command execution gate outcome for a single WatchLink command + args pair.
 */
data class WatchCommandDecision(
    val allowed: Boolean,
    val requirement: WatchCommandRequirement,
    val badgeText: String? = null,
    val reason: String? = null,
)

/**
 * UI-friendly snapshot of what the currently connected watch model/firmware supports.
 */
data class WatchPluginCapabilitySnapshot(
    val support: WatchTargetSupport,
    val canSendBase: Boolean,
    val canRunNonRoot: Boolean,
    val canRunPrivileged: Boolean,
    val canRunAzl2: Boolean,
    val shortFirmwareLabel: String,
    val statusPillText: String?,
    val restrictionCallout: String?,
    val privilegedRestrictionBadge: String?,
    val azl2RestrictionBadge: String?,
) {
    val supportsPrivileged: Boolean
        get() {
            return support == WatchTargetSupport.SUPPORTED_AZJ3 ||
                support == WatchTargetSupport.SUPPORTED_AZL2
        }

    val supportsAzl2: Boolean
        get() {
            return support == WatchTargetSupport.SUPPORTED_AZL2
        }

    fun canExecute(requirement: WatchCommandRequirement): Boolean {
        return when (requirement) {
            WatchCommandRequirement.ANY_CONNECTED_WATCH -> canRunNonRoot
            WatchCommandRequirement.PRIVILEGED_TARGET -> canRunPrivileged
            WatchCommandRequirement.AZL2_ONLY -> canRunAzl2
        }
    }

    fun restrictionBadgeFor(requirement: WatchCommandRequirement): String? {
        return when (requirement) {
            WatchCommandRequirement.ANY_CONNECTED_WATCH -> null
            WatchCommandRequirement.PRIVILEGED_TARGET -> privilegedRestrictionBadge
            WatchCommandRequirement.AZL2_ONLY -> azl2RestrictionBadge
        }
    }
}

/**
 * Authoritative phone-side watch model & firmware version compatibility policy.
 *
 * Mirrors WearDirtyFrag's `TargetLock` and per-command runtime branch gates so the phone UI
 * disables unsupported features immediately upon handshake and `WatchPluginRepository.sendCommand`
 * enforces the same fail-closed guard before sending any Wear OS Data Layer command.
 */
object WatchPluginCapabilityPolicy {

    const val SUPPORTED_MODEL = "SM-L350"
    const val SUPPORTED_ANDROID_RELEASE = "17"
    const val TARGET_CODE_AZJ3 = "AZJ3"
    const val TARGET_CODE_AZL2 = "AZL2"
    const val TARGET_CODE_UNSUPPORTED = "UNSUPPORTED"

    val PROFILE_AZJ3 = WatchLockedTargetProfile(
        code = TARGET_CODE_AZJ3,
        support = WatchTargetSupport.SUPPORTED_AZJ3,
        model = SUPPORTED_MODEL,
        fingerprint = "samsung/fresh9blzc/fresh9bl:17/CP2A.260330.023/L350ZCU1AZJ3:user/release-keys",
        buildDisplay = "CP2A.260330.023.L350ZCU1AZJ3",
        androidRelease = SUPPORTED_ANDROID_RELEASE,
        securityPatch = "2026-10-05",
        kernelRelease = "6.12.58-android16-6-abL350ZCU1AZJ3-4k",
    )

    val PROFILE_AZL2 = WatchLockedTargetProfile(
        code = TARGET_CODE_AZL2,
        support = WatchTargetSupport.SUPPORTED_AZL2,
        model = SUPPORTED_MODEL,
        fingerprint = "samsung/fresh9blzc/fresh9bl:17/CP2A.260330.023/L350ZCU1AZL2:user/release-keys",
        buildDisplay = "CP2A.260330.023.L350ZCU1AZL2",
        androidRelease = SUPPORTED_ANDROID_RELEASE,
        securityPatch = "2026-11-05",
        kernelRelease = "6.12.58-android16-6-abL350ZCU1AZL2-4k",
    )

    val SUPPORTED_PROFILES: List<WatchLockedTargetProfile> = listOf(PROFILE_AZJ3, PROFILE_AZL2)

    fun matchLockedProfile(
        model: String,
        fingerprint: String,
        buildDisplay: String,
        androidRelease: String,
        securityPatch: String,
        kernelRelease: String,
    ): WatchLockedTargetProfile? {
        val cleanModel = model.trim()
        val cleanFingerprint = fingerprint.trim()
        val cleanDisplay = buildDisplay.trim()
        val cleanAndroid = androidRelease.trim()
        val cleanPatch = securityPatch.trim()
        val cleanKernel = kernelRelease.trim()
        for (profile in SUPPORTED_PROFILES) {
            val matched = cleanModel == profile.model &&
                cleanFingerprint == profile.fingerprint &&
                cleanDisplay == profile.buildDisplay &&
                cleanAndroid == profile.androidRelease &&
                cleanPatch == profile.securityPatch &&
                cleanKernel == profile.kernelRelease
            if (matched) {
                return profile
            }
        }
        return null
    }

    fun resolveSupport(state: WatchPluginUiState): WatchTargetSupport {
        if (state.securityError != null) {
            return WatchTargetSupport.SECURITY_ERROR
        }
        if (!state.connected) {
            return WatchTargetSupport.DISCONNECTED
        }
        if (!state.deviceMetaVerified) {
            return WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA
        }
        val matched = matchLockedProfile(
            model = state.model,
            fingerprint = state.fingerprint,
            buildDisplay = state.buildDisplay,
            androidRelease = state.androidRelease,
            securityPatch = state.securityPatch,
            kernelRelease = state.kernelRelease,
        ) ?: return WatchTargetSupport.UNSUPPORTED_DEVICE

        val reported = state.reportedTargetProfile.trim().uppercase()
        if (reported.isNotEmpty() && reported != matched.code) {
            return WatchTargetSupport.UNSUPPORTED_DEVICE
        }
        return matched.support
    }

    fun requirementFor(
        command: WatchPluginCommand,
        args: String = "",
    ): WatchCommandRequirement {
        return when (command) {
            WatchPluginCommand.SILENT_INSTALL_APK -> {
                WatchCommandRequirement.ANY_CONNECTED_WATCH
            }

            WatchPluginCommand.DIAGNOSTICS -> {
                val action = extractAction(args)
                if (action == "export_logs_zip") {
                    WatchCommandRequirement.ANY_CONNECTED_WATCH
                } else {
                    WatchCommandRequirement.PRIVILEGED_TARGET
                }
            }

            WatchPluginCommand.GMS_UNLOCK,
            WatchPluginCommand.OMC_UNLOCK,
            -> {
                WatchCommandRequirement.AZL2_ONLY
            }

            WatchPluginCommand.BT_AUDIO_TUNE -> {
                val action = extractAction(args)
                if (action.isEmpty() || action == "status") {
                    WatchCommandRequirement.PRIVILEGED_TARGET
                } else {
                    WatchCommandRequirement.AZL2_ONLY
                }
            }

            WatchPluginCommand.SYSTEM_TWEAKS -> {
                val action = extractAction(args)
                if (action == "clipboard" || action == "ring_watch") {
                    WatchCommandRequirement.ANY_CONNECTED_WATCH
                } else {
                    WatchCommandRequirement.PRIVILEGED_TARGET
                }
            }

            WatchPluginCommand.UNLOCK_SLEEP_APNEA,
            WatchPluginCommand.FOTA_GUARD,
            WatchPluginCommand.NATIVE_APPS,
            WatchPluginCommand.PACKAGE_MANAGE,
            WatchPluginCommand.SHM_TOOLKIT,
            WatchPluginCommand.SHEALTH_LABS,
            WatchPluginCommand.MODE_CONTROL,
            WatchPluginCommand.CSC_SPOOF,
            WatchPluginCommand.POWER_OPTIMIZE,
            WatchPluginCommand.BATTERY_CTRL,
            -> {
                WatchCommandRequirement.PRIVILEGED_TARGET
            }
        }
    }

    fun evaluateCommand(
        state: WatchPluginUiState,
        command: WatchPluginCommand,
        args: String = "",
    ): WatchCommandDecision {
        val requirement = requirementFor(command, args)
        val support = resolveSupport(state)

        if (support == WatchTargetSupport.SECURITY_ERROR) {
            return WatchCommandDecision(
                allowed = false,
                requirement = requirement,
                badgeText = "校验失败",
                reason = state.securityError ?: "安全校验未通过，已禁止下发指令",
            )
        }
        if (support == WatchTargetSupport.DISCONNECTED) {
            return WatchCommandDecision(
                allowed = false,
                requirement = requirement,
                badgeText = null,
                reason = "尚未与已校验的手表端插件完成安全握手，请先在手表上打开手表插件",
            )
        }

        if (requirement == WatchCommandRequirement.ANY_CONNECTED_WATCH) {
            return WatchCommandDecision(
                allowed = true,
                requirement = requirement,
            )
        }

        return when (support) {
            WatchTargetSupport.SUPPORTED_AZL2 -> {
                WatchCommandDecision(
                    allowed = true,
                    requirement = requirement,
                )
            }

            WatchTargetSupport.SUPPORTED_AZJ3 -> {
                if (requirement == WatchCommandRequirement.AZL2_ONLY) {
                    WatchCommandDecision(
                        allowed = false,
                        requirement = requirement,
                        badgeText = "仅 AZL2",
                        reason = "「${command.title}」仅支持 SM-L350 AZL2 固件（当前手表为 AZJ3）",
                    )
                } else {
                    WatchCommandDecision(
                        allowed = true,
                        requirement = requirement,
                    )
                }
            }

            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA -> {
                WatchCommandDecision(
                    allowed = false,
                    requirement = requirement,
                    badgeText = "需更新插件",
                    reason = "当前手表插件未上报固件版本信息，已禁用「${command.title}」，请先在下方更新手表插件",
                )
            }

            WatchTargetSupport.UNSUPPORTED_DEVICE -> {
                val deviceLabel = describeWatchDevice(state)
                val targetHint = if (requirement == WatchCommandRequirement.AZL2_ONLY) {
                    "仅支持 SM-L350 AZL2"
                } else {
                    "仅支持 SM-L350 AZJ3 / AZL2"
                }
                WatchCommandDecision(
                    allowed = false,
                    requirement = requirement,
                    badgeText = "当前固件不支持",
                    reason = "当前手表（$deviceLabel）暂不支持「${command.title}」（$targetHint）",
                )
            }

            WatchTargetSupport.DISCONNECTED,
            WatchTargetSupport.SECURITY_ERROR,
            -> {
                WatchCommandDecision(
                    allowed = false,
                    requirement = requirement,
                    reason = "当前手表连接不可用",
                )
            }
        }
    }

    fun snapshot(state: WatchPluginUiState): WatchPluginCapabilitySnapshot {
        val support = resolveSupport(state)
        val canSendBase = state.connected &&
            !state.executing &&
            !state.silentApkUploading &&
            state.securityError == null
        val supportsPrivileged = support == WatchTargetSupport.SUPPORTED_AZJ3 ||
            support == WatchTargetSupport.SUPPORTED_AZL2
        val supportsAzl2 = support == WatchTargetSupport.SUPPORTED_AZL2

        val shortFirmwareLabel = when (support) {
            WatchTargetSupport.SUPPORTED_AZL2 -> TARGET_CODE_AZL2
            WatchTargetSupport.SUPPORTED_AZJ3 -> TARGET_CODE_AZJ3
            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA -> "固件未上报"
            WatchTargetSupport.UNSUPPORTED_DEVICE -> compactBuildLabel(state.buildDisplay)
            WatchTargetSupport.DISCONNECTED,
            WatchTargetSupport.SECURITY_ERROR,
            -> ""
        }

        val statusPillText = when (support) {
            WatchTargetSupport.SUPPORTED_AZL2 -> "AZL2 全功能"
            WatchTargetSupport.SUPPORTED_AZJ3 -> "AZJ3 部分可用"
            WatchTargetSupport.UNSUPPORTED_DEVICE -> "未适配提权"
            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA -> "插件版本过旧"
            WatchTargetSupport.DISCONNECTED,
            WatchTargetSupport.SECURITY_ERROR,
            -> null
        }

        val restrictionCallout = when (support) {
            WatchTargetSupport.SUPPORTED_AZJ3 -> {
                "当前手表为 SM-L350 AZJ3，已禁用仅限 AZL2 的功能（GMS / OMC / 蓝牙高清音频调优）；其余提权功能可正常使用。"
            }

            WatchTargetSupport.UNSUPPORTED_DEVICE -> {
                "当前手表（${describeWatchDevice(state)}）不在 SM-L350 AZJ3 / AZL2 适配列表中，已禁用全部提权功能；安装包推送与日志导出仍可使用。"
            }

            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA -> {
                "当前手表插件未上报固件版本信息，出于安全限制已禁用全部提权功能。请先在下方更新手表插件；更新前仍可使用安装包推送与日志导出。"
            }

            WatchTargetSupport.SUPPORTED_AZL2,
            WatchTargetSupport.DISCONNECTED,
            WatchTargetSupport.SECURITY_ERROR,
            -> null
        }

        val privilegedRestrictionBadge = when (support) {
            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA -> "需更新插件"
            WatchTargetSupport.UNSUPPORTED_DEVICE -> "当前固件不支持"
            WatchTargetSupport.SUPPORTED_AZJ3,
            WatchTargetSupport.SUPPORTED_AZL2,
            WatchTargetSupport.DISCONNECTED,
            WatchTargetSupport.SECURITY_ERROR,
            -> null
        }

        val azl2RestrictionBadge = when (support) {
            WatchTargetSupport.SUPPORTED_AZJ3 -> "仅 AZL2"
            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA -> "需更新插件"
            WatchTargetSupport.UNSUPPORTED_DEVICE -> "当前固件不支持"
            WatchTargetSupport.SUPPORTED_AZL2,
            WatchTargetSupport.DISCONNECTED,
            WatchTargetSupport.SECURITY_ERROR,
            -> null
        }

        return WatchPluginCapabilitySnapshot(
            support = support,
            canSendBase = canSendBase,
            canRunNonRoot = canSendBase,
            canRunPrivileged = canSendBase && supportsPrivileged,
            canRunAzl2 = canSendBase && supportsAzl2,
            shortFirmwareLabel = shortFirmwareLabel,
            statusPillText = statusPillText,
            restrictionCallout = restrictionCallout,
            privilegedRestrictionBadge = privilegedRestrictionBadge,
            azl2RestrictionBadge = azl2RestrictionBadge,
        )
    }

    fun describeWatchDevice(state: WatchPluginUiState): String {
        val parts = ArrayList<String>(4)
        val model = state.model.trim()
        if (model.isNotEmpty()) {
            parts.add(model)
        }
        val build = compactBuildLabel(state.buildDisplay)
        if (build.isNotEmpty()) {
            parts.add(build)
        }
        val patch = state.securityPatch.trim()
        if (patch.isNotEmpty()) {
            parts.add("补丁 $patch")
        }
        if (parts.isEmpty()) {
            return "未知手表"
        }
        return parts.joinToString(" / ")
    }

    internal fun compactBuildLabel(buildDisplay: String): String {
        val clean = buildDisplay.trim()
        if (clean.isEmpty()) {
            return ""
        }
        val lastDot = clean.lastIndexOf('.')
        if (lastDot >= 0 && lastDot < clean.lastIndex) {
            val tail = clean.substring(lastDot + 1).trim()
            if (tail.isNotEmpty()) {
                return tail
            }
        }
        return clean
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractAction(rawArgs: String): String {
        if (rawArgs.isBlank()) {
            return ""
        }
        val parsed = runCatching { PureJson.parse(rawArgs) as? Map<String, Any?> }.getOrNull()
            ?: return ""
        return parsed["action"]?.toString()?.trim()?.lowercase().orEmpty()
    }
}
