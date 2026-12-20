package com.alfred.wearbridge.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatCodecTest {

    private fun sampleManifest(
        scanMode: ScanMode = ScanMode.DEXKIT_STATIC,
        fallbackReason: ScanFallbackReason? = null,
    ): PackageScanManifest {
        val fp = ApkFingerprint(
            packageName = "com.sec.android.app.shealth",
            longVersionCode = 62714003L,
            versionName = "7.1.4.003",
            lastUpdateTime = 1_760_000_000_000L,
            apkSetHash = "0123456789abcdef",
            splitNames = listOf("split_config.arm64_v8a", "split_config.zh"),
            moduleVersionCode = 11,
            scanSchemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            specRevision = "a1b2c3d4",
            androidSdkInt = 36,
            fastKey = "com.sec.android.app.shealth|0123456789abcdef|m=11|s=1|r=a1b2c3d4|sdk=36",
        )
        return PackageScanManifest(
            schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            generation = 4L,
            scannedAtMs = 1_760_000_001_000L,
            scanDurationMs = 245L,
            scanMode = scanMode,
            scanFallbackReason = fallbackReason,
            fingerprint = fp,
            units = linkedMapOf(
                "shealth.region.china_account" to ScannedUnitResult(
                    unitId = "shealth.region.china_account",
                    featureId = "shealth_region_unlock",
                    status = StaticUnitStatus.AVAILABLE,
                    summaryReason = null,
                    points = linkedMapOf(
                        "china_account_predicate" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.DEX_SIGNATURE,
                            candidatesFound = 1,
                            diagnosticHint = "matched \"CN\" predicate",
                            members = listOf(
                                ResolvedMemberDescriptor(
                                    kind = MemberKind.METHOD,
                                    owner = "l6i",
                                    name = "z",
                                    descriptor = "(Landroid/content/Context;)Z",
                                    isStatic = true,
                                ),
                            ),
                        ),
                        "context_field" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(
                                ResolvedMemberDescriptor(
                                    kind = MemberKind.FIELD,
                                    owner = "nmd",
                                    name = "a",
                                    descriptor = "Landroid/content/Context;",
                                    isStatic = false,
                                ),
                            ),
                        ),
                    ),
                ),
                "shealth.region.health_connect" to ScannedUnitResult(
                    unitId = "shealth.region.health_connect",
                    featureId = "shealth_advanced_unlock",
                    status = StaticUnitStatus.INCOMPATIBLE_STATIC,
                    summaryReason = "AMBIGUOUS:base_flavor_gate",
                    points = linkedMapOf(
                        "base_flavor_gate" to ResolvedPointRecord(
                            status = PointResolveStatus.AMBIGUOUS,
                            strategyUsed = null,
                            candidatesFound = 2,
                            diagnosticHint = "found 2 candidates: [a.b, c.d]",
                            members = emptyList(),
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun manifestRoundTrip_dexkitStatic() {
        val original = sampleManifest()
        val encoded = CompatManifestCodec.encode(original)
        val decoded = CompatManifestCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun manifestRoundTrip_reflectOnlyFallbackWithReason() {
        val original = sampleManifest(
            scanMode = ScanMode.REFLECT_ONLY_FALLBACK,
            fallbackReason = ScanFallbackReason.DEX_STRIPPED_APK,
        )
        val encoded = CompatManifestCodec.encode(original)
        assertTrue(encoded.contains("\"scanFallbackReason\":\"DEX_STRIPPED_APK\""))
        val decoded = CompatManifestCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun manifestDecode_rejectsCorruptTruncatedAndUnknownSchema() {
        val validJson = CompatManifestCodec.encode(sampleManifest())
        assertNull(CompatManifestCodec.decode(""))
        assertNull(CompatManifestCodec.decode("{"))
        assertNull(CompatManifestCodec.decode(validJson.substring(0, validJson.length / 2)))
        assertNull(CompatManifestCodec.decode("[]"))

        val wrongSchema = validJson.replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        assertNull(CompatManifestCodec.decode(wrongSchema))

        val unknownFallback = validJson.replace(
            "\"scanMode\":\"DEXKIT_STATIC\"",
            "\"scanMode\":\"DEXKIT_STATIC\",\"scanFallbackReason\":\"FUTURE_REASON\"",
        )
        assertNull(CompatManifestCodec.decode(unknownFallback))

        val methodGroupMember = validJson.replace("\"kind\":\"METHOD\"", "\"kind\":\"METHOD_GROUP\"")
        assertNull(CompatManifestCodec.decode(methodGroupMember))
    }

    @Test
    fun reportCodecs_roundTripAllPayloads() {
        val summary = InstallSummaryPayload(
            units = listOf(
                InstallSummaryUnit("plugin.alarm.bridge", HookAvailabilityState.AVAILABLE, 6, 4L, false),
                InstallSummaryUnit("plugin.timer.main", HookAvailabilityState.DEGRADED, 3, 2L, true),
            ),
        )
        assertEquals(summary, CompatReportCodec.decodeInstallSummary(CompatReportCodec.encodeInstallSummary(summary)))

        val fault = RuntimeFaultPayload(
            unitId = "shm.region.core",
            pointId = "root_check",
            phase = FaultPhase.INVOCATION,
            tripped = true,
            errorClass = "java.lang.NoSuchMethodError",
            errorMessage = "missing \"ll.a.j\"",
            stackTop = "com.alfred.wearbridge.hook.unlock.ShmRegionHook.install:42",
            failureCount = 1,
            resetGen = 2,
        )
        assertEquals(fault, CompatReportCodec.decodeRuntimeFault(CompatReportCodec.encodeRuntimeFault(fault)))

        val miss = CacheMissPayload(
            reason = CacheMissReason.FP_MISMATCH,
            expectedFastKey = "com.mi.health|deadbeef01234567|m=11|s=1|r=12345678|sdk=36",
        )
        assertEquals(miss, CompatReportCodec.decodeCacheMiss(CompatReportCodec.encodeCacheMiss(miss)))
    }

    @Test
    fun reportCodecs_rejectMalformedAndOversized() {
        assertNull(CompatReportCodec.decodeInstallSummary(""))
        assertNull(CompatReportCodec.decodeRuntimeFault("{invalid"))
        assertNull(CompatReportCodec.decodeCacheMiss("{\"reason\":\"UNKNOWN\",\"expectedFastKey\":\"x\"}"))

        val oversized = "{\"reason\":\"FP_MISMATCH\",\"expectedFastKey\":\"${"a".repeat(CompatIndexKeys.MAX_REPORT_PAYLOAD_BYTES)}\"}"
        assertNull(CompatReportCodec.decodeCacheMiss(oversized))
    }

    @Test
    fun trippedRecord_roundTripsWithPipeDelimitedFastKey() {
        val fastKey = "com.samsung.wearable.watchuniteplugin|0123456789abcdef|m=11|s=1|r=a1b2c3d4|sdk=36"
        val record = TrippedRecord(
            fastKey = fastKey,
            resetGen = 3,
            reasonCode = "LINKAGE_FATAL:NoSuchMethodError",
            timestampMs = 1_760_000_123_456L,
        )
        val encoded = record.encode()
        val parsed = TrippedRecord.parse(encoded)
        assertNotNull(parsed)
        assertEquals(record, parsed)
        assertTrue(parsed!!.matches(fastKey, 3))
        assertFalse(parsed.matches(fastKey, 4))
        assertFalse(parsed.matches("other|key", 3))

        // Pipes inside reasonCode are sanitized so parsing never breaks.
        val pipedReason = TrippedRecord(fastKey, 1, "ERR|WITH|PIPE", 999L)
        val reparsed = TrippedRecord.parse(pipedReason.encode())
        assertEquals("ERR_WITH_PIPE", reparsed?.reasonCode)
        assertEquals(fastKey, reparsed?.fastKey)

        assertNull(TrippedRecord.parse(null))
        assertNull(TrippedRecord.parse("invalid"))
        assertNull(TrippedRecord.parse("a|notAnInt|reason|123"))
    }
}
