package com.alfred.wearbridge.data.update

/**
 * Release channel for in-app update checks against GitHub Releases.
 *
 * - [STABLE]: tracks published non-prerelease releases only.
 * - [BETA]: tracks both prereleases and stable releases, picking the highest semantic version
 *   so beta builds automatically graduate to stable when released.
 */
enum class UpdateChannel(
    val storageKey: String,
    val label: String,
    val description: String,
) {
    STABLE(
        storageKey = "stable",
        label = "正式版",
        description = "仅接收稳定发布",
    ),
    BETA(
        storageKey = "beta",
        label = "测试版",
        description = "可提前体验 Beta 预发布，正式版发布后自动升级",
    ),
    ;

    companion object {
        fun fromStorageKey(key: String?): UpdateChannel? {
            val normalized = key?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.storageKey == normalized }
        }

        fun defaultForVersion(versionName: String): UpdateChannel =
            if (VersionComparator.isPrerelease(versionName)) BETA else STABLE

        fun resolve(storedKey: String?, currentVersion: String): UpdateChannel =
            fromStorageKey(storedKey) ?: defaultForVersion(currentVersion)
    }
}
