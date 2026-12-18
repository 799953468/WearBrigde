package com.alfred.wearbridge.hook.health

import android.database.Cursor
import com.alfred.wearbridge.core.health.AbnormalAlertType
import com.alfred.wearbridge.core.health.WorkoutMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * Pure JVM tests for [SHealthDbReader] verifying missing-table resilience, missing-column
 * resilience, and full extraction of the newly bridged Samsung Health tables without Android stubs.
 */
class SHealthDbReaderTest {

    /** Fake DB exposing `rawQuery(String, String[]) -> Cursor` matching Samsung SQLiteDatabase. */
    private class FakeSecureDb(
        private val tableColumns: Map<String, List<String>>,
        private val tableRows: Map<String, List<Map<String, Any?>>>,
        private val failingTables: Set<String> = emptySet(),
    ) {
        @Suppress("unused")
        fun rawQuery(sql: String, args: Array<String>): Cursor {
            val trimmed = sql.trim()
            if (trimmed.startsWith("SELECT name FROM sqlite_master", ignoreCase = true)) {
                return fakeCursor(
                    columns = listOf("name"),
                    rows = tableColumns.keys.map { listOf(it) },
                )
            }
            if (trimmed.startsWith("PRAGMA table_info(", ignoreCase = true)) {
                val table = trimmed.substringAfter("(").substringBefore(")").trim()
                val cols = tableColumns[table].orEmpty()
                return fakeCursor(
                    columns = listOf("cid", "name"),
                    rows = cols.mapIndexed { idx, name -> listOf(idx, name) },
                )
            }

            // Parse `SELECT <exprs> FROM <table> ...`
            val fromIdx = trimmed.indexOf("FROM ", ignoreCase = true)
            val selectPart = trimmed.substring("SELECT ".length, fromIdx).trim()
            val afterFrom = trimmed.substring(fromIdx + "FROM ".length).trim()
            val tableName = afterFrom.split(Regex("\\s+")).first()
            if (tableName in failingTables) {
                throw IllegalStateException("simulated SQL error on $tableName")
            }
            val rows = tableRows[tableName]
                ?: throw IllegalStateException("no such table: $tableName")

            val exprs = selectPart.split(",").map { expr ->
                expr.trim().substringBefore(" AS ").trim().substringAfter(".")
            }
            val resultRows = rows.map { row ->
                exprs.map { col ->
                    if (col.equals("NULL", ignoreCase = true)) null else row[col]
                }
            }
            return fakeCursor(exprs, resultRows)
        }
    }

    @Test
    fun gracefullySkipsMissingTablesAndMissingOptionalColumns() {
        // Only weight + step_count exist; all other tables (exercise, bp, vitals_daily, ihrn, etc.) are missing.
        // Furthermore, weight is missing optional columns `bmi` and `vfa__level`.
        val db = FakeSecureDb(
            tableColumns = mapOf(
                "com_samsung_health_weight" to listOf(
                    "com_samsung_health_weight_start__time",
                    "com_samsung_health_weight_weight",
                    "com_samsung_health_weight_height",
                ),
            ),
            tableRows = mapOf(
                "com_samsung_health_weight" to listOf(
                    mapOf(
                        "com_samsung_health_weight_start__time" to 1_790_000_000_000L,
                        "com_samsung_health_weight_weight" to 72.0,
                        "com_samsung_health_weight_height" to 175.0,
                    ),
                ),
            ),
        )

        val warnings = mutableListOf<String>()
        val queue = SHealthDbReader.buildQueueData(
            db = db,
            nowMs = 1_790_100_000_000L,
            tzOffsetSec = 28_800,
            warn = warnings::add,
        )
        assertEquals(1, queue.weight.size)
        assertEquals(72.0f, queue.weight.first().weightKg)
        assertEquals(23.5f, queue.weight.first().bmi) // derived from weight + height
        assertTrue(queue.workouts.isEmpty())
        assertTrue(queue.bloodPressure.isEmpty())
        assertTrue(queue.skinTemp.isEmpty())
        assertTrue(queue.tempTrend.isEmpty())
        assertTrue(queue.restHr.isEmpty())
        assertTrue(queue.trainingLoad.isEmpty())
        assertTrue(queue.vo2Max.isEmpty())
        assertTrue(queue.energyScore.isEmpty())
        assertTrue(queue.daytimeSleep.isEmpty())
        assertTrue(queue.abnormalAlerts.isEmpty())
        assertTrue(
            "expected warnings for missing tables",
            warnings.any { it.contains("com_samsung_health_exercise") } &&
                warnings.any { it.contains("com_samsung_health_blood__pressure") },
        )
    }

