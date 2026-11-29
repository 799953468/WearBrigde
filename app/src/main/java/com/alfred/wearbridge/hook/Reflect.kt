package com.alfred.wearbridge.hook

import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Small reflection helper replacing the legacy `XposedHelpers` calls.
 *
 * Only what WearBridge needs: class lookup, field access, method lookup/invocation and exact
 * method lookup for hooks. The libxposed API intentionally has no reflection helper in the
 * framework, and the separate helper library is not published, so this stays local.
 */
internal object Reflect {

    private val boxed = mapOf(
        Boolean::class.java to Boolean::class.javaObjectType,
        Byte::class.java to Byte::class.javaObjectType,
        Char::class.java to Char::class.javaObjectType,
        Short::class.java to Short::class.javaObjectType,
        Int::class.java to Int::class.javaObjectType,
        Long::class.java to Long::class.javaObjectType,
        Float::class.java to Float::class.javaObjectType,
        Double::class.java to Double::class.javaObjectType,
    )

    fun loadClass(name: String, loader: ClassLoader): Class<*> =
        Class.forName(name, false, loader)

    fun loadClassOrNull(name: String, loader: ClassLoader): Class<*>? =
        runCatching { loadClass(name, loader) }.getOrNull()

    fun findMethodExact(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): Method {
        var current: Class<*>? = clazz
        while (current != null) {
            runCatching { current.getDeclaredMethod(name, *parameterTypes) }
                .onSuccess { return it.apply { isAccessible = true } }
            current = current.superclass
        }
        throw NoSuchMethodException("$clazz.$name")
    }

    fun findMethods(clazz: Class<*>, name: String): List<Method> =
        clazz.declaredMethods.filter { it.name == name && !it.isSynthetic }

    fun getStaticObjectField(clazz: Class<*>, name: String): Any? = findField(clazz, name).get(null)

    fun getObjectField(obj: Any, name: String): Any? = findField(obj.javaClass, name).get(obj)

    fun callMethod(obj: Any, name: String, vararg args: Any?): Any? =
        invoke(findMethod(obj.javaClass, name, args), obj, args)

    fun callStaticMethod(clazz: Class<*>, name: String, vararg args: Any?): Any? =
        invoke(findMethod(clazz, name, args), null, args)

    private fun findField(clazz: Class<*>, name: String): Field {
        var current: Class<*>? = clazz
        while (current != null) {
            runCatching { current.getDeclaredField(name) }
                .onSuccess { return it.apply { isAccessible = true } }
            current = current.superclass
        }
        throw NoSuchFieldException("$clazz.$name")
    }

    private fun findMethod(clazz: Class<*>, name: String, args: Array<out Any?>): Method {
        var best: Method? = null
        var bestScore = -1
        var current: Class<*>? = clazz
        while (current != null) {
            for (method in current.declaredMethods) {
                if (method.name != name || method.parameterCount != args.size) continue
                val score = score(method.parameterTypes, args)
                if (score > bestScore) {
                    best = method
                    bestScore = score
                }
            }
            current = current.superclass
        }
        return (best ?: throw NoSuchMethodException("$clazz.$name")).apply { isAccessible = true }
    }

    private fun score(types: Array<Class<*>>, args: Array<out Any?>): Int {
        var total = 0
        for (i in types.indices) {
            val type = types[i]
            val arg = args[i]
            val value = when {
                arg == null -> if (type.isPrimitive) return -1 else 1
                boxed[type] == arg.javaClass -> 3
                type == arg.javaClass -> 4
                (boxed[type] ?: type).isAssignableFrom(arg.javaClass) -> 2
                else -> return -1
            }
            total += value
        }
        return total
    }

    private fun invoke(method: Method, receiver: Any?, args: Array<out Any?>): Any? =
        try {
            method.invoke(receiver, *args)
        } catch (e: InvocationTargetException) {
            throw e.cause ?: e
        }
}
