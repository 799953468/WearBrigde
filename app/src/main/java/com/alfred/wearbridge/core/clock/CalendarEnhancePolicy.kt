package com.alfred.wearbridge.core.clock

/**
 * Pure-JVM policy helpers for [com.alfred.wearbridge.hook.clock.WatchCalendarHook].
 *
 * Keeps all region, cross-profile URI rewriting, and alert dismissal decisions deterministic
 * and unit-testable without requiring Android runtime stubs.
 */
object CalendarEnhancePolicy {
    /** CSC region value enabling Chinese public holidays on Galaxy Watch Calendar. */
    const val REGION_CHINA_LOCAL_HOLIDAYS = "CHN"

    /** Xiaomi Dual Apps (`XSpace`) user ID — not a managed work profile. */
    const val XIAOMI_DUAL_APP_USER_ID = 999

    /** Standard AOSP `CalendarContract.CalendarAlerts.STATE_DISMISSED` constant. */
    const val ALERT_STATE_DISMISSED = 2

    /**
     * Resolves the holiday region injected into Samsung Calendar's `EventMessage` and
     * `SettingMessage` when Calendar Enhancement is enabled.
     *
     * Always provides [REGION_CHINA_LOCAL_HOLIDAYS] (`"CHN"`) so Chinese legal holidays
     * render on the watch even when `SemCscFeature` is unavailable on non-Samsung devices.
     */
    fun resolveLocalHolidayRegion(currentRegion: String?): String =
        if (!currentRegion.isNullOrBlank()) currentRegion.trim() else REGION_CHINA_LOCAL_HOLIDAYS

    /**
     * Selects the Android managed work profile user ID from [profileUserIds] returned by
     * `UserManager.getUserProfiles()`, excluding [currentUserId], system user `0`, and
     * Xiaomi Dual Apps space (`999`).
     */
    fun selectWorkProfileUserId(currentUserId: Int, profileUserIds: List<Int>): Int? =
        profileUserIds.firstOrNull { id ->
            id > 0 && id != currentUserId && id != XIAOMI_DUAL_APP_USER_ID
        }

    /**
     * Pure-JVM mirror of Samsung `CrossProfileUriConverter.maybeAddUserId(Uri, int)`.
     * Rewrites `content://<authority>/<path>` into `content://<workUserId>@<authority>/<path>`,
     * returning `null` if [rawUri] is not a `content://` URI, already carries a userInfo prefix,
     * or [workUserId] is invalid.
     */
    fun buildCrossProfileContentUri(rawUri: String?, workUserId: Int): String? {
        if (rawUri.isNullOrBlank() || workUserId <= 0) return null
        val prefix = "content://"
        if (!rawUri.startsWith(prefix)) return null
        val rest = rawUri.substring(prefix.length)
        if (rest.isEmpty()) return null
        val slashIndex = rest.indexOf('/')
        val authority = if (slashIndex >= 0) rest.substring(0, slashIndex) else rest
        if (authority.isEmpty() || '@' in authority) return null
        return "$prefix$workUserId@$rest"
    }

    /** Returns `true` when a watch dismiss action has valid AOSP `CalendarAlerts` identifiers. */
    fun shouldDismissCalendarAlert(
        isDismiss: Boolean,
        eventId: Long,
        beginMs: Long,
    ): Boolean = isDismiss && eventId > 0L && beginMs > 0L
}
