package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.JvmDescriptorParser
import com.alfred.wearbridge.core.compat.ModifierConstraint
import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindField
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.enums.MatchType
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.FieldMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.MethodData
import java.io.File
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/**
 * Companion-app-only [DexQueryEngine] backed by LuckyPray DexKit 2.0.x.
 *
 * Never imported or loaded inside hooked target processes. Handles:
 * - 0 DEX entries (dexpreopt-stripped system/APEX APKs) -> [ScanFallbackReason.DEX_STRIPPED_APK]
 *   without loading/invoking DexKit.
 * - 1 DEX-bearing APK (fast path) -> `DexKitBridge.create(apkPath)` (zero Java heap copy).
 * - >1 DEX-bearing APKs (dynamic feature / code splits) -> extracts `classes*.dex` into
 *   `Array<ByteArray>` and opens a single `DexKitBridge.create(dexBytesArray)` session, dropping
 *   the Java byte arrays immediately after native handoff.
 */
class DexKitQueryEngine : DexQueryEngine {

    override fun open(apkPaths: List<String>): DexSessionOpenResult {
        val inspection = ZipDexInspector.inspect(apkPaths)
        if (inspection.totalDexEntries == 0 || inspection.dexBearingApks.isEmpty()) {
            return DexSessionOpenResult.Fallback(
                reason = ScanFallbackReason.DEX_STRIPPED_APK,
                detail = "No classes*.dex entries found across ${apkPaths.size} APK(s)",
            )
        }

        val nativeReady = ensureNativeLibraryLoaded()
        if (nativeReady != null) {
            return DexSessionOpenResult.Fallback(
                reason = ScanFallbackReason.DEXKIT_INIT_ERROR,
                detail = nativeReady,
            )
        }

        return try {
            val bridge = if (inspection.dexBearingApks.size == 1) {
                DexKitBridge.create(inspection.dexBearingApks[0])
            } else {
                var dexBytes: Array<ByteArray>? = extractDexBytes(inspection.dexBearingApks)
                if (dexBytes.isNullOrEmpty()) {
                    return DexSessionOpenResult.Fallback(
                        reason = ScanFallbackReason.DEX_STRIPPED_APK,
                        detail = "Failed to extract any DEX bytes from split APKs",
                    )
                }
                try {
                    DexKitBridge.create(dexBytes)
                } finally {
                    // Drop Java byte-array references immediately after native copy/handoff.
                    dexBytes = null
                }
            }
            DexSessionOpenResult.Opened(DexKitSession(bridge))
        } catch (t: Throwable) {
            DexSessionOpenResult.Fallback(
                reason = ScanFallbackReason.DEXKIT_INIT_ERROR,
                detail = "${t.javaClass.simpleName}: ${t.message.orEmpty()}",
            )
        }
    }

