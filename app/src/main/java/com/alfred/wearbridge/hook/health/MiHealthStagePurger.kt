package com.alfred.wearbridge.hook.health

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.health.ImportWatermarks
import com.alfred.wearbridge.hook.runtime.HookLog
import java.io.File

/**
 * Handles `stageScheme` migrations inside Mi Health: when the active-stage algorithm version
 * increases, queries existing `dynamic` rows in `fitness_data` (WAL-safe read-write open) and
 * removes them via [MiHealthRecorderClient.deleteDynamicStages] before re-importing.
 */
internal object MiHealthStagePurger {

    data class PurgeOutcome(
        val purgedCount: Int,
        val updatedWatermarks: ImportWatermarks,
        val changed: Boolean,
    )

    fun purgeIfNeeded(
        application: Application,
        recorder: MiHealthRecorderClient,
        queueStageScheme: Int,
        watermarks: ImportWatermarks,
    ): PurgeOutcome {
        if (queueStageScheme <= watermarks.stageScheme) {
            return PurgeOutcome(
                purgedCount = 0,
                updatedWatermarks = watermarks,
                changed = false,
            )
        }

        val dbFile = findFitnessData(application)
            ?: throw IllegalStateException("fitness_data not found")

        val times = ArrayList<Long>()
        // In WAL mode even read-only queries need -shm access, so open read-write (SELECT only).
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery(
                "SELECT time FROM step_record WHERE key='dynamic' AND sid=? AND isDeleted=0",
                arrayOf(HealthBridgeContract.DEVICE_SID),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    times.add(cursor.getLong(0))
                }
            }
        }

        if (times.isNotEmpty()) {
            recorder.deleteDynamicStages(times)
        }

        HookLog.i("purged ${times.size} old active stages (scheme=$queueStageScheme)")
        return PurgeOutcome(
            purgedCount = times.size,
            updatedWatermarks = watermarks.withResetActiveStages(queueStageScheme),
            changed = true,
        )
    }

    /** Locates Mi Health's active `fitness_data` SQLite file under `databases/<userId>/cn/`. */
    private fun findFitnessData(application: Application): File? {
        val root = File(application.dataDir, "databases")
        root.listFiles()?.forEach { userDir ->
            if (!userDir.isDirectory) return@forEach
            val candidate = File(File(userDir, "cn"), "fitness_data")
            if (candidate.exists()) return candidate
        }
        return null
    }
}
