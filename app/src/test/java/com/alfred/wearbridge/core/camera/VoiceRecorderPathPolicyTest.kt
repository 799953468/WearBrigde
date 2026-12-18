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
            "mkdir -p '/sdcard/MIUI/sound_recorder' && " +
                "cp -f '/sdcard/Recordings/Sounds/Watch/Voice 001.m4a' " +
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
}
