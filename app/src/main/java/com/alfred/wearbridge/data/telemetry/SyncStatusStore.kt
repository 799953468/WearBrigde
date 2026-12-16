package com.alfred.wearbridge.data.telemetry

import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.contract.TriState
import com.alfred.wearbridge.core.dnd.DndApplyResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Live sync status reported by hooked processes and stored in companion app private preferences.
 * A timestamp of 0 indicates no signal has been observed yet.
 */
data class SyncStatus(
    val hookLoadedAt: Long = 0L,
    val pluginVersion: String? = null,
    val watchBedtime: Int = TriState.UNKNOWN,
    val watchDnd: Int = TriState.UNKNOWN,
    val watchStateAt: Long = 0L,
    val w2pAt: Long = 0L,
    val w2pSleeping: Boolean = false,
    val w2pResult: String? = null,
    val w2pViaApp: Boolean = false,
    val p2wAt: Long = 0L,
    val countDate: String = "",
    val w2pToday: Int = 0,
    val p2wToday: Int = 0,
) {
    val isToday: Boolean
        get() = countDate == LocalDate.now().toString()

    val w2pCount: Int
        get() = if (isToday) w2pToday else 0

    val p2wCount: Int
        get() = if (isToday) p2wToday else 0

    val todayTotalCount: Int
        get() = w2pCount + p2wCount

    val w2pResultEnum: DndApplyResult?
        get() = DndApplyResult.fromName(w2pResult)

    val watchBedtimeState: Boolean?
        get() = TriState.decode(watchBedtime)

    val watchDndState: Boolean?
        get() = TriState.decode(watchDnd)
}

/**
 * Reactive store for live [SyncStatus] and persistent 7-day directional [DailySyncBucket] counters.
 *
 * Keeps existing preference key names compatible with earlier versions.
 */
class SyncStatusStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _status = MutableStateFlow(loadStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _dailyBuckets = MutableStateFlow(loadBuckets())
    val dailyBuckets: StateFlow<Map<LocalDate, DailySyncBucket>> = _dailyBuckets.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _status.value = loadStatus()
        _dailyBuckets.value = loadBuckets()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    @Synchronized
    fun updateFromHook(
        kind: StatusKind,
        time: Long,
        version: String? = null,
        bedtime: Int = TriState.UNKNOWN,
        watchDnd: Int = TriState.UNKNOWN,
        sleeping: Boolean = false,
        result: String? = null,
        viaApp: Boolean = false,
    ) {
        val eventDate = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
        val editor = prefs.edit()
        when (kind) {
            StatusKind.HOOK_LOADED -> {
                editor.putLong(KEY_HOOK_AT, time)
                editor.putString(KEY_PLUGIN_VERSION, version)
            }
            StatusKind.WATCH_STATE -> {
                editor.putLong(KEY_WATCH_AT, time)
                editor.putInt(KEY_BEDTIME, bedtime)
                editor.putInt(KEY_WATCH_DND, watchDnd)
            }
            StatusKind.WATCH_TO_PHONE -> {
                editor.putLong(KEY_W2P_AT, time)
                editor.putBoolean(KEY_W2P_SLEEPING, sleeping)
                editor.putString(KEY_W2P_RESULT, result)
                editor.putBoolean(KEY_W2P_VIA_APP, viaApp)
                bumpCounters(editor, eventDate, SyncDirection.WATCH_TO_PHONE)
            }
            StatusKind.PHONE_TO_WATCH -> {
                editor.putLong(KEY_P2W_AT, time)
                bumpCounters(editor, eventDate, SyncDirection.PHONE_TO_WATCH)
            }
            StatusKind.ALARM_WATCH_TO_PHONE -> {
                bumpCounters(editor, eventDate, SyncDirection.WATCH_TO_PHONE)
            }
            StatusKind.ALARM_PHONE_TO_WATCH -> {
                bumpCounters(editor, eventDate, SyncDirection.PHONE_TO_WATCH)
            }
        }
        // commit synchronously so background receiver updates survive immediate process freeze.
        editor.commit()
        _status.value = loadStatus()
        _dailyBuckets.value = loadBuckets()
    }

    /**
     * Records the outcome when the companion app performs the fallback DND toggle.
     * Intentionally does not double-increment daily counters because the plugin's `NO_ACCESS`
     * broadcast already counted the transition.
     */
    @Synchronized
    fun updateFallback(sleeping: Boolean, result: DndApplyResult) {
        prefs.edit()
            .putLong(KEY_W2P_AT, System.currentTimeMillis())
            .putBoolean(KEY_W2P_SLEEPING, sleeping)
            .putString(KEY_W2P_RESULT, result.name)
            .putBoolean(KEY_W2P_VIA_APP, true)
            .commit()
        _status.value = loadStatus()
    }

    /** Clears sync transition history and 7-day counters while preserving hook & watch state. */
    @Synchronized
    fun clearRecords() {
        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key !in PRESERVED_KEYS) {
                editor.remove(key)
            }
        }
        editor.commit()
        _status.value = loadStatus()
        _dailyBuckets.value = emptyMap()
    }

    private fun bumpCounters(
        editor: SharedPreferences.Editor,
        date: LocalDate,
        direction: SyncDirection,
    ) {
        val dateIso = date.toString()
        val storedDate = prefs.getString(KEY_COUNT_DATE, "") ?: ""
        val currentW2p = if (storedDate == dateIso) prefs.getInt(KEY_W2P_TODAY, 0) else 0
        val currentP2w = if (storedDate == dateIso) prefs.getInt(KEY_P2W_TODAY, 0) else 0

        editor.putString(KEY_COUNT_DATE, dateIso)
        when (direction) {
            SyncDirection.WATCH_TO_PHONE -> {
                editor.putInt(KEY_W2P_TODAY, currentW2p + 1)
                editor.putInt(KEY_P2W_TODAY, currentP2w)
            }
            SyncDirection.PHONE_TO_WATCH -> {
                editor.putInt(KEY_W2P_TODAY, currentW2p)
                editor.putInt(KEY_P2W_TODAY, currentP2w + 1)
            }
            SyncDirection.SYSTEM -> Unit
        }

        val updatedBuckets = SyncStatsAggregator.increment(loadBuckets(), date, direction)
        editor.putString(KEY_DAILY_BUCKETS, SyncStatsAggregator.encodeBuckets(updatedBuckets))
    }

    private fun loadStatus(): SyncStatus = SyncStatus(
        hookLoadedAt = prefs.getLong(KEY_HOOK_AT, 0L),
        pluginVersion = prefs.getString(KEY_PLUGIN_VERSION, null),
        watchBedtime = prefs.getInt(KEY_BEDTIME, TriState.UNKNOWN),
        watchDnd = prefs.getInt(KEY_WATCH_DND, TriState.UNKNOWN),
        watchStateAt = prefs.getLong(KEY_WATCH_AT, 0L),
        w2pAt = prefs.getLong(KEY_W2P_AT, 0L),
        w2pSleeping = prefs.getBoolean(KEY_W2P_SLEEPING, false),
        w2pResult = prefs.getString(KEY_W2P_RESULT, null),
        w2pViaApp = prefs.getBoolean(KEY_W2P_VIA_APP, false),
        p2wAt = prefs.getLong(KEY_P2W_AT, 0L),
        countDate = prefs.getString(KEY_COUNT_DATE, "") ?: "",
        w2pToday = prefs.getInt(KEY_W2P_TODAY, 0),
        p2wToday = prefs.getInt(KEY_P2W_TODAY, 0),
    )

    private fun loadBuckets(): Map<LocalDate, DailySyncBucket> =
        SyncStatsAggregator.decodeBuckets(prefs.getString(KEY_DAILY_BUCKETS, null))

    companion object {
        private const val PREFS_NAME = "sync_status"

        private const val KEY_HOOK_AT = "hook_at"
        private const val KEY_PLUGIN_VERSION = "plugin_version"
        private const val KEY_BEDTIME = "bedtime"
        private const val KEY_WATCH_DND = "watch_dnd"
        private const val KEY_WATCH_AT = "watch_at"
        private const val KEY_W2P_AT = "w2p_at"
        private const val KEY_W2P_SLEEPING = "w2p_sleeping"
        private const val KEY_W2P_RESULT = "w2p_result"
        private const val KEY_W2P_VIA_APP = "w2p_via_app"
        private const val KEY_P2W_AT = "p2w_at"
        private const val KEY_COUNT_DATE = "count_date"
        private const val KEY_W2P_TODAY = "w2p_today"
        private const val KEY_P2W_TODAY = "p2w_today"
        private const val KEY_DAILY_BUCKETS = "daily_buckets"

        private val PRESERVED_KEYS = setOf(
            KEY_HOOK_AT,
            KEY_PLUGIN_VERSION,
            KEY_BEDTIME,
            KEY_WATCH_DND,
            KEY_WATCH_AT,
        )
    }
}
