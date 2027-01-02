package com.alfred.wearbridge.data.diagnostics

import android.content.Context
import android.net.Uri
import android.os.Build
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.apk.WatchApkPushStatus
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.diagnostics.LogRedactor
import com.alfred.wearbridge.core.diagnostics.LogZipArtifact
import com.alfred.wearbridge.core.diagnostics.LogZipEntryMeta
import com.alfred.wearbridge.core.diagnostics.LogZipWriter
import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.EffectiveConfig
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilityPolicy
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.data.compat.AppAdaptationUiState
import com.alfred.wearbridge.data.compat.CompatDiagnosticEnv
import com.alfred.wearbridge.data.compat.CompatRepository
import com.alfred.wearbridge.data.compat.DiagnosticDumpBuilder
import com.alfred.wearbridge.data.compat.TargetPackageCatalog
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.environment.CheckReport
import com.alfred.wearbridge.data.health.HealthBridgeState
import com.alfred.wearbridge.data.keepalive.KeepAliveState
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.telemetry.EventRecord
import com.alfred.wearbridge.data.telemetry.SyncStatus
import com.alfred.wearbridge.data.wifi.WifiSyncStatus
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** Complete non-PII runtime state snapshot passed into [PhoneLogCollector.collect]. */
data class PhoneLogSnapshot(
    val checkReport: CheckReport,
    val capabilities: DeviceCapabilities,
    val config: SyncConfig,
    val syncStatus: SyncStatus,
    val watchTelemetry: WatchTelemetryState,
    val keepAlive: KeepAliveState,
    val healthBridge: HealthBridgeState,
    val wifiSync: WifiSyncStatus,
    val watchApkStatus: WatchApkPushStatus,
    val watchPlugin: WatchPluginUiState,
    val events: List<EventRecord>,
    val adaptationState: AppAdaptationUiState?,
)

/** Verified watch log ZIP to merge into the unified phone+watch diagnostic bundle. */
data class WatchZipAttachment(
    val file: File,
    val fileName: String,
    val privileged: Boolean,
    val note: String = "",
)

/**
 * Unified diagnostic collector orchestrated by the phone plugin.
 *
 * Gathers comprehensive, privacy-redacted phone diagnostics (app & system logcat, crash & events
 * buffers, LSPosed module & verbose logs, Root/Magisk/KSU/Zygisk environment, DND/Doze/AppOps/
 * process/freezer/Bluetooth/WearableService state, health bridge non-PII staging metadata,
 * recent ANR/tombstone index, DexKit compat/adaptation diagnostics, config/state snapshot, and
 * sync events) together with the watch plugin's verified log ZIP (under `watch/`) into a single `.zip`.
 */
