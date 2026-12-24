package com.alfred.wearbridge.hook.health

import android.database.sqlite.SQLiteDatabaseLockedException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SHealthDumpHookTest {

    private class LegacySamsungSQLiteDatabaseLockedException(msg: String) : RuntimeException(msg)
    private class SecSQLiteLockedException(msg: String) : RuntimeException(msg)

    @Test
    fun detectsFrameworkLegacySamsungAndSecSqliteLockedExceptions() {
        assertTrue(SHealthDumpHook.isDbLockedError(SQLiteDatabaseLockedException("locked")))
        assertTrue(
            SHealthDumpHook.isDbLockedError(
                RuntimeException(
                    "outer",
                    LegacySamsungSQLiteDatabaseLockedException("database is locked"),
                ),
            ),
        )
        assertTrue(
            SHealthDumpHook.isDbLockedError(
                RuntimeException("outer", SecSQLiteLockedException("database table is locked")),
            ),
        )
        assertFalse(SHealthDumpHook.isDbLockedError(IllegalStateException("unrelated error")))
    }

    @Test
    fun autoDumpRequiresHealthSinkReadyWhileManualDumpStillProceeds() {
        assertTrue(SHealthDumpHook.shouldRunAutoDump(miHealthSync = true, healthAutoSync = true, healthSinkReady = true))
        assertFalse(SHealthDumpHook.shouldRunAutoDump(miHealthSync = true, healthAutoSync = true, healthSinkReady = false))
        assertFalse(SHealthDumpHook.shouldRunAutoDump(miHealthSync = false, healthAutoSync = true, healthSinkReady = true))
        assertFalse(SHealthDumpHook.shouldRunAutoDump(miHealthSync = true, healthAutoSync = false, healthSinkReady = true))

        // Auto-dump is blocked when sink is absent; manual trigger still proceeds.
        assertFalse(SHealthDumpHook.shouldProceedWithDump(auto = true, healthSinkReady = false))
        assertTrue(SHealthDumpHook.shouldProceedWithDump(auto = true, healthSinkReady = true))
        assertTrue(SHealthDumpHook.shouldProceedWithDump(auto = false, healthSinkReady = false))
        assertTrue(SHealthDumpHook.shouldProceedWithDump(auto = false, healthSinkReady = true))
    }
}
