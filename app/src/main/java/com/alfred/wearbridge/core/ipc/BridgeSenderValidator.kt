package com.alfred.wearbridge.core.ipc

import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames

/** Result of verifying an Android 14+ explicit broadcast sender's identity. */
sealed interface SenderValidationResult {
    data object Allowed : SenderValidationResult
    data class Rejected(val reason: String) : SenderValidationResult
}

/**
 * Pure-JVM anti-spoofing validator for Android 14+ (`minSdk = 34`) explicit broadcasts.
 *
 * Uses `BroadcastReceiver.getSentFromUid()` and `BroadcastReceiver.getSentFromPackage()` captured
 * synchronously inside `onReceive()` before `goAsync()`.
 */
object BridgeSenderValidator {

    const val INVALID_UID = -1
    const val ROOT_UID = 0
    const val SHELL_UID = 2000

    /**
     * Validates that a broadcast sender matches either:
     * - [selfUid] (when [allowSelf] is true),
     * - root/adb shell UID `0`/`2000` (when [allowPrivilegedShell] is true), or
     * - an installed package in [allowedPackages] whose resolved UID equals [sentFromUid].
     */
    fun validate(
        sentFromUid: Int,
        sentFromPackage: String?,
        allowedPackages: Collection<String>,
        resolvePackageUid: (String) -> Int?,
        selfUid: Int = INVALID_UID,
        allowSelf: Boolean = false,
        allowPrivilegedShell: Boolean = false,
    ): SenderValidationResult {
        if (sentFromUid < 0) {
            return SenderValidationResult.Rejected("INVALID_SENDER_UID:$sentFromUid")
        }
        if (allowSelf && selfUid >= 0 && sentFromUid == selfUid) {
            return SenderValidationResult.Allowed
        }
        if (allowPrivilegedShell && (sentFromUid == ROOT_UID || sentFromUid == SHELL_UID)) {
            return SenderValidationResult.Allowed
        }
        if (allowedPackages.isEmpty()) {
            return SenderValidationResult.Rejected("NO_ALLOWED_PACKAGES:uid=$sentFromUid")
        }

        val pkg = sentFromPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (pkg != null) {
            if (pkg !in allowedPackages) {
                return SenderValidationResult.Rejected("SENDER_PKG_NOT_ALLOWED:$pkg(uid=$sentFromUid)")
            }
            val expectedUid = resolvePackageUid(pkg)
                ?: return SenderValidationResult.Rejected("SENDER_UID_UNRESOLVED:$pkg")
            if (expectedUid != sentFromUid) {
                return SenderValidationResult.Rejected(
                    "SENDER_UID_MISMATCH:pkg=$pkg(expected=$expectedUid,actual=$sentFromUid)",
                )
            }
            return SenderValidationResult.Allowed
        }

        // Some system/shared-UID processes (e.g. UID 1002 Bluetooth) may report a null package name;
        // accept only when the UID matches an explicitly allowed package's resolved UID.
        val matchedUid = allowedPackages.any { candidate ->
            resolvePackageUid(candidate) == sentFromUid
        }
        return if (matchedUid) {
            SenderValidationResult.Allowed
        } else {
            SenderValidationResult.Rejected("SENDER_UID_NOT_ALLOWED:uid=$sentFromUid")
        }
    }

    /**
     * Returns the narrowest legitimate sender package allowlist for companion-app `BridgeReceiver`
     * actions. Unknown actions return an empty set (deny-by-default).
     */
    fun allowedPackagesForBridgeAction(action: String?): Set<String> = when (action) {
        HealthBridgeContract.ACTION_HEALTH_DUMP_READY -> setOf(PackageNames.SHEALTH)

        BridgeActions.SLEEP_CHANGED,
        BridgeActions.WATCH_TELEMETRY,
        BridgeActions.WATCH_WEARING_CHANGED,
        BridgeActions.WATCH_THEATER_MODE,
        BridgeActions.WATCH_DISCONNECT_ALERT,
        BridgeActions.WIFI_SYNC_RESULT,
        BridgeActions.WATCH_APK_INSTALL_RESULT,
        MediaBridgeContract.ACTION_CAMERA_COMMAND,
        MediaBridgeContract.ACTION_CAMERA_STATE_PUSH,
        MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED,
        -> PackageNames.PLUGIN_PACKAGES.toSet()

        BridgeActions.EVENT,
        BridgeActions.HOOK_COMPAT_REPORT,
        -> PackageNames.ALL_HOOK_SCOPES.toSet()

        else -> emptySet()
    }
}
