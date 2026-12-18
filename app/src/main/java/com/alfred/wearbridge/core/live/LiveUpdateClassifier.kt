package com.alfred.wearbridge.core.live

import com.alfred.wearbridge.core.contract.PackageNames

/**
 * Pure-JVM classifier and HyperOS `miui.focus.param` payload extractor for bridging HyperOS
 * Focus Notifications (Super Island) and Android 16/17 Promoted Ongoing Live Updates to the watch.
 */
object LiveUpdateClassifier {
    private const val MAX_TITLE_LENGTH = 80
    private const val MAX_TEXT_LENGTH = 160
    private const val MAX_SHORT_TEXT_LENGTH = 24

    /** Xiaomi DeskClock `AlarmHelper.TIMER_ALARM_ID` used for foreground ringing timer alerts. */
    const val DESKCLOCK_TIMER_ALERT_NOTIFICATION_ID = -2

    /** Xiaomi DeskClock `TimerService` notification id used for running/paused countdown cards. */
    const val DESKCLOCK_TIMER_RUNNING_NOTIFICATION_ID = -4

    /** Packages that MUST NEVER be bridged back to the watch (prevents infinite notification loops). */
    private val IGNORED_PACKAGES: Set<String> = buildSet {
        add(PackageNames.MODULE)
        add(PackageNames.MODULE_CLASS)
        addAll(PackageNames.PLUGIN_PACKAGES)
        add(PackageNames.WEARABLE)
        add(PackageNames.SAMSUNG_ACCESSORY)
        add("android")
        add("com.android.systemui")
        add("com.miui.systemui.devices.overlay")
        add("com.xiaomi.xmsf")
    }

    private val RIDE_PACKAGES = setOf(
        "com.sdu.didi.psnger",
        "com.didapinche.booking",
        "com.t3go.passenger",
        "cn.caocaokeji.user",
        "com.ubercab",
        "com.jingyao.easybike",
        "com.ruqi.travel",
    )

    private val DELIVERY_PACKAGES = setOf(
        "com.sankuai.meituan",
        "com.sankuai.meituan.takeoutnew",
        "me.ele",
        "com.jingdong.app.mall",
        "com.sf.activity",
        "com.cainiao.wireless",
        "com.xunmeng.pinduoduo",
        "com.taobao.taobao",
        "com.luckincoffee.client",
        "com.starbucks.cn",
    )

    private val NAVIGATION_PACKAGES = setOf(
        "com.autonavi.minimap",
        "com.baidu.BaiduMap",
        "com.tencent.map",
        "com.google.android.apps.maps",
        "com.waze",
    )

    private val FLIGHT_TRAIN_PACKAGES = setOf(
        "com.MobileTicket",
        "com.umetrip.android.msky.app",
        "ctrip.android.view",
        "com.Qunar",
        "com.taobao.trip",
        "com.tongcheng.android",
        "com.rytong.airchina",
    )

    private val TIMER_PACKAGES = setOf(
        PackageNames.DESKCLOCK,
        "com.google.android.deskclock",
    )

    /**
     * Returns `true` if the notification comes from WearBridge, a Samsung watch plugin, system UI,
     * or carries our bridge marker — guaranteed never to re-bridge and loop.
     */
    fun isLoopbackOrExcluded(input: RawNotificationInput): Boolean {
        if (input.isWearBridgeMarker) return true
        if (input.tag == LiveBridgeContract.LIVE_NOTIFICATION_TAG &&
            PackageNames.isWatchPlugin(input.packageName)
        ) {
            return true
        }
        val pkg = input.packageName.trim()
        if (pkg.isEmpty()) return true
        if (pkg in IGNORED_PACKAGES) return true
        if (pkg.startsWith("com.samsung.wearable.") || pkg.startsWith("com.samsung.android.waterplugin")) {
            return true
        }
        return false
    }

