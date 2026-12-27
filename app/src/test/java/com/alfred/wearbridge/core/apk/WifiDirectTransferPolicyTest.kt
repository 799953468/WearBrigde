package com.alfred.wearbridge.core.apk

import com.alfred.wearbridge.core.apk.WifiDirectTransferPolicy.InterfaceIpv4Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.FileNotFoundException

class WifiDirectTransferPolicyTest {

    @Test
    fun macNormalizationAndCaseInsensitiveMatching() {
        assertEquals("", WifiDirectTransferPolicy.normalizeMacAddress(null))
        assertEquals("", WifiDirectTransferPolicy.normalizeMacAddress("   "))
        assertEquals("", WifiDirectTransferPolicy.normalizeMacAddress("null"))
        assertEquals("", WifiDirectTransferPolicy.normalizeMacAddress("NULL"))
        assertEquals(
            "1a:2b:3c:4d:5e:6f",
            WifiDirectTransferPolicy.normalizeMacAddress(" 1A:2B:3C:4D:5E:6F "),
        )

        assertTrue(
            WifiDirectTransferPolicy.matchesPeerMac(
                "aa:bb:cc:11:22:33",
                "AA:BB:CC:11:22:33",
            ),
        )
        assertFalse(WifiDirectTransferPolicy.matchesPeerMac("null", "null"))
        assertFalse(WifiDirectTransferPolicy.matchesPeerMac("aa:bb:cc:11:22:33", "aa:bb:cc:11:22:34"))
    }

    @Test
    fun lookupExpectedPeerMacsMatchesBluetoothKeysCaseInsensitively() {
        val prefMap = mapOf(
            "A0:B1:C2:D3:E4:F5" to "A2:B1:C2:D3:E4:75",
            "11:22:33:44:55:66" to "null",
        )
        val requested = setOf("a0:b1:c2:d3:e4:f5", "11:22:33:44:55:66")

        val resolved = WifiDirectTransferPolicy.lookupExpectedPeerMacs(prefMap, requested)
        assertEquals(listOf("a2:b1:c2:d3:e4:75"), resolved)
    }

    @Test
    fun peerDiscoveryGraceAndFullChannelEscalationWindows() {
        val started = 10_000L
        assertFalse(WifiDirectTransferPolicy.shouldAbortPeerDiscovery(started, nowMs = 10_050L))
        assertFalse(WifiDirectTransferPolicy.shouldAbortPeerDiscovery(started, nowMs = 19_999L))
        assertTrue(WifiDirectTransferPolicy.shouldAbortPeerDiscovery(started, nowMs = 20_000L))
        assertTrue(WifiDirectTransferPolicy.shouldAbortPeerDiscovery(0L, nowMs = 20_000L))

        assertFalse(
            WifiDirectTransferPolicy.shouldEscalateToFullChannelDiscovery(
                discoveryStartedAtMs = started,
                alreadyEscalated = false,
                nowMs = 12_000L,
            ),
        )
        assertTrue(
            WifiDirectTransferPolicy.shouldEscalateToFullChannelDiscovery(
                discoveryStartedAtMs = started,
                alreadyEscalated = false,
                nowMs = 12_500L,
            ),
        )
        assertFalse(
            WifiDirectTransferPolicy.shouldEscalateToFullChannelDiscovery(
                discoveryStartedAtMs = started,
                alreadyEscalated = true,
                nowMs = 15_000L,
            ),
        )
    }

    @Test
    fun timeoutClampingPreservesSessionKeepAliveAndNonApkTimers() {
        assertEquals(
            WifiDirectTransferPolicy.WIFI_FLAG_FAST_TIMEOUT_MS,
            WifiDirectTransferPolicy.clampWifiFlagTimeoutMs(60_000L, isAppPackageTransfer = true),
        )
        assertEquals(
            60_000L,
            WifiDirectTransferPolicy.clampWifiFlagTimeoutMs(60_000L, isAppPackageTransfer = false),
        )

        assertEquals(
            WifiDirectTransferPolicy.P2P_HANDSHAKE_FAST_TIMEOUT_MS,
            WifiDirectTransferPolicy.clampP2pHandshakeTimeoutMs(40_000L, activeApkPush = true),
        )
        assertEquals(
            WifiDirectTransferPolicy.P2P_HANDSHAKE_FAST_TIMEOUT_MS,
            WifiDirectTransferPolicy.clampP2pHandshakeTimeoutMs(30_000L, activeApkPush = true),
        )
        // Must NOT clamp the 10-minute connected keep-alive timer or the 20s disconnect timer.
        assertEquals(
            600_000L,
            WifiDirectTransferPolicy.clampP2pHandshakeTimeoutMs(600_000L, activeApkPush = true),
        )
        assertEquals(
            20_000L,
            WifiDirectTransferPolicy.clampP2pHandshakeTimeoutMs(20_000L, activeApkPush = true),
        )
        assertEquals(
            40_000L,
            WifiDirectTransferPolicy.clampP2pHandshakeTimeoutMs(40_000L, activeApkPush = false),
        )
    }

