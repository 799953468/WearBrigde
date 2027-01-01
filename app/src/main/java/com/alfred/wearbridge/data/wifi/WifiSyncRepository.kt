package com.alfred.wearbridge.data.wifi

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.core.wifi.WifiConfigPayloadBuilder
import com.alfred.wearbridge.core.wifi.WifiConfigStoreParser
import com.alfred.wearbridge.core.wifi.WifiSyncPayload
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.telemetry.EventLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persisted, credential-free status of the latest Root Wi-Fi config sync attempt. */
data class WifiSyncStatus(
    val lastSyncAtMs: Long = 0L,
    val lastNetworkCount: Int = 0,
    val lastSuccess: Boolean? = null,
    val lastMessage: String = "",
)

/** Outcome returned by [WifiSyncRepository.syncSavedNetworksToWatch]. */
data class WifiSyncTriggerResult(
    val ok: Boolean,
    val networkCount: Int,
    val message: String,
)

/**
 * Root-backed repository that reads Android's `WifiConfigStore.xml`, builds Samsung's
 * `/w_module_sec_watch_setting/wificonfigsync` JSON payload, and dispatches it to the active
 * Galaxy Watch plugin via [BridgeActions.WIFI_SYNC_PUSH].
 *
 * Security invariant: passwords / PSKs / raw XML / payload JSON are NEVER written to disk or logs.
 */
