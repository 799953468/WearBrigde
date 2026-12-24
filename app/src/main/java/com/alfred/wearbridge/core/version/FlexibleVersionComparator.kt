package com.alfred.wearbridge.core.version

/**
 * Pure-JVM flexible version comparator supporting:
 * - Standard SemVer 2.0.0 (including pre-release precedence and ignored `+build` metadata),
 * - Multi-segment OEM / Samsung version strings (3 to 5+ dot/underscore numeric segments, e.g.
 *   `7.1.4.003`, `5.1.46.25106`, `2.2.15.25010151`),
 * - Prefix, wildcard (`5.1.x`, `5.1.*`, `5.1.`), and lower-bound (`1.5.4+`) pattern matching,
 * - Combined `(versionName, longVersionCode)` bound comparisons.
 */
object FlexibleVersionComparator {
    private val prereleaseTokenRegex = Regex("[A-Za-z]+|[0-9]+")
    private val leadingDigitsRegex = Regex("^(\\d+)(.*)$")

    private data class ParsedVersion(
        val core: List<Long>,
        val prerelease: List<PrereleaseToken>,
    )

    private sealed interface PrereleaseToken {
        data class Numeric(val raw: String) : PrereleaseToken
        data class Text(val value: String) : PrereleaseToken
    }

