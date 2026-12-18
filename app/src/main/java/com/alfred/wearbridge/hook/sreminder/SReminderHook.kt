package com.alfred.wearbridge.hook.sreminder

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.sreminder.SReminderBridgeContract
import com.alfred.wearbridge.core.sreminder.SReminderEntryCodec
import com.alfred.wearbridge.core.sreminder.SReminderSyncEntry
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * LSPosed hook for Samsung Assistant CN (`com.samsung.android.app.sreminder`, verified against
 * `9.2.12.4` in `tmp/sreminder/jadx`):
 *
 * 1. **HyperOS / Non-Samsung Compatibility & Activation Unlocks**:
 *    - Spoofs `ro.csc.country_code` -> `"CHINA"` in `com.samsung.android.common.util.e.G(Context, String)`
 *      so non-Samsung ROMs pass the China region check cleanly.
 *    - Relaxes `GmsWearableHelper.e()` (which otherwise hard-checks `com.google.android.wearable.app.cn`)
 *      to accept either `com.google.android.wearable.app.cn` OR `com.google.android.gms`.
 *    - Ensures `com.samsung.android.common.util.o.m()` (`is_activate`), watch activation MMKV flags
 *      (`key_is_activated_watch*`, `key_should_sync_pkg_tracking_data`), and card capability gates
 *      (`chinaspec_pkgtracking`, `flight_reservation`, `train_reservation`) report active/supported so
 *      the phone <-> watch `/samsung_assistant/capability` handshake and `eo.a.e(gmsNodeId)` sync
 *      succeed even without Samsung One UI onboarding.
 *
 * 2. **HyperOS Express & Itinerary Injection into Native Watch Sync (`co.a` / `eo.a`)**:
 *    - Hooks `a(String gmsId): List<eo.b>` on all 4 native watch sync features:
 *      - `wearable_pkg_tracking` (`PkgTrackingSyncFeature`)
 *      - `wearable_train` (`train.wearable.a`)
 *      - `wearable_flight` (`flight.wearable.a`)
 *      - `wearable_taxi` (`taxi.wearable.a`)
 *      merging WearBridge-injected HyperOS items (`eo.b(key, featureName, json)`) alongside any native
 *      Samsung Assistant cards.
 *    - Hooks `c(Context, ArrayList)` (`onDeleteItem`) so dismissing an injected card on the watch
 *      cleanly removes it from WearBridge's cache instead of crashing against Samsung's native DB.
 *    - Listens for explicit broadcasts from WearBridge (`ACTION_SYNC_PUSH`, `ACTION_SYNC_REMOVE`,
 *      `ACTION_TRIGGER_SYNC`), persists active cards in app-private `SharedPreferences`, triggers
 *      `co.a.d(featureName).d()` (`syncAllConnectedNode()`), and reports connected watch node +
 *      item counts back to WearBridge's `BridgeReceiver`.
 */
internal object SReminderHook {
    private const val SYS_PROP_UTIL_CLASS = "com.samsung.android.common.util.e"
    private const val USER_PROFILE_UTIL_CLASS = "com.samsung.android.common.util.o"
    private const val MMKV_UTIL_CLASS = "com.samsung.android.common.util.l"
    private const val CARD_GATE_UTIL_CLASS =
        "com.samsung.android.app.sreminder.cardproviders.common.utils.f"
    private const val GMS_WEARABLE_HELPER_CLASS =
        "com.samsung.android.app.sreminder.wearable.message.gms.GmsWearableHelper"
    private const val SYNC_REGISTRY_CLASS = "co.a"
    private const val SYNC_NODE_LISTENER_CLASS = "co.c"
    private const val SYNC_ITEM_CLASS = "eo.b"
    private const val DEVICE_STATUS_MANAGER_CLASS =
        "com.samsung.android.app.sreminder.wearable.message.node.WearableDeviceStatusManager"
    private const val SEM_VERSION_UTIL_CLASS =
        "com.samsung.android.app.sreminder.common.util.y"
    private const val AI_FEATURE_UTIL_CLASS = "bk.b"
    private const val GOODLOCK_MINI_ASSISTANT_CLASS = "yl.a"
    private const val SEM_SA_SYS_PROPS_CLASS =
        "com.samsung.android.app.sreminder.se.widget.SemSASystemProperties"
    private const val APP_ICON_UTIL_CLASS =
        "com.samsung.android.app.sreminder.common.util.d"
    private const val AUDIO_UTIL_CLASS =
        "com.samsung.android.app.sreminder.common.util.g0"
    private const val QR_UTIL_CLASS =
        "com.samsung.android.qrcodescankit.utils.Util"
    private const val LIFE_SERVICE_MANAGER_CLASS =
        "com.samsung.android.reminder.service.lifeservice.b"
    private const val SEC_CALENDAR_FEATURES_CLASS =
        "com.samsung.android.calendar.secfeature.SECCalendarFeatures"
    private const val CHN_SEC_CALENDAR_FEATURES_CLASS =
        "com.samsung.android.calendar.secfeature.CHN_SECCalendarFeatures"
    private const val BAIDU_WALK_HELPER_CLASS =
        "com.samsung.android.app.sreminder.common.baidu.walk.a\$a"
    private const val MY_PAGE_BADGE_HELPER_CLASS =
        "com.samsung.android.app.sreminder.mypage.q"
    private const val RECORD_NOTI_PERM_CLASS =
        "com.samsung.android.app.sreminder.miniassistant.record.i"
    private const val NFC_CAST_UTIL_CLASS =
        "com.samsung.android.app.sreminder.nfc.cast.e"

