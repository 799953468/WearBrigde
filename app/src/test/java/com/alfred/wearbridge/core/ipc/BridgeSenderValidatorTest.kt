package com.alfred.wearbridge.core.ipc

import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeSenderValidatorTest {

    private val uidMap = mapOf(
        PackageNames.MODULE to 10200,
        PackageNames.PLUGIN to 10301,
        PackageNames.PLUGIN_WATCH7 to 10302,
        PackageNames.SHEALTH to 10310,
        PackageNames.DESKCLOCK to 10320,
        PackageNames.BLUETOOTH to 1002,
        "com.evil.rogue" to 10999,
    )

    private fun resolveUid(pkg: String): Int? = uidMap[pkg]

    @Test
    fun rejectsInvalidUidAndUnprivilegedThirdPartyApps() {
        val actions = listOf(
            BridgeActions.SLEEP_CHANGED,
            BridgeActions.WATCH_TELEMETRY,
            BridgeActions.EVENT,
            HealthBridgeContract.ACTION_HEALTH_DUMP_READY,
            MediaBridgeContract.ACTION_CAMERA_COMMAND,
            MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED,
        )
        for (action in actions) {
            val allowed = BridgeSenderValidator.allowedPackagesForBridgeAction(action)
            val invalidUid = BridgeSenderValidator.validate(
                sentFromUid = -1,
                sentFromPackage = PackageNames.PLUGIN,
                allowedPackages = allowed,
                resolvePackageUid = ::resolveUid,
                selfUid = 10200,
                allowSelf = true,
                allowPrivilegedShell = true,
            )
            assertTrue("Expected negative UID rejected for $action", invalidUid is SenderValidationResult.Rejected)

            val rogue = BridgeSenderValidator.validate(
                sentFromUid = 10999,
                sentFromPackage = "com.evil.rogue",
                allowedPackages = allowed,
                resolvePackageUid = ::resolveUid,
                selfUid = 10200,
                allowSelf = true,
                allowPrivilegedShell = true,
            )
            assertTrue("Expected third-party app rejected for $action", rogue is SenderValidationResult.Rejected)
        }
    }

    @Test
    fun rejectsSpoofedPackageNameWhoseUidDoesNotMatch() {
        val allowed = BridgeSenderValidator.allowedPackagesForBridgeAction(MediaBridgeContract.ACTION_CAMERA_COMMAND)
        val spoofed = BridgeSenderValidator.validate(
            sentFromUid = 10999,
            sentFromPackage = PackageNames.PLUGIN,
            allowedPackages = allowed,
            resolvePackageUid = ::resolveUid,
            selfUid = 10200,
            allowSelf = true,
            allowPrivilegedShell = true,
        )
        assertTrue(spoofed is SenderValidationResult.Rejected)
        assertTrue((spoofed as SenderValidationResult.Rejected).reason.contains("SENDER_UID_MISMATCH"))
    }

    @Test
    fun enforcesPerActionNarrowAllowlists() {
        // Watch plugin is allowed for camera commands, Samsung Health is not.
        val camAllowed = BridgeSenderValidator.allowedPackagesForBridgeAction(MediaBridgeContract.ACTION_CAMERA_COMMAND)
        assertEquals(
            SenderValidationResult.Allowed,
            BridgeSenderValidator.validate(
                sentFromUid = 10301,
                sentFromPackage = PackageNames.PLUGIN,
                allowedPackages = camAllowed,
                resolvePackageUid = ::resolveUid,
            ),
        )
        assertTrue(
            BridgeSenderValidator.validate(
                sentFromUid = 10310,
                sentFromPackage = PackageNames.SHEALTH,
                allowedPackages = camAllowed,
                resolvePackageUid = ::resolveUid,
            ) is SenderValidationResult.Rejected,
        )

        // Samsung Health is allowed for ACTION_HEALTH_DUMP_READY, watch plugin is not.
        val healthAllowed = BridgeSenderValidator.allowedPackagesForBridgeAction(HealthBridgeContract.ACTION_HEALTH_DUMP_READY)
        assertEquals(
            SenderValidationResult.Allowed,
            BridgeSenderValidator.validate(
                sentFromUid = 10310,
                sentFromPackage = PackageNames.SHEALTH,
                allowedPackages = healthAllowed,
                resolvePackageUid = ::resolveUid,
            ),
        )
        assertTrue(
            BridgeSenderValidator.validate(
                sentFromUid = 10301,
                sentFromPackage = PackageNames.PLUGIN,
                allowedPackages = healthAllowed,
                resolvePackageUid = ::resolveUid,
            ) is SenderValidationResult.Rejected,
        )

        // Unknown actions deny by default.
        assertTrue(BridgeSenderValidator.allowedPackagesForBridgeAction("com.example.UNKNOWN").isEmpty())
    }

    @Test
    fun supportsSharedUidWithoutPackageNameAndRespectsSelfAndShellFlags() {
        val eventAllowed = BridgeSenderValidator.allowedPackagesForBridgeAction(BridgeActions.EVENT)
        // UID 1002 Bluetooth with null sentFromPackage is allowed via UID lookup.
        assertEquals(
            SenderValidationResult.Allowed,
            BridgeSenderValidator.validate(
                sentFromUid = 1002,
                sentFromPackage = null,
                allowedPackages = eventAllowed,
                resolvePackageUid = ::resolveUid,
            ),
        )
        // Unknown UID with null package is rejected.
        assertTrue(
            BridgeSenderValidator.validate(
                sentFromUid = 10999,
                sentFromPackage = null,
                allowedPackages = eventAllowed,
                resolvePackageUid = ::resolveUid,
            ) is SenderValidationResult.Rejected,
        )

        // Hook-side receivers with allowPrivilegedShell = false reject UID 0/2000 unless explicitly opted in.
        assertTrue(
            BridgeSenderValidator.validate(
                sentFromUid = 0,
                sentFromPackage = null,
                allowedPackages = setOf(PackageNames.MODULE),
                resolvePackageUid = ::resolveUid,
                allowPrivilegedShell = false,
            ) is SenderValidationResult.Rejected,
        )
        assertEquals(
            SenderValidationResult.Allowed,
            BridgeSenderValidator.validate(
                sentFromUid = 0,
                sentFromPackage = null,
                allowedPackages = setOf(PackageNames.MODULE),
                resolvePackageUid = ::resolveUid,
                allowPrivilegedShell = true,
            ),
        )
        assertEquals(
            SenderValidationResult.Allowed,
            BridgeSenderValidator.validate(
                sentFromUid = 10301,
                sentFromPackage = PackageNames.PLUGIN,
                allowedPackages = setOf(PackageNames.MODULE),
                resolvePackageUid = ::resolveUid,
                selfUid = 10301,
                allowSelf = true,
            ),
        )
    }
}
