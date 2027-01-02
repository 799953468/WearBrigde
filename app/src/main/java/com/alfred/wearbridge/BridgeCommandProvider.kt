package com.alfred.wearbridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Messenger
import android.os.Process
import android.util.Log
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeSenderValidator
import com.alfred.wearbridge.core.ipc.SenderValidationResult

/**
 * Synchronous Binder IPC entrypoint for latency-sensitive watch commands (currently Watch Camera
 * Controller).
 *
 * Unlike explicit broadcasts, `ContentResolver.call()` executes over a synchronous Binder
 * transaction, which immediately thaws frozen background processes on aggressive OEM freezers
 * (such as HyperOS `Greezer` / `BroadcastQueue: Greezer Denial`) and lets WearBridge return
 * immediate state replies in the same call without a round-trip through `BroadcastQueue`.
 *
 * Caller identity is strictly verified on every call via [Binder.getCallingUid] and
 * [getCallingPackage] through [BridgeSenderValidator]. All table CRUD operations are disabled.
 */
class BridgeCommandProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        return when (method) {
            MediaBridgeContract.METHOD_CAMERA_COMMAND -> handleCameraCommandCall(method, extras)
            MediaBridgeContract.METHOD_CAMERA_PREVIEW_STOPPED -> handleCameraPreviewStoppedCall(method, extras)
            else -> null
        }
    }

    private fun handleCameraCommandCall(method: String, extras: Bundle?): Bundle? {
        val appContext = context?.applicationContext ?: return null
        val callerUid = Binder.getCallingUid()
        val callerPkg = callingPackage
        val allowedPackages = BridgeSenderValidator.allowedPackagesForBridgeAction(
            MediaBridgeContract.ACTION_CAMERA_COMMAND,
        )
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
            Log.w(PackageNames.LOG_TAG, "BridgeCommandProvider rejected $method: ${verdict.reason}")
            return null
        }

        val command = extras?.getString(MediaBridgeContract.EXTRA_COMMAND)?.trim().orEmpty()
        if (command.isEmpty()) {
            return Bundle().apply {
                putBoolean(MediaBridgeContract.EXTRA_HANDLED, false)
            }
        }
        val value = extras?.getString(MediaBridgeContract.EXTRA_VALUE).orEmpty()
        val rawPluginPkg = extras?.getString(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE)?.trim().orEmpty()
        val pluginPackage = if (rawPluginPkg.isNotEmpty()) {
            rawPluginPkg
        } else if (callerPkg != null && PackageNames.isWatchPlugin(callerPkg)) {
            callerPkg
        } else {
            PackageNames.PLUGIN
        }
        val watchBtMac = extras?.getString(MediaBridgeContract.EXTRA_WATCH_BT_MAC)
        val watchAppVersion = extras?.getString(MediaBridgeContract.EXTRA_WATCH_APP_VERSION)
        val watchMirroringType = extras?.getString(MediaBridgeContract.EXTRA_WATCH_MIRRORING_TYPE)
        val replyMessenger = extras?.getParcelable(
            MediaBridgeContract.EXTRA_REPLY_MESSENGER,
            Messenger::class.java,
        )

        val processor = WearBridgeApp.from(appContext).bridgeEventProcessor
        val result = processor.onCameraCommandFromProvider(
            command = command,
            value = value,
            pluginPackage = pluginPackage,
            watchBtMac = watchBtMac,
            watchAppVersion = watchAppVersion,
            watchMirroringType = watchMirroringType,
            replyMessenger = replyMessenger,
        )

        val replyCommands = ArrayList<String>(result.replies.size)
        val replyValues = ArrayList<String>(result.replies.size)
        for ((replyCmd, replyVal) in result.replies) {
            replyCommands.add(replyCmd)
            replyValues.add(replyVal)
        }

        return Bundle().apply {
            putBoolean(MediaBridgeContract.EXTRA_HANDLED, result.handled)
            putStringArrayList(MediaBridgeContract.EXTRA_REPLY_COMMANDS, replyCommands)
            putStringArrayList(MediaBridgeContract.EXTRA_REPLY_VALUES, replyValues)
        }
    }

    private fun handleCameraPreviewStoppedCall(method: String, extras: Bundle?): Bundle? {
        val appContext = context?.applicationContext ?: return null
        val callerUid = Binder.getCallingUid()
        val callerPkg = callingPackage
        val verdict = BridgeSenderValidator.validate(
            sentFromUid = callerUid,
            sentFromPackage = callerPkg,
            allowedPackages = emptySet(),
            resolvePackageUid = { null },
            selfUid = Process.myUid(),
            allowSelf = true,
            allowPrivilegedShell = true,
        )
        if (verdict is SenderValidationResult.Rejected) {
            Log.w(PackageNames.LOG_TAG, "BridgeCommandProvider rejected $method: ${verdict.reason}")
            return null
        }

        val sessionGen = extras?.getLong(MediaBridgeContract.EXTRA_SESSION_GEN, 0L) ?: 0L
        val pluginPackage = extras?.getString(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE)?.trim()
        val reason = extras?.getString(MediaBridgeContract.EXTRA_STOP_REASON)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: MediaBridgeContract.REASON_CAMERA_BACKGROUNDED

        val processor = WearBridgeApp.from(appContext).bridgeEventProcessor
        val handled = processor.onCameraPreviewStoppedFromProvider(
            sessionGeneration = sessionGen,
            pluginPackage = pluginPackage,
            reason = reason,
        )
        return Bundle().apply {
            putBoolean(MediaBridgeContract.EXTRA_HANDLED, handled)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        return null
    }

    override fun getType(uri: Uri): String? {
        return null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        return null
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        return 0
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        return 0
    }
}
