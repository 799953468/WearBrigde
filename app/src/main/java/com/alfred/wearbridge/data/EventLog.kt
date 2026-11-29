package com.alfred.wearbridge.data

import android.content.Context
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.json.JSONArray
import org.json.JSONObject

/** Recent sync events (reported by Hook processes, stored in the module app's private directory). */
object EventLog {
    private const val PREFS = "events"
    private const val KEY = "list"
    private const val MAX = 30

    data class Event(val time: Long, val message: String)

    @Synchronized
    fun add(context: Context, message: String, time: Long = System.currentTimeMillis()) {
        val list = load(context).toMutableList()
        list.add(0, Event(time, message))
        val json = JSONArray()
        list.take(MAX).forEach { json.put(JSONObject().put("t", it.time).put("m", it.message)) }
        // commit: the process may be frozen immediately after the receiver returns
        prefs(context).edit().putString(KEY, json.toString()).commit()
    }

    fun load(context: Context): List<Event> = runCatching {
        val json = JSONArray(prefs(context).getString(KEY, "[]"))
        List(json.length()) { i -> json.getJSONObject(i).let { Event(it.getLong("t"), it.getString("m")) } }
    }.getOrDefault(emptyList())

    fun clear(context: Context) = prefs(context).edit().remove(KEY).apply()

    fun observe(context: Context): Flow<List<Event>> = callbackFlow {
        val p = prefs(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            trySend(load(context))
        }
        trySend(load(context))
        p.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { p.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
