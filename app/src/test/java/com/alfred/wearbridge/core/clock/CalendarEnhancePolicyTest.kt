package com.alfred.wearbridge.core.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarEnhancePolicyTest {

    @Test
    fun resolveLocalHolidayRegion_injectsChnWhenMissingOrBlank() {
        assertEquals("CHN", CalendarEnhancePolicy.resolveLocalHolidayRegion(null))
        assertEquals("CHN", CalendarEnhancePolicy.resolveLocalHolidayRegion(""))
        assertEquals("CHN", CalendarEnhancePolicy.resolveLocalHolidayRegion("   "))
        assertEquals("KOR", CalendarEnhancePolicy.resolveLocalHolidayRegion(" KOR "))
    }

    @Test
    fun selectWorkProfileUserId_skipsPrimaryZeroAndXiaomiDualApps() {
        assertNull(CalendarEnhancePolicy.selectWorkProfileUserId(0, listOf(0)))
        assertNull(CalendarEnhancePolicy.selectWorkProfileUserId(0, listOf(0, 999)))
        assertEquals(10, CalendarEnhancePolicy.selectWorkProfileUserId(0, listOf(0, 999, 10)))
        assertEquals(12, CalendarEnhancePolicy.selectWorkProfileUserId(0, listOf(0, 12, 15)))
        assertNull(CalendarEnhancePolicy.selectWorkProfileUserId(10, listOf(0, 10)))
    }

    @Test
    fun buildCrossProfileContentUri_rewritesStandardCalendarUrisOnly() {
        assertEquals(
            "content://10@com.android.calendar/events",
            CalendarEnhancePolicy.buildCrossProfileContentUri(
                "content://com.android.calendar/events",
                workUserId = 10,
            ),
        )
        assertEquals(
            "content://11@com.android.calendar",
            CalendarEnhancePolicy.buildCrossProfileContentUri(
                "content://com.android.calendar",
                workUserId = 11,
            ),
        )
        // Already contains userId -> must not double-prefix.
        assertNull(
            CalendarEnhancePolicy.buildCrossProfileContentUri(
                "content://10@com.android.calendar/events",
                workUserId = 10,
            ),
        )
        // Invalid schemes or user IDs.
        assertNull(CalendarEnhancePolicy.buildCrossProfileContentUri("https://example.com", 10))
        assertNull(CalendarEnhancePolicy.buildCrossProfileContentUri("content://com.android.calendar/events", 0))
        assertNull(CalendarEnhancePolicy.buildCrossProfileContentUri("content://com.android.calendar/events", -1))
        assertNull(CalendarEnhancePolicy.buildCrossProfileContentUri(null, 10))
    }

    @Test
    fun shouldDismissCalendarAlert_requiresDismissFlagAndPositiveIds() {
        assertTrue(CalendarEnhancePolicy.shouldDismissCalendarAlert(true, eventId = 42L, beginMs = 1_760_000_000_000L))
        assertFalse(CalendarEnhancePolicy.shouldDismissCalendarAlert(false, eventId = 42L, beginMs = 1_760_000_000_000L))
        assertFalse(CalendarEnhancePolicy.shouldDismissCalendarAlert(true, eventId = 0L, beginMs = 1_760_000_000_000L))
        assertFalse(CalendarEnhancePolicy.shouldDismissCalendarAlert(true, eventId = 42L, beginMs = 0L))
    }
}
