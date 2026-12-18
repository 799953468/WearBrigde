package com.alfred.wearbridge.core.sreminder

import com.alfred.wearbridge.core.health.PureJson

/** Category of structured HyperOS card bridged into Samsung Assistant CN (`sreminder`). */
enum class SReminderCardType(val featureName: String, val label: String) {
    EXPRESS(SReminderBridgeContract.FEATURE_EXPRESS, "快递"),
    TRAIN(SReminderBridgeContract.FEATURE_TRAIN, "火车/高铁"),
    FLIGHT(SReminderBridgeContract.FEATURE_FLIGHT, "航班"),
    TAXI(SReminderBridgeContract.FEATURE_TAXI, "打车"),
    ;

    companion object {
        fun fromFeature(feature: String?): SReminderCardType? =
            entries.firstOrNull { it.featureName == feature }
    }
}

/**
 * Wire entry serialized across IPC (`WearBridge -> SReminderHook`) and injected as `eo.b(key,
 * featureName, contentJson)` inside `com.samsung.android.app.sreminder`.
 */
data class SReminderSyncEntry(
    val key: String,
    val featureName: String,
    val contentJson: String,
    val summary: String,
    val updatedAtMs: Long,
    val expiresAtMs: Long,
) {
    val type: SReminderCardType?
        get() = SReminderCardType.fromFeature(featureName)
}

/** Express / parcel item serialized to Samsung's `@Keep PkgTrackingWear` JSON schema. */
data class ExpressCardModel(
    val clientDatabaseId: Long,
    val pkgNumber: String,
    val pkgName: String?,
    val pkgStatus: Int,
    val companyName: String?,
    val lastModifyTime: Long,
    val trackInfo: String?,
    val latestTrackTime: String?,
    val pickUpCode: String? = null,
    val pickUpAddress: String? = null,
    val isFinished: Boolean = false,
) {
    fun toWearJson(): String {
        val sb = StringBuilder(256)
        sb.append('{')
        PureJson.appendKey(sb, "clientDatabaseId", first = true)
        sb.append(clientDatabaseId)
        PureJson.appendKey(sb, "cpType")
        sb.append(1)
        PureJson.appendKey(sb, "pkgNumber")
        PureJson.appendString(sb, pkgNumber)
        if (!pkgName.isNullOrBlank()) {
            PureJson.appendKey(sb, "pkgName")
            PureJson.appendString(sb, pkgName)
        }
        PureJson.appendKey(sb, "pkgStatus")
        sb.append(pkgStatus)
        if (!companyName.isNullOrBlank()) {
            PureJson.appendKey(sb, "companyName")
            PureJson.appendString(sb, companyName)
        }
        PureJson.appendKey(sb, "lastModifyTime")
        sb.append(lastModifyTime)
        if (!trackInfo.isNullOrBlank()) {
            PureJson.appendKey(sb, "trackInfo")
            PureJson.appendString(sb, trackInfo)
        }
        if (!latestTrackTime.isNullOrBlank()) {
            PureJson.appendKey(sb, "latestTrackTime")
            PureJson.appendString(sb, latestTrackTime)
        }
        if (!pickUpCode.isNullOrBlank()) {
            PureJson.appendKey(sb, "pickUpInfo")
            sb.append('{')
            PureJson.appendKey(sb, "key", first = true)
            PureJson.appendString(sb, "pickup_$pkgNumber")
            PureJson.appendKey(sb, "code")
            PureJson.appendString(sb, pickUpCode)
            PureJson.appendKey(sb, "address")
            PureJson.appendString(sb, pickUpAddress ?: companyName ?: "快递驿站")
            sb.append('}')
        }
        PureJson.appendKey(sb, "isDeleted")
        sb.append(false)
        PureJson.appendKey(sb, "isFinished")
        sb.append(isFinished)
        PureJson.appendKey(sb, "isSelfCollectInWatch")
        sb.append(false)
        sb.append('}')
        return sb.toString()
    }
}

