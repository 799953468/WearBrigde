package com.alfred.wearbridge.hook.clock

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.CalendarContract
import com.alfred.wearbridge.core.clock.CalendarEnhancePolicy
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Galaxy Wearable plugin (`watchuniteplugin` / `watch7plugin` / `waterplugin`) calendar enhancement.
 *
 * Carefully verified against `_re/apk/dex/classes6.dex` to AVOID Samsung-private SEM / SQLite
 * column crashes (`secExtra1/2/3/6`, `secTimeStamp`, `setLunar`, `contact_id`, `SemCscFeature`,
 * `SemPersonaManager`, `com.samsung.android.forest.db`):
 *
 * 1. Protects `CalendarPackageInfo.initInfo()` / `isInstalled()` so `WearableDeviceHook`'s
 *    `SharedCommonUtils.isSamsungDevice() == true` spoof never marks calendar uninstalled.
 * 2. Injects `"CHN"` local holiday region directly into `EventSynchronizer.sendData()` and
 *    `CalendarSettingSynchronizer.getSettingMessage()` so Chinese public holidays render on the
 *    watch without touching `SemCscFeature` or `DeviceFeature.isSamsungFeatureSupported()`.
 * 3. Replaces `CrossProfileUriConverter.convertToCrossProfileUri()` (which calls Samsung-private
 *    `SemPersonaManager`) with pure AOSP `UserManager.getUserProfiles()` resolution, enabling
 *    `CrossProfileFeature` and `PreferenceModelImpl.crossProfileCalendar()` only when a real,
 *    readable work profile exists.
 * 4. Forces `CalendarCompanionServiceConnection.isNotificationEnabled()` to `true` (avoiding
 *    missing `com.samsung.android.calendar` check) and bridges watch dismiss actions in
 *    `AlarmManager.sendDismissOrSnoozeToPhone()` to AOSP `CalendarContract.CalendarAlerts`.
 */
internal object WatchCalendarHook {
    private const val CALENDAR_PKG_INFO_CLASS =
        "com.samsung.android.companionapps.calendar.common.CalendarPackageInfo"
    private const val CALENDAR_PKG_INFO_COMPANION_CLASS = "$CALENDAR_PKG_INFO_CLASS\$Companion"
    private const val EVENT_SYNCHRONIZER_CLASS =
        "com.samsung.android.companionapps.calendar.EventSynchronizer"
    private const val SETTING_SYNCHRONIZER_CLASS =
        "com.samsung.android.companionapps.calendar.CalendarSettingSynchronizer"
    private const val CROSS_PROFILE_FEATURE_CLASS =
        "com.samsung.android.companionapps.calendar.common.CrossProfileFeature"
    private const val CROSS_PROFILE_URI_CONVERTER_CLASS =
        "com.samsung.android.companionapps.calendar.common.model.CrossProfileUriConverter"
    private const val PREFERENCE_MODEL_IMPL_CLASS =
        "com.samsung.android.companionapps.calendar.common.model.PreferenceModelImpl"
    private const val CROSS_PROFILE_CALENDAR_CLASS =
        "com.samsung.android.companionapps.calendar.common.model.CrossProfileCalendar"
    private const val SERVICE_CONNECTION_CLASS =
        "com.samsung.android.companionapps.calendar.CalendarCompanionServiceConnection"
    private const val CALENDAR_ALARM_MANAGER_CLASS =
        "com.samsung.android.companionapps.calendar.AlarmManager"

    private val installed = AtomicBoolean(false)

    private val isEnabled: Boolean
        get() = ClockHookSupport.isFeatureEnabled(ClockBridgeContract.KEY_CALENDAR_ENHANCE_ENABLED, true)

    fun install(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return
        if (!installed.compareAndSet(false, true)) return

        val cl = target.classLoader
        installCalendarPackageInfoHook(cl)
        installLocalHolidayRegionHooks(cl)
        installCrossProfileHooks(cl)
        installNotificationAndDismissHooks(cl)
        HookLog.i("watch calendar enhancement hooks installed in ${target.processName}")
    }

