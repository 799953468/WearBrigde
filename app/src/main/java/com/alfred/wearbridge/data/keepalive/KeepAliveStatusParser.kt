package com.alfred.wearbridge.data.keepalive

/** Parsed output from [KeepAliveCommandBuilder.buildInspectScript]. */
data class KeepAliveInspectResult(
    val rootGranted: Boolean = false,
    val statuses: List<TargetKeepAliveStatus> = emptyList(),
)

/** Parsed summary metrics from [KeepAliveCommandBuilder.buildApplyScript]. */
data class KeepAliveApplyMetrics(
    val rootGranted: Boolean = false,
    val oomProtectedPids: Int = 0,
    val thawedPids: Int = 0,
    val revivedPackages: List<String> = emptyList(),
)

/** Pure JVM-testable parsers for batched Root keep-alive shell output. */
object KeepAliveStatusParser {

    fun parseInspectOutput(
        output: String,
        targets: List<KeepAliveTarget>,
    ): KeepAliveInspectResult {
        val sections = splitSections(output)
        val rootGranted = sections[KeepAliveCommandBuilder.MARKER_UID]
            ?.lastOrNull()
            ?.trim() == "0"
        if (!rootGranted) {
            return KeepAliveInspectResult(rootGranted = false, statuses = emptyList())
        }

        val dozePackages = parseDozePackages(sections[KeepAliveCommandBuilder.MARKER_DOZE].orEmpty())
        val procsByPackage = parseProcessMap(sections[KeepAliveCommandBuilder.MARKER_PROCS].orEmpty(), targets)

        val statuses = targets.map { target ->
            val pkgLines = sections["${KeepAliveCommandBuilder.MARKER_PKG_PREFIX}${target.packageName}"].orEmpty()
            val bucketRaw = pkgLines
                .firstOrNull { it.startsWith(KeepAliveCommandBuilder.PREFIX_BUCKET) }
                ?.removePrefix(KeepAliveCommandBuilder.PREFIX_BUCKET)
            val appOpsRaw = pkgLines
                .firstOrNull { it.startsWith(KeepAliveCommandBuilder.PREFIX_APPOPS) }
                ?.removePrefix(KeepAliveCommandBuilder.PREFIX_APPOPS)

            TargetKeepAliveStatus(
                target = target,
                inDozeWhitelist = target.packageName in dozePackages,
                standbyBucket = StandbyBucket.parse(bucketRaw),
                backgroundAllowed = parseBackgroundAllowed(appOpsRaw),
                processes = procsByPackage[target.packageName].orEmpty(),
            )
        }

        return KeepAliveInspectResult(rootGranted = true, statuses = statuses)
    }

    fun parseApplyOutput(output: String): KeepAliveApplyMetrics {
        val sections = splitSections(output)
        val rootGranted = sections[KeepAliveCommandBuilder.MARKER_UID]
            ?.lastOrNull()
            ?.trim() == "0"
        if (!rootGranted) return KeepAliveApplyMetrics(rootGranted = false)

        var oomCount = 0
        var thawCount = 0
        val revived = mutableListOf<String>()

        for (line in sections[KeepAliveCommandBuilder.MARKER_EVENTS].orEmpty()) {
            when {
                line.startsWith(KeepAliveCommandBuilder.PREFIX_OOM) -> oomCount++
                line.startsWith(KeepAliveCommandBuilder.PREFIX_THAWED) -> thawCount++
                line.startsWith(KeepAliveCommandBuilder.PREFIX_REVIVED) -> {
                    val pkg = line.removePrefix(KeepAliveCommandBuilder.PREFIX_REVIVED).trim()
                    if (pkg.isNotEmpty() && pkg !in revived) revived += pkg
                }
            }
        }

        return KeepAliveApplyMetrics(
            rootGranted = true,
            oomProtectedPids = oomCount,
            thawedPids = thawCount,
            revivedPackages = revived,
        )
    }

    fun parseRootGrantedOnly(output: String): Boolean {
        val sections = splitSections(output)
        return sections[KeepAliveCommandBuilder.MARKER_UID]?.lastOrNull()?.trim() == "0"
    }

    private fun splitSections(output: String): Map<String, List<String>> {
        val sections = mutableMapOf<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (rawLine in output.lines()) {
            val trimmed = rawLine.trim()
            val isMarker = trimmed == KeepAliveCommandBuilder.MARKER_UID ||
                trimmed == KeepAliveCommandBuilder.MARKER_DOZE ||
                trimmed == KeepAliveCommandBuilder.MARKER_PROCS ||
                trimmed == KeepAliveCommandBuilder.MARKER_EVENTS ||
                trimmed.startsWith(KeepAliveCommandBuilder.MARKER_PKG_PREFIX)
            if (isMarker) {
                current = sections.getOrPut(trimmed) { mutableListOf() }
            } else if (trimmed.isNotEmpty()) {
                current?.add(trimmed)
            }
        }
        return sections
    }

    private fun parseDozePackages(lines: List<String>): Set<String> =
        lines.mapNotNull { line ->
            line.split(',').getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }.toSet()

    private fun parseProcessMap(
        lines: List<String>,
        targets: List<KeepAliveTarget>,
    ): Map<String, List<ProcessEntry>> {
        val targetPkgs = targets.map { it.packageName }.toSet()
        val grouped = mutableMapOf<String, MutableList<ProcessEntry>>()
        for (line in lines) {
            if (!line.startsWith(KeepAliveCommandBuilder.PREFIX_PROC)) continue
            val parts = line.removePrefix(KeepAliveCommandBuilder.PREFIX_PROC).split('|')
            if (parts.size < 3) continue
            val procName = parts[0].trim()
            val pid = parts[1].trim().toIntOrNull() ?: continue
            val adj = parts.getOrNull(2)?.trim()?.toIntOrNull()
            val wchan = parts.getOrNull(3)?.trim().orEmpty().lowercase()
            val freezeFlag = parts.getOrNull(4)?.trim().orEmpty()

            val ownerPkg = procName.substringBefore(':')
            if (ownerPkg !in targetPkgs) continue

            val isFrozen = freezeFlag == "1" ||
                "refrigerator" in wchan ||
                "freezer" in wchan

            val list = grouped.getOrPut(ownerPkg) { mutableListOf() }
            if (list.none { it.pid == pid }) {
                list += ProcessEntry(
                    pid = pid,
                    processName = procName,
                    oomScoreAdj = adj,
                    frozen = isFrozen,
                )
            }
        }
        return grouped.mapValues { (_, list) ->
            list.sortedWith(compareBy<ProcessEntry>({ it.processName.contains(':') }, { it.pid }))
        }
    }

    private fun parseBackgroundAllowed(raw: String?): Boolean {
        val text = raw?.lowercase() ?: return false
        if ("ignore" in text || "deny" in text) return false
        return "allow" in text
    }
}
