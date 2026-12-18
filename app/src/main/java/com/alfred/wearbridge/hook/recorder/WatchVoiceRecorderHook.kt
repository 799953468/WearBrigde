package com.alfred.wearbridge.hook.recorder

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Galaxy Wearable plugin (`watchuniteplugin` / `watch7plugin` / `waterplugin`) Voice Recorder
 * enhancement hook verified against `_re/jadx_all`:
 *
 * 1. Unlocks AOSP `WifiP2pManager` Wi-Fi Direct high-speed transfer by scoping
 *    `VoiceRecorderUtils.isSamSungDevice() -> true` strictly to
 *    `VoiceRecorderSynchronizer.isWifiP2PAvailable(Context)` via a [ThreadLocal] guard
 *    (keeping `VoiceRecorderUtils.isKoreaModel()` safely `false` so `SemSystemProperties` is
 *    never invoked).
 * 2. Protects `VoiceRecorderWifiDirect.setAllowWifiScan(boolean)` against any uncaught
 *    `Throwable`/`LinkageError` on non-Samsung ROMs.
 * 3. Suppresses the Samsung VoiceNote update notification (`checkUpdateVersionVoiceRecorder` &
 *    `VoiceRecorderNotificationController.showUpdate`).
 * 4. Broadcasts [MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED] to WearBridge whenever a
 *    watch recording finishes transferring over either Bluetooth (`handleReceiveFileSuccess`) or
 *    Wi-Fi Direct (`VoiceRecorderFileServerAsyncTask.receive` -> `VoiceRecorderScanner.startScan`).
 */
internal object WatchVoiceRecorderHook {
    private const val UTILS_CLASS =
        "com.samsung.android.companionapps.voicerecorder.util.VoiceRecorderUtils"
    private const val SYNCHRONIZER_CLASS =
        "com.samsung.android.companionapps.voicerecorder.helper.VoiceRecorderSynchronizer"
    private const val WIFI_DIRECT_CLASS =
        "com.samsung.android.companionapps.voicerecorder.helper.VoiceRecorderWifiDirect"
    private const val NOTIFICATION_CTRL_CLASS =
        "com.samsung.android.companionapps.voicerecorder.util.VoiceRecorderNotificationController"
    private const val SCANNER_CLASS =
        "com.samsung.android.companionapps.voicerecorder.helper.VoiceRecorderScanner"
    private const val COMPANION_APPS_APP_CLASS =
        "com.samsung.android.companionapps.CompanionAppsApplication"

    private const val DEDUP_WINDOW_MS = 10_000L

    private val installed = AtomicBoolean(false)
    private val inWifiP2pCheck = ThreadLocal<Boolean>()
    private val cachedContextRef = AtomicReference<Context?>(null)
    private val recentDispatches = ConcurrentHashMap<String, Long>()

    private val bridgeReceiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    private fun isEnhanceEnabled(): Boolean = runOrNull {
        HookRuntime.remotePreferences().getBoolean(
            MediaBridgeContract.KEY_VOICE_RECORDER_ENHANCE_ENABLED,
            MediaBridgeContract.DEFAULT_VOICE_RECORDER_ENHANCE_ENABLED,
        )
    } ?: MediaBridgeContract.DEFAULT_VOICE_RECORDER_ENHANCE_ENABLED

    private fun isMiImportEnabled(): Boolean = runOrNull {
        HookRuntime.remotePreferences().getBoolean(
            MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT,
            MediaBridgeContract.DEFAULT_VOICE_RECORDER_MI_IMPORT,
        )
    } ?: MediaBridgeContract.DEFAULT_VOICE_RECORDER_MI_IMPORT

    fun install(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return
        if (!installed.compareAndSet(false, true)) return

        val cl = target.classLoader
        hookUtilsIsSamsungDevice(cl)
        hookSynchronizer(cl)
        hookWifiDirectSetAllowScan(cl)
        hookNotificationShowUpdate(cl)
        hookScanner(cl)
        HookLog.i("watch voice recorder hooks installed in ${target.processName}")
    }

