package com.alfred.wearbridge.hook.unlock

import android.content.Context
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Samsung Health (`com.sec.android.app.shealth`) China-account region restriction bypass.
 * Pins the static `(Context) -> Boolean` China-account predicate (`l6i.z` in 7.1.4.003) to false.
 */
internal object SHealthRegionHook {
    private const val PREDICATE_CLASS = "l6i"
    private const val PREDICATE_METHOD = "z"

    fun install(target: HookTarget) {
        if (target.packageName != PackageNames.SHEALTH) return

        val method = findChinaAccountPredicate(target.classLoader)
            ?: error("China account predicate not found in $PREDICATE_CLASS")
        HookDsl.hookProceedThenReturn(method, false)
        HookLog.i(
            "Samsung Health account region forced non-CN " +
                "(${method.declaringClass.name}.${method.name})",
        )
    }

    private fun findChinaAccountPredicate(cl: ClassLoader): Method? {
        val cls = Reflect.loadClassOrNull(PREDICATE_CLASS, cl) ?: return null
        return Reflect.findMatchingMethod(cls) {
            it.name == PREDICATE_METHOD &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java &&
                Reflect.isBooleanType(it.returnType)
        }
    }
}
