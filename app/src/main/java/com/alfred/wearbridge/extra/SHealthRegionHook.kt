package com.alfred.wearbridge.extra

import android.content.Context
import com.alfred.wearbridge.hook.HookLog
import com.alfred.wearbridge.hook.HookRuntime
import com.alfred.wearbridge.hook.HookTarget
import com.alfred.wearbridge.hook.Reflect
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Samsung Health account-region restriction bypass.
 *
 * Samsung Health used to decide the "service country" from the phone's purchase region (CSC); it
 * now uses the Samsung account's country. When that country is China, the home dashboard shows the
 * "Features limited for Chinese accounts" popup and the OOBE closes the app with the
 * "phone must be purchased in the account's country" error.
 *
 * Both checks go through the same predicate, a static `(Context) -> Boolean` helper that compares
 * the account country code with "CN" (in 7.1.4.003 it is R8-merged into `l6i.z`). This pins it to
 * false for Samsung Health only, so the app treats the account as a regular supported region.
 */
object SHealthRegionHook {
    private const val TAG = "[WatchSleepDnd]"
    private const val PKG = "com.sec.android.app.shealth"
    private const val PREDICATE_CLASS = "l6i"
    private const val PREDICATE_METHOD = "z"

    fun install(target: HookTarget) {
        if (target.packageName != PKG) return

        val method = findChinaAccountPredicate(target.classLoader)
            ?: error("China account predicate not found in $PREDICATE_CLASS")
        HookRuntime.hook(method).intercept { chain ->
            chain.proceed()
            false
        }
        HookLog.raw(
            "$TAG Samsung Health account region forced non-CN " +
                "(${method.declaringClass.name}.${method.name})"
        )
    }

    /** Finds a static `boolean (Context)` method; the obfuscated name is checked first. */
    private fun findChinaAccountPredicate(cl: ClassLoader): Method? {
        val cls = Reflect.loadClassOrNull(PREDICATE_CLASS, cl) ?: return null
        // The merged class has several static (Context) -> boolean helpers; only the named one is
        // the China-account predicate, so do not guess another one.
        return cls.declaredMethods.firstOrNull {
            it.name == PREDICATE_METHOD &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java &&
                (it.returnType == Boolean::class.javaPrimitiveType ||
                    it.returnType == Boolean::class.javaObjectType)
        }?.apply { isAccessible = true }
    }
}
