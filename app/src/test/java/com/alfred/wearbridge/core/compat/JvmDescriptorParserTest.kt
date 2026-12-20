package com.alfred.wearbridge.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JvmDescriptorParserTest {

    @Suppress("unused")
    open class BaseTarget {
        protected var inheritedFlag: Boolean = false
        fun baseHelper(code: Int): Long = code.toLong()
    }

    @Suppress("unused")
    class SampleTarget(val label: String, val ids: Array<Int>) : BaseTarget() {
        class InnerPayload

        var payloadBytes: ByteArray = ByteArray(0)
        var tag: String = "default"

        fun handleMatrix(
            flag: Boolean,
            raw: ByteArray,
            boxedIds: Array<Int>,
            matrix: Array<ByteArray>,
            inner: InnerPayload,
        ): String = "$flag:${raw.size}:${boxedIds.size}:${matrix.size}:$inner"

        companion object {
            @JvmStatic
            var staticCounter: Int = 7

            @JvmStatic
            fun staticCheck(x: Double, y: Float, c: Char, s: Short, b: Byte): Boolean =
                x > y && c != '0' && s > b
        }
    }

    private val cl = SampleTarget::class.java.classLoader!!

    @Test
    fun parseMethodDescriptor_handlesPrimitivesObjectsInnerAndMultiDimArrays() {
        val innerDesc = "L${SampleTarget.InnerPayload::class.java.name.replace('.', '/')};"
        val desc = "(Z[B[Ljava/lang/Integer;[[B$innerDesc)Ljava/lang/String;"
        val parsed = JvmDescriptorParser.parseMethodDescriptor(desc)
        assertEquals(
            listOf("Z", "[B", "[Ljava/lang/Integer;", "[[B", innerDesc),
            parsed.paramDescriptors,
        )
        assertEquals("Ljava/lang/String;", parsed.returnDescriptor)
    }

    @Test
    fun resolveType_handlesAllPrimitivesObjectsAndArrays() {
        assertEquals(Boolean::class.javaPrimitiveType, JvmDescriptorParser.resolveType("Z", cl))
        assertEquals(Byte::class.javaPrimitiveType, JvmDescriptorParser.resolveType("B", cl))
        assertEquals(Char::class.javaPrimitiveType, JvmDescriptorParser.resolveType("C", cl))
        assertEquals(Short::class.javaPrimitiveType, JvmDescriptorParser.resolveType("S", cl))
        assertEquals(Int::class.javaPrimitiveType, JvmDescriptorParser.resolveType("I", cl))
        assertEquals(Long::class.javaPrimitiveType, JvmDescriptorParser.resolveType("J", cl))
        assertEquals(Float::class.javaPrimitiveType, JvmDescriptorParser.resolveType("F", cl))
        assertEquals(Double::class.javaPrimitiveType, JvmDescriptorParser.resolveType("D", cl))
        assertEquals(Void.TYPE, JvmDescriptorParser.resolveType("V", cl))
        assertEquals(ByteArray::class.java, JvmDescriptorParser.resolveType("[B", cl))
        assertEquals(Array<Int>::class.java, JvmDescriptorParser.resolveType("[Ljava/lang/Integer;", cl))
        assertEquals(Array<ByteArray>::class.java, JvmDescriptorParser.resolveType("[[B", cl))
        assertEquals(
            SampleTarget.InnerPayload::class.java,
            JvmDescriptorParser.resolveType(
                "L${SampleTarget.InnerPayload::class.java.name.replace('.', '/')};",
                cl,
            ),
        )
    }

    @Test
    fun bindMembers_bindsClassMethodConstructorAndTypedField() {
        val owner = SampleTarget::class.java.name
        val innerDesc = JvmDescriptorParser.toTypeDescriptor(SampleTarget.InnerPayload::class.java)

        val cls = JvmDescriptorParser.bindClass(
            ResolvedMemberDescriptor(MemberKind.CLASS, owner),
            cl,
        )
        assertEquals(SampleTarget::class.java, cls)

        val instanceMethod = JvmDescriptorParser.bindMethod(
            ResolvedMemberDescriptor(
                kind = MemberKind.METHOD,
                owner = owner,
                name = "handleMatrix",
                descriptor = "(Z[B[Ljava/lang/Integer;[[B$innerDesc)Ljava/lang/String;",
                isStatic = false,
            ),
            cl,
        )
        assertNotNull(instanceMethod)
        assertEquals(
            "(Z[B[Ljava/lang/Integer;[[B$innerDesc)Ljava/lang/String;",
            JvmDescriptorParser.toMethodDescriptor(instanceMethod!!),
        )

        val staticMethod = JvmDescriptorParser.bindMethod(
            ResolvedMemberDescriptor(
                kind = MemberKind.METHOD,
                owner = owner,
                name = "staticCheck",
                descriptor = "(DFCSB)Z",
                isStatic = true,
            ),
            cl,
        )
        assertNotNull(staticMethod)

        // Wrong static flag must not bind.
        assertNull(
            JvmDescriptorParser.bindMethod(
                ResolvedMemberDescriptor(
                    kind = MemberKind.METHOD,
                    owner = owner,
                    name = "staticCheck",
                    descriptor = "(DFCSB)Z",
                    isStatic = false,
                ),
                cl,
            ),
        )

        // Inherited superclass method binds cleanly.
        assertNotNull(
            JvmDescriptorParser.bindMethod(
                ResolvedMemberDescriptor(
                    kind = MemberKind.METHOD,
                    owner = owner,
                    name = "baseHelper",
                    descriptor = "(I)J",
                    isStatic = false,
                ),
                cl,
            ),
        )

        val ctor = JvmDescriptorParser.bindConstructor(
            ResolvedMemberDescriptor(
                kind = MemberKind.CONSTRUCTOR,
                owner = owner,
                name = "<init>",
                descriptor = "(Ljava/lang/String;[Ljava/lang/Integer;)V",
                isStatic = false,
            ),
            cl,
        )
        assertNotNull(ctor)
        assertEquals(
            "(Ljava/lang/String;[Ljava/lang/Integer;)V",
            JvmDescriptorParser.toConstructorDescriptor(ctor!!),
        )

        // Typed field binding disambiguates type and static flag.
        val bytesField = JvmDescriptorParser.bindField(
            ResolvedMemberDescriptor(
                kind = MemberKind.FIELD,
                owner = owner,
                name = "payloadBytes",
                descriptor = "[B",
                isStatic = false,
            ),
            cl,
        )
        assertNotNull(bytesField)
        assertNull(
            JvmDescriptorParser.bindField(
                ResolvedMemberDescriptor(
                    kind = MemberKind.FIELD,
                    owner = owner,
                    name = "payloadBytes",
                    descriptor = "Ljava/lang/String;",
                    isStatic = false,
                ),
                cl,
            ),
        )

        val inheritedField = JvmDescriptorParser.bindField(
            ResolvedMemberDescriptor(
                kind = MemberKind.FIELD,
                owner = owner,
                name = "inheritedFlag",
                descriptor = "Z",
                isStatic = false,
            ),
            cl,
        )
        assertNotNull(inheritedField)
    }

    @Test
    fun parseMethodDescriptor_rejectsMalformedInputs() {
        assertThrows(IllegalArgumentException::class.java) {
            JvmDescriptorParser.parseMethodDescriptor("I)V")
        }
        assertThrows(IllegalArgumentException::class.java) {
            JvmDescriptorParser.parseMethodDescriptor("(V)V")
        }
        assertThrows(IllegalArgumentException::class.java) {
            JvmDescriptorParser.parseMethodDescriptor("([V)V")
        }
        assertThrows(IllegalArgumentException::class.java) {
            JvmDescriptorParser.parseMethodDescriptor("(Ljava/lang/String)V")
        }
        assertThrows(IllegalArgumentException::class.java) {
            JvmDescriptorParser.parseMethodDescriptor("()Vextra")
        }
    }
}
