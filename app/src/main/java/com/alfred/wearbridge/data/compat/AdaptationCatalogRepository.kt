package com.alfred.wearbridge.data.compat

import android.content.Context
import android.util.Log
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.compat.adaptation.AdaptationCatalog
import com.alfred.wearbridge.core.compat.adaptation.AdaptationCatalogCodec
import com.alfred.wearbridge.core.contract.PackageNames
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Loads and caches the built-in software adaptation baseline (`assets/compat/supported_apps_v1.json`)
 * and exposes an offline-first extension point ([applyRemoteOverlay]) for Phase 4 remote JSON
 * metadata overlays.
 */
class AdaptationCatalogRepository(
    private val baselineJsonProvider: () -> String?,
    private val overlayDir: File? = null,
    private val moduleVersionCode: Int = BuildConfig.VERSION_CODE,
) {
    private val lock = Any()
    private val baselineCatalog: AdaptationCatalog = loadBaseline()

    private val _catalog = MutableStateFlow(loadEffectiveCatalogLocked())
    val catalog: StateFlow<AdaptationCatalog> = _catalog.asStateFlow()

    fun currentCatalog(): AdaptationCatalog = _catalog.value

    /**
     * Validates and applies a remote JSON metadata overlay on top of the built-in baseline.
     *
     * Returns `true` if the overlay was accepted and merged; returns `false` (leaving the current
     * catalog intact) if the payload is malformed or incompatible with [moduleVersionCode].
     */
    fun applyRemoteOverlay(overlayJson: String): Boolean {
        if (overlayJson.isBlank()) return false
        val merged = AdaptationCatalogCodec.mergeOverlay(
            baseline = baselineCatalog,
            overlayJson = overlayJson,
            currentModuleVersionCode = moduleVersionCode,
        )
        if (merged == baselineCatalog && overlayJson.trim() != AdaptationCatalogCodec.encode(baselineCatalog)) {
            // Check whether overlay explicitly carried valid schema/module bounds.
            val accepted = isOverlayStructurallyValid(overlayJson)
            if (!accepted) return false
        }
        synchronized(lock) {
            persistOverlayLocked(overlayJson)
            _catalog.value = merged
        }
        return true
    }

    /** Clears any cached remote overlay and restores the built-in baseline catalog. */
    fun clearRemoteOverlay() {
        synchronized(lock) {
            try {
                overlayFile()?.delete()
            } catch (_: Throwable) {
            }
            _catalog.value = baselineCatalog
        }
    }

    private fun loadBaseline(): AdaptationCatalog {
        val raw = try {
            baselineJsonProvider()
        } catch (t: Throwable) {
            logWarn("failed to read built-in adaptation baseline asset", t)
            null
        } ?: return AdaptationCatalog.EMPTY
        return AdaptationCatalogCodec.decode(raw, currentModuleVersionCode = moduleVersionCode)
            ?: AdaptationCatalog.EMPTY
    }

    private fun loadEffectiveCatalogLocked(): AdaptationCatalog {
        val file = overlayFile() ?: return baselineCatalog
        if (!file.isFile) return baselineCatalog
        val raw = try {
            file.readText(StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            return baselineCatalog
        }
        return AdaptationCatalogCodec.mergeOverlay(
            baseline = baselineCatalog,
            overlayJson = raw,
            currentModuleVersionCode = moduleVersionCode,
        )
    }

    private fun isOverlayStructurallyValid(overlayJson: String): Boolean {
        val sentinel = baselineCatalog.copy(catalogVersion = "__overlay_probe__")
        val probed = AdaptationCatalogCodec.mergeOverlay(
            baseline = sentinel,
            overlayJson = overlayJson,
            currentModuleVersionCode = moduleVersionCode,
        )
        return probed.catalogVersion != "__overlay_probe__" || probed.apps != sentinel.apps
    }

    private fun persistOverlayLocked(overlayJson: String) {
        val dir = overlayDir ?: return
        try {
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, OVERLAY_FILE_NAME)
            val tmp = File(dir, "$OVERLAY_FILE_NAME.tmp")
            tmp.writeText(overlayJson, StandardCharsets.UTF_8)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            logWarn("failed to persist remote catalog overlay", t)
        }
    }

    private fun overlayFile(): File? = overlayDir?.let { File(it, OVERLAY_FILE_NAME) }

    private fun logWarn(msg: String, t: Throwable) {
        try {
            Log.w(PackageNames.LOG_TAG, "AdaptationCatalogRepository: $msg", t)
        } catch (_: Throwable) {
            // Pure-JVM unit tests have no Android Log stub.
        }
    }

    companion object {
        const val ASSET_PATH = "compat/supported_apps_v1.json"
        const val OVERLAY_FILE_NAME = "catalog_overlay.json"

        fun create(context: Context): AdaptationCatalogRepository {
            val appCtx = context.applicationContext
            return AdaptationCatalogRepository(
                baselineJsonProvider = {
                    appCtx.assets.open(ASSET_PATH).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                },
                overlayDir = File(appCtx.filesDir, "compat"),
                moduleVersionCode = BuildConfig.VERSION_CODE,
            )
        }
    }
}
