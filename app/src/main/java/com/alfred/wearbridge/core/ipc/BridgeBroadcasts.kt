package com.alfred.wearbridge.core.ipc

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Sends cross-process WearBridge IPC broadcasts with Android 14+ sender identity sharing enabled
 * ([BroadcastOptions.setShareIdentityEnabled]).
 *
 * On Android 14+ (`minSdk = 34`), calling `Context.sendBroadcast(intent)` without
 * `BroadcastOptions.setShareIdentityEnabled(true)` causes the framework to deliver
 * `Process.INVALID_UID (-1)` and `null` to `BroadcastReceiver.getSentFromUid()` /
 * `getSentFromPackage()`, which makes [BridgeSenderValidator] and `CompatReportValidator` reject
 * legitimate WearBridge IPC broadcasts.
 */
object BridgeBroadcasts {

    /**
     * Creates an Android 14+ [BroadcastOptions] bundle opting in to share sender UID and package,
     * and disabling broadcast deferral so interactive IPC is delivered promptly.
     */
    fun shareIdentityOptions(): Bundle {
        return BroadcastOptions.makeBasic()
            .setShareIdentityEnabled(true)
            .setDeferralPolicy(BroadcastOptions.DEFERRAL_POLICY_NONE)
            .toBundle()
    }

    /** Sends [intent] with Android 14+ sender identity sharing enabled. */
    fun send(
        context: Context,
        intent: Intent,
        receiverPermission: String? = null,
        foreground: Boolean = false,
    ) {
        if (foreground) {
            intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        context.sendBroadcast(intent, receiverPermission, shareIdentityOptions())
    }
}
