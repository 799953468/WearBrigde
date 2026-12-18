package com.alfred.wearbridge.data.sreminder

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.sreminder.HyperOsAssistantParser
import com.alfred.wearbridge.core.sreminder.SReminderBridgeContract
import com.alfred.wearbridge.core.sreminder.SReminderBridgeSnapshot
import com.alfred.wearbridge.core.sreminder.SReminderEntryCodec
import com.alfred.wearbridge.core.sreminder.SReminderSyncEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Companion-side persistent store & IPC dispatcher for bridging HyperOS express/itinerary cards
 * into Samsung Assistant CN (`com.samsung.android.app.sreminder`) so `SReminderHook` syncs them
 * to the watch's native Life Assistant app over GMS Wearable DataLayer.
 */
class SReminderBridgeStore(
    context: Context? = null,
    prefsOverride: SharedPreferences? = null,
) {
    private val appContext: Context? = context?.applicationContext
    private val prefs: SharedPreferences = prefsOverride
        ?: requireNotNull(appContext) { "Either context or prefsOverride must be provided" }
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val entriesByFeature = LinkedHashMap<String, LinkedHashMap<String, SReminderSyncEntry>>()

    private val _snapshot = MutableStateFlow(SReminderBridgeSnapshot())
    val snapshot: StateFlow<SReminderBridgeSnapshot> = _snapshot.asStateFlow()

    init {
        loadEntriesFromPrefs()
        _snapshot.value = buildSnapshot()
    }

    fun current(): SReminderBridgeSnapshot = _snapshot.value

    @Synchronized
    fun refreshInstalledStatus(): Boolean {
        val installed = isSReminderInstalled()
        val next = buildSnapshot(installedOverride = installed)
        _snapshot.value = next
        return installed
    }

    @Synchronized
    fun upsertAndDispatch(entry: SReminderSyncEntry): Boolean {
        val now = System.currentTimeMillis()
        pruneExpiredLocked(now)
        val map = entriesByFeature.getOrPut(entry.featureName) { LinkedHashMap() }
        val existing = map[entry.key]
        if (existing != null && existing.contentJson == entry.contentJson) {
            return false
        }
        // Cap per-feature entries to avoid oversized DataLayer payloads.
        while (map.size >= MAX_ITEMS_PER_FEATURE && entry.key !in map) {
            val oldestKey = map.entries.minByOrNull { it.value.updatedAtMs }?.key ?: break
            map.remove(oldestKey)
        }
        map[entry.key] = entry
        persistFeatureLocked(entry.featureName)

        prefs.edit()
            .putString(KEY_LAST_SUMMARY, entry.summary)
            .putLong(KEY_LAST_SYNCED_AT, now)
            .apply()

        _snapshot.value = buildSnapshot()
        dispatchFeatureSnapshot(entry.featureName, map.values.toList())
        return true
    }

    @Synchronized
    fun pushSampleCards(): Boolean {
        val now = System.currentTimeMillis()
        val express = HyperOsAssistantParser.buildSampleExpressEntry(now)
        val train = HyperOsAssistantParser.buildSampleTrainEntry(now)
        val expressMap = entriesByFeature.getOrPut(express.featureName) { LinkedHashMap() }
        expressMap[express.key] = express
        persistFeatureLocked(express.featureName)

        val trainMap = entriesByFeature.getOrPut(train.featureName) { LinkedHashMap() }
        trainMap[train.key] = train
        persistFeatureLocked(train.featureName)

        prefs.edit()
            .putString(KEY_LAST_SUMMARY, "测试卡片：${express.summary} / ${train.summary}")
            .putLong(KEY_LAST_SYNCED_AT, now)
            .putString(KEY_DETAIL, "已推送测试快递与高铁行程至三星生活助手")
            .apply()

        _snapshot.value = buildSnapshot()
        val ok1 = dispatchFeatureSnapshot(express.featureName, expressMap.values.toList())
        val ok2 = dispatchFeatureSnapshot(train.featureName, trainMap.values.toList())
        dispatchTriggerSync()
        return ok1 || ok2
    }

    @Synchronized
    fun triggerResyncAll(): Boolean {
        pruneExpiredLocked(System.currentTimeMillis())
        for (feature in SReminderBridgeContract.ALL_FEATURES) {
            persistFeatureLocked(feature)
            val list = entriesByFeature[feature]?.values?.toList().orEmpty()
            dispatchFeatureSnapshot(feature, list)
        }
        val ok = dispatchTriggerSync()
        _snapshot.value = buildSnapshot()
        return ok
    }

    @Synchronized
    fun clearAllAndSync() {
        for (feature in SReminderBridgeContract.ALL_FEATURES) {
            entriesByFeature[feature]?.clear()
            persistFeatureLocked(feature)
            dispatchFeatureSnapshot(feature, emptyList())
        }
        prefs.edit()
            .putString(KEY_DETAIL, "已清空桥接卡片并同步手表")
            .putLong(KEY_LAST_SYNCED_AT, System.currentTimeMillis())
            .apply()
        _snapshot.value = buildSnapshot()
    }

    @Synchronized
    fun updateFromHookReport(
        watchConnected: Boolean,
        nodeName: String?,
        expressCount: Int,
        trainCount: Int,
        flightCount: Int,
        taxiCount: Int,
        detail: String?,
        timestampMs: Long,
    ) {
        prefs.edit()
            .putBoolean(KEY_HOOK_CONNECTED, true)
            .putBoolean(KEY_WATCH_CONNECTED, watchConnected)
            .putString(KEY_NODE_NAME, nodeName?.takeIf { it.isNotBlank() })
            .putString(KEY_DETAIL, detail?.takeIf { it.isNotBlank() })
            .putLong(KEY_LAST_SYNCED_AT, timestampMs)
            .apply()

        _snapshot.value = buildSnapshot().copy(
            hookConnected = true,
            watchConnected = watchConnected,
            watchNodeName = nodeName?.takeIf { it.isNotBlank() } ?: current().watchNodeName,
            expressCount = maxOf(expressCount, activeCountFor(SReminderBridgeContract.FEATURE_EXPRESS)),
            trainCount = maxOf(trainCount, activeCountFor(SReminderBridgeContract.FEATURE_TRAIN)),
            flightCount = maxOf(flightCount, activeCountFor(SReminderBridgeContract.FEATURE_FLIGHT)),
            taxiCount = maxOf(taxiCount, activeCountFor(SReminderBridgeContract.FEATURE_TAXI)),
            statusDetail = detail?.takeIf { it.isNotBlank() } ?: current().statusDetail,
            lastSyncedAtMs = timestampMs,
        )
    }

    private fun dispatchFeatureSnapshot(feature: String, entries: List<SReminderSyncEntry>): Boolean {
        val ctx = appContext ?: return false
        if (!isSReminderInstalled()) return false
        return try {
            val intent = Intent(SReminderBridgeContract.ACTION_SYNC_PUSH).apply {
                `package` = PackageNames.SREMINDER
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
                putExtra(SReminderBridgeContract.EXTRA_FEATURE, feature)
                putExtra(SReminderBridgeContract.EXTRA_ITEMS_JSON, SReminderEntryCodec.encodeList(entries))
            }
            ctx.sendBroadcast(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "dispatch SReminder feature=$feature failed", t)
            false
        }
    }

    private fun dispatchTriggerSync(): Boolean {
        val ctx = appContext ?: return false
        if (!isSReminderInstalled()) return false
        return try {
            val intent = Intent(SReminderBridgeContract.ACTION_TRIGGER_SYNC).apply {
                `package` = PackageNames.SREMINDER
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
            }
            ctx.sendBroadcast(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "dispatch SReminder trigger sync failed", t)
            false
        }
    }

    private fun loadEntriesFromPrefs() {
        val now = System.currentTimeMillis()
        for (feature in SReminderBridgeContract.ALL_FEATURES) {
            val raw = prefs.getString("$KEY_ITEMS_PREFIX$feature", null) ?: continue
            val decoded = SReminderEntryCodec.decodeList(raw)
            val map = entriesByFeature.getOrPut(feature) { LinkedHashMap() }
            for (entry in decoded) {
                if (entry.expiresAtMs > now) {
                    map[entry.key] = entry
                }
            }
        }
    }

    private fun persistFeatureLocked(feature: String) {
        val entries = entriesByFeature[feature]?.values?.toList().orEmpty()
        prefs.edit()
            .putString("$KEY_ITEMS_PREFIX$feature", SReminderEntryCodec.encodeList(entries))
            .apply()
    }

    private fun pruneExpiredLocked(nowMs: Long) {
        for (feature in SReminderBridgeContract.ALL_FEATURES) {
            val map = entriesByFeature[feature] ?: continue
            val it = map.entries.iterator()
            var removed = false
            while (it.hasNext()) {
                if (it.next().value.expiresAtMs <= nowMs) {
                    it.remove()
                    removed = true
                }
            }
            if (removed) {
                persistFeatureLocked(feature)
            }
        }
    }

    private fun activeCountFor(feature: String): Int {
        val now = System.currentTimeMillis()
        return entriesByFeature[feature]?.values?.count { it.expiresAtMs > now } ?: 0
    }

    private fun buildSnapshot(installedOverride: Boolean? = null): SReminderBridgeSnapshot =
        SReminderBridgeSnapshot(
            sreminderInstalled = installedOverride ?: isSReminderInstalled(),
            hookConnected = prefs.getBoolean(KEY_HOOK_CONNECTED, false),
            watchConnected = prefs.getBoolean(KEY_WATCH_CONNECTED, false),
            watchNodeName = prefs.getString(KEY_NODE_NAME, null),
            expressCount = activeCountFor(SReminderBridgeContract.FEATURE_EXPRESS),
            trainCount = activeCountFor(SReminderBridgeContract.FEATURE_TRAIN),
            flightCount = activeCountFor(SReminderBridgeContract.FEATURE_FLIGHT),
            taxiCount = activeCountFor(SReminderBridgeContract.FEATURE_TAXI),
            lastSummary = prefs.getString(KEY_LAST_SUMMARY, null),
            lastSyncedAtMs = prefs.getLong(KEY_LAST_SYNCED_AT, 0L),
            statusDetail = prefs.getString(KEY_DETAIL, null),
        )

    private fun isSReminderInstalled(): Boolean {
        val ctx = appContext ?: return false
        return try {
            ctx.packageManager.getPackageInfo(PackageNames.SREMINDER, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val TAG = "SReminderBridgeStore"
        private const val PREFS_NAME = "sreminder_bridge"
        private const val KEY_ITEMS_PREFIX = "items_"
        private const val KEY_HOOK_CONNECTED = "hook_connected"
        private const val KEY_WATCH_CONNECTED = "watch_connected"
        private const val KEY_NODE_NAME = "node_name"
        private const val KEY_LAST_SUMMARY = "last_summary"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
        private const val KEY_DETAIL = "detail"
        private const val MAX_ITEMS_PER_FEATURE = 12
    }
}
