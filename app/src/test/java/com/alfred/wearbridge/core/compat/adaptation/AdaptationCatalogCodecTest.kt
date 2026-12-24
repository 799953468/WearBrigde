package com.alfred.wearbridge.core.compat.adaptation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AdaptationCatalogCodecTest {

    private fun loadBaselineJson(): String {
        val candidates = listOf(
            File("src/main/assets/compat/supported_apps_v1.json"),
            File("app/src/main/assets/compat/supported_apps_v1.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate supported_apps_v1.json from ${File(".").absolutePath}")
        return file.readText(Charsets.UTF_8)
    }

    @Test
    fun decodesAndRoundTripsBuiltinBaselineAsset() {
        val raw = loadBaselineJson()
        val decoded = AdaptationCatalogCodec.decode(raw, currentModuleVersionCode = 12)
        assertNotNull("Baseline JSON must decode cleanly", decoded)
        decoded!!

        assertEquals(AdaptationCatalog.CURRENT_SCHEMA_VERSION, decoded.catalogSchemaVersion)
        assertEquals(18, decoded.apps.size)
        assertEquals(3, decoded.notes.size)

        // Verify exact 12 scoped Hook packages and key families.
        assertEquals(12, decoded.scopedPackageNames().size)
        assertEquals(5, decoded.appsByFamily("galaxy_watch_plugin").size)
        assertEquals(2, decoded.appsByFamily("system_bluetooth").size)
        assertNotNull(decoded.appById("watchlink_wear"))
        assertEquals(HostPlatform.WEAR_OS, decoded.appById("watchlink_wear")!!.platform)

        // Round-trip encode -> decode must be structurally identical.
        val reEncoded = AdaptationCatalogCodec.encode(decoded)
        val reDecoded = AdaptationCatalogCodec.decode(reEncoded, currentModuleVersionCode = 12)
        assertEquals(decoded, reDecoded)
    }

    @Test
    fun rejectsUnsupportedSchemaOrNewerMinModuleVersion() {
        val raw = loadBaselineJson()
        assertNull(AdaptationCatalogCodec.decode(raw, currentModuleVersionCode = 1))
        assertNull(AdaptationCatalogCodec.decode("""{"catalogSchemaVersion":99,"catalogVersion":"2.0","apps":[]}"""))
        assertNull(AdaptationCatalogCodec.decode("not-json"))
    }

    @Test
    fun mergesRemoteOverlaySafelyWithoutWeakeningSafetyInvariants() {
        val baseline = AdaptationCatalogCodec.decode(loadBaselineJson(), currentModuleVersionCode = 12)!!
        val overlay = """
            {
              "catalogSchemaVersion": 1,
              "catalogVersion": "2026.12.2-hotfix",
              "minModuleVersionCode": 12,
              "apps": [
                {
                  "appId": "shm",
                  "requiresLsposedScope": false,
                  "minAndroidSdk": 28,
                  "versionRange": {
                    "testedMax": { "versionName": "1.6.0.001", "inclusive": true },
                    "denylist": [
                      {
                        "id": "shm_broken_155",
                        "matchPrefix": "1.5.5.",
                        "severity": "BLOCKING",
                        "reason": "1.5.5 存在已知崩溃"
                      }
                    ]
                  }
                },
                {
                  "appId": "watch9_plugin",
                  "packageName": "com.samsung.wearable.watch9plugin",
                  "displayName": "Galaxy Watch9 插件",
                  "familyId": "galaxy_watch_plugin",
                  "category": "SAMSUNG_CORE",
                  "tier": "REQUIRED_FAMILY_ANY",
                  "requiresLsposedScope": true,
                  "versionRange": {
                    "testedMin": { "versionName": "2.3.0", "inclusive": true }
                  }
                }
              ]
            }
        """.trimIndent()

        val merged = AdaptationCatalogCodec.mergeOverlay(baseline, overlay, currentModuleVersionCode = 12)
        assertEquals("2026.12.2-hotfix", merged.catalogVersion)

        val shm = merged.appById("shm")!!
        // Metadata updated from overlay:
        assertEquals("1.6.0.001", shm.versionRange.testedMax?.versionName)
        assertTrue(shm.versionRange.denylist.any { it.id == "shm_broken_155" })
        // Safety invariants preserved from baseline:
        assertTrue(shm.requiresLsposedScope)
        assertEquals(34, shm.minAndroidSdk)
        assertEquals(3, shm.linkedHookUnitIds.size)

        // New plugin announced by overlay is added:
        assertNotNull(merged.appById("watch9_plugin"))
        assertEquals(6, merged.appsByFamily("galaxy_watch_plugin").size)

        // Future-version overlay is safely ignored:
        val futureOverlay = """{"catalogSchemaVersion":1,"minModuleVersionCode":999,"apps":[]}"""
        assertEquals(baseline, AdaptationCatalogCodec.mergeOverlay(baseline, futureOverlay, currentModuleVersionCode = 12))
    }
}