    /**
     * Classifies [input] and extracts a normalized [LiveUpdatePayload], or returns `null` if the
     * notification is not an eligible live update / HyperOS Focus card.
     *
     * When [timerSyncEnabled] is `true`, Xiaomi DeskClock's timer notifications (both running/paused
     * countdown cards `id == -4` and foreground expiry alerts `id == -2`) are excluded here because
     * `DeskClockTimerHook` + `WatchTimerHook` directly bridge the full timer lifecycle with
     * pause/resume/cancel watch actions and native `/c_timer/started` expiry ringing.
     */
    fun classify(
        input: RawNotificationInput,
        nowMs: Long = input.postTimeMs,
        timerSyncEnabled: Boolean = false,
    ): LiveUpdatePayload? {
        if (isLoopbackOrExcluded(input)) return null

        val focusFields = parseMiuiFocusParam(input.miuiFocusParamJson)
        if (timerSyncEnabled && isDeskClockManagedTimerNotification(input, focusFields)) {
            return null
        }
        val isHyperOsFocus = input.miuiFocusEnable ||
            input.hasMiuiFocusExtra ||
            !input.miuiFocusParamJson.isNullOrBlank() ||
            !input.miuiFocusTicker.isNullOrBlank()

        val isPromotedOngoing = input.requestPromotedOngoing ||
            (input.flags and LiveBridgeContract.FLAG_PROMOTED_ONGOING) != 0

        val inferredCategory = inferCategory(
            packageName = input.packageName,
            notificationCategory = input.notificationCategory,
            business = focusFields.business,
            combinedText = listOfNotNull(
                input.title,
                input.text,
                input.subText,
                input.miuiFocusTicker,
                focusFields.title,
                focusFields.content,
            ).joinToString(" "),
            showChronometer = input.showChronometer,
        )

        val hasProgress = !input.progressIndeterminate && input.progressMax > 0 && input.progress >= 0
        val hasFocusProgress = focusFields.progress in 0..100
        val isKnownLiveDomainOngoing = input.isOngoing && (
            inferredCategory != null ||
                input.notificationCategory == "navigation" ||
                input.notificationCategory == "progress" ||
                (input.showChronometer && input.chronometerCountDown)
            )

        // Avoid capturing plain media players unless they explicitly present a HyperOS Focus or promoted live card.
        if (!isHyperOsFocus && !isPromotedOngoing && input.notificationCategory == "transport") {
            return null
        }

        val sourceKind = when {
            isHyperOsFocus -> LiveUpdateSourceKind.HYPEROS_FOCUS
            isPromotedOngoing -> LiveUpdateSourceKind.PROMOTED_ONGOING
            isKnownLiveDomainOngoing && (hasProgress || input.showChronometer || inferredCategory != null) ->
                LiveUpdateSourceKind.ONGOING_LIVE_CARD
            else -> return null
        }

        val resolvedTitle = firstNonBlank(
            focusFields.title,
            input.title,
            input.miuiFocusTicker,
            focusFields.smallIslandText,
        )?.sanitize(MAX_TITLE_LENGTH) ?: return null

        val resolvedText = firstNonBlank(
            focusFields.content,
            input.bigText,
            input.text,
            input.subText,
            input.miuiFocusTicker?.takeIf { it != resolvedTitle },
        )?.sanitize(MAX_TEXT_LENGTH).orEmpty()

        val resolvedSubText = firstNonBlank(
            input.subText?.takeIf { it != resolvedText && it != resolvedTitle },
            focusFields.subText?.takeIf { it != resolvedText && it != resolvedTitle },
        )?.sanitize(MAX_TITLE_LENGTH)

        val resolvedShortText = firstNonBlank(
            input.shortCriticalText,
            focusFields.smallIslandText,
            input.miuiFocusTicker,
            resolvedTitle,
        )?.sanitize(MAX_SHORT_TEXT_LENGTH)

        val resolvedProgress: Int
        val resolvedProgressMax: Int
        val resolvedIndeterminate: Boolean
        when {
            hasProgress -> {
                resolvedProgress = input.progress.coerceIn(0, input.progressMax)
                resolvedProgressMax = input.progressMax
                resolvedIndeterminate = false
            }
            hasFocusProgress -> {
                resolvedProgress = focusFields.progress
                resolvedProgressMax = 100
                resolvedIndeterminate = false
            }
            else -> {
                resolvedProgress = -1
                resolvedProgressMax = 0
                resolvedIndeterminate = input.progressIndeterminate
            }
        }

        val finalCategory = inferredCategory ?: LiveUpdateCategory.ONGOING_FOCUS
        val timestamp = if (nowMs > 0L) nowMs else input.postTimeMs

        return LiveUpdatePayload(
            key = input.key,
            sourcePackage = input.packageName,
            category = finalCategory,
            sourceKind = sourceKind,
            title = resolvedTitle,
            text = resolvedText,
            subText = resolvedSubText,
            shortCriticalText = resolvedShortText,
            progress = resolvedProgress,
            progressMax = resolvedProgressMax,
            progressIndeterminate = resolvedIndeterminate,
            showChronometer = input.showChronometer,
            chronometerCountDown = input.chronometerCountDown,
            whenMs = input.whenMs,
            updatedAtMs = timestamp,
        )
    }

