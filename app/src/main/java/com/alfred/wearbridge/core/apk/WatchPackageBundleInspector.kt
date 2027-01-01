package com.alfred.wearbridge.core.apk

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Supported Android watch installer package formats. */
enum class WatchPackageFormat(
    val label: String,
    val extension: String,
) {
    APK("APK", ".apk"),
    APKM("APKM 分包", ".apkm"),
    APKS("APKS 分包", ".apks"),
    XAPK("XAPK 分包", ".xapk"),
    ;

    val isSplitBundle: Boolean
        get() = this != APK

    companion object {
        fun fromFileName(fileName: String?): WatchPackageFormat? {
            val lower = fileName?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when {
                lower.endsWith(".apk") -> APK
                lower.endsWith(".apkm") -> APKM
                lower.endsWith(".apks") -> APKS
                lower.endsWith(".xapk") -> XAPK
                else -> null
            }
        }
    }
}

/**
 * Pure-JVM validator and metadata inspector for single `.apk` packages and split APK bundles
 * (`.apkm`, `.apks`, `.xapk`).
 *
 * Used by WearBridge before staging or transferring packages to the watch so that:
 * - Both standard `.apk` files and split bundles pass validation and display accurate package
 *   metadata (`packageName`, version, label) extracted from the embedded base APK.
 * - Zip-slip paths, non-ZIP files, and empty/corrupt archives are rejected early with clear errors.
 */
object WatchPackageBundleInspector {
    private const val MAX_BASE_APK_EXTRACT_BYTES = 200L * 1024L * 1024L
    private const val COPY_BUFFER_BYTES = 64 * 1024

    private val KNOWN_ABI_TOKENS = setOf(
        "armeabi_v7a",
        "armeabi",
        "arm64_v8a",
        "x86",
        "x86_64",
        "mips",
        "mips64",
    )

    private val DENSITY_TOKENS = setOf(
        "ldpi",
        "mdpi",
        "tvdpi",
        "hdpi",
        "xhdpi",
        "xxhdpi",
        "xxxhdpi",
        "nodpi",
        "anydpi",
    )

    data class InspectedPackage(
        val format: WatchPackageFormat,
        val splitCount: Int,
        val baseEntryName: String?,
        val abiSplits: List<String>,
    ) {
        val isSplitBundle: Boolean
            get() = format.isSplitBundle
    }

    sealed interface InspectResult {
        data class Valid(val info: InspectedPackage) : InspectResult
        data class Invalid(val reason: String) : InspectResult
    }

