package com.alfred.wearbridge.core.compat.adaptation

import com.alfred.wearbridge.core.health.PureJson

/**
 * Pure-JVM, zero-reflection JSON codec for [AdaptationCatalog] (`supported_apps_v1.json`) and
 * optional remote JSON metadata overlay merging.
 *
 * R8-safe and resilient to corrupt, truncated, or future-schema payloads.
 */
object AdaptationCatalogCodec {

    /**
     * Decodes a full [AdaptationCatalog] from JSON.
     *
     * Returns `null` when JSON is malformed, `catalogSchemaVersion` mismatches
     * [AdaptationCatalog.CURRENT_SCHEMA_VERSION], or [currentModuleVersionCode] is lower than
     * `minModuleVersionCode`.
     */
    @Suppress("UNCHECKED_CAST")
    fun decode(
        json: String,
        currentModuleVersionCode: Int? = null,
    ): AdaptationCatalog? {
        if (json.isBlank()) return null
        val root = try {
            PureJson.parse(json) as? Map<String, Any?>
        } catch (_: Throwable) {
            return null
        } ?: return null

        val schemaVersion = root.reqInt("catalogSchemaVersion") ?: return null
        if (schemaVersion != AdaptationCatalog.CURRENT_SCHEMA_VERSION) return null

        val catalogVersion = root.reqString("catalogVersion")?.takeIf { it.isNotBlank() } ?: return null
        val minModuleVersionCode = root.optInt("minModuleVersionCode") ?: 1
        if (currentModuleVersionCode != null && minModuleVersionCode > currentModuleVersionCode) {
            return null
        }

        val rawApps = root["apps"] as? List<*> ?: return null
        val apps = ArrayList<SupportedAppSpec>(rawApps.size)
        val seenIds = HashSet<String>(rawApps.size)
        for (raw in rawApps) {
            val obj = raw as? Map<String, Any?> ?: return null
            val app = decodeAppSpec(obj) ?: return null
            if (!seenIds.add(app.appId)) return null
            apps.add(app)
        }

        val rawNotes = root["notes"] as? List<*> ?: emptyList<Any?>()
        val notes = ArrayList<CapabilityNote>(rawNotes.size)
        for (raw in rawNotes) {
            val obj = raw as? Map<String, Any?> ?: return null
            val note = decodeCapabilityNote(obj) ?: return null
            notes.add(note)
        }

        return AdaptationCatalog(
            catalogSchemaVersion = schemaVersion,
            catalogVersion = catalogVersion,
            minModuleVersionCode = minModuleVersionCode,
            apps = apps,
            notes = notes,
        )
    }

    /**
     * Encodes an [AdaptationCatalog] into canonical JSON for round-trip testing and local caching.
     */
    fun encode(catalog: AdaptationCatalog): String = buildString(4096) {
        append('{')
        PureJson.appendKey(this, "catalogSchemaVersion", first = true); append(catalog.catalogSchemaVersion)
        PureJson.appendKey(this, "catalogVersion"); PureJson.appendString(this, catalog.catalogVersion)
        PureJson.appendKey(this, "minModuleVersionCode"); append(catalog.minModuleVersionCode)
        PureJson.appendKey(this, "apps")
        append('[')
        catalog.apps.forEachIndexed { idx, app ->
            if (idx > 0) append(',')
            appendAppSpec(this, app)
        }
        append(']')
        PureJson.appendKey(this, "notes")
        append('[')
        catalog.notes.forEachIndexed { idx, note ->
            if (idx > 0) append(',')
            appendCapabilityNote(this, note)
        }
        append(']')
        append('}')
    }