    private val hasSemPlatformInt: Boolean by lazy {
        try {
            Build.VERSION::class.java.getDeclaredField("SEM_PLATFORM_INT")
            true
        } catch (_: Throwable) {
            false
        }
    }

    private val hasSemFloatingFeature: Boolean by lazy {
        runOrNull { Class.forName("com.samsung.android.feature.SemFloatingFeature") } != null
    }

    private val hasSemCscFeature: Boolean by lazy {
        runOrNull { Class.forName("com.samsung.android.feature.SemCscFeature") } != null
    }

    private val hasSemSystemProperties: Boolean by lazy {
        runOrNull { Class.forName("android.os.SemSystemProperties") } != null
    }

    private val hasSemWindowManager: Boolean by lazy {
        runOrNull { Class.forName("com.samsung.android.view.SemWindowManager") } != null
    }

    @Volatile
    private var cachedChnCalendarFeatures: Any? = null

    private val FEATURE_CLASS_MAP: Map<String, String> = linkedMapOf(
        SReminderBridgeContract.FEATURE_EXPRESS to
            "com.samsung.android.app.sreminder.cardproviders.festival.pkgtracking.wearable.PkgTrackingSyncFeature",
        SReminderBridgeContract.FEATURE_TRAIN to
            "com.samsung.android.app.sreminder.cardproviders.reservation.train.wearable.a",
        SReminderBridgeContract.FEATURE_FLIGHT to
            "com.samsung.android.app.sreminder.cardproviders.reservation.flight.wearable.a",
        SReminderBridgeContract.FEATURE_TAXI to
            "com.samsung.android.app.sreminder.cardproviders.reservation.taxi.wearable.a",
    )

    private val UNLOCKED_CARD_NAMES = setOf(
        "chinaspec_pkgtracking",
        "flight_reservation",
        "train_reservation",
    )

    private const val CACHE_PREFS = "wearbridge_sreminder_injected_v1"
    private const val KEY_CACHE_PREFIX = "items_"

