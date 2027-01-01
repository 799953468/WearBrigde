package com.alfred.wearbridge.core.compat

import com.alfred.wearbridge.core.health.PureJson

/**
 * Pure-JVM, zero-reflection JSON codec for [PackageScanManifest] (`compat_<pkg>_<gen>.json`)
 * built on [PureJson]. R8-safe and resilient to corrupt, truncated, or unknown-schema payloads.
 */
object CompatManifestCodec {

    fun encode(manifest: PackageScanManifest): String = buildString(2048) {
        append('{')
        PureJson.appendKey(this, "schemaVersion", first = true); append(manifest.schemaVersion)
        PureJson.appendKey(this, "generation"); append(manifest.generation)
        PureJson.appendKey(this, "scannedAtMs"); append(manifest.scannedAtMs)
        PureJson.appendKey(this, "scanDurationMs"); append(manifest.scanDurationMs)
        PureJson.appendKey(this, "scanMode"); PureJson.appendString(this, manifest.scanMode.name)
        manifest.scanFallbackReason?.let { reason ->
            PureJson.appendKey(this, "scanFallbackReason"); PureJson.appendString(this, reason.name)
        }
        PureJson.appendKey(this, "fingerprint"); appendFingerprint(this, manifest.fingerprint)
        PureJson.appendKey(this, "units"); appendUnits(this, manifest.units)
        if (manifest.dexObservedClasses.isNotEmpty()) {
            PureJson.appendKey(this, "dexObservedClasses")
            appendStringList(this, manifest.dexObservedClasses.toList())
        }
        if (manifest.dexObservedStrings.isNotEmpty()) {
            PureJson.appendKey(this, "dexObservedStrings")
            appendStringList(this, manifest.dexObservedStrings.toList())
        }
        append('}')
    }

    @Suppress("UNCHECKED_CAST")
    fun decode(json: String): PackageScanManifest? {
        if (json.isBlank()) return null
        val root = try {
            PureJson.parse(json) as? Map<String, Any?>
        } catch (_: Throwable) {
            return null
        } ?: return null

        val schemaVersion = root.reqInt("schemaVersion") ?: return null
        if (schemaVersion != CompatIndexKeys.SCHEMA_VERSION) return null

        val generation = root.reqLong("generation") ?: return null
        val scannedAtMs = root.reqLong("scannedAtMs") ?: return null
        val scanDurationMs = root.reqLong("scanDurationMs") ?: return null
        val scanMode = ScanMode.fromName(root.reqString("scanMode")) ?: return null
        val rawFallbackReason = root["scanFallbackReason"]
        val scanFallbackReason = if (rawFallbackReason == null) {
            null
        } else {
            ScanFallbackReason.fromName(rawFallbackReason as? String) ?: return null
        }

        val fpMap = root["fingerprint"] as? Map<String, Any?> ?: return null
        val fingerprint = decodeFingerprint(fpMap) ?: return null

        val unitsMap = root["units"] as? Map<String, Any?> ?: return null
        val units = LinkedHashMap<String, ScannedUnitResult>(unitsMap.size)
        for ((key, value) in unitsMap) {
            val unitObj = value as? Map<String, Any?> ?: return null
            val decoded = decodeUnit(unitObj) ?: return null
            if (decoded.unitId != key) return null
            units[key] = decoded
        }

        val dexObservedClasses = (root["dexObservedClasses"] as? List<*>)
            ?.mapNotNull { it as? String }
            ?.toSet()
            .orEmpty()
        val dexObservedStrings = (root["dexObservedStrings"] as? List<*>)
            ?.mapNotNull { it as? String }
            ?.toSet()
            .orEmpty()

        return PackageScanManifest(
            schemaVersion = schemaVersion,
            generation = generation,
            scannedAtMs = scannedAtMs,
            scanDurationMs = scanDurationMs,
            scanMode = scanMode,
            scanFallbackReason = scanFallbackReason,
            fingerprint = fingerprint,
            units = units,
            dexObservedClasses = dexObservedClasses,
            dexObservedStrings = dexObservedStrings,
        )
    }

