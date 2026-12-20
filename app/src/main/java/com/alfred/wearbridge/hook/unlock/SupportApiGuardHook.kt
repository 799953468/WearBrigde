package com.alfred.wearbridge.hook.unlock

import com.alfred.wearbridge.core.compat.CircuitBreakerEngine
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.hook.compat.ManagedHookModule
import com.alfred.wearbridge.hook.compat.ResolvedHookContext
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared `EARLY_PACKAGE_READY` safety guard hoisted from `WearableDeviceHook` (Guard 7 + Guard 17
 * camera foldable checks) so both `WearableDeviceHook` and `WatchCameraControllerHook` can rely on
 * SEM-safe `SupportApi.initialize()` without phase inversion or double-hooking.
 */
internal object SupportApiGuardHook {
    private const val SUPPORT_API =
        "com.samsung.android.companionapps.cameracontroller.event.SupportApi"
    private const val PROVIDER_SERVICE_IMPL =
        "com.samsung.android.companionapps.cameracontroller.connections.ProviderServiceImpl"
    private const val SERVICE_CONNECTION =
        "com.samsung.android.companionapps.cameracontroller.datalayer.ServiceConnection"

    private val supportApiGuarded = AtomicBoolean(false)
    private val foldableGuarded = AtomicBoolean(false)

    /** True once `SupportApi.initialize()` has been guarded by this early unit in the current process. */
    val isSupportApiGuarded: Boolean
        get() = supportApiGuarded.get()

    /** True once camera foldable checks have been guarded by this early unit in the current process. */
    val isCameraFoldableGuarded: Boolean
        get() = foldableGuarded.get()

    private fun isGuardActive(): Boolean {
        val cfg = HookConfig.current()
        return cfg.wearableDeviceUnlock || cfg.cameraControllerEnabled
    }

    val managedModule: ManagedHookModule = object : ManagedHookModule {
        override val unitId: String = WearBridgeHookCatalog.UNIT_PLUGIN_GUARD_SUPPORT_API

        override fun install(context: ResolvedHookContext) {
            val cl = context.target.classLoader

            val initMethod = context.optionalMethod("support_api_initialize")
                ?: (if (context.usingFallback) {
                    Reflect.loadClassOrNull(SUPPORT_API, cl)?.let { cls ->
                        runOrNull { Reflect.findMethodExact(cls, "initialize") }
                    }
                } else {
                    null
                })
                ?: throw NoSuchMethodException("SupportApi.initialize() not resolved")

            context.hookExecutable(
                pointId = "support_api_initialize",
                origin = initMethod,
                onBefore = {
                    if (isGuardActive()) {
                        CircuitBreakerEngine.BeforeResult.ShortCircuit(null)
                    } else {
                        CircuitBreakerEngine.BeforeResult.Proceed
                    }
                },
            )
            supportApiGuarded.set(true)
            HookLog.i("shared guard: SupportApi.initialize guarded (early)")

            var foldableHooked = 0
            val foldableSpecs = listOf(
                Triple("provider_foldable_flip", PROVIDER_SERVICE_IMPL, "isFoldableTypeFlipDevice"),
                Triple("provider_foldable_fold", PROVIDER_SERVICE_IMPL, "isFoldableTypeFoldDevice"),
                Triple("service_conn_foldable_flip", SERVICE_CONNECTION, "isFoldableTypeFlipDevice"),
            )
            for ((pointId, clsName, methodName) in foldableSpecs) {
                val method = context.optionalMethod(pointId)
                    ?: (if (context.usingFallback) {
                        Reflect.loadClassOrNull(clsName, cl)?.let { cls ->
                            Reflect.findMatchingMethod(cls) {
                                it.name == methodName && Reflect.isBooleanType(it.returnType)
                            }
                        }
                    } else {
                        null
                    })
                    ?: continue
                context.hookExecutable(
                    pointId = pointId,
                    origin = method,
                    onBefore = {
                        if (isGuardActive()) {
                            CircuitBreakerEngine.BeforeResult.ShortCircuit(false)
                        } else {
                            CircuitBreakerEngine.BeforeResult.Proceed
                        }
                    },
                )
                foldableHooked++
            }
            if (foldableHooked > 0) {
                foldableGuarded.set(true)
                HookLog.i("shared guard: camera foldable checks pinned false ($foldableHooked/3)")
            }
        }
    }
}
