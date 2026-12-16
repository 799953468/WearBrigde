package com.alfred.wearbridge.hook.unlock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearableDeviceHookTest {

    private fun frame(className: String, methodName: String): StackTraceElement =
        StackTraceElement(className, methodName, "Source.kt", 1)

    private fun stackWithCallers(vararg callers: Pair<String, String>): Array<StackTraceElement> =
        buildList {
            add(frame("com.alfred.wearbridge.hook.unlock.WearableDeviceHook", "install"))
            add(frame("LSPHooker_42", "isSamsungDevice"))
            add(frame("io.github.libxposed.service.XposedHooker", "beforeHookedMethod"))
            add(frame("com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils", "isSamsungDevice"))
            for ((cls, method) in callers) {
                add(frame(cls, method))
            }
        }.toTypedArray()

    @Test
    fun passesThroughSamsungAccountCallersAcrossWatch7AndWatchUnite() {
        val saCallers = listOf(
            "com.samsung.android.plugin.sharedlib.samsungaccount.Config" to "<clinit>",
            "com.samsung.android.plugin.sharedlib.samsungaccount.SamsungAccountUtils" to "isSignedIn",
            "com.samsung.android.waterplugin.samsungaccount.utils.d" to "f",
            "com.samsung.android.waterplugin.samsungaccount.utils.c" to "f",
            "com.samsung.android.companionapps.samsungaccount.view.LoginRelayActivity" to "startSamsungAccountLoginView",
            "com.samsung.android.companionapps.samsungaccount.service.SaMainController" to "hasSignedInAccount",
            "com.samsung.android.companionapps.samsungaccount.watch.WatchRequestImpl" to "requestSignIn",
            "com.samsung.android.companionapps.samsungaccount.utils.DeviceSecurityCodeUtil" to "getDeviceSecurityCode",
            "com.samsung.android.waterplugin.settings.list.SettingsListView" to "refreshSamsungAccountItem",
            "com.samsung.android.waterplugin.settings.list.SettingsListView" to "registerSaProfileInfoBroadcastReceiver",
            "com.samsung.android.waterplugin.settings.list.SettingsListView" to "onDestroy",
            "com.samsung.android.waterplugin.maininfo.data.repository.MainInfoRepository" to "registerSaProfileReceiver",
            "com.samsung.android.waterplugin.maininfo.data.repository.MainInfoRepository" to "unregisterSaProfileReceiver",
            "com.samsung.android.waterplugin.maininfo.views.inlinecue.InlineCueAreaModel" to "setSamsungAccountCard",
            "com.samsung.android.waterplugin.maininfo.view.inlinecue.swipe.InlineCueAreaModel" to "setSamsungAccountCard",
            "com.samsung.android.waterplugin.watchface.home.categorylist.presentation.uihelper.WatchFaceDownloadHelper" to "checkSamsungAccount",
            "com.samsung.android.waterplugin.watchface.common.helper.WatchFaceDownloadHelper\$checkSamsungAccount\$1" to "invokeSuspend",
            "com.samsung.android.waterplugin.watchface.home.categorylist.browsebytag.compose.helper.DownloadHelper" to "checkSamsungAccount",
            "com.samsung.android.waterplugin.watchface.common.util.SamsungAccountUtil" to "checkSamsungAccount",
            "com.samsung.android.waterplugin.searchable.domain.actioncontroller.accountsandbackup.AutoBackUpController" to "startSALoginProcess",
            "com.samsung.android.waterplugin.backuprestore.bnrhandler.WatchSASyncHandler" to "saSyncingCompletion",
            "com.samsung.android.companionapps.bixby.ui.provision.view.SaLoginFragment" to "doRequestSaLogin",
            "com.samsung.android.companionservice.service.AliasNameCompanion" to "registerObserver",
            "com.samsung.android.companionservice.service.SACompanion" to "getSamsungAccountLoginId",
        )

        for ((cls, method) in saCallers) {
            assertTrue(
                "Expected passthrough for $cls.$method",
                WearableDeviceHook.shouldUseRealDeviceForSamsungAccount(stackWithCallers(cls to method)),
            )
        }
    }

    @Test
    fun keepsDeviceSpoofForNonSaAndDownstreamCallers() {
        // Immediate caller is GoogleRequirementUtils even though SA UI utils sits below it.
        assertFalse(
            WearableDeviceHook.shouldUseRealDeviceForSamsungAccount(
                stackWithCallers(
                    "com.samsung.android.plugin.sharedlib.utils.GoogleRequirementUtils" to "isChinaPhoneByGoogleLogic",
                    "com.samsung.android.waterplugin.samsungaccount.utils.d" to "f",
                ),
            ),
        )

        val spoofedCallers = listOf(
            "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils" to "isSupportSyncDoNotDisturb",
            "com.samsung.android.waterplugin.settings.list.SettingsListView" to "checkModes",
            "com.samsung.android.waterplugin.settings.list.SettingsListView" to "setSubTextMenuSafetyEmergency",
            "com.samsung.android.waterplugin.dashboard.devicebar.DeviceBar" to "isDisconnectedCondition",
            "com.samsung.android.waterplugin.settings.module.syncphonesettings.SyncPhoneSettingsFragment" to "isSupportSyncDND",
            "com.samsung.android.waterplugin.settings.module.advanced.AdvancedFragment" to "isSupportSyncDND",
        )

        for ((cls, method) in spoofedCallers) {
            assertFalse(
                "Expected spoof=true for $cls.$method",
                WearableDeviceHook.shouldUseRealDeviceForSamsungAccount(stackWithCallers(cls to method)),
            )
        }
    }

    @Test
    fun handlesEmptyOrFrameworkOnlyStackTracesSafely() {
        assertFalse(WearableDeviceHook.shouldUseRealDeviceForSamsungAccount(emptyArray()))
        assertFalse(
            WearableDeviceHook.shouldUseRealDeviceForSamsungAccount(
                arrayOf(
                    frame("com.alfred.wearbridge.hook.unlock.WearableDeviceHook", "install"),
                    frame("com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils", "isSamsungDevice"),
                ),
            ),
        )
    }
}
