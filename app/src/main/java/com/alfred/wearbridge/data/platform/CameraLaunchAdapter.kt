package com.alfred.wearbridge.data.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.MediaStore
import com.alfred.wearbridge.core.camera.LiteMirroringProtocol
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.DeviceCapabilities

/**
 * Abstraction for launching the phone's camera app, querying freshly captured MediaStore
 * thumbnails, and calibrating viewfinder square crop geometry across OEM ROMs.
 */
interface CameraLaunchAdapter {
    val id: String
    val targetPackage: String?
    val mediaStorePathPrefix: String
    val portraitCropCenterY: Float

    fun buildLaunchIntents(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean = false,
    ): List<Intent>

    fun buildRootLaunchCommands(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean = false,
    ): List<String>
}

/** Xiaomi Camera (`com.android.camera`) adapter preserving full Xiaomi-specific launch fallback and crop calibration. */
object XiaomiCameraAdapter : CameraLaunchAdapter {
    private const val XIAOMI_CAMERA_CLASS = "com.android.camera.Camera"

    override val id: String = DeviceCapabilities.PROVIDER_XIAOMI_CAMERA
    override val targetPackage: String = PackageNames.CAMERA
    override val mediaStorePathPrefix: String = "DCIM/Camera%"
    override val portraitCropCenterY: Float =
        LiteMirroringProtocol.ViewfinderCropPolicy.DEFAULT_PORTRAIT_CENTER_FROM_TOP