    private fun installCalendarPackageInfoHook(cl: ClassLoader) {
        val infoCls = Reflect.loadClassOrNull(CALENDAR_PKG_INFO_CLASS, cl) ?: run {
            HookLog.i("CalendarPackageInfo not found, calendar enhancement skipped")
            return
        }
        val companionCls = Reflect.loadClassOrNull(CALENDAR_PKG_INFO_COMPANION_CLASS, cl)
        if (companionCls != null) {
            val initInfo = runOrNull {
                Reflect.findMethodExact(companionCls, "initInfo", Context::class.java)
            }
            if (initInfo != null) {
                safely("hook CalendarPackageInfo.initInfo") {
                    HookRuntime.hook(initInfo).intercept { chain ->
                        val result = chain.proceed()
                        if (isEnabled) {
                            safely("force CalendarPackageInfo.isInstalled=true") {
                                val companion = chain.thisObject ?: return@safely
                                val info = Reflect.callMethod(companion, "getINSTANCE") ?: return@safely
                                Reflect.setObjectField(info, "isInstalled", true)
                            }
                        }
                        result
                    }
                }
            }
        }

        for (method in Reflect.findMethods(infoCls, "isInstalled")) {
            safely("hook CalendarPackageInfo.isInstalled") {
                HookDsl.hookForceTrueWhen(method) { isEnabled }
            }
        }
    }

    private fun installLocalHolidayRegionHooks(cl: ClassLoader) {
        val eventSyncCls = Reflect.loadClassOrNull(EVENT_SYNCHRONIZER_CLASS, cl)
        if (eventSyncCls != null) {
            for (method in Reflect.findMethods(eventSyncCls, "sendData")) {
                if (method.parameterCount != 3) continue
                safely("hook EventSynchronizer.sendData for CHN holidays") {
                    HookRuntime.hook(method).intercept { chain ->
                        if (isEnabled) {
                            safely("inject CHN region into EventMessage") {
                                val container = chain.args.getOrNull(0) ?: return@safely
                                val existing = runOrNull {
                                    Reflect.callMethod(container, "getRegion") as? String
                                }
                                val region = CalendarEnhancePolicy.resolveLocalHolidayRegion(existing)
                                Reflect.callMethod(container, "setRegion", region)
                            }
                        }
                        chain.proceed()
                    }
                }
            }
        }

        val settingSyncCls = Reflect.loadClassOrNull(SETTING_SYNCHRONIZER_CLASS, cl)
        if (settingSyncCls != null) {
            for (method in Reflect.findMethods(settingSyncCls, "getSettingMessage")) {
                if (method.parameterCount != 0) continue
                safely("hook CalendarSettingSynchronizer.getSettingMessage for CHN holidays") {
                    HookRuntime.hook(method).intercept { chain ->
                        val msg = chain.proceed()
                        if (isEnabled && msg != null) {
                            safely("inject CHN region into SettingMessage") {
                                val existing = runOrNull {
                                    Reflect.callMethod(msg, "getRegion") as? String
                                }
                                val region = CalendarEnhancePolicy.resolveLocalHolidayRegion(existing)
                                Reflect.callMethod(msg, "setRegion", region)
                            }
                        }
                        msg
                    }
                }
            }
        }
    }

