package com.alfred.wearbridge.core.compat

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Parsed JVM method or constructor descriptor (`(paramTypes)returnType`). */
data class ParsedMethodDescriptor(
    val paramDescriptors: List<String>,
    val returnDescriptor: String,
)

/**
 * Pure-JVM parser and reflection binder for JVM type and method descriptors.
 *
 * Supports all primitives (`Z, B, C, S, I, J, F, D, V`), reference types (`Lcom/pkg/Outer$Inner;`),
 * and arbitrary-dimension arrays (`[B`, `[Ljava/lang/Integer;`, `[[B`).
 */
object JvmDescriptorParser {

    /**
     * Parses a JVM method/constructor descriptor such as `"(Landroid/content/Context;[B)Z"` into
     * individual parameter type descriptors and the return type descriptor.
     */
    fun parseMethodDescriptor(descriptor: String): ParsedMethodDescriptor {
        require(descriptor.startsWith("(")) { "Method descriptor must start with '(': $descriptor" }
        val closeIdx = descriptor.indexOf(')')
        require(closeIdx > 0) { "Method descriptor missing ')': $descriptor" }

        val params = ArrayList<String>()
        var pos = 1
        while (pos < closeIdx) {
            val end = nextTypeDescriptorEnd(descriptor, pos, allowVoid = false)
            require(end <= closeIdx) { "Truncated parameter type in descriptor: $descriptor" }
            params.add(descriptor.substring(pos, end))
            pos = end
        }

        val retStart = closeIdx + 1
        require(retStart < descriptor.length) { "Method descriptor missing return type: $descriptor" }
        val retEnd = nextTypeDescriptorEnd(descriptor, retStart, allowVoid = true)
        require(retEnd == descriptor.length) {
            "Trailing characters after return type in descriptor: $descriptor"
        }
        return ParsedMethodDescriptor(
            paramDescriptors = params,
            returnDescriptor = descriptor.substring(retStart, retEnd),
        )
    }

    /** Validates and resolves a single JVM type descriptor to its [Class] using [classLoader]. */
    fun resolveType(typeDescriptor: String, classLoader: ClassLoader): Class<*> {
        require(typeDescriptor.isNotEmpty()) { "Empty JVM type descriptor" }
        val end = nextTypeDescriptorEnd(typeDescriptor, 0, allowVoid = true)
        require(end == typeDescriptor.length) { "Invalid JVM type descriptor: $typeDescriptor" }

        return when (typeDescriptor[0]) {
            'Z' -> Boolean::class.javaPrimitiveType!!
            'B' -> Byte::class.javaPrimitiveType!!
            'C' -> Char::class.javaPrimitiveType!!
            'S' -> Short::class.javaPrimitiveType!!
            'I' -> Int::class.javaPrimitiveType!!
            'J' -> Long::class.javaPrimitiveType!!
            'F' -> Float::class.javaPrimitiveType!!
            'D' -> Double::class.javaPrimitiveType!!
            'V' -> Void.TYPE
            'L' -> {
                val binaryName = typeDescriptor.substring(1, typeDescriptor.length - 1).replace('/', '.')
                Class.forName(binaryName, false, classLoader)
            }
            '[' -> {
                // Class.forName accepts JVM array notation using dots for reference elements, e.g.:
                // "[B", "[[B", "[Ljava.lang.Integer;", "[Lcom.example.Outer$Inner;".
                val binaryArrayName = typeDescriptor.replace('/', '.')
                Class.forName(binaryArrayName, false, classLoader)
            }
            else -> throw IllegalArgumentException("Unsupported JVM type descriptor: $typeDescriptor")
        }
    }