/** Train / high-speed rail item serialized to Samsung's `@Keep TrainWear` JSON schema. */
data class TrainCardModel(
    val key: String,
    val trainNo: String,
    val reservationNumber: String? = null,
    val ticketGate: String? = null,
    val waitingRoom: String? = null,
    val seatNumber: String? = null,
    val departureStationName: String,
    val arrivalStationName: String? = null,
    val departureTime: Long,
    val arrivalTime: Long = 0L,
    val arrivalCityName: String? = null,
    val lastUpdatedTime: Long,
    val stage: Int,
) {
    fun toWearJson(): String {
        val sb = StringBuilder(256)
        sb.append('{')
        PureJson.appendKey(sb, "key", first = true)
        PureJson.appendString(sb, key)
        PureJson.appendKey(sb, "trainNo")
        PureJson.appendString(sb, trainNo)
        if (!reservationNumber.isNullOrBlank()) {
            PureJson.appendKey(sb, "reservationNumber")
            PureJson.appendString(sb, reservationNumber)
        }
        if (!ticketGate.isNullOrBlank()) {
            PureJson.appendKey(sb, "ticketGate")
            PureJson.appendString(sb, ticketGate)
        }
        if (!waitingRoom.isNullOrBlank()) {
            PureJson.appendKey(sb, "waitingRoom")
            PureJson.appendString(sb, waitingRoom)
        }
        if (!seatNumber.isNullOrBlank()) {
            PureJson.appendKey(sb, "seatNumber")
            PureJson.appendString(sb, seatNumber)
        }
        PureJson.appendKey(sb, "departureStationName")
        PureJson.appendString(sb, departureStationName)
        if (!arrivalStationName.isNullOrBlank()) {
            PureJson.appendKey(sb, "arrivalStationName")
            PureJson.appendString(sb, arrivalStationName)
        }
        PureJson.appendKey(sb, "departureTime")
        sb.append(departureTime)
        PureJson.appendKey(sb, "arrivalTime")
        sb.append(arrivalTime)
        if (!arrivalCityName.isNullOrBlank()) {
            PureJson.appendKey(sb, "arrivalCityName")
            PureJson.appendString(sb, arrivalCityName)
        }
        PureJson.appendKey(sb, "lastUpdatedTime")
        sb.append(lastUpdatedTime)
        PureJson.appendKey(sb, "stage")
        sb.append(stage)
        PureJson.appendKey(sb, "arrivalReminderTime")
        sb.append(0L)
        PureJson.appendKey(sb, "arrivalReminderTimeEnable")
        sb.append(0)
        PureJson.appendKey(sb, "weatherTypeArr")
        sb.append(0)
        PureJson.appendKey(sb, "weatherTempArr")
        sb.append(100)
        sb.append('}')
        return sb.toString()
    }
}

/** Flight item serialized to Samsung's `@Keep FlightWear` + `@Keep FlightDetail` JSON schema. */
data class FlightCardModel(
    val key: String,
    val flightNum: String,
    val flightStatus: String = "计划",
    val checkDesk: String? = null,
    val boardingGate: String? = null,
    val baggageId: String? = null,
    val flightCompany: String? = null,
    val depPlanTime: Long,
    val arrTime: Long = 0L,
    val depAirportName: String? = null,
    val depCityName: String? = null,
    val depAirportTerminal: String? = null,
    val arrAirportName: String? = null,
    val arrCityName: String? = null,
    val arrAirportTerminal: String? = null,
    val stage: Int = 3,
    val lastUpdatedTime: Long,
) {
    fun toWearJson(): String {
        val sb = StringBuilder(384)
        sb.append('{')
        PureJson.appendKey(sb, "key", first = true)
        PureJson.appendString(sb, key)
        PureJson.appendKey(sb, "flights")
        sb.append("[{")
        PureJson.appendKey(sb, "flightNum", first = true)
        PureJson.appendString(sb, flightNum)
        PureJson.appendKey(sb, "flightStatus")
        PureJson.appendString(sb, flightStatus)
        if (!checkDesk.isNullOrBlank()) {
            PureJson.appendKey(sb, "checkDesk")
            PureJson.appendString(sb, checkDesk)
        }
        if (!boardingGate.isNullOrBlank()) {
            PureJson.appendKey(sb, "boardingGate")
            PureJson.appendString(sb, boardingGate)
        }
        if (!baggageId.isNullOrBlank()) {
            PureJson.appendKey(sb, "baggageId")
            PureJson.appendString(sb, baggageId)
        }
        if (!flightCompany.isNullOrBlank()) {
            PureJson.appendKey(sb, "flightCompany")
            PureJson.appendString(sb, flightCompany)
        }
        PureJson.appendKey(sb, "depPlanTime")
        sb.append(depPlanTime)
        PureJson.appendKey(sb, "depReadyTime")
        sb.append(0L)
        PureJson.appendKey(sb, "depActualTime")
        sb.append(0L)
        PureJson.appendKey(sb, "depTimeType")
        sb.append(1)
        PureJson.appendKey(sb, "depTimeZone")
        PureJson.appendString(sb, "GMT+08:00")
        if (!depAirportName.isNullOrBlank()) {
            PureJson.appendKey(sb, "depAirportName")
            PureJson.appendString(sb, depAirportName)
        }
        if (!depCityName.isNullOrBlank()) {
            PureJson.appendKey(sb, "depCityName")
            PureJson.appendString(sb, depCityName)
        }
        if (!depAirportTerminal.isNullOrBlank()) {
            PureJson.appendKey(sb, "depAirportTerminal")
            PureJson.appendString(sb, depAirportTerminal)
        }
        PureJson.appendKey(sb, "arrTime")
        sb.append(arrTime)
        PureJson.appendKey(sb, "arrTimeType")
        sb.append(1)
        PureJson.appendKey(sb, "arrTimeZone")
        PureJson.appendString(sb, "GMT+08:00")
        if (!arrAirportName.isNullOrBlank()) {
            PureJson.appendKey(sb, "arrAirportName")
            PureJson.appendString(sb, arrAirportName)
        }
        if (!arrCityName.isNullOrBlank()) {
            PureJson.appendKey(sb, "arrCityName")
            PureJson.appendString(sb, arrCityName)
        }
        if (!arrAirportTerminal.isNullOrBlank()) {
            PureJson.appendKey(sb, "arrAirportTerminal")
            PureJson.appendString(sb, arrAirportTerminal)
        }
        PureJson.appendKey(sb, "stage")
        sb.append(stage)
        PureJson.appendKey(sb, "weatherTypeArr")
        sb.append(0)
        PureJson.appendKey(sb, "weatherTempArr")
        sb.append(100)
        PureJson.appendKey(sb, "lastUpdatedTime")
        sb.append(lastUpdatedTime)
        PureJson.appendKey(sb, "depCountryCode")
        PureJson.appendString(sb, "CN")
        PureJson.appendKey(sb, "arrCountryCode")
        PureJson.appendString(sb, "CN")
        PureJson.appendKey(sb, "changeStateFlag")
        sb.append(0)
        sb.append("}]}")
        return sb.toString()
    }
}

