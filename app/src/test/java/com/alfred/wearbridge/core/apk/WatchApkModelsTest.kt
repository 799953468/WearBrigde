package com.alfred.wearbridge.core.apk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchApkModelsTest {

    @Test
    fun sanitizeFileNameHandlesAsciiSpacesAndUppercaseExt() {
        assertEquals(
            "Wear_App_v1.2.apk",
            WatchApkFileNamePolicy.sanitizeFileName("Wear App v1.2.APK", "com.example.app"),
        )
        assertEquals(
            "demo_tool.apk",
            WatchApkFileNamePolicy.sanitizeFileName("demo tool", "com.example.app"),
        )
    }

    @Test
    fun sanitizeFileNameFallsBackToPackageNameOrDefaultForNonAscii() {
        assertEquals(
            "com.example.watchapp.apk",
            WatchApkFileNamePolicy.sanitizeFileName("中文安装包.apk", "com.example.watchapp"),
        )
        assertEquals(
            "watch_app.apk",
            WatchApkFileNamePolicy.sanitizeFileName("   ", null),
        )
    }

    @Test
    fun sanitizeFileNameStripsPathTraversalAndClampsLength() {
        assertEquals(
            "nested.apk",
            WatchApkFileNamePolicy.sanitizeFileName("../../evil/nested.apk", "com.example.app"),
        )
        assertEquals(
            "win_pkg.apk",
            WatchApkFileNamePolicy.sanitizeFileName("C:\\temp\\win pkg.apk", "com.example.app"),
        )
        val longName = "a".repeat(80) + ".apk"
        val sanitized = WatchApkFileNamePolicy.sanitizeFileName(longName)
        assertTrue(sanitized.endsWith(".apk"))
        assertEquals(52, sanitized.length)
    }

    @Test
    fun channelPathMatcherAndCloseReasonFormatting() {
        assertTrue(
            WatchApkFileNamePolicy.isApplicationPackageChannelPath(
                "/w_module_watchface/channel/application_package/demo.apk",
            ),
        )
        assertFalse(WatchApkFileNamePolicy.isApplicationPackageChannelPath(null))
        assertFalse(WatchApkFileNamePolicy.isApplicationPackageChannelPath(""))
        assertFalse(
            WatchApkFileNamePolicy.isApplicationPackageChannelPath(
                "/w_module_watchface/channel/watchface/demo.apk",
            ),
        )

        assertEquals("正常关闭", WatchApkFileNamePolicy.formatChannelCloseReason(0, 0))
        assertEquals("手表蓝牙连接已断开", WatchApkFileNamePolicy.formatChannelCloseReason(1, 0))
        assertEquals(
            "连接超时（请确认手表在线且在附近），错误码 13",
            WatchApkFileNamePolicy.formatChannelCloseReason(4, 13),
        )
    }

    @Test
    fun channelPathTokenAndBuilderMatchSamsungFormat() {
        assertEquals(
            "WearDirtyFragv2_1_0beta_38_apk",
            WatchApkFileNamePolicy.toChannelPathToken("WearDirtyFrag-v2.1.0-beta.38.apk"),
        )
        assertEquals(
            "/w_module_watchface/channel/application_package/WearDirtyFragv2_1_0beta_38_apk",
            WatchApkFileNamePolicy.buildApplicationPackageChannelPath("WearDirtyFrag-v2.1.0-beta.38.apk"),
        )
        assertEquals(
            "/w_module_watchface/channel/application_package/watch_app",
            WatchApkFileNamePolicy.buildApplicationPackageChannelPath("---"),
        )
    }

    @Test
    fun enumFromNameFallbacks() {
        assertEquals(WatchApkTransferMode.AUTO, WatchApkTransferMode.fromName("UNKNOWN"))
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, WatchApkTransferMode.fromName("BLUETOOTH_ONLY"))
        assertEquals(WatchApkTransferMode.WATCH_PLUGIN, WatchApkTransferMode.fromName("WATCH_PLUGIN"))
        assertTrue(WatchApkTransferMode.WATCH_PLUGIN.usesWatchPluginChannel)
        assertFalse(WatchApkTransferMode.AUTO.usesWatchPluginChannel)
        assertFalse(WatchApkTransferMode.BLUETOOTH_ONLY.usesWatchPluginChannel)
        assertFalse(WatchApkTransferMode.WATCH_PLUGIN.preferWifiDirect)
        assertEquals(WatchApkTransport.WIFI_DIRECT, WatchApkTransferMode.AUTO.initialTransport)
        assertEquals(WatchApkTransport.BLUETOOTH, WatchApkTransferMode.BLUETOOTH_ONLY.initialTransport)
        assertEquals(WatchApkTransport.WATCH_PLUGIN, WatchApkTransferMode.WATCH_PLUGIN.initialTransport)
        assertEquals(
            listOf(WatchApkTransferMode.AUTO, WatchApkTransferMode.BLUETOOTH_ONLY),
            WatchApkTransferMode.selectableFallbackModes,
        )
        assertEquals(
            WatchApkTransferMode.WATCH_PLUGIN,
            WatchApkTransferMode.resolveEffective(WatchApkTransferMode.AUTO, watchPluginChannelActive = true),
        )
        assertEquals(
            WatchApkTransferMode.WATCH_PLUGIN,
            WatchApkTransferMode.resolveEffective(WatchApkTransferMode.BLUETOOTH_ONLY, watchPluginChannelActive = true),
        )
        assertEquals(
            WatchApkTransferMode.BLUETOOTH_ONLY,
            WatchApkTransferMode.resolveEffective(WatchApkTransferMode.BLUETOOTH_ONLY, watchPluginChannelActive = false),
        )
        assertEquals(
            WatchApkTransferMode.AUTO,
            WatchApkTransferMode.resolveEffective(WatchApkTransferMode.WATCH_PLUGIN, watchPluginChannelActive = false),
        )
        assertEquals(WatchApkPushStage.IDLE, WatchApkPushStage.fromName(null))
        assertEquals(WatchApkPushStage.SENT, WatchApkPushStage.fromName("SENT"))
        assertEquals(WatchApkTransport.UNKNOWN, WatchApkTransport.fromName("INVALID"))
        assertEquals(WatchApkTransport.WIFI_DIRECT, WatchApkTransport.fromName("WIFI_DIRECT"))
        assertEquals(WatchApkTransport.WATCH_PLUGIN, WatchApkTransport.fromName("WATCH_PLUGIN"))
    }

    @Test
    fun sanitizePackageFileNamePreservesSplitBundleExtensions() {
        assertEquals(
            "Wear_Store_54.8.apkm",
            WatchApkFileNamePolicy.sanitizePackageFileName(
                rawName = "Wear Store 54.8.APKM",
                fallbackPackageName = "com.example.store",
                format = WatchPackageFormat.APKM,
            ),
        )
        assertEquals(
            "watch_bundle.apks",
            WatchApkFileNamePolicy.sanitizePackageFileName(
                rawName = "watch bundle.apks",
                fallbackPackageName = "com.example.bundle",
                format = WatchPackageFormat.APKS,
            ),
        )
        assertEquals(
            "com.example.xapk.xapk",
            WatchApkFileNamePolicy.sanitizePackageFileName(
                rawName = "中文合集.xapk",
                fallbackPackageName = "com.example.xapk",
                format = WatchPackageFormat.XAPK,
            ),
        )
    }
}
