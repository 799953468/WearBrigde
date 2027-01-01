package com.alfred.wearbridge.core.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRecorderPathPolicyTest {

    @Test
    fun acceptsValidWatchRecordingPathAndBuildsSingleQuotedRootCommand() {
        val result = VoiceRecorderPathPolicy.validate(
            sourcePath = "/sdcard/Recordings/Sounds/Watch/Voice 001.m4a",
            fileName = "Voice 001.m4a",
        )
        assertTrue("Expected valid, got $result", result is VoiceRecorderPathPolicy.ValidationResult.Valid)
        val valid = result as VoiceRecorderPathPolicy.ValidationResult.Valid
        assertEquals("/sdcard/Recordings/Sounds/Watch/Voice 001.m4a", valid.normalizedSourcePath)
        assertEquals("Voice 001.m4a", valid.safeFileName)
        assertEquals("/sdcard/MIUI/sound_recorder/Voice 001.m4a", valid.destinationPath)
        assertEquals("audio/mp4", valid.mimeType)

        val cmd = VoiceRecorderPathPolicy.buildRootCopyCommand(valid)
        assertEquals(
            "[ -f '/sdcard/Recordings/Sounds/Watch/Voice 001.m4a' ] && " +
                "[ ! -L '/sdcard/Recordings/Sounds/Watch/Voice 001.m4a' ] && " +
                "mkdir -p '/sdcard/MIUI/sound_recorder' && " +
                "[ ! -L '/sdcard/MIUI/sound_recorder/Voice 001.m4a' ] && " +
                "cp -P -f '/sdcard/Recordings/Sounds/Watch/Voice 001.m4a' " +
                "'/sdcard/MIUI/sound_recorder/Voice 001.m4a' && " +
                "chmod 0664 '/sdcard/MIUI/sound_recorder/Voice 001.m4a'",
            cmd,
        )
    }

    @Test
    fun safelyQuotesShellMetacharactersAndSingleQuotesInFileNames() {
        val trickyName = "team's \$(rm -rf /) & `id`.m4a"
        val result = VoiceRecorderPathPolicy.validate(
            sourcePath = "/storage/emulated/0/Recordings/Sounds/Watch/$trickyName",
            fileName = trickyName,
        )
        // Must reject `/` inside fileName!
        assertTrue(result is VoiceRecorderPathPolicy.ValidationResult.Invalid)

        val safeTricky = "team's \$(id) & `whoami`.m4a"
        val validResult = VoiceRecorderPathPolicy.validate(
            sourcePath = "/storage/emulated/0/Recordings/Sounds/Watch/$safeTricky",
            fileName = safeTricky,
        )
        assertTrue(validResult is VoiceRecorderPathPolicy.ValidationResult.Valid)
        val cmd = VoiceRecorderPathPolicy.buildRootCopyCommand(
            validResult as VoiceRecorderPathPolicy.ValidationResult.Valid,
        )
        // Single-quoted argument escapes embedded `'` as `'"'"'` so `$()` and backticks stay literal.
        assertTrue(
            cmd.contains("'/storage/emulated/0/Recordings/Sounds/Watch/team'\"'\"'s \$(id) & `whoami`.m4a'"),
        )
        assertTrue(
            cmd.contains("'/sdcard/MIUI/sound_recorder/team'\"'\"'s \$(id) & `whoami`.m4a'"),
        )
    }

    @Test
    fun rejectsPathTraversalOutsideRootsHiddenTempFilesAndBadExtensions() {
        val badInputs = listOf(
            "/sdcard/Recordings/Sounds/Watch/../../etc/passwd.m4a" to "passwd.m4a",
            "/data/data/com.samsung.wearable/files/secret.m4a" to "secret.m4a",
            "/sdcard/Recordings/Sounds/Watch/.temp_recording.m4a" to ".temp_recording.m4a",
            "/sdcard/Recordings/Sounds/Watch/evil.sh" to "evil.sh",
            "/sdcard/Recordings/Sounds/Watch/ok.m4a" to "../escape.m4a",
            "/sdcard/Recordings/Sounds/Watch/ok.m4a" to "sub/ok.m4a",
            "/sdcard/Recordings/Sounds/Watch/ok.m4a\nrm -rf /" to "ok.m4a",
            "relative/path/ok.m4a" to "ok.m4a",
            "" to "ok.m4a",
        )
        for ((src, name) in badInputs) {
            val res = VoiceRecorderPathPolicy.validate(sourcePath = src, fileName = name)
            assertTrue(
                "Expected invalid for src='$src', name='$name', got $res",
                res is VoiceRecorderPathPolicy.ValidationResult.Invalid,
            )
        }
    }

    @Test
    fun validatesAndNormalizesCustomTargetDirsAndQuotesColorOsSpaces() {
        assertEquals(null, VoiceRecorderPathPolicy.validateCustomTargetDir(""))
        assertEquals(
            null,
            VoiceRecorderPathPolicy.validateCustomTargetDir(
                MediaBridgeContract.DEFAULT_COLOROS_SOUND_RECORDER_DIR,
            ),
        )
        assertEquals(
            "/sdcard/Music/Recordings/Standard Recordings",
            VoiceRecorderPathPolicy.normalizeCustomTargetDir(
                " /sdcard/Music/Recordings/Standard Recordings/ ",
            ),
        )
        assertEquals(
            null,
            VoiceRecorderPathPolicy.validateCustomTargetDir("/storage/emulated/0/Recordings/Watch"),
        )

        val invalidDirs = listOf(
            "/sdcard",
            "/sdcard/",
            "/storage/emulated/0",
            "/data/data/com.coloros.soundrecorder/databases",
            "/sdcard/Recordings/../etc",
            "sdcard/Recordings/Watch",
            "/sdcard/Recordings\\Watch",
            "/sdcard/Recordings/Watch\nrm -rf /",
        )
        for (dir in invalidDirs) {
            assertTrue(
                "Expected invalid custom targetDir '$dir'",
                VoiceRecorderPathPolicy.validateCustomTargetDir(dir) != null,
            )
        }

        val colorOsResult = VoiceRecorderPathPolicy.validate(
            sourcePath = "/sdcard/Recordings/Sounds/Watch/Memo 01.m4a",
            fileName = "Memo 01.m4a",
            targetDir = MediaBridgeContract.DEFAULT_COLOROS_SOUND_RECORDER_DIR,
        )
        assertTrue(colorOsResult is VoiceRecorderPathPolicy.ValidationResult.Valid)
        val cmd = VoiceRecorderPathPolicy.buildRootCopyCommand(
            colorOsResult as VoiceRecorderPathPolicy.ValidationResult.Valid,
        )
        assertEquals(
            "[ -f '/sdcard/Recordings/Sounds/Watch/Memo 01.m4a' ] && " +
                "[ ! -L '/sdcard/Recordings/Sounds/Watch/Memo 01.m4a' ] && " +
                "mkdir -p '/sdcard/Music/Recordings/Standard Recordings' && " +
                "[ ! -L '/sdcard/Music/Recordings/Standard Recordings/Memo 01.m4a' ] && " +
                "cp -P -f '/sdcard/Recordings/Sounds/Watch/Memo 01.m4a' " +
                "'/sdcard/Music/Recordings/Standard Recordings/Memo 01.m4a' && " +
                "chmod 0664 '/sdcard/Music/Recordings/Standard Recordings/Memo 01.m4a'",
            cmd,
        )

        assertEquals(
            null,
            VoiceRecorderPathPolicy.validateCustomTargetDir(
                MediaBridgeContract.DEFAULT_COLOROS_WATCH_RECORDER_DIR,
            ),
        )
        val colorOsWatchResult = VoiceRecorderPathPolicy.validate(
            sourcePath = "/sdcard/Recordings/Sounds/Watch/Memo 01.m4a",
            fileName = "Memo 01.m4a",
            targetDir = MediaBridgeContract.DEFAULT_COLOROS_WATCH_RECORDER_DIR,
        )
        assertTrue(colorOsWatchResult is VoiceRecorderPathPolicy.ValidationResult.Valid)
        val watchCmd = VoiceRecorderPathPolicy.buildRootCopyCommand(
            colorOsWatchResult as VoiceRecorderPathPolicy.ValidationResult.Valid,
        )
        assertEquals(
            "[ -f '/sdcard/Recordings/Sounds/Watch/Memo 01.m4a' ] && " +
                "[ ! -L '/sdcard/Recordings/Sounds/Watch/Memo 01.m4a' ] && " +
                "mkdir -p '/sdcard/Music/Recordings/Watch Recordings' && " +
                "[ ! -L '/sdcard/Music/Recordings/Watch Recordings/Memo 01.m4a' ] && " +
                "cp -P -f '/sdcard/Recordings/Sounds/Watch/Memo 01.m4a' " +
                "'/sdcard/Music/Recordings/Watch Recordings/Memo 01.m4a' && " +
                "chmod 0664 '/sdcard/Music/Recordings/Watch Recordings/Memo 01.m4a'",
            watchCmd,
        )

        assertEquals("audio/mp4", VoiceRecorderPathPolicy.mimeTypeForExtension("m4a"))
        assertEquals("audio/aac", VoiceRecorderPathPolicy.mimeTypeForExtension("aac"))
        assertTrue(VoiceRecorderPathPolicy.isM4aExtension("/sdcard/Recordings/Watch/Voice 001.M4A"))
        assertEquals(
            "/sdcard/Music/Recordings/Standard Recordings/Voice 001.aac",
            VoiceRecorderPathPolicy.replaceExtensionWithAac(
                "/sdcard/Music/Recordings/Standard Recordings/Voice 001.m4a",
            ),
        )
        assertEquals(
            "/sdcard/Music/Recordings/Standard Recordings/Voice 001.mp3",
            VoiceRecorderPathPolicy.replaceExtensionWithAac(
                "/sdcard/Music/Recordings/Standard Recordings/Voice 001.mp3",
            ),
        )

        var rejectedBadMode = false
        try {
            VoiceRecorderPathPolicy.buildRootCopyFileCommand("/tmp/a.aac", "/sdcard/a.aac", "0664; id")
        } catch (_: IllegalArgumentException) {
            rejectedBadMode = true
        }
        assertTrue(rejectedBadMode)

        var rejectedNegUid = false
        try {
            VoiceRecorderPathPolicy.buildRootStageToCacheCommand("/sdcard/a.m4a", "/data/cache/a.m4a", -1)
        } catch (_: IllegalArgumentException) {
            rejectedNegUid = true
        }
        assertTrue(rejectedNegUid)
    }
}
