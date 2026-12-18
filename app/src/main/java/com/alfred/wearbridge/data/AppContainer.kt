package com.alfred.wearbridge.data

import android.content.Context
import com.alfred.wearbridge.data.config.ConfigRepository
import com.alfred.wearbridge.data.environment.EnvironmentRepository
import com.alfred.wearbridge.data.health.HealthBridgeRepository
import com.alfred.wearbridge.data.health.HealthSyncScheduler
import com.alfred.wearbridge.data.keepalive.KeepAliveRepository
import com.alfred.wearbridge.data.keepalive.KeepAliveScheduler
import com.alfred.wearbridge.data.shell.RootShell
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.SystemGateway
import com.alfred.wearbridge.data.telemetry.BridgeEventProcessor
import com.alfred.wearbridge.data.telemetry.EventLogStore
import com.alfred.wearbridge.data.telemetry.SyncStatusStore
import com.alfred.wearbridge.data.update.UpdateRepository

/**
 * Lightweight manual dependency container owned by `WearBridgeApp`.
 *
 * Keeps all companion-app repositories and gateways as singletons without reflection or DI codegen.
 */
class AppContainer(
    context: Context,
    val shell: ShellExecutor = RootShell,
) {
    private val appContext = context.applicationContext

    val systemGateway: SystemGateway = SystemGateway(appContext, shell)
    val configRepository: ConfigRepository = ConfigRepository(appContext)
    val eventLogStore: EventLogStore = EventLogStore(appContext)
    val syncStatusStore: SyncStatusStore = SyncStatusStore(appContext)
    val healthSyncScheduler: HealthSyncScheduler = HealthSyncScheduler(appContext)
    val bridgeEventProcessor: BridgeEventProcessor = BridgeEventProcessor(
        configRepository = configRepository,
        syncStatusStore = syncStatusStore,
        eventLogStore = eventLogStore,
        healthSyncScheduler = healthSyncScheduler,
    )
    val environmentRepository: EnvironmentRepository = EnvironmentRepository(
        context = appContext,
        gateway = systemGateway,
    )
    val healthBridgeRepository: HealthBridgeRepository = HealthBridgeRepository(
        context = appContext,
        shell = shell,
        configRepository = configRepository,
        eventLogStore = eventLogStore,
    )
    val keepAliveRepository: KeepAliveRepository = KeepAliveRepository(
        context = appContext,
        shell = shell,
        eventLogStore = eventLogStore,
    )
    val keepAliveScheduler: KeepAliveScheduler = KeepAliveScheduler(appContext)
    val updateRepository: UpdateRepository = UpdateRepository(configRepository)
}
