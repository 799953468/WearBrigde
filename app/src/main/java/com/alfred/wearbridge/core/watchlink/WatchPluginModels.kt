package com.alfred.wearbridge.core.watchlink

import java.io.File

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
    FOTA_GUARD(
        wire = "FOTA_GUARD",
        title = "OTA 更新保护",
        description = "一键冻结或恢复手表端系统更新组件，避免安全补丁封堵提权能力",
    ),
    NATIVE_APPS(
        wire = "NATIVE_APPS",
        title = "原生隐藏应用",
        description = "启用或恢复被禁用的相机控制器、人像表盘、三星生活助手、原生短信与 YouTube Music 磁贴",
    ),
    SILENT_INSTALL_APK(
        wire = "SILENT_INSTALL_APK",
        title = "安装应用包",
        description = "优先通过局域网/蓝牙直连传输 .apk / .apkm / .apks / .xapk，并在手表端调用系统安装器安装",
    ),
    PACKAGE_MANAGE(
        wire = "PACKAGE_MANAGE",
        title = "应用管理与精简",
        description = "一键精简/恢复诊断遥测预装，或按包名冻结、启用、卸载手表应用",
    ),
    SHM_TOOLKIT(
        wire = "SHM_TOOLKIT",
        title = "SHM 深度解锁",
        description = "通过 SHM KeyStore 解锁 IHRN 不规则心律、BP/ECG 就绪标记、28 天血压校准续期与年龄限制",
    ),
    SHEALTH_LABS(
        wire = "SHEALTH_LABS",
        title = "三星健康与日常解锁",
        description = "解锁三星健康实验室开关、国行隐藏组件（药物追踪、铁人三项、GPX 路线、冥想、Together）与日常程序卡片",
    ),
    SYSTEM_TWEAKS(
        wire = "SYSTEM_TWEAKS",
        title = "系统参数与硬件调优",
        description = "屏幕峰值亮度、手套/湿手触控、12 通道震感、跌倒警报器、跨端剪贴板、强响铃找表与冷重启一键重放",
    ),
    MODE_CONTROL(
        wire = "MODE_CONTROL",
        title = "手表模式直控",
        description = "直接读写手表睡眠模式、影院模式、勿扰、省电、水中锁定与飞行模式",
    ),
    DIAGNOSTICS(
        wire = "DIAGNOSTICS",
        title = "诊断与权限工具",
        description = "免电脑抓取手表快照/Logcat，一键授予第三方手表应用敏感权限与通知监听",
    ),
    CSC_SPOOF(
        wire = "CSC_SPOOF",
        title = "运行时地区伪装",
        description = "仅在内存中原地替换 ro.csc 销售代码与国家码，不改 EFS、重启自动复原",
    ),
    GMS_UNLOCK(
        wire = "GMS_UNLOCK",
        title = "GMS 国行解锁",
        description = "去除 cn.google / wear_le / services_updater 国行特性、联动 OMC/钱包 Pro 解锁、扩展组件与 NLP 定位源切换",
    ),
    OMC_UNLOCK(
        wire = "OMC_UNLOCK",
        title = "OMC 与系统特性解锁",
        description = "仅在内存覆写 cscfeature.xml、放行特权版 Google Wallet 与 7 套三星官方字体，并配置原生 RRO 覆盖（仅 AZL2）",
    ),
    POWER_OPTIMIZE(
        wire = "POWER_OPTIMIZE",
        title = "省电与后台压制",
        description = "耗电体检、Deep Doze 与冻结器调优、单包与批量后台压制及分级精简",
    ),
    BATTERY_CTRL(
        wire = "BATTERY_CTRL",
        title = "电池保护与旁路供电",
        description = "读取真实电池循环与健康度 (ASOC)、自定义 60%~100% 充电保护上限、无线底座旁路直供与长期存放模式",
    ),
    BT_AUDIO_TUNE(
        wire = "BT_AUDIO_TUNE",
        title = "蓝牙高清音频调优",
        description = "放开高通芯片被屏蔽的 LDAC / aptX HD / aptX / LHDC v5 高清蓝牙编码、并发设备上限与实验性 LE Audio（仅 AZL2）",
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

/**
 * Optional lifecycle observer for APK transfers driven through the authenticated watch plugin
 * (`WatchPluginCommand.SILENT_INSTALL_APK`).
 */
interface WatchPluginApkPushCallbacks {
    /** Called when channel streaming begins or reports upload progress (`0f..1f`, or `null` if unknown). */
    fun onUploadProgress(progress: Float?, fileName: String) {}

    /**
     * Called when upload transport, progress, or speed updates.
     * Defaults to delegating to [onUploadProgress] for backward compatibility.
     */
    fun onUploadStatus(
        progress: Float?,
        fileName: String,
        transport: String,
        bytesPerSecond: Long = 0L,
    ) {
        onUploadProgress(progress, fileName)
    }

    /** Called once the APK stream completes and the watch plugin accepts the signed install command. */
    fun onInstallStarted(commandId: String, fileName: String) {}

    /** Called for each authenticated progress line reported by the watch during installation. */
    fun onInstallProgress(line: String) {}

    /** Guaranteed-once terminal callback when installation completes, fails, or the link drops. */
    fun onFinished(ok: Boolean, title: String, summary: String, detail: String) {}
}

/**
 * Optional lifecycle observer for Watch -> Phone log ZIP export transfers driven through
 * `WatchPluginCommand.DIAGNOSTICS` (`action = "export_logs_zip"`).
 */
interface WatchPluginLogExportCallbacks {
    /** Called for each authenticated progress line reported by the watch while collecting/streaming logs. */
    fun onProgress(line: String) {}

    /**
     * Guaranteed-once terminal callback when the watch log ZIP finishes SHA-256 verification,
     * fails, or the WatchLink session drops.
     */
    fun onFinished(
        ok: Boolean,
        title: String,
        summary: String,
        detail: String,
        zipFile: File? = null,
        fileName: String = "",
        sizeBytes: Long = 0L,
        sha256: String = "",
        entryCount: Int = 0,
        privileged: Boolean = false,
    ) {}
}

/** Live UI state of the watch plugin Data Layer link. */
data class WatchPluginUiState(
    val connected: Boolean = false,
    val model: String = "",
    val sdk: Int = 0,
    val appVersion: String = "",
    val appVersionCode: Int = 0,
    val remoteProto: Int = 0,
    val buildDisplay: String = "",
    val fingerprint: String = "",
    val androidRelease: String = "",
    val securityPatch: String = "",
    val kernelRelease: String = "",
    val reportedTargetProfile: String = "",
    val deviceMetaVerified: Boolean = false,
    val executing: Boolean = false,
    val isRefreshing: Boolean = false,
    val activeCommand: WatchPluginCommand? = null,
    val activeCommandId: String? = null,
    val statusText: String = "等待手表端打开插件…",
    val progressLines: List<String> = emptyList(),
    val lastResult: WatchPluginResult? = null,
    val securityError: String? = null,
    val verifiedCertFingerprint: String = "",
    val silentApkUploading: Boolean = false,
    val silentApkUploadProgress: Float? = null,
    val silentApkFileName: String = "",
)
