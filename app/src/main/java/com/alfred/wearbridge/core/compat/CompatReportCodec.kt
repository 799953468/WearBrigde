package com.alfred.wearbridge.core.compat

import com.alfred.wearbridge.core.health.PureJson

/**
 * Pure-JVM, zero-reflection JSON codec for uplink `ACTION_HOOK_COMPAT_REPORT` payloads
 * ([InstallSummaryPayload], [RuntimeFaultPayload], [CacheMissPayload]).
 */
object CompatReportCodec {

    fun encodeInstallSummary(payload: InstallSummaryPayload): String = buildString(256) {
        append('{')
        PureJson.appendKey(this, "units", first = true)
        append('[')
        payload.units.forEachIndexed { idx, u ->
            if (idx > 0) append(',')
            append('{')
            PureJson.appendKey(this, "unitId", first = true); PureJson.appendString(this, u.unitId)
            PureJson.appendKey(this, "state"); PureJson.appendString(this, u.state.name)
            PureJson.appendKey(this, "installedHooks"); append(u.installedHooks)
            PureJson.appendKey(this, "elapsedMs"); append(u.elapsedMs)
            PureJson.appendKey(this, "fallbackUsed"); append(u.fallbackUsed)
            append('}')
        }
        append(']')
        append('}')
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeInstallSummary(json: String): InstallSummaryPayload? {
        val root = parseBoundedObject(json) ?: return null
        val rawUnits = root["units"] as? List<*> ?: return null
        val units = ArrayList<InstallSummaryUnit>(rawUnits.size)
        for (raw in rawUnits) {
            val obj = raw as? Map<String, Any?> ?: return null
            val unitId = obj.reqString("unitId") ?: return null
            val state = HookAvailabilityState.fromName(obj.reqString("state")) ?: return null
            val installedHooks = obj.reqInt("installedHooks") ?: return null
            val elapsedMs = obj.reqLong("elapsedMs") ?: return null
            val fallbackUsed = obj.reqBool("fallbackUsed") ?: return null
            units.add(
                InstallSummaryUnit(
                    unitId = unitId,
                    state = state,
                    installedHooks = installedHooks,
                    elapsedMs = elapsedMs,
                    fallbackUsed = fallbackUsed,
                ),
            )
        }
        return InstallSummaryPayload(units = units)
    }

    fun encodeRuntimeFault(payload: RuntimeFaultPayload): String = buildString(256) {
        append('{')
        PureJson.appendKey(this, "unitId", first = true); PureJson.appendString(this, payload.unitId)
        payload.pointId?.let { pid ->
            PureJson.appendKey(this, "pointId"); PureJson.appendString(this, pid)
        }
        PureJson.appendKey(this, "phase"); PureJson.appendString(this, payload.phase.name)
        PureJson.appendKey(this, "tripped"); append(payload.tripped)
        PureJson.appendKey(this, "errorClass"); PureJson.appendString(this, payload.errorClass)
        PureJson.appendKey(this, "errorMessage"); PureJson.appendString(this, payload.errorMessage)
        PureJson.appendKey(this, "stackTop"); PureJson.appendString(this, payload.stackTop)
        PureJson.appendKey(this, "failureCount"); append(payload.failureCount)
        PureJson.appendKey(this, "resetGen"); append(payload.resetGen)
        append('}')
    }

    fun decodeRuntimeFault(json: String): RuntimeFaultPayload? {
        val obj = parseBoundedObject(json) ?: return null
        val unitId = obj.reqString("unitId") ?: return null
        val pointId = obj.optString("pointId")
        val phase = FaultPhase.fromName(obj.reqString("phase")) ?: return null
        val tripped = obj.reqBool("tripped") ?: return null
        val errorClass = obj.reqString("errorClass") ?: return null
        val errorMessage = obj.reqString("errorMessage") ?: return null
        val stackTop = obj.reqString("stackTop") ?: return null
        val failureCount = obj.reqInt("failureCount") ?: return null
        val resetGen = obj.reqInt("resetGen") ?: return null
        return RuntimeFaultPayload(
            unitId = unitId,
            pointId = pointId,
            phase = phase,
            tripped = tripped,
            errorClass = errorClass,
            errorMessage = errorMessage,
            stackTop = stackTop,
            failureCount = failureCount,
            resetGen = resetGen,
        )
    }

    fun encodeCacheMiss(payload: CacheMissPayload): String = buildString(128) {
        append('{')
        PureJson.appendKey(this, "reason", first = true); PureJson.appendString(this, payload.reason.name)
        PureJson.appendKey(this, "expectedFastKey"); PureJson.appendString(this, payload.expectedFastKey)
        append('}')
    }

    fun decodeCacheMiss(json: String): CacheMissPayload? {
        val obj = parseBoundedObject(json) ?: return null
        val reason = CacheMissReason.fromName(obj.reqString("reason")) ?: return null
        val expectedFastKey = obj.reqString("expectedFastKey") ?: return null
        return CacheMissPayload(
            reason = reason,
            expectedFastKey = expectedFastKey,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseBoundedObject(json: String): Map<String, Any?>? {
        if (json.isBlank() || json.length > CompatIndexKeys.MAX_REPORT_PAYLOAD_BYTES) return null
        return try {
            PureJson.parse(json) as? Map<String, Any?>
        } catch (_: Throwable) {
            null
        }
    }
}
