package com.alfred.wearbridge

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alfred.wearbridge.core.RootShell
import com.alfred.wearbridge.core.SyncConfig
import com.alfred.wearbridge.data.AppPrefs
import com.alfred.wearbridge.data.CheckReport
import com.alfred.wearbridge.data.EventLog
import com.alfred.wearbridge.data.SystemActions
import com.alfred.wearbridge.data.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {

    /** A failed Root operation whose output is shown in a dialog. */
    data class Failure(val title: String, val output: String)

    private val _report = MutableStateFlow(CheckReport())
    val report: StateFlow<CheckReport> = _report.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _config = MutableStateFlow(AppPrefs.syncConfig(app))
    val config: StateFlow<SyncConfig> = _config.asStateFlow()

    /** Name of the running Root operation, used to disable buttons/show progress. */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _failure = MutableStateFlow<Failure?>(null)
    val failure: StateFlow<Failure?> = _failure.asStateFlow()

    private val _onboarded = MutableStateFlow(AppPrefs.isOnboarded(app))
    val onboarded: StateFlow<Boolean> = _onboarded.asStateFlow()

    private val _theme = MutableStateFlow(AppPrefs.theme(app))
    val theme: StateFlow<Int> = _theme.asStateFlow()

    private val _update = MutableStateFlow<UpdateChecker.UpdateInfo?>(null)
    val update: StateFlow<UpdateChecker.UpdateInfo?> = _update.asStateFlow()

    private val _updateChecking = MutableStateFlow(false)
    val updateChecking: StateFlow<Boolean> = _updateChecking.asStateFlow()

    private val _updateStatus = MutableStateFlow<String?>(null)
    val updateStatus: StateFlow<String?> = _updateStatus.asStateFlow()

    val events: StateFlow<List<EventLog.Event>> = EventLog.observe(app)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventLog.load(app))

    private val context get() = getApplication<Application>()

    init {
        maybeCheckUpdate()
    }

    /** Auto-check at most twice a day; failures stay silent until the user asks manually. */
    private fun maybeCheckUpdate() {
        if (System.currentTimeMillis() - AppPrefs.lastUpdateCheck(context) < AUTO_CHECK_INTERVAL_MS) {
            return
        }
        checkUpdate(manual = false)
    }

    fun checkUpdate(manual: Boolean = false) {
        if (_updateChecking.value) return
        _updateChecking.value = true
        if (manual) _updateStatus.value = "正在检查…"
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { UpdateChecker.check() }
            _updateChecking.value = false
            AppPrefs.setLastUpdateCheck(context, System.currentTimeMillis())
            when (result) {
                is UpdateChecker.Result.Available -> {
                    _update.value = result.info
                    _updateStatus.value = null
                    if (manual) {
                        Toast.makeText(context, "发现新版本 ${result.info.tag}", Toast.LENGTH_SHORT).show()
                    }
                }

                UpdateChecker.Result.UpToDate -> {
                    _updateStatus.value = "已是最新版本"
                    if (manual) {
                        Toast.makeText(
                            context, "已是最新版本 ${BuildConfig.VERSION_NAME}", Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                is UpdateChecker.Result.Failed -> {
                    _updateStatus.value = "检查失败：${result.message}"
                    if (manual) {
                        Toast.makeText(context, _updateStatus.value, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun dismissUpdate() {
        _update.value = null
    }

    fun refresh() {
        if (_checking.value) return
        _checking.value = true
        viewModelScope.launch {
            _report.value = withContext(Dispatchers.IO) { CheckReport.collect(context) }
            _checking.value = false
        }
    }

    fun updateConfig(transform: (SyncConfig) -> SyncConfig) {
        val next = transform(_config.value)
        _config.value = next
        AppPrefs.saveSyncConfig(context, next)
    }

    fun setOnboarded(value: Boolean) {
        AppPrefs.setOnboarded(context, value)
        _onboarded.value = value
    }

    fun setTheme(value: Int) {
        AppPrefs.setTheme(context, value)
        _theme.value = value
    }

    fun dismissFailure() = _failure.update { null }

    /** Runs a background task returning text and shows its first line in a Toast. */
    fun runTask(title: String, op: () -> String) {
        if (_busy.value != null) return
        _busy.value = title
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching(op).getOrElse { "执行失败：${it.message ?: it}" }
            }
            _busy.value = null
            val summary = text.lineSequence().firstOrNull { it.isNotBlank() } ?: title
            Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
            refresh()
        }
    }

    /** Runs a Root operation in the background; Toast on success, dialog on failure, then refresh checks. */
    fun runRoot(
        title: String,
        successText: String = "$title：完成",
        onSuccess: () -> Unit = {},
        op: () -> RootShell.Output,
    ) {
        if (_busy.value != null) return
        _busy.value = title
        viewModelScope.launch {
            val out = withContext(Dispatchers.IO) { op() }
            _busy.value = null
            if (out.ok) {
                Toast.makeText(context, successText, Toast.LENGTH_SHORT).show()
                onSuccess()
            } else {
                _failure.value = Failure(title, out.text.ifBlank { "exit=${out.code}" })
            }
            refresh()
        }
    }

    /** Fixes all Root-resolvable items in one go. */
    fun fixAllWithRoot() = runRoot("一键授权", "已授予勿扰权限并加入电池白名单") {
        val dnd = SystemActions.grantDndAccess()
        val battery = SystemActions.applyBatteryWhitelist()
        RootShell.Output(if (dnd.ok && battery.ok) 0 else 1, listOf(dnd.text, battery.text).joinToString("\n").trim())
    }

    private companion object {
        const val AUTO_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L
    }
}