    internal data class MiuiFocusFields(
        val business: String? = null,
        val title: String? = null,
        val content: String? = null,
        val subText: String? = null,
        val smallIslandText: String? = null,
        val progress: Int = -1,
    )

    /**
     * Lightweight pure-JVM extractor for Xiaomi HyperOS `miui.focus.param` JSON payloads.
     * Supports `param_v2` (`baseInfo`, `highlightInfo`, `chatInfo`, `progressInfo`, `param_island`,
     * `ticker`, `business`) as well as flat `miui.focus.param` structures.
     */
    internal fun parseMiuiFocusParam(json: String?): MiuiFocusFields {
        if (json.isNullOrBlank()) return MiuiFocusFields()
        val business = extractJsonString(json, "business")
        val ticker = extractJsonString(json, "ticker")

        val baseBlock = extractJsonObjectBlock(json, "baseInfo")
            ?: extractJsonObjectBlock(json, "chatInfo")
            ?: extractJsonObjectBlock(json, "highlightInfo")
            ?: json

        val title = firstNonBlank(
            extractJsonString(baseBlock, "title"),
            extractJsonString(json, "title"),
            ticker,
        )
        val content = firstNonBlank(
            extractJsonString(baseBlock, "content"),
            extractJsonString(baseBlock, "subContent"),
            extractJsonString(json, "content"),
        )
        val subText = firstNonBlank(
            extractJsonString(baseBlock, "extraTitle"),
            extractJsonString(baseBlock, "subTitle"),
        )

        val smallIslandBlock = extractJsonObjectBlock(json, "smallIslandArea")
        val smallIslandText = firstNonBlank(
            smallIslandBlock?.let { extractJsonString(it, "title") },
            smallIslandBlock?.let { extractJsonString(it, "digit") },
            ticker,
        )

        val progressBlock = extractJsonObjectBlock(json, "progressInfo") ?: json
        val progress = extractJsonInt(progressBlock, "progress")
            ?.takeIf { it in 0..100 } ?: -1

        return MiuiFocusFields(
            business = business,
            title = title,
            content = content,
            subText = subText,
            smallIslandText = smallIslandText,
            progress = progress,
        )
    }

    private fun inferCategory(
        packageName: String,
        notificationCategory: String?,
        business: String?,
        combinedText: String,
        showChronometer: Boolean,
    ): LiveUpdateCategory? {
        if (packageName in RIDE_PACKAGES) return LiveUpdateCategory.RIDE
        if (packageName in DELIVERY_PACKAGES) return LiveUpdateCategory.DELIVERY
        if (packageName in NAVIGATION_PACKAGES || notificationCategory == "navigation") {
            return LiveUpdateCategory.NAVIGATION
        }
        if (packageName in FLIGHT_TRAIN_PACKAGES) return LiveUpdateCategory.FLIGHT_TRAIN
        if (packageName in TIMER_PACKAGES && showChronometer) return LiveUpdateCategory.TIMER

        val haystack = "${business.orEmpty()} $combinedText".lowercase()
        return when {
            containsAny(haystack, "打车", "快车", "专车", "网约车", "司机", "接驾", "车牌", "ride", "taxi", "uber", "didi") ->
                LiveUpdateCategory.RIDE
            containsAny(haystack, "外卖", "骑手", "送达", "配餐", "取餐", "快递", "配送中", "取件码", "delivery", "order") ->
                LiveUpdateCategory.DELIVERY
            containsAny(haystack, "导航", "前方", "左转", "右转", "直行", "距离目的地", "到达", "navigation", "route") ->
                LiveUpdateCategory.NAVIGATION
            containsAny(haystack, "登机", "航班", "值机", "检票", "车次", "高铁", "列车", "flight", "boarding", "train") ->
                LiveUpdateCategory.FLIGHT_TRAIN
            containsAny(haystack, "倒计时", "计时", "timer", "stopwatch") ->
                LiveUpdateCategory.TIMER
            else -> null
        }
    }

