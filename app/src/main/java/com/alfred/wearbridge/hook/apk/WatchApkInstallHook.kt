package com.alfred.wearbridge.hook.apk

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import com.alfred.wearbridge.core.apk.WatchApkFileNamePolicy
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Modifier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Watch-plugin hook (`watchuniteplugin` / `watch7plugin` / `waterplugin`) that bridges WearBridge's
 * local `.apk` push requests into Samsung's native `WatchFaceResourceMessenger` /
 * `WatchFaceCompanionHelper` (`application_package`) file transfer channel.
 *
 * Verified on Galaxy Watch (One UI 9 Watch / API 37):
 * - Phone sends the APK via Wi-Fi Direct (`requestSendingAppPackage`) or Wearable DataLayer
 *   Bluetooth `ChannelClient` (`/w_module_watchface/channel/application_package/<fileName>`).
 * - Watch `com.samsung.android.watch.watchface.companionhelper` wakes the watch screen and launches
 *   `Intent(ACTION_INSTALL_PACKAGE)` with its FileProvider URI — no Wireless ADB or Samsung
 *   platform signature required.
 *
 * Also fixes Samsung's silent no-op when the watch plugin lacks Wi-Fi permission by falling back
 * directly to `sendApplicationPackageViaBT("application_package", fileName)`.
 */
internal object WatchApkInstallHook {
    private const val WR_INTERFACE_CLASS =
        "com.samsung.android.companionservice.service.WRCompanionServiceInterface"
    private const val RESOURCE_MESSENGER_CLASS =
        "com.samsung.android.companionservice.watchface.resource.WatchFaceResourceMessenger"
    private const val CHANNEL_SENDER_CLASS =
        "com.samsung.android.companionservice.watchface.transaction.WatchFaceChannelSender"
    private const val TRANSPORTING_CACHE_CLASS =
        "com.samsung.android.companionservice.watchface.resource.data.WatchFaceTransportingCache"
    private const val WATCHFACE_SHARED_UTIL_CLASS =
        "com.samsung.android.plugin.sharedlib.watchface.WatchFaceSharedUtil"
    private const val VAL_APPLICATION_PACKAGE = "application_package"
    private const val ACTIVE_PUSH_TTL_MS = 10 * 60 * 1000L

    private data class ActivePush(
        val pushId: String,
        val fileName: String,
        val appName: String,
        val packageName: String,
        val startedAtMs: Long,
        val finalReported: AtomicBoolean = AtomicBoolean(false),
    )

