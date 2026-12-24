package com.alfred.wearbridge.core.version

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlexibleVersionComparatorTest {

    @Test
    fun comparesMultiSegmentSamsungAndOemVersions() {
        assertTrue(FlexibleVersionComparator.compare("7.1.4.003", "7.1.0.038") > 0)
        assertTrue(FlexibleVersionComparator.compare("1.5.4.004", "1.5.2.002") > 0)
        assertTrue(FlexibleVersionComparator.compare("2.2.15.25010151", "2.2.15.24090001") > 0)
        assertEquals(0, FlexibleVersionComparator.compare("5.1.46.25106", "5.1.46.25106.0"))
        assertEquals(0, FlexibleVersionComparator.compare("7.1.4.003", "7.1.4.3"))
        assertTrue(FlexibleVersionComparator.compare("8.0.10.1234", "5.1.46.25106") > 0)
    }

    @Test
    fun preservesSemVerPrereleaseAndBuildMetadataSemantics() {
        val ascending = listOf(
            "0.8.0",
            "0.9.0-alpha.1",
            "0.9.0-beta.1",
            "0.9.0-beta.2",
            "0.9.0-beta.10",
            "0.9.0-rc.1",
            "0.9.0",
        )
        for (i in ascending.indices) {
            for (j in i + 1 until ascending.size) {
                assertTrue(FlexibleVersionComparator.compare(ascending[j], ascending[i]) > 0)
            }
        }
        assertEquals(0, FlexibleVersionComparator.compare("v0.9.0-beta1+abc", "0.9.0-beta.1+xyz"))
        assertTrue(FlexibleVersionComparator.isPrerelease("1.0.0-rc.1"))
        assertFalse(FlexibleVersionComparator.isPrerelease("1.0.0+20261224"))
    }

    @Test
    fun matchesPrefixWildcardAndFloorPatternsWithoutSegmentCollisions() {
        assertTrue(FlexibleVersionComparator.matchesPattern("5.1.46.25106", "5.1.x"))
        assertTrue(FlexibleVersionComparator.matchesPattern("5.1.46.25106", "5.1.*"))
        assertTrue(FlexibleVersionComparator.matchesPattern("5.1.46.25106", "5.1."))
        assertTrue(FlexibleVersionComparator.matchesPattern("5.1", "5.1.x"))
        assertFalse(FlexibleVersionComparator.matchesPattern("5.10.0", "5.1.x"))
        assertFalse(FlexibleVersionComparator.matchesPattern("5.10.0", "5.1."))

        assertTrue(FlexibleVersionComparator.matchesPattern("8.0.12.1", "8."))
        assertFalse(FlexibleVersionComparator.matchesPattern("80.0.1", "8."))

        assertTrue(FlexibleVersionComparator.matchesPattern("1.5.4.004", "1.5.4+"))
        assertTrue(FlexibleVersionComparator.matchesPattern("1.6.0", "1.5.4+"))
        assertFalse(FlexibleVersionComparator.matchesPattern("1.5.2.002", "1.5.4+"))

        assertTrue(FlexibleVersionComparator.matchesPattern("v5.1.46.25106", "5.1.46.25106"))
    }

    @Test
    fun comparesVersionBoundsWithCodePriorityAndNameFallback() {
        // When both versionCodes are positive, versionCode is authoritative.
        assertTrue(
            FlexibleVersionComparator.satisfiesLowerBound(
                versionName = "7.1.0.038",
                versionCode = 70104003L,
                boundVersionName = "7.1.4.003",
                boundVersionCode = 70104003L,
                inclusive = true,
            ) == true,
        )
        assertTrue(
            FlexibleVersionComparator.satisfiesLowerBound(
                versionName = "7.1.4.003",
                versionCode = 70104003L,
                boundVersionName = "7.1.4.003",
                boundVersionCode = 70104003L,
                inclusive = false,
            ) == false,
        )

        // When bound only specifies versionName, compares versionName cleanly.
        assertTrue(
            FlexibleVersionComparator.satisfiesUpperBound(
                versionName = "7.1.4.003",
                versionCode = 70104003L,
                boundVersionName = "7.1.4.003",
                boundVersionCode = null,
                inclusive = true,
            ) == true,
        )
        assertTrue(
            FlexibleVersionComparator.satisfiesUpperBound(
                versionName = "7.1.5.001",
                versionCode = 70105001L,
                boundVersionName = "7.1.4.003",
                boundVersionCode = null,
                inclusive = true,
            ) == false,
        )

        assertNull(
            FlexibleVersionComparator.compareToBound(
                versionName = "?",
                versionCode = null,
                boundVersionName = "1.0.0",
                boundVersionCode = null,
            ),
        )
    }
}