    @Test
    fun readsAllExpandedTablesIncludingWorkoutsBpSkinTempVitalsTrainingLoadEnergyNapsAndAlerts() {
        val db = FakeSecureDb(
            tableColumns = mapOf(
                "com_samsung_health_exercise" to listOf(
                    "com_samsung_health_exercise_datauuid",
                    "com_samsung_health_exercise_start__time",
                    "com_samsung_health_exercise_end__time",
                    "com_samsung_health_exercise_duration",
                    "com_samsung_health_exercise_time__offset",
                    "com_samsung_health_exercise_exercise__type",
                    "com_samsung_health_exercise_distance",
                    "com_samsung_health_exercise_calorie",
                    "com_samsung_health_exercise_mean__heart__rate",
                    "com_samsung_health_exercise_vo2__max",
                ),
                "com_samsung_health_blood__pressure" to listOf(
                    "com_samsung_health_blood__pressure_start__time",
                    "com_samsung_health_blood__pressure_systolic",
                    "com_samsung_health_blood__pressure_diastolic",
                    "com_samsung_health_blood__pressure_pulse",
                ),
                "com_samsung_health_skin__temperature" to listOf(
                    "com_samsung_health_skin__temperature_start__time",
                    "com_samsung_health_skin__temperature_end__time",
                    "com_samsung_health_skin__temperature_temperature",
                    "com_samsung_health_skin__temperature_baseline",
                ),
                "com_samsung_shealth_vitals_daily" to listOf(
                    "com_samsung_shealth_vitals_daily_day__time",
                    "com_samsung_shealth_vitals_daily_shr__average",
                    "com_samsung_shealth_vitals_daily_skin__temp__average",
                    "com_samsung_shealth_vitals_daily_skin__temp__baseline",
                ),
                "com_samsung_shealth_training__load_daily" to listOf(
                    "com_samsung_shealth_training__load_daily_time",
                    "com_samsung_shealth_training__load_daily_accumulated__training__load",
                    "com_samsung_shealth_training__load_daily_acute__training__load",
                    "com_samsung_shealth_training__load_daily_recommend__lower__bound",
                    "com_samsung_shealth_training__load_daily_recommend__upper__bound",
                ),
                "com_samsung_shealth_vitality__score" to listOf(
                    "com_samsung_shealth_vitality__score_day__time",
                    "com_samsung_shealth_vitality__score_main__sleep__wake__up__time",
                    "com_samsung_shealth_vitality__score_total__score",
                ),
                "com_samsung_shealth_vitality_nap__data" to listOf(
                    "com_samsung_shealth_vitality_nap__data_start__time",
                    "com_samsung_shealth_vitality_nap__data_end__time",
                    "com_samsung_shealth_vitality_nap__data_time__offset",
                ),
                "com_samsung_health_floors__climbed" to listOf(
                    "com_samsung_health_floors__climbed_start__time",
                    "com_samsung_health_floors__climbed_end__time",
                    "com_samsung_health_floors__climbed_floor",
                ),
                "com_samsung_shealth_calories__burned" to listOf(
                    "com_samsung_shealth_calories__burned_day__time",
                    "com_samsung_shealth_calories__burned_active__calorie",
                ),
                "com_samsung_shealth_alerted__stress" to listOf(
                    "com_samsung_shealth_alerted__stress_start__time",
                    "com_samsung_shealth_alerted__stress_end__time",
                ),
                "com_samsung_shealth_alerted__heart__rate" to listOf(
                    "com_samsung_shealth_alerted__heart__rate_start__time",
                    "com_samsung_shealth_alerted__heart__rate_end__time",
                    "com_samsung_shealth_alerted__heart__rate_heart__rate",
                    "com_samsung_shealth_alerted__heart__rate_threshold",
                ),
                "com_samsung_health_ihrn" to listOf(
                    "com_samsung_health_ihrn_start__time",
                    "com_samsung_health_ihrn_end__time",
                ),
            ),
            tableRows = mapOf(
                "com_samsung_health_exercise" to listOf(
                    mapOf(
                        "com_samsung_health_exercise_datauuid" to "ex-1",
                        "com_samsung_health_exercise_start__time" to 1_790_000_000_000L,
                        "com_samsung_health_exercise_end__time" to 1_790_001_800_000L,
                        "com_samsung_health_exercise_duration" to 1_800_000L,
                        "com_samsung_health_exercise_time__offset" to 28_800_000L,
                        "com_samsung_health_exercise_exercise__type" to 15005,
                        "com_samsung_health_exercise_distance" to 3200.0,
                        "com_samsung_health_exercise_calorie" to 305.0,
                        "com_samsung_health_exercise_mean__heart__rate" to 156.0,
                        "com_samsung_health_exercise_vo2__max" to 52.3,
                    ),
                ),
                "com_samsung_health_blood__pressure" to listOf(
                    mapOf(
                        "com_samsung_health_blood__pressure_start__time" to 1_790_010_000_000L,
                        "com_samsung_health_blood__pressure_systolic" to 120.0,
                        "com_samsung_health_blood__pressure_diastolic" to 78.0,
                        "com_samsung_health_blood__pressure_pulse" to 66.0,
                    ),
                ),
                "com_samsung_health_skin__temperature" to listOf(
                    mapOf(
                        "com_samsung_health_skin__temperature_start__time" to 1_790_020_000_000L,
                        "com_samsung_health_skin__temperature_end__time" to 1_790_045_000_000L,
                        "com_samsung_health_skin__temperature_temperature" to 33.8,
                        "com_samsung_health_skin__temperature_baseline" to 33.6,
                    ),
                ),
                "com_samsung_shealth_vitals_daily" to listOf(
                    mapOf(
                        "com_samsung_shealth_vitals_daily_day__time" to 1_790_035_200_000L,
                        "com_samsung_shealth_vitals_daily_shr__average" to 58.0,
                        "com_samsung_shealth_vitals_daily_skin__temp__average" to 33.8,
                        "com_samsung_shealth_vitals_daily_skin__temp__baseline" to 33.6,
                    ),
                ),
                "com_samsung_shealth_training__load_daily" to listOf(
                    mapOf(
                        "com_samsung_shealth_training__load_daily_time" to 1_790_035_200_000L,
                        "com_samsung_shealth_training__load_daily_accumulated__training__load" to 42.5,
                        "com_samsung_shealth_training__load_daily_acute__training__load" to 19.2,
                        "com_samsung_shealth_training__load_daily_recommend__lower__bound" to 15.0,
                        "com_samsung_shealth_training__load_daily_recommend__upper__bound" to 35.0,
                    ),
                ),
                "com_samsung_shealth_vitality__score" to listOf(
                    mapOf(
                        "com_samsung_shealth_vitality__score_day__time" to 1_790_035_200_000L,
                        "com_samsung_shealth_vitality__score_main__sleep__wake__up__time" to 1_790_050_000_000L,
                        "com_samsung_shealth_vitality__score_total__score" to 86.4,
                    ),
                ),
                "com_samsung_shealth_vitality_nap__data" to listOf(
                    mapOf(
                        "com_samsung_shealth_vitality_nap__data_start__time" to 1_790_070_000_000L,
                        "com_samsung_shealth_vitality_nap__data_end__time" to 1_790_073_600_000L,
                        "com_samsung_shealth_vitality_nap__data_time__offset" to 28_800_000L,
                    ),
                ),
                "com_samsung_health_floors__climbed" to listOf(
                    mapOf(
                        "com_samsung_health_floors__climbed_start__time" to 1_790_035_200_000L,
                        "com_samsung_health_floors__climbed_end__time" to 1_790_060_000_000L,
                        "com_samsung_health_floors__climbed_floor" to 5,
                    ),
                ),
                "com_samsung_shealth_calories__burned" to listOf(
                    mapOf(
                        "com_samsung_shealth_calories__burned_day__time" to 1_790_035_200_000L,
                        "com_samsung_shealth_calories__burned_active__calorie" to 310.0,
                    ),
                ),
                "com_samsung_shealth_alerted__stress" to listOf(
                    mapOf(
                        "com_samsung_shealth_alerted__stress_start__time" to 1_790_080_000_000L,
                        "com_samsung_shealth_alerted__stress_end__time" to 1_790_080_000_000L,
                    ),
                ),
                "com_samsung_shealth_alerted__heart__rate" to listOf(
                    mapOf(
                        "com_samsung_shealth_alerted__heart__rate_start__time" to 1_790_081_000_000L,
                        "com_samsung_shealth_alerted__heart__rate_end__time" to 1_790_081_600_000L,
                        "com_samsung_shealth_alerted__heart__rate_heart__rate" to 135.0,
                        "com_samsung_shealth_alerted__heart__rate_threshold" to 120,
                    ),
                ),
                "com_samsung_health_ihrn" to listOf(
                    mapOf(
                        "com_samsung_health_ihrn_start__time" to 1_790_082_000_000L,
                        "com_samsung_health_ihrn_end__time" to 1_790_082_120_000L,
                    ),
                ),
            ),
        )

        val warnings = mutableListOf<String>()
        val queue = SHealthDbReader.buildQueueData(
            db = db,
            nowMs = 1_790_100_000_000L,
            tzOffsetSec = 28_800,
            warn = warnings::add,
        )
        assertEquals(1, queue.workouts.size)
        assertEquals(WorkoutMapper.MI_SPORT_INDOOR_RUN, queue.workouts[0].miSportType)
        assertEquals(1, queue.vo2Max.size)
        assertEquals(52, queue.vo2Max[0].vo2Max)
        assertEquals(1, queue.bloodPressure.size)
        assertEquals(120, queue.bloodPressure[0].systolic)
        assertEquals(1, queue.skinTemp.size)
        assertEquals(1, queue.tempTrend.size)
        assertEquals(1, queue.restHr.size)
        assertEquals(58, queue.restHr[0].bpm)
        assertEquals(1, queue.trainingLoad.size)
        assertEquals(43, queue.trainingLoad[0].wtlSum)
        assertEquals(1, queue.energyScore.size)
        assertEquals(86, queue.energyScore[0].score)
        assertEquals(1, queue.daytimeSleep.size)
        assertEquals(60, queue.daytimeSleep[0].durationMin)
        assertEquals(1, queue.floors.size)
        assertEquals(1_790_060_000L, queue.floors[0].startSec)
        assertEquals(5, queue.floors[0].floors)
        assertEquals(1, queue.calories.size)
        assertEquals(310.0, queue.calories[0].caloriesKcal, 0.01)
        assertEquals(3, queue.abnormalAlerts.size)
        assertEquals(
            listOf(AbnormalAlertType.STRESS, AbnormalAlertType.HR_HIGH, AbnormalAlertType.AFIB),
            queue.abnormalAlerts.map { it.type },
        )
    }