    override fun buildLaunchIntents(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<Intent> {
        val isVideo = mode.equals("Video", ignoreCase = true)
        return buildActions(mode, secureLockscreen).map { action ->
            Intent(action).apply {
                // HyperOS MiuiCamera declares BOTH `.Camera` and `.AssistantCamera` for
                // STILL_IMAGE_CAMERA_SECURE, so pinning only the package opens ResolverActivity.
                if (!isVideo && action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE) {
                    setClassName(PackageNames.CAMERA, XIAOMI_CAMERA_CLASS)
                } else {
                    setPackage(PackageNames.CAMERA)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("android.intent.extras.CAMERA_FACING", if (frontLens) 1 else 0)
                putExtra("android.intent.extra.USE_FRONT_CAMERA", frontLens)
            }
        }
    }

    override fun buildRootLaunchCommands(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<String> {
        val isVideo = mode.equals("Video", ignoreCase = true)
        val facing = if (frontLens) 1 else 0
        val useFront = if (frontLens) "true" else "false"
        if (!isVideo && secureLockscreen) {
            return listOf(
                "am start -a ${MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE} " +
                    "-n ${MediaBridgeContract.XIAOMI_CAMERA_ACTIVITY} " +
                    "--ei android.intent.extras.CAMERA_FACING $facing " +
                    "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
                "am start -a ${MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA} -p ${PackageNames.CAMERA} " +
                    "--ei android.intent.extras.CAMERA_FACING $facing " +
                    "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
                "am start -n ${MediaBridgeContract.XIAOMI_CAMERA_ACTIVITY}",
            )
        }
        val action = primaryRootAction(mode, secureLockscreen = false)
        return listOf(
            "am start -a $action -p ${PackageNames.CAMERA} " +
                "--ei android.intent.extras.CAMERA_FACING $facing " +
                "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
            "am start -n ${MediaBridgeContract.XIAOMI_CAMERA_ACTIVITY}",
        )
    }
}

/**
 * ColorOS / OxygenOS / realme UI Camera (`com.oplus.camera`) adapter.
 *
 * Uses `DCIM/Camera%` for fresh MediaStore thumbnails and pairs explicit package launch intents
 * with implicit fallback so secure lockscreen and standard photo/video launches remain reliable.
 */
object ColorOsCameraAdapter : CameraLaunchAdapter {
    override val id: String = DeviceCapabilities.PROVIDER_COLOROS_CAMERA
    override val targetPackage: String = PackageNames.COLOROS_CAMERA
    override val mediaStorePathPrefix: String = "DCIM/Camera%"
    override val portraitCropCenterY: Float = DEFAULT_COLOROS_PORTRAIT_CENTER_FROM_TOP

    override fun buildLaunchIntents(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<Intent> {
        val actions = buildActions(mode, secureLockscreen)
        val intents = ArrayList<Intent>(actions.size * 2)
        for (action in actions) {
            intents.add(createExplicitCameraIntent(action, frontLens, PackageNames.COLOROS_CAMERA))
        }
        for (action in actions) {
            intents.add(createExplicitCameraIntent(action, frontLens, null))
        }
        return intents
    }

    override fun buildRootLaunchCommands(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<String> {
        val action = primaryRootAction(mode, secureLockscreen)
        val facing = if (frontLens) 1 else 0
        val useFront = if (frontLens) "true" else "false"
        return listOf(
            "am start -a $action -p ${PackageNames.COLOROS_CAMERA} " +
                "--ei android.intent.extras.CAMERA_FACING $facing " +
                "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
            "am start -a $action " +
                "--ei android.intent.extras.CAMERA_FACING $facing " +
                "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
        )
    }

    const val DEFAULT_COLOROS_PORTRAIT_CENTER_FROM_TOP: Float = 0.50f
}

/**
 * Pixel / Google Camera (`com.google.android.GoogleCamera`) adapter.
 *
 * Scopes thumbnail lookups to `DCIM/Camera%` and supports front/rear lens extras with implicit
 * MediaStore intent fallback.
 */
object GoogleCameraAdapter : CameraLaunchAdapter {
    override val id: String = DeviceCapabilities.PROVIDER_GOOGLE_CAMERA
    override val targetPackage: String = PackageNames.GOOGLE_CAMERA
    override val mediaStorePathPrefix: String = "DCIM/Camera%"
    override val portraitCropCenterY: Float = DEFAULT_GOOGLE_PORTRAIT_CENTER_FROM_TOP

    override fun buildLaunchIntents(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<Intent> {
        val actions = buildActions(mode, secureLockscreen)
        val intents = ArrayList<Intent>(actions.size * 2)
        for (action in actions) {
            intents.add(createExplicitCameraIntent(action, frontLens, PackageNames.GOOGLE_CAMERA))
        }
        for (action in actions) {
            intents.add(createExplicitCameraIntent(action, frontLens, null))
        }
        return intents
    }

    override fun buildRootLaunchCommands(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<String> {
        val action = primaryRootAction(mode, secureLockscreen)
        val facing = if (frontLens) 1 else 0
        val useFront = if (frontLens) "true" else "false"
        return listOf(
            "am start -a $action -p ${PackageNames.GOOGLE_CAMERA} " +
                "--ei android.intent.extras.CAMERA_FACING $facing " +
                "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
            "am start -a $action " +
                "--ei android.intent.extras.CAMERA_FACING $facing " +
                "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
        )
    }

    const val DEFAULT_GOOGLE_PORTRAIT_CENTER_FROM_TOP: Float = 0.50f
}

private fun createExplicitCameraIntent(
    action: String,
    frontLens: Boolean,
    packageName: String?,
): Intent {
    return Intent(action).apply {
        if (packageName != null) {
            setPackage(packageName)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        putExtra("android.intent.extras.CAMERA_FACING", if (frontLens) 1 else 0)
        putExtra("android.intent.extra.USE_FRONT_CAMERA", frontLens)
    }
}

/**
 * Universal Android 14+ system camera adapter.
 *
 * Launches the user's default camera app via standard `MediaStore` camera intents (optionally
 * pinning the resolved default package when available, then falling back to an implicit intent
 * without `-p`), queries `DCIM/%` for newly captured photos, and centers the 1:1 viewfinder crop
 * cleanly for non-Xiaomi camera UIs.
 */
class DefaultSystemCameraAdapter(
    resolvedPackage: String? = null,
) : CameraLaunchAdapter {
    override val id: String = DeviceCapabilities.PROVIDER_DEFAULT_CAMERA
    override val targetPackage: String? = resolvedPackage?.trim()?.takeIf { SAFE_PACKAGE_REGEX.matches(it) }
    override val mediaStorePathPrefix: String = "DCIM/%"
    override val portraitCropCenterY: Float = DEFAULT_GENERIC_PORTRAIT_CENTER_FROM_TOP

    override fun buildLaunchIntents(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<Intent> {
        val actions = buildActions(mode, secureLockscreen)
        val intents = ArrayList<Intent>(actions.size * 2)
        val pkg = targetPackage
        if (pkg != null) {
            for (action in actions) {
                intents.add(createCameraIntent(action, frontLens, pkg))
            }
        }
        for (action in actions) {
            intents.add(createCameraIntent(action, frontLens, explicitPackage = null))
        }
        return intents
    }

    override fun buildRootLaunchCommands(
        mode: String,
        frontLens: Boolean,
        secureLockscreen: Boolean,
    ): List<String> {
        val actions = buildActions(mode, secureLockscreen)
        val facing = if (frontLens) 1 else 0
        val useFront = if (frontLens) "true" else "false"
        val commands = ArrayList<String>(actions.size * 2)
        val pkg = targetPackage
        for (action in actions) {
            if (pkg != null) {
                commands.add(
                    "am start -a $action -p $pkg " +
                        "--ei android.intent.extras.CAMERA_FACING $facing " +
                        "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
                )
            }
            commands.add(
                "am start -a $action " +
                    "--ei android.intent.extras.CAMERA_FACING $facing " +
                    "--ez android.intent.extra.USE_FRONT_CAMERA $useFront",
            )
        }
        return commands
    }

    private fun createCameraIntent(
        action: String,
        frontLens: Boolean,
        explicitPackage: String?,
    ): Intent = Intent(action).apply {
        if (explicitPackage != null) {
            setPackage(explicitPackage)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        putExtra("android.intent.extras.CAMERA_FACING", if (frontLens) 1 else 0)
        putExtra("android.intent.extra.USE_FRONT_CAMERA", frontLens)
    }

    companion object {
        const val DEFAULT_GENERIC_PORTRAIT_CENTER_FROM_TOP: Float = 0.50f
        private val SAFE_PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")
    }
}

/** Resolves the best [CameraLaunchAdapter] for the current [DeviceCapabilities]. */
object CameraAdapterRegistry {

    fun resolve(
        capabilities: DeviceCapabilities,
        context: Context? = null,
    ): CameraLaunchAdapter {
        when (capabilities.providerOf(CapabilityId.CAMERA_CONTROLLER)) {
            DeviceCapabilities.PROVIDER_XIAOMI_CAMERA -> {
                return XiaomiCameraAdapter
            }

            DeviceCapabilities.PROVIDER_COLOROS_CAMERA -> {
                return ColorOsCameraAdapter
            }

            DeviceCapabilities.PROVIDER_GOOGLE_CAMERA -> {
                return GoogleCameraAdapter
            }
        }
        val pkg = capabilities.hostPackageOf(CapabilityId.CAMERA_CONTROLLER)
            ?: context?.let(::resolveDefaultCameraPackage)
        return DefaultSystemCameraAdapter(resolvedPackage = pkg)
    }

    private fun resolveDefaultCameraPackage(context: Context): String? = try {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo
            ?.packageName
            ?.takeIf { it.isNotBlank() && it != "android" }
    } catch (_: Throwable) {
        null
    }
}

private fun buildActions(mode: String, secureLockscreen: Boolean): List<String> {
    val isVideo = mode.equals("Video", ignoreCase = true)
    return if (!isVideo && secureLockscreen) {
        listOf(
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE,
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA,
        )
    } else {
        listOf(
            if (isVideo) {
                MediaStore.INTENT_ACTION_VIDEO_CAMERA
            } else {
                MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
            },
        )
    }
}

private fun primaryRootAction(mode: String, secureLockscreen: Boolean): String = when {
    mode.equals("Video", ignoreCase = true) -> MediaStore.INTENT_ACTION_VIDEO_CAMERA
    secureLockscreen -> MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE
    else -> MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
}
