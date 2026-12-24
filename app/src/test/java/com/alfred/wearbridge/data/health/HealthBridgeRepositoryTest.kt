package com.alfred.wearbridge.data.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun parseContentCallBundleExtractsValidFields() {
        val output =
            "Result: Bundle[{ok=true, status=ok, dumped_at=2026-12-12T13:20:00.000+08:00, " +
                "queue_bytes=1723456, record_count=42}]"

        val parsed = HealthBridgeRepository.parseContentCallBundle(output)
        assertEquals("true", parsed[HealthBridgeContract.BUNDLE_OK])
        assertEquals(HealthBridgeContract.STATUS_OK, parsed[HealthBridgeContract.BUNDLE_STATUS])
        assertEquals("2026-12-12T13:20:00.000+08:00", parsed[HealthBridgeContract.BUNDLE_DUMPED_AT])
        assertEquals("1723456", parsed[HealthBridgeContract.BUNDLE_QUEUE_BYTES])
        assertEquals("42", parsed[HealthBridgeContract.BUNDLE_RECORD_COUNT])
    }

    @Test
    fun parseContentCallBundleHandlesKeyLockedWithCommasInError() {
        val output = """
            Warning: debug line
            Result: Bundle[{ok=false, status=key_locked_needs_ui, error=Samsung Health PIN lock, unlock in app}]
        """.trimIndent()

        val parsed = HealthBridgeRepository.parseContentCallBundle(output)
        assertEquals("false", parsed[HealthBridgeContract.BUNDLE_OK])
        assertEquals(HealthBridgeContract.STATUS_KEY_LOCKED, parsed[HealthBridgeContract.BUNDLE_STATUS])
        assertEquals(
            "Samsung Health PIN lock, unlock in app",
            parsed[HealthBridgeContract.BUNDLE_ERROR],
        )
    }

    @Test
    fun parseContentCallBundleReturnsEmptyForNullEmptyOrErrors() {
        assertTrue(HealthBridgeRepository.parseContentCallBundle("Result: null").isEmpty())
        assertTrue(HealthBridgeRepository.parseContentCallBundle("Result: Bundle[{}]").isEmpty())
        assertTrue(HealthBridgeRepository.parseContentCallBundle("").isEmpty())
        assertTrue(
            HealthBridgeRepository.parseContentCallBundle(
                "Error while accessing provider:com.sec.android.app.shealth.sleepprovider",
            ).isEmpty(),
        )
    }

    @Test
    fun requestDumpPrimaryHeadlessPathSucceedsWithoutActivityStart() {
        val executed = mutableListOf<String>()
        val fakeShell = object : ShellExecutor {
            override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                val joined = commands.joinToString("\n")
                executed.add(joined)
                return when {
                    joined.startsWith("cat ") -> ShellResult(0, "2026-12-12T12:00:00+08:00")
                    joined.startsWith("content call ") -> ShellResult(
                        0,
                        "Result: Bundle[{ok=true, status=ok, dumped_at=2026-12-12T13:30:00+08:00, record_count=18}]",
                    )
                    else -> ShellResult(1, "unexpected: $joined")
                }
            }
        }

        val repo = HealthBridgeRepository(shell = fakeShell)
        val result = repo.requestDump(fullDump = false)

        assertTrue(result.ok)
        assertEquals("2026-12-12T13:30:00+08:00", result.dumpedAt)
        assertTrue(executed.any { it.contains("--method ${HealthBridgeContract.METHOD_DUMP} --arg queue") })
        assertTrue(executed.none { it.contains("am start") })
    }

    @Test
    fun requestDumpReportsPermanentFailureWhenKeyLocked() {
        val fakeShell = object : ShellExecutor {
            override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                val joined = commands.joinToString("\n")
                return if (joined.startsWith("content call ")) {
                    ShellResult(0, "Result: Bundle[{ok=false, status=key_locked_needs_ui, error=PIN required}]")
                } else {
                    ShellResult(0, "")
                }
            }
        }

        val repo = HealthBridgeRepository(shell = fakeShell)
        val result = repo.requestDump(fullDump = false)

        assertFalse(result.ok)
        assertTrue(result.permanentFailure)
    }

    @Test
    fun requestDumpFallsBackToForegroundBroadcastWhenProviderReturnsNull() {
        val executed = mutableListOf<String>()
        var catCalls = 0
        val fakeShell = object : ShellExecutor {
            override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                val joined = commands.joinToString("\n")
                executed.add(joined)
                return when {
                    joined.startsWith("cat ") -> {
                        catCalls += 1
                        if (catCalls == 1) ShellResult(0, "t1") else ShellResult(0, "t2")
                    }
                    joined.startsWith("content call ") -> ShellResult(0, "Result: null")
                    joined.startsWith("am broadcast ") -> ShellResult(0, "Broadcast completed: result=0")
                    else -> ShellResult(1, "unexpected")
                }
            }
        }

        val repo = HealthBridgeRepository(shell = fakeShell)
        val result = repo.requestDump(fullDump = true)

        assertTrue(result.ok)
        assertEquals("t2", result.dumpedAt)
        assertTrue(
            executed.any {
                it.contains("--receiver-foreground") &&
                    it.contains("--es ${HealthBridgeContract.EXTRA_DUMP_MODE} full")
            },
        )
        assertTrue(executed.none { it.contains("am start") })
    }

    @Test
    fun detectsMiHealthUninitializedErrors() {
        assertTrue(
            HealthBridgeRepository.isMiHealthUninitializedError(
                "IllegalStateException: account, region is , database instance initialization need be after region has be selected",
            ),
        )
        assertTrue(HealthBridgeRepository.isMiHealthUninitializedError("{\"sleep\":{\"ok\":false,\"error\":\"fitness_data not found\"}}"))
        assertFalse(HealthBridgeRepository.isMiHealthUninitializedError("SQLiteDatabaseLockedException: database is locked"))
    }

    @Test
    fun pushToMiHealthMarksPermanentFailureWhenMiHealthNotLoggedIn() {
        val fakeShell = object : ShellExecutor {
            override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                val joined = commands.joinToString("\n")
                return when {
                    joined.startsWith("test -s ") -> ShellResult(0, "")
                    joined.startsWith("set -e;") -> ShellResult(0, "-rw------- 1 u0_a1 u0_a1 128 queue.json")
                    joined.startsWith("content call ") -> ShellResult(
                        0,
                        "Result: Bundle[{ok=false, status=error, error=IllegalStateException: database instance initialization need be after region has be selected}]",
                    )
                    joined.startsWith("cat ") -> ShellResult(1, "")
                    else -> ShellResult(1, "unexpected: $joined")
                }
            }
        }

        val repo = HealthBridgeRepository(shell = fakeShell)
        val result = repo.pushToMiHealth()

        assertFalse(result.ok)
        assertTrue(result.permanentFailure)
        assertTrue(result.summary.contains("小米运动健康尚未登录或未初始化"))
    }

    @Test
    fun pushAndSilentSyncReturnPermanentFailureImmediatelyWhenMiHealthNotInstalled() {
        var shellCalls = 0
        val fakeShell = object : ShellExecutor {
            override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                shellCalls++
                return ShellResult(0, "")
            }
        }

        val repo = HealthBridgeRepository(
            shell = fakeShell,
            miHealthInstalledCheck = { false },
        )
        val push = repo.pushToMiHealth()
        val silent = repo.runSilentSync(trigger = "periodic", skipDump = false)

        assertFalse(push.ok)
        assertTrue(push.permanentFailure)
        assertFalse(silent.ok)
        assertTrue(silent.permanentFailure)
        assertEquals(0, shellCalls)
    }
}
