package com.alfred.wearbridge.presentation

import android.content.Context
import android.net.Uri

/** One-shot UI side effects collected once by the root Compose host (`WearBridgeAppRoot`). */
sealed interface AppUiEffect {
    /** Displays a transient Snackbar message (replaces ViewModel Toast calls). */
    data class ShowMessage(
        val message: String,
        val isError: Boolean = false,
    ) : AppUiEffect

    /** Launches an Android system settings or external app Intent using the Activity context. */
    data class LaunchIntent(
        val action: (Context) -> Boolean,
        val fallbackMessage: String? = null,
    ) : AppUiEffect

    /** Copies text to the system clipboard and optionally confirms via Snackbar. */
    data class CopyToClipboard(
        val label: String,
        val text: String,
    ) : AppUiEffect

    /** Opens Android's share sheet for a FileProvider-backed diagnostic or export file. */
    data class ShareFile(
        val uri: Uri,
        val mimeType: String,
        val title: String,
    ) : AppUiEffect

    /** Launches the Android Health Connect runtime permission sheet for requested write permissions. */
    data class RequestHealthConnectPermissions(
        val permissions: Set<String>,
    ) : AppUiEffect
}