    @Test
    fun isolatesQueryFailureInOneTableWithoutBreakingOtherTables() {
        val db = FakeSecureDb(
            tableColumns = mapOf(
                "com_samsung_health_exercise" to listOf(
                    "com_samsung_health_exercise_start__time",
                    "com_samsung_health_exercise_end__time",
                    "com_samsung_health_exercise_exercise__type",
                ),
                "com_samsung_health_blood__pressure" to listOf(
                    "com_samsung_health_blood__pressure_start__time",
                    "com_samsung_health_blood__pressure_systolic",
                    "com_samsung_health_blood__pressure_diastolic",
                ),
            ),
            tableRows = mapOf(
                "com_samsung_health_blood__pressure" to listOf(
                    mapOf(
                        "com_samsung_health_blood__pressure_start__time" to 1_790_010_000_000L,
                        "com_samsung_health_blood__pressure_systolic" to 118.0,
                        "com_samsung_health_blood__pressure_diastolic" to 76.0,
                    ),
                ),
            ),
            failingTables = setOf("com_samsung_health_exercise"),
        )

        val warnings = mutableListOf<String>()
        val queue = SHealthDbReader.buildQueueData(
            db = db,
            nowMs = 1_790_100_000_000L,
            tzOffsetSec = 28_800,
            warn = warnings::add,
        )
        assertTrue(queue.workouts.isEmpty())
        assertEquals(1, queue.bloodPressure.size)
        assertEquals(118, queue.bloodPressure[0].systolic)
        assertTrue(warnings.any { it.contains("exercise query skipped") })
    }

