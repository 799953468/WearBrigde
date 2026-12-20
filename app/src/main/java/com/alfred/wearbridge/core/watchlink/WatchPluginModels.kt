package com.alfred.wearbridge.core.watchlink

/** Commands the phone can send to the DirtyFrag watch plugin. */
enum class WatchPluginCommand(
    val wire: String,
    val title: String,
    val description: String,
) {
    UNLOCK_SLEEP_APNEA(
        wire = "UNLOCK_SLEEP_APNEA",
        title = "解锁睡眠呼吸暂停",
        description = "先检测手表运行环境，再解锁手表端 SHM 睡眠呼吸暂停监测并补授血氧权限",
    ),
    ;

    companion object {
        fun fromWire(value: String?): WatchPluginCommand? =
            entries.firstOrNull { it.wire == value }
    }
}

/** Final result returned by the watch plugin for one command. */
data class WatchPluginResult(
    val command: WatchPluginCommand?,
    val ok: Boolean,
    val title: String,
    val summary: String,
    val text: String,
    val receivedAtMs: Long,
)

/** Live UI state of the watch plugin Data Layer link. */
data class WatchPluginUiState(
    val connected: Boolean = false,
    val model: String = "",
    val sdk: Int = 0,
    val appVersion: String = "",
    val appVersionCode: Int = 0,
    val executing: Boolean = false,
    val isRefreshing: Boolean = false,
    val activeCommand: WatchPluginCommand? = null,
    val activeCommandId: String? = null,
    val statusText: String = "等待手表端打开 DirtyFrag 插件…",
    val progressLines: List<String> = emptyList(),
    val lastResult: WatchPluginResult? = null,
    val securityError: String? = null,
    val verifiedCertFingerprint: String = "",
)
