package com.alfred.wearbridge.hook.unlock

import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Modifier

/**
 * Samsung Pay / Smart Card Gear (`com.samsung.android.samsungpay.gear`) hooks:
 * - device check unlock (5.x & 8.x),
 * - Galaxy Store update-check bypass,
 * - provisioning account-token step skip.
 */
internal object SamsungPayGearHook {
    private const val SPAY_COMMON_UTILS = "com.samsung.android.samsungpay.gear.common.SpayCommonUtils"
    private const val SPAY_VALIDITY = "com.samsung.android.sdk.samsungpay.v2.SpayValidity"
    private const val UPDATE_MANAGER = "com.samsung.android.samsungpay.gear.common.update.SpayUpdateManager"
    private const val RESULTS_LISTENER = "$UPDATE_MANAGER\$ResultsListener"
    private const val BASE_NOTICE =
        "com.samsung.android.samsungpay.gear.common.update.AppVersionTableFetcher\$Notice"
    private const val NOTICE = "$UPDATE_MANAGER\$Notice"
    private const val SIGN_IN_STATE =
        "com.samsung.android.samsungpay.gear.ui.provisioning.state.ProvisioningStateSamsungAccountSignIn"

    fun installDeviceUnlock(target: HookTarget) {
        if (target.packageName != PackageNames.SPAY_GEAR) return
        val cl = target.classLoader
        var installed = 0

        safely("pay gear common") {
            val cls = Reflect.loadClass(SPAY_COMMON_UTILS, cl)
            // 8.0.x uses s(); 5.x uses u() (cached Build.MANUFACTURER check).
            val methods = cls.declaredMethods.filter {
                !it.isSynthetic &&
                    it.name in setOf("s", "u") &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            }
            if (methods.isEmpty()) error("SpayCommonUtils device check not found")
            methods.forEach { HookRuntime.hook(it).intercept { true } }
            installed++
        }

        safely("pay gear validity") {
            val cls = Reflect.loadClass(SPAY_VALIDITY, cl)
            val method = Reflect.findMethodExact(cls, "isSamsungDevice")
            HookRuntime.hook(method).intercept { true }
            installed++
        }

        HookLog.i("Samsung Pay gear device checks unlocked ($installed/2)")
    }

    fun installUpdateCheckBypass(target: HookTarget) {
        if (target.packageName != PackageNames.SPAY_GEAR) return
        val cl = target.classLoader

        val manager = Reflect.loadClass(UPDATE_MANAGER, cl)
        val method = Reflect.findMatchingMethod(manager) {
            it.name == "getAvailableUpdates" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 2
        } ?: error("SpayUpdateManager.getAvailableUpdates not found")

        val listenerCls = Reflect.loadClass(RESULTS_LISTENER, cl)
        val onSuccess = listenerCls.methods.firstOrNull {
            it.name == "onSuccess" && it.parameterCount == 3
        }?.apply { isAccessible = true } ?: error("ResultsListener.onSuccess not found")

        val baseNoticeCls = Reflect.loadClass(BASE_NOTICE, cl)
        val noticeCls = Reflect.loadClass(NOTICE, cl)
        val baseNoticeCtor = Reflect.findConstructorExact(baseNoticeCls)
        val noticeCtor = Reflect.findConstructorExact(noticeCls, baseNoticeCls)

        HookRuntime.hook(method).intercept { chain ->
            safely("pay gear update bypass") {
                val notice = noticeCtor.newInstance(baseNoticeCtor.newInstance())
                onSuccess.invoke(chain.args[1], false, null, notice)
            }
            null
        }
        HookLog.i("Samsung Pay gear update check disabled")
    }

    fun installAccountSkip(target: HookTarget) {
        if (target.packageName != PackageNames.SPAY_GEAR) return
        val cl = target.classLoader

        val stateCls = Reflect.loadClass(SIGN_IN_STATE, cl)
        val getAccessToken = Reflect.findMethodExact(stateCls, "getAccessToken")
        val mainHandler = Handler(Looper.getMainLooper())

        HookRuntime.hook(getAccessToken).intercept { chain ->
            val state = chain.thisObject ?: return@intercept null
            mainHandler.post {
                ignoreErrors {
                    Reflect.callMethod(state, "dismissCircleProgress\$SamsungPayForGear_release")
                }
                safely("pay gear account skip") {
                    Reflect.callMethod(state, "runToNextState")
                    HookLog.i("Samsung Pay gear account check skipped")
                }
            }
            null
        }
        HookLog.i("Samsung Pay gear account check bypass installed")
    }
}
