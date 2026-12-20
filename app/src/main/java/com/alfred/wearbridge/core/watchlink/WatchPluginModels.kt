package com.alfred.wearbridge.core.watchlink

/** Commands the phone can send to the DirtyFrag watch plugin. */
enum class WatchPluginCommand(
    val wire: String,
    val title: String,
    val description: String,
) {
    CHECK("CHECK", "漏洞检测", "检测 CVE-2026-43284 内核补丁指纹与攻击面"),
    EXPLOIT_PROBE("EXPLOIT_PROBE", "利用尝试", "按利用链做无副作用的特权/接口探测"),
    ROOT("ROOT", "一键 Root", "仅为手表插件进程提权获取 root 权限（uid=0），不修改其他组件"),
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