    /**
     * Merges an optional remote JSON metadata overlay onto [baseline].
     *
     * Safety guarantees:
     * - Returns [baseline] untouched if [overlayJson] fails parsing, has an unsupported schema
     *   version, or requires a newer `minModuleVersionCode`.
     * - For existing `appId` entries, allows updating metadata (`displayName`, `roleSummary`,
     *   `versionRange` bounds/recommendations/denylist/behaviorNotes, `variants`), while preserving
     *   safety-critical invariants from [baseline] (`requiresLsposedScope`, `linkedHookUnitIds`,
     *   `minAndroidSdk`, `platform`, `packageName`).
     * - Allows appending complete new [SupportedAppSpec] entries (e.g. a newly released watch
     *   plugin package) and updating/appending [CapabilityNote] entries by `id`.
     */
    @Suppress("UNCHECKED_CAST")
    fun mergeOverlay(
        baseline: AdaptationCatalog,
        overlayJson: String,
        currentModuleVersionCode: Int? = null,
    ): AdaptationCatalog {
        if (overlayJson.isBlank()) return baseline
        val root = try {
            PureJson.parse(overlayJson) as? Map<String, Any?>
        } catch (_: Throwable) {
            return baseline
        } ?: return baseline

        val schemaVersion = root.reqInt("catalogSchemaVersion") ?: return baseline
        if (schemaVersion != AdaptationCatalog.CURRENT_SCHEMA_VERSION) return baseline

        val minModule = root.optInt("minModuleVersionCode") ?: 1
        if (currentModuleVersionCode != null && minModule > currentModuleVersionCode) {
            return baseline
        }

        val overlayVersion = root.optString("catalogVersion")?.takeIf { it.isNotBlank() }
            ?: baseline.catalogVersion

        val mergedAppsById = LinkedHashMap<String, SupportedAppSpec>(baseline.apps.size + 4)
        for (app in baseline.apps) {
            mergedAppsById[app.appId] = app
        }

        val rawApps = root["apps"] as? List<*>
        if (rawApps != null) {
            for (raw in rawApps) {
                val obj = raw as? Map<String, Any?> ?: continue
                val appId = obj.reqString("appId")?.takeIf { it.isNotBlank() } ?: continue
                val existing = mergedAppsById[appId]
                if (existing != null) {
                    mergedAppsById[appId] = applyAppPatch(existing, obj)
                } else {
                    decodeAppSpec(obj)?.let { newApp ->
                        mergedAppsById[appId] = newApp
                    }
                }
            }
        }

        val mergedNotesById = LinkedHashMap<String, CapabilityNote>(baseline.notes.size + 2)
        for (note in baseline.notes) {
            mergedNotesById[note.id] = note
        }
        val rawNotes = root["notes"] as? List<*>
        if (rawNotes != null) {
            for (raw in rawNotes) {
                val obj = raw as? Map<String, Any?> ?: continue
                decodeCapabilityNote(obj)?.let { note ->
                    mergedNotesById[note.id] = note
                }
            }
        }

        return AdaptationCatalog(
            catalogSchemaVersion = baseline.catalogSchemaVersion,
            catalogVersion = overlayVersion,
            minModuleVersionCode = maxOf(baseline.minModuleVersionCode, minModule),
            apps = mergedAppsById.values.toList(),
            notes = mergedNotesById.values.toList(),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyAppPatch(existing: SupportedAppSpec, patch: Map<String, Any?>): SupportedAppSpec {
        val patchedRange = (patch["versionRange"] as? Map<String, Any?>)?.let { vrObj ->
            mergeVersionRange(existing.versionRange, vrObj)
        } ?: existing.versionRange

        val patchedVariants = (patch["variants"] as? List<*>)?.let { rawList ->
            val byId = LinkedHashMap<String, AppVariantSpec>()
            existing.variants.forEach { byId[it.variantId] = it }
            for (item in rawList) {
                val obj = item as? Map<String, Any?> ?: continue
                decodeVariantSpec(obj)?.let { v -> byId[v.variantId] = v }
            }
            byId.values.toList()
        } ?: existing.variants

        return existing.copy(
            displayName = patch.optString("displayName")?.takeIf { it.isNotBlank() } ?: existing.displayName,
            roleSummary = patch.optString("roleSummary") ?: existing.roleSummary,
            versionRange = patchedRange,
            variants = patchedVariants,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun mergeVersionRange(base: VersionRangeSpec, patch: Map<String, Any?>): VersionRangeSpec {
        val minSupported = if ("minSupported" in patch) {
            (patch["minSupported"] as? Map<String, Any?>)?.let(::decodeVersionBound)
        } else {
            base.minSupported
        }
        val testedMin = if ("testedMin" in patch) {
            (patch["testedMin"] as? Map<String, Any?>)?.let(::decodeVersionBound)
        } else {
            base.testedMin
        }
        val testedMax = if ("testedMax" in patch) {
            (patch["testedMax"] as? Map<String, Any?>)?.let(::decodeVersionBound)
        } else {
            base.testedMax
        }
        val recommended = if ("recommendedPattern" in patch) {
            patch.optString("recommendedPattern")
        } else {
            base.recommendedPattern
        }
        val regex = if ("versionNameRegex" in patch) {
            patch.optString("versionNameRegex")
        } else {
            base.versionNameRegex
        }
        val mergedDeny = (patch["denylist"] as? List<*>)?.let { rawList ->
            val byId = LinkedHashMap<String, IncompatibleVersionRule>()
            base.denylist.forEach { byId[it.id] = it }
            for (item in rawList) {
                val obj = item as? Map<String, Any?> ?: continue
                decodeDenyRule(obj)?.let { rule -> byId[rule.id] = rule }
            }
            byId.values.toList()
        } ?: base.denylist

        val mergedNotes = (patch["behaviorNotes"] as? List<*>)?.mapNotNull { item ->
            (item as? Map<String, Any?>)?.let(::decodeBehaviorNote)
        } ?: base.behaviorNotes

        return VersionRangeSpec(
            minSupported = minSupported,
            testedMin = testedMin,
            testedMax = testedMax,
            recommendedPattern = recommended,
            versionNameRegex = regex,
            denylist = mergedDeny,
            behaviorNotes = mergedNotes,
        )
    }

    // ---- Decoding helpers ----

    @Suppress("UNCHECKED_CAST")
    private fun decodeAppSpec(map: Map<String, Any?>): SupportedAppSpec? {
        val appId = map.reqString("appId")?.takeIf { it.isNotBlank() } ?: return null
        val packageName = map.reqString("packageName")?.takeIf { it.isNotBlank() } ?: return null
        val displayName = map.reqString("displayName")?.takeIf { it.isNotBlank() } ?: return null
        val category = AppCategory.fromName(map.reqString("category")) ?: return null
        val tier = RequirementTier.fromName(map.reqString("tier")) ?: return null
        val platform = map.optString("platform")?.let { HostPlatform.fromName(it) ?: return null }
            ?: HostPlatform.PHONE_ANDROID
        val romApplicability = map.optString("romApplicability")?.let { RomApplicability.fromName(it) ?: return null }
            ?: RomApplicability.ANY_ANDROID_14_PLUS
        val verificationDepth = map.optString("verificationDepth")?.let { VerificationDepth.fromName(it) ?: return null }
            ?: VerificationDepth.RUNTIME_OR_VERSION_ONLY

        val versionRange = (map["versionRange"] as? Map<String, Any?>)?.let { decodeVersionRange(it) ?: return null }
            ?: VersionRangeSpec()

        val rawVariants = map["variants"] as? List<*> ?: emptyList<Any?>()
        val variants = ArrayList<AppVariantSpec>(rawVariants.size)
        for (raw in rawVariants) {
            val obj = raw as? Map<String, Any?> ?: return null
            variants.add(decodeVariantSpec(obj) ?: return null)
        }

        return SupportedAppSpec(
            appId = appId,
            packageName = packageName,
            displayName = displayName,
            familyId = map.optString("familyId")?.takeIf { it.isNotBlank() },
            category = category,
            tier = tier,
            platform = platform,
            romApplicability = romApplicability,
            requiresLsposedScope = map.optBool("requiresLsposedScope") ?: false,
            requiresRootForFullFeature = map.optBool("requiresRootForFullFeature") ?: false,
            minAndroidSdk = map.optInt("minAndroidSdk") ?: 34,
            verificationDepth = verificationDepth,
            roleSummary = map.optString("roleSummary").orEmpty(),
            dependsOnAppIds = map.optStringSet("dependsOnAppIds"),
            affectedFeatureIds = map.optStringSet("affectedFeatureIds"),
            linkedConfigSwitchKeys = map.optStringSet("linkedConfigSwitchKeys"),
            linkedHookUnitIds = map.optStringSet("linkedHookUnitIds"),
            legacyHookNames = map.optStringSet("legacyHookNames"),
            versionRange = versionRange,
            variants = variants,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeVersionRange(map: Map<String, Any?>): VersionRangeSpec? {
        val minSupported = (map["minSupported"] as? Map<String, Any?>)?.let(::decodeVersionBound)
        val testedMin = (map["testedMin"] as? Map<String, Any?>)?.let(::decodeVersionBound)
        val testedMax = (map["testedMax"] as? Map<String, Any?>)?.let(::decodeVersionBound)

        val rawDeny = map["denylist"] as? List<*> ?: emptyList<Any?>()
        val denylist = ArrayList<IncompatibleVersionRule>(rawDeny.size)
        for (raw in rawDeny) {
            val obj = raw as? Map<String, Any?> ?: return null
            denylist.add(decodeDenyRule(obj) ?: return null)
        }

        val rawNotes = map["behaviorNotes"] as? List<*> ?: emptyList<Any?>()
        val notes = ArrayList<VersionBehaviorNote>(rawNotes.size)
        for (raw in rawNotes) {
            val obj = raw as? Map<String, Any?> ?: return null
            notes.add(decodeBehaviorNote(obj) ?: return null)
        }

        return VersionRangeSpec(
            minSupported = minSupported,
            testedMin = testedMin,
            testedMax = testedMax,
            recommendedPattern = map.optString("recommendedPattern")?.takeIf { it.isNotBlank() },
            versionNameRegex = map.optString("versionNameRegex")?.takeIf { it.isNotBlank() },
            denylist = denylist,
            behaviorNotes = notes,
        )
    }

    private fun decodeVersionBound(map: Map<String, Any?>): VersionBound = VersionBound(
        versionName = map.optString("versionName")?.takeIf { it.isNotBlank() },
        versionCode = map.optLong("versionCode"),
        inclusive = map.optBool("inclusive") ?: true,
    )

    @Suppress("UNCHECKED_CAST")
    private fun decodeDenyRule(map: Map<String, Any?>): IncompatibleVersionRule? {
        val id = map.reqString("id")?.takeIf { it.isNotBlank() } ?: return null
        val severity = RuleSeverity.fromName(map.reqString("severity")) ?: return null
        val reason = map.reqString("reason")?.takeIf { it.isNotBlank() } ?: return null
        val action = map.optString("remediationAction")?.let { RemediationAction.fromName(it) ?: return null }
        return IncompatibleVersionRule(
            id = id,
            matchPrefix = map.optString("matchPrefix")?.takeIf { it.isNotBlank() },
            minBound = (map["minBound"] as? Map<String, Any?>)?.let(::decodeVersionBound),
            maxBound = (map["maxBound"] as? Map<String, Any?>)?.let(::decodeVersionBound),
            variantId = map.optString("variantId")?.takeIf { it.isNotBlank() },
            severity = severity,
            reason = reason,
            remediationAction = action,
            affectedFeatureIds = map.optStringSet("affectedFeatureIds"),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeBehaviorNote(map: Map<String, Any?>): VersionBehaviorNote? {
        val note = map.reqString("note")?.takeIf { it.isNotBlank() } ?: return null
        return VersionBehaviorNote(
            minBound = (map["minBound"] as? Map<String, Any?>)?.let(::decodeVersionBound),
            maxBound = (map["maxBound"] as? Map<String, Any?>)?.let(::decodeVersionBound),
            variantId = map.optString("variantId")?.takeIf { it.isNotBlank() },
            note = note,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeVariantSpec(map: Map<String, Any?>): AppVariantSpec? {
        val variantId = map.reqString("variantId")?.takeIf { it.isNotBlank() } ?: return null
        val displayLabel = map.reqString("displayLabel")?.takeIf { it.isNotBlank() } ?: return null
        val supported = map.optBool("supported") ?: true
        val rawProbes = map["probes"] as? List<*> ?: emptyList<Any?>()
        val probes = ArrayList<VariantProbeRule>(rawProbes.size)
        for (raw in rawProbes) {
            val obj = raw as? Map<String, Any?> ?: return null
            probes.add(decodeProbeRule(obj) ?: return null)
        }
        val overrideRange = (map["versionRangeOverride"] as? Map<String, Any?>)?.let {
            decodeVersionRange(it) ?: return null
        }
        return AppVariantSpec(
            variantId = variantId,
            displayLabel = displayLabel,
            supported = supported,
            probes = probes,
            versionRangeOverride = overrideRange,
            variantHint = map.optString("variantHint")?.takeIf { it.isNotBlank() },
        )
    }

    private fun decodeProbeRule(map: Map<String, Any?>): VariantProbeRule? {
        return when (map.reqString("type")) {
            "HAS_PROVIDER_CLASS" -> {
                val cls = map.reqString("className")?.takeIf { it.isNotBlank() } ?: return null
                VariantProbeRule.HasProviderClass(cls)
            }
            "HAS_AUTHORITY" -> {
                val auth = map.reqString("authority")?.takeIf { it.isNotBlank() } ?: return null
                VariantProbeRule.HasAuthority(auth)
            }
            "HAS_META_DATA" -> {
                val key = map.reqString("key")?.takeIf { it.isNotBlank() } ?: return null
                VariantProbeRule.HasMetaData(key = key, expected = map.optString("expected"))
            }
            "SIGNING_CERT_SHA256_IN" -> {
                val digests = map.optStringSet("digests")
                if (digests.isEmpty()) return null
                VariantProbeRule.SigningCertSha256In(digests)
            }
            "DEX_CLASS_OR_STRING" -> {
                val cls = map.optString("className")?.takeIf { it.isNotBlank() }
                val str = map.optString("stringLiteral")?.takeIf { it.isNotBlank() }
                if (cls == null && str == null) return null
                VariantProbeRule.DexClassOrStringExists(className = cls, stringLiteral = str)
            }
            "VERSION_NAME_MATCHES" -> {
                val regex = map.reqString("regex")?.takeIf { it.isNotBlank() } ?: return null
                VariantProbeRule.VersionNameMatches(regex)
            }
            else -> null
        }
    }

    private fun decodeCapabilityNote(map: Map<String, Any?>): CapabilityNote? {
        val id = map.reqString("id")?.takeIf { it.isNotBlank() } ?: return null
        val title = map.reqString("title")?.takeIf { it.isNotBlank() } ?: return null
        val summary = map.reqString("summary")?.takeIf { it.isNotBlank() } ?: return null
        val rom = map.optString("romApplicability")?.let { RomApplicability.fromName(it) ?: return null }
            ?: RomApplicability.ANY_ANDROID_14_PLUS
        return CapabilityNote(id = id, title = title, summary = summary, romApplicability = rom)
    }

    // ---- Encoding helpers ----

    private fun appendAppSpec(sb: StringBuilder, app: SupportedAppSpec) {
        sb.append('{')
        PureJson.appendKey(sb, "appId", first = true); PureJson.appendString(sb, app.appId)
        PureJson.appendKey(sb, "packageName"); PureJson.appendString(sb, app.packageName)
        PureJson.appendKey(sb, "displayName"); PureJson.appendString(sb, app.displayName)
        app.familyId?.let { PureJson.appendKey(sb, "familyId"); PureJson.appendString(sb, it) }
        PureJson.appendKey(sb, "category"); PureJson.appendString(sb, app.category.name)
        PureJson.appendKey(sb, "tier"); PureJson.appendString(sb, app.tier.name)
        PureJson.appendKey(sb, "platform"); PureJson.appendString(sb, app.platform.name)
        PureJson.appendKey(sb, "romApplicability"); PureJson.appendString(sb, app.romApplicability.name)
        PureJson.appendKey(sb, "requiresLsposedScope"); sb.append(app.requiresLsposedScope)
        PureJson.appendKey(sb, "requiresRootForFullFeature"); sb.append(app.requiresRootForFullFeature)
        PureJson.appendKey(sb, "minAndroidSdk"); sb.append(app.minAndroidSdk)
        PureJson.appendKey(sb, "verificationDepth"); PureJson.appendString(sb, app.verificationDepth.name)
        PureJson.appendKey(sb, "roleSummary"); PureJson.appendString(sb, app.roleSummary)
        if (app.dependsOnAppIds.isNotEmpty()) {
            PureJson.appendKey(sb, "dependsOnAppIds"); appendStrings(sb, app.dependsOnAppIds)
        }
        if (app.affectedFeatureIds.isNotEmpty()) {
            PureJson.appendKey(sb, "affectedFeatureIds"); appendStrings(sb, app.affectedFeatureIds)
        }
        if (app.linkedConfigSwitchKeys.isNotEmpty()) {
            PureJson.appendKey(sb, "linkedConfigSwitchKeys"); appendStrings(sb, app.linkedConfigSwitchKeys)
        }
        if (app.linkedHookUnitIds.isNotEmpty()) {
            PureJson.appendKey(sb, "linkedHookUnitIds"); appendStrings(sb, app.linkedHookUnitIds)
        }
        if (app.legacyHookNames.isNotEmpty()) {
            PureJson.appendKey(sb, "legacyHookNames"); appendStrings(sb, app.legacyHookNames)
        }
        PureJson.appendKey(sb, "versionRange"); appendVersionRange(sb, app.versionRange)
        if (app.variants.isNotEmpty()) {
            PureJson.appendKey(sb, "variants")
            sb.append('[')
            app.variants.forEachIndexed { i, v ->
                if (i > 0) sb.append(',')
                appendVariantSpec(sb, v)
            }
            sb.append(']')
        }
        sb.append('}')
    }

    private fun appendVersionRange(sb: StringBuilder, range: VersionRangeSpec) {
        sb.append('{')
        var first = true
        range.minSupported?.let {
            PureJson.appendKey(sb, "minSupported", first = first); first = false
            appendVersionBound(sb, it)
        }
        range.testedMin?.let {
            PureJson.appendKey(sb, "testedMin", first = first); first = false
            appendVersionBound(sb, it)
        }
        range.testedMax?.let {
            PureJson.appendKey(sb, "testedMax", first = first); first = false
            appendVersionBound(sb, it)
        }
        range.recommendedPattern?.let {
            PureJson.appendKey(sb, "recommendedPattern", first = first); first = false
            PureJson.appendString(sb, it)
        }
        range.versionNameRegex?.let {
            PureJson.appendKey(sb, "versionNameRegex", first = first); first = false
            PureJson.appendString(sb, it)
        }
        if (range.denylist.isNotEmpty()) {
            PureJson.appendKey(sb, "denylist", first = first); first = false
            sb.append('[')
            range.denylist.forEachIndexed { i, r ->
                if (i > 0) sb.append(',')
                appendDenyRule(sb, r)
            }
            sb.append(']')
        }
        if (range.behaviorNotes.isNotEmpty()) {
            PureJson.appendKey(sb, "behaviorNotes", first = first)
            sb.append('[')
            range.behaviorNotes.forEachIndexed { i, n ->
                if (i > 0) sb.append(',')
                appendBehaviorNote(sb, n)
            }
            sb.append(']')
        }
        sb.append('}')
    }

    private fun appendVersionBound(sb: StringBuilder, b: VersionBound) {
        sb.append('{')
        var first = true
        b.versionName?.let {
            PureJson.appendKey(sb, "versionName", first = first); first = false
            PureJson.appendString(sb, it)
        }
        b.versionCode?.let {
            PureJson.appendKey(sb, "versionCode", first = first); first = false
            sb.append(it)
        }
        PureJson.appendKey(sb, "inclusive", first = first); sb.append(b.inclusive)
        sb.append('}')
    }

    private fun appendDenyRule(sb: StringBuilder, r: IncompatibleVersionRule) {
        sb.append('{')
        PureJson.appendKey(sb, "id", first = true); PureJson.appendString(sb, r.id)
        r.matchPrefix?.let { PureJson.appendKey(sb, "matchPrefix"); PureJson.appendString(sb, it) }
        r.minBound?.let { PureJson.appendKey(sb, "minBound"); appendVersionBound(sb, it) }
        r.maxBound?.let { PureJson.appendKey(sb, "maxBound"); appendVersionBound(sb, it) }
        r.variantId?.let { PureJson.appendKey(sb, "variantId"); PureJson.appendString(sb, it) }
        PureJson.appendKey(sb, "severity"); PureJson.appendString(sb, r.severity.name)
        PureJson.appendKey(sb, "reason"); PureJson.appendString(sb, r.reason)
        r.remediationAction?.let { PureJson.appendKey(sb, "remediationAction"); PureJson.appendString(sb, it.name) }
        if (r.affectedFeatureIds.isNotEmpty()) {
            PureJson.appendKey(sb, "affectedFeatureIds"); appendStrings(sb, r.affectedFeatureIds)
        }
        sb.append('}')
    }

    private fun appendBehaviorNote(sb: StringBuilder, n: VersionBehaviorNote) {
        sb.append('{')
        var first = true
        n.minBound?.let {
            PureJson.appendKey(sb, "minBound", first = first); first = false
            appendVersionBound(sb, it)
        }
        n.maxBound?.let {
            PureJson.appendKey(sb, "maxBound", first = first); first = false
            appendVersionBound(sb, it)
        }
        n.variantId?.let {
            PureJson.appendKey(sb, "variantId", first = first); first = false
            PureJson.appendString(sb, it)
        }
        PureJson.appendKey(sb, "note", first = first); PureJson.appendString(sb, n.note)
        sb.append('}')
    }

    private fun appendVariantSpec(sb: StringBuilder, v: AppVariantSpec) {
        sb.append('{')
        PureJson.appendKey(sb, "variantId", first = true); PureJson.appendString(sb, v.variantId)
        PureJson.appendKey(sb, "displayLabel"); PureJson.appendString(sb, v.displayLabel)
        PureJson.appendKey(sb, "supported"); sb.append(v.supported)
        if (v.probes.isNotEmpty()) {
            PureJson.appendKey(sb, "probes")
            sb.append('[')
            v.probes.forEachIndexed { i, p ->
                if (i > 0) sb.append(',')
                appendProbeRule(sb, p)
            }
            sb.append(']')
        }
        v.versionRangeOverride?.let {
            PureJson.appendKey(sb, "versionRangeOverride"); appendVersionRange(sb, it)
        }
        v.variantHint?.let { PureJson.appendKey(sb, "variantHint"); PureJson.appendString(sb, it) }
        sb.append('}')
    }

    private fun appendProbeRule(sb: StringBuilder, p: VariantProbeRule) {
        sb.append('{')
        when (p) {
            is VariantProbeRule.HasProviderClass -> {
                PureJson.appendKey(sb, "type", first = true); PureJson.appendString(sb, "HAS_PROVIDER_CLASS")
                PureJson.appendKey(sb, "className"); PureJson.appendString(sb, p.className)
            }
            is VariantProbeRule.HasAuthority -> {
                PureJson.appendKey(sb, "type", first = true); PureJson.appendString(sb, "HAS_AUTHORITY")
                PureJson.appendKey(sb, "authority"); PureJson.appendString(sb, p.authority)
            }
            is VariantProbeRule.HasMetaData -> {
                PureJson.appendKey(sb, "type", first = true); PureJson.appendString(sb, "HAS_META_DATA")
                PureJson.appendKey(sb, "key"); PureJson.appendString(sb, p.key)
                p.expected?.let { PureJson.appendKey(sb, "expected"); PureJson.appendString(sb, it) }
            }
            is VariantProbeRule.SigningCertSha256In -> {
                PureJson.appendKey(sb, "type", first = true); PureJson.appendString(sb, "SIGNING_CERT_SHA256_IN")
                PureJson.appendKey(sb, "digests"); appendStrings(sb, p.digests)
            }
            is VariantProbeRule.DexClassOrStringExists -> {
                PureJson.appendKey(sb, "type", first = true); PureJson.appendString(sb, "DEX_CLASS_OR_STRING")
                p.className?.let { PureJson.appendKey(sb, "className"); PureJson.appendString(sb, it) }
                p.stringLiteral?.let { PureJson.appendKey(sb, "stringLiteral"); PureJson.appendString(sb, it) }
            }
            is VariantProbeRule.VersionNameMatches -> {
                PureJson.appendKey(sb, "type", first = true); PureJson.appendString(sb, "VERSION_NAME_MATCHES")
                PureJson.appendKey(sb, "regex"); PureJson.appendString(sb, p.regex)
            }
        }
        sb.append('}')
    }

    private fun appendCapabilityNote(sb: StringBuilder, note: CapabilityNote) {
        sb.append('{')
        PureJson.appendKey(sb, "id", first = true); PureJson.appendString(sb, note.id)
        PureJson.appendKey(sb, "title"); PureJson.appendString(sb, note.title)
        PureJson.appendKey(sb, "summary"); PureJson.appendString(sb, note.summary)
        PureJson.appendKey(sb, "romApplicability"); PureJson.appendString(sb, note.romApplicability.name)
        sb.append('}')
    }

    private fun appendStrings(sb: StringBuilder, values: Collection<String>) {
        sb.append('[')
        values.forEachIndexed { idx, v ->
            if (idx > 0) sb.append(',')
            PureJson.appendString(sb, v)
        }
        sb.append(']')
    }

    // ---- Map accessors ----

    private fun Map<String, Any?>.reqString(key: String): String? = this[key] as? String
    private fun Map<String, Any?>.optString(key: String): String? = this[key] as? String
    private fun Map<String, Any?>.reqInt(key: String): Int? = (this[key] as? Number)?.toInt()
    private fun Map<String, Any?>.optInt(key: String): Int? = (this[key] as? Number)?.toInt()
    private fun Map<String, Any?>.optLong(key: String): Long? = (this[key] as? Number)?.toLong()
    private fun Map<String, Any?>.optBool(key: String): Boolean? = this[key] as? Boolean
    private fun Map<String, Any?>.optStringSet(key: String): Set<String> {
        val list = this[key] as? List<*> ?: return emptySet()
        val out = LinkedHashSet<String>(list.size)
        for (item in list) {
            (item as? String)?.takeIf { it.isNotBlank() }?.let(out::add)
        }
        return out
    }
}
