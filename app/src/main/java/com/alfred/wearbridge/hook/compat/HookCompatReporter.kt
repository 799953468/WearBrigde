package com.alfred.wearbridge.hook.compat

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.alfred.wearbridge.core.compat.CacheMissPayload
import com.alfred.wearbridge.core.compat.CacheMissReason
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatReportCodec
import com.alfred.wearbridge.core.compat.CompatReportType
import com.alfred.wearbridge.core.compat.InstallSummaryPayload
import com.alfred.wearbridge.core.compat.InstallSummaryUnit
import com.alfred.wearbridge.core.compat.RuntimeFaultPayload
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/** Wire envelope for one `ACTION_HOOK_COMPAT_REPORT` broadcast. */
internal data class PendingCompatReport(
    val reportType: CompatReportType,
    val packageName: String,
    val processName: String,
    val fastKey: String,
    val timestampMs: Long,
    val payloadJson: String,
)

/** Abstraction for sending explicit broadcasts to `BridgeReceiver` (pure-JVM mockable). */
internal fun interface CompatBroadcastSender {
    fun send(context: Context?, report: PendingCompatReport, versionCode: Long)
}

/** Live Android implementation emitting explicit broadcasts to `BridgeReceiver`. */
internal object AndroidCompatBroadcastSender : CompatBroadcastSender {
    private val receiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    override fun send(context: Context?, report: PendingCompatReport, versionCode: Long) {
        val ctx = context ?: return
        ignoreErrors {
            BridgeBroadcasts.send(
                ctx,
                Intent(BridgeActions.HOOK_COMPAT_REPORT).apply {
                    component = receiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(BridgeActions.EXTRA_COMPAT_REPORT_TYPE, report.reportType.name)
                    putExtra(BridgeActions.EXTRA_COMPAT_PACKAGE_NAME, report.packageName)
                    putExtra(BridgeActions.EXTRA_COMPAT_PROCESS_NAME, report.processName)
                    putExtra(BridgeActions.EXTRA_COMPAT_FAST_KEY, report.fastKey)
                    putExtra(BridgeActions.EXTRA_COMPAT_VERSION_CODE, versionCode)
                    putExtra(BridgeActions.EXTRA_COMPAT_TIMESTAMP_MS, report.timestampMs)
                    putExtra(BridgeActions.EXTRA_COMPAT_PAYLOAD_JSON, report.payloadJson)
                },
            )
        }
    }
}

/**
 * Bounded, per-boot deduplicating telemetry uplink from hooked target processes to WearBridge.
 *
 * Events emitted during `onPackageReady` / `installEarly` (before `Context` exists) are buffered
 * in a bounded queue (cap [MAX_QUEUE_SIZE]) and flushed automatically when [attachContext] runs.
 */
internal class HookCompatReporter(
    private val sender: CompatBroadcastSender = AndroidCompatBroadcastSender,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxQueueSize: Int = MAX_QUEUE_SIZE,
) {
    private val queue = ConcurrentLinkedQueue<PendingCompatReport>()
    private val queuedCount = AtomicInteger(0)
    private val seenKeys = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var attachedContext: Context? = null

    @Volatile
    private var attachedReady: Boolean = false

    @Volatile
    private var resolvedVersionCode: Long = -1L

    /** Attaches a live host [Context] and flushes any buffered early-phase reports. */
    fun attachContext(context: Context) {
        val appCtx = runOrNull { context.applicationContext } ?: context
        attachedContext = appCtx
        if (resolvedVersionCode < 0L) {
            resolvedVersionCode = runOrNull {
                appCtx.packageManager
                    .getPackageInfo(appCtx.packageName, PackageManager.PackageInfoFlags.of(0L))
                    .longVersionCode
            } ?: -1L
        }
        attachedReady = true
        flushPending()
    }

    /** Test-only hook to simulate context readiness on pure JVM without an Android Context. */
    internal fun markReadyForTest(versionCode: Long = -1L) {
        resolvedVersionCode = versionCode
        attachedReady = true
        flushPending()
    }

    fun reportCacheMiss(
        packageName: String,
        processName: String,
        fastKey: String,
        reason: CacheMissReason,
    ) {
        val dedupKey = "MISS|$packageName|$fastKey"
        if (!seenKeys.add(dedupKey)) return
        val json = CompatReportCodec.encodeCacheMiss(
            CacheMissPayload(reason = reason, expectedFastKey = fastKey),
        )
        enqueueOrSend(
            PendingCompatReport(
                reportType = CompatReportType.CACHE_MISS,
                packageName = packageName,
                processName = processName,
                fastKey = fastKey,
                timestampMs = clockMs(),
                payloadJson = json,
            ),
        )
    }

    fun reportInstallSummary(
        packageName: String,
        processName: String,
        fastKey: String,
        phaseTag: String,
        units: List<InstallSummaryUnit>,
    ) {
        if (units.isEmpty()) return
        val dedupKey = "SUMMARY|$packageName|$processName|$phaseTag"
        if (!seenKeys.add(dedupKey)) return
        val json = CompatReportCodec.encodeInstallSummary(InstallSummaryPayload(units = units))
        enqueueOrSend(
            PendingCompatReport(
                reportType = CompatReportType.INSTALL_SUMMARY,
                packageName = packageName,
                processName = processName,
                fastKey = fastKey,
                timestampMs = clockMs(),
                payloadJson = json,
            ),
        )
    }

    fun reportRuntimeFault(
        packageName: String,
        processName: String,
        fastKey: String,
        fault: RuntimeFaultPayload,
    ) {
        val dedupKey = "FAULT|$packageName|${fault.unitId}|${fault.pointId.orEmpty()}|${fault.tripped}"
        if (!seenKeys.add(dedupKey)) return
        val json = CompatReportCodec.encodeRuntimeFault(fault)
        enqueueOrSend(
            PendingCompatReport(
                reportType = CompatReportType.RUNTIME_FAULT,
                packageName = packageName,
                processName = processName,
                fastKey = fastKey,
                timestampMs = clockMs(),
                payloadJson = json,
            ),
        )
    }

    fun pendingCount(): Int = queuedCount.get()

    private fun enqueueOrSend(report: PendingCompatReport) {
        if (report.payloadJson.length > CompatIndexKeys.MAX_REPORT_PAYLOAD_BYTES) return
        if (attachedReady) {
            sender.send(attachedContext, report, resolvedVersionCode)
            return
        }
        // Bounded FIFO: drop oldest entry if queue reaches cap.
        while (queuedCount.get() >= maxQueueSize) {
            if (queue.poll() != null) {
                queuedCount.decrementAndGet()
            } else {
                break
            }
        }
        if (queue.offer(report)) {
            queuedCount.incrementAndGet()
        }
        // Re-check in case attachContext raced concurrently.
        if (attachedReady) {
            flushPending()
        }
    }

    private fun flushPending() {
        while (true) {
            val next = queue.poll() ?: break
            queuedCount.decrementAndGet()
            sender.send(attachedContext, next, resolvedVersionCode)
        }
    }

    companion object {
        const val MAX_QUEUE_SIZE = 32
    }
}
