package com.alfred.wearbridge.core.telemetry

import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import com.alfred.wearbridge.tile.WatchStatusTileService
import com.alfred.wearbridge.widget.WatchTelemetryWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossRomEcosystemSurfacesTest {

    @Test
    fun chargingCapsuleMode_resolvesBestEnginePerRomAndSdk() {
        assertEquals(
            ChargingCapsuleMode.HYPEROS_FOCUS,
            WatchTelemetryPolicy.resolveChargingCapsuleMode(
                DeviceProfile(romFamily = RomFamily.HYPER_OS, sdkInt = 35),
            ),
        )
        assertEquals(
            ChargingCapsuleMode.COLOROS_FLUID_CLOUD,
            WatchTelemetryPolicy.resolveChargingCapsuleMode(
                DeviceProfile(romFamily = RomFamily.COLOR_OS, sdkInt = 36),
            ),
        )
        assertEquals(
            ChargingCapsuleMode.STANDARD_PROGRESS,
            WatchTelemetryPolicy.resolveChargingCapsuleMode(
                DeviceProfile(romFamily = RomFamily.COLOR_OS, sdkInt = 35),
            ),
        )
        assertEquals(
            ChargingCapsuleMode.ORIGINOS_ATOMIC_ISLAND,
            WatchTelemetryPolicy.resolveChargingCapsuleMode(
                DeviceProfile(romFamily = RomFamily.ORIGIN_OS, sdkInt = 35),
            ),
        )
        assertEquals(
            ChargingCapsuleMode.ANDROID_LIVE_UPDATE,
            WatchTelemetryPolicy.resolveChargingCapsuleMode(
                DeviceProfile(romFamily = RomFamily.PIXEL_AOSP, sdkInt = 36),
            ),
        )
        assertEquals(
            ChargingCapsuleMode.ANDROID_LIVE_UPDATE,
            WatchTelemetryPolicy.resolveChargingCapsuleMode(
                DeviceProfile(romFamily = RomFamily.NOTHING_OS, sdkInt = 36),
            ),
        )
    }

    @Test
    fun originOsThrottleAndShortCriticalText_respectRateLimitsAndTransitions() {
        assertEquals(
            "78%",
            WatchTelemetryPolicy.buildLiveUpdateShortCriticalText(
                WatchTelemetryState(batteryLevel = 78, chargingState = WatchChargingState.CHARGING),
            ),
        )
        assertEquals(
            "满100%",
            WatchTelemetryPolicy.buildLiveUpdateShortCriticalText(
                WatchTelemetryState(batteryLevel = 100, chargingState = WatchChargingState.FULL),
            ),
        )

        // Initial create is never throttled
        assertFalse(
            WatchTelemetryPolicy.shouldThrottleOriginOsAtomicUpdate(
                lastSentAtMs = 0L,
                nowMs = 1_000L,
                previousLevel = -1,
                currentLevel = 50,
                previousFull = false,
                currentFull = false,
            ),
        )
        // Intermediate level bump within 10s is throttled
        assertTrue(
            WatchTelemetryPolicy.shouldThrottleOriginOsAtomicUpdate(
                lastSentAtMs = 1_000L,
                nowMs = 5_000L,
                previousLevel = 50,
                currentLevel = 51,
                previousFull = false,
                currentFull = false,
            ),
        )
        // Transition to full charge bypasses throttle immediately
        assertFalse(
            WatchTelemetryPolicy.shouldThrottleOriginOsAtomicUpdate(
                lastSentAtMs = 1_000L,
                nowMs = 5_000L,
                previousLevel = 99,
                currentLevel = 100,
                previousFull = false,
                currentFull = true,
            ),
        )
        // After 10s with level change, update proceeds
        assertFalse(
            WatchTelemetryPolicy.shouldThrottleOriginOsAtomicUpdate(
                lastSentAtMs = 1_000L,
                nowMs = 12_000L,
                previousLevel = 50,
                currentLevel = 52,
                previousFull = false,
                currentFull = false,
            ),
        )
    }

    @Test
    fun widgetAndQuickTileFormatting_coverChargingWearingAndDisconnectedStates() {
        val charging = WatchTelemetryState(
            deviceName = "Galaxy Watch Ultra",
            batteryLevel = 84,
            chargingState = WatchChargingState.CHARGING,
            remainingTimeMs = 18 * 60_000,
            connectionType = WatchConnectionType.BLUETOOTH,
            updatedAtMs = 1_000L,
        )
        val widgetCharging = WatchTelemetryWidgetProvider.formatWidgetSnapshot(charging)
        assertEquals("Galaxy Watch Ultra", widgetCharging.title)
        assertEquals("84%", widgetCharging.batteryText)
        assertEquals(84, widgetCharging.progress)
        assertEquals("充电中", widgetCharging.badgeText)
        assertTrue(widgetCharging.subtitle.contains("充满"))

        val tileCharging = WatchStatusTileService.formatTilePresentation(charging)
        assertEquals("Galaxy Watch Ultra", tileCharging.label)
        assertEquals("84% · 充电中", tileCharging.subtitle)
        assertTrue(tileCharging.active)

        val disconnected = charging.copy(
            chargingState = WatchChargingState.DISCHARGING,
            connectionType = WatchConnectionType.DISCONNECTED,
        )
        val widgetDisconnected = WatchTelemetryWidgetProvider.formatWidgetSnapshot(disconnected)
        assertEquals("已断开", widgetDisconnected.badgeText)

        val tileDisconnected = WatchStatusTileService.formatTilePresentation(disconnected)
        assertEquals("84% · 已断开", tileDisconnected.subtitle)
        assertFalse(tileDisconnected.active)
    }
}
