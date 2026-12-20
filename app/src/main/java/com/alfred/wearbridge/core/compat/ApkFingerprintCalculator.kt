package com.alfred.wearbridge.core.compat

import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Canonical stat tuple for a single APK file (`base.apk` or a split APK).
 *
 * [mtimeSec] is always canonicalized to **whole Unix seconds** (`File.lastModified() / 1000L`,
 * matching `Os.stat(path).st_mtime` and Root `stat -c '%Y'`) so Companion, Root fallback, and
 * hooked-process `onPackageReady` compute byte-identical `fastKey`s.
 */
data class ApkFileStat(
    val path: String,
    val sizeBytes: Long,
    val mtimeSec: Long,
) {
    companion object {
        fun fromFile(file: File): ApkFileStat = ApkFileStat(
            path = file.path,
            sizeBytes = if (file.exists()) file.length() else -1L,
            mtimeSec = if (file.exists()) file.lastModified() / 1000L else -1L,
        )

        fun fromPath(path: String): ApkFileStat = fromFile(File(path))
    }
}

/**
 * Deterministic, pure-JVM calculator for `apkSetHash`, `fastKey`, and [ApkFingerprint].
 *
 * `fastKey` requires only `sourceDir` + `splitSourceDirs` file stats (no APK byte reading and
 * no `PackageManager`/`Context`), so it executes in <0.3ms synchronously in `onPackageReady`.
 */
object ApkFingerprintCalculator {
    private const val HEX_CHARS = "0123456789abcdef"

    /**
     * Computes a 16-hex-char SHA-256 digest over the path-sorted APK stat tuples.
     * Order of input [stats] does not affect the output.
     */
    fun computeApkSetHash(stats: Collection<ApkFileStat>): String {
        val canonical = stats
            .sortedBy { it.path }
            .joinToString("|") { "${it.path}:${it.sizeBytes}:${it.mtimeSec}" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return buildString(16) {
            for (i in 0 until 8) {
                val b = digest[i].toInt() and 0xFF
                append(HEX_CHARS[b ushr 4])
                append(HEX_CHARS[b and 0x0F])
            }
        }
    }

    /** Formats the locked v1 `fastKey` string. */
    fun computeFastKey(
        packageName: String,
        apkSetHash: String,
        moduleVersionCode: Int,
        scanSchemaVersion: Int,
        specRevision: String,
        androidSdkInt: Int,
    ): String = "$packageName|$apkSetHash|m=$moduleVersionCode|s=$scanSchemaVersion|r=$specRevision|sdk=$androidSdkInt"

    /** Computes `fastKey` directly from `sourceDir` + optional `splitSourceDirs`. */
    fun computeFastKeyFromPaths(
        packageName: String,
        sourceDir: String,
        splitSourceDirs: Collection<String>?,
        moduleVersionCode: Int,
        scanSchemaVersion: Int,
        specRevision: String,
        androidSdkInt: Int,
    ): String {
        val stats = buildList {
            add(ApkFileStat.fromPath(sourceDir))
            splitSourceDirs?.forEach { add(ApkFileStat.fromPath(it)) }
        }
        val hash = computeApkSetHash(stats)
        return computeFastKey(
            packageName = packageName,
            apkSetHash = hash,
            moduleVersionCode = moduleVersionCode,
            scanSchemaVersion = scanSchemaVersion,
            specRevision = specRevision,
            androidSdkInt = androidSdkInt,
        )
    }

    /** Builds a full [ApkFingerprint] with a consistent `apkSetHash` and `fastKey`. */
    fun buildFingerprint(
        packageName: String,
        longVersionCode: Long,
        versionName: String,
        lastUpdateTime: Long,
        apkStats: Collection<ApkFileStat>,
        splitNames: List<String>,
        moduleVersionCode: Int,
        scanSchemaVersion: Int,
        specRevision: String,
        androidSdkInt: Int,
    ): ApkFingerprint {
        val apkSetHash = computeApkSetHash(apkStats)
        val fastKey = computeFastKey(
            packageName = packageName,
            apkSetHash = apkSetHash,
            moduleVersionCode = moduleVersionCode,
            scanSchemaVersion = scanSchemaVersion,
            specRevision = specRevision,
            androidSdkInt = androidSdkInt,
        )
        return ApkFingerprint(
            packageName = packageName,
            longVersionCode = longVersionCode,
            versionName = versionName,
            lastUpdateTime = lastUpdateTime,
            apkSetHash = apkSetHash,
            splitNames = splitNames.sorted(),
            moduleVersionCode = moduleVersionCode,
            scanSchemaVersion = scanSchemaVersion,
            specRevision = specRevision,
            androidSdkInt = androidSdkInt,
            fastKey = fastKey,
        )
    }
}
