package com.alfred.wearbridge.hook.unlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SamsungPayGearHookTest {

    private fun frame(className: String, methodName: String): StackTraceElement =
        StackTraceElement(className, methodName, "Source.java", 1)

    private fun stackWithCallers(
        hookedMethod: String,
        vararg callers: Pair<String, String>,
    ): Array<StackTraceElement> = buildList {
        add(frame("com.alfred.wearbridge.hook.unlock.SamsungPayGearHook", "installDeviceUnlock"))
        add(frame("LSPHooker_19", hookedMethod))
        add(frame("com.samsung.android.samsungpay.gear.common.SpayCommonUtils", hookedMethod))
        for ((cls, method) in callers) {
            add(frame(cls, method))
        }
    }.toTypedArray()

    @Test
    fun normalizeHostStripsSchemeAndPath() {
        assertEquals(
            "cn-auth2.samsungosp.com.cn",
            SamsungPayGearHook.normalizeHost("https://cn-auth2.samsungosp.com.cn/auth/oauth2/token"),
        )
        assertEquals(
            "cn-auth2.samsungosp.com.cn",
            SamsungPayGearHook.normalizeHost("HTTPS://cn-auth2.samsungosp.com.cn/"),
        )
        assertEquals(
            "cn-auth2.samsungosp.com.cn",
            SamsungPayGearHook.normalizeHost("  cn-auth2.samsungosp.com.cn  "),
        )
        assertEquals(
            "eu-auth2.samsungosp.com",
            SamsungPayGearHook.normalizeHost("http://eu-auth2.samsungosp.com"),
        )
    }

    @Test
    fun normalizeHostRejectsBlankInputs() {
        assertNull(SamsungPayGearHook.normalizeHost(null))
        assertNull(SamsungPayGearHook.normalizeHost(""))
        assertNull(SamsungPayGearHook.normalizeHost("   "))
        assertNull(SamsungPayGearHook.normalizeHost("https:///"))
    }

    @Test
    fun passesThroughNonSamsungRegressionCallersInSpayCommonUtils() {
        val passthroughCallers = listOf(
            "com.samsung.android.samsungpay.gear.common.SpayCommonUtils" to "s",
            "com.samsung.android.samsungpay.gear.ui.cardmgr.SpayCardListFragment\$3" to "onItemClick",
            "com.samsung.android.samsungpay.gear.ui.cardmgr.RoundListViewHolder" to "bind",
            "com.samsung.android.samsungpay.gear.accessory.AccessoryReceiverBase" to "b",
            "com.samsung.android.samsungpay.gear.common.update.ApkUtils" to "install",
            "com.samsung.android.samsungpay.gear.common.update.DownloadAndInstallServiceHelper" to "start",
            "com.samsung.android.samsungpay.gear.common.update.PluginUpdater" to "update",
            "com.samsung.android.samsungpay.gear.common.update.galaxyapps.ParamUtil" to "build",
            "com.samsung.android.samsungpay.gear.common.update.galaxyapps.NetworkParamBuilder" to "build",
            "com.samsung.android.samsungpay.gear.ui.setting.SettingsMarketingUtil" to "request",
            "com.samsung.android.samsungpay.gear.DeeplinkReceiverActivity" to "onCreate",
            "com.samsung.android.samsungpay.gear.paymentoperation.controller.global.transaction.adapter.WearableReceiverExecutor" to "execute",
            "com.samsung.android.samsungpay.gear.paymentoperation.controller.global.transaction.command.InitializeCommand" to "run",
        )

        for ((cls, method) in passthroughCallers) {
            assertTrue(
                "Expected passthrough for $cls.$method",
                SamsungPayGearHook.shouldUseRealDevice(stackWithCallers("u", cls to method), "u"),
            )
        }
    }

    @Test
    fun keepsSpoofForWalletAndRewardsUnlockGates() {
        val unlockGates = listOf(
            "com.samsung.android.samsungpay.gear.wallet.operation.enabler.WalletEnablerConnector" to "requestWalletEnablerApiInternal",
            "com.samsung.android.samsungpay.gear.common.update.WatchWalletUpdater" to "isSupportWallet",
            "com.samsung.android.samsungpay.gear.rewards.global.utils.GlobalRewardsUtil" to "isSupported",
        )

        for ((cls, method) in unlockGates) {
            assertFalse(
                "Expected spoof=true for $cls.$method",
                SamsungPayGearHook.shouldUseRealDevice(stackWithCallers("u", cls to method), "u"),
            )
        }
    }
}
