package com.alfred.wearbridge.data.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPreviewStreamerTest {

    @Test
    fun acceptsAndroid11PlusRandomizedApkPathsAndRejectsUnsafePaths() {
        assertTrue(
            ProcessCameraPreviewStreamer.isSafePosixPath(
                "/data/app/~~aBcDeFgHiJkLmNoPqRsTuV==/cn.com.nameidi.wearbridge-wXyZ_012-345==/base.apk",
            ),
        )
        assertTrue(
            ProcessCameraPreviewStreamer.isSafePosixPath(
                "/data/app/~~foo+bar==/cn.com.nameidi.wearbridge-baz==/base.apk",
            ),
        )
        assertTrue(
            ProcessCameraPreviewStreamer.isSafePosixPath("/data/local/tmp/base.apk"),
        )

        assertFalse(ProcessCameraPreviewStreamer.isSafePosixPath(""))
        assertFalse(ProcessCameraPreviewStreamer.isSafePosixPath("relative/base.apk"))
        assertFalse(ProcessCameraPreviewStreamer.isSafePosixPath("/data/app/../base.apk"))
        assertFalse(ProcessCameraPreviewStreamer.isSafePosixPath("/data/app/with space/base.apk"))
        assertFalse(ProcessCameraPreviewStreamer.isSafePosixPath("/data/app/a;id/base.apk"))
        assertFalse(ProcessCameraPreviewStreamer.isSafePosixPath("/data/app/a'b/base.apk"))
        assertFalse(ProcessCameraPreviewStreamer.isSafePosixPath("/data/app/$(id)/base.apk"))
    }

    @Test
    fun buildsSpawnShellScriptWithUid2000VerificationBtPermissionsAndRuncon() {
        val script = ProcessCameraPreviewStreamer.buildSpawnShellScript(
            apkPath = "/data/app/~~AbCd1234==/cn.com.nameidi.wearbridge-EfGh5678==/base.apk",
            ownerUid = 10321,
            niceName = "wearbridge_cam_preview",
            entryClass = "com.alfred.wearbridge.data.camera.CameraPreviewStreamerMain",
            cleanMac = "AA:BB:CC:DD:EE:FF",
            portraitCropCenterY = 0.475f,
            cameraPackages = listOf("com.android.camera", "bad;id", "android", "com.oplus.camera"),
            pluginPackage = "com.samsung.wearable.watchuniteplugin",
            sessionGeneration = 4L,
        )

        assertTrue(script.contains("pm grant com.android.shell android.permission.BLUETOOTH_CONNECT"))
        assertTrue(script.contains("appops set com.android.shell BLUETOOTH_CONNECT allow"))
        assertTrue(script.contains("exec runcon u:r:shell:s0 /system/bin/sh -c \"exec /system/bin/app_process"))
        assertFalse(script.contains("exec runcon u:r:shell:s0 /system/bin/app_process"))
        assertTrue(script.contains("/data/app/~~AbCd1234==/cn.com.nameidi.wearbridge-EfGh5678==/base.apk"))
        assertTrue(script.contains("--owner-uid=10321"))
        assertTrue(script.contains("--mac=AA:BB:CC:DD:EE:FF"))
        assertTrue(script.contains("--crop-center-y=0.4750"))
        assertTrue(script.contains("--camera-pkgs=com.android.camera,com.oplus.camera"))
        assertFalse(script.contains("bad;id"))
        assertTrue(script.contains("--plugin-pkg=com.samsung.wearable.watchuniteplugin"))
        assertTrue(script.contains("--session-gen=4"))
        assertTrue(script.contains("= \"2000\""))
    }

    @Test
    fun isTrustedDaemonUidAcceptsOnlyRootAndShell() {
        assertTrue(ProcessCameraPreviewStreamer.isTrustedDaemonUid(0))
        assertTrue(ProcessCameraPreviewStreamer.isTrustedDaemonUid(2000))
        assertFalse(ProcessCameraPreviewStreamer.isTrustedDaemonUid(-1))
        assertFalse(ProcessCameraPreviewStreamer.isTrustedDaemonUid(1000))
        assertFalse(ProcessCameraPreviewStreamer.isTrustedDaemonUid(10234))
    }
}