    private fun appendFingerprint(sb: StringBuilder, fp: ApkFingerprint) {
        sb.append('{')
        PureJson.appendKey(sb, "packageName", first = true); PureJson.appendString(sb, fp.packageName)
        PureJson.appendKey(sb, "longVersionCode"); sb.append(fp.longVersionCode)
        PureJson.appendKey(sb, "versionName"); PureJson.appendString(sb, fp.versionName)
        PureJson.appendKey(sb, "lastUpdateTime"); sb.append(fp.lastUpdateTime)
        PureJson.appendKey(sb, "apkSetHash"); PureJson.appendString(sb, fp.apkSetHash)
        PureJson.appendKey(sb, "splitNames"); appendStringList(sb, fp.splitNames)
        PureJson.appendKey(sb, "moduleVersionCode"); sb.append(fp.moduleVersionCode)
        PureJson.appendKey(sb, "scanSchemaVersion"); sb.append(fp.scanSchemaVersion)
        PureJson.appendKey(sb, "specRevision"); PureJson.appendString(sb, fp.specRevision)
        PureJson.appendKey(sb, "androidSdkInt"); sb.append(fp.androidSdkInt)
        PureJson.appendKey(sb, "fastKey"); PureJson.appendString(sb, fp.fastKey)
        sb.append('}')
    }

    private fun appendUnits(sb: StringBuilder, units: Map<String, ScannedUnitResult>) {
        sb.append('{')
        var first = true
        for ((unitId, unit) in units) {
            PureJson.appendKey(sb, unitId, first = first)
            first = false
            sb.append('{')
            PureJson.appendKey(sb, "unitId", first = true); PureJson.appendString(sb, unit.unitId)
            PureJson.appendKey(sb, "featureId"); PureJson.appendString(sb, unit.featureId)
            PureJson.appendKey(sb, "status"); PureJson.appendString(sb, unit.status.name)
            unit.summaryReason?.let { reason ->
                PureJson.appendKey(sb, "summaryReason"); PureJson.appendString(sb, reason)
            }
            PureJson.appendKey(sb, "points"); appendPoints(sb, unit.points)
            sb.append('}')
        }
        sb.append('}')
    }

    private fun appendPoints(sb: StringBuilder, points: Map<String, ResolvedPointRecord>) {
        sb.append('{')
        var first = true
        for ((pointId, point) in points) {
            PureJson.appendKey(sb, pointId, first = first)
            first = false
            sb.append('{')
            PureJson.appendKey(sb, "status", first = true); PureJson.appendString(sb, point.status.name)
            point.strategyUsed?.let { strat ->
                PureJson.appendKey(sb, "strategyUsed"); PureJson.appendString(sb, strat.name)
            }
            PureJson.appendKey(sb, "candidatesFound"); sb.append(point.candidatesFound)
            point.diagnosticHint?.let { hint ->
                PureJson.appendKey(sb, "diagnosticHint"); PureJson.appendString(sb, hint)
            }
            PureJson.appendKey(sb, "members"); appendMembers(sb, point.members)
            sb.append('}')
        }
        sb.append('}')
    }

