package com.alfred.wearbridge.hook.unlock

import com.alfred.wearbridge.hook.runtime.HookDsl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearableDeviceHookTest {

    private fun frame(className: String, methodName: String): StackTraceElement =
        StackTraceElement(className, methodName, "Source.kt", 1)

    private fun stackWithCallers(
        hookedClass: String,
        hookedMethod: String,
        vararg callers: Pair<String, String>,
    ): Array<StackTraceElement> = buildList {
        add(frame("com.alfred.wearbridge.hook.unlock.WearableDeviceHook", "install"))
        add(frame("LSPHooker_42", hookedMethod))
        add(frame("io.github.libxposed.service.XposedHooker", "beforeHookedMethod"))
        add(frame(hookedClass, hookedMethod))
        for ((cls, method) in callers) {
            add(frame(cls, method))
        }
    }.toTypedArray()

    private fun stackWithSharedCallers(vararg callers: Pair<String, String>): Array<StackTraceElement> =
        stackWithCallers(
            "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils",
            "isSamsungDevice",
            *callers,
        )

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
            "com.samsung.android.waterplugin.watchface.compose.customization.ui.screens.DetailViewScreenKt\$DetailViewScreen\$13\$1" to "invokeSuspend",
            "com.samsung.android.waterplugin.watchface.compose.mywatchface.MyWatchFaceActivityKt\$MyWatchFaceView\$4\$1" to "invokeSuspend",
            "com.samsung.android.waterplugin.backuprestore.viewmodel.BackupRestoreMainViewModel" to "isDeviceSamsung",
            "com.samsung.android.companionservice.oobe.setupwizardrestore.OOBESetupWizardRestoreFragment" to "fetchAccessToken",
            "com.samsung.android.waterplugin.pm.webstore.MobileWebStoreConfig" to "getToken",
            "com.samsung.android.waterplugin.pm.webstore.b" to "e",
            "com.samsung.android.companionservice.oobe.verifyage.SelfVerifyWebViewActivity" to "initWebViewInfo",
            "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.ssmanualbnr.delete.adapter.a" to "onClick",
            "com.samsung.android.waterplugin.searchable.domain.actioncontroller.accountsandbackup.AutoBackUpController" to "startSALoginProcess",
            "com.samsung.android.waterplugin.backuprestore.bnrhandler.WatchSASyncHandler" to "saSyncingCompletion",
            "com.samsung.android.companionapps.bixby.ui.provision.view.SaLoginFragment" to "doRequestSaLogin",
            "com.samsung.android.companionservice.service.AliasNameCompanion" to "registerObserver",
            "com.samsung.android.companionservice.service.SACompanion" to "getSamsungAccountLoginId",
        )

        for ((cls, method) in saCallers) {
            assertTrue(
                "Expected SA passthrough for $cls.$method",
                WearableDeviceHook.shouldUseRealDeviceForSamsungAccount(stackWithSharedCallers(cls to method)),
            )
        }
    }

    @Test
    fun passesThroughAospCompatibilityCallers() {
        val compatCallers = listOf(
            "com.samsung.android.waterplugin.quickpanel.util.QuickPanelUIUtils" to "blurView",
            "com.samsung.android.waterplugin.commonui.i" to "onResume",
            "com.samsung.android.waterplugin.commonui.c" to "onResume",
            "com.samsung.android.waterplugin.commonui.z" to "onResume",
            "com.samsung.android.waterplugin.watchstatus.fragments.AboutWatchMainFragment" to "updateView",
            "com.samsung.android.companionapps.walkietalkie.controller.WalkieTalkieController" to "getPhoneNumber",
            "com.samsung.android.companionapps.walkietalkie.receiver.WKTKSimStateChangeReceiver" to "sendSimChangeMessage",
            "com.samsung.android.waterplugin.activity.connectivity.DiagnosisFragment" to "resetBluetooth",
            "com.samsung.android.companionapps.calendar.common.CalendarPackageInfo\$Companion" to "initInfo",
            "com.samsung.android.companionapps.musictransfer.basics.permission.PermissionUtils" to "<clinit>",
            "com.samsung.android.companionservice.notifications.NotificationManager" to "init",
            "com.samsung.android.companionservice.notifications.NotificationReceivers" to "setReceiversForOtherWorkspace",
            "com.samsung.android.companionservice.notifications.model.apps.utils.UtilsKt" to "getAllAppsWithOutMainUser",
            "com.samsung.android.companionservice.notifications.model.apps.NotificationAppsModel" to "addApp",
            "com.samsung.android.companionservice.notifications.utils.PackageUtilsKt" to "checkInstalledAppForOtherUsers",
            "com.samsung.android.waterplugin.notifications.utils.BindingUtilsKt" to "getIconDrawable",
            "com.samsung.android.companionservice.notifications.configurations.DefaultOnConfiguration" to "getDefaultOnList",
            "com.samsung.android.companionservice.notifications.define.PredefinedPackage" to "getPackages",
            "com.samsung.android.plugin.sharedlib.consant.notifications.FeatureExchange" to "createPayload",
            "com.samsung.android.companionservice.aidl.notifications.NotificationSettings" to "isSmartDeviceSelectionAvailable",
            "com.samsung.android.companionservice.notifications.model.settings.NotificationSettingsModel" to "syncPhoneNotificationsOnWatch",
            "com.samsung.android.waterplugin.activity.GalaxyAppsLaunchHelper" to "launch",
            "com.samsung.android.waterplugin.searchable.utils.SearchInAppStoreUtil" to "openStore",
            "com.samsung.android.waterplugin.watchface.home.categorylist.presentation.uihelper.WatchFaceCategoryHelper" to "openStore",
            "com.samsung.android.companionservice.service.PackageManageCompanion" to "showOnPhone",
            "com.samsung.android.waterplugin.utils.BluetoothEnabler" to "turnOnBT",
            "com.samsung.android.companionservice.connection.wifip2p.WiFiDirectManager" to "connect",
            "com.samsung.android.companionservice.connection.bluetooth.work.ConnectionWork" to "handleACLDisconnected",
            "com.samsung.android.waterplugin.permission.PermissionCheckerMain" to "getRequiredPermissions",
            "com.samsung.android.companionservice.permission.PermissionCheckerOOBE" to "getRequiredPermissions",
            "com.samsung.android.companionservice.backuprestore.ssbackup.ssutils.SmartSwitchBackupInfoReceiver" to "getSSBackupList",
            "com.samsung.android.companionservice.backuprestore.ssbackup.ssutils.SCloudBNRInfo" to "getInfo",
            "com.samsung.android.companionservice.backuprestore.ssbackup.ssutils.SmartSwitchBNRInfo" to "isCapableCloudBackup",
            "com.samsung.android.waterplugin.backuprestore.fragment.bnrmainview.SSBNRView" to "updateAutoBackupUi",
            "com.samsung.android.waterplugin.backuprestore.fragment.bnrmainview.SSManualBnRView" to "updateDays",
            "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.ssmanualbnr.backup.view.SSBackupFragment" to "setDescription",
            "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.tipcard.GeneralWatchTipsTypeHandler" to "getTipType",
            "com.samsung.android.companionservice.backuprestore.ssbackup.workmanager.SSBNRWorkController" to "schedule",
            "com.samsung.android.companionservice.backuprestore.ssbackup.workmanager.validator.SCloudBackupFailedValidator" to "validate",
            "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.ssutils.SSBNRUtils" to "isCloudSupported",
            "com.samsung.android.companionservice.backuprestore.ssbackup.AppUpdateInstallationProcess" to "openStore",
            "com.samsung.android.waterplugin.activity.inlinecue.ui.BNRInlineCue" to "openStore",
            "com.samsung.android.companionservice.service.pay.ApkUtils" to "install",
            "com.samsung.android.companionservice.batteryprovider.providers.BatteryProviderFactory" to "getBatteryProvider",
            "com.samsung.android.waterplugin.dashboard.devicebar.Util" to "isSupportedPopOver",
            "com.samsung.android.waterplugin.dashboard.devicebar.Util" to "isSupportedSemBlur",
            "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils" to "getPrimaryIMEI",
        )

        for ((cls, method) in compatCallers) {
            assertTrue(
                "Expected AOSP compat passthrough for $cls.$method",
                WearableDeviceHook.shouldUseRealDevice(stackWithSharedCallers(cls to method)),
            )
        }
    }

    @Test
    fun keepsDeviceSpoofForNonSaAndDownstreamCallers() {
        // Immediate caller is GoogleRequirementUtils even though SA UI utils sits below it.
        assertFalse(
            WearableDeviceHook.shouldUseRealDevice(
                stackWithSharedCallers(
                    "com.samsung.android.plugin.sharedlib.utils.GoogleRequirementUtils" to "isChinaPhoneByGoogleLogic",
                    "com.samsung.android.waterplugin.samsungaccount.utils.d" to "f",
                ),
            ),
        )

        val spoofedCallers = listOf(
            "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils" to "isSupportSyncDoNotDisturb",
            "com.samsung.android.companionservice.service.settings.util.EnableSystemDndKt" to "enableSystemDnd",
            "com.samsung.android.waterplugin.settings.list.SettingsListView" to "checkModes",
            "com.samsung.android.waterplugin.settings.list.SettingsListView" to "setSubTextMenuSafetyEmergency",
            "com.samsung.android.waterplugin.dashboard.devicebar.DeviceBar" to "isDisconnectedCondition",
            "com.samsung.android.waterplugin.settings.module.syncphonesettings.SyncPhoneSettingsFragment" to "isSupportSyncDND",
            "com.samsung.android.waterplugin.settings.module.advanced.AdvancedFragment" to "isSupportSyncDND",
            "com.samsung.android.companionservice.aidl.notifications.NotificationSettings" to "isNotificationEnabled",
        )

        for ((cls, method) in spoofedCallers) {
            assertFalse(
                "Expected spoof=true for $cls.$method",
                WearableDeviceHook.shouldUseRealDevice(stackWithSharedCallers(cls to method)),
            )
        }
    }

    @Test
    fun scopesCallServiceAndNotiBridgeUnlocksToSafeCallersOnly() {
        assertTrue(
            WearableDeviceHook.shouldSpoofCallServiceDevice(
                stackWithCallers(
                    "com.samsung.android.companionapps.callservice.util.CallServiceUtils",
                    "isSamsungDevice",
                    "com.samsung.android.companionapps.callservice.phoneaccount.CallServicePhoneAccountManager" to "isPreconditionSatisfied",
                ),
            ),
        )
        assertFalse(
            WearableDeviceHook.shouldSpoofCallServiceDevice(
                stackWithCallers(
                    "com.samsung.android.companionapps.callservice.util.CallServiceUtils",
                    "isSamsungDevice",
                    "com.samsung.android.companionapps.callservice.command.CallServiceCommandManager" to "makeCall",
                ),
            ),
        )
        assertTrue(
            WearableDeviceHook.shouldSpoofCallServiceDevice(
                stackWithCallers(
                    "com.samsung.android.companionapps.callservice.utils.CallServiceUtils",
                    "isSamsungDevice",
                    "com.samsung.android.companionapps.callservice.phoneaccount.CallServicePhoneAccountManager" to "isPreconditionSatisfied",
                ),
            ),
        )
        assertFalse(
            WearableDeviceHook.shouldSpoofCallServiceDevice(
                stackWithCallers(
                    "com.samsung.android.companionapps.callservice.utils.CallServiceUtils",
                    "isSamsungDevice",
                    "com.samsung.android.companionapps.callservice.command.CallServiceCommandManager" to "makeCall",
                ),
            ),
        )
        assertTrue(
            WearableDeviceHook.shouldSpoofNotiBridgeDevice(
                stackWithCallers(
                    "com.samsung.android.companionservice.notificationbridge.utils.CommonUtil",
                    "isSamsungDevice",
                    "com.samsung.android.companionservice.watchapps.utils.WatchAppsUtils" to "getFilteredWatchAppList",
                ),
            ),
        )
        assertFalse(
            WearableDeviceHook.shouldSpoofNotiBridgeDevice(
                stackWithCallers(
                    "com.samsung.android.companionservice.notificationbridge.utils.CommonUtil",
                    "isSamsungDevice",
                    "com.samsung.android.companionservice.notificationbridge.phone.PhoneStatus" to "isDexMode",
                ),
            ),
        )
    }

    @Test
    fun findNoArgBoolMatchesKotlinObjectInstanceMethods() {
        val cl = SampleKotlinObject::class.java.classLoader!!
        val clsName = SampleKotlinObject::class.java.name
        assertNotNull(HookDsl.findNoArgBool(cl, clsName, "isSupportedPopOver"))
        assertNotNull(HookDsl.findNoArgBool(cl, clsName, "isSupportedSemBlur"))
    }

    private object SampleKotlinObject {
        fun isSupportedPopOver(): Boolean = true
        fun isSupportedSemBlur(): Boolean = true
    }

    private interface SampleFloatingFeatureInterface {
        fun b(key: String, defaultVal: Boolean): Boolean
        fun c(key: String): Boolean
        fun getString(key: String): String
    }

    private class SampleFloatingFeatureAdapter : SampleFloatingFeatureInterface {
        override fun b(key: String, defaultVal: Boolean): Boolean = defaultVal
        override fun c(key: String): Boolean = false
        override fun getString(key: String): String = ""
    }

    @Test
    fun resolveStubbableMethods_returnsNonSyntheticAdapterMethods() {
        val names = WearableDeviceHook.resolveStubbableMethods(SampleFloatingFeatureAdapter::class.java)
            .map { it.name }
            .toSet()
        assertTrue("b" in names)
        assertTrue("c" in names)
        assertTrue("getString" in names)
    }

    @Test
    fun resolveUserSelectedOutgoingAccount_fallsBackOnSecurityException() {
        val primaryResult = WearableDeviceHook.resolveUserSelectedOutgoingAccount(
            primary = { "sim-primary" },
            fallback = { "sim-fallback" },
        )
        assertEquals("sim-primary", primaryResult)

        val fallbackResult = WearableDeviceHook.resolveUserSelectedOutgoingAccount(
            primary = {
                throw SecurityException("READ_PRIVILEGED_PHONE_STATE missing")
            },
            fallback = { "sim-fallback" },
        )
        assertEquals("sim-fallback", fallbackResult)

        val bothDeniedResult = WearableDeviceHook.resolveUserSelectedOutgoingAccount<String>(
            primary = {
                throw SecurityException("READ_PRIVILEGED_PHONE_STATE missing")
            },
            fallback = {
                throw SecurityException("READ_PHONE_STATE missing")
            },
        )
        assertNull(bothDeniedResult)
    }

    private class SampleCallServiceManager {
        @Suppress("unused")
        private fun updateDefaultPhoneId() {
        }

        @Suppress("unused")
        fun initWearConnection() {
        }
    }

    @Test
    fun findMethodsByNameSafely_findsPrivateAndPublicTargetMethods() {
        val updateMethods = WearableDeviceHook.findMethodsByNameSafely(
            SampleCallServiceManager::class.java,
            "updateDefaultPhoneId",
        )
        assertEquals(1, updateMethods.size)
        assertEquals("updateDefaultPhoneId", updateMethods.first().name)

        val initMethods = WearableDeviceHook.findMethodsByNameSafely(
            SampleCallServiceManager::class.java,
            "initWearConnection",
        )
        assertEquals(1, initMethods.size)
        assertEquals("initWearConnection", initMethods.first().name)
    }

    @Test
    fun handlesEmptyOrFrameworkOnlyStackTracesSafely() {
        assertFalse(WearableDeviceHook.shouldUseRealDevice(emptyArray()))
        assertFalse(
            WearableDeviceHook.shouldUseRealDevice(
                arrayOf(
                    frame("com.alfred.wearbridge.hook.unlock.WearableDeviceHook", "install"),
                    frame("com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils", "isSamsungDevice"),
                ),
            ),
        )
    }
}