    private fun hookUtilsIsSamsungDevice(cl: ClassLoader) {
        safely("hook VoiceRecorderUtils.isSamSungDevice") {
            val utilsCls = Reflect.loadClassOrNull(UTILS_CLASS, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(utilsCls) {
                it.name == "isSamSungDevice" &&
                    it.parameterCount == 0 &&
                    Reflect.isBooleanType(it.returnType)
            } ?: return@safely

            HookRuntime.hook(method).intercept { chain ->
                if (inWifiP2pCheck.get() == true && isEnhanceEnabled()) {
                    true
                } else {
                    chain.proceed()
                }
            }
        }
    }

    private fun hookSynchronizer(cl: ClassLoader) {
        val syncCls = Reflect.loadClassOrNull(SYNCHRONIZER_CLASS, cl) ?: return

        // 1. Scope VoiceRecorderUtils.isSamSungDevice() -> true strictly to isWifiP2PAvailable(Context).
        safely("hook VoiceRecorderSynchronizer.isWifiP2PAvailable") {
            val method = Reflect.findMethodExact(syncCls, "isWifiP2PAvailable", Context::class.java)
            HookRuntime.hook(method).intercept { chain ->
                (chain.args.getOrNull(0) as? Context)?.let { captureContext(it) }
                if (!isEnhanceEnabled()) return@intercept chain.proceed()
                inWifiP2pCheck.set(true)
                try {
                    chain.proceed()
                } finally {
                    inWifiP2pCheck.remove()
                }
            }
        }

        // 2. Suppress Samsung VoiceNote update prompt dialog/notification.
        safely("hook VoiceRecorderSynchronizer.checkUpdateVersionVoiceRecorder") {
            val method = Reflect.findMatchingMethod(syncCls) {
                it.name == "checkUpdateVersionVoiceRecorder" && it.parameterCount == 0
            } ?: return@safely
            HookRuntime.hook(method).intercept { chain ->
                if (isEnhanceEnabled()) {
                    HookLog.i("voice recorder: suppressed checkUpdateVersionVoiceRecorder")
                    null
                } else {
                    chain.proceed()
                }
            }
        }

        // 3. Bluetooth transfer completion fallback notification (deduplicated with VoiceRecorderScanner).
        safely("hook VoiceRecorderSynchronizer.handleReceiveFileSuccess") {
            val method = Reflect.findMethodExact(
                syncCls,
                "handleReceiveFileSuccess",
                Context::class.java,
                String::class.java,
            )
            HookRuntime.hook(method).intercept { chain ->
                val ctx = chain.args.getOrNull(0) as? Context
                if (ctx != null) captureContext(ctx)

                val result = chain.proceed()
                if (isMiImportEnabled()) {
                    safely("voice recorder notify from handleReceiveFileSuccess") {
                        val pathAndName = resolveLatestWatchRecording(cl)
                        if (pathAndName != null) {
                            val (sourcePath, fileName) = pathAndName
                            val file = File(sourcePath)
                            if (file.isFile && file.length() > 0L) {
                                dispatchRecordingReceived(
                                    context = resolveContext(cl),
                                    sourcePath = sourcePath,
                                    fileName = fileName,
                                )
                            }
                        }
                    }
                }
                result
            }
        }
    }

    private fun hookWifiDirectSetAllowScan(cl: ClassLoader) {
        safely("hook VoiceRecorderWifiDirect.setAllowWifiScan") {
            val cls = Reflect.loadClassOrNull(WIFI_DIRECT_CLASS, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "setAllowWifiScan" &&
                    it.parameterCount == 1 &&
                    Reflect.isBooleanType(it.parameterTypes[0])
            } ?: return@safely

            HookRuntime.hook(method).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: Throwable) {
                    // SemWifiManager is absent on non-Samsung ROMs; keep AOSP WifiP2pManager running.
                    null
                }
            }
        }
    }

    private fun hookNotificationShowUpdate(cl: ClassLoader) {
        safely("hook VoiceRecorderNotificationController.showUpdate") {
            val cls = Reflect.loadClassOrNull(NOTIFICATION_CTRL_CLASS, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "showUpdate" && it.parameterCount == 0
            } ?: return@safely

            HookRuntime.hook(method).intercept { chain ->
                if (isEnhanceEnabled()) {
                    HookLog.i("voice recorder: suppressed VoiceRecorderNotificationController.showUpdate")
                    null
                } else {
                    chain.proceed()
                }
            }
        }
    }

    private fun hookScanner(cl: ClassLoader) {
        val scannerCls = Reflect.loadClassOrNull(SCANNER_CLASS, cl) ?: return

        safely("hook VoiceRecorderScanner.<init>") {
            val ctor = Reflect.findConstructorExact(scannerCls, Context::class.java)
            HookRuntime.hook(ctor).intercept { chain ->
                (chain.args.getOrNull(0) as? Context)?.let { captureContext(it) }
                chain.proceed()
            }
        }

        // Both Bluetooth (`handleReceiveFileSuccess`) and Wi-Fi Direct (`VoiceRecorderFileServerAsyncTask.receive`)
        // invoke `VoiceRecorderScanner.startScan(finalPath)` right after renaming and verifying non-corruption.
        safely("hook VoiceRecorderScanner.startScan") {
            val method = Reflect.findMethodExact(scannerCls, "startScan", String::class.java)
            HookRuntime.hook(method).intercept { chain ->
                val filePath = chain.args.getOrNull(0) as? String
                val result = chain.proceed()
                if (!filePath.isNullOrBlank() && isMiImportEnabled()) {
                    val fileName = filePath.substringAfterLast('/')
                    if (fileName.isNotEmpty() && !fileName.startsWith(".")) {
                        dispatchRecordingReceived(
                            context = resolveContext(cl),
                            sourcePath = filePath,
                            fileName = fileName,
                        )
                    }
                }
                result
            }
        }
    }

    private fun resolveLatestWatchRecording(cl: ClassLoader): Pair<String, String>? {
        val utilsCls = Reflect.loadClassOrNull(UTILS_CLASS, cl) ?: return null
        val companion = Reflect.getStaticFieldByType(
            utilsCls,
            setOf("$UTILS_CLASS\$Companion"),
            "Companion",
            "INSTANCE",
        ) ?: return null
        val utilsInstance = runOrNull { Reflect.callMethod(companion, "getInstance") } ?: return null
        val parentPath = runOrNull { Reflect.callMethod(utilsInstance, "getParentPath") as? String }
            ?: return null
        val fileName = runOrNull { Reflect.callMethod(utilsInstance, "getFileName") as? String }
            ?.takeIf { it.isNotBlank() && !it.startsWith(".") }
            ?: return null
        val normalizedParent = if (parentPath.endsWith("/")) parentPath else "$parentPath/"
        return (normalizedParent + fileName) to fileName
    }

    private fun captureContext(context: Context) {
        cachedContextRef.set(context.applicationContext ?: context)
    }

    private fun resolveContext(cl: ClassLoader): Context? {
        cachedContextRef.get()?.let { return it }
        val appFromCompanion = runOrNull {
            val cls = Reflect.loadClassOrNull(COMPANION_APPS_APP_CLASS, cl) ?: return@runOrNull null
            val instance = Reflect.getStaticFieldByType(
                cls,
                setOf(COMPANION_APPS_APP_CLASS),
                "INSTANCE",
            ) ?: return@runOrNull null
            Reflect.callMethod(instance, "getMApplication") as? Application
        }
        if (appFromCompanion != null) {
            captureContext(appFromCompanion)
            return appFromCompanion
        }
        val appFromActivityThread = runOrNull {
            val atCls = Class.forName("android.app.ActivityThread")
            Reflect.callStaticMethod(atCls, "currentApplication") as? Application
        }
        if (appFromActivityThread != null) {
            captureContext(appFromActivityThread)
        }
        return appFromActivityThread
    }

    private fun dispatchRecordingReceived(
        context: Context?,
        sourcePath: String,
        fileName: String,
    ) {
        if (context == null) {
            HookLog.e("voice recorder: context unavailable, cannot broadcast $fileName")
            return
        }
        val now = System.currentTimeMillis()
        val prev = recentDispatches.put(sourcePath, now)
        if (prev != null && now - prev < DEDUP_WINDOW_MS) {
            return
        }
        if (recentDispatches.size > 32) {
            recentDispatches.entries.removeIf { now - it.value > DEDUP_WINDOW_MS }
        }

        try {
            context.sendBroadcast(
                Intent(MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED).apply {
                    component = bridgeReceiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(MediaBridgeContract.EXTRA_SOURCE_PATH, sourcePath)
                    putExtra(MediaBridgeContract.EXTRA_FILE_NAME, fileName)
                },
            )
            HookLog.i("voice recorder: broadcast received recording $fileName")
        } catch (t: Throwable) {
            HookLog.e("voice recorder: failed to broadcast $fileName", t)
        }
    }
}