    companion object {
        private fun fakeCursor(columns: List<String>, rows: List<List<Any?>>): Cursor {
            var idx = -1
            return Proxy.newProxyInstance(
                Cursor::class.java.classLoader,
                arrayOf(Cursor::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "moveToNext" -> {
                        idx++
                        idx < rows.size
                    }
                    "close" -> null
                    "isClosed" -> false
                    "getColumnIndex" -> columns.indexOf(args[0] as String)
                    "isNull" -> rows[idx][args[0] as Int] == null
                    "getType" -> when (rows[idx][args[0] as Int]) {
                        null -> Cursor.FIELD_TYPE_NULL
                        is ByteArray -> Cursor.FIELD_TYPE_BLOB
                        is String -> Cursor.FIELD_TYPE_STRING
                        is Double, is Float -> Cursor.FIELD_TYPE_FLOAT
                        else -> Cursor.FIELD_TYPE_INTEGER
                    }
                    "getString" -> rows[idx][args[0] as Int]?.toString()
                    "getLong" -> (rows[idx][args[0] as Int] as Number).toLong()
                    "getInt" -> (rows[idx][args[0] as Int] as Number).toInt()
                    "getDouble" -> (rows[idx][args[0] as Int] as Number).toDouble()
                    "getFloat" -> (rows[idx][args[0] as Int] as Number).toFloat()
                    "getBlob" -> rows[idx][args[0] as Int] as ByteArray
                    else -> null
                }
            } as Cursor
        }
    }
}
