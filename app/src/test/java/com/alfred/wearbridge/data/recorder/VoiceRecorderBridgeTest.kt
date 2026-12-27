package com.alfred.wearbridge.data.recorder

import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executor

class VoiceRecorderBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val directExecutor = Executor { it.run() }

    @Test
    fun copiesRecordingDirectlyViaFileIoAndTriggersMediaScanner() {
        val watchRoot = tempFolder.newFolder("Recordings")
        val watchSubDir = File(watchRoot, "Sounds/Watch").apply { mkdirs() }
        val miDir = File(tempFolder.root, "MIUI/sound_recorder")
        val sourceFile = File(watchSubDir, "WatchMemo_001.m4a").apply {
            writeBytes("fake-m4a-audio-payload".toByteArray())
        }

        val shellCalls = mutableListOf<String>()
        val scanned = mutableListOf<Pair<String, String>>()
        val bridge = VoiceRecorderBridge(
            context = null,
            shell = FakeShell { cmds ->
                shellCalls.addAll(cmds)
                ShellResult(0, "")
            },
            targetDir = miDir.absolutePath,
            allowedSourceRoots = listOf(watchRoot.absolutePath),
            executor = directExecutor,
            mediaScanner = { path, mime -> scanned.add(path to mime) },
            logger = {},
        )

        val result = bridge.importRecordingSync(sourceFile.absolutePath, sourceFile.name)
        assertTrue(result.imported)
        assertFalse(result.usedRootFallback)
        assertTrue(shellCalls.isEmpty())

        val expectedDest = File(miDir, "WatchMemo_001.m4a")
        assertTrue(expectedDest.isFile)
        assertEquals("fake-m4a-audio-payload", expectedDest.readText())
        assertEquals(listOf(expectedDest.absolutePath to "audio/mp4"), scanned)
    }

    @Test
    fun fallsBackToQuotedRootCopyWhenDirectFileAccessIsUnavailable() {
        val shellCalls = mutableListOf<String>()
        val scanned = mutableListOf<Pair<String, String>>()
        val bridge = VoiceRecorderBridge(
            context = null,
            shell = FakeShell { cmds ->
                shellCalls.addAll(cmds)
                ShellResult(0, "")
            },
            targetDir = "/sdcard/MIUI/sound_recorder",
            allowedSourceRoots = listOf("/sdcard/Recordings/"),
            executor = directExecutor,
            mediaScanner = { path, mime -> scanned.add(path to mime) },
            logger = {},
        )

        val result = bridge.importRecordingSync(
            sourcePath = "/sdcard/Recordings/Sounds/Watch/Meeting's Note.m4a",
            fileName = "Meeting's Note.m4a",
        )
        assertTrue(result.imported)
        assertTrue(result.usedRootFallback)
        assertEquals(1, shellCalls.size)
        assertTrue(
            shellCalls[0].contains("'/sdcard/Recordings/Sounds/Watch/Meeting'\"'\"'s Note.m4a'"),
        )
        assertTrue(
            shellCalls[0].contains("'/sdcard/MIUI/sound_recorder/Meeting'\"'\"'s Note.m4a'"),
        )
        assertEquals(
            listOf("/sdcard/MIUI/sound_recorder/Meeting's Note.m4a" to "audio/mp4"),
            scanned,
        )
    }

    @Test
    fun rejectsTraversalAndShellInjectionWithoutInvokingShellOrScanner() {
        val shellCalls = mutableListOf<String>()
        val scanned = mutableListOf<Pair<String, String>>()
        val bridge = VoiceRecorderBridge(
            context = null,
            shell = FakeShell { cmds ->
                shellCalls.addAll(cmds)
                ShellResult(0, "")
            },
            targetDir = "/sdcard/MIUI/sound_recorder",
            allowedSourceRoots = listOf("/sdcard/Recordings/"),
            executor = directExecutor,
            mediaScanner = { path, mime -> scanned.add(path to mime) },
            logger = {},
        )

        val traversal = bridge.importRecordingSync(
            sourcePath = "/sdcard/Recordings/../../data/system/users.m4a",
            fileName = "users.m4a",
        )
        assertFalse(traversal.imported)
        assertTrue(shellCalls.isEmpty())
        assertTrue(scanned.isEmpty())

        // Also ensure handleReceivedRecording respects importToMi = false.
        bridge.handleReceivedRecording(
            sourcePath = "/sdcard/Recordings/Sounds/Watch/ok.m4a",
            fileName = "ok.m4a",
            importToMi = false,
        )
        assertTrue(shellCalls.isEmpty())
        assertTrue(scanned.isEmpty())
    }

    @Test
    fun skipsMiRecorderArchiveOnNonXiaomiRomEvenWhenImportFlagIsTrue() {
        val shellCalls = mutableListOf<String>()
        val scanned = mutableListOf<Pair<String, String>>()
        val bridge = VoiceRecorderBridge(
            context = null,
            shell = FakeShell { cmds ->
                shellCalls.addAll(cmds)
                ShellResult(0, "")
            },
            targetDir = "/sdcard/MIUI/sound_recorder",
            allowedSourceRoots = listOf("/sdcard/Recordings/"),
            executor = directExecutor,
            mediaScanner = { path, mime -> scanned.add(path to mime) },
            logger = {},
            canExportToMiRecorder = { false },
        )

        bridge.handleReceivedRecording(
            sourcePath = "/sdcard/Recordings/Sounds/Watch/Memo.m4a",
            fileName = "Memo.m4a",
            importToMi = true,
        )
        assertTrue(shellCalls.isEmpty())
        assertTrue(scanned.isEmpty())
    }

    @Test
    fun archivesIntoCustomOrColorOsTargetDirOverrideAndSkipsCopyWhenAlreadyInPlace() {
        val watchRoot = tempFolder.newFolder("RecordingsOverride")
        val watchSubDir = File(watchRoot, "Sounds/Watch").apply { mkdirs() }
        val colorOsDir = File(tempFolder.root, "Music/Recordings/Standard Recordings")
        val sourceFile = File(watchSubDir, "WatchNote.m4a").apply {
            writeBytes("coloros-audio".toByteArray())
        }

        val shellCalls = mutableListOf<String>()
        val scanned = mutableListOf<Pair<String, String>>()
        val bridge = VoiceRecorderBridge(
            context = null,
            shell = FakeShell { cmds ->
                shellCalls.addAll(cmds)
                ShellResult(0, "")
            },
            targetDir = "/sdcard/MIUI/sound_recorder",
            allowedSourceRoots = listOf(watchRoot.absolutePath),
            executor = directExecutor,
            mediaScanner = { path, mime -> scanned.add(path to mime) },
            logger = {},
        )

        bridge.handleReceivedRecording(
            sourcePath = sourceFile.absolutePath,
            fileName = sourceFile.name,
            importToMi = true,
            targetDirOverride = colorOsDir.absolutePath,
        )
        val expectedDest = File(colorOsDir, "WatchNote.m4a")
        assertTrue(expectedDest.isFile)
        assertEquals("coloros-audio", expectedDest.readText())
        assertTrue(shellCalls.isEmpty())
        assertEquals(listOf(expectedDest.absolutePath to "audio/mp4"), scanned)

        // When source and destination resolve to the exact same file, trigger media scan without copying.
        scanned.clear()
        val sameDirResult = bridge.importRecordingSync(
            sourcePath = sourceFile.absolutePath,
            fileName = sourceFile.name,
            targetDirOverride = watchSubDir.absolutePath,
        )
        assertTrue(sameDirResult.imported)
        assertFalse(sameDirResult.usedRootFallback)
        assertEquals(listOf(sourceFile.absolutePath to "audio/mp4"), scanned)
    }

    private class FakeShell(
        private val handler: (Array<out String>) -> ShellResult,
    ) : ShellExecutor {
        override fun exec(vararg commands: String, timeoutSec: Long): ShellResult = handler(commands)
    }
}