    private val hooksInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val activePush = AtomicReference<ActivePush?>(null)
    private val appRef = AtomicReference<Application?>(null)

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-WatchApkPush").apply { isDaemon = true }
    }

    private val bridgeReceiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    fun install(target: HookTarget, app: Application) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return

        appRef.set(app)
        if (hooksInstalled.compareAndSet(false, true)) {
            installObservationHooks(target.classLoader)
        }
        registerPushReceiver(app, target.classLoader)
    }

    private fun installObservationHooks(cl: ClassLoader) {
        val messengerCls = Reflect.loadClassOrNull(RESOURCE_MESSENGER_CLASS, cl)
        if (messengerCls != null) {
            for (method in Reflect.findMethods(messengerCls, "onApplicationPackageTransferCompleted")) {
                if (method.parameterCount == 2) {
                    safely("hook WatchFaceResourceMessenger.onApplicationPackageTransferCompleted") {
                        HookRuntime.hook(method).intercept { chain ->
                            val result = chain.proceed()
                            val ok = chain.args.getOrNull(1) as? Boolean ?: false
                            onWifiDirectTransferCompleted(ok)
                            result
                        }
                    }
                }
            }
            for (method in Reflect.findMethods(messengerCls, "sendApplicationPackageViaBT")) {
                if (method.parameterCount == 2) {
                    safely("hook WatchFaceResourceMessenger.sendApplicationPackageViaBT") {
                        HookRuntime.hook(method).intercept { chain ->
                            val pkg = chain.args.getOrNull(0) as? String
                            if (pkg == VAL_APPLICATION_PACKAGE) {
                                onBluetoothFallbackStarted()
                            }
                            chain.proceed()
                        }
                    }
                }
            }
        }

        val channelSenderCls = Reflect.loadClassOrNull(CHANNEL_SENDER_CLASS, cl)
        if (channelSenderCls != null) {
            for (method in Reflect.findMethods(channelSenderCls, "onOutputClosed")) {
                if (method.parameterCount == 3) {
                    safely("hook WatchFaceChannelSender.onOutputClosed") {
                        HookRuntime.hook(method).intercept { chain ->
                            val result = chain.proceed()
                            val channel = chain.args.getOrNull(0)
                            val closeReason = (chain.args.getOrNull(1) as? Int) ?: -1
                            val errorCode = (chain.args.getOrNull(2) as? Int) ?: 0
                            onBluetoothOutputClosed(channel, closeReason, errorCode)
                            result
                        }
                    }
                }
            }
            for (method in Reflect.findMethods(channelSenderCls, "onChannelClosed")) {
                if (method.parameterCount == 3) {
                    safely("hook WatchFaceChannelSender.onChannelClosed") {
                        HookRuntime.hook(method).intercept { chain ->
                            val sender = chain.thisObject
                            val channel = chain.args.getOrNull(0)
                            val closeReason = (chain.args.getOrNull(1) as? Int) ?: -1
                            val errorCode = (chain.args.getOrNull(2) as? Int) ?: 0
                            val result = chain.proceed()
                            onBluetoothChannelClosed(sender, channel, closeReason, errorCode)
                            result
                        }
                    }
                }
            }
        }

        HookLog.i("watch apk install observation hooks installed")
    }

    private fun registerPushReceiver(app: Application, cl: ClassLoader) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter(BridgeActions.WATCH_APK_PUSH)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != BridgeActions.WATCH_APK_PUSH) return
                val uriString = intent.getStringExtra(BridgeActions.EXTRA_APK_URI)?.trim().orEmpty()
                val rawFileName = intent.getStringExtra(BridgeActions.EXTRA_APK_FILE_NAME)
                val appName = intent.getStringExtra(BridgeActions.EXTRA_APK_APP_NAME)?.trim().orEmpty()
                val packageName = intent.getStringExtra(BridgeActions.EXTRA_APK_PACKAGE_NAME)?.trim().orEmpty()
                val pushId = intent.getStringExtra(BridgeActions.EXTRA_APK_PUSH_ID)?.trim().orEmpty()
                val preferWifiDirect = intent.getBooleanExtra(BridgeActions.EXTRA_APK_PREFER_WIFI_DIRECT, true)
                val fileName = WatchApkFileNamePolicy.sanitizeFileName(rawFileName, packageName)

                HookLog.i("watch apk push received in ${app.packageName}: file=$fileName, preferWifi=$preferWifiDirect, pushId=$pushId")

                if (uriString.isEmpty()) {
                    HookLog.i("watch apk push rejected in ${app.packageName}: empty uri")
                    reportResult(
                        context = app,
                        stage = WatchApkPushStage.FAILED,
                        success = false,
                        transport = WatchApkTransport.UNKNOWN,
                        appName = appName,
                        packageName = packageName,
                        fileName = fileName,
                        detail = "收到空的 APK 地址，无法推送",
                        pushId = pushId,
                    )
                    return
                }

                val pendingResult = goAsync()
                try {
                    worker.execute {
                        try {
                            handlePush(
                                app = app,
                                cl = cl,
                                uriString = uriString,
                                fileName = fileName,
                                appName = appName,
                                packageName = packageName,
                                preferWifiDirect = preferWifiDirect,
                                pushId = pushId,
                            )
                        } catch (t: Throwable) {
                            HookLog.e("watch apk push failed ($fileName)", t)
                            reportFinal(
                                context = app,
                                push = activePush.get(),
                                success = false,
                                transport = WatchApkTransport.UNKNOWN,
                                detail = "手表插件推送 APK 失败：${t.javaClass.simpleName}: ${t.message.orEmpty()}",
                            )
                        } finally {
                            ignoreErrors { pendingResult.finish() }
                        }
                    }
                } catch (t: Throwable) {
                    HookLog.e("watch apk worker rejected ($fileName)", t)
                    ignoreErrors { pendingResult.finish() }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            app.registerReceiver(receiver, filter)
        }
        HookLog.i("watch apk push receiver registered")
    }

    private fun handlePush(
        app: Application,
        cl: ClassLoader,
        uriString: String,
        fileName: String,
        appName: String,
        packageName: String,
        preferWifiDirect: Boolean,
        pushId: String,
    ) {
        val uri = Uri.parse(uriString)
        val label = appName.ifBlank { packageName.ifBlank { fileName } }
        val push = ActivePush(
            pushId = pushId,
            fileName = fileName,
            appName = appName,
            packageName = packageName,
            startedAtMs = System.currentTimeMillis(),
        )
        activePush.set(push)

        val wrInterface = loadWrCompanionInterface(cl)
        if (wrInterface == null) {
            HookLog.i("watch apk push aborted in ${app.packageName}: WRCompanionServiceInterface not found")
            reportFinal(
                context = app,
                push = push,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                detail = "当前手表插件不支持原生 APK 推送接口（未找到 WRCompanionServiceInterface）",
            )
            return
        }

        val deviceId = queryConnectedWatchDeviceId(app, cl)
        if (deviceId.isBlank()) {
            HookLog.i("watch apk push aborted in ${app.packageName}: no connected watch deviceId")
            reportFinal(
                context = app,
                push = push,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                detail = "未检测到已连接的手表，请先确认 Galaxy Wearable 已连接手表",
            )
            return
        }

        val messenger = resolveResourceMessenger(wrInterface)
        if (messenger == null) {
            HookLog.i("watch apk push aborted in ${app.packageName}: WatchFaceResourceMessenger not initialized")
            reportFinal(
                context = app,
                push = push,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                detail = "手表插件伴侣服务尚未初始化，请先打开一次 Galaxy Wearable 后重试",
            )
            return
        }

        val canTryWifiDirect = preferWifiDirect &&
            hasPluginWifiPermission(app, cl) &&
            hasMethod(wrInterface.javaClass, "sendAPKFileToWatch", String::class.java)

        if (canTryWifiDirect) {
            if (!isUriReadable(app, uri)) {
                reportFinal(
                    context = app,
                    push = push,
                    success = false,
                    transport = WatchApkTransport.UNKNOWN,
                    detail = "手表插件无法读取安装包 URI，请重新选择 APK 文件",
                )
                return
            }
            HookLog.i("watch apk push starting via sendAPKFileToWatch ($fileName, device=$deviceId)")
            reportResult(
                context = app,
                stage = WatchApkPushStage.SENDING,
                success = null,
                transport = WatchApkTransport.WIFI_DIRECT,
                appName = appName,
                packageName = packageName,
                fileName = fileName,
                detail = "正在推送「$label」（优先 Wi-Fi Direct，失败自动回退蓝牙）…",
                pushId = push.pushId,
            )
            Reflect.callMethod(wrInterface, "sendAPKFileToWatch", uriString)
            return
        }

        // Direct Bluetooth Channel path (user chose Bluetooth-only, or plugin lacks Wi-Fi permission).
        val stagedFile = copyUriToPluginFilesDir(app, uri, fileName)
        if (stagedFile == null) {
            reportFinal(
                context = app,
                push = push,
                success = false,
                transport = WatchApkTransport.BLUETOOTH,
                detail = "复制安装包到手表插件目录失败，请重新选择 APK 文件",
            )
            return
        }

        updateTransportingCacheUri(cl, Uri.fromFile(stagedFile))
        val reasonSuffix = if (preferWifiDirect) "（插件未授 Wi-Fi 权限，已自动改走蓝牙通道）" else "（蓝牙通道）"
        HookLog.i("watch apk push starting via Bluetooth channel ($fileName, ${stagedFile.length()} bytes)")
        reportResult(
            context = app,
            stage = WatchApkPushStage.SENDING,
            success = null,
            transport = WatchApkTransport.BLUETOOTH,
            appName = appName,
            packageName = packageName,
            fileName = fileName,
            detail = "正在推送「$label」$reasonSuffix…",
            pushId = push.pushId,
        )
        Reflect.callMethod(messenger, "sendApplicationPackageViaBT", VAL_APPLICATION_PACKAGE, fileName)
    }

    private fun onWifiDirectTransferCompleted(success: Boolean) {
        val push = currentLivePush() ?: return
        val app = appRef.get() ?: return
        if (success) {
            val label = push.appName.ifBlank { push.packageName.ifBlank { push.fileName } }
            HookLog.i("watch apk Wi-Fi Direct transfer completed: ${push.fileName}")
            reportFinal(
                context = app,
                push = push,
                success = true,
                transport = WatchApkTransport.WIFI_DIRECT,
                detail = "「$label」已通过 Wi-Fi Direct 推送至手表，请在手表屏幕点击「安装」确认",
            )
        } else {
            HookLog.i("watch apk Wi-Fi Direct transfer failed, waiting for BT fallback: ${push.fileName}")
        }
    }

    private fun onBluetoothFallbackStarted() {
        val push = currentLivePush() ?: return
        if (push.finalReported.get()) return
        val app = appRef.get() ?: return
        val label = push.appName.ifBlank { push.packageName.ifBlank { push.fileName } }
        HookLog.i("watch apk Bluetooth channel transfer active: ${push.fileName}")
        reportResult(
            context = app,
            stage = WatchApkPushStage.SENDING,
            success = null,
            transport = WatchApkTransport.BLUETOOTH,
            appName = push.appName,
            packageName = push.packageName,
            fileName = push.fileName,
            detail = "正在通过蓝牙通道传输「$label」到手表…",
            pushId = push.pushId,
        )
    }

    private fun onBluetoothOutputClosed(channel: Any?, closeReason: Int, errorCode: Int) {
        val path = runOrNull { Reflect.callMethod(channel ?: return, "getPath") as? String }
        if (!WatchApkFileNamePolicy.isApplicationPackageChannelPath(path)) return

        val push = currentLivePush() ?: return
        val app = appRef.get() ?: return
        val label = push.appName.ifBlank { push.packageName.ifBlank { push.fileName } }
        HookLog.i("watch apk BT onOutputClosed: reason=$closeReason, error=$errorCode, path=$path")

        if (closeReason == 0) {
            reportFinal(
                context = app,
                push = push,
                success = true,
                transport = WatchApkTransport.BLUETOOTH,
                detail = "「$label」已通过蓝牙推送至手表，请在手表屏幕点击「安装」确认",
            )
        } else if (closeReason != 4) {
            // Reason 4 (CONNECTION_TIMEOUT) may be retried inside WatchFaceChannelSender.onChannelClosed.
            val reasonText = WatchApkFileNamePolicy.formatChannelCloseReason(closeReason, errorCode)
            reportFinal(
                context = app,
                push = push,
                success = false,
                transport = WatchApkTransport.BLUETOOTH,
                detail = "蓝牙推送「$label」失败：$reasonText",
            )
        }
    }

    private fun onBluetoothChannelClosed(sender: Any?, channel: Any?, closeReason: Int, errorCode: Int) {
        val path = runOrNull { Reflect.callMethod(channel ?: return, "getPath") as? String }
        if (!WatchApkFileNamePolicy.isApplicationPackageChannelPath(path)) return

        val push = currentLivePush() ?: return
        if (push.finalReported.get()) return
        val app = appRef.get() ?: return
        val label = push.appName.ifBlank { push.packageName.ifBlank { push.fileName } }
        HookLog.i("watch apk BT onChannelClosed: reason=$closeReason, error=$errorCode, path=$path")

        if (closeReason == 4 && sender != null) {
            val retryCount = runOrNull { Reflect.getObjectField(sender, "retryCount") as? Int } ?: 0
            val maxRetry = runOrNull { Reflect.getObjectField(sender, "maxCountRetry") as? Int } ?: 0
            if (maxRetry > 0 && retryCount < maxRetry) {
                reportResult(
                    context = app,
                    stage = WatchApkPushStage.SENDING,
                    success = null,
                    transport = WatchApkTransport.BLUETOOTH,
                    appName = push.appName,
                    packageName = push.packageName,
                    fileName = push.fileName,
                    detail = "蓝牙通道超时，手表插件正在自动重试（$retryCount/$maxRetry）…",
                    pushId = push.pushId,
                )
                return
            }
        }

        if (closeReason == 0 || closeReason == 2) {
            reportFinal(
                context = app,
                push = push,
                success = true,
                transport = WatchApkTransport.BLUETOOTH,
                detail = "「$label」已通过蓝牙推送至手表，请在手表屏幕点击「安装」确认",
            )
        } else {
            val reasonText = WatchApkFileNamePolicy.formatChannelCloseReason(closeReason, errorCode)
            reportFinal(
                context = app,
                push = push,
                success = false,
                transport = WatchApkTransport.BLUETOOTH,
                detail = "蓝牙推送「$label」失败：$reasonText",
            )
        }
    }

    private fun currentLivePush(): ActivePush? {
        val push = activePush.get() ?: return null
        if (System.currentTimeMillis() - push.startedAtMs > ACTIVE_PUSH_TTL_MS) {
            activePush.compareAndSet(push, null)
            return null
        }
        return push
    }

    private fun loadWrCompanionInterface(cl: ClassLoader): Any? {
        val cls = Reflect.loadClassOrNull(WR_INTERFACE_CLASS, cl) ?: return null
        return runOrNull { Reflect.getStaticObjectField(cls, "INSTANCE") }
    }

    private fun resolveResourceMessenger(wrInterface: Any): Any? {
        val wfCompanion = runOrNull { Reflect.callMethod(wrInterface, "getWatchFaceCompanion") }
            ?: runOrNull {
                val set = Reflect.getStaticObjectField(wrInterface.javaClass, "mCompanionSet")
                set?.let { Reflect.callMethod(it, "getWatchface") }
            }
            ?: return null
        return runOrNull { Reflect.callMethod(wfCompanion, "getWatchFaceResourceMessenger") }
    }

    private fun queryConnectedWatchDeviceId(app: Application, cl: ClassLoader): String {
        val utilCls = Reflect.loadClassOrNull(WATCHFACE_SHARED_UTIL_CLASS, cl) ?: return ""
        val method = Reflect.findMatchingMethod(utilCls) {
            it.name == "getDeviceID" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java
        } ?: return ""
        return runOrNull { method.invoke(null, app) as? String }.orEmpty().trim()
    }

    private fun hasPluginWifiPermission(app: Application, cl: ClassLoader): Boolean {
        val utilCls = Reflect.loadClassOrNull(WATCHFACE_SHARED_UTIL_CLASS, cl) ?: return false
        val permMethod = Reflect.findMatchingMethod(utilCls) {
            it.name == "wifiPermission" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java
        } ?: return false
        val hasMethod = Reflect.findMatchingMethod(utilCls) {
            it.name == "hasPermission" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 2 &&
                it.parameterTypes[0] == Context::class.java &&
                it.parameterTypes[1] == String::class.java
        } ?: return false
        val perm = runOrNull { permMethod.invoke(null, app) as? String } ?: return false
        return runOrNull { hasMethod.invoke(null, app, perm) as? Boolean } ?: false
    }

    private fun hasMethod(cls: Class<*>, name: String, vararg paramTypes: Class<*>): Boolean =
        runOrNull { Reflect.findMethodExact(cls, name, *paramTypes) } != null

    private fun isUriReadable(app: Application, uri: Uri): Boolean = try {
        app.contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (t: Throwable) {
        HookLog.e("watch apk uri not readable: $uri", t)
        false
    }

    private fun copyUriToPluginFilesDir(app: Application, uri: Uri, fileName: String): File? {
        val dest = File(app.filesDir, fileName)
        return try {
            app.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                    output.flush()
                }
            } ?: return null
            if (dest.isFile && dest.length() > 0L) dest else null
        } catch (t: Throwable) {
            HookLog.e("copyUriToPluginFilesDir failed ($fileName)", t)
            ignoreErrors { dest.delete() }
            null
        }
    }

    private fun updateTransportingCacheUri(cl: ClassLoader, fileUri: Uri) {
        ignoreErrors {
            val cacheCls = Reflect.loadClassOrNull(TRANSPORTING_CACHE_CLASS, cl) ?: return
            val instance = Reflect.getStaticObjectField(cacheCls, "INSTANCE") ?: return
            Reflect.callMethod(instance, "setAppPackageUri", fileUri)
        }
    }

    private fun reportFinal(
        context: Context,
        push: ActivePush?,
        success: Boolean,
        transport: WatchApkTransport,
        detail: String,
    ) {
        if (push != null && !push.finalReported.compareAndSet(false, true)) return
        reportResult(
            context = context,
            stage = if (success) WatchApkPushStage.SENT else WatchApkPushStage.FAILED,
            success = success,
            transport = transport,
            appName = push?.appName.orEmpty(),
            packageName = push?.packageName.orEmpty(),
            fileName = push?.fileName.orEmpty(),
            detail = detail,
            pushId = push?.pushId.orEmpty(),
        )
    }

    private fun reportResult(
        context: Context,
        stage: WatchApkPushStage,
        success: Boolean?,
        transport: WatchApkTransport,
        appName: String,
        packageName: String,
        fileName: String,
        detail: String,
        pushId: String = "",
    ) {
        ignoreErrors {
            context.sendBroadcast(
                Intent(BridgeActions.WATCH_APK_INSTALL_RESULT).apply {
                    component = bridgeReceiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(BridgeActions.EXTRA_SOURCE, context.packageName)
                    if (pushId.isNotEmpty()) {
                        putExtra(BridgeActions.EXTRA_APK_PUSH_ID, pushId)
                    }
                    putExtra(BridgeActions.EXTRA_APK_STAGE, stage.name)
                    if (success != null) {
                        putExtra(BridgeActions.EXTRA_APK_SUCCESS, success)
                    }
                    putExtra(BridgeActions.EXTRA_APK_TRANSPORT, transport.name)
                    putExtra(BridgeActions.EXTRA_APK_APP_NAME, appName)
                    putExtra(BridgeActions.EXTRA_APK_PACKAGE_NAME, packageName)
                    putExtra(BridgeActions.EXTRA_APK_FILE_NAME, fileName)
                    putExtra(BridgeActions.EXTRA_MESSAGE, detail)
                    putExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
                },
            )
        }
    }
}