    private fun isDeskClockManagedTimerNotification(
        input: RawNotificationInput,
        focusFields: MiuiFocusFields,
    ): Boolean {
        if (input.packageName != PackageNames.DESKCLOCK) return false
        if (input.id == DESKCLOCK_TIMER_ALERT_NOTIFICATION_ID) return true
        if (input.id == DESKCLOCK_TIMER_RUNNING_NOTIFICATION_ID) return true
        if (input.showChronometer && input.chronometerCountDown) return true
        if (focusFields.business.equals("countdown", ignoreCase = true)) return true
        val focusTitle = focusFields.title?.trim()
        val notifTitle = input.title?.trim()
        if (focusTitle == "00:00" || notifTitle == "00:00") return true
        val haystack = listOfNotNull(
            input.title,
            input.text,
            input.subText,
            focusFields.title,
            focusFields.content,
            focusFields.smallIslandText,
        ).joinToString(" ").lowercase()
        return containsAny(
            haystack,
            "计时结束",
            "倒计时结束",
            "timer's up",
            "time's up",
            "timer finished",
        )
    }

    private fun containsAny(haystack: String, vararg needles: String): Boolean =
        needles.any { haystack.contains(it) }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()

    private fun String.sanitize(maxLen: Int): String {
        val compact = replace('\n', ' ').replace('\r', ' ').replace(Regex("\\s+"), " ").trim()
        return if (compact.length <= maxLen) compact else compact.substring(0, maxLen - 1) + "…"
    }

    /** Extracts the raw `{...}` JSON object substring assigned to [fieldName], respecting quotes. */
    internal fun extractJsonObjectBlock(json: String, fieldName: String): String? {
        val token = "\"$fieldName\""
        var idx = json.indexOf(token)
        while (idx >= 0) {
            var pos = idx + token.length
            while (pos < json.length && json[pos].isWhitespace()) pos++
            if (pos < json.length && json[pos] == ':') {
                pos++
                while (pos < json.length && json[pos].isWhitespace()) pos++
                if (pos < json.length && json[pos] == '{') {
                    val end = findMatchingBrace(json, pos)
                    if (end > pos) return json.substring(pos, end + 1)
                }
            }
            idx = json.indexOf(token, idx + token.length)
        }
        return null
    }