/** Ride-hailing / taxi item serialized to Samsung's `@Keep TaxiWear` JSON schema. */
data class TaxiCardModel(
    val key: String,
    val name: String = "",
    val carType: String = "",
    val carNumber: String,
    val phoneNumber: String = "",
    val displayPhoneNum: String = "",
    val carColor: String = "",
    val orderStatus: Int = 1,
) {
    fun toWearJson(): String {
        val sb = StringBuilder(192)
        sb.append('{')
        PureJson.appendKey(sb, "key", first = true)
        PureJson.appendString(sb, key)
        PureJson.appendKey(sb, "name")
        PureJson.appendString(sb, name)
        PureJson.appendKey(sb, "carType")
        PureJson.appendString(sb, carType)
        PureJson.appendKey(sb, "carNumber")
        PureJson.appendString(sb, carNumber)
        PureJson.appendKey(sb, "phoneNumber")
        PureJson.appendString(sb, phoneNumber)
        PureJson.appendKey(sb, "displayPhoneNum")
        PureJson.appendString(sb, displayPhoneNum)
        PureJson.appendKey(sb, "carColor")
        PureJson.appendString(sb, carColor)
        PureJson.appendKey(sb, "orderStatus")
        sb.append(orderStatus)
        sb.append('}')
        return sb.toString()
    }
}

/** Pure-JVM serializer/deserializer for IPC lists of [SReminderSyncEntry]. */
object SReminderEntryCodec {
    fun encodeList(entries: List<SReminderSyncEntry>): String {
        val sb = StringBuilder(entries.size * 256 + 16)
        sb.append('[')
        entries.forEachIndexed { idx, entry ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "k", first = true)
            PureJson.appendString(sb, entry.key)
            PureJson.appendKey(sb, "f")
            PureJson.appendString(sb, entry.featureName)
            PureJson.appendKey(sb, "c")
            PureJson.appendString(sb, entry.contentJson)
            PureJson.appendKey(sb, "s")
            PureJson.appendString(sb, entry.summary)
            PureJson.appendKey(sb, "u")
            sb.append(entry.updatedAtMs)
            PureJson.appendKey(sb, "e")
            sb.append(entry.expiresAtMs)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeList(json: String?): List<SReminderSyncEntry> {
        if (json.isNullOrBlank()) return emptyList()
        val parsed = runCatching { PureJson.parse(json) }.getOrNull() as? List<*> ?: return emptyList()
        val out = ArrayList<SReminderSyncEntry>(parsed.size)
        for (raw in parsed) {
            val map = raw as? Map<String, Any?> ?: continue
            val key = (map["k"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val feature = (map["f"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val content = (map["c"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val summary = (map["s"] as? String).orEmpty()
            val updatedAt = (map["u"] as? Number)?.toLong() ?: 0L
            val expiresAt = (map["e"] as? Number)?.toLong() ?: Long.MAX_VALUE
            out.add(
                SReminderSyncEntry(
                    key = key,
                    featureName = feature,
                    contentJson = content,
                    summary = summary,
                    updatedAtMs = updatedAt,
                    expiresAtMs = expiresAt,
                ),
            )
        }
        return out
    }
}

/** UI-facing live snapshot of the Samsung Assistant CN (`sreminder`) bridge state. */
data class SReminderBridgeSnapshot(
    val sreminderInstalled: Boolean = false,
    val hookConnected: Boolean = false,
    val watchConnected: Boolean = false,
    val watchNodeName: String? = null,
    val expressCount: Int = 0,
    val trainCount: Int = 0,
    val flightCount: Int = 0,
    val taxiCount: Int = 0,
    val lastSummary: String? = null,
    val lastSyncedAtMs: Long = 0L,
    val statusDetail: String? = null,
) {
    val totalActiveCount: Int
        get() = expressCount + trainCount + flightCount + taxiCount
}