    private fun extractDexBytes(dexBearingApks: List<String>): Array<ByteArray> {
        val collected = ArrayList<ByteArray>()
        var totalBytes = 0L
        for (path in dexBearingApks) {
            val file = File(path)
            if (!file.isFile || !file.canRead()) continue
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && ZipDexInspector.isDexEntryName(entry.name)) {
                        val declaredSize = entry.size
                        if (declaredSize > 0L && totalBytes + declaredSize > MAX_SPLIT_DEX_BYTES) {
                            throw IllegalStateException(
                                "Split APK DEX total size exceeds ${MAX_SPLIT_DEX_BYTES / (1024 * 1024)} MiB safety cap",
                            )
                        }
                        val bytes = zip.getInputStream(entry).use { input -> input.readBytes() }
                        totalBytes += bytes.size.toLong()
                        if (totalBytes > MAX_SPLIT_DEX_BYTES) {
                            throw IllegalStateException(
                                "Split APK DEX total size ($totalBytes B) exceeds ${MAX_SPLIT_DEX_BYTES / (1024 * 1024)} MiB safety cap",
                            )
                        }
                        collected.add(bytes)
                    }
                }
            }
        }
        return collected.toTypedArray()
    }

    private class DexKitSession(
        private val bridge: DexKitBridge,
    ) : DexQuerySession {

        private val classMetaCache = HashMap<String, ClassMeta>()

        override fun findExactClass(owner: String): DexClassCandidate? {
            val data = bridge.getClassData(owner) ?: return null
            return toClassCandidate(data)
        }

        override fun hasStringLiteral(literal: String): Boolean {
            if (literal.isBlank()) return false
            val query = FindMethod.create().matcher(
                MethodMatcher.create().addUsingString(literal, StringMatchType.Contains),
            )
            return bridge.findMethod(query).isNotEmpty()
        }

        override fun findExactMethods(
            owner: String,
            name: String,
            descriptor: String,
            isStatic: Boolean?,
        ): List<DexMethodCandidate> {
            val classData = bridge.getClassData(owner) ?: return emptyList()
            return classData.methods.asSequence()
                .filter { it.isMethod && it.name == name }
                .filter { descriptor.isEmpty() || it.methodSign == descriptor }
                .filter { isStatic == null || Modifier.isStatic(it.modifiers) == isStatic }
                .map { toMethodCandidate(it) }
                .toList()
        }

        override fun findExactConstructors(
            owner: String,
            descriptor: String,
        ): List<DexMethodCandidate> {
            val classData = bridge.getClassData(owner) ?: return emptyList()
            return classData.methods.asSequence()
                .filter { it.isConstructor }
                .filter { descriptor.isEmpty() || it.methodSign == descriptor }
                .map { toMethodCandidate(it) }
                .toList()
        }

        override fun findExactFields(
            owner: String,
            name: String,
            descriptor: String,
            isStatic: Boolean?,
        ): List<DexFieldCandidate> {
            val classData = bridge.getClassData(owner) ?: return emptyList()
            return classData.fields.asSequence()
                .filter { it.name == name }
                .filter { descriptor.isEmpty() || it.typeSign == descriptor }
                .filter { isStatic == null || Modifier.isStatic(it.modifiers) == isStatic }
                .map { toFieldCandidate(it) }
                .toList()
        }

        override fun findClasses(
            signature: ResolutionStrategy.DexStructuralSignature,
            anchorOwner: String?,
        ): List<DexClassCandidate> {
            val matcher = ClassMatcher.create()
            val effectiveOwner = anchorOwner ?: signature.ownerClassName
            if (!effectiveOwner.isNullOrBlank()) {
                matcher.className(effectiveOwner, StringMatchType.Equals)
            }
            if (!signature.superClass.isNullOrBlank()) {
                matcher.superClass(signature.superClass, StringMatchType.Equals)
            }
            for (iface in signature.interfaces) {
                matcher.addInterface(iface, StringMatchType.Equals)
            }
            for (str in signature.usingStrings) {
                matcher.addUsingString(str, StringMatchType.Contains)
            }
            for (fieldType in signature.fieldTypes) {
                matcher.addFieldForType(toDexKitTypeName(fieldType), StringMatchType.Equals)
            }
            if (signature.minFieldCount > 0) {
                matcher.fieldCount(signature.minFieldCount, Int.MAX_VALUE)
            }

            val query = FindClass.create().matcher(matcher)
            if (signature.searchPackages.isNotEmpty()) {
                query.searchPackages(signature.searchPackages)
            }
            return bridge.findClass(query).map { toClassCandidate(it) }
        }

        override fun findMethods(
            signature: ResolutionStrategy.DexStructuralSignature,
            anchorOwner: String?,
            isConstructor: Boolean,
        ): List<DexMethodCandidate> {
            val matcher = MethodMatcher.create()
            val effectiveOwner = anchorOwner ?: signature.ownerClassName
            if (!effectiveOwner.isNullOrBlank()) {
                matcher.declaredClass(effectiveOwner, StringMatchType.Equals)
            }
            if (isConstructor) {
                matcher.name("<init>", StringMatchType.Equals)
            } else if (signature.methodNameCandidates.size == 1) {
                matcher.name(signature.methodNameCandidates[0], StringMatchType.Equals)
            }

            when (signature.modifierConstraint) {
                ModifierConstraint.STATIC_ONLY -> matcher.modifiers(Modifier.STATIC, MatchType.Contains)
                ModifierConstraint.NON_STATIC_ONLY -> Unit // Filtered post-query cleanly.
                ModifierConstraint.ANY -> Unit
            }

            if (!signature.returnType.isNullOrBlank()) {
                matcher.returnType(toDexKitTypeName(signature.returnType), StringMatchType.Equals)
            } else if (!signature.returnTypeSuffix.isNullOrBlank()) {
                matcher.returnType(signature.returnTypeSuffix, StringMatchType.EndsWith)
            }

            val paramSpecs = signature.paramTypes
            if (paramSpecs != null) {
                matcher.paramCount(paramSpecs.size)
                if (paramSpecs.none { it == "?" }) {
                    matcher.paramTypes(paramSpecs.map(::toDexKitTypeName))
                }
            }

            for (str in signature.usingStrings) {
                matcher.addUsingString(str, StringMatchType.Contains)
            }
            for (num in signature.usingNumbers) {
                matcher.addUsingNumber(num)
            }
            for (invoked in signature.invokedMethods) {
                applyMethodRef(invoked, asCaller = false, target = matcher)
            }
            for (caller in signature.callerMethods) {
                applyMethodRef(caller, asCaller = true, target = matcher)
            }

            val query = FindMethod.create().matcher(matcher)
            if (signature.searchPackages.isNotEmpty()) {
                query.searchPackages(signature.searchPackages)
            }

            val results = bridge.findMethod(query)
            return results.asSequence()
                .filter { if (isConstructor) it.isConstructor else it.isMethod }
                .filter {
                    when (signature.modifierConstraint) {
                        ModifierConstraint.STATIC_ONLY -> Modifier.isStatic(it.modifiers)
                        ModifierConstraint.NON_STATIC_ONLY -> !Modifier.isStatic(it.modifiers)
                        ModifierConstraint.ANY -> true
                    }
                }
                .filter {
                    signature.methodNameCandidates.size <= 1 || it.name in signature.methodNameCandidates
                }
                .filter { matchesWildcardParams(it, paramSpecs) }
                .filter { matchesDeclaringClassConstraints(it.declaredClass, signature) }
                .map { toMethodCandidate(it) }
                .toList()
        }

        override fun findFields(
            signature: ResolutionStrategy.DexStructuralSignature,
            anchorOwner: String?,
        ): List<DexFieldCandidate> {
            val matcher = FieldMatcher.create()
            val effectiveOwner = anchorOwner ?: signature.ownerClassName
            if (!effectiveOwner.isNullOrBlank()) {
                matcher.declaredClass(effectiveOwner, StringMatchType.Equals)
            }
            if (!signature.returnType.isNullOrBlank()) {
                matcher.type(toDexKitTypeName(signature.returnType), StringMatchType.Equals)
            } else if (!signature.returnTypeSuffix.isNullOrBlank()) {
                matcher.type(signature.returnTypeSuffix, StringMatchType.EndsWith)
            }
            if (signature.methodNameCandidates.size == 1) {
                matcher.name(signature.methodNameCandidates[0], StringMatchType.Equals)
            }
            when (signature.modifierConstraint) {
                ModifierConstraint.STATIC_ONLY -> matcher.modifiers(Modifier.STATIC, MatchType.Contains)
                ModifierConstraint.NON_STATIC_ONLY, ModifierConstraint.ANY -> Unit
            }

            val query = FindField.create().matcher(matcher)
            if (signature.searchPackages.isNotEmpty()) {
                query.searchPackages(signature.searchPackages)
            }
            return bridge.findField(query).asSequence()
                .filter {
                    when (signature.modifierConstraint) {
                        ModifierConstraint.STATIC_ONLY -> Modifier.isStatic(it.modifiers)
                        ModifierConstraint.NON_STATIC_ONLY -> !Modifier.isStatic(it.modifiers)
                        ModifierConstraint.ANY -> true
                    }
                }
                .filter {
                    signature.methodNameCandidates.size <= 1 || it.name in signature.methodNameCandidates
                }
                .filter { matchesDeclaringClassConstraints(it.declaredClass, signature) }
                .map { toFieldCandidate(it) }
                .toList()
        }

        override fun close() {
            bridge.close()
        }

        private fun matchesWildcardParams(method: MethodData, paramSpecs: List<String>?): Boolean {
            if (paramSpecs == null) return true
            val actual = method.paramTypeNames
            if (actual.size != paramSpecs.size) return false
            for (i in paramSpecs.indices) {
                val expected = paramSpecs[i]
                if (expected == "?") continue
                val normalized = toDexKitTypeName(expected)
                if (actual[i] != expected && actual[i] != normalized) {
                    return false
                }
            }
            return true
        }

        private fun applyMethodRef(ref: String, asCaller: Boolean, target: MethodMatcher) {
            if ("->" in ref) {
                if (asCaller) target.addCaller(ref) else target.addInvoke(ref)
                return
            }
            val refMatcher = MethodMatcher.create()
            val hashIdx = ref.indexOf('#')
            if (hashIdx > 0) {
                val owner = ref.substring(0, hashIdx)
                val name = ref.substring(hashIdx + 1)
                refMatcher.declaredClass(owner, StringMatchType.Equals)
                if (name.isNotBlank()) {
                    refMatcher.name(name, StringMatchType.Equals)
                }
            } else {
                refMatcher.declaredClass(ref, StringMatchType.Equals)
            }
            if (asCaller) target.addCaller(refMatcher) else target.addInvoke(refMatcher)
        }

        private fun matchesDeclaringClassConstraints(
            declaring: ClassData?,
            signature: ResolutionStrategy.DexStructuralSignature,
        ): Boolean {
            if (signature.minFieldCount <= 0 &&
                signature.fieldTypes.isEmpty() &&
                signature.superClass.isNullOrBlank() &&
                signature.interfaces.isEmpty()
            ) {
                return true
            }
            if (declaring == null) return false
            val meta = classMeta(declaring)
            if (signature.minFieldCount > 0 && meta.fieldCount < signature.minFieldCount) return false
            if (signature.fieldTypes.isNotEmpty()) {
                val allPresent = signature.fieldTypes.all { req ->
                    val normalized = toDexKitTypeName(req)
                    req in meta.fieldTypeBinaryNames ||
                        req in meta.fieldTypeDescriptors ||
                        normalized in meta.fieldTypeBinaryNames
                }
                if (!allPresent) return false
            }
            if (!signature.superClass.isNullOrBlank() && declaring.superClass?.name != signature.superClass) {
                return false
            }
            if (signature.interfaces.isNotEmpty()) {
                val ifaceNames = declaring.interfaces.map { it.name }.toSet()
                if (!signature.interfaces.all { it in ifaceNames }) return false
            }
            return true
        }

        private fun toClassCandidate(data: ClassData): DexClassCandidate {
            val meta = classMeta(data)
            return DexClassCandidate(
                owner = data.name,
                fieldCount = meta.fieldCount,
                fieldTypeDescriptors = meta.fieldTypeDescriptors,
                enumConstants = meta.enumConstants,
            )
        }

        private fun toMethodCandidate(data: MethodData): DexMethodCandidate {
            val declaringMeta = data.declaredClass?.let(::classMeta)
            val parsed = try {
                JvmDescriptorParser.parseMethodDescriptor(data.methodSign)
            } catch (_: Throwable) {
                null
            }
            val returnDesc = parsed?.returnDescriptor ?: data.returnType?.descriptor.orEmpty()
            val returnClass = if (returnDesc.startsWith("L")) {
                data.returnTypeName.takeIf { it.isNotBlank() }?.let { bridge.getClassData(it) }
                    ?: data.returnType
            } else {
                data.returnType
            }
            val returnEnumConstants = returnClass?.let { retCls ->
                if (isEnumClass(retCls)) {
                    classMeta(retCls).enumConstants
                } else {
                    emptySet()
                }
            }.orEmpty()

            return DexMethodCandidate(
                owner = data.declaredClassName,
                name = data.name,
                descriptor = data.methodSign,
                isStatic = Modifier.isStatic(data.modifiers),
                returnTypeDescriptor = returnDesc,
                paramCount = data.paramCount,
                declaringClassFieldCount = declaringMeta?.fieldCount ?: 0,
                declaringClassFieldTypes = declaringMeta?.fieldTypeDescriptors.orEmpty(),
                returnTypeEnumConstants = returnEnumConstants,
            )
        }

        private fun toFieldCandidate(data: FieldData): DexFieldCandidate {
            val declaringMeta = classMeta(data.declaredClass)
            return DexFieldCandidate(
                owner = data.declaredClassName,
                name = data.name,
                descriptor = data.typeSign,
                isStatic = Modifier.isStatic(data.modifiers),
                declaringClassFieldCount = declaringMeta.fieldCount,
                declaringClassFieldTypes = declaringMeta.fieldTypeDescriptors,
            )
        }

        private fun isEnumClass(data: ClassData): Boolean =
            (data.modifiers and ACC_ENUM) != 0 || data.superClass?.name == "java.lang.Enum"

        private fun classMeta(data: ClassData): ClassMeta = classMetaCache.getOrPut(data.name) {
            val fields = data.fields
            val typeDescriptors = HashSet<String>(fields.size)
            val typeBinaryNames = HashSet<String>(fields.size)
            val enumNames = HashSet<String>()
            val isEnum = isEnumClass(data)
            for (field in fields) {
                typeDescriptors.add(field.typeSign)
                typeBinaryNames.add(field.typeName)
                if (isEnum &&
                    Modifier.isStatic(field.modifiers) &&
                    Modifier.isFinal(field.modifiers) &&
                    field.typeName == data.name
                ) {
                    enumNames.add(field.name)
                }
            }
            if (isEnum) {
                // R8/ProGuard often renames static enum fields (e.g. a/b/c/d) while preserving the
                // runtime Enum.name() string literals passed to Enum.<init>(String, int) in <clinit>.
                runCatching {
                    data.methods.firstOrNull { it.isStaticInitializer }?.usingStrings
                }.getOrNull()?.let(enumNames::addAll)
            }
            ClassMeta(
                fieldCount = fields.size,
                fieldTypeDescriptors = typeDescriptors,
                fieldTypeBinaryNames = typeBinaryNames,
                enumConstants = enumNames,
            )
        }

        private data class ClassMeta(
            val fieldCount: Int,
            val fieldTypeDescriptors: Set<String>,
            val fieldTypeBinaryNames: Set<String>,
            val enumConstants: Set<String>,
        )
    }

    companion object {
        private const val MAX_SPLIT_DEX_BYTES = 128L * 1024L * 1024L

        private const val ACC_ENUM = 0x4000
        private val nativeLoaded = AtomicBoolean(false)

        @Volatile
        private var nativeLoadError: String? = null

        /** Normalizes JVM type descriptors (e.g. `Z`, `Landroid/content/Context;`, `[[B`) to DexKit Java names. */
        internal fun toDexKitTypeName(spec: String): String {
            if (spec.isEmpty()) return spec
            var dims = 0
            while (dims < spec.length && spec[dims] == '[') dims++
            val base = spec.substring(dims)
            val resolvedBase = when {
                base == "Z" -> "boolean"
                base == "B" -> "byte"
                base == "C" -> "char"
                base == "S" -> "short"
                base == "I" -> "int"
                base == "J" -> "long"
                base == "F" -> "float"
                base == "D" -> "double"
                base == "V" -> "void"
                base.startsWith("L") && base.endsWith(";") ->
                    base.substring(1, base.length - 1).replace('/', '.')
                else -> base
            }
            return if (dims == 0) resolvedBase else resolvedBase + "[]".repeat(dims)
        }

        private fun ensureNativeLibraryLoaded(): String? {
            if (nativeLoaded.get()) return nativeLoadError
            synchronized(this) {
                if (nativeLoaded.get()) return nativeLoadError
                try {
                    System.loadLibrary("dexkit")
                    nativeLoadError = null
                } catch (t: Throwable) {
                    nativeLoadError = "${t.javaClass.simpleName}: ${t.message.orEmpty()}"
                }
                nativeLoaded.set(true)
                return nativeLoadError
            }
        }
    }
}
