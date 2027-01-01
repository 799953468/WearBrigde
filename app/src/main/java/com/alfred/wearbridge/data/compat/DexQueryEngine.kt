package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import java.io.File
import java.util.zip.ZipFile

/** Pure-JVM class candidate returned by [DexQuerySession] for validator evaluation. */
data class DexClassCandidate(
    val owner: String,
    val fieldCount: Int = 0,
    val fieldTypeDescriptors: Set<String> = emptySet(),
    val enumConstants: Set<String> = emptySet(),
)

/** Pure-JVM method/constructor candidate returned by [DexQuerySession] for validator evaluation. */
data class DexMethodCandidate(
    val owner: String,
    val name: String,
    val descriptor: String,
    val isStatic: Boolean,
    val returnTypeDescriptor: String,
    val paramCount: Int,
    val declaringClassFieldCount: Int = 0,
    val declaringClassFieldTypes: Set<String> = emptySet(),
    val returnTypeEnumConstants: Set<String> = emptySet(),
)

/** Pure-JVM field candidate returned by [DexQuerySession] for validator evaluation. */
data class DexFieldCandidate(
    val owner: String,
    val name: String,
    val descriptor: String,
    val isStatic: Boolean,
    val declaringClassFieldCount: Int = 0,
    val declaringClassFieldTypes: Set<String> = emptySet(),
)

/** Result of opening an APK set in [DexQueryEngine]. */
sealed interface DexSessionOpenResult {
    data class Opened(val session: DexQuerySession) : DexSessionOpenResult

    data class Fallback(
        val reason: ScanFallbackReason,
        val detail: String,
    ) : DexSessionOpenResult
}

/**
 * Pure-JVM mockable abstraction over static DEX bytecode querying.
 *
 * Production uses [DexKitQueryEngine] (Companion App process ONLY); unit tests inject a fake
 * [DexQueryEngine] without requiring native `.so` libraries.
 */
interface DexQueryEngine {
    fun open(apkPaths: List<String>): DexSessionOpenResult
}

/** Opened static DEX query session for one target package (base + splits). */
interface DexQuerySession : AutoCloseable {
    fun findExactClass(owner: String): DexClassCandidate?

    fun findExactMethods(
        owner: String,
        name: String,
        descriptor: String,
        isStatic: Boolean?,
    ): List<DexMethodCandidate>

    fun findExactConstructors(
        owner: String,
        descriptor: String,
    ): List<DexMethodCandidate>

    fun findExactFields(
        owner: String,
        name: String,
        descriptor: String,
        isStatic: Boolean?,
    ): List<DexFieldCandidate>

    fun findClasses(
        signature: ResolutionStrategy.DexStructuralSignature,
        anchorOwner: String?,
    ): List<DexClassCandidate>

    fun findMethods(
        signature: ResolutionStrategy.DexStructuralSignature,
        anchorOwner: String?,
        isConstructor: Boolean,
    ): List<DexMethodCandidate>

    fun findFields(
        signature: ResolutionStrategy.DexStructuralSignature,
        anchorOwner: String?,
    ): List<DexFieldCandidate>

    /** Returns `true` when [literal] appears as a string literal in DEX bytecode. */
    fun hasStringLiteral(literal: String): Boolean = false
}

/** Summary of DEX entries discovered across a package's base and split APKs. */
data class DexApkInspection(
    val dexBearingApks: List<String>,
    val totalDexEntries: Int,
)

/**
 * Lightweight pure-JVM ZIP central-directory inspector that identifies which APKs in an APK set
 * actually contain `classes*.dex` entries.
 *
 * Distinguishes dexpreopt-stripped system/APEX APKs (`totalDexEntries == 0`, e.g. `Bluetooth.apk`
 * or `DeskClock.apk` on Android 14+/HyperOS) from single-code-APK and multi-code-split APKs.
 */
object ZipDexInspector {
    private val DEX_ENTRY_REGEX = Regex("^classes\\d*\\.dex$")

    fun inspect(apkPaths: List<String>): DexApkInspection {
        val dexApks = ArrayList<String>()
        var totalDex = 0
        for (path in apkPaths) {
            val file = File(path)
            if (!file.isFile || !file.canRead()) continue
            val count = countDexEntries(file)
            if (count > 0) {
                dexApks.add(path)
                totalDex += count
            }
        }
        return DexApkInspection(
            dexBearingApks = dexApks,
            totalDexEntries = totalDex,
        )
    }

    fun isDexEntryName(name: String): Boolean = DEX_ENTRY_REGEX.matches(name)

    private fun countDexEntries(file: File): Int = try {
        ZipFile(file).use { zip ->
            var count = 0
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && isDexEntryName(entry.name)) {
                    count++
                }
            }
            count
        }
    } catch (_: Throwable) {
        0
    }
}
