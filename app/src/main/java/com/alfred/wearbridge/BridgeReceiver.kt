package com.alfred.wearbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeSenderValidator
import com.alfred.wearbridge.core.ipc.SenderValidationResult
import com.alfred.wearbridge.data.compat.IncomingCompatReport
import java.util.concurrent.Executors

/**
 * Receives explicit broadcasts from hooked processes: fallback DND path, events, health dumps,
 * watch telemetry, camera commands, and voice recorder transfers.
 */
class BridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // Capture Android 14+ broadcast sender identity synchronously BEFORE goAsync().
        val callerUid = sentFromUid
        val callerPkg = sentFromPackage
        val appContext = context.applicationContext
        val processor = WearBridgeApp.from(appContext).bridgeEventProcessor

        if (action == BridgeActions.HOOK_COMPAT_REPORT) {
            val incoming = IncomingCompatReport(
                reportTypeRaw = intent.getStringExtra(BridgeActions.EXTRA_COMPAT_REPORT_TYPE),
                packageName = intent.getStringExtra(BridgeActions.EXTRA_COMPAT_PACKAGE_NAME),
                processName = intent.getStringExtra(BridgeActions.EXTRA_COMPAT_PROCESS_NAME),
                fastKey = intent.getStringExtra(BridgeActions.EXTRA_COMPAT_FAST_KEY),
                versionCode = intent.getLongExtra(BridgeActions.EXTRA_COMPAT_VERSION_CODE, -1L),
                timestampMs = intent.getLongExtra(BridgeActions.EXTRA_COMPAT_TIMESTAMP_MS, 0L),
                payloadJson = intent.getStringExtra(BridgeActions.EXTRA_COMPAT_PAYLOAD_JSON),
                sentFromUid = callerUid,
                sentFromPackage = callerPkg,
            )
            runAsync {
                processor.onHookCompatReport(appContext, incoming)
            }
            return
        }

        val allowedPackages = BridgeSenderValidator.allowedPackagesForBridgeAction(action)
        val pm = appContext.packageManager
        val verdict = BridgeSenderValidator.validate(
            sentFromUid = callerUid,
            sentFromPackage = callerPkg,
            allowedPackages = allowedPackages,
            resolvePackageUid = { pkg ->
                try {
                    pm.getPackageUid(pkg, 0)
                } catch (_: Throwable) {
                    null
                }
            },
            selfUid = Process.myUid(),
            allowSelf = true,
            allowPrivilegedShell = true,
        )
        if (verdict is SenderValidationResult.Rejected) {
            Log.w(PackageNames.LOG_TAG, "BridgeReceiver rejected $action: ${verdict.reason}")
            return
        }

        runAsync {
            when (action) {
                HealthBridgeContract.ACTION_HEALTH_DUMP_READY -> processor.onHealthDumpReady(intent)
                MediaBridgeContract.ACTION_CAMERA_COMMAND -> processor.onCameraCommand(intent)
                MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED -> processor.onRecorderFileReceived(intent)
                else -> processor.onReceive(appContext, intent)
            }
        }
    }

    private fun runAsync(block: () -> Unit) {
        val pending = goAsync()
        try {
            bgExecutor.execute {
                try {
                    block()
                } catch (t: Throwable) {
                    Log.w(PackageNames.LOG_TAG, "BridgeReceiver async dispatch failed", t)
                } finally {
                    try {
                        pending.finish()
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "BridgeReceiver executor rejected task", t)
            try {
                pending.finish()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private val bgExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-BridgeReceiver").apply { isDaemon = true }
        }
    }
}