    private fun installCrossProfileHooks(cl: ClassLoader) {
        // Hook CrossProfileUriConverter BEFORE enabling CrossProfileFeature so SemPersonaManager
        // is never touched on non-Samsung devices.
        val converterCls = Reflect.loadClassOrNull(CROSS_PROFILE_URI_CONVERTER_CLASS, cl) ?: return
        val convertMethod = runOrNull {
            Reflect.findMethodExact(
                converterCls,
                "convertToCrossProfileUri",
                Context::class.java,
                Uri::class.java,
            )
        } ?: return

        safely("hook CrossProfileUriConverter.convertToCrossProfileUri") {
            HookRuntime.hook(convertMethod).intercept { chain ->
                if (!isEnabled) return@intercept chain.proceed()
                val context = chain.args.getOrNull(0) as? Context ?: return@intercept null
                val uri = chain.args.getOrNull(1) as? Uri ?: return@intercept null
                resolveAospCrossProfileUri(context, uri)
            }
        }

        val featureCls = Reflect.loadClassOrNull(CROSS_PROFILE_FEATURE_CLASS, cl)
        if (featureCls != null) {
            for (method in Reflect.findMethods(featureCls, "isSupported")) {
                safely("hook CrossProfileFeature.isSupported") {
                    HookRuntime.hook(method).intercept { chain ->
                        if (isEnabled && Build.VERSION.SDK_INT >= 32) {
                            true
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }
        }

        val prefModelCls = Reflect.loadClassOrNull(PREFERENCE_MODEL_IMPL_CLASS, cl)
        val crossProfileCalCls = Reflect.loadClassOrNull(CROSS_PROFILE_CALENDAR_CLASS, cl)
        if (prefModelCls != null && crossProfileCalCls != null) {
            val ctor = runOrNull {
                Reflect.findConstructorExact(
                    crossProfileCalCls,
                    Boolean::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                )
            }
            for (method in Reflect.findMethods(prefModelCls, "crossProfileCalendar")) {
                if (method.parameterCount != 0 || ctor == null) continue
                safely("hook PreferenceModelImpl.crossProfileCalendar") {
                    HookRuntime.hook(method).intercept { chain ->
                        val original = chain.proceed()
                        if (!isEnabled || original == null) return@intercept original
                        val alreadyEnabled = runOrNull {
                            Reflect.callMethod(original, "getEnabled") as? Boolean
                        } == true
                        if (alreadyEnabled) return@intercept original
                        val self = chain.thisObject ?: return@intercept original
                        val ctx = runOrNull {
                            Reflect.getObjectField(self, "mContext") as? Context
                        } ?: return@intercept original
                        if (hasReadableWorkProfileCalendar(ctx)) {
                            ctor.newInstance(true, true, 0)
                        } else {
                            original
                        }
                    }
                }
            }
        }
    }

    private fun installNotificationAndDismissHooks(cl: ClassLoader) {
        val serviceConnCls = Reflect.loadClassOrNull(SERVICE_CONNECTION_CLASS, cl)
        if (serviceConnCls != null) {
            for (method in Reflect.findMethods(serviceConnCls, "isNotificationEnabled")) {
                safely("hook CalendarCompanionServiceConnection.isNotificationEnabled") {
                    HookDsl.hookForceTrueWhen(method) { isEnabled }
                }
            }
        }

        val alarmMgrCls = Reflect.loadClassOrNull(CALENDAR_ALARM_MANAGER_CLASS, cl)
        if (alarmMgrCls != null) {
            for (method in Reflect.findMethods(alarmMgrCls, "sendDismissOrSnoozeToPhone")) {
                if (method.parameterCount != 1) continue
                safely("hook calendar AlarmManager.sendDismissOrSnoozeToPhone") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        if (isEnabled) {
                            safely("bridge watch calendar alert dismiss to AOSP CalendarAlerts") {
                                val mgr = chain.thisObject ?: return@safely
                                val alarm = chain.args.firstOrNull() ?: return@safely
                                val ctx = Reflect.getObjectField(mgr, "mContext") as? Context
                                    ?: return@safely
                                bridgeDismissToAospCalendarAlerts(ctx, alarm)
                            }
                        }
                        result
                    }
                }
            }
        }
    }

    private fun resolveAospCrossProfileUri(context: Context, uri: Uri): Uri? {
        val workUserId = findWorkProfileUserId(context) ?: return null
        val rewritten = CalendarEnhancePolicy.buildCrossProfileContentUri(uri.toString(), workUserId)
            ?: return null
        return Uri.parse(rewritten)
    }

    private fun findWorkProfileUserId(context: Context): Int? {
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager ?: return null
        val profiles = runOrNull { userManager.userProfiles } ?: return null
        if (profiles.size <= 1) return null
        val myUserId = extractUserId(Process.myUserHandle()) ?: return null
        val ids = profiles.mapNotNull(::extractUserId)
        return CalendarEnhancePolicy.selectWorkProfileUserId(myUserId, ids)
    }

    private fun extractUserId(handle: UserHandle): Int? =
        runOrNull { Reflect.callMethod(handle, "getIdentifier") as? Int }
            ?: runOrNull { handle.hashCode() }

    private fun hasReadableWorkProfileCalendar(context: Context): Boolean {
        val workUri = resolveAospCrossProfileUri(context, CalendarContract.Calendars.CONTENT_URI)
            ?: return false
        return runOrNull {
            context.contentResolver.query(
                workUri,
                arrayOf(CalendarContract.Calendars._ID),
                null,
                null,
                null,
            )?.use { cursor -> cursor.count > 0 }
        } == true
    }

    private fun bridgeDismissToAospCalendarAlerts(context: Context, alarm: Any) {
        val isDismiss = runOrNull { Reflect.callMethod(alarm, "isDismiss") as? Boolean } ?: false
        val eventId = runOrNull { Reflect.callMethod(alarm, "getEventId") as? Long } ?: 0L
        val beginMs = runOrNull { Reflect.callMethod(alarm, "getBegin") as? Long } ?: 0L
        if (!CalendarEnhancePolicy.shouldDismissCalendarAlert(isDismiss, eventId, beginMs)) {
            return
        }
        val values = ContentValues().apply {
            put(CalendarContract.CalendarAlerts.STATE, CalendarEnhancePolicy.ALERT_STATE_DISMISSED)
        }
        val updated = runOrNull {
            context.contentResolver.update(
                CalendarContract.CalendarAlerts.CONTENT_URI,
                values,
                "${CalendarContract.CalendarAlerts.EVENT_ID}=? AND ${CalendarContract.CalendarAlerts.BEGIN}=?",
                arrayOf(eventId.toString(), beginMs.toString()),
            )
        } ?: 0
        HookLog.i("watch calendar alert dismiss bridged eventId=$eventId begin=$beginMs updated=$updated")
    }
}
