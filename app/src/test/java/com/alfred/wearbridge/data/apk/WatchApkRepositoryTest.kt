package com.alfred.wearbridge.data.apk

import android.content.SharedPreferences
import com.alfred.wearbridge.core.apk.StagedWatchApk
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.apk.WatchPackageFormat
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.watchlink.WatchDirectApkProtocol
import com.alfred.wearbridge.core.watchlink.WatchPluginApkPushCallbacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchApkRepositoryTest {

    private val sampleApk = StagedWatchApk(
        displayName = "Watch Demo",
        packageName = "com.example.watchdemo",
        versionName = "1.0.0",
        versionCode = 10L,
        sizeBytes = 123_456L,
        stagedFileName = "watch_demo.apk",
        stagedFilePath = "/cache/watch_apks/watch_demo.apk",
    )

    @Test
    fun pushFailsCleanlyWhenNoWatchPluginInstalled() {
        val prefs = FakePrefs()
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { emptyList() },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 10_000L },
        )

        val result = repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        assertFalse(result.ok)
        assertEquals(WatchApkPushStage.FAILED, repo.currentStatus().stage)
        assertEquals(false, repo.currentStatus().lastSuccess)
        assertEquals("com.example.watchdemo", repo.currentStatus().lastPackageName)
    }

    @Test
    fun pushDispatchesToInstalledPluginsAndHandlesPluginCallbacks() {
        val prefs = FakePrefs()
        val dispatched = mutableListOf<Triple<String, StagedWatchApk, WatchApkTransferMode>>()
        val primaryPlugin = PackageNames.PLUGIN_PACKAGES.first()
        val installed = listOf(primaryPlugin)
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { installed },
            broadcastSender = { pkg, apk, mode ->
                dispatched.add(Triple(pkg, apk, mode))
                true
            },
            nowMs = { 20_000L },
        )

        repo.setTransferMode(WatchApkTransferMode.BLUETOOTH_ONLY)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo.currentTransferMode())

        val result = repo.pushStagedApk(sampleApk)
        assertTrue(result.ok)
        assertEquals(1, dispatched.size)
        assertEquals(primaryPlugin, dispatched.first().first)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, dispatched.first().third)
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)
        assertEquals(WatchApkTransport.BLUETOOTH, repo.currentStatus().lastTransport)
        assertNull(repo.currentStatus().lastSuccess)

        // Plugin reports progress
        repo.recordPluginResult(
            stage = WatchApkPushStage.SENDING,
            success = null,
            transport = WatchApkTransport.BLUETOOTH,
            appName = null,
            packageName = null,
            fileName = null,
            detail = "正在通过蓝牙通道发送…",
            timeMs = 21_000L,
        )
        assertEquals("Watch Demo", repo.currentStatus().lastAppName)
        assertEquals("正在通过蓝牙通道发送…", repo.currentStatus().lastMessage)

        // Plugin reports completion
        repo.recordPluginResult(
            stage = WatchApkPushStage.SENT,
            success = true,
            transport = WatchApkTransport.BLUETOOTH,
            appName = "Watch Demo",
            packageName = "com.example.watchdemo",
            fileName = "watch_demo.apk",
            detail = "已推送至手表，请在手表屏幕点击「安装」",
            timeMs = 25_000L,
        )
        val done = repo.currentStatus()
        assertEquals(WatchApkPushStage.SENT, done.stage)
        assertEquals(true, done.lastSuccess)
        assertEquals(25_000L, done.lastAtMs)
        assertEquals("已推送至手表，请在手表屏幕点击「安装」", done.lastMessage)
    }

    @Test
    fun coldRestartResetsInFlightSendingStageToIdleAndPreservesMode() {
        val prefs = FakePrefs()
        val primaryPlugin = PackageNames.PLUGIN_PACKAGES.first()
        val repo1 = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(primaryPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 30_000L },
        )
        repo1.setTransferMode(WatchApkTransferMode.BLUETOOTH_ONLY)
        repo1.pushStagedApk(sampleApk, WatchApkTransferMode.BLUETOOTH_ONLY)
        assertEquals(WatchApkPushStage.SENDING, repo1.currentStatus().stage)

        // Simulate process restart with same SharedPreferences.
        val repo2 = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(primaryPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 40_000L },
        )
        assertEquals(WatchApkPushStage.IDLE, repo2.currentStatus().stage)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo2.currentTransferMode())
        assertEquals("Watch Demo", repo2.currentStatus().lastAppName)
    }

    @Test
    fun multiPluginDeferredFailureDoesNotClobberConnectedPluginTransfer() {
        val prefs = FakePrefs()
        val unitePlugin = PackageNames.PLUGIN
        val waterPlugin = PackageNames.WATER_PLUGIN
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(unitePlugin, waterPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 50_000L },
        )

        val result = repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        assertTrue(result.ok)
        val pushId = repo.currentPushId()
        assertFalse(repo.hasActivePluginClaim(pushId))

        // Disconnected waterplugin replies FAILED first — must be deferred, not fail the push.
        val waterApplied = repo.recordPluginResult(
            stage = WatchApkPushStage.FAILED,
            success = false,
            transport = WatchApkTransport.UNKNOWN,
            appName = sampleApk.displayName,
            packageName = sampleApk.packageName,
            fileName = sampleApk.stagedFileName,
            detail = "未检测到已连接的手表，请先确认 Galaxy Wearable 已连接手表",
            timeMs = 50_100L,
            sourcePlugin = waterPlugin,
            pushId = pushId,
        )
        assertFalse(waterApplied)
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)
        assertNull(repo.currentStatus().lastSuccess)
        assertFalse(repo.hasActivePluginClaim(pushId))

        // Connected watchuniteplugin claims SENDING and completes SENT.
        val uniteSending = repo.recordPluginResult(
            stage = WatchApkPushStage.SENDING,
            success = null,
            transport = WatchApkTransport.WIFI_DIRECT,
            appName = sampleApk.displayName,
            packageName = sampleApk.packageName,
            fileName = sampleApk.stagedFileName,
            detail = "正在推送「Watch Demo」…",
            timeMs = 50_200L,
            sourcePlugin = unitePlugin,
            pushId = pushId,
        )
        assertTrue(uniteSending)
        assertTrue(repo.hasActivePluginClaim(pushId))

        val uniteSent = repo.recordPluginResult(
            stage = WatchApkPushStage.SENT,
            success = true,
            transport = WatchApkTransport.WIFI_DIRECT,
            appName = sampleApk.displayName,
            packageName = sampleApk.packageName,
            fileName = sampleApk.stagedFileName,
            detail = "「Watch Demo」已推送至手表",
            timeMs = 55_000L,
            sourcePlugin = unitePlugin,
            pushId = pushId,
        )
        assertTrue(uniteSent)
        assertEquals(WatchApkPushStage.SENT, repo.currentStatus().stage)
        assertEquals(true, repo.currentStatus().lastSuccess)
    }

    @Test
    fun multiPluginLateFailureFromIdleSiblingIgnoredAfterClaim() {
        val prefs = FakePrefs()
        val unitePlugin = PackageNames.PLUGIN
        val waterPlugin = PackageNames.WATER_PLUGIN
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(unitePlugin, waterPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 60_000L },
        )

        repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        val pushId = repo.currentPushId()

        assertTrue(
            repo.recordPluginResult(
                stage = WatchApkPushStage.SENDING,
                success = null,
                transport = WatchApkTransport.BLUETOOTH,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "正在通过蓝牙通道传输…",
                timeMs = 60_100L,
                sourcePlugin = unitePlugin,
                pushId = pushId,
            ),
        )
        assertTrue(repo.hasActivePluginClaim(pushId))

        // Late FAILED from waterplugin must be ignored.
        assertFalse(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "未检测到已连接的手表，请先确认 Galaxy Wearable 已连接手表",
                timeMs = 60_200L,
                sourcePlugin = waterPlugin,
                pushId = pushId,
            ),
        )
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)

        // Real failure from the claiming plugin itself must fail immediately.
        assertTrue(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.BLUETOOTH,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "蓝牙推送「Watch Demo」失败：连接超时",
                timeMs = 65_000L,
                sourcePlugin = unitePlugin,
                pushId = pushId,
            ),
        )
        assertEquals(WatchApkPushStage.FAILED, repo.currentStatus().stage)
        assertEquals(false, repo.currentStatus().lastSuccess)
        assertEquals("蓝牙推送「Watch Demo」失败：连接超时", repo.currentStatus().lastMessage)
    }

    @Test
    fun multiPluginFailsImmediatelyOnceAllDispatchedPluginsFailAndPrefersSpecificError() {
        val prefs = FakePrefs()
        val unitePlugin = PackageNames.PLUGIN
        val waterPlugin = PackageNames.WATER_PLUGIN
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(unitePlugin, waterPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 70_000L },
        )

        repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        val pushId = repo.currentPushId()

        assertFalse(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "未检测到已连接的手表，请先确认 Galaxy Wearable 已连接手表",
                timeMs = 70_100L,
                sourcePlugin = waterPlugin,
                pushId = pushId,
            ),
        )
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)

        assertTrue(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "手表插件伴侣服务尚未初始化，请先打开一次 Galaxy Wearable 后重试",
                timeMs = 70_200L,
                sourcePlugin = unitePlugin,
                pushId = pushId,
            ),
        )
        assertEquals(WatchApkPushStage.FAILED, repo.currentStatus().stage)
        assertEquals(false, repo.currentStatus().lastSuccess)
        assertEquals(
            "手表插件伴侣服务尚未初始化，请先打开一次 Galaxy Wearable 后重试",
            repo.currentStatus().lastMessage,
        )
    }

    @Test
    fun ackTimeoutMessageIdentifiesUnresponsivePluginAndStalePushIdIgnored() {
        val prefs = FakePrefs()
        val unitePlugin = PackageNames.PLUGIN
        val waterPlugin = PackageNames.WATER_PLUGIN
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(unitePlugin, waterPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 80_000L },
        )

        repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        val firstPushId = repo.currentPushId()

        // Only waterplugin replies; watchuniteplugin is silent (e.g., not restarted after module update).
        assertFalse(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "未检测到已连接的手表，请先确认 Galaxy Wearable 已连接手表",
                timeMs = 80_100L,
                sourcePlugin = waterPlugin,
                pushId = firstPushId,
            ),
        )

        val ackMsg = repo.buildAckTimeoutMessage(firstPushId)
        assertTrue(ackMsg.contains("watchuniteplugin"))
        assertTrue(ackMsg.contains("waterplugin"))

        // Start a second push; callbacks tagged with the first pushId must be ignored.
        repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        val secondPushId = repo.currentPushId()
        assertFalse(firstPushId == secondPushId)
        assertFalse(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "过期回传",
                timeMs = 81_000L,
                sourcePlugin = unitePlugin,
                pushId = firstPushId,
            ),
        )
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)
    }

    @Test
    fun ackTimeoutLeadsWithSpecificConnectedPluginFailureOverUnresponsiveSibling() {
        val prefs = FakePrefs()
        val watch7Plugin = PackageNames.PLUGIN_WATCH7
        val waterPlugin = PackageNames.WATER_PLUGIN
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(watch7Plugin, waterPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 90_000L },
        )

        repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        val pushId = repo.currentPushId()

        assertFalse(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "手表插件无法读取或暂存安装包，请重新选择 APK 文件",
                timeMs = 90_100L,
                sourcePlugin = watch7Plugin,
                pushId = pushId,
            ),
        )

        val ackMsg = repo.buildAckTimeoutMessage(pushId)
        assertTrue(
            "Expected concrete watch7plugin error first, got: $ackMsg",
            ackMsg.startsWith("watch7plugin：手表插件无法读取或暂存安装包"),
        )
        assertTrue(ackMsg.contains("waterplugin"))
    }

    @Test
    fun ackTimeoutFollowsTargetPluginPriorityWhenMultiplePluginsReportSpecificFailures() {
        val prefs = FakePrefs()
        val unitePlugin = PackageNames.PLUGIN
        val watch7Plugin = PackageNames.PLUGIN_WATCH7
        val waterPlugin = PackageNames.WATER_PLUGIN
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(unitePlugin, watch7Plugin, waterPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 95_000L },
        )

        repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        val pushId = repo.currentPushId()

        // Lower-priority plugin replies first with a specific error, then higher-priority plugin replies.
        assertFalse(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "当前手表插件不支持原生 APK 推送接口",
                timeMs = 95_100L,
                sourcePlugin = watch7Plugin,
                pushId = pushId,
            ),
        )
        assertFalse(
            repo.recordPluginResult(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = sampleApk.displayName,
                packageName = sampleApk.packageName,
                fileName = sampleApk.stagedFileName,
                detail = "手表插件无法读取或暂存安装包，请重新选择 APK 文件",
                timeMs = 95_200L,
                sourcePlugin = unitePlugin,
                pushId = pushId,
            ),
        )

        val ackMsg = repo.buildAckTimeoutMessage(pushId)
        assertTrue(
            "Expected higher-priority watchuniteplugin error first, got: $ackMsg",
            ackMsg.startsWith("watchuniteplugin：手表插件无法读取或暂存安装包"),
        )
        assertTrue(ackMsg.contains("waterplugin"))
    }

    @Test
    fun watchPluginChannelLocksDefaultModeWhenActiveAndRestoresFallbackWhenDisconnected() {
        val prefs = FakePrefs()
        var capturedCallbacks: WatchPluginApkPushCallbacks? = null
        var capturedApk: StagedWatchApk? = null
        var broadcastCalls = 0
        var pluginActive = false
        var clockMs = 100_000L

        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { emptyList() },
            broadcastSender = { _, _, _ ->
                broadcastCalls++
                true
            },
            watchPluginApkPusher = { staged, callbacks ->
                capturedApk = staged
                capturedCallbacks = callbacks
                null
            },
            isWatchPluginChannelActive = { pluginActive },
            nowMs = { clockMs },
        )

        // While watch plugin is inactive, user can pick Bluetooth fallback and WATCH_PLUGIN is not persisted
        repo.setTransferMode(WatchApkTransferMode.BLUETOOTH_ONLY)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo.effectiveTransferMode())
        repo.setTransferMode(WatchApkTransferMode.WATCH_PLUGIN)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo.currentTransferMode())

        // Once watch plugin activates, effective mode locks onto WATCH_PLUGIN and ignores manual edits
        pluginActive = true
        assertTrue(repo.isWatchPluginChannelLocked())
        assertEquals(WatchApkTransferMode.WATCH_PLUGIN, repo.effectiveTransferMode())
        repo.setTransferMode(WatchApkTransferMode.AUTO)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo.currentTransferMode())
        assertEquals(WatchApkTransferMode.WATCH_PLUGIN, repo.effectiveTransferMode())

        // Pushing routes automatically via watch plugin even if AUTO was requested
        val trigger = repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        assertTrue(trigger.ok)
        assertFalse(trigger.needsHookAckTimeout)
        assertEquals(0, broadcastCalls)
        assertEquals(sampleApk, capturedApk)
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)
        assertEquals(WatchApkTransport.WATCH_PLUGIN, repo.currentStatus().lastTransport)
        assertEquals(0f, repo.currentStatus().uploadProgress)

        // Upload progress updates live state (including direct transport name & speed)
        clockMs = 101_000L
        val callbacks = requireNotNull(capturedCallbacks)
        callbacks.onUploadStatus(
            progress = 0.65f,
            fileName = sampleApk.stagedFileName,
            transport = WatchDirectApkProtocol.TRANSPORT_LAN_TCP,
            bytesPerSecond = 14L * 1024L * 1024L,
        )
        assertEquals(0.65f, repo.currentStatus().uploadProgress)
        assertTrue(repo.currentStatus().lastMessage.contains("局域网直连"))
        assertTrue(repo.currentStatus().lastMessage.contains("65%"))
        assertTrue(repo.currentStatus().lastMessage.contains("MB/s"))

        // Rogue Samsung plugin broadcast cannot clobber active WatchPlugin push
        val rogueApplied = repo.recordPluginResult(
            stage = WatchApkPushStage.FAILED,
            success = false,
            transport = WatchApkTransport.BLUETOOTH,
            appName = sampleApk.displayName,
            packageName = sampleApk.packageName,
            fileName = sampleApk.stagedFileName,
            detail = "蓝牙失败",
            timeMs = 101_500L,
            sourcePlugin = PackageNames.PLUGIN,
            pushId = repo.currentPushId(),
        )
        assertFalse(rogueApplied)
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)

        // Command accepted -> switches from upload progress to watch confirmation prompt
        clockMs = 102_000L
        callbacks.onInstallStarted("cmd-42", sampleApk.stagedFileName)
        assertNull(repo.currentStatus().uploadProgress)
        assertTrue(repo.currentStatus().lastMessage.contains("点击「安装」"))

        callbacks.onInstallProgress("已在手表弹出安装确认")
        assertEquals("手表插件：已在手表弹出安装确认", repo.currentStatus().lastMessage)

        // Watch finishes system PackageInstaller install
        clockMs = 105_000L
        callbacks.onFinished(ok = true, title = "安装成功", summary = "Success", detail = "")
        val done = repo.currentStatus()
        assertEquals(WatchApkPushStage.SENT, done.stage)
        assertEquals(true, done.lastSuccess)
        assertEquals(WatchApkTransport.WATCH_PLUGIN, done.lastTransport)
        assertNull(done.uploadProgress)
        assertTrue(done.lastMessage.contains("安装完成"))

        // When watch plugin disconnects, fallback preference is cleanly restored and editable again
        pluginActive = false
        assertFalse(repo.isWatchPluginChannelLocked())
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo.effectiveTransferMode())

        // Cold restart preserves persisted fallback mode and last status
        val reloaded = WatchApkRepository(prefsOverride = prefs)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, reloaded.currentTransferMode())
        assertEquals(WatchApkPushStage.SENT, reloaded.currentStatus().stage)
        assertEquals(WatchApkTransport.WATCH_PLUGIN, reloaded.currentStatus().lastTransport)
    }

    @Test
    fun watchPluginChannelHandlesImmediateErrorAndIgnoresCallbacksAfterReset() {
        val prefs = FakePrefs()
        val failingRepo = WatchApkRepository(
            prefsOverride = prefs,
            watchPluginApkPusher = { _, _ -> "请先在手表上打开手表插件并完成连接" },
            nowMs = { 200_000L },
        )
        val failTrigger = failingRepo.pushStagedApk(sampleApk, WatchApkTransferMode.WATCH_PLUGIN)
        assertFalse(failTrigger.ok)
        assertFalse(failTrigger.needsHookAckTimeout)
        assertEquals(WatchApkPushStage.FAILED, failingRepo.currentStatus().stage)
        assertEquals(false, failingRepo.currentStatus().lastSuccess)
        assertEquals(WatchApkTransport.WATCH_PLUGIN, failingRepo.currentStatus().lastTransport)

        // Resetting mid-transfer ignores subsequent stale callbacks from the cancelled push
        var callbacks: WatchPluginApkPushCallbacks? = null
        val resetRepo = WatchApkRepository(
            prefsOverride = FakePrefs(),
            watchPluginApkPusher = { _, cb ->
                callbacks = cb
                null
            },
            nowMs = { 210_000L },
        )
        assertTrue(resetRepo.pushStagedApk(sampleApk, WatchApkTransferMode.WATCH_PLUGIN).ok)
        resetRepo.recordPluginResult(
            stage = WatchApkPushStage.IDLE,
            success = null,
            transport = WatchApkTransport.UNKNOWN,
            appName = null,
            packageName = null,
            fileName = null,
            detail = "已取消等待",
        )
        assertEquals(WatchApkPushStage.IDLE, resetRepo.currentStatus().stage)

        val resetCallbacks = requireNotNull(callbacks)
        resetCallbacks.onUploadProgress(0.9f, sampleApk.stagedFileName)
        resetCallbacks.onFinished(ok = false, title = "失败", summary = "err", detail = "迟到的失败")
        assertEquals(WatchApkPushStage.IDLE, resetRepo.currentStatus().stage)
        assertEquals("已取消等待", resetRepo.currentStatus().lastMessage)
    }

    @Test
    fun splitBundleRequiresWatchPluginChannelAndSucceedsWhenConnected() {
        val splitApk = sampleApk.copy(
            stagedFileName = "watch_demo.apkm",
            stagedFilePath = "/cache/watch_apks/watch_demo.apkm",
            packageFormat = WatchPackageFormat.APKM,
            splitCount = 4,
            availableAbis = listOf("armeabi-v7a"),
        )
        var broadcastCalls = 0
        val samsungOnlyRepo = WatchApkRepository(
            prefsOverride = FakePrefs(),
            installedPluginFinder = { listOf(PackageNames.PLUGIN) },
            broadcastSender = { _, _, _ ->
                broadcastCalls++
                true
            },
            nowMs = { 220_000L },
        )

        val blocked = samsungOnlyRepo.pushStagedApk(splitApk, WatchApkTransferMode.AUTO)
        assertFalse(blocked.ok)
        assertFalse(blocked.needsHookAckTimeout)
        assertEquals(0, broadcastCalls)
        assertTrue(blocked.message.contains(".apkm"))
        assertEquals(WatchApkPushStage.FAILED, samsungOnlyRepo.currentStatus().stage)

        var pushedName: String? = null
        val watchPluginRepo = WatchApkRepository(
            prefsOverride = FakePrefs(),
            watchPluginApkPusher = { staged, _ ->
                pushedName = staged.stagedFileName
                null
            },
            isWatchPluginChannelActive = { true },
            nowMs = { 230_000L },
        )

        val started = watchPluginRepo.pushStagedApk(splitApk, WatchApkTransferMode.AUTO)
        assertTrue(started.ok)
        assertEquals("watch_demo.apkm", pushedName)
        assertEquals(WatchApkTransport.WATCH_PLUGIN, watchPluginRepo.currentStatus().lastTransport)
    }

    private class FakePrefs : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()
        override fun getAll(): Map<String, *> = map.toMap()
        override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?) = map[key] as? Set<String> ?: defValues
        override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
        override fun contains(key: String) = key in map
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clear) map.clear()
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                pending.clear()
            }
        }
    }
}
