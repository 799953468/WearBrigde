package com.alfred.wearbridge.data.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthBridgeRepositoryTest {

    @Test
    fun parseTablesExtractsTableNamesAndRowCounts() {
        val raw = """
            com_samsung_health_sleep	12
            com_samsung_health_heart__rate	4500
            empty_count_table	
            malformed_count	not_a_num
        """.trimIndent()

        val parsed = HealthBridgeRepository.parseTables(raw)
        assertEquals(
            listOf(
                "com_samsung_health_sleep" to 12L,
                "com_samsung_health_heart__rate" to 4500L,
                "empty_count_table" to 0L,
                "malformed_count" to 0L,
            ),
            parsed,
        )
        assertEquals(4512L, parsed.sumOf { it.second })
    }

    @Test
    fun splitSectionsGroupsMultiLineOutputByMarkers() {
        val raw = """
            __WB_H_DONE__
            2026-12-12T10:00:00.000+08:00
            __WB_H_SIZE__
            14M
            __WB_H_TABLES__
            t1	10
            t2	20
        """.trimIndent()

        val sections = HealthBridgeRepository.splitSections(raw)
        assertEquals("2026-12-12T10:00:00.000+08:00", sections["__WB_H_DONE__"])
        assertEquals("14M", sections["__WB_H_SIZE__"])
        assertEquals("t1\t10\nt2\t20", sections["__WB_H_TABLES__"])
        assertTrue("__WB_H_META__" !in sections)
    }
}
