package com.alfred.wearbridge.hook.runtime

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight reflection helper for hook processes (libxposed API 102 ships no helper library).
 * Pure JVM compatible so lookup and overload resolution can be unit-tested directly.
 */
internal object Reflect {

    private const val MAX_CACHE_SIZE = 512

    private object NullArgMarker

    private data class FieldCacheKey(
        val clazz: Class<*>,
        val name: String,
    )

    private data class MethodCacheKey(
        val clazz: Class<*>,
        val name: String,
        val argTypes: List<Class<*>>,
    )

    private val fieldCache = ConcurrentHashMap<FieldCacheKey, Field>()
    private val methodCache = ConcurrentHashMap<MethodCacheKey, Method>()

    private val boxed: Map<Class<*>, Class<*>> = mapOf(
        Boolean::class.javaPrimitiveType!! to Boolean::class.javaObjectType,
        Byte::class.javaPrimitiveType!! to Byte::class.javaObjectType,
        Char::class.javaPrimitiveType!! to Char::class.javaObjectType,
        Short::class.javaPrimitiveType!! to Short::class.javaObjectType,
        Int::class.javaPrimitiveType!! to Int::class.javaObjectType,
        Long::class.javaPrimitiveType!! to Long::class.javaObjectType,
        Float::class.javaPrimitiveType!! to Float::class.javaObjectType,
        Double::class.javaPrimitiveType!! to Double::class.javaObjectType,
    )

    fun loadClass(name: String, loader: ClassLoader): Class<*> =
        Class.forName(name, false, loader)

    fun loadClassOrNull(name: String, loader: ClassLoader): Class<*>? = try {
        loadClass(name, loader)
    } catch (_: Throwable) {
        null
    }

    fun findMethodExact(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): Method {
        var current: Class<*>? = clazz
        while (current != null) {
            try {
                return current.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            }
        }
        throw NoSuchMethodException("${clazz.name}.$name(${parameterTypes.joinToString { it.name }})")
    }

    fun findPublicMethod(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): Method =
        clazz.getMethod(name, *parameterTypes).apply { isAccessible = true }

    fun findPublicMethodOrNull(
        clazz: Class<*>,
        name: String,
        vararg parameterTypes: Class<*>,
    ): Method? = try {
        findPublicMethod(clazz, name, *parameterTypes)
    } catch (_: NoSuchMethodException) {
        null
    }

    fun findMethods(clazz: Class<*>, name: String): List<Method> =
        clazz.declaredMethods.filter { it.name == name && !it.isSynthetic }

    fun findMatchingMethod(clazz: Class<*>, predicate: (Method) -> Boolean): Method? =
        clazz.declaredMethods.firstOrNull { !it.isSynthetic && predicate(it) }
            ?.apply { isAccessible = true }

    fun findConstructorExact(clazz: Class<*>, vararg parameterTypes: Class<*>): Constructor<*> =
        clazz.getDeclaredConstructor(*parameterTypes).apply { isAccessible = true }

    fun findPublicConstructor(clazz: Class<*>, vararg parameterTypes: Class<*>): Constructor<*> =
        clazz.getConstructor(*parameterTypes).apply { isAccessible = true }

    fun getStaticObjectField(clazz: Class<*>, name: String): Any? = findField(clazz, name).get(null)

    /**
     * Resolves a static companion/singleton object from [clazz] by checking [candidateFieldNames]
     * in order and verifying its runtime class name matches [allowedClassNames].
     *
     * Prevents misidentifying a singleton `INSTANCE` field (e.g. `ClockPackageInfo.INSTANCE`)
     * as a Kotlin `Companion` (`ClockPackageInfo$Companion`).
     */
    fun getStaticFieldByType(
        clazz: Class<*>,
        allowedClassNames: Set<String>,
        vararg candidateFieldNames: String = arrayOf("Companion", "INSTANCE"),
    ): Any? {
        for (name in candidateFieldNames) {
            val value = try {
                getStaticObjectField(clazz, name)
            } catch (_: Throwable) {
                continue
            } ?: continue
            if (value.javaClass.name in allowedClassNames) {
                return value
            }
        }
        return null
    }

    fun setStaticObjectField(clazz: Class<*>, name: String, value: Any?) {
        findField(clazz, name).set(null, value)
    }

    fun getObjectField(obj: Any, name: String): Any? = findField(obj.javaClass, name).get(obj)

    fun setObjectField(obj: Any, name: String, value: Any?) {
        findField(obj.javaClass, name).set(obj, value)
    }

    fun callMethod(obj: Any, name: String, vararg args: Any?): Any? =
        invoke(findBestMethod(obj.javaClass, name, args), obj, args)

    fun callStaticMethod(clazz: Class<*>, name: String, vararg args: Any?): Any? =
        invoke(findBestMethod(clazz, name, args), null, args)

    fun isBooleanType(type: Class<*>): Boolean =
        type == Boolean::class.javaPrimitiveType || type == Boolean::class.javaObjectType

    private fun findField(clazz: Class<*>, name: String): Field {
        val key = FieldCacheKey(clazz, name)
        fieldCache[key]?.let { return it }

        var current: Class<*>? = clazz
        while (current != null) {
            try {
                val field = current.getDeclaredField(name).apply { isAccessible = true }
                if (fieldCache.size >= MAX_CACHE_SIZE) fieldCache.clear()
                fieldCache.putIfAbsent(key, field)
                return field
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        throw NoSuchFieldException("${clazz.name}.$name")
    }

    internal fun findBestMethod(clazz: Class<*>, name: String, args: Array<out Any?>): Method {
        val argTypes = if (args.isEmpty()) {
            emptyList()
        } else {
            List(args.size) { i -> args[i]?.javaClass ?: NullArgMarker::class.java }
        }
        val key = MethodCacheKey(clazz, name, argTypes)
        methodCache[key]?.let { return it }

        var best: Method? = null
        var bestScore = -1
        var current: Class<*>? = clazz
        while (current != null) {
            for (method in current.declaredMethods) {
                if (method.name != name || method.isSynthetic || method.parameterCount != args.size) {
                    continue
                }
                val score = scoreParameterMatch(method.parameterTypes, args)
                if (score > bestScore) {
                    best = method
                    bestScore = score
                }
            }
            current = current.superclass
        }
        val resolved = (best ?: throw NoSuchMethodException("${clazz.name}.$name")).apply {
            isAccessible = true
        }
        if (methodCache.size >= MAX_CACHE_SIZE) methodCache.clear()
        methodCache.putIfAbsent(key, resolved)
        return resolved
    }

    internal fun scoreParameterMatch(types: Array<Class<*>>, args: Array<out Any?>): Int {
        var total = 0
        for (i in types.indices) {
            val type = types[i]
            val arg = args[i]
            val value = when {
                arg == null -> if (type.isPrimitive) return -1 else 1
                type == arg.javaClass -> 4
                boxed[type] == arg.javaClass -> 3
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