    private fun appendMembers(sb: StringBuilder, members: List<ResolvedMemberDescriptor>) {
        sb.append('[')
        members.forEachIndexed { idx, m ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "kind", first = true); PureJson.appendString(sb, m.kind.name)
            PureJson.appendKey(sb, "owner"); PureJson.appendString(sb, m.owner)
            PureJson.appendKey(sb, "name"); PureJson.appendString(sb, m.name)
            PureJson.appendKey(sb, "descriptor"); PureJson.appendString(sb, m.descriptor)
            PureJson.appendKey(sb, "isStatic"); sb.append(m.isStatic)
            sb.append('}')
        }
        sb.append(']')
    }

    private fun appendStringList(sb: StringBuilder, values: List<String>) {
        sb.append('[')
        values.forEachIndexed { idx, v ->
            if (idx > 0) sb.append(',')
            PureJson.appendString(sb, v)
        }
        sb.append(']')
    }

    private fun decodeFingerprint(map: Map<String, Any?>): ApkFingerprint? {
        val packageName = map.reqString("packageName") ?: return null
        val longVersionCode = map.reqLong("longVersionCode") ?: return null
        val versionName = map.reqString("versionName") ?: return null
        val lastUpdateTime = map.reqLong("lastUpdateTime") ?: return null
        val apkSetHash = map.reqString("apkSetHash") ?: return null
        val rawSplits = map["splitNames"] as? List<*> ?: return null
        val splitNames = ArrayList<String>(rawSplits.size)
        for (item in rawSplits) {
            splitNames.add(item as? String ?: return null)
        }
        val moduleVersionCode = map.reqInt("moduleVersionCode") ?: return null
        val scanSchemaVersion = map.reqInt("scanSchemaVersion") ?: return null
        val specRevision = map.reqString("specRevision") ?: return null
        val androidSdkInt = map.reqInt("androidSdkInt") ?: return null
        val fastKey = map.reqString("fastKey") ?: return null
        return ApkFingerprint(
            packageName = packageName,
            longVersionCode = longVersionCode,
            versionName = versionName,
            lastUpdateTime = lastUpdateTime,
            apkSetHash = apkSetHash,
            splitNames = splitNames,
            moduleVersionCode = moduleVersionCode,
            scanSchemaVersion = scanSchemaVersion,
            specRevision = specRevision,
            androidSdkInt = androidSdkInt,
            fastKey = fastKey,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeUnit(map: Map<String, Any?>): ScannedUnitResult? {
        val unitId = map.reqString("unitId") ?: return null
        val featureId = map.reqString("featureId") ?: return null
        val status = StaticUnitStatus.fromName(map.reqString("status")) ?: return null
        val summaryReason = map.optString("summaryReason")
        val pointsMap = map["points"] as? Map<String, Any?> ?: return null
        val points = LinkedHashMap<String, ResolvedPointRecord>(pointsMap.size)
        for ((pointId, rawPoint) in pointsMap) {
            val pointObj = rawPoint as? Map<String, Any?> ?: return null
            points[pointId] = decodePoint(pointObj) ?: return null
        }
        return ScannedUnitResult(
            unitId = unitId,
            featureId = featureId,
            status = status,
            summaryReason = summaryReason,
            points = points,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodePoint(map: Map<String, Any?>): ResolvedPointRecord? {
        val status = PointResolveStatus.fromName(map.reqString("status")) ?: return null
        val rawStrat = map["strategyUsed"]
        val strategyUsed = if (rawStrat == null) {
            null
        } else {
            StrategyKind.fromName(rawStrat as? String) ?: return null
        }
        val candidatesFound = map.reqInt("candidatesFound") ?: return null
        val diagnosticHint = map.optString("diagnosticHint")
        val rawMembers = map["members"] as? List<*> ?: return null
        val members = ArrayList<ResolvedMemberDescriptor>(rawMembers.size)
        for (rawMember in rawMembers) {
            val memberObj = rawMember as? Map<String, Any?> ?: return null
            members.add(decodeMember(memberObj) ?: return null)
        }
        return ResolvedPointRecord(
            status = status,
            strategyUsed = strategyUsed,
            candidatesFound = candidatesFound,
            diagnosticHint = diagnosticHint,
            members = members,
        )
    }

    private fun decodeMember(map: Map<String, Any?>): ResolvedMemberDescriptor? {
        val kind = MemberKind.fromName(map.reqString("kind")) ?: return null
        if (kind == MemberKind.METHOD_GROUP) return null
        val owner = map.reqString("owner") ?: return null
        val name = map.reqString("name") ?: return null
        val descriptor = map.reqString("descriptor") ?: return null
        val isStatic = map["isStatic"] as? Boolean ?: return null
        return ResolvedMemberDescriptor(
            kind = kind,
            owner = owner,
            name = name,
            descriptor = descriptor,
            isStatic = isStatic,
        )
    }
}

internal fun Map<String, Any?>.reqString(key: String): String? = this[key] as? String

internal fun Map<String, Any?>.optString(key: String): String? {
    val value = this[key] ?: return null
    return value as? String
}

internal fun Map<String, Any?>.reqInt(key: String): Int? = (this[key] as? Number)?.toInt()

internal fun Map<String, Any?>.reqLong(key: String): Long? = (this[key] as? Number)?.toLong()

internal fun Map<String, Any?>.reqBool(key: String): Boolean? = this[key] as? Boolean