    private val earlyInstalled = AtomicBoolean(false)
    private val appInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)

    private val appContextRef = AtomicReference<Context?>(null)
    private val classLoaderRef = AtomicReference<ClassLoader?>(null)

    /** featureName -> (itemKey -> SReminderSyncEntry) */
    private val injectedStore = ConcurrentHashMap<String, ConcurrentHashMap<String, SReminderSyncEntry>>()

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-SReminder").apply { isDaemon = true }
    }

    private val bridgeReceiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    private val isEnabled: Boolean
        get() = HookConfig.current().sreminderBridgeEnabled

    fun installEarly(target: HookTarget) {
        if (target.packageName != PackageNames.SREMINDER) return
        classLoaderRef.set(target.classLoader)
        if (!earlyInstalled.compareAndSet(false, true)) return

        val cl = target.classLoader
        hookNonSamsungCompatibility(cl)
        hookChinaCscSpoof(cl)
        hookGmsWearableAvailability(cl)
        hookActivationAndFeatureGates(cl)
        hookWearableSyncFeatures(cl)
        hookWatchConnectionCallbacks(cl)

        HookLog.i("SReminderHook early hooks installed in ${target.processName}")
    }

    fun install(target: HookTarget, app: Application) {
        if (target.packageName != PackageNames.SREMINDER) return
        val appCtx = app.applicationContext ?: app
        appContextRef.set(appCtx)
        classLoaderRef.set(target.classLoader)

        if (!appInstalled.compareAndSet(false, true)) return

        loadPersistedCache(appCtx)
        if (target.processName == PackageNames.SREMINDER) {
            registerBridgeReceiver(appCtx, target.classLoader)
            // Kick wearable node discovery shortly after app startup so watch connects passively.
            Handler(Looper.getMainLooper()).postDelayed(
                {
                    if (isEnabled) {
                        worker.execute {
                            safely("SReminder initial reconnect") {
                                triggerWearableReconnect(target.classLoader)
                                reportStatus(appCtx, target.classLoader, "三星生活助手 Hook 已就绪")
                            }
                        }
                    }
                },
                3_500L,
            )
        }
        HookLog.i("SReminderHook initialized in ${target.processName}")
    }

    /**
     * Guards direct Samsung One UI / SEM framework references (`Build.VERSION.SEM_PLATFORM_INT`,
     * `SemFloatingFeature`, `SemSystemProperties`, `SemWindowManager`, `sem*` APIs) that throw
     * `NoSuchFieldError` / `NoClassDefFoundError` / `NoSuchMethodError` on non-Samsung ROMs such
     * as HyperOS. Runs unconditionally whenever Samsung Assistant is in LSPosed scope so the app
     * remains stable even when the bridge toggle is off.
     */
    private fun hookNonSamsungCompatibility(cl: ClassLoader) {
        // 1. common.util.y: b() & c() read Build.VERSION.SEM_PLATFORM_INT directly; d() calls
        //    LayoutParams.semAddExtensionFlags() while only catching Exception (not Error).
        Reflect.loadClassOrNull(SEM_VERSION_UTIL_CLASS, cl)?.let { cls ->
            if (!hasSemPlatformInt) {
                for (methodName in listOf("b", "c")) {
                    safely("hook common.util.y.$methodName() SEM_PLATFORM_INT guard") {
                        val method = Reflect.findMatchingMethod(cls) { m ->
                            m.name == methodName &&
                                Modifier.isStatic(m.modifiers) &&
                                m.parameterCount == 0 &&
                                Reflect.isBooleanType(m.returnType)
                        } ?: return@safely
                        HookRuntime.hook(method).intercept { false }
                    }
                }
            }
            safely("hook common.util.y.d(LayoutParams) semAddExtensionFlags guard") {
                val method = Reflect.findMethodExact(cls, "d", WindowManager.LayoutParams::class.java)
                HookRuntime.hook(method).intercept { chain ->
                    try {
                        chain.proceed()
                    } catch (e: LinkageError) {
                        HookLog.i("SReminderHook: suppressed LinkageError in common.util.y.d: ${e.message}")
                        null
                    }
                }
            }
        }

        // 2. bk.b (AI / TranslationAssistant feature checks): calls y.b() and SemFloatingFeature.
        if (!hasSemPlatformInt || !hasSemFloatingFeature) {
            Reflect.loadClassOrNull(AI_FEATURE_UTIL_CLASS, cl)?.let { cls ->
                for (methodName in listOf("b", "c", "d")) {
                    safely("hook bk.b.$methodName() SemFloatingFeature guard") {
                        val method = Reflect.findMatchingMethod(cls) { m ->
                            m.name == methodName &&
                                Modifier.isStatic(m.modifiers) &&
                                m.parameterCount == 0 &&
                                Reflect.isBooleanType(m.returnType)
                        } ?: return@safely
                        HookRuntime.hook(method).intercept { false }
                    }
                }
            }
        }

        // 3. yl.a.h() (GoodLock mini assistant check): reads Build.VERSION.SEM_PLATFORM_INT directly.
        if (!hasSemPlatformInt) {
            Reflect.loadClassOrNull(GOODLOCK_MINI_ASSISTANT_CLASS, cl)?.let { cls ->
                safely("hook yl.a.h() SEM_PLATFORM_INT guard") {
                    val method = Reflect.findMatchingMethod(cls) { m ->
                        m.name == "h" &&
                            Modifier.isStatic(m.modifiers) &&
                            m.parameterCount == 0 &&
                            Reflect.isBooleanType(m.returnType)
                    } ?: return@safely
                    HookRuntime.hook(method).intercept { false }
                }
            }
        }

        // 4. SemSASystemProperties.get(String): fallback to android.os.SystemProperties when absent.
        if (!hasSemSystemProperties) {
            Reflect.loadClassOrNull(SEM_SA_SYS_PROPS_CLASS, cl)?.let { cls ->
                safely("hook SemSASystemProperties.get(String)") {
                    val method = Reflect.findMethodExact(cls, "get", String::class.java)
                    HookRuntime.hook(method).intercept { chain ->
                        val key = chain.args.getOrNull(0) as? String ?: return@intercept ""
                        readSystemPropertyFallback(key)
                    }
                }
            }
        }

        // 5. common.util.d.a(PackageManager, String): catches Exception only, misses NoSuchMethodError
        //    on PackageManager.semGetApplicationIconForIconTray.
        Reflect.loadClassOrNull(APP_ICON_UTIL_CLASS, cl)?.let { cls ->
            safely("hook common.util.d.a(PackageManager, String)") {
                val method = Reflect.findMethodExact(
                    cls,
                    "a",
                    PackageManager::class.java,
                    String::class.java,
                )
                HookRuntime.hook(method).intercept { chain ->
                    try {
                        chain.proceed()
                    } catch (_: LinkageError) {
                        val pm = chain.args.getOrNull(0) as? PackageManager
                        val pkg = chain.args.getOrNull(1) as? String
                        if (pm != null && pkg != null) runOrNull { pm.getApplicationIcon(pkg) } else null
                    }
                }
            }
        }

        // 6. common.util.g0.a(Context): catches NoSuchMethodException (not Error) on semGetRingerModeInternal.
        Reflect.loadClassOrNull(AUDIO_UTIL_CLASS, cl)?.let { cls ->
            safely("hook common.util.g0.a(Context)") {
                val method = Reflect.findMethodExact(cls, "a", Context::class.java)
                HookRuntime.hook(method).intercept { chain ->
                    try {
                        chain.proceed()
                    } catch (_: LinkageError) {
                        val ctx = chain.args.getOrNull(0) as? Context
                        (ctx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.ringerMode ?: -1
                    }
                }
            }
        }

        // 7. qrcodescankit.utils.Util: SemFloatingFeature / SemSystemProperties / SemWindowManager.
        Reflect.loadClassOrNull(QR_UTIL_CLASS, cl)?.let { cls ->
            val guards = listOf(
                Triple("isDeviceForFoldable", !hasSemFloatingFeature, false),
                Triple("isDeviceForTablet", !hasSemSystemProperties, false),
                Triple("isFolded", !hasSemWindowManager, false),
            )
            for ((name, shouldGuard, fallback) in guards) {
                if (!shouldGuard) continue
                safely("hook qrcodescankit.Util.$name()") {
                    val method = Reflect.findMatchingMethod(cls) { m ->
                        m.name == name &&
                            Modifier.isStatic(m.modifiers) &&
                            m.parameterCount == 0 &&
                            Reflect.isBooleanType(m.returnType)
                    } ?: return@safely
                    HookRuntime.hook(method).intercept { fallback }
                }
            }
        }

        // 8. lifeservice.b.h(Context, LifeServiceInfo, boolean): directly accesses SemFloatingFeature
        //    and Build.VERSION.SEM_PLATFORM_INT while loading the life service catalog.
        if (!hasSemPlatformInt || !hasSemFloatingFeature) {
            Reflect.loadClassOrNull(LIFE_SERVICE_MANAGER_CLASS, cl)?.let { cls ->
                safely("hook lifeservice.b.h() LinkageError guard") {
                    val method = Reflect.findMatchingMethod(cls) { m ->
                        m.name == "h" &&
                            !Modifier.isStatic(m.modifiers) &&
                            m.parameterCount == 3 &&
                            m.parameterTypes[0] == Context::class.java &&
                            Reflect.isBooleanType(m.parameterTypes[2])
                    } ?: return@safely
                    HookRuntime.hook(method).intercept { chain ->
                        try {
                            chain.proceed()
                        } catch (e: LinkageError) {
                            HookLog.i("SReminderHook: suppressed LinkageError in lifeservice.b.h: ${e.message}")
                            null
                        }
                    }
                }
            }
        }

        // 9. SECCalendarFeatures.getInstance(): calls SemCscFeature directly; return CHN features on non-Samsung.
        if (!hasSemCscFeature) {
            Reflect.loadClassOrNull(SEC_CALENDAR_FEATURES_CLASS, cl)?.let { baseCls ->
                safely("hook SECCalendarFeatures.getInstance()") {
                    val method = Reflect.findMatchingMethod(baseCls) { m ->
                        m.name == "getInstance" &&
                            Modifier.isStatic(m.modifiers) &&
                            m.parameterCount == 0
                    } ?: return@safely
                    HookRuntime.hook(method).intercept {
                        cachedChnCalendarFeatures ?: synchronized(this@SReminderHook) {
                            cachedChnCalendarFeatures ?: (
                                runOrNull {
                                    Reflect.loadClassOrNull(CHN_SEC_CALENDAR_FEATURES_CLASS, cl)
                                        ?.getDeclaredConstructor()
                                        ?.apply { isAccessible = true }
                                        ?.newInstance()
                                } ?: runOrNull {
                                    baseCls.getDeclaredConstructor()
                                        .apply { isAccessible = true }
                                        .newInstance()
                                }
                            ).also { instance ->
                                cachedChnCalendarFeatures = instance
                                if (instance != null) {
                                    ignoreErrors { Reflect.setStaticObjectField(baseCls, "sInstance", instance) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 10. common.baidu.walk.a$a.b(): calls SemWindowManager.getInstance() directly.
        if (!hasSemWindowManager) {
            Reflect.loadClassOrNull(BAIDU_WALK_HELPER_CLASS, cl)?.let { cls ->
                safely("hook baidu.walk.a\$a.b() SemWindowManager guard") {
                    val method = Reflect.findMatchingMethod(cls) { m ->
                        m.name == "b" &&
                            Modifier.isStatic(m.modifiers) &&
                            m.parameterCount == 0 &&
                            Reflect.isBooleanType(m.returnType)
                    } ?: return@safely
                    HookRuntime.hook(method).intercept { false }
                }
            }
        }

        // 11. mypage.q.b(): references dk.a whose <clinit> calls SemSystemProperties.get() directly.
        if (!hasSemSystemProperties) {
            Reflect.loadClassOrNull(MY_PAGE_BADGE_HELPER_CLASS, cl)?.let { cls ->
                safely("hook mypage.q.b() dk.a SemSystemProperties guard") {
                    val method = Reflect.findMatchingMethod(cls) { m ->
                        m.name == "b" &&
                            !Modifier.isStatic(m.modifiers) &&
                            m.parameterCount == 0
                    } ?: return@safely
                    HookRuntime.hook(method).intercept { chain ->
                        try {
                            chain.proceed()
                        } catch (e: LinkageError) {
                            HookLog.i("SReminderHook: suppressed LinkageError in mypage.q.b: ${e.message}")
                            null
                        }
                    }
                }
            }
        }

        // 12. miniassistant.record.i.c(Context): calls PackageManager.semGetPermissionFlags().
        Reflect.loadClassOrNull(RECORD_NOTI_PERM_CLASS, cl)?.let { cls ->
            safely("hook miniassistant.record.i.c(Context) semGetPermissionFlags guard") {
                val method = Reflect.findMethodExact(cls, "c", Context::class.java)
                HookRuntime.hook(method).intercept { chain ->
                    try {
                        chain.proceed()
                    } catch (_: LinkageError) {
                        true
                    }
                }
            }
        }

        // 13. nfc.cast.e.b/c(Context): catches Exception only, misses LinkageError on SemDesktopModeManager / semGetWifiDisplayStatus.
        Reflect.loadClassOrNull(NFC_CAST_UTIL_CLASS, cl)?.let { cls ->
            for (methodName in listOf("b", "c")) {
                safely("hook nfc.cast.e.$methodName(Context)") {
                    val method = Reflect.findMethodExact(cls, methodName, Context::class.java)
                    HookRuntime.hook(method).intercept { chain ->
                        try {
                            chain.proceed()
                        } catch (_: LinkageError) {
                            false
                        }
                    }
                }
            }
        }
    }

    private fun readSystemPropertyFallback(key: String): String {
        return runOrNull {
            val cls = Class.forName("android.os.SystemProperties")
            Reflect.callStaticMethod(cls, "get", key, "") as? String
        } ?: ""
    }

    private fun hookChinaCscSpoof(cl: ClassLoader) {
        val utilCls = Reflect.loadClassOrNull(SYS_PROP_UTIL_CLASS, cl) ?: return
        safely("hook common.util.e.G for ro.csc.country_code") {
            val method = Reflect.findMethodExact(utilCls, "G", Context::class.java, String::class.java)
            HookRuntime.hook(method).intercept { chain ->
                val result = chain.proceed() as? String
                val key = chain.args.getOrNull(1) as? String
                if (isEnabled && key == "ro.csc.country_code" && result.isNullOrBlank()) {
                    "CHINA"
                } else {
                    result
                }
            }
        }
    }

    private fun hookGmsWearableAvailability(cl: ClassLoader) {
        val helperCls = Reflect.loadClassOrNull(GMS_WEARABLE_HELPER_CLASS, cl) ?: return
        safely("hook GmsWearableHelper.e()") {
            val method = Reflect.findMatchingMethod(helperCls) { m ->
                Modifier.isStatic(m.modifiers) &&
                    m.parameterCount == 0 &&
                    Reflect.isBooleanType(m.returnType)
            } ?: return@safely
            HookRuntime.hook(method).intercept { chain ->
                val disabled = (chain.proceed() as? Boolean) ?: true
                if (!disabled || !isEnabled) return@intercept disabled
                val ctx = appContextRef.get() ?: resolveCurrentApplication()
                if (ctx != null && isAnyWearGmsAvailable(ctx)) {
                    false
                } else {
                    disabled
                }
            }
        }
    }

    private fun hookActivationAndFeatureGates(cl: ClassLoader) {
        // 1. UserProfile.m() -> true so `is_activate` sent in capability/instant-connect is true.
        Reflect.loadClassOrNull(USER_PROFILE_UTIL_CLASS, cl)?.let { cls ->
            safely("hook common.util.o.m()") {
                val method = Reflect.findMatchingMethod(cls) { m ->
                    m.name == "m" &&
                        Modifier.isStatic(m.modifiers) &&
                        m.parameterCount == 0 &&
                        Reflect.isBooleanType(m.returnType)
                } ?: return@safely
                HookRuntime.hook(method).intercept { chain ->
                    if (isEnabled) true else chain.proceed()
                }
            }
        }

        // 2. MMKV bool helper l.h(String key, boolean def): unlock watch activation & pkg tracking gate.
        Reflect.loadClassOrNull(MMKV_UTIL_CLASS, cl)?.let { cls ->
            safely("hook common.util.l.h(String, boolean)") {
                val method = Reflect.findMethodExact(
                    cls,
                    "h",
                    String::class.java,
                    Boolean::class.javaPrimitiveType!!,
                )
                HookRuntime.hook(method).intercept { chain ->
                    val key = chain.args.getOrNull(0) as? String
                    if (isEnabled && key != null &&
                        (key.startsWith("key_is_activated_watch") ||
                            key == "key_should_sync_pkg_tracking_data")
                    ) {
                        true
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        // 3. Card gate utils f.b(Context, String) & f.c(Context, String, String).
        Reflect.loadClassOrNull(CARD_GATE_UTIL_CLASS, cl)?.let { cls ->
            safely("hook cardproviders.common.utils.f.b") {
                val methodB = Reflect.findMethodExact(
                    cls,
                    "b",
                    Context::class.java,
                    String::class.java,
                )
                HookRuntime.hook(methodB).intercept { chain ->
                    val cardName = chain.args.getOrNull(1) as? String
                    if (isEnabled && cardName in UNLOCKED_CARD_NAMES) true else chain.proceed()
                }
            }
            safely("hook cardproviders.common.utils.f.c") {
                val methodC = Reflect.findMethodExact(
                    cls,
                    "c",
                    Context::class.java,
                    String::class.java,
                    String::class.java,
                )
                HookRuntime.hook(methodC).intercept { chain ->
                    val cardName = chain.args.getOrNull(2) as? String
                    if (isEnabled && cardName in UNLOCKED_CARD_NAMES) true else chain.proceed()
                }
            }
        }
    }

    private fun hookWearableSyncFeatures(cl: ClassLoader) {
        val syncItemCls = Reflect.loadClassOrNull(SYNC_ITEM_CLASS, cl) ?: run {
            HookLog.e("SReminderHook: eo.b class not found; cannot hook sync features")
            return
        }
        val syncItemCtor = runOrNull {
            Reflect.findConstructorExact(
                syncItemCls,
                String::class.java,
                String::class.java,
                String::class.java,
            )
        } ?: return

        for ((featureName, className) in FEATURE_CLASS_MAP) {
            val featureCls = Reflect.loadClassOrNull(className, cl) ?: continue

            // Hook getAllValidItem: List<eo.b> a(String gmsId)
            safely("hook $featureName a(String)") {
                val getItemsMethod = Reflect.findMatchingMethod(featureCls) { m ->
                    m.name == "a" &&
                        !Modifier.isStatic(m.modifiers) &&
                        m.parameterCount == 1 &&
                        m.parameterTypes[0] == String::class.java &&
                        List::class.java.isAssignableFrom(m.returnType)
                } ?: return@safely

                HookRuntime.hook(getItemsMethod).intercept { chain ->
                    val originalList = try {
                        @Suppress("UNCHECKED_CAST")
                        (chain.proceed() as? List<Any?>)?.filterNotNull().orEmpty()
                    } catch (t: Throwable) {
                        HookLog.e("SReminderHook: original $featureName.a() threw; using injected only", t)
                        emptyList()
                    }
                    if (!isEnabled) return@intercept originalList

                    val injected = activeEntriesFor(featureName)
                    if (injected.isEmpty()) return@intercept originalList

                    val merged = ArrayList<Any>(originalList.size + injected.size)
                    val injectedKeys = HashSet<String>(injected.size)
                    for (entry in injected) {
                        val eoItem = runOrNull {
                            syncItemCtor.newInstance(entry.key, entry.featureName, entry.contentJson)
                        } ?: continue
                        merged.add(eoItem)
                        injectedKeys.add(entry.key)
                    }
                    for (orig in originalList) {
                        val origKey = runOrNull { Reflect.callMethod(orig, "getKey") as? String }
                        if (origKey == null || origKey !in injectedKeys) {
                            merged.add(orig)
                        }
                    }
                    HookLog.i(
                        "SReminderHook: $featureName returning ${merged.size} items " +
                            "(injected=${injectedKeys.size}, native=${merged.size - injectedKeys.size})",
                    )
                    merged
                }
            }

            // Hook onDeleteItem: void c(Context, ArrayList)
            safely("hook $featureName c(Context, ArrayList)") {
                val deleteMethod = Reflect.findMatchingMethod(featureCls) { m ->
                    m.name == "c" &&
                        !Modifier.isStatic(m.modifiers) &&
                        m.parameterCount == 2 &&
                        m.parameterTypes[0] == Context::class.java &&
                        ArrayList::class.java.isAssignableFrom(m.parameterTypes[1])
                } ?: return@safely

                HookRuntime.hook(deleteMethod).intercept { chain ->
                    if (!isEnabled) return@intercept chain.proceed()
                    @Suppress("UNCHECKED_CAST")
                    val items = chain.args.getOrNull(1) as? ArrayList<Any?>
                        ?: return@intercept chain.proceed()
                    val featureMap = injectedStore[featureName]
                    if (featureMap.isNullOrEmpty()) return@intercept chain.proceed()

                    val remainingForNative = ArrayList<Any?>()
                    var removedAny = false
                    for (item in items) {
                        val key = item?.let { runOrNull { Reflect.callMethod(it, "getKey") as? String } }
                        if (key != null && featureMap.remove(key) != null) {
                            removedAny = true
                            HookLog.i("SReminderHook: watch dismissed injected $featureName key=$key")
                        } else {
                            remainingForNative.add(item)
                        }
                    }
                    if (removedAny) {
                        appContextRef.get()?.let { ctx ->
                            persistFeatureCache(ctx, featureName)
                            reportStatus(ctx, cl, "手表端已移除 $featureName 卡片")
                        }
                    }
                    if (remainingForNative.isEmpty()) {
                        return@intercept null
                    }
                    val modifiedArgs = arrayOf(chain.args[0], remainingForNative)
                    chain.proceed(modifiedArgs)
                }
            }
        }
    }

    private fun hookWatchConnectionCallbacks(cl: ClassLoader) {
        val listenerCls = Reflect.loadClassOrNull(SYNC_NODE_LISTENER_CLASS, cl) ?: return
        for (methodName in listOf("a", "b", "c", "e")) {
            safely("hook co.c.$methodName(String)") {
                val method = Reflect.findMatchingMethod(listenerCls) { m ->
                    m.name == methodName &&
                        !Modifier.isStatic(m.modifiers) &&
                        m.parameterCount == 1 &&
                        m.parameterTypes[0] == String::class.java
                } ?: return@safely
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val gmsId = chain.args.getOrNull(0) as? String
                    val ctx = appContextRef.get()
                    if (ctx != null) {
                        worker.execute {
                            safely("SReminder report connection event $methodName") {
                                val detail = when (methodName) {
                                    "c" -> "手表生活助手已断开"
                                    else -> "手表生活助手已连接（$gmsId）"
                                }
                                reportStatus(ctx, cl, detail)
                            }
                        }
                    }
                    result
                }
            }
        }
    }

    private fun registerBridgeReceiver(context: Context, cl: ClassLoader) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        val filter = IntentFilter().apply {
            addAction(SReminderBridgeContract.ACTION_SYNC_PUSH)
            addAction(SReminderBridgeContract.ACTION_SYNC_REMOVE)
            addAction(SReminderBridgeContract.ACTION_TRIGGER_SYNC)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val action = intent.action ?: return
                val pending = goAsync()
                try {
                    worker.execute {
                        try {
                            when (action) {
                                SReminderBridgeContract.ACTION_SYNC_PUSH -> handleSyncPush(appContext, cl, intent)
                                SReminderBridgeContract.ACTION_SYNC_REMOVE -> handleSyncRemove(appContext, cl, intent)
                                SReminderBridgeContract.ACTION_TRIGGER_SYNC -> handleTriggerSync(appContext, cl)
                            }
                        } catch (t: Throwable) {
                            HookLog.e("SReminderHook receiver failed for $action", t)
                        } finally {
                            ignoreErrors { pending.finish() }
                        }
                    }
                } catch (t: Throwable) {
                    HookLog.e("SReminderHook worker rejected $action", t)
                    ignoreErrors { pending.finish() }
                }
            }
        }
        safely("register SReminder bridge receiver") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(receiver, filter)
            }
            HookLog.i("SReminderHook bridge receiver registered")
        }
    }

    private fun handleSyncPush(context: Context, cl: ClassLoader, intent: Intent) {
        if (!isEnabled) return
        val feature = intent.getStringExtra(SReminderBridgeContract.EXTRA_FEATURE)?.takeIf { it.isNotBlank() }
            ?: return
        val itemsJson = intent.getStringExtra(SReminderBridgeContract.EXTRA_ITEMS_JSON)
        val entries = SReminderEntryCodec.decodeList(itemsJson)

        val map = injectedStore.computeIfAbsent(feature) { ConcurrentHashMap() }
        map.clear()
        val now = System.currentTimeMillis()
        for (entry in entries) {
            if (entry.expiresAtMs > now) {
                map[entry.key] = entry
            }
        }
        persistFeatureCache(context, feature)

        val synced = triggerFeatureSync(cl, feature)
        val detail = if (synced) {
            "已触发 $feature 同步（${map.size} 条）"
        } else {
            "已缓存 $feature（${map.size} 条），等待手表连接"
        }
        HookLog.i("SReminderHook: $detail")
        reportStatus(context, cl, detail)
    }

    private fun handleSyncRemove(context: Context, cl: ClassLoader, intent: Intent) {
        val feature = intent.getStringExtra(SReminderBridgeContract.EXTRA_FEATURE)?.takeIf { it.isNotBlank() }
            ?: return
        val key = intent.getStringExtra(SReminderBridgeContract.EXTRA_ITEM_KEY)?.takeIf { it.isNotBlank() }
            ?: return
        injectedStore[feature]?.remove(key)
        persistFeatureCache(context, feature)
        triggerFeatureSync(cl, feature)
        reportStatus(context, cl, "已移除 $feature/$key")
    }

    private fun handleTriggerSync(context: Context, cl: ClassLoader) {
        if (!isEnabled) {
            reportStatus(context, cl, "生活助手桥接开关已关闭")
            return
        }
        triggerWearableReconnect(cl)
        var anySynced = false
        for (feature in SReminderBridgeContract.ALL_FEATURES) {
            if (triggerFeatureSync(cl, feature)) {
                anySynced = true
            }
        }
        val detail = if (anySynced) "已向手表生活助手触发全量同步" else "已请求重连手表节点"
        HookLog.i("SReminderHook: $detail")
        reportStatus(context, cl, detail)
    }

    private fun triggerWearableReconnect(cl: ClassLoader) {
        safely("WearableDeviceStatusManager.f() reconnect") {
            val mgrCls = Reflect.loadClassOrNull(DEVICE_STATUS_MANAGER_CLASS, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(mgrCls) { m ->
                m.name == "f" && Modifier.isStatic(m.modifiers) && m.parameterCount == 0
            } ?: return@safely
            method.invoke(null)
        }
    }

    private fun triggerFeatureSync(cl: ClassLoader, featureName: String): Boolean {
        return runOrNull {
            val registryCls = Reflect.loadClassOrNull(SYNC_REGISTRY_CLASS, cl) ?: return@runOrNull false
            val lookupMethod = Reflect.findMatchingMethod(registryCls) { m ->
                m.name == "d" &&
                    Modifier.isStatic(m.modifiers) &&
                    m.parameterCount == 1 &&
                    m.parameterTypes[0] == String::class.java
            } ?: return@runOrNull false
            val featureObj = lookupMethod.invoke(null, featureName) ?: return@runOrNull false
            val syncAllMethod = Reflect.findMatchingMethod(featureObj.javaClass) { m ->
                m.name == "d" && !Modifier.isStatic(m.modifiers) && m.parameterCount == 0
            } ?: return@runOrNull false
            syncAllMethod.invoke(featureObj)
            true
        } ?: false
    }

    private fun readConnectedNodeInfo(cl: ClassLoader): Pair<String, String>? {
        return runOrNull {
            val mgrCls = Reflect.loadClassOrNull(DEVICE_STATUS_MANAGER_CLASS, cl) ?: return@runOrNull null
            val nodes = Reflect.getStaticObjectField(mgrCls, "f17836a") as? Collection<*>
                ?: return@runOrNull null
            val first = nodes.firstOrNull() ?: return@runOrNull null
            val gmsId = runOrNull { Reflect.getObjectField(first, "f17841c") as? String }.orEmpty()
            val name = runOrNull { Reflect.getObjectField(first, "f17840b") as? String }.orEmpty()
            if (gmsId.isBlank()) null else (gmsId to name)
        }
    }

    private fun reportStatus(context: Context, cl: ClassLoader, detail: String) {
        val node = readConnectedNodeInfo(cl)
        try {
            context.sendBroadcast(
                Intent(SReminderBridgeContract.ACTION_STATUS_REPORT).apply {
                    component = bridgeReceiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(SReminderBridgeContract.EXTRA_WATCH_CONNECTED, node != null)
                    putExtra(SReminderBridgeContract.EXTRA_NODE_ID, node?.first)
                    putExtra(SReminderBridgeContract.EXTRA_NODE_NAME, node?.second)
                    putExtra(
                        SReminderBridgeContract.EXTRA_EXPRESS_COUNT,
                        activeEntriesFor(SReminderBridgeContract.FEATURE_EXPRESS).size,
                    )
                    putExtra(
                        SReminderBridgeContract.EXTRA_TRAIN_COUNT,
                        activeEntriesFor(SReminderBridgeContract.FEATURE_TRAIN).size,
                    )
                    putExtra(
                        SReminderBridgeContract.EXTRA_FLIGHT_COUNT,
                        activeEntriesFor(SReminderBridgeContract.FEATURE_FLIGHT).size,
                    )
                    putExtra(
                        SReminderBridgeContract.EXTRA_TAXI_COUNT,
                        activeEntriesFor(SReminderBridgeContract.FEATURE_TAXI).size,
                    )
                    putExtra(SReminderBridgeContract.EXTRA_DETAIL, detail)
                    putExtra(SReminderBridgeContract.EXTRA_TIMESTAMP_MS, System.currentTimeMillis())
                },
            )
        } catch (t: Throwable) {
            HookLog.e("SReminderHook: failed to report status", t)
        }
    }

    private fun activeEntriesFor(featureName: String): List<SReminderSyncEntry> {
        val map = injectedStore[featureName] ?: return emptyList()
        val now = System.currentTimeMillis()
        val out = ArrayList<SReminderSyncEntry>(map.size)
        val expired = ArrayList<String>()
        for ((k, v) in map) {
            if (v.expiresAtMs > now) {
                out.add(v)
            } else {
                expired.add(k)
            }
        }
        for (k in expired) {
            map.remove(k)
        }
        return out
    }

    private fun loadPersistedCache(context: Context) {
        safely("load SReminder injected cache") {
            val prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            for (feature in SReminderBridgeContract.ALL_FEATURES) {
                val raw = prefs.getString("$KEY_CACHE_PREFIX$feature", null) ?: continue
                val decoded = SReminderEntryCodec.decodeList(raw)
                val map = injectedStore.computeIfAbsent(feature) { ConcurrentHashMap() }
                for (entry in decoded) {
                    if (entry.expiresAtMs > now) {
                        map[entry.key] = entry
                    }
                }
            }
        }
    }

    private fun persistFeatureCache(context: Context, featureName: String) {
        safely("persist SReminder injected cache $featureName") {
            val entries = activeEntriesFor(featureName)
            val encoded = SReminderEntryCodec.encodeList(entries)
            context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("$KEY_CACHE_PREFIX$featureName", encoded)
                .apply()
        }
    }

    private fun isAnyWearGmsAvailable(context: Context): Boolean {
        val pm = context.packageManager ?: return false
        for (pkg in listOf("com.google.android.wearable.app.cn", "com.google.android.gms")) {
            val enabled = runOrNull {
                pm.getPackageInfo(pkg, 0).applicationInfo?.enabled == true
            } ?: false
            if (enabled) return true
        }
        return false
    }

    private fun resolveCurrentApplication(): Application? = runOrNull {
        val atCls = Class.forName("android.app.ActivityThread")
        Reflect.callStaticMethod(atCls, "currentApplication") as? Application
    }
}
