package com.alfred.wearbridge.data.live

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import com.alfred.wearbridge.core.live.LiveBridgeCapability
import com.alfred.wearbridge.core.live.LiveUpdateCategory
import com.alfred.wearbridge.core.live.LiveUpdatePayload
import com.alfred.wearbridge.core.live.LiveUpdatesSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reactive persistent store tracking HyperOS Focus / Live Updates bridging state:
 * active bridged card count, last bridged app/title/category/timestamp, listener permission &
 * connection state, and watch-side Now Bar / Live Updates bridge capability.
 */
class LiveUpdatesStore(
    context: Context? = null,
    prefsOverride: SharedPreferences? = null,
) {
    private val appContext: Context? = context?.applicationContext
    private val prefs: SharedPreferences = prefsOverride
        ?: requireNotNull(appContext) { "Either context or prefsOverride must be provided" }
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _snapshot = MutableStateFlow(load())
    val snapshot: StateFlow<LiveUpdatesSnapshot> = _snapshot.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _snapshot.value = load()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun current(): LiveUpdatesSnapshot = _snapshot.value

    /** Re-checks `Settings.Secure.ENABLED_NOTIFICATION_LISTENERS` and updates the snapshot. */
    @Synchronized
    fun refreshListenerPermission(): Boolean {
        val ctx = appContext ?: return current().listenerGranted
        val granted = isNotificationListenerEnabled(ctx)
        val prev = current()
        val nextCapability = when {
            !granted -> LiveBridgeCapability.LISTENER_NOT_GRANTED
            prev.capability == LiveBridgeCapability.LISTENER_NOT_GRANTED -> LiveBridgeCapability.UNKNOWN
            else -> prev.capability
        }
        val next = prev.copy(
            listenerGranted = granted,
            listenerConnected = if (granted) prev.listenerConnected else false,
            activeCount = if (granted) prev.activeCount else 0,
            activeKeys = if (granted) prev.activeKeys else emptyList(),
            capability = nextCapability,
        )
        save(next)
        return granted
    }

    @Synchronized
    fun updateListenerConnected(connected: Boolean) {
        val granted = appContext?.let { isNotificationListenerEnabled(it) } ?: connected
        val prev = current()
        val next = prev.copy(
            listenerGranted = granted,
            listenerConnected = connected,
            activeCount = if (connected) prev.activeCount else 0,
            activeKeys = if (connected) prev.activeKeys else emptyList(),
            capability = when {
                !granted -> LiveBridgeCapability.LISTENER_NOT_GRANTED
                connected && prev.capability == LiveBridgeCapability.LISTENER_NOT_GRANTED ->
                    LiveBridgeCapability.UNKNOWN
                else -> prev.capability
            },
        )
        save(next)
    }

    @Synchronized
    fun recordBridgedPush(payload: LiveUpdatePayload, activeKeys: List<String>) {
        val prev = current()
        val next = prev.copy(
            listenerGranted = true,
            activeCount = activeKeys.size,
            activeKeys = activeKeys,
            lastBridgedPackage = payload.sourcePackage,
            lastBridgedTitle = payload.title,
            lastBridgedText = payload.text.takeIf { it.isNotBlank() },
            lastBridgedCategory = payload.category,
            lastBridgedAtMs = payload.updatedAtMs,
        )
        save(next)
    }

    @Synchronized
    fun recordBridgedRemoval(activeKeys: List<String>) {
        val prev = current()
        save(
            prev.copy(
                activeCount = activeKeys.size,
                activeKeys = activeKeys,
            ),
        )
    }

    @Synchronized
    fun updateCapability(
        capability: LiveBridgeCapability,
        nodeId: String? = null,
        detail: String? = null,
    ) {
        val prev = current()
        val next = prev.copy(
            capability = capability,
            connectedWatchNodeId = nodeId?.takeIf { it.isNotBlank() } ?: prev.connectedWatchNodeId,
            lastStatusDetail = detail?.takeIf { it.isNotBlank() } ?: prev.lastStatusDetail,
        )
        save(next)
    }

    @Synchronized
    fun save(next: LiveUpdatesSnapshot) {
        prefs.edit()
            .putBoolean(KEY_LISTENER_GRANTED, next.listenerGranted)
            .putBoolean(KEY_LISTENER_CONNECTED, next.listenerConnected)
            .putInt(KEY_ACTIVE_COUNT, next.activeCount)
            .putString(KEY_ACTIVE_KEYS, next.activeKeys.joinToString(KEY_DELIMITER))
            .putString(KEY_LAST_PACKAGE, next.lastBridgedPackage)
            .putString(KEY_LAST_TITLE, next.lastBridgedTitle)
            .putString(KEY_LAST_TEXT, next.lastBridgedText)
            .putString(KEY_LAST_CATEGORY, next.lastBridgedCategory?.name)
            .putLong(KEY_LAST_AT_MS, next.lastBridgedAtMs)
            .putString(KEY_CAPABILITY, next.capability.name)
            .putString(KEY_NODE_ID, next.connectedWatchNodeId)
            .putString(KEY_DETAIL, next.lastStatusDetail)
            .commit()
        _snapshot.value = next
    }

    private fun load(): LiveUpdatesSnapshot {
        val keysRaw = prefs.getString(KEY_ACTIVE_KEYS, "").orEmpty()
        val keys = if (keysRaw.isBlank()) emptyList() else keysRaw.split(KEY_DELIMITER).filter { it.isNotBlank() }
        val granted = appContext?.let { isNotificationListenerEnabled(it) }
            ?: prefs.getBoolean(KEY_LISTENER_GRANTED, false)
        val storedCapability = LiveBridgeCapability.fromName(prefs.getString(KEY_CAPABILITY, null))
        val effectiveCapability = if (!granted && storedCapability == LiveBridgeCapability.UNKNOWN) {
            LiveBridgeCapability.LISTENER_NOT_GRANTED
        } else {
            storedCapability
        }
        return LiveUpdatesSnapshot(
            listenerGranted = granted,
            listenerConnected = prefs.getBoolean(KEY_LISTENER_CONNECTED, false),
            activeCount = prefs.getInt(KEY_ACTIVE_COUNT, keys.size).coerceAtLeast(0),
            activeKeys = keys,
            lastBridgedPackage = prefs.getString(KEY_LAST_PACKAGE, null),
            lastBridgedTitle = prefs.getString(KEY_LAST_TITLE, null),
            lastBridgedText = prefs.getString(KEY_LAST_TEXT, null),
            lastBridgedCategory = LiveUpdateCategory.fromName(prefs.getString(KEY_LAST_CATEGORY, null)),
            lastBridgedAtMs = prefs.getLong(KEY_LAST_AT_MS, 0L),
            capability = effectiveCapability,
            connectedWatchNodeId = prefs.getString(KEY_NODE_ID, null),
            lastStatusDetail = prefs.getString(KEY_DETAIL, null),
        )
    }

    companion object {
        private const val PREFS_NAME = "live_updates_bridge"
        private const val KEY_DELIMITER = "\u001F"
        private const val KEY_LISTENER_GRANTED = "listener_granted"
        private const val KEY_LISTENER_CONNECTED = "listener_connected"
        private const val KEY_ACTIVE_COUNT = "active_count"
        private const val KEY_ACTIVE_KEYS = "active_keys"
        private const val KEY_LAST_PACKAGE = "last_package"
        private const val KEY_LAST_TITLE = "last_title"
        private const val KEY_LAST_TEXT = "last_text"
        private const val KEY_LAST_CATEGORY = "last_category"
        private const val KEY_LAST_AT_MS = "last_at_ms"
        private const val KEY_CAPABILITY = "capability"
        private const val KEY_NODE_ID = "node_id"
        private const val KEY_DETAIL = "detail"

        /** Checks whether `LiveUpdatesListenerService` is enabled in Android Notification Access settings. */
        fun isNotificationListenerEnabled(context: Context): Boolean {
            val flat = try {
                Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners",
                )
            } catch (_: Throwable) {
                return false
            } ?: return false
            if (flat.isBlank()) return false

            val expectedComponent = ComponentName(
                context.applicationContext,
                LiveUpdatesListenerService::class.java,
            )
            return flat.split(':').any { token ->
                val parsed = ComponentName.unflattenFromString(token.trim())
                parsed != null && (
                    parsed == expectedComponent ||
                        (parsed.packageName == context.packageName &&
                            parsed.className == LiveUpdatesListenerService::class.java.name)
                    )
            }
        }

        /** Builds an Intent that opens the system Notification Listener permission settings screen. */
        fun buildNotificationListenerSettingsIntent(): Intent =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
