package com.alfred.wearbridge.core.compat.adaptation

import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Five-source consistency contract test verifying that:
 * 1. `PackageNames.ALL_HOOK_SCOPES`
 * 2. `META-INF/xposed/scope.list`
 * 3. `AndroidManifest.xml` `<queries>`
 * 4. `WearBridgeHookCatalog.registry` targetPackages
 * 5. `assets/compat/supported_apps_v1.json`
 * remain strictly synchronized with zero drift.
 */
class AdaptationCatalogConsistencyTest {

    private fun resolveAppFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    @Test
    fun fiveSourcesRemainSynchronized() {
        val baselineRaw = resolveAppFile("src/main/assets/compat/supported_apps_v1.json")
            .readText(Charsets.UTF_8)
        val catalog = AdaptationCatalogCodec.decode(baselineRaw, currentModuleVersionCode = 12)
        assertNotNull("supported_apps_v1.json must parse cleanly", catalog)
        catalog!!

        // 1. PackageNames.ALL_HOOK_SCOPES == scope.list
        val scopeLines = resolveAppFile("src/main/resources/META-INF/xposed/scope.list")
            .readLines(Charsets.UTF_8)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        assertEquals(PackageNames.ALL_HOOK_SCOPES, scopeLines)

        // 2. SupportedAppRegistry scoped packages == PackageNames.ALL_HOOK_SCOPES
        assertEquals(PackageNames.ALL_HOOK_SCOPES.toSet(), catalog.scopedPackageNames())

        // 3. SupportedAppRegistry phone packages subset of PackageNames.ALL_INSPECTED_PACKAGES
        val inspectedSet = PackageNames.ALL_INSPECTED_PACKAGES.toSet()
        for (pkg in catalog.inspectedPhonePackages()) {
            assertTrue("Catalog phone package $pkg missing from PackageNames.ALL_INSPECTED_PACKAGES", pkg in inspectedSet)
        }

        // 4. AndroidManifest.xml <queries> is a superset of ALL_INSPECTED_PACKAGES and catalog phone packages
        val manifestText = resolveAppFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        val queriedPackages = Regex("""<package\s+android:name="([^"]+)"""")
            .findAll(manifestText)
            .map { it.groupValues[1] }
            .toSet()
        for (pkg in PackageNames.ALL_INSPECTED_PACKAGES) {
            assertTrue("Package $pkg missing from AndroidManifest.xml <queries>", pkg in queriedPackages)
        }
        for (pkg in catalog.inspectedPhonePackages()) {
            assertTrue("Catalog phone package $pkg missing from AndroidManifest.xml <queries>", pkg in queriedPackages)
        }

        // 5. WearBridgeHookCatalog targetPackages subset of scoped packages & all linkedHookUnitIds exist
        val registry = WearBridgeHookCatalog.registry
        val scopedSet = catalog.scopedPackageNames()
        for (unit in registry.topologicalUnits()) {
            for (pkg in unit.targetPackages) {
                assertTrue("HookUnit ${unit.unitId} targets unscoped package $pkg", pkg in scopedSet)
            }
        }
        for (app in catalog.apps) {
            for (unitId in app.linkedHookUnitIds) {
                val unit = registry.unitById(unitId)
                assertNotNull("App ${app.appId} references unknown HookUnit $unitId", unit)
                assertTrue(
                    "HookUnit $unitId does not target ${app.packageName}",
                    app.packageName in unit!!.targetPackages,
                )
            }
        }
    }
}
