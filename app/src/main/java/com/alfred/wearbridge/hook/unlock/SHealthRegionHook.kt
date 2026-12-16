package com.alfred.wearbridge.hook.unlock

import android.content.Context
import android.content.pm.PackageManager
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.io.InputStream
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Samsung Health (`com.sec.android.app.shealth`) region restriction bypass:
 * 1. Pins the static `(Context) -> Boolean` China-account predicate (`l6i.z` in 7.1.4.003) to false.
 * 2. Unblocks Google Play Services Wearable transport when `GmsWearableHelper` (`nmd.e` in
 *    7.1.4.003) rejects communication on a China-SIM device solely because China Wear OS LE
 *    (`com.google.android.wearable.app.cn`) is absent while `com.google.android.gms` is enabled.
 */
internal object SHealthRegionHook {
    private val CHINA_ACCOUNT_PREDICATE_CANDIDATES = listOf(
        "l6i" to "z", // 7.1.4.003
        "wun" to "t0", // 7.1.0.038
    )
    private const val WEAR_OS_LISTENER_CLASS =
        "com.samsung.android.app.shealth.wearable.service.WearOsListenerService"
    private const val GMS_CHANNEL_CLASS = "com.google.android.gms.wearable.ChannelClient\$Channel"
    private const val FALLBACK_HELPER_CLASS = "nmd"
    private const val GMS_PACKAGE = "com.google.android.gms"

    fun install(target: HookTarget) {
        if (target.packageName != PackageNames.SHEALTH) return

        safely("SHealth china account") { installChinaAccountBypass(target.classLoader) }
        safely("SHealth GMS wearable transport") {
            installGmsWearableTransportFix(target.classLoader)
        }
    }

    private fun installChinaAccountBypass(cl: ClassLoader) {
        val method = findChinaAccountPredicate(cl)
            ?: error("China account predicate not found in $CHINA_ACCOUNT_PREDICATE_CANDIDATES")
        HookDsl.hookProceedThenReturn(method, false)
        HookLog.i(
            "Samsung Health account region forced non-CN " +
                "(${method.declaringClass.name}.${method.name})",
        )
    }

    private fun installGmsWearableTransportFix(cl: ClassLoader) {
        val helperClass = Reflect.loadClassOrNull(WEAR_OS_LISTENER_CLASS, cl)
            ?.let { resolveGmsWearableHelper(it) }
            ?: Reflect.loadClassOrNull(FALLBACK_HELPER_CLASS, cl)
            ?: error("GmsWearableHelper class not found")
        val method = findTransportUnavailableMethod(helperClass)
            ?: error("GmsWearableHelper availability check not found in ${helperClass.name}")
        val contextField = findContextField(helperClass)
            ?: error("GmsWearableHelper context field not found in ${helperClass.name}")

        HookRuntime.hook(method).intercept { chain ->
            val originalBlocked = (chain.proceed() as? Boolean) ?: true
            if (!originalBlocked) return@intercept false

            val context = chain.thisObject?.let { receiver ->
                runOrNull { contextField.get(receiver) as? Context }
            } ?: return@intercept true
            val gmsEnabled = isPackageEnabled(context.packageManager, GMS_PACKAGE)
            shouldReportTransportUnavailable(originalBlocked = true, gmsEnabled = gmsEnabled)
        }
        HookLog.i(
            "Samsung Health GMS wearable transport fallback installed " +
                "(${helperClass.name}.${method.name})",
        )
    }

    private fun findChinaAccountPredicate(cl: ClassLoader): Method? {
        for ((className, methodName) in CHINA_ACCOUNT_PREDICATE_CANDIDATES) {
            val cls = Reflect.loadClassOrNull(className, cl) ?: continue
            val method = Reflect.findMatchingMethod(cls) {
                it.name == methodName &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Context::class.java &&
                    Reflect.isBooleanType(it.returnType)
            }
            if (method != null) return method
        }
        return null
    }

    internal fun resolveGmsWearableHelper(
        listenerClass: Class<*>,
        channelTypeName: String = GMS_CHANNEL_CLASS,
    ): Class<*>? = listenerClass.declaredMethods
        .firstOrNull { method ->
            !method.isSynthetic &&
                method.parameterCount == 3 &&
                method.parameterTypes[0] == InputStream::class.java &&
                method.parameterTypes[1].name == channelTypeName
        }
        ?.parameterTypes
        ?.get(2)

    internal fun findTransportUnavailableMethod(helperClass: Class<*>): Method? =
        Reflect.findMatchingMethod(helperClass) {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }

    internal fun findContextField(helperClass: Class<*>): Field? =
        helperClass.declaredFields
            .firstOrNull { field ->
                !field.isSynthetic &&
                    !Modifier.isStatic(field.modifiers) &&
                    Context::class.java.isAssignableFrom(field.type)
            }
            ?.apply { isAccessible = true }

    internal fun shouldReportTransportUnavailable(
        originalBlocked: Boolean,
        gmsEnabled: Boolean,
    ): Boolean = originalBlocked && !gmsEnabled

    private fun isPackageEnabled(pm: PackageManager, packageName: String): Boolean = try {
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            .applicationInfo
            ?.enabled == true
    } catch (_: Throwable) {
        false
    }
}