    private fun findMatchingBrace(json: String, openIndex: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in openIndex until json.length) {
            val ch = json[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return -1
    }

    /** Extracts a JSON string value for [fieldName] handling basic escape sequences. */
    internal fun extractJsonString(json: String, fieldName: String): String? {
        val token = "\"$fieldName\""
        var idx = json.indexOf(token)
        while (idx >= 0) {
            var pos = idx + token.length
            while (pos < json.length && json[pos].isWhitespace()) pos++
            if (pos < json.length && json[pos] == ':') {
                pos++
                while (pos < json.length && json[pos].isWhitespace()) pos++
                if (pos < json.length && json[pos] == '"') {
                    return readJsonString(json, pos)
                }
            }
            idx = json.indexOf(token, idx + token.length)
        }
        return null
    }

    private fun readJsonString(json: String, openQuoteIndex: Int): String? {
        val sb = StringBuilder()
        var i = openQuoteIndex + 1
        while (i < json.length) {
            val ch = json[i]
            when {
                ch == '"' -> return sb.toString()
                ch == '\\' && i + 1 < json.length -> {
                    val next = json[i + 1]
                    when (next) {
                        '"', '\\', '/' -> {
                            sb.append(next)
                            i += 2
                        }
                        'n' -> {
                            sb.append('\n')
                            i += 2
                        }
                        'r' -> {
                            sb.append('\r')
                            i += 2
                        }
                        't' -> {
                            sb.append('\t')
                            i += 2
                        }
                        'u' -> {
                            if (i + 5 < json.length) {
                                val hex = json.substring(i + 2, i + 6)
                                hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                i += 6
                            } else {
                                i += 2
                            }
                        }
                        else -> {
                            sb.append(next)
                            i += 2
                        }
                    }
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return null
    }

    internal fun extractJsonInt(json: String, fieldName: String): Int? {
        val token = "\"$fieldName\""
        var idx = json.indexOf(token)
        while (idx >= 0) {
            var pos = idx + token.length
            while (pos < json.length && json[pos].isWhitespace()) pos++
            if (pos < json.length && json[pos] == ':') {
                pos++
                while (pos < json.length && json[pos].isWhitespace()) pos++
                val start = pos
                if (pos < json.length && json[pos] == '-') pos++
                while (pos < json.length && json[pos].isDigit()) pos++
                if (pos > start) {
                    return json.substring(start, pos).toIntOrNull()
                }
            }
            idx = json.indexOf(token, idx + token.length)
        }
        return null
    }
}

/**
 * Stateful deduplication and rate-limiting gate for bridged live updates.
 *
 * Prevents HyperOS Focus animations or per-second progress ticks from flooding the watch BLE link,
 * while immediately forwarding material text/state changes or >= 5% progress jumps.
 */
class LiveUpdateBridgeGate(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val significantProgressDelta: Int = DEFAULT_SIGNIFICANT_PROGRESS_DELTA,
    private val maxActiveCards: Int = DEFAULT_MAX_ACTIVE_CARDS,
) {
    private data class TrackedEntry(
        val fingerprint: String,
        val title: String,
        val category: LiveUpdateCategory,
        val progressPercent: Int,
        val lastDispatchedAtMs: Long,
    )

    private val entries = LinkedHashMap<String, TrackedEntry>()

    @Synchronized
    fun shouldDispatch(payload: LiveUpdatePayload, nowMs: Long): Boolean {
        val fingerprint = payload.contentFingerprint()
        val previous = entries[payload.key]
        if (previous == null) {
            if (entries.size >= maxActiveCards) {
                val oldestKey = entries.entries.minByOrNull { it.value.lastDispatchedAtMs }?.key
                if (oldestKey != null) entries.remove(oldestKey)
            }
            entries[payload.key] = TrackedEntry(
                fingerprint = fingerprint,
                title = payload.title,
                category = payload.category,
                progressPercent = payload.progressPercent,
                lastDispatchedAtMs = nowMs,
            )
            return true
        }

        // Identical payload -> drop duplicate.
        if (previous.fingerprint == fingerprint) {
            return false
        }

        val elapsed = nowMs - previous.lastDispatchedAtMs
        val titleOrCategoryChanged = previous.title != payload.title || previous.category != payload.category
        val progressJump = previous.progressPercent >= 0 &&
            payload.progressPercent >= 0 &&
            kotlin.math.abs(payload.progressPercent - previous.progressPercent) >= significantProgressDelta

        if (elapsed < minIntervalMs && !titleOrCategoryChanged && !progressJump) {
            return false
        }

        entries[payload.key] = TrackedEntry(
            fingerprint = fingerprint,
            title = payload.title,
            category = payload.category,
            progressPercent = payload.progressPercent,
            lastDispatchedAtMs = nowMs,
        )
        return true
    }

    /** Returns `true` if [key] was previously bridged and therefore needs a watch-side removal. */
    @Synchronized
    fun onRemoved(key: String): Boolean = entries.remove(key) != null

    @Synchronized
    fun activeKeys(): List<String> = entries.keys.toList()

    @Synchronized
    fun activeCount(): Int = entries.size

    @Synchronized
    fun clear() {
        entries.clear()
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 2_500L
        const val DEFAULT_SIGNIFICANT_PROGRESS_DELTA = 5
        const val DEFAULT_MAX_ACTIVE_CARDS = 8
    }
}