    /** Resolves a [MemberKind.CLASS] descriptor without running `<clinit>`. */
    fun bindClass(member: ResolvedMemberDescriptor, classLoader: ClassLoader): Class<*>? {
        if (member.kind != MemberKind.CLASS || member.owner.isBlank()) return null
        return try {
            Class.forName(member.owner, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Resolves a [MemberKind.METHOD] descriptor by exact name, parameter types, return type,
     * and static modifier (searching declaring class and superclasses).
     */
    fun bindMethod(member: ResolvedMemberDescriptor, classLoader: ClassLoader): Method? {
        if (member.kind != MemberKind.METHOD || member.owner.isBlank() || member.name.isBlank()) {
            return null
        }
        return try {
            val ownerClass = Class.forName(member.owner, false, classLoader)
            val parsed = parseMethodDescriptor(member.descriptor)
            val paramClasses = parsed.paramDescriptors.map { resolveType(it, classLoader) }.toTypedArray()
            val expectedReturn = resolveType(parsed.returnDescriptor, classLoader)

            var current: Class<*>? = ownerClass
            while (current != null) {
                val match = current.declaredMethods.firstOrNull { method ->
                    method.name == member.name &&
                        Modifier.isStatic(method.modifiers) == member.isStatic &&
                        method.returnType == expectedReturn &&
                        method.parameterTypes.contentEquals(paramClasses)
                }
                if (match != null) {
                    match.isAccessible = true
                    return match
                }
                current = current.superclass
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    /** Resolves a [MemberKind.CONSTRUCTOR] descriptor by exact parameter types. */
    fun bindConstructor(member: ResolvedMemberDescriptor, classLoader: ClassLoader): Constructor<*>? {
        if (member.kind != MemberKind.CONSTRUCTOR || member.owner.isBlank()) return null
        return try {
            val ownerClass = Class.forName(member.owner, false, classLoader)
            val parsed = parseMethodDescriptor(member.descriptor)
            if (parsed.returnDescriptor != "V") return null
            val paramClasses = parsed.paramDescriptors.map { resolveType(it, classLoader) }.toTypedArray()
            ownerClass.getDeclaredConstructor(*paramClasses).apply { isAccessible = true }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Resolves a [MemberKind.FIELD] descriptor by exact name, static modifier, and (when non-empty)
     * exact JVM field type descriptor (disambiguating R8 same-name fields with distinct types).
     */
    fun bindField(member: ResolvedMemberDescriptor, classLoader: ClassLoader): Field? {
        if (member.kind != MemberKind.FIELD || member.owner.isBlank() || member.name.isBlank()) {
            return null
        }
        return try {
            val ownerClass = Class.forName(member.owner, false, classLoader)
            val expectedType = if (member.descriptor.isNotEmpty()) {
                resolveType(member.descriptor, classLoader)
            } else {
                null
            }
            var current: Class<*>? = ownerClass
            while (current != null) {
                val match = current.declaredFields.firstOrNull { field ->
                    field.name == member.name &&
                        Modifier.isStatic(field.modifiers) == member.isStatic &&
                        (expectedType == null || field.type == expectedType)
                }
                if (match != null) {
                    match.isAccessible = true
                    return match
                }
                current = current.superclass
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    /** Formats a [Class] into its canonical JVM type descriptor. */
    fun toTypeDescriptor(clazz: Class<*>): String = when {
        clazz == Boolean::class.javaPrimitiveType -> "Z"
        clazz == Byte::class.javaPrimitiveType -> "B"
        clazz == Char::class.javaPrimitiveType -> "C"
        clazz == Short::class.javaPrimitiveType -> "S"
        clazz == Int::class.javaPrimitiveType -> "I"
        clazz == Long::class.javaPrimitiveType -> "J"
        clazz == Float::class.javaPrimitiveType -> "F"
        clazz == Double::class.javaPrimitiveType -> "D"
        clazz == Void.TYPE -> "V"
        clazz.isArray -> "[${toTypeDescriptor(clazz.componentType!!)}"
        else -> "L${clazz.name.replace('.', '/')};"
    }

    /** Formats a [Method] into its canonical JVM method descriptor. */
    fun toMethodDescriptor(method: Method): String = buildString {
        append('(')
        for (p in method.parameterTypes) append(toTypeDescriptor(p))
        append(')')
        append(toTypeDescriptor(method.returnType))
    }

    /** Formats a [Constructor] into its canonical JVM constructor descriptor. */
    fun toConstructorDescriptor(ctor: Constructor<*>): String = buildString {
        append('(')
        for (p in ctor.parameterTypes) append(toTypeDescriptor(p))
        append(")V")
    }

    private fun nextTypeDescriptorEnd(src: String, start: Int, allowVoid: Boolean): Int {
        require(start < src.length) { "Unexpected end of JVM descriptor: $src" }
        var pos = start
        while (pos < src.length && src[pos] == '[') {
            pos++
        }
        require(pos < src.length) { "Incomplete array JVM descriptor: $src" }
        val isArray = pos > start
        return when (val tag = src[pos]) {
            'Z', 'B', 'C', 'S', 'I', 'J', 'F', 'D' -> pos + 1
            'V' -> {
                require(allowVoid && !isArray) { "Void 'V' not allowed here in descriptor: $src" }
                pos + 1
            }
            'L' -> {
                val semi = src.indexOf(';', pos + 1)
                require(semi > pos + 1) { "Unterminated or empty object descriptor in: $src" }
                semi + 1
            }
            else -> throw IllegalArgumentException("Unexpected JVM descriptor token '$tag' at $pos in $src")
        }
    }
}
