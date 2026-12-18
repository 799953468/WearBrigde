package com.alfred.wearbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import java.util.concurrent.Executors

/**
 * Receives explicit broadcasts from hooked processes: fallback DND path, events, health dumps,
 * watch telemetry, live-update bridge feedback, camera commands, and voice recorder transfers.
 */
class BridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val processor = WearBridgeApp.from(context).bridgeEventProcessor
        when (intent.action) {
            HealthBridgeContract.ACTION_HEALTH_DUMP_READY -> processor.onHealthDumpReady(intent)
            MediaBridgeContract.ACTION_CAMERA_COMMAND -> runAsync {
                processor.onCameraCommand(intent)
            }
            MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED -> runAsync {
                processor.onRecorderFileReceived(intent)
            }
            else -> processor.onReceive(context, intent)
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
