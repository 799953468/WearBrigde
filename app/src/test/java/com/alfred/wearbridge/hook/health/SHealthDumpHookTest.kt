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
}
