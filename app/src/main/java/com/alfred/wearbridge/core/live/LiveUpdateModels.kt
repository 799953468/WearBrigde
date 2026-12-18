package com.alfred.wearbridge.core.live

/** High-level domain category of a bridged HyperOS Focus / Live Update notification. */
enum class LiveUpdateCategory(val label: String) {
    RIDE("打车出行"),
    DELIVERY("外卖配送"),
    NAVIGATION("实时导航"),
    FLIGHT_TRAIN("航旅高铁"),
    TIMER("计时器"),
    ONGOING_FOCUS("焦点实况"),
    ;

    companion object {
        fun fromName(name: String?): LiveUpdateCategory? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Detection signal that qualified a notification as a Live Update. */
enum class LiveUpdateSourceKind {
    HYPEROS_FOCUS,
    PROMOTED_ONGOING,
    ONGOING_LIVE_CARD,
    ;

    companion object {
        fun fromName(name: String?): LiveUpdateSourceKind? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Observed watch-side bridge capability reported by `WatchNowBarHook` / `LiveUpdatesListenerService`. */
enum class LiveBridgeCapability(val label: String) {
    UNKNOWN("未检测"),
    NOWBAR_AND_NOTIFICATION_BRIDGE("Now Bar 与通知桥接就绪"),
    NOTIFICATION_BRIDGE_ONLY("实时通知桥接就绪"),
    PLUGIN_DISCONNECTED("手表未连接"),
    LISTENER_NOT_GRANTED("未授予通知读取权限"),
    DISABLED("已关闭"),
    ;

    companion object {
        fun fromName(name: String?): LiveBridgeCapability =
            name?.let { target -> entries.firstOrNull { it.name == target } } ?: UNKNOWN
    }
}

/**
 * Pure-JVM representation of an Android `StatusBarNotification` used by [LiveUpdateClassifier]
 * so classification, HyperOS JSON extraction, and loop guards can be unit-tested without Robolectric.
 */
data class RawNotificationInput(
    val key: String,
    val packageName: String,
    val tag: String? = null,
    val id: Int = 0,
    val postTimeMs: Long = 0L,
    val whenMs: Long = 0L,
    val isOngoing: Boolean = false,
    val flags: Int = 0,
    val notificationCategory: String? = null,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val bigText: String? = null,
    val shortCriticalText: String? = null,
    val progress: Int = -1,
    val progressMax: Int = 0,
    val progressIndeterminate: Boolean = false,
    val showChronometer: Boolean = false,
    val chronometerCountDown: Boolean = false,
    val miuiFocusEnable: Boolean = false,
    val miuiFocusTicker: String? = null,
    val miuiFocusParamJson: String? = null,
    val hasMiuiFocusExtra: Boolean = false,
    val requestPromotedOngoing: Boolean = false,
    val isWearBridgeMarker: Boolean = false,
)

/** Normalized Live Update payload dispatched from WearBridge to the Watch plugin. */
data class LiveUpdatePayload(
    val key: String,
    val sourcePackage: String,
    val category: LiveUpdateCategory,
    val sourceKind: LiveUpdateSourceKind,
    val title: String,
    val text: String,
    val subText: String? = null,
    val shortCriticalText: String? = null,
    val progress: Int = -1,
    val progressMax: Int = 0,
    val progressIndeterminate: Boolean = false,
    val showChronometer: Boolean = false,
    val chronometerCountDown: Boolean = false,
    val whenMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    /** Progress percentage in 0..100 when determinate progress is present, else -1. */
    val progressPercent: Int
        get() = if (!progressIndeterminate && progressMax > 0 && progress >= 0) {
            ((progress.toLong() * 100L) / progressMax.toLong()).toInt().coerceIn(0, 100)
        } else {
            -1
        }

    /** Stable content fingerprint used for deduplication across rapid HyperOS redraws. */
    fun contentFingerprint(): String = buildString {
        append(sourcePackage).append('|')
        append(category.name).append('|')
        append(title).append('|')
        append(text).append('|')
        append(subText.orEmpty()).append('|')
        append(shortCriticalText.orEmpty()).append('|')
        append(progress).append('/').append(progressMax).append('|')
        append(progressIndeterminate).append('|')
        append(showChronometer).append('/').append(chronometerCountDown)
    }

    /**
     * Pure-JVM JSON serialization for Wear OS DataLayer transport (`/wearbridge/live_update`).
     * Avoids Android `org.json` runtime stubs in pure JUnit tests.
     */
    fun toDataLayerJson(action: String = "upsert"): String = buildString {
        append('{')
        append("\"action\":\"").append(escapeJson(action)).append("\",")
        append("\"key\":\"").append(escapeJson(key)).append("\",")
        append("\"pkg\":\"").append(escapeJson(sourcePackage)).append("\",")
        append("\"category\":\"").append(category.name).append("\",")
        append("\"source\":\"").append(sourceKind.name).append("\",")
        append("\"title\":\"").append(escapeJson(title)).append("\",")
        append("\"text\":\"").append(escapeJson(text)).append("\",")
        if (!subText.isNullOrBlank()) {
            append("\"subText\":\"").append(escapeJson(subText)).append("\",")
        }
        if (!shortCriticalText.isNullOrBlank()) {
            append("\"shortCriticalText\":\"").append(escapeJson(shortCriticalText)).append("\",")
        }
        append("\"progress\":").append(progress).append(',')
        append("\"progressMax\":").append(progressMax).append(',')
        append("\"indeterminate\":").append(progressIndeterminate).append(',')
        append("\"chronometer\":").append(showChronometer).append(',')
        append("\"countDown\":").append(chronometerCountDown).append(',')
        append("\"whenMs\":").append(whenMs).append(',')
        append("\"updatedAtMs\":").append(updatedAtMs)
        append('}')
    }

    companion object {
        fun buildRemovalJson(key: String, timestampMs: Long): String = buildString {
            append("{\"action\":\"remove\",\"key\":\"")
            append(escapeJson(key))
            append("\",\"updatedAtMs\":")
            append(timestampMs)
            append('}')
        }

        internal fun escapeJson(value: String): String = buildString(value.length + 8) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                        } else {
                            append(ch)
                        }
                    }
                }
            }
        }
    }
}

/** Reactive store snapshot exposed to companion UI and diagnostics. */
data class LiveUpdatesSnapshot(
    val listenerGranted: Boolean = false,
    val listenerConnected: Boolean = false,
    val activeCount: Int = 0,
    val activeKeys: List<String> = emptyList(),
    val lastBridgedPackage: String? = null,
    val lastBridgedTitle: String? = null,
    val lastBridgedText: String? = null,
    val lastBridgedCategory: LiveUpdateCategory? = null,
    val lastBridgedAtMs: Long = 0L,
    val capability: LiveBridgeCapability = LiveBridgeCapability.UNKNOWN,
    val connectedWatchNodeId: String? = null,
    val lastStatusDetail: String? = null,
)