    /** Returns true when [file] starts with the standard PKZIP local file header (`PK\x03\x04`). */
    fun hasZipHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) {
            return false
        }
        return try {
            FileInputStream(file).use { input ->
                val header = ByteArray(4)
                val read = input.read(header)
                read == 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Inspects [file] to determine whether it is a single `.apk` or a split bundle (`.apkm` /
     * `.apks` / `.xapk`).
     *
     * When [file] is a split bundle and [extractBaseApkTo] is provided, extracts the primary/base
     * APK entry into [extractBaseApkTo] so callers (such as Android `PackageManager`) can parse
     * its manifest metadata.
     */
    fun inspect(
        file: File,
        fileNameHint: String? = null,
        extractBaseApkTo: File? = null,
    ): InspectResult {
        if (!file.isFile || file.length() <= 0L) {
            return InspectResult.Invalid("安装包文件不存在或为空")
        }
        if (!hasZipHeader(file)) {
            return InspectResult.Invalid("文件格式无效，请选择 .apk / .apkm / .apks / .xapk 安装包")
        }

        return try {
            ZipFile(file).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") != null) {
                    return InspectResult.Valid(
                        InspectedPackage(
                            format = WatchPackageFormat.APK,
                            splitCount = 1,
                            baseEntryName = null,
                            abiSplits = emptyList(),
                        ),
                    )
                }

                val apkEntries = ArrayList<ZipEntry>()
                var hasXapkManifest = false
                var hasApkmInfo = false

                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) {
                        continue
                    }
                    val name = entry.name
                    if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                        return InspectResult.Invalid("安装包包含非法路径项：$name")
                    }
                    val lower = name.lowercase(Locale.ROOT)
                    if (lower == "manifest.json") {
                        hasXapkManifest = true
                    } else if (lower == "info.json") {
                        hasApkmInfo = true
                    } else if (lower.endsWith(".apk")) {
                        apkEntries.add(entry)
                    }
                }

                if (apkEntries.isEmpty()) {
                    return InspectResult.Invalid("文件既不是标准 .apk，也不包含可安装的 split APK 分包")
                }

                // Bundletool .apks may include both splits/ and standalones/; inspect splits/ first.
                val splitsDirEntries = apkEntries.filter { it.name.lowercase(Locale.ROOT).startsWith("splits/") }
                val effectiveEntries = if (splitsDirEntries.isNotEmpty()) splitsDirEntries else apkEntries

                val baseEntry = findPrimaryBaseEntry(effectiveEntries)
                    ?: return InspectResult.Invalid("分包合集缺少主安装包（base.apk）")

                val abiSplits = collectAvailableAbis(effectiveEntries)
                val inferredFormat = resolveSplitFormat(
                    fileNameHint = fileNameHint,
                    hasXapkManifest = hasXapkManifest,
                    hasApkmInfo = hasApkmInfo,
                )

                if (extractBaseApkTo != null) {
                    extractEntry(zip, baseEntry, extractBaseApkTo)
                }

                InspectResult.Valid(
                    InspectedPackage(
                        format = inferredFormat,
                        splitCount = effectiveEntries.size,
                        baseEntryName = baseEntry.name,
                        abiSplits = abiSplits,
                    ),
                )
            }
        } catch (t: Throwable) {
            if (extractBaseApkTo != null && extractBaseApkTo.exists()) {
                extractBaseApkTo.delete()
            }
            InspectResult.Invalid("解析安装包失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun resolveSplitFormat(
        fileNameHint: String?,
        hasXapkManifest: Boolean,
        hasApkmInfo: Boolean,
    ): WatchPackageFormat {
        val byExt = WatchPackageFormat.fromFileName(fileNameHint)
        if (byExt != null && byExt.isSplitBundle) {
            return byExt
        }
        if (hasXapkManifest) {
            return WatchPackageFormat.XAPK
        }
        if (hasApkmInfo) {
            return WatchPackageFormat.APKM
        }
        return WatchPackageFormat.APKS
    }

    private fun findPrimaryBaseEntry(entries: List<ZipEntry>): ZipEntry? {
        if (entries.isEmpty()) {
            return null
        }
        val exactBase = entries.firstOrNull { entry ->
            entry.name.substringAfterLast('/').equals("base.apk", ignoreCase = true)
        }
        if (exactBase != null) {
            return exactBase
        }
        val exactMaster = entries.firstOrNull { entry ->
            entry.name.substringAfterLast('/').equals("base-master.apk", ignoreCase = true)
        }
        if (exactMaster != null) {
            return exactMaster
        }
        val anyMaster = entries.firstOrNull { entry ->
            entry.name.substringAfterLast('/').lowercase(Locale.ROOT).startsWith("base-master_")
        }
        if (anyMaster != null) {
            return anyMaster
        }
        val nonConfigCandidate = entries.firstOrNull { entry ->
            val leaf = entry.name.substringAfterLast('/').lowercase(Locale.ROOT)
            !leaf.startsWith("split_config.") &&
                !leaf.startsWith("config.") &&
                !leaf.contains(".config.") &&
                !leaf.startsWith("split_") &&
                !isBundletoolBaseConfigSplit(leaf)
        }
        if (nonConfigCandidate != null) {
            return nonConfigCandidate
        }
        return entries.first()
    }

    private fun collectAvailableAbis(entries: List<ZipEntry>): List<String> {
        val found = LinkedHashSet<String>()
        for (entry in entries) {
            val leaf = entry.name.substringAfterLast('/').lowercase(Locale.ROOT)
            val token = extractAbiToken(leaf)
            if (token != null) {
                found.add(token.replace('_', '-'))
            }
        }
        return found.toList()
    }

    private fun extractAbiToken(leafLower: String): String? {
        val stem = leafLower.removeSuffix(".apk")
        val candidate = when {
            stem.startsWith("split_config.") -> stem.removePrefix("split_config.")
            stem.startsWith("config.") -> stem.removePrefix("config.")
            stem.contains(".config.") -> stem.substringAfter(".config.")
            stem.contains('-') -> stem.substringAfterLast('-')
            else -> ""
        }
        if (candidate.isEmpty()) {
            return null
        }
        val normalized = candidate.replace('-', '_')
        for (abi in KNOWN_ABI_TOKENS) {
            if (normalized == abi || normalized.startsWith("${abi}_")) {
                return abi
            }
        }
        return null
    }

    private fun isBundletoolBaseConfigSplit(leafLower: String): Boolean {
        val stem = leafLower.removeSuffix(".apk")
        if (!stem.startsWith("base-")) {
            return false
        }
        val suffix = stem.removePrefix("base-").replace('-', '_')
        if (suffix in DENSITY_TOKENS) {
            return true
        }
        for (abi in KNOWN_ABI_TOKENS) {
            if (suffix == abi || suffix.startsWith("${abi}_")) {
                return true
            }
        }
        return suffix.length in 2..5 && suffix.all { it in 'a'..'z' || it == '_' }
    }

    private fun extractEntry(zip: ZipFile, entry: ZipEntry, destination: File) {
        destination.parentFile?.let { parent ->
            if (!parent.exists()) {
                parent.mkdirs()
            }
        }
        var total = 0L
        BufferedInputStream(zip.getInputStream(entry), COPY_BUFFER_BYTES).use { input ->
            BufferedOutputStream(FileOutputStream(destination), COPY_BUFFER_BYTES).use { output ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) {
                        break
                    }
                    if (read == 0) {
                        continue
                    }
                    total += read
                    if (total > MAX_BASE_APK_EXTRACT_BYTES) {
                        throw IllegalStateException("主分包体积超过 200 MB 限制")
                    }
                    output.write(buf, 0, read)
                }
                output.flush()
            }
        }
        if (total <= 0L) {
            throw IllegalStateException("分包 ${entry.name} 为空")
        }
    }
}