class WifiSyncRepository(
    private val context: Context? = null,
    private val shell: ShellExecutor,
    private val eventLogStore: EventLogStore? = null,
    prefsOverride: SharedPreferences? = null,
    private val broadcastSender: ((String, WifiSyncPayload, Boolean) -> Boolean)? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs: SharedPreferences = prefsOverride
        ?: requireNotNull(context) { "Either context or prefsOverride must be provided" }
            .applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _status = MutableStateFlow(loadStatus())
    val status: StateFlow<WifiSyncStatus> = _status.asStateFlow()

    fun currentStatus(): WifiSyncStatus = _status.value

    /**
     * Reads saved Wi-Fi networks via Root, builds the Samsung JSON payload, and sends an explicit
     * broadcast to the watch plugin hook (`WatchWifiSyncHook`). Must run off the main thread.
     */
    fun syncSavedNetworksToWatch(force: Boolean = true): WifiSyncTriggerResult {
        val xmlResult = readWifiConfigStoreXml()
        if (!xmlResult.ok || xmlResult.text.isBlank()) {
            val message = if (xmlResult.code == -1 || xmlResult.code == -2) {
                "读取手机 Wi-Fi 配置失败：请确认已授予 Root 权限"
            } else {
                "未找到可读取的手机 Wi-Fi 配置文件（WifiConfigStore.xml）"
            }
            recordOutcome(ok = false, networkCount = 0, message = message)
            return WifiSyncTriggerResult(ok = false, networkCount = 0, message = message)
        }

        val networks = WifiConfigStoreParser.parse(xmlResult.text)
        val payload = WifiConfigPayloadBuilder.build(networks)
        if (payload == null) {
            val message = "未解析到可同步的个人 Wi-Fi 配置（跳过企业网/临时热点）"
            recordOutcome(ok = false, networkCount = 0, message = message)
            return WifiSyncTriggerResult(ok = false, networkCount = 0, message = message)
        }

        val dispatched = dispatchToWatchPlugins(payload, force)
        return if (dispatched) {
            val message = "已下发 ${payload.networkCount} 个已保存 Wi-Fi 到手表插件，等待推送"
            recordOutcome(ok = true, networkCount = payload.networkCount, message = message)
            WifiSyncTriggerResult(ok = true, networkCount = payload.networkCount, message = message)
        } else {
            val message = "下发 Wi-Fi 同步广播失败：未找到已安装的 Galaxy Watch 插件"
            recordOutcome(ok = false, networkCount = payload.networkCount, message = message)
            WifiSyncTriggerResult(ok = false, networkCount = payload.networkCount, message = message)
        }
    }

    /** Records the plugin-side delivery outcome received via [BridgeActions.WIFI_SYNC_RESULT]. */
    fun recordPluginResult(
        success: Boolean,
        networkCount: Int,
        targetCount: Int,
        detail: String?,
        timeMs: Long = nowMs(),
    ) {
        val message = detail?.takeIf { it.isNotBlank() } ?: if (success) {
            "已同步 $networkCount 个 Wi-Fi 配置到手表（目标设备 $targetCount 台）"
        } else {
            "手表 Wi-Fi 同步失败（共 $networkCount 个网络）"
        }
        saveStatus(
            WifiSyncStatus(
                lastSyncAtMs = timeMs,
                lastNetworkCount = networkCount,
                lastSuccess = success,
                lastMessage = message,
            ),
        )
    }

    private fun readWifiConfigStoreXml() = shell.exec(
        "if [ -f '$APEX_WIFI_STORE_PATH' ]; then cat '$APEX_WIFI_STORE_PATH'; " +
            "elif [ -f '$LEGACY_WIFI_STORE_PATH' ]; then cat '$LEGACY_WIFI_STORE_PATH'; " +
            "else exit 1; fi",
        timeoutSec = 15L,
    )

    private fun dispatchToWatchPlugins(payload: WifiSyncPayload, force: Boolean): Boolean {
        var sent = false
        for (pluginPkg in PackageNames.PLUGIN_PACKAGES) {
            val ok = if (broadcastSender != null) {
                broadcastSender.invoke(pluginPkg, payload, force)
            } else {
                sendExplicitBroadcast(pluginPkg, payload, force)
            }
            if (ok) sent = true
        }
        return sent
    }

    private fun sendExplicitBroadcast(
        pluginPkg: String,
        payload: WifiSyncPayload,
        force: Boolean,
    ): Boolean {
        val ctx = context?.applicationContext ?: return false
        return try {
            BridgeBroadcasts.send(
                ctx,
                Intent(BridgeActions.WIFI_SYNC_PUSH).apply {
                    setPackage(pluginPkg)
                    putExtra(BridgeActions.EXTRA_WIFI_PAYLOAD_JSON, payload.json)
                    putExtra(BridgeActions.EXTRA_WIFI_NETWORK_COUNT, payload.networkCount)
                    putExtra(BridgeActions.EXTRA_WIFI_FORCE, force)
                    putExtra(BridgeActions.EXTRA_TIME, nowMs())
                },
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun recordOutcome(ok: Boolean, networkCount: Int, message: String) {
        val now = nowMs()
        saveStatus(
            WifiSyncStatus(
                lastSyncAtMs = now,
                lastNetworkCount = networkCount,
                lastSuccess = ok,
                lastMessage = message,
            ),
        )
        eventLogStore?.add(
            message = message,
            direction = SyncDirection.PHONE_TO_WATCH,
            time = now,
        )
    }

    private fun saveStatus(next: WifiSyncStatus) {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_AT, next.lastSyncAtMs)
            .putInt(KEY_LAST_COUNT, next.lastNetworkCount)
            .putInt(
                KEY_LAST_SUCCESS,
                when (next.lastSuccess) {
                    true -> 1
                    false -> 0
                    null -> -1
                },
            )
            .putString(KEY_LAST_MESSAGE, next.lastMessage)
            .commit()
        _status.value = next
    }

    private fun loadStatus(): WifiSyncStatus = WifiSyncStatus(
        lastSyncAtMs = prefs.getLong(KEY_LAST_SYNC_AT, 0L),
        lastNetworkCount = prefs.getInt(KEY_LAST_COUNT, 0),
        lastSuccess = when (prefs.getInt(KEY_LAST_SUCCESS, -1)) {
            1 -> true
            0 -> false
            else -> null
        },
        lastMessage = prefs.getString(KEY_LAST_MESSAGE, "") ?: "",
    )

    companion object {
        const val APEX_WIFI_STORE_PATH = "/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml"
        const val LEGACY_WIFI_STORE_PATH = "/data/misc/wifi/WifiConfigStore.xml"

        private const val PREFS_NAME = "wifi_sync_status"
        private const val KEY_LAST_SYNC_AT = "last_sync_at"
        private const val KEY_LAST_COUNT = "last_count"
        private const val KEY_LAST_SUCCESS = "last_success"
        private const val KEY_LAST_MESSAGE = "last_message"
    }
}