    @Test
    fun selectLocalP2pIpv4PrefersMatchingP2pSubnetAndIgnoresVpnTunnels() {
        val candidates = listOf(
            InterfaceIpv4Candidate("tun0", "192.168.49.99"),
            InterfaceIpv4Candidate("wlan0", "192.168.1.25"),
            InterfaceIpv4Candidate("p2p-wlan0-0", "192.168.49.1"),
        )
        assertEquals(
            "192.168.49.1",
            WifiDirectTransferPolicy.selectLocalP2pIpv4ForPeer(candidates, "192.168.49.142"),
        )

        // Watch is Group Owner (192.168.49.1) and phone is P2P client (192.168.49.88).
        val clientCandidates = listOf(
            InterfaceIpv4Candidate("rmnet_data1", "10.24.18.5"),
            InterfaceIpv4Candidate("p2p0", "192.168.49.88"),
        )
        assertEquals(
            "192.168.49.88",
            WifiDirectTransferPolicy.selectLocalP2pIpv4ForPeer(clientCandidates, "192.168.49.1"),
        )

        // Tunnel-only match on same /24 must not be selected when no real P2P interface exists.
        val vpnOnly = listOf(
            InterfaceIpv4Candidate("tun0", "192.168.49.50"),
            InterfaceIpv4Candidate("wlan0", "192.168.31.12"),
        )
        assertNull(WifiDirectTransferPolicy.selectLocalP2pIpv4ForPeer(vpnOnly, "192.168.49.1"))
    }

    @Test
    fun retryOnProviderVisibilityMissRecoversWithLinearBackoffAndSkipsOtherErrors() {
        val sleeps = mutableListOf<Long>()
        var attempts = 0
        val value = WifiDirectTransferPolicy.retryOnProviderVisibilityMiss(
            maxAttempts = 4,
            baseDelayMs = 60L,
            sleep = { sleeps += it },
        ) {
            attempts++
            if (attempts < 3) {
                throw FileNotFoundException("No content provider: content://cn.com.nameidi.wearbridge.fileprovider/watch_apks/demo.apk")
            }
            "opened"
        }
        assertEquals("opened", value)
        assertEquals(3, attempts)
        assertEquals(listOf(60L, 120L), sleeps)

        // Unrelated FileNotFoundException must not retry.
        val noRetrySleeps = mutableListOf<Long>()
        var otherAttempts = 0
        try {
            WifiDirectTransferPolicy.retryOnProviderVisibilityMiss(
                maxAttempts = 4,
                baseDelayMs = 60L,
                sleep = { noRetrySleeps += it },
            ) {
                otherAttempts++
                throw FileNotFoundException("open failed: ENOENT")
            }
            fail("Expected FileNotFoundException")
        } catch (e: FileNotFoundException) {
            assertEquals("open failed: ENOENT", e.message)
        }
        assertEquals(1, otherAttempts)
        assertTrue(noRetrySleeps.isEmpty())

        // Exhausted visibility retries rethrow after maxAttempts - 1 sleeps.
        val exhaustedSleeps = mutableListOf<Long>()
        var exhaustedAttempts = 0
        try {
            WifiDirectTransferPolicy.retryOnProviderVisibilityMiss(
                maxAttempts = 3,
                baseDelayMs = 50L,
                sleep = { exhaustedSleeps += it },
            ) {
                exhaustedAttempts++
                throw FileNotFoundException("No content provider: content://test")
            }
            fail("Expected FileNotFoundException")
        } catch (_: FileNotFoundException) {
            // expected
        }
        assertEquals(3, exhaustedAttempts)
        assertEquals(listOf(50L, 100L), exhaustedSleeps)
    }
}
