package com.alfred.wearbridge.hook.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReflectTest {

    private open class BaseSample {
        private val secret = "base-secret"
        private fun hiddenBase(): String = "from-base"
        open fun describe(x: CharSequence): String = "charseq:$x"
    }

    private class ChildSample : BaseSample() {
        private val ownField = 42

        override fun describe(x: CharSequence): String = "child-charseq:$x"
        fun describe(x: String): String = "child-string:$x"
        fun compute(v: Int): String = "prim-int:$v"
        fun compute(v: Number): String = "number:$v"
        fun nullable(v: String?): String = "nullable:${v ?: "none"}"
        fun boom(): Unit = throw IllegalStateException("expected-boom")

        companion object {
            private const val STATIC_VAL = "static-ok"

            @JvmStatic
            fun staticAdd(a: Int, b: Int): Int = a + b
        }
    }

    @Test
    fun loadsExistingClassAndReturnsNullForMissing() {
        val loader = ChildSample::class.java.classLoader!!
        assertEquals(ChildSample::class.java, Reflect.loadClass(ChildSample::class.java.name, loader))
        assertNull(Reflect.loadClassOrNull("com.alfred.wearbridge.DoesNotExist", loader))
    }

    @Test
    fun findsPrivateFieldsOnClassAndSuperclass() {
        val sample = ChildSample()
        assertEquals(42, Reflect.getObjectField(sample, "ownField"))
        assertEquals("base-secret", Reflect.getObjectField(sample, "secret"))
        assertEquals("static-ok", Reflect.getStaticObjectField(ChildSample::class.java, "STATIC_VAL"))
    }

    @Test
    fun findsExactAndSuperclassMethods() {
        val method = Reflect.findMethodExact(ChildSample::class.java, "hiddenBase")
        assertNotNull(method)
        assertEquals("from-base", Reflect.callMethod(ChildSample(), "hiddenBase"))
    }

    @Test
    fun prefersExactMatchOverSupertypeOrBoxedOverload() {
        val sample = ChildSample()
        assertEquals("child-string:hi", Reflect.callMethod(sample, "describe", "hi"))
        assertEquals("child-charseq:buf", Reflect.callMethod(sample, "describe", StringBuilder("buf")))
        assertEquals("prim-int:7", Reflect.callMethod(sample, "compute", 7))
        assertEquals("number:3.5", Reflect.callMethod(sample, "compute", 3.5))
    }

    @Test
    fun handlesNullReferenceArgsAndRejectsNullForPrimitives() {
        val sample = ChildSample()
        assertEquals("nullable:none", Reflect.callMethod(sample, "nullable", null))
        assertEquals(
            -1,
            Reflect.scoreParameterMatch(arrayOf(Int::class.javaPrimitiveType!!), arrayOf(null)),
        )
        assertEquals(
            1,
            Reflect.scoreParameterMatch(arrayOf(String::class.java), arrayOf(null)),
        )
    }

    @Test
    fun callsStaticMethodAndUnwrapsInvocationTargetException() {
        assertEquals(9, Reflect.callStaticMethod(ChildSample::class.java, "staticAdd", 4, 5))
        val thrown = runCatching { Reflect.callMethod(ChildSample(), "boom") }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
        assertEquals("expected-boom", thrown?.message)
    }

    @Test
    fun booleanTypeHelperRecognizesPrimitiveAndBoxed() {
        assertTrue(Reflect.isBooleanType(Boolean::class.javaPrimitiveType!!))
        assertTrue(Reflect.isBooleanType(Boolean::class.javaObjectType))
        assertFalse(Reflect.isBooleanType(Int::class.javaPrimitiveType!!))
    }
}
