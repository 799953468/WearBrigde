package com.alfred.wearbridge.core.telemetry

import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.data.telemetry.WatchExternalPublishers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSystemIntegrationPolicyTest {

    @Test
    fun normalizeMacAcceptsColonDashAndCompactFormats() {
        assertEquals("AA:BB:CC:DD:8F:E3", WatchSystemIntegrationPolicy.normalizeMac("aa:bb:cc:dd:8f:e3"))
        assertEquals("AA:BB:CC:DD:8F:E3", WatchSystemIntegrationPolicy.normalizeMac("AA-BB-CC-DD-8F-E3"))
        assertEquals("AA:BB:CC:DD:8F:E3", WatchSystemIntegrationPolicy.normalizeMac("aabbccdd8fe3"))
        assertNull(WatchSystemIntegrationPolicy.normalizeMac(""))
        assertNull(WatchSystemIntegrationPolicy.normalizeMac("not-a-mac"))
        assertNull(WatchSystemIntegrationPolicy.normalizeMac(null))
    }

    @Test
    fun buildDeviceCenterIdUsesNormalizedMacOrDefault() {
        val id = WatchSystemIntegrationPolicy.buildDeviceCenterId("AA:BB:CC:DD:8F:E3")
        assertEquals("wearbridge_watch_aabbccdd8fe3", id)
        assertTrue(WatchSystemIntegrationPolicy.isManagedDeviceCenterId(id))

        assertEquals(
            WatchSystemIntegrationPolicy.DEFAULT_DEVICE_CENTER_ID,
            WatchSystemIntegrationPolicy.buildDeviceCenterId(null),
        )
        assertFalse(WatchSystemIntegrationPolicy.isManagedDeviceCenterId("123456789"))
        assertFalse(WatchSystemIntegrationPolicy.isManagedDeviceCenterId(null))
    }

    @Test
    fun buildBluetoothPayloadAnnouncesWhenConnectedAndEnabled() {
        val state = WatchTelemetryState(
            batteryLevel = 84,
            chargingState = WatchChargingState.CHARGING,
            connectionType = WatchConnectionType.BLUETOOTH,
            deviceId = "aa:bb:cc:dd:8f:e3",
        )
        val payload = WatchSystemIntegrationPolicy.buildBluetoothPayload(state, SyncConfig())
        assertEquals("AA:BB:CC:DD:8F:E3", payload.macAddress)
        assertEquals(84, payload.batteryLevel)
        assertTrue(payload.charging)
        assertTrue(payload.connected)
    }

    @Test
    fun buildBluetoothPayloadResetsWhenDisconnectedOrDisabled() {
        val connectedState = WatchTelemetryState(
            batteryLevel = 72,
            chargingState = WatchChargingState.DISCHARGING,
            connectionType = WatchConnectionType.BLUETOOTH,
            deviceId = "AA:BB:CC:DD:8F:E3",
        )
        val disabled = WatchSystemIntegrationPolicy.buildBluetoothPayload(
            connectedState,
            SyncConfig(watchBluetoothBatteryBroadcast = false),
        )
        assertEquals(-1, disabled.batteryLevel)
        assertFalse(disabled.connected)
        assertFalse(disabled.charging)

        val disconnected = WatchSystemIntegrationPolicy.buildBluetoothPayload(
            connectedState.copy(connectionType = WatchConnectionType.DISCONNECTED),
            SyncConfig(),
        )
        assertEquals(-1, disconnected.batteryLevel)
        assertFalse(disconnected.connected)
    }

    @Test
    fun buildDeviceCenterPayloadFormatsFieldsAndRemovesWhenDisabled() {
        val state = WatchTelemetryState(
            batteryLevel = 65,
            chargingState = WatchChargingState.DISCHARGING,
            connectionType = WatchConnectionType.BLUETOOTH,
            deviceId = "aa:bb:cc:dd:8f:e3",
            deviceName = "Galaxy Watch9 (6JGR)",
        )
        val active = WatchSystemIntegrationPolicy.buildDeviceCenterPayload(state, SyncConfig())
        assertEquals("wearbridge_watch_aabbccdd8fe3", active.deviceId)
        assertEquals("Galaxy Watch9 (6JGR)", active.title)
        assertEquals("AA:BB:CC:DD:8F:E3", active.macAddress)
        assertEquals(65, active.batteryLevel)
        assertTrue(active.connected)
        assertFalse(active.remove)

        val removed = WatchSystemIntegrationPolicy.buildDeviceCenterPayload(
            state,
            SyncConfig(watchDeviceCenterBridge = false),
        )
        assertTrue(removed.remove)
        assertFalse(removed.connected)
        assertEquals(-1, removed.batteryLevel)
    }

    @Test
    fun miLinkJsonEncodersMatchDeviceControlProviderSchema() {
        assertEquals("[0.85]", WatchSystemIntegrationPolicy.formatMiLinkBatteryJson(85))
        assertEquals("[1.0]", WatchSystemIntegrationPolicy.formatMiLinkBatteryJson(100))
        assertEquals("[0.0]", WatchSystemIntegrationPolicy.formatMiLinkBatteryJson(0))
        assertEquals("", WatchSystemIntegrationPolicy.formatMiLinkBatteryJson(-1))

        assertEquals(
            "{\"t\":1,\"d\":{\"pkg\":\"com.milink.service\",\"id\":2131232555}}",
            WatchSystemIntegrationPolicy.formatMiLinkResIconJson("com.milink.service", 2131232555),
        )
        assertEquals("", WatchSystemIntegrationPolicy.formatMiLinkResIconJson("com.milink.service", 0))

        assertEquals(
            "{\"isSupportStopFind\":false,\"radius\":0,\"width\":0,\"height\":0,\"model\":\"Galaxy Watch9\"}",
            WatchSystemIntegrationPolicy.formatMiLinkPrivateDataJson("Galaxy Watch9"),
        )
    }

    @Test
    fun deviceCenterShellCommandAvoidsColonsInExtraValues() {
        val payload = DeviceCenterPayload(
            deviceId = "wearbridge_watch_aabbccdd8fe3",
            title = "Alfred's Galaxy Watch: Pro (6JGR)",
            macAddress = "AA:BB:CC:DD:8F:E3",
            batteryLevel = 77,
            charging = true,
            connected = true,
            remove = false,
        )
        val cmd = WatchExternalPublishers.buildDeviceCenterContentCallCommand(payload)
        assertTrue(cmd.contains("--method __wearbridge_device_center__"))
        assertTrue(cmd.contains("--arg upsert"))
        assertTrue(cmd.contains("--extra dc_mac:s:AABBCCDD8FE3"))
        assertTrue(cmd.contains("--extra dc_battery:i:77"))
        assertTrue(cmd.contains("--extra dc_charging:b:true"))
        assertTrue(cmd.contains("--extra dc_title_b64:s:"))
        // Android's `content` CLI splits `--extra` tokens on `:` and rejects >2 colons.
        val tokens = cmd.split(' ')
        for (i in tokens.indices) {
            if (tokens[i] == "--extra" && i + 1 < tokens.size) {
                val binding = tokens[i + 1]
                assertEquals(
                    "binding must have exactly 2 colons: $binding",
                    2,
                    binding.count { it == ':' },
                )
            }
        }
    }

    @Test
    fun deviceCenterShellCommandStripsShellMetacharactersFromIdAndMac() {
        val hostile = DeviceCenterPayload(
            deviceId = "wearbridge_watch_1; rm -rf / \$(id)",
            title = "Watch \$(id) `whoami`",
            macAddress = "AA:BB;id|sh",
            batteryLevel = 50,
            charging = false,
            connected = true,
            remove = false,
        )
        val cmd = WatchExternalPublishers.buildDeviceCenterContentCallCommand(hostile)
        assertFalse(cmd.contains(';'))
        assertFalse(cmd.contains('$'))
        assertFalse(cmd.contains('`'))
        assertFalse(cmd.contains('|'))
        assertTrue(cmd.contains("--extra dc_mac:s:AABB"))
    }
}