class PhoneLogCollector(
    context: Context,
    private val shell: ShellExecutor,
    private val compatRepository: CompatRepository,
    private val packageCatalog: TargetPackageCatalog,
) {
    private val appContext: Context = context.applicationContext

    fun exportOutputDir(): File {
        return File(appContext.cacheDir, LOG_EXPORTS_SUBDIR).apply {
            if (!exists()) {
                mkdirs()
            }
        }
    }

    /** Blocking; call from `Dispatchers.IO`. */
    fun collect(
        snapshot: PhoneLogSnapshot,
        watchAttachment: WatchZipAttachment? = null,
        watchAttachmentWarning: String? = null,
        generatedAtMs: Long = System.currentTimeMillis(),
        onStage: (String) -> Unit = {},
    ): LogZipArtifact {
        val ts = FILE_TS_FORMATTER.format(Instant.ofEpochMilli(generatedAtMs))
        val validWatchAttachment = watchAttachment?.takeIf { it.file.isFile }
        val hasWatch = validWatchAttachment != null
        val fileName = "wearbridge_diag_bundle_$ts.zip"
        val rootGranted = snapshot.checkReport[CheckItem.ROOT] == true || shell.isGranted()

        val diagEnv = CompatDiagnosticEnv(
            moduleVersionName = BuildConfig.VERSION_NAME,
            moduleVersionCode = BuildConfig.VERSION_CODE,
            xposedApiVersion = ModuleStatus.apiVersion(),
            androidSdkInt = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
            specRevision = WearBridgeHookCatalog.specRevision,
            romProfile = snapshot.capabilities.profile,
        )

        LogZipWriter(
            outputDir = exportOutputDir(),
            fileName = fileName,
            prunePrefix = "wearbridge_diag_bundle_",
        ).use { writer ->
            // 1. Environment, capabilities & detailed inspected package matrix
            onStage("正在收集手机环境与软件版本矩阵…")
            writer.addTextEntry(
                entryName = "phone/environment.txt",
                content = buildEnvironmentText(snapshot, rootGranted),
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = true,
            )

            // 2. Full non-PII config, EffectiveConfig, telemetry, keep-alive, health, apk, wifi & sync state
            onStage("正在导出配置与模块状态快照…")
            writer.addTextEntry(
                entryName = "phone/config_and_state.json",
                content = buildConfigAndStateJson(snapshot, rootGranted),
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = true,
            )

            // 3. Compatibility & software adaptation diagnostics (JSON + Markdown)
            onStage("正在生成 Hook 兼容性与适配报告…")
            val compatBundle = DiagnosticDumpBuilder.build(
                env = diagEnv,
                state = compatRepository.state.value,
                manifests = compatRepository.allManifests(),
                filterPackageName = null,
                generatedAtMs = generatedAtMs,
                adaptationState = snapshot.adaptationState,
            )
            writer.addTextEntry(
                entryName = "phone/compat_diagnostics.json",
                content = compatBundle.json,
                maxBytes = MAX_LARGE_ENTRY_BYTES,
                redact = false,
            )
            writer.addTextEntry(
                entryName = "phone/compat_diagnostics.md",
                content = compatBundle.markdownSummary,
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = false,
            )

            // 4. Sync event timeline
            onStage("正在打包同步事件时间线…")
            writer.addTextEntry(
                entryName = "phone/events.txt",
                content = buildEventsText(snapshot.events),
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = true,
            )
            writer.addTextEntry(
                entryName = "phone/events.json",
                content = buildEventsJson(snapshot.events),
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = true,
            )

            // 5. WatchLink live terminal & last result buffer
            writer.addTextEntry(
                entryName = "phone/watch_plugin_terminal.txt",
                content = buildWatchPluginTerminalText(snapshot.watchPlugin),
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = true,
            )

            // 6. Own-process logcat (works even without Root)
            onStage("正在抓取本应用 Logcat…")
            val appLogcat = runLocalCommand(
                listOf("/system/bin/logcat", "-d", "-v", "threadtime", "-t", "4000"),
                timeoutSec = 15L,
            )
            writer.addTextEntry(
                entryName = "phone/logcat_app.txt",
                content = appLogcat.second.ifBlank { "(empty output, exitCode=${appLogcat.first})\n" },
                maxBytes = MAX_APP_LOGCAT_BYTES,
                redact = true,
                status = if (appLogcat.first == 0) "ok" else "error",
                note = if (appLogcat.first == 0) "" else "exitCode=${appLogcat.first}",
            )

            // 7. Root-backed deep phone diagnostics
            if (rootGranted) {
                onStage("正在抓取系统关联 Logcat…")
                val sysLogcatRes = shell.exec(
                    "logcat -d -b main,system -v threadtime -t 15000 2>&1 || true",
                    timeoutSec = 25L,
                )
                val filteredSysLogcat = filterRelevantLogLines(sysLogcatRes.text)
                writer.addTextEntry(
                    entryName = "phone/logcat_wearbridge_system.txt",
                    content = filteredSysLogcat.ifBlank { "(no matching lines; exitCode=${sysLogcatRes.code})\n" },
                    maxBytes = MAX_SYSTEM_LOGCAT_BYTES,
                    redact = true,
                    status = if (sysLogcatRes.ok) "ok" else "partial",
                )

                onStage("正在抓取崩溃与系统事件日志…")
                val crashRes = shell.exec(
                    "logcat -d -b crash -v threadtime -t 2000 2>&1 || true",
                    timeoutSec = 15L,
                )
                writer.addTextEntry(
                    entryName = "phone/logcat_crash.txt",
                    content = crashRes.text.ifBlank { "(empty crash buffer)\n" },
                    maxBytes = MAX_CRASH_LOGCAT_BYTES,
                    redact = true,
                    status = if (crashRes.ok) "ok" else "partial",
                )

                val eventsRes = shell.exec(
                    "logcat -d -b events -v threadtime -t 2000 2>&1 || true",
                    timeoutSec = 15L,
                )
                val filteredEvents = filterRelevantEventLines(eventsRes.text)
                writer.addTextEntry(
                    entryName = "phone/logcat_events_relevant.txt",
                    content = filteredEvents.ifBlank { "(no matching event lines)\n" },
                    maxBytes = MAX_EVENTS_LOGCAT_BYTES,
                    redact = true,
                    status = if (eventsRes.ok) "ok" else "partial",
                )

                onStage("正在采集 LSPosed 模块与框架日志…")
                val lspModules = collectLsposedModuleLogs()
                writer.addTextEntry(
                    entryName = "phone/lsposed_modules_wearbridge.log",
                    content = lspModules.first,
                    maxBytes = MAX_LSPOSED_MODULE_BYTES,
                    redact = true,
                    status = lspModules.second,
                    note = lspModules.third,
                )

                val lspVerbose = collectLsposedVerboseLogs()
                writer.addTextEntry(
                    entryName = "phone/lsposed_verbose_wearbridge.log",
                    content = lspVerbose.first,
                    maxBytes = MAX_LSPOSED_VERBOSE_BYTES,
                    redact = true,
                    status = lspVerbose.second,
                    note = lspVerbose.third,
                )

                val lspRootEnv = collectLsposedAndRootEnv()
                writer.addTextEntry(
                    entryName = "phone/lsposed_and_root_env.txt",
                    content = lspRootEnv,
                    maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                    redact = true,
                )

                onStage("正在采集 DND、保活、蓝牙与 Data Layer 状态…")
                val runtimeState = collectSystemRuntimeState(snapshot.checkReport.pluginPackage)
                writer.addTextEntry(
                    entryName = "phone/system_runtime_state.txt",
                    content = runtimeState,
                    maxBytes = MAX_LARGE_ENTRY_BYTES,
                    redact = true,
                )

                onStage("正在采集健康桥接与崩溃索引元信息…")
                val healthBridgeDiag = collectHealthBridgeStagingMeta()
                writer.addTextEntry(
                    entryName = "phone/health_bridge_diag.txt",
                    content = healthBridgeDiag,
                    maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                    redact = true,
                )

                val anrCrashIndex = collectRecentAnrAndTombstoneIndex()
                writer.addTextEntry(
                    entryName = "phone/anr_and_crash_index.txt",
                    content = anrCrashIndex,
                    maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                    redact = true,
                )

                onStage("正在采集脱敏系统属性…")
                val safeProps = collectSafePhoneProps()
                writer.addTextEntry(
                    entryName = "phone/phone_props_safe.txt",
                    content = safeProps,
                    maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                    redact = false,
                )
            } else {
                writer.addTextEntry(
                    entryName = "phone/root_logs_note.txt",
                    content = "当前未授予 Root 权限，已跳过手机端系统 Logcat、崩溃日志、LSPosed 日志、保活/DND/蓝牙诊断与 ANR 索引。\n" +
                        "授予 Root 后重新导出即可自动包含全部深度诊断信息。\n",
                    maxBytes = 4096,
                    redact = false,
                    status = "skipped",
                    note = "root_not_granted",
                )
            }

            // 8. Merge verified watch log ZIP under `watch/`, or record why watch logs were unavailable
            if (validWatchAttachment != null) {
                onStage("正在合并手表端诊断日志…")
                try {
                    writer.mergeZipUnderPrefix(
                        sourceZip = validWatchAttachment.file,
                        prefix = "watch",
                    )
                } catch (t: Throwable) {
                    writer.addTextEntry(
                        entryName = "watch/merge_error.txt",
                        content = "合并手表日志失败：${t.javaClass.simpleName}: ${t.message}\n",
                        maxBytes = 8192,
                        redact = true,
                        status = "error",
                    )
                }
            } else {
                val reason = watchAttachmentWarning?.takeIf { it.isNotBlank() }
                    ?: "手表端插件未连接，本次仅包含手机端诊断日志。"
                writer.addTextEntry(
                    entryName = "watch/watch_unavailable.txt",
                    content = buildString {
                        appendLine("未能同步采集手表端日志：$reason")
                        appendLine("watchPluginConnected=${snapshot.watchPlugin.connected}")
                        appendLine("watchModel=${snapshot.watchPlugin.model}")
                        appendLine("watchBuildDisplay=${snapshot.watchPlugin.buildDisplay}")
                        appendLine("watchSecurityPatch=${snapshot.watchPlugin.securityPatch}")
                        appendLine("watchTargetSupport=${WatchPluginCapabilityPolicy.resolveSupport(snapshot.watchPlugin).name}")
                        appendLine("watchAppVersion=${snapshot.watchPlugin.appVersion} (${snapshot.watchPlugin.appVersionCode})")
                        appendLine("watchStatus=${snapshot.watchPlugin.statusText}")
                        if (!snapshot.watchPlugin.securityError.isNullOrBlank()) {
                            appendLine("watchSecurityError=${snapshot.watchPlugin.securityError}")
                        }
                    },
                    maxBytes = 8192,
                    redact = true,
                    status = "skipped",
                    note = "watch_unavailable",
                )
            }

            // 9. Top-level summary & structured manifest written last
            val summaryMd = buildSummaryMarkdown(
                generatedAtMs = generatedAtMs,
                snapshot = snapshot,
                rootGranted = rootGranted,
                watchAttachment = if (hasWatch) watchAttachment else null,
                watchAttachmentWarning = watchAttachmentWarning,
                entries = writer.entriesSnapshot(),
            )
            writer.addTextEntry(
                entryName = "summary.md",
                content = summaryMd,
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = true,
            )

            val manifestJson = LogZipWriter.buildManifestJson(
                schemaVersion = SCHEMA_VERSION,
                bundleType = if (hasWatch) "unified_phone_and_watch" else "unified_phone_only",
                generatedAtMs = generatedAtMs,
                metadata = linkedMapOf(
                    "moduleVersionName" to BuildConfig.VERSION_NAME,
                    "moduleVersionCode" to BuildConfig.VERSION_CODE,
                    "buildType" to BuildConfig.BUILD_TYPE,
                    "androidRelease" to Build.VERSION.RELEASE,
                    "androidSdkInt" to Build.VERSION.SDK_INT,
                    "securityPatch" to Build.VERSION.SECURITY_PATCH,
                    "deviceModel" to "${Build.MANUFACTURER} ${Build.MODEL}",
                    "romFamily" to snapshot.capabilities.profile.romFamily.name,
                    "romProfile" to snapshot.capabilities.profile.displayLabel,
                    "moduleActive" to ModuleStatus.isActive(),
                    "xposedApiVersion" to ModuleStatus.apiVersion(),
                    "rootGranted" to rootGranted,
                    "watchConnected" to snapshot.watchPlugin.connected,
                    "watchModel" to snapshot.watchPlugin.model,
                    "watchSdk" to snapshot.watchPlugin.sdk,
                    "watchBuildDisplay" to snapshot.watchPlugin.buildDisplay,
                    "watchSecurityPatch" to snapshot.watchPlugin.securityPatch,
                    "watchTargetSupport" to WatchPluginCapabilityPolicy.resolveSupport(snapshot.watchPlugin).name,
                    "watchDeviceMetaVerified" to snapshot.watchPlugin.deviceMetaVerified,
                    "watchAppVersion" to snapshot.watchPlugin.appVersion,
                    "watchAppVersionCode" to snapshot.watchPlugin.appVersionCode,
                    "includesWatchLogs" to hasWatch,
                    "watchLogsPrivileged" to (validWatchAttachment?.privileged == true),
                ),
                entries = writer.entriesSnapshot(),
            )
            writer.addTextEntry(
                entryName = "manifest.json",
                content = manifestJson,
                maxBytes = MAX_MEDIUM_ENTRY_BYTES,
                redact = false,
            )

            onStage("正在完成统一日志压缩包校验…")
            return writer.finish()
        }
    }

    /** Copies a local [zipFile] into a user-selected Storage Access Framework document [targetUri]. */
    fun copyZipToUri(zipFile: File, targetUri: Uri) {
        val outputStream = appContext.contentResolver.openOutputStream(targetUri)
            ?: throw IllegalStateException("无法写入所选目标文件")
        BufferedInputStream(FileInputStream(zipFile), 64 * 1024).use { input ->
            BufferedOutputStream(outputStream, 64 * 1024).use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) {
                        break
                    }
                    if (read == 0) {
                        continue
                    }
                    output.write(buf, 0, read)
                }
                output.flush()
            }
        }
    }

    private fun collectLsposedModuleLogs(): Triple<String, String, String> {
        val script = buildString {
            append("FOUND=0\n")
            append("for dir in /data/adb/lspd/log /data/adb/lspd/log.old; do\n")
            append("  [ -d \"\$dir\" ] || continue\n")
            append("  for f in \$(ls -t \"\$dir\"/modules_*.log 2>/dev/null | head -n 3); do\n")
            append("    [ -f \"\$f\" ] || continue\n")
            append("    FOUND=1\n")
            append("    echo \"=== \$f ===\"\n")
            append("    tail -c 3145728 \"\$f\" 2>/dev/null || true\n")
            append("  done\n")
            append("done\n")
            append("if [ \"\$FOUND\" -eq 0 ]; then echo '__NO_LSPOSED_LOG__'; fi\n")
        }
        val res = shell.exec(script, timeoutSec = 20L)
        if (!res.ok && res.text.isBlank()) {
            return Triple("读取 LSPosed 模块日志失败 (code=${res.code})\n", "error", "exitCode=${res.code}")
        }
        if (res.text.trim() == "__NO_LSPOSED_LOG__") {
            return Triple("未在 /data/adb/lspd/log 或 log.old 中发现 modules_*.log 文件。\n", "skipped", "not_found")
        }
        val filtered = filterLsposedModuleLines(res.text)
        return if (filtered.isBlank()) {
            Triple("已扫描 LSPosed 模块日志，但未发现包含 WearBridge 或相关作用域包名的记录。\n", "ok", "no_wearbridge_matches")
        } else {
            Triple(filtered, "ok", "")
        }
    }

    private fun collectLsposedVerboseLogs(): Triple<String, String, String> {
        val script = buildString {
            append("FOUND=0\n")
            append("for dir in /data/adb/lspd/log /data/adb/lspd/log.old; do\n")
            append("  [ -d \"\$dir\" ] || continue\n")
            append("  for f in \$(ls -t \"\$dir\"/verbose_*.log 2>/dev/null | head -n 2); do\n")
            append("    [ -f \"\$f\" ] || continue\n")
            append("    FOUND=1\n")
            append("    echo \"=== \$f ===\"\n")
            append("    tail -c 1572864 \"\$f\" 2>/dev/null || true\n")
            append("  done\n")
            append("done\n")
            append("if [ \"\$FOUND\" -eq 0 ]; then echo '__NO_LSPOSED_VERBOSE__'; fi\n")
        }
        val res = shell.exec(script, timeoutSec = 15L)
        if (!res.ok && res.text.isBlank()) {
            return Triple("读取 LSPosed 详细日志失败 (code=${res.code})\n", "error", "exitCode=${res.code}")
        }
        if (res.text.trim() == "__NO_LSPOSED_VERBOSE__") {
            return Triple("未发现 /data/adb/lspd/log/verbose_*.log 文件。\n", "skipped", "not_found")
        }
        val filtered = filterLsposedVerboseLines(res.text)
        return Triple(
            filtered.ifBlank { "(未在 verbose 日志尾部匹配到相关记录)\n" },
            "ok",
            "",
        )
    }

    private fun collectLsposedAndRootEnv(): String {
        val script = buildString {
            append("echo '=== Kernel & Root ==='\n")
            append("uname -a 2>/dev/null || true\n")
            append("uptime 2>/dev/null || true\n")
            append("echo \"selinux=\$(getenforce 2>/dev/null || echo unknown)\"\n")
            append("echo \"su=\$(su -v 2>/dev/null || id)\"\n")
            append("echo ''\n")
            append("echo '=== /data/adb/modules (names & module.prop summary) ==='\n")
            append("for d in /data/adb/modules/*; do\n")
            append("  [ -d \"\$d\" ] || continue\n")
            append("  disabled=''; [ -f \"\$d/disable\" ] && disabled=' [DISABLED]'\n")
            append("  id=\$(grep -m1 '^id=' \"\$d/module.prop\" 2>/dev/null | cut -d= -f2-)\n")
            append("  ver=\$(grep -m1 '^version=' \"\$d/module.prop\" 2>/dev/null | cut -d= -f2-)\n")
            append("  name=\$(grep -m1 '^name=' \"\$d/module.prop\" 2>/dev/null | cut -d= -f2-)\n")
            append("  echo \"\${d##*/} | id=\$id | name=\$name | ver=\$ver\$disabled\"\n")
            append("done\n")
            append("echo ''\n")
            append("echo '=== /data/adb/lspd/log listing ==='\n")
            append("ls -la /data/adb/lspd/log /data/adb/lspd/log.old 2>/dev/null || echo '(not found)'\n")
            append("echo ''\n")
            append("echo '=== LSPosed / Zygisk Processes ==='\n")
            append("ps -A -o PID,PPID,UID,USER,NAME 2>/dev/null | grep -iE 'lspd|zygisk|magisk|ksu|apatch' || true\n")
        }
        val res = shell.exec(script, timeoutSec = 15L)
        return res.text.ifBlank { "(unavailable, code=${res.code})\n" }
    }

    private fun collectSystemRuntimeState(activePluginPkg: String): String {
        val pkgsToInspect = listOf(
            PackageNames.MODULE,
            activePluginPkg,
            PackageNames.WEARABLE,
            PackageNames.SAMSUNG_ACCESSORY,
            PackageNames.SHEALTH,
            PackageNames.SHM,
            PackageNames.MI_HEALTH,
            PackageNames.DESKCLOCK,
        ).distinct()
        val pkgListArg = pkgsToInspect.joinToString(" ")
        val script = buildString {
            append("echo '=== DND & Notification Access ==='\n")
            append("echo \"zen_mode=\$(settings get global zen_mode 2>/dev/null || echo unknown)\"\n")
            append("echo \"policy_access=\$(settings get secure enabled_notification_policy_access_packages 2>/dev/null || echo none)\"\n")
            append("echo \"noti_listeners=\$(settings get secure enabled_notification_listeners 2>/dev/null || echo none)\"\n")
            append("dumpsys notification 2>/dev/null | grep -A 8 'Zen Mode:' | head -n 30 || true\n")
            append("echo ''\n")

            append("echo '=== Doze Whitelist (filtered) ==='\n")
            append("dumpsys deviceidle whitelist 2>/dev/null | grep -iE 'wearbridge|samsung|shealth|mi\\.health|deskclock|gms' || true\n")
            append("echo ''\n")

            append("echo '=== Managed Packages Standby Bucket & AppOps ==='\n")
            append("for p in $pkgListArg; do\n")
            append("  bucket=\$(am get-standby-bucket \"\$p\" 2>/dev/null || cmd usagestats get-standby-bucket \"\$p\" 2>/dev/null || echo '?')\n")
            append("  bg=\$(cmd appops get \"\$p\" RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' ' ')\n")
            append("  echo \"\$p | bucket=\$bucket | bg=\$bg\"\n")
            append("done\n")
            append("echo ''\n")

            append("echo '=== Live Relevant Processes (+ oom_score_adj / cgroup) ==='\n")
            append("ps -A -o PID,PPID,UID,USER,RSS,S,NAME 2>/dev/null | grep -iE 'wearbridge|watchunite|watch7|watch6|heartplugin|waterplugin|watchmanager|accessory|shealth|samsungpay|mi\\.health|deskclock|bluetooth|milink' | while read -r pid rest; do\n")
            append("  oom=\$(cat \"/proc/\$pid/oom_score_adj\" 2>/dev/null || echo '?')\n")
            append("  frz=\$(cat \"/proc/\$pid/cgroup\" 2>/dev/null | tr '\\n' ';')\n")
            append("  echo \"PID=\$pid OOM=\$oom \$rest | cgroup=\$frz\"\n")
            append("done\n")
            append("echo ''\n")

            append("echo '=== Bluetooth Bonded & Connection Summary ==='\n")
            append("dumpsys bluetooth_manager 2>/dev/null | grep -iE 'AdapterProperties|State:|Bonded devices|ConnectionState|Galaxy Watch|SM-L|SM-R|BatteryLevel' | head -n 80 || true\n")
            append("echo ''\n")

            append("echo '=== Wear OS Data Layer Service Summary ==='\n")
            append("dumpsys activity service com.google.android.gms/.wearable.service.WearableService 2>/dev/null | head -n 160 || true\n")
        }
        val res = shell.exec(script, timeoutSec = 25L)
        return res.text.ifBlank { "(unavailable, code=${res.code})\n" }
    }

    private fun collectHealthBridgeStagingMeta(): String {
        val dumpDir = HealthBridgeContract.SHEALTH_DUMP_DIR
        val pubDir = HealthBridgeContract.SHEALTH_PUBLIC_DIR
        val miResultPath = HealthBridgeContract.MI_RESULT_ABS_PATH
        val script = buildString {
            append("echo '=== Health Bridge Staging Directory Listing (metadata only, NO health records) ==='\n")
            append("ls -la '$dumpDir' 2>/dev/null || echo '(dumpDir absent)'\n")
            append("echo '--- public dir ---'\n")
            append("ls -la '$pubDir' 2>/dev/null || echo '(pubDir absent)'\n")
            append("echo '--- done.txt ---'\n")
            append("cat '$dumpDir/${HealthBridgeContract.DONE_FILE_NAME}' 2>/dev/null || true\n")
            append("echo ''\n")
            append("echo '--- meta.txt ---'\n")
            append("cat '$dumpDir/${HealthBridgeContract.META_FILE_NAME}' 2>/dev/null || true\n")
            append("echo ''\n")
            append("echo '--- tables.txt ---'\n")
            append("cat '$dumpDir/${HealthBridgeContract.TABLES_FILE_NAME}' 2>/dev/null || true\n")
            append("echo ''\n")
            append("echo '--- queue_stats.json ---'\n")
            append("(cat '$dumpDir/${HealthBridgeContract.QUEUE_STATS_FILE_NAME}' 2>/dev/null || cat '$pubDir/${HealthBridgeContract.QUEUE_STATS_FILE_NAME}' 2>/dev/null || true)\n")
            append("echo ''\n")
            append("echo '--- mi_result.txt ---'\n")
            append("cat '$miResultPath' 2>/dev/null || true\n")
        }
        val res = shell.exec(script, timeoutSec = 10L)
        return res.text.ifBlank { "(no health bridge metadata)\n" }
    }

    private fun collectRecentAnrAndTombstoneIndex(): String {
        val pattern = "wearbridge|watchunite|watch7|watch6|heartplugin|waterplugin|watchmanager|shealth|shealthmonitor|samsungpay|mi\\.health|deskclock|bluetooth"
        val script = buildString {
            append("echo '=== Recent /data/anr files ==='\n")
            append("ls -lt /data/anr 2>/dev/null | head -n 20 || true\n")
            append("for f in \$(ls -t /data/anr/* 2>/dev/null | head -n 8); do\n")
            append("  [ -f \"\$f\" ] || continue\n")
            append("  if head -n 25 \"\$f\" 2>/dev/null | grep -qiE '$pattern'; then\n")
            append("    echo \"--- ANR: \$f (head 60) ---\"\n")
            append("    head -n 60 \"\$f\" 2>/dev/null || true\n")
            append("  fi\n")
            append("done\n")
            append("echo ''\n")
            append("echo '=== Recent /data/tombstones files ==='\n")
            append("ls -lt /data/tombstones 2>/dev/null | head -n 20 || true\n")
            append("for f in \$(ls -t /data/tombstones/tombstone_* 2>/dev/null | grep -v '\\.pb$' | head -n 8); do\n")
            append("  [ -f \"\$f\" ] || continue\n")
            append("  if head -n 30 \"\$f\" 2>/dev/null | grep -qiE '$pattern'; then\n")
            append("    echo \"--- TOMBSTONE: \$f (head 70) ---\"\n")
            append("    head -n 70 \"\$f\" 2>/dev/null || true\n")
            append("  fi\n")
            append("done\n")
        }
        val res = shell.exec(script, timeoutSec = 15L)
        return res.text.ifBlank { "(none)\n" }
    }

    private fun collectSafePhoneProps(): String {
        val res = shell.exec("getprop 2>/dev/null || true", timeoutSec = 10L)
        if (!res.ok && res.text.isBlank()) {
            return "getprop failed (code=${res.code})\n"
        }
        val allowedPrefixes = listOf(
            "[ro.build.",
            "[ro.product.manufacturer]",
            "[ro.product.brand]",
            "[ro.product.model]",
            "[ro.product.device]",
            "[ro.product.name]",
            "[ro.board.",
            "[ro.hardware",
            "[ro.boot.hardware",
            "[ro.zygote]",
            "[dalvik.vm.",
            "[ro.mi.",
            "[ro.miui.",
            "[ro.oplus.",
            "[ro.rom.",
            "[ro.vendor.oplus.",
            "[persist.sys.timezone]",
            "[sys.boot_completed]",
        )
        val selected = buildString(4096) {
            for (line in res.text.lineSequence()) {
                if (allowedPrefixes.any { prefix -> line.startsWith(prefix) }) {
                    appendLine(line)
                }
            }
        }
        return LogRedactor.redactGetprop(selected)
    }

    private fun buildEnvironmentText(snapshot: PhoneLogSnapshot, rootGranted: Boolean): String {
        val report = snapshot.checkReport
        val caps = snapshot.capabilities
        val installed = packageCatalog.queryAllInspectedInstalled()
        return buildString(3072) {
            appendLine("=== WearBridge Phone Environment ===")
            appendLine("module=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) buildType=${BuildConfig.BUILD_TYPE}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("android=${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}, patch=${Build.VERSION.SECURITY_PATCH})")
            appendLine("romProfile=${caps.profile.displayLabel} (${caps.profile.romFamily.name})")
            appendLine("moduleActive=${ModuleStatus.isActive()} xposedApi=${ModuleStatus.apiVersion()}")
            appendLine("rootGranted=$rootGranted")
            appendLine("activePlugin=${report.pluginPackage} version=${report.pluginVersion ?: "not_installed"}")
            appendLine("dndFilter=${report.dndFilter}")
            appendLine()

            appendLine("=== Readiness Checklist ===")
            for (item in CheckItem.entries) {
                append(item.name).append('=').appendLine(report[item])
            }
            appendLine()

            appendLine("=== Device Capabilities ===")
            for ((capId, detail) in caps.items) {
                append(capId.name)
                    .append(" | state=").append(detail.availability.name)
                    .append(" | provider=").append(detail.providerId ?: "-")
                    .append(" | host=").append(detail.hostPackage ?: "-")
                    .append(" | note=").appendLine(detail.reason ?: "-")
            }
            appendLine()

            appendLine("=== Inspected Packages (${installed.size}/${PackageNames.ALL_INSPECTED_PACKAGES.size}) ===")
            for (pkg in PackageNames.ALL_INSPECTED_PACKAGES) {
                val info = installed[pkg]
                if (info == null) {
                    appendLine("$pkg | NOT_INSTALLED")
                } else {
                    val certShort = info.signingCertSha256s.firstOrNull()?.take(12) ?: "-"
                    append(pkg)
                        .append(" | v=").append(info.versionName)
                        .append(" | code=").append(info.longVersionCode)
                        .append(" | splits=").append(info.splitNames.joinToString(",").ifEmpty { "none" })
                        .append(" | cert=").appendLine(certShort)
                }
            }
        }
    }

    private fun buildConfigAndStateJson(snapshot: PhoneLogSnapshot, rootGranted: Boolean): String {
        val c = snapshot.config
        val eff = EffectiveConfig(raw = c, capabilities = snapshot.capabilities)
        val t = snapshot.watchTelemetry
        val ka = snapshot.keepAlive
        val hb = snapshot.healthBridge
        val wp = snapshot.watchPlugin
        val st = snapshot.syncStatus
        val wf = snapshot.wifiSync
        val apk = snapshot.watchApkStatus
        return buildString(4096) {
            append('{')
            PureJson.appendKey(this, "rootGranted", first = true)
            append(rootGranted)

            PureJson.appendKey(this, "syncConfig")
            append('{')
            PureJson.appendKey(this, "syncEnabled", first = true); append(c.syncEnabled)
            PureJson.appendKey(this, "sleepToDnd"); append(c.sleepToDnd)
            PureJson.appendKey(this, "watchDndToDnd"); append(c.watchDndToDnd)
            PureJson.appendKey(this, "phoneDndToWatch"); append(c.phoneDndToWatch)
            PureJson.appendKey(this, "dndLevel"); PureJson.appendString(this, c.dndLevel.name)
            PureJson.appendKey(this, "offDelayMs"); append(c.offDelayMs)
            PureJson.appendKey(this, "onlyRestoreOwn"); append(c.onlyRestoreOwn)
            PureJson.appendKey(this, "suppressWindowMs"); append(c.suppressWindowMs)
            PureJson.appendKey(this, "theaterModeSync"); append(c.theaterModeSync)
            PureJson.appendKey(this, "wearingAutoMutePhone"); append(c.wearingAutoMutePhone)
            PureJson.appendKey(this, "alarmSync"); append(c.alarmSync)
            PureJson.appendKey(this, "alarmAlertSync"); append(c.alarmAlertSync)
            PureJson.appendKey(this, "alarmWatchControl"); append(c.alarmWatchControl)
            PureJson.appendKey(this, "timerSyncEnabled"); append(c.timerSyncEnabled)
            PureJson.appendKey(this, "worldClockSyncEnabled"); append(c.worldClockSyncEnabled)
            PureJson.appendKey(this, "calendarEnhanceEnabled"); append(c.calendarEnhanceEnabled)
            PureJson.appendKey(this, "voiceRecorderEnhanceEnabled"); append(c.voiceRecorderEnhanceEnabled)
            PureJson.appendKey(this, "voiceRecorderMiImport"); append(c.voiceRecorderMiImport)
            PureJson.appendKey(this, "voiceRecorderExportDir"); PureJson.appendString(this, c.voiceRecorderExportDir)
            PureJson.appendKey(this, "resolvedVoiceRecorderExportDir"); PureJson.appendString(this, eff.resolvedVoiceRecorderExportDir)
            PureJson.appendKey(this, "cameraControllerEnabled"); append(c.cameraControllerEnabled)
            PureJson.appendKey(this, "wifiConfigSyncEnabled"); append(c.wifiConfigSyncEnabled)
            PureJson.appendKey(this, "watchBatteryTelemetry"); append(c.watchBatteryTelemetry)
            PureJson.appendKey(this, "watchBluetoothBatteryBroadcast"); append(c.watchBluetoothBatteryBroadcast)
            PureJson.appendKey(this, "watchDeviceCenterBridge"); append(c.watchDeviceCenterBridge)
            PureJson.appendKey(this, "watchFullChargeAlert"); append(c.watchFullChargeAlert)
            PureJson.appendKey(this, "watchFullChargeThreshold"); append(c.watchFullChargeThreshold)
            PureJson.appendKey(this, "watchDisconnectAlert"); append(c.watchDisconnectAlert)
            PureJson.appendKey(this, "watchVendorSpoof"); append(c.watchVendorSpoof)
            PureJson.appendKey(this, "wearableDeviceUnlock"); append(c.wearableDeviceUnlock)
            PureJson.appendKey(this, "wearableRegionUnlock"); append(c.wearableRegionUnlock)
            PureJson.appendKey(this, "shmRegionUnlock"); append(c.shmRegionUnlock)
            PureJson.appendKey(this, "unlockShmAgeGate"); append(c.unlockShmAgeGate)
            PureJson.appendKey(this, "shealthRegionUnlock"); append(c.shealthRegionUnlock)
            PureJson.appendKey(this, "unlockSHealthAdvanced"); append(c.unlockSHealthAdvanced)
            PureJson.appendKey(this, "spayUpdateCheckDisabled"); append(c.spayUpdateCheckDisabled)
            PureJson.appendKey(this, "spaySkipAccountCheck"); append(c.spaySkipAccountCheck)
            PureJson.appendKey(this, "miHealthSync"); append(c.miHealthSync)
            PureJson.appendKey(this, "healthAutoSync"); append(c.healthAutoSync)
            PureJson.appendKey(this, "healthSyncIntervalMin"); append(c.healthSyncIntervalMin)
            PureJson.appendKey(this, "reportEvents"); append(c.reportEvents)
            append('}')

            PureJson.appendKey(this, "syncStatus")
            append('{')
            PureJson.appendKey(this, "hookLoadedAt", first = true); append(st.hookLoadedAt)
            st.pluginVersion?.let { ver ->
                PureJson.appendKey(this, "pluginVersion"); PureJson.appendString(this, ver)
            }
            PureJson.appendKey(this, "watchBedtime"); append(st.watchBedtime)
            PureJson.appendKey(this, "watchDnd"); append(st.watchDnd)
            PureJson.appendKey(this, "watchStateAt"); append(st.watchStateAt)
            PureJson.appendKey(this, "w2pAt"); append(st.w2pAt)
            PureJson.appendKey(this, "w2pSleeping"); append(st.w2pSleeping)
            st.w2pResult?.let { res ->
                PureJson.appendKey(this, "w2pResult"); PureJson.appendString(this, res)
            }
            PureJson.appendKey(this, "w2pViaApp"); append(st.w2pViaApp)
            PureJson.appendKey(this, "p2wAt"); append(st.p2wAt)
            PureJson.appendKey(this, "w2pTodayCount"); append(st.w2pCount)
            PureJson.appendKey(this, "p2wTodayCount"); append(st.p2wCount)
            append('}')

            PureJson.appendKey(this, "watchTelemetry")
            append('{')
            PureJson.appendKey(this, "batteryLevel", first = true); append(t.batteryLevel)
            PureJson.appendKey(this, "isCharging"); append(t.isCharging)
            PureJson.appendKey(this, "isPsm"); append(t.isPsm)
            PureJson.appendKey(this, "isWearing"); append(t.isWearing ?: false)
            PureJson.appendKey(this, "isDisconnected"); append(t.isDisconnected)
            PureJson.appendKey(this, "updatedAtMs"); append(t.updatedAtMs)
            append('}')

            PureJson.appendKey(this, "keepAlive")
            append('{')
            PureJson.appendKey(this, "enabled", first = true); append(ka.config.enabled)
            PureJson.appendKey(this, "guardIntervalMin"); append(ka.config.guardIntervalMin)
            PureJson.appendKey(this, "protectOom"); append(ka.config.protectOom)
            PureJson.appendKey(this, "autoRevivePlugin"); append(ka.config.autoRevivePlugin)
            PureJson.appendKey(this, "runningCount"); append(ka.runningCount)
            PureJson.appendKey(this, "totalCount"); append(ka.totalCount)
            PureJson.appendKey(this, "frozenCount"); append(ka.frozenCount)
            PureJson.appendKey(this, "targets")
            append('[')
            ka.targets.forEachIndexed { idx, targetStatus ->
                if (idx > 0) {
                    append(',')
                }
                append('{')
                PureJson.appendKey(this, "pkg", first = true); PureJson.appendString(this, targetStatus.target.packageName)
                PureJson.appendKey(this, "tier"); PureJson.appendString(this, targetStatus.target.tier.name)
                PureJson.appendKey(this, "running"); append(targetStatus.isRunning)
                PureJson.appendKey(this, "frozen"); append(targetStatus.isFrozen)
                PureJson.appendKey(this, "doze"); append(targetStatus.inDozeWhitelist)
                PureJson.appendKey(this, "bucket"); PureJson.appendString(this, targetStatus.standbyBucket.label)
                PureJson.appendKey(this, "bgAllowed"); append(targetStatus.backgroundAllowed)
                targetStatus.bestOomAdj?.let { adj ->
                    PureJson.appendKey(this, "bestOomAdj"); append(adj)
                }
                append('}')
            }
            append(']')
            append('}')

            PureJson.appendKey(this, "healthBridge")
            append('{')
            PureJson.appendKey(this, "queueTotalCount", first = true); append(hb.totalQueueRecords)
            PureJson.appendKey(this, "queueBytes"); append(hb.queueBytes)
            PureJson.appendKey(this, "tableCount"); append(hb.tableCount)
            PureJson.appendKey(this, "totalRows"); append(hb.totalRows)
            hb.lastDumpAt?.let { dumped ->
                PureJson.appendKey(this, "lastDumpAt")
                PureJson.appendString(this, dumped)
            }
            PureJson.appendKey(this, "lastAutoSyncAt"); append(hb.lastAutoSyncAt)
            hb.lastAutoSyncOk?.let { ok ->
                PureJson.appendKey(this, "lastAutoSyncOk"); append(ok)
            }
            hb.lastAutoSyncSummary?.let { msg ->
                PureJson.appendKey(this, "lastAutoSyncSummary"); PureJson.appendString(this, msg)
            }
            hb.lastImportOk?.let { ok ->
                PureJson.appendKey(this, "lastImportOk"); append(ok)
            }
            hb.lastImportResult?.let { msg ->
                PureJson.appendKey(this, "lastImportResult"); PureJson.appendString(this, msg)
            }
            PureJson.appendKey(this, "queueCounts")
            append('{')
            var firstCat = true
            for ((cat, cnt) in hb.queueCounts) {
                PureJson.appendKey(this, cat, first = firstCat)
                firstCat = false
                append(cnt)
            }
            append('}')
            append('}')

            PureJson.appendKey(this, "wifiSync")
            append('{')
            PureJson.appendKey(this, "lastNetworkCount", first = true); append(wf.lastNetworkCount)
            PureJson.appendKey(this, "lastSyncAtMs"); append(wf.lastSyncAtMs)
            wf.lastSuccess?.let { ok -> PureJson.appendKey(this, "lastSuccess"); append(ok) }
            PureJson.appendKey(this, "lastMessage"); PureJson.appendString(this, wf.lastMessage)
            append('}')

            PureJson.appendKey(this, "watchApkPush")
            append('{')
            PureJson.appendKey(this, "stage", first = true); PureJson.appendString(this, apk.stage.name)
            PureJson.appendKey(this, "lastTransport"); PureJson.appendString(this, apk.lastTransport.name)
            PureJson.appendKey(this, "lastAtMs"); append(apk.lastAtMs)
            apk.lastSuccess?.let { ok -> PureJson.appendKey(this, "lastSuccess"); append(ok) }
            PureJson.appendKey(this, "lastMessage"); PureJson.appendString(this, apk.lastMessage)
            append('}')

            PureJson.appendKey(this, "watchPlugin")
            append('{')
            PureJson.appendKey(this, "connected", first = true); append(wp.connected)
            PureJson.appendKey(this, "model"); PureJson.appendString(this, wp.model)
            PureJson.appendKey(this, "sdk"); append(wp.sdk)
            PureJson.appendKey(this, "appVersion"); PureJson.appendString(this, wp.appVersion)
            PureJson.appendKey(this, "appVersionCode"); append(wp.appVersionCode)
            PureJson.appendKey(this, "verifiedCertFingerprint"); PureJson.appendString(this, wp.verifiedCertFingerprint)
            wp.securityError?.let { err ->
                PureJson.appendKey(this, "securityError")
                PureJson.appendString(this, err)
            }
            append('}')
            append('}')
        }
    }

    private fun buildEventsText(events: List<EventRecord>): String {
        if (events.isEmpty()) {
            return "(暂无事件记录)\n"
        }
        return buildString(events.size * 72) {
            appendLine("# WearBridge Event Timeline (${events.size} entries, newest first)")
            for (record in events) {
                val ts = ISO_FORMATTER.format(Instant.ofEpochMilli(record.time))
                append(ts)
                    .append(" [").append(record.direction.name)
                if (record.kind != null) {
                    append('/').append(record.kind.name)
                }
                append("] ").appendLine(record.message)
            }
        }
    }

    private fun buildEventsJson(events: List<EventRecord>): String {
        return buildString(events.size * 80 + 16) {
            append('[')
            events.forEachIndexed { idx, record ->
                if (idx > 0) {
                    append(',')
                }
                append('{')
                PureJson.appendKey(this, "time", first = true); append(record.time)
                PureJson.appendKey(this, "direction"); PureJson.appendString(this, record.direction.name)
                if (record.kind != null) {
                    PureJson.appendKey(this, "kind"); PureJson.appendString(this, record.kind.name)
                }
                PureJson.appendKey(this, "message"); PureJson.appendString(this, record.message)
                append('}')
            }
            append(']')
        }
    }

    private fun buildWatchPluginTerminalText(wp: WatchPluginUiState): String {
        val support = WatchPluginCapabilityPolicy.resolveSupport(wp)
        return buildString(1024) {
            appendLine("=== WatchLink State ===")
            appendLine("connected=${wp.connected} model=${wp.model} sdk=${wp.sdk} appVersion=${wp.appVersion} (${wp.appVersionCode})")
            appendLine(
                "targetSupport=${support.name} metaVerified=${wp.deviceMetaVerified} " +
                    "buildDisplay=${wp.buildDisplay.ifBlank { "none" }} patch=${wp.securityPatch.ifBlank { "none" }} " +
                    "kernel=${wp.kernelRelease.ifBlank { "none" }}",
            )
            appendLine("status=${wp.statusText}")
            if (!wp.securityError.isNullOrBlank()) {
                appendLine("securityError=${wp.securityError}")
            }
            appendLine()
            if (wp.progressLines.isNotEmpty()) {
                appendLine("=== Recent Progress Lines (${wp.progressLines.size}) ===")
                for (line in wp.progressLines) {
                    appendLine(line)
                }
                appendLine()
            }
            val result = wp.lastResult
            if (result != null) {
                appendLine("=== Last Command Result ===")
                appendLine("command=${result.command?.wire ?: "unknown"} ok=${result.ok} receivedAtMs=${result.receivedAtMs}")
                appendLine("title=${result.title}")
                appendLine("summary=${result.summary}")
                appendLine()
                appendLine(result.text)
            } else {
                appendLine("(无最近命令结果)")
            }
        }
    }

    private fun buildSummaryMarkdown(
        generatedAtMs: Long,
        snapshot: PhoneLogSnapshot,
        rootGranted: Boolean,
        watchAttachment: WatchZipAttachment?,
        watchAttachmentWarning: String?,
        entries: List<LogZipEntryMeta>,
    ): String {
        val compat = compatRepository.state.value
        return buildString(2048) {
            appendLine("# WearBridge Unified Diagnostic Bundle")
            appendLine("- Generated (UTC): ${ISO_FORMATTER.format(Instant.ofEpochMilli(generatedAtMs))}")
            appendLine("- Bundle Scope: ${if (watchAttachment != null) "Phone + Watch (Complete)" else "Phone Only (Watch unavailable)"}")
            appendLine("- WearBridge: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE}) · libxposed API ${ModuleStatus.apiVersion()} (active=${ModuleStatus.isActive()})")
            appendLine("- Phone: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}, patch=${Build.VERSION.SECURITY_PATCH}) · ${snapshot.capabilities.profile.displayLabel}")
            appendLine("- Root: ${if (rootGranted) "Granted" else "Not granted"} · Environment Ready: ${snapshot.checkReport.readyCount}/${snapshot.checkReport.totalCount}")
            appendLine("- Hook Compat: autoDisabled=${compat.totalAutoDisabledUnits} · runtimeFaults=${compat.recentFaults.size}")
            val wp = snapshot.watchPlugin
            appendLine("- Watch Plugin: connected=${wp.connected} · model=${wp.model.ifBlank { "-" }} · sdk=${wp.sdk} · version=${wp.appVersion.ifBlank { "-" }} (${wp.appVersionCode})")
            if (watchAttachment != null) {
                appendLine("- Watch Logs Included: ${watchAttachment.fileName} (privileged=${watchAttachment.privileged})")
            } else if (!watchAttachmentWarning.isNullOrBlank()) {
                appendLine("- Watch Logs Note: $watchAttachmentWarning")
            }
            appendLine("- Privacy: MAC addresses, emails, Wi-Fi/account secrets, tokens, and serial/IMEI properties are automatically redacted. No databases, Wi-Fi passwords, or personal health records are included.")
            appendLine()
            appendLine("## Entries (${entries.size})")
            for (item in entries) {
                val notePart = if (item.note.isNotBlank()) " [${item.note}]" else ""
                appendLine("- `${item.name}` (${LogZipWriter.formatByteSize(item.sizeBytes)}, ${item.status})$notePart")
            }
        }
    }

    private fun runLocalCommand(cmd: List<String>, timeoutSec: Long): Pair<Int, String> {
        return try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val out = StringBuilder()
            val reader = Thread {
                try {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            out.appendLine(line)
                        }
                    }
                } catch (_: Throwable) {
                }
            }.apply {
                isDaemon = true
                start()
            }
            val done = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!done) {
                proc.destroyForcibly()
                -1 to "timeout"
            } else {
                reader.join(1_000L)
                proc.exitValue() to out.toString().trim()
            }
        } catch (t: Throwable) {
            -1 to "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    companion object {
        private const val SCHEMA_VERSION = 2
        private const val LOG_EXPORTS_SUBDIR = "log_exports"
        private const val MAX_SYSTEM_LOGCAT_BYTES = 5 * 1024 * 1024
        private const val MAX_LSPOSED_MODULE_BYTES = 4 * 1024 * 1024
        private const val MAX_APP_LOGCAT_BYTES = 2 * 1024 * 1024
        private const val MAX_LARGE_ENTRY_BYTES = 2 * 1024 * 1024
        private const val MAX_CRASH_LOGCAT_BYTES = 1536 * 1024
        private const val MAX_EVENTS_LOGCAT_BYTES = 1024 * 1024
        private const val MAX_LSPOSED_VERBOSE_BYTES = 1536 * 1024
        private const val MAX_MEDIUM_ENTRY_BYTES = 512 * 1024

        private val FILE_TS_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC)
        private val ISO_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ISO_INSTANT

        private val RELEVANT_LOG_KEYWORDS = listOf(
            "wearbridge",
            "dirtyfrag",
            "watchuniteplugin",
            "watch7plugin",
            "watch6plugin",
            "heartplugin",
            "waterplugin",
            "watchmanager",
            "samsung.accessory",
            "shealth",
            "shealthmonitor",
            "samsungpay",
            "mi.health",
            "deskclock",
            "lsposed",
            "xposed",
            "wearable",
            "camerapreview",
            "voicerecorder",
            "milink",
            "bluetoothbattery",
            "channelclient",
        )

        private val RELEVANT_EVENT_KEYWORDS = listOf(
            "wearbridge",
            "watchunite",
            "watch7",
            "watch6",
            "heartplugin",
            "waterplugin",
            "watchmanager",
            "shealth",
            "samsungpay",
            "mi.health",
            "deskclock",
            "am_crash",
            "am_anr",
            "am_wtf",
            "am_proc_died",
            "notification_zen",
        )

        private val LSPOSED_MODULE_KEYWORDS = listOf(
            "cn.com.nameidi.wearbridge",
            "wearbridge",
            "watchuniteplugin",
            "watch7plugin",
            "watch6plugin",
            "heartplugin",
            "waterplugin",
            "shealth",
            "shealthmonitor",
            "samsungpay.gear",
            "mi.health",
            "deskclock",
            "com.android.bluetooth",
            "com.google.android.bluetooth",
        )

        private val LSPOSED_VERBOSE_KEYWORDS = listOf(
            "wearbridge",
            "cn.com.nameidi.wearbridge",
            "lsposed",
            "error",
            "exception",
            "fatal",
            "sigsegv",
            "sigabrt",
        )

        internal fun filterRelevantLogLines(raw: String): String {
            return filterLinesWithContinuations(raw, RELEVANT_LOG_KEYWORDS)
        }

        internal fun filterRelevantEventLines(raw: String): String {
            return filterLinesWithContinuations(raw, RELEVANT_EVENT_KEYWORDS)
        }

        internal fun filterLsposedModuleLines(raw: String): String {
            return filterLinesWithContinuations(raw, LSPOSED_MODULE_KEYWORDS)
        }

        internal fun filterLsposedVerboseLines(raw: String): String {
            return filterLinesWithContinuations(raw, LSPOSED_VERBOSE_KEYWORDS)
        }

        private fun filterLinesWithContinuations(raw: String, keywords: List<String>): String {
            if (raw.isBlank()) {
                return ""
            }
            return buildString(minOf(raw.length, 256 * 1024)) {
                var keepContinuations = 0
                for (line in raw.lineSequence()) {
                    if (line.startsWith("=== ") && line.endsWith(" ===")) {
                        appendLine(line)
                        keepContinuations = 0
                        continue
                    }
                    val lower = line.lowercase()
                    val matched = keywords.any { kw -> lower.contains(kw) }
                    if (matched) {
                        appendLine(line)
                        keepContinuations = 12
                    } else if (keepContinuations > 0 && isContinuationLine(line)) {
                        appendLine(line)
                        keepContinuations -= 1
                    } else {
                        keepContinuations = 0
                    }
                }
            }
        }

        private fun isContinuationLine(line: String): Boolean {
            if (line.isEmpty()) {
                return false
            }
            val trimmed = line.trimStart()
            return line.startsWith("\t") ||
                line.startsWith("  ") ||
                trimmed.startsWith("at ") ||
                trimmed.startsWith("Caused by:") ||
                trimmed.startsWith("Suppressed:") ||
                trimmed.startsWith("... ")
        }
    }
}