    /**
     * SemVer-compatible comparison with multi-segment numeric support and pre-release precedence:
     * - `"0.9.0" > "0.9.0-rc.1" > "0.9.0-beta.10" > "0.9.0-beta.2" > "0.9.0-beta.1" > "0.9.0-alpha.1"`
     * - `"7.1.4.003" > "7.1.0.038"`
     * - `"5.1.46.25106" == "5.1.46.25106.0"`
     * - Strips leading `v`/`V` and ignores `+build` metadata.
     */
    fun compare(a: String, b: String): Int {
        val left = parseVersion(a)
        val right = parseVersion(b)

        val coreCount = maxOf(left.core.size, right.core.size)
        for (i in 0 until coreCount) {
            val x = left.core.getOrElse(i) { 0L }
            val y = right.core.getOrElse(i) { 0L }
            if (x != y) return x.compareTo(y)
        }

        val leftHasPre = left.prerelease.isNotEmpty()
        val rightHasPre = right.prerelease.isNotEmpty()
        if (!leftHasPre && !rightHasPre) return 0
        if (!leftHasPre) return 1
        if (!rightHasPre) return -1

        val preCount = minOf(left.prerelease.size, right.prerelease.size)
        for (i in 0 until preCount) {
            val cmp = compareToken(left.prerelease[i], right.prerelease[i])
            if (cmp != 0) return cmp
        }
        return left.prerelease.size.compareTo(right.prerelease.size)
    }

    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    fun normalizeVersion(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    /**
     * Returns `true` when [version] carries a non-empty SemVer pre-release segment (after `-` and
     * before any `+` build metadata), e.g. `0.9.0-beta.1`, `v0.9.0-rc.1+sha`.
     */
    fun isPrerelease(version: String): Boolean = parseVersion(version).prerelease.isNotEmpty()

    /**
     * Evaluates whether [versionName] matches a flexible pattern:
     * - Lower-bound shorthand: `"1.5.4+"` -> `compare(versionName, "1.5.4") >= 0`
     * - Segment-prefix / wildcard: `"5.1."`, `"5.1.x"`, `"5.1.*"` -> matches `"5.1"`, `"5.1.0"`,
     *   `"5.1.46.25106"`, and does NOT match `"5.10.0"`
     * - Exact match: `"5.1.46.25106"` -> normalized string equality or equal parsed version.
     */
    fun matchesPattern(versionName: String, pattern: String): Boolean {
        val normalizedActual = normalizeVersion(versionName).substringBefore('+').trim()
        val normalizedPattern = normalizeVersion(pattern).trim()
        if (normalizedActual.isEmpty() || normalizedPattern.isEmpty()) return false

        if (normalizedPattern.endsWith("+")) {
            val floor = normalizedPattern.dropLast(1).trim()
            if (floor.isEmpty()) return false
            return compare(normalizedActual, floor) >= 0
        }

        val wildcardPrefix = when {
            normalizedPattern.endsWith(".*") -> normalizedPattern.dropLast(2)
            normalizedPattern.endsWith(".x") || normalizedPattern.endsWith(".X") -> normalizedPattern.dropLast(2)
            normalizedPattern.endsWith(".") -> normalizedPattern.dropLast(1)
            else -> null
        }
        if (wildcardPrefix != null) {
            val prefixSegments = parseNumericCoreSegments(wildcardPrefix)
            val actualSegments = parseNumericCoreSegments(normalizedActual)
            if (prefixSegments.isNotEmpty() && actualSegments.size >= prefixSegments.size) {
                return prefixSegments.indices.all { idx -> actualSegments[idx] == prefixSegments[idx] }
            }
            return normalizedActual == wildcardPrefix || normalizedActual.startsWith("$wildcardPrefix.")
        }

        if (normalizedActual.equals(normalizedPattern, ignoreCase = true)) return true
        val actualParsed = parseVersion(normalizedActual)
        val patternParsed = parseVersion(normalizedPattern)
        return actualParsed.core.isNotEmpty() &&
            patternParsed.core.isNotEmpty() &&
            compare(normalizedActual, normalizedPattern) == 0
    }

    /**
     * Compares an installed `(versionName, versionCode)` pair against a bound `(boundName, boundCode)`.
     *
     * Uses `versionCode` when both actual and bound `versionCode` are positive; otherwise compares
     * `versionName` via [compare]. Returns `null` when neither dimension is comparable.
     */
    fun compareToBound(
        versionName: String?,
        versionCode: Long?,
        boundVersionName: String?,
        boundVersionCode: Long?,
    ): Int? {
        if (boundVersionCode != null && boundVersionCode > 0L && versionCode != null && versionCode > 0L) {
            return versionCode.compareTo(boundVersionCode)
        }
        val actualName = versionName?.trim()?.takeIf { it.isNotEmpty() && it != "?" }
        val targetName = boundVersionName?.trim()?.takeIf { it.isNotEmpty() }
        if (actualName != null && targetName != null) {
            val parsedActual = parseVersion(actualName)
            val parsedTarget = parseVersion(targetName)
            if (parsedActual.core.isNotEmpty() && parsedTarget.core.isNotEmpty()) {
                return compare(actualName, targetName)
            }
        }
        return null
    }

    /** Returns `true` if actual version satisfies lower bound (`>=` if [inclusive], else `>`), or `null` if incomparable. */
    fun satisfiesLowerBound(
        versionName: String?,
        versionCode: Long?,
        boundVersionName: String?,
        boundVersionCode: Long?,
        inclusive: Boolean = true,
    ): Boolean? {
        val cmp = compareToBound(versionName, versionCode, boundVersionName, boundVersionCode) ?: return null
        return if (inclusive) cmp >= 0 else cmp > 0
    }

    /** Returns `true` if actual version satisfies upper bound (`<=` if [inclusive], else `<`), or `null` if incomparable. */
    fun satisfiesUpperBound(
        versionName: String?,
        versionCode: Long?,
        boundVersionName: String?,
        boundVersionCode: Long?,
        inclusive: Boolean = true,
    ): Boolean? {
        val cmp = compareToBound(versionName, versionCode, boundVersionName, boundVersionCode) ?: return null
        return if (inclusive) cmp <= 0 else cmp < 0
    }

    private fun parseNumericCoreSegments(value: String): List<Long> {
        val coreRaw = value.substringBefore('-').substringBefore('+').trim()
        if (coreRaw.isEmpty()) return emptyList()
        return coreRaw.split('.', '_').mapNotNull { seg ->
            val trimmed = seg.trim()
            trimmed.toLongOrNull() ?: leadingDigitsRegex.matchEntire(trimmed)?.groupValues?.get(1)?.toLongOrNull()
        }
    }

    private fun parseVersion(value: String): ParsedVersion {
        val withoutBuild = normalizeVersion(value).substringBefore('+').trim()
        if (withoutBuild.isEmpty()) return ParsedVersion(emptyList(), emptyList())

        val dashIndex = withoutBuild.indexOf('-')
        val coreRaw = if (dashIndex >= 0) withoutBuild.substring(0, dashIndex) else withoutBuild
        val prereleaseRaw = if (dashIndex >= 0) withoutBuild.substring(dashIndex + 1).trim() else ""

        val core = coreRaw
            .split('.', '_')
            .mapNotNull { segment ->
                val trimmed = segment.trim()
                trimmed.toLongOrNull()
                    ?: leadingDigitsRegex.matchEntire(trimmed)?.groupValues?.get(1)?.toLongOrNull()
            }

        val prerelease = if (prereleaseRaw.isEmpty()) {
            emptyList()
        } else {
            prereleaseRaw
                .split('.', '-', '_')
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .flatMap { segment ->
                    val matches = prereleaseTokenRegex.findAll(segment).map { it.value }.toList()
                    if (matches.isEmpty()) sequenceOf(segment) else matches.asSequence()
                }
                .map { token ->
                    if (token.all { it.isDigit() }) {
                        PrereleaseToken.Numeric(token)
                    } else {
                        PrereleaseToken.Text(token.lowercase())
                    }
                }
                .toList()
        }

        return ParsedVersion(core = core, prerelease = prerelease)
    }

    private fun compareToken(left: PrereleaseToken, right: PrereleaseToken): Int = when {
        left is PrereleaseToken.Numeric && right is PrereleaseToken.Numeric ->
            compareUnsignedDecimal(left.raw, right.raw)

        // SemVer 2.0.0 §11.4.3: Numeric identifiers always have lower precedence than non-numeric.
        left is PrereleaseToken.Numeric && right is PrereleaseToken.Text -> -1
        left is PrereleaseToken.Text && right is PrereleaseToken.Numeric -> 1
        left is PrereleaseToken.Text && right is PrereleaseToken.Text ->
            left.value.compareTo(right.value)

        else -> 0
    }

    private fun compareUnsignedDecimal(a: String, b: String): Int {
        val left = a.trimStart('0').ifEmpty { "0" }
        val right = b.trimStart('0').ifEmpty { "0" }
        if (left.length != right.length) return left.length.compareTo(right.length)
        return left.compareTo(right)
    }
}
