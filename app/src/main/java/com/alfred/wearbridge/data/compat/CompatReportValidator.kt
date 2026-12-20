package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.CacheMissPayload
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatReportCodec
import com.alfred.wearbridge.core.compat.CompatReportType
import com.alfred.wearbridge.core.compat.InstallSummaryPayload
import com.alfred.wearbridge.core.compat.RuntimeFaultPayload
import com.alfred.wearbridge.core.contract.PackageNames

/** Raw fields extracted synchronously from an incoming `ACTION_HOOK_COMPAT_REPORT` broadcast. */
data class IncomingCompatReport(
    val reportTypeRaw: String?,
    val packageName: String?,
    val processName: String?,
    val fastKey: String?,
    val versionCode: Long,
    val timestampMs: Long,
    val payloadJson: String?,
    val sentFromUid: Int,
    val sentFromPackage: String?,
)

/** Validated, decoded uplink report ready for [CompatRepository] / [CompatScanScheduler]. */
sealed interface ValidatedCompatReport {
    data class InstallSummary(
        val packageName: String,
        val processName: String,
        val fastKey: String,
        val timestampMs: Long,
        val payload: InstallSummaryPayload,
    ) : ValidatedCompatReport

    data class RuntimeFault(
        val packageName: String,
        val processName: String,
        val fastKey: String,
        val timestampMs: Long,
        val payload: RuntimeFaultPayload,
    ) : ValidatedCompatReport

    data class CacheMiss(
        val packageName: String,
        val processName: String,
        val fastKey: String,
        val timestampMs: Long,
        val payload: CacheMissPayload,
    ) : ValidatedCompatReport

    data class Rejected(val reason: String) : ValidatedCompatReport
}

/**
 * Pure-JVM anti-spoofing validator for explicit `ACTION_HOOK_COMPAT_REPORT` broadcasts.
 *
 * Enforces Android 14+ (`minSdk = 34`) sender verification using [BroadcastReceiver.getSentFromUid]
 * / [BroadcastReceiver.getSentFromPackage] captured synchronously in `BridgeReceiver.onReceive`,
 * package scope membership, payload byte-size cap (32 KB), and `fastKey` freshness for runtime
 * fault persistence.
 */
object CompatReportValidator {

    const val INVALID_UID = -1

    fun validate(
        incoming: IncomingCompatReport,
        selfUid: Int,
        resolvePackageUid: (String) -> Int?,
        resolveCurrentFastKey: (String) -> String?,
    ): ValidatedCompatReport {
        val reportType = CompatReportType.fromName(incoming.reportTypeRaw)
            ?: return ValidatedCompatReport.Rejected("UNKNOWN_REPORT_TYPE:${incoming.reportTypeRaw}")

        val pkg = incoming.packageName?.takeIf { it.isNotBlank() }
            ?: return ValidatedCompatReport.Rejected("MISSING_PACKAGE_NAME")

        if (pkg !in PackageNames.ALL_HOOK_SCOPES) {
            return ValidatedCompatReport.Rejected("PACKAGE_NOT_IN_SCOPE:$pkg")
        }

        // Android 14+ sender UID/package verification (covers UID 1002 com.android.bluetooth too).
        if (incoming.sentFromUid == INVALID_UID || incoming.sentFromUid < 0) {
            return ValidatedCompatReport.Rejected("INVALID_SENDER_UID:${incoming.sentFromUid}")
        }
        val isSelf = incoming.sentFromUid == selfUid
        if (!isSelf) {
            val expectedUid = resolvePackageUid(pkg)
                ?: return ValidatedCompatReport.Rejected("TARGET_UID_UNRESOLVED:$pkg")
            if (incoming.sentFromUid != expectedUid) {
                return ValidatedCompatReport.Rejected(
                    "SENDER_UID_MISMATCH:claimed=$pkg(uid=$expectedUid),actual=${incoming.sentFromUid}",
                )
            }
            val senderPkg = incoming.sentFromPackage
            if (!senderPkg.isNullOrBlank() && senderPkg != pkg) {
                return ValidatedCompatReport.Rejected(
                    "SENDER_PKG_MISMATCH:claimed=$pkg,actual=$senderPkg",
                )
            }
        }

        val payloadJson = incoming.payloadJson
            ?: return ValidatedCompatReport.Rejected("MISSING_PAYLOAD_JSON")
        if (payloadJson.toByteArray(Charsets.UTF_8).size > CompatIndexKeys.MAX_REPORT_PAYLOAD_BYTES) {
            return ValidatedCompatReport.Rejected("PAYLOAD_TOO_LARGE:${payloadJson.length}")
        }

        val processName = incoming.processName?.takeIf { it.isNotBlank() } ?: pkg
        val fastKey = incoming.fastKey.orEmpty()
        val timestampMs = if (incoming.timestampMs > 0L) incoming.timestampMs else System.currentTimeMillis()

        return when (reportType) {
            CompatReportType.INSTALL_SUMMARY -> {
                val decoded = CompatReportCodec.decodeInstallSummary(payloadJson)
                    ?: return ValidatedCompatReport.Rejected("MALFORMED_INSTALL_SUMMARY")
                ValidatedCompatReport.InstallSummary(
                    packageName = pkg,
                    processName = processName,
                    fastKey = fastKey,
                    timestampMs = timestampMs,
                    payload = decoded,
                )
            }

            CompatReportType.RUNTIME_FAULT -> {
                val decoded = CompatReportCodec.decodeRuntimeFault(payloadJson)
                    ?: return ValidatedCompatReport.Rejected("MALFORMED_RUNTIME_FAULT")
                val currentFastKey = resolveCurrentFastKey(pkg)
                if (currentFastKey != null && fastKey != currentFastKey) {
                    return ValidatedCompatReport.Rejected(
                        "STALE_FAST_KEY_FAULT:reported=$fastKey,current=$currentFastKey",
                    )
                }
                ValidatedCompatReport.RuntimeFault(
                    packageName = pkg,
                    processName = processName,
                    fastKey = fastKey,
                    timestampMs = timestampMs,
                    payload = decoded,
                )
            }

            CompatReportType.CACHE_MISS -> {
                val decoded = CompatReportCodec.decodeCacheMiss(payloadJson)
                    ?: return ValidatedCompatReport.Rejected("MALFORMED_CACHE_MISS")
                ValidatedCompatReport.CacheMiss(
                    packageName = pkg,
                    processName = processName,
                    fastKey = fastKey,
                    timestampMs = timestampMs,
                    payload = decoded,
                )
            }
        }
    }
}
