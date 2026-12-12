package com.alfred.wearbridge.hook.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract

/**
 * Pure JVM trailing-edge debouncer + cooldown gate for automatic Samsung Health exports.
 *
 * Coalesces bursts of multi-table Galaxy Watch sync writes into a single export after
 * [debounceMs] of quiet, while enforcing at least [cooldownMs] between consecutive exports
 * without ever silently dropping writes that arrive during cooldown.
 */
internal class AutoDumpScheduler(
    private val trackedTypes: Set<String> = HealthBridgeContract.TRACKED_SHEALTH_TYPES,
    private val debounceMs: Long = HealthBridgeContract.AUTO_DUMP_DEBOUNCE_MS,
    private val cooldownMs: Long = HealthBridgeContract.AUTO_DUMP_COOLDOWN_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val schedule: (delayMs: Long, task: () -> Unit) -> () -> Unit,
    private val onFire: () -> Unit,
) {
    private val lock = Any()
    private var generation: Long = 0L
    private var lastDumpAtMs: Long = 0L
    private var pendingCancel: (() -> Unit)? = null

    fun isTrackedType(dataType: String?): Boolean {
        val normalized = dataType?.trim() ?: return false
        return normalized.isNotEmpty() && normalized in trackedTypes
    }

    /** Schedules a debounced export when [dataType] is tracked; returns false if ignored. */
    fun onDataChanged(dataType: String?): Boolean {
        if (!isTrackedType(dataType)) return false
        scheduleLocked()
        return true
    }

    /** Schedules a debounced export for an untyped signal (e.g., initial DB open). */
    fun scheduleRawTrigger() {
        scheduleLocked()
    }

    /** Cancels any pending auto-dump and resets the cooldown anchor after an external dump. */
    fun recordExternalDump(atMs: Long = nowMs()) {
        synchronized(lock) {
            generation++
            pendingCancel?.invoke()
            pendingCancel = null
            if (atMs > lastDumpAtMs) {
                lastDumpAtMs = atMs
            }
        }
    }

    fun cancelPending() {
        synchronized(lock) {
            generation++
            pendingCancel?.invoke()
            pendingCancel = null
        }
    }

    private fun scheduleLocked() {
        synchronized(lock) {
            val now = nowMs()
            val cooldownRemaining = if (lastDumpAtMs > 0L) {
                (lastDumpAtMs + cooldownMs - now).coerceAtLeast(0L)
            } else {
                0L
            }
            val delayMs = maxOf(debounceMs, cooldownRemaining)
            pendingCancel?.invoke()
            val myGen = ++generation
            pendingCancel = schedule(delayMs) {
                val shouldRun = synchronized(lock) {
                    if (generation != myGen) {
                        false
                    } else {
                        pendingCancel = null
                        lastDumpAtMs = nowMs()
                        true
                    }
                }
                if (shouldRun) {
                    onFire()
                }
            }
        }
    }
}
