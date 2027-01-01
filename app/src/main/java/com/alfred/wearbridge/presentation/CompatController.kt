package com.alfred.wearbridge.presentation

import android.app.Application
import android.os.Build
import androidx.core.content.FileProvider
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.data.AppContainer
import com.alfred.wearbridge.data.compat.AppAdaptationUiState
import com.alfred.wearbridge.data.compat.CompatDiagnosticEnv
import com.alfred.wearbridge.data.compat.DiagnosticDumpBuilder
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.compat.PackageScanOutcome
import com.alfred.wearbridge.data.compat.TargetPackageLabels
import com.alfred.wearbridge.data.config.RemoteConfigPublisher
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.shell.ShellResult
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages hook compatibility scans, software adaptation evaluation, circuit-breaker resets,
 * per-unit overrides, LSPosed scope requests, and diagnostic report exports.
 */
internal class CompatController(
    private val appContext: Application,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val environmentState: StateFlow<EnvironmentState>,
    private val watchPluginUpdateState: StateFlow<WatchPluginUpdateState>,
    private val emitEffect: (AppUiEffect) -> Unit,
    private val runRootAction: (
        title: String,
        successMessage: String,
        onSuccess: () -> Unit,
        operation: () -> ShellResult,
    ) -> Unit,
) {
    private val compatRepository = container.compatRepository
    private val compatScanOrchestrator = container.compatScanOrchestrator
    private val configRepository = container.configRepository
    private val watchPluginRepository = container.watchPluginRepository
    private val systemGateway = container.systemGateway

    private val _adaptationState = MutableStateFlow<AppAdaptationUiState?>(null)
    val adaptationState: StateFlow<AppAdaptationUiState?> = _adaptationState.asStateFlow()

    private val _selectedAdaptationAppId = MutableStateFlow<String?>(null)
    val selectedAdaptationAppId: StateFlow<String?> = _selectedAdaptationAppId.asStateFlow()

    val hookCompatState: StateFlow<HookCompatUiState>
        get() = compatRepository.state

    private var adaptationEvalJob: Job? = null

    init {
        observeAdaptationTriggers()
        refreshAdaptationState()
    }

    fun inspectSupportedApp(appId: String) {
        _selectedAdaptationAppId.value = appId
    }

    fun dismissSupportedAppDetail() {
        _selectedAdaptationAppId.value = null
    }

    fun refreshAdaptationState() {
        adaptationEvalJob?.cancel()
        adaptationEvalJob = scope.launch {
            val evaluated = withContext(Dispatchers.IO) {
                val caps = container.deviceCapabilities.value
                val watchPlugin = watchPluginRepository.state.value
                val watchUpdate = watchPluginUpdateState.value
                val watchVersion = watchPlugin.appVersion.takeIf { it.isNotBlank() }
                    ?: watchUpdate.installedVersion
                val moduleActive = environmentState.value.report[CheckItem.MODULE] == true ||
                    ModuleStatus.isActive()
                compatRepository.evaluateAdaptations(
                    capabilities = caps,
                    watchPluginInstalledVersion = watchVersion,
                    watchPluginConnected = watchPlugin.connected,
                    watchPluginLatestVersion = watchUpdate.latestRelease?.version,
                    activeConfig = configRepository.currentSyncConfig(),
                    moduleActive = moduleActive,
                    watchPluginProtocolVersion = if (watchPlugin.connected) 2 else 0,
                    watchPluginCertVerified = watchPlugin.securityError == null,
                    watchPluginSecurityError = watchPlugin.securityError,
                )
            }
            _adaptationState.value = evaluated
        }
    }

    fun runCompatScanAll(force: Boolean) {
        scope.launch {
            val outcomes = withContext(Dispatchers.IO) {
                compatScanOrchestrator.refreshLspScope()
                compatScanOrchestrator.scanStalePackages(force = force)
            }
            val scanned = outcomes.values.count { it is PackageScanOutcome.Scanned }
            val upToDate = outcomes.values.count { it is PackageScanOutcome.UpToDate }
            val failed = outcomes.values.count { it is PackageScanOutcome.Failed }
            val msg = when {
                failed > 0 -> "兼容性扫描完成：更新 $scanned 项，缓存命中 $upToDate 项，$failed 项失败"
                scanned > 0 -> "兼容性扫描完成：已扫描 $scanned 个目标应用"
                upToDate > 0 -> "全部 $upToDate 个已安装应用缓存均为最新"
                else -> "未检测到已安装的作用域目标应用"
            }
            emitMessage(msg, isError = failed > 0)
        }
    }

    fun runCompatScanPackage(packageName: String, force: Boolean) {
        val label = TargetPackageLabels.displayName(packageName)
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                compatScanOrchestrator.scanPackage(packageName, force = force)
            }
            when (outcome) {
                is PackageScanOutcome.Scanned -> emitMessage("已重新扫描 $label")
                is PackageScanOutcome.UpToDate -> emitMessage("$label 缓存已是最新")
                PackageScanOutcome.NotInstalled -> emitMessage("$label 未安装", isError = true)
                is PackageScanOutcome.Failed -> emitMessage("扫描 $label 失败：${outcome.error}", isError = true)
            }
        }
    }

    fun resetUnitCircuitBreaker(packageName: String, unitId: String) {
        scope.launch {
            val nextGen = withContext(Dispatchers.IO) {
                compatRepository.resetCircuitBreaker(packageName, unitId)
            }
            emitMessage("已重置 $unitId 熔断状态（代次 #$nextGen），重启目标应用后重新生效")
        }
    }

    fun setUnitOverride(packageName: String, unitId: String, override: UnitOverride?) {
        scope.launch {
            withContext(Dispatchers.IO) {
                compatRepository.setUnitOverride(packageName, unitId, override)
            }
            val desc = when (override) {
                UnitOverride.FORCE_DISABLE -> "已强制禁用 $unitId"
                UnitOverride.FORCE_ENABLE -> "已为 $unitId 开启安全探测覆盖"
                null -> "已恢复 $unitId 自动兼容性策略"
            }
            emitMessage("$desc，重启目标应用后生效")
        }
    }

    fun requestLspScope(packageName: String) {
        val label = TargetPackageLabels.displayName(packageName)
        val service = RemoteConfigPublisher.currentService()
        if (service == null) {
            emitMessage("LSPosed 服务未绑定，请打开 LSPosed 管理器手动勾选 $label", isError = true)
            return
        }
        try {
            service.requestScope(
                listOf(packageName),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: List<String>) {
                        scope.launch(Dispatchers.IO) {
                            compatScanOrchestrator.refreshLspScope()
                        }
                        emitMessage("已将 $label 加入 LSPosed 作用域，重启目标应用生效")
                    }

                    override fun onScopeRequestFailed(message: String) {
                        val detail = message.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
                        emitMessage("请求 $label 作用域未通过$detail", isError = true)
                    }
                },
            )
        } catch (t: Throwable) {
            emitMessage("无法请求作用域：${t.message ?: t.javaClass.simpleName}", isError = true)
        }
    }

    fun restartTargetPackage(packageName: String) {
        val label = TargetPackageLabels.displayName(packageName)
        runRootAction(
            "重启 $label",
            "已停止 $label，下次拉起时将重新加载 Hook",
            {},
        ) { systemGateway.stopPackage(packageName) }
    }

    fun exportCompatDiagnostics(packageName: String?) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bundle = DiagnosticDumpBuilder.build(
                        env = buildDiagnosticEnv(),
                        state = compatRepository.state.value,
                        manifests = compatRepository.allManifests(),
                        filterPackageName = packageName,
                        adaptationState = _adaptationState.value,
                    )
                    val file = DiagnosticDumpBuilder.writeToCache(appContext.cacheDir, bundle)
                    val uri = FileProvider.getUriForFile(
                        appContext,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        file,
                    )
                    uri to bundle.fileName
                }
            }
            result.onSuccess { (uri, fileName) ->
                emitEffect(
                    AppUiEffect.ShareFile(
                        uri = uri,
                        mimeType = "application/json",
                        title = "导出诊断报告 ($fileName)",
                    ),
                )
            }.onFailure { err ->
                emitMessage("导出诊断报告失败：${err.message ?: err.javaClass.simpleName}", isError = true)
            }
        }
    }

    fun copyCompatDiagnosticsSummary(packageName: String?) {
        scope.launch {
            val bundle = withContext(Dispatchers.IO) {
                DiagnosticDumpBuilder.build(
                    env = buildDiagnosticEnv(),
                    state = compatRepository.state.value,
                    manifests = compatRepository.allManifests(),
                    filterPackageName = packageName,
                    adaptationState = _adaptationState.value,
                )
            }
            val label = packageName?.let { "${TargetPackageLabels.displayName(it)} 诊断摘要" } ?: "兼容性诊断摘要"
            emitEffect(AppUiEffect.CopyToClipboard(label = label, text = bundle.markdownSummary))
        }
    }

    private fun observeAdaptationTriggers() {
        scope.launch {
            combine(
                container.deviceCapabilities,
                container.packageMutationTick,
                compatRepository.state,
                configRepository.syncConfig,
                watchPluginRepository.state,
            ) { _, _, _, _, _ -> Unit }.collect {
                refreshAdaptationState()
            }
        }
        scope.launch {
            combine(
                watchPluginUpdateState,
                environmentState,
            ) { _, _ -> Unit }.collect {
                refreshAdaptationState()
            }
        }
    }

    private fun buildDiagnosticEnv(): CompatDiagnosticEnv = CompatDiagnosticEnv(
        moduleVersionName = BuildConfig.VERSION_NAME,
        moduleVersionCode = BuildConfig.VERSION_CODE,
        xposedApiVersion = ModuleStatus.apiVersion(),
        androidSdkInt = Build.VERSION.SDK_INT,
        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
        specRevision = WearBridgeHookCatalog.specRevision,
        romProfile = container.deviceCapabilities.value.profile,
    )

    private fun emitMessage(message: String, isError: Boolean = false) {
        emitEffect(AppUiEffect.ShowMessage(message = message, isError = isError))
    }
}
