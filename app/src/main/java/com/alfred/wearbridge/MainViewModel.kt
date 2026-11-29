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
import com.alfred.wearbridge.data.SyncStatus
import com.alfred.wearbridge.data.SystemActions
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

    /** 失败的 Root 操作，用对话框展示输出。 */
    data class Failure(val title: String, val output: String)

    private val _report = MutableStateFlow(CheckReport())
    val report: StateFlow<CheckReport> = _report.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _config = MutableStateFlow(AppPrefs.syncConfig(app))
    val config: StateFlow<SyncConfig> = _config.asStateFlow()

    /** 正在执行的 Root 操作名，用于禁用按钮/显示进度。 */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _failure = MutableStateFlow<Failure?>(null)
    val failure: StateFlow<Failure?> = _failure.asStateFlow()

    private val _onboarded = MutableStateFlow(AppPrefs.isOnboarded(app))
    val onboarded: StateFlow<Boolean> = _onboarded.asStateFlow()

    private val _theme = MutableStateFlow(AppPrefs.theme(app))
    val theme: StateFlow<Int> = _theme.asStateFlow()

    val events: StateFlow<List<EventLog.Event>> = EventLog.observe(app)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventLog.load(app))

    val syncStatus: StateFlow<SyncStatus> = SyncStatus.observe(app)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncStatus.load(app))

    private val context get() = getApplication<Application>()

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

    /** 清空勿扰同步记录（保留插件 Hook 加载信息）。 */
    fun clearRecords() {
        EventLog.clear(context)
        SyncStatus.clearRecords(context)
    }

    fun dismissFailure() = _failure.update { null }

    /** 后台执行 Root 操作；成功弹 Toast，失败弹对话框，结束后刷新检查结果。 */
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

    /** 一键处理所有能用 Root 解决的项。 */
    fun fixAllWithRoot() = runRoot("一键授权", "已授予勿扰权限并加入电池白名单") {
        val dnd = SystemActions.grantDndAccess()
        val battery = SystemActions.applyBatteryWhitelist()
        RootShell.Output(if (dnd.ok && battery.ok) 0 else 1, listOf(dnd.text, battery.text).joinToString("\n").trim())
    }
}
