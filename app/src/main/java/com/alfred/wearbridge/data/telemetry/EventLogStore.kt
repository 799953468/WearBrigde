package com.alfred.wearbridge.data.telemetry

import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.contract.SyncDirection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Structured sync event entry persisted in the companion app's private storage. */
data class EventRecord(
    val time: Long,
    val direction: SyncDirection,
    val kind: StatusKind?,
    val message: String,
)

/**
 * Persistent ring-buffer store for recent sync events.
 *
 * Preserves the legacy SharedPreferences file (`"events"`) and key (`"list"`) and reads old
 * `{"t": ..., "m": ...}` rows seamlessly alongside the new structured `d`/`k` fields.
 */
class EventLogStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _events = MutableStateFlow(load())
    val events: StateFlow<List<EventRecord>> = _events.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _events.value = load()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    @Synchronized
    fun add(
        message: String,
        direction: SyncDirection,
        kind: StatusKind? = null,
        time: Long = System.currentTimeMillis(),
    ) {
        val updated = ArrayList<EventRecord>(MAX_EVENTS)
        updated.add(EventRecord(time = time, direction = direction, kind = kind, message = message))
        val existing = load()
        for (item in existing) {
            if (updated.size >= MAX_EVENTS) break
            updated.add(item)
        }
        val array = JSONArray()
        for (record in updated) {
            array.put(
                JSONObject().apply {
                    put("t", record.time)
                    put("m", record.message)
                    put("d", record.direction.name)
                    if (record.kind != null) {
                        put("k", record.kind.name)
                    }
                },
            )
        }
        // commit synchronously: HyperOS may freeze the process right after BroadcastReceiver returns.
        prefs.edit().putString(KEY_LIST, array.toString()).commit()
        _events.value = updated
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_LIST).commit()
        _events.value = emptyList()
    }

    fun load(): List<EventRecord> = try {
        val raw = prefs.getString(KEY_LIST, "[]") ?: "[]"
        val json = JSONArray(raw)
        List(json.length()) { index ->
            val obj = json.getJSONObject(index)
            val time = obj.optLong("t", 0L)
            val message = obj.optString("m", "")
            val kind = StatusKind.fromName(obj.optString("k", "").ifBlank { null })
            val direction = SyncDirection.fromName(obj.optString("d", "").ifBlank { null })
                ?: kind?.let(SyncDirection::fromStatusKind)
                ?: SyncStatsAggregator.inferLegacyDirection(message)
            EventRecord(time = time, direction = direction, kind = kind, message = message)
        }
    } catch (_: Throwable) {
        emptyList()
    }

    companion object {
        private const val PREFS_NAME = "events"
        private const val KEY_LIST = "list"
        private const val MAX_EVENTS = 100
    }
}
