package com.alfred.wearbridge.core.sreminder

import com.alfred.wearbridge.core.live.LiveUpdateClassifier
import com.alfred.wearbridge.core.live.RawNotificationInput
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Pure-JVM parser that extracts structured express-delivery (快递/取件码) and itinerary
 * (火车高铁/航班/网约车) cards from Xiaomi HyperOS Focus Notifications (`miui.focus.param`) as well
 * as standard notifications from HyperOS 智能助理 (`com.miui.personalassistant`), Xiaomi SMS, and
 * mainstream China delivery / travel / ride-hailing apps.
 *
 * Output entries conform 1:1 to Samsung Assistant CN (`com.samsung.android.app.sreminder`) watch
 * sync models (`PkgTrackingWear`, `TrainWear`, `FlightWear`, `TaxiWear`).
 */
object HyperOsAssistantParser {
    private const val EXPRESS_TTL_MS = 72L * 60 * 60 * 1000L
    private const val TRIP_TTL_MS = 36L * 60 * 60 * 1000L
    private const val TAXI_TTL_MS = 30L * 60 * 1000L

    private val EXPRESS_PACKAGES = setOf(
        "com.cainiao.wireless",
        "com.sf.activity",
        "com.jingdong.app.mall",
        "com.taobao.taobao",
        "com.xunmeng.pinduoduo",
        "com.fcbox.hivebox",
        "com.zto.express",
        "com.yto.express",
        "com.sto.express",
        "com.yunda.express",
        "com.jtexpress.cn",
        "com.kingdee.kuaidi100",
        "com.kuaidi100.client",
    )

    private val TRAIN_PACKAGES = setOf(
        "com.MobileTicket",
        "com.gtgj.view",
        "com.huoli.gtgj",
    )

    private val FLIGHT_PACKAGES = setOf(
        "com.umetrip.android.msky.app",
        "com.veryzhun.vj",
        "com.rytong.airchina",
        "com.ceair.app",
        "com.csair.mbp",
        "com.hnair.app",
    )

    private val MIXED_TRAVEL_PACKAGES = setOf(
        "ctrip.android.view",
        "com.Qunar",
        "com.taobao.trip",
        "com.tongcheng.android",
        "com.miui.personalassistant",
        "com.xiaomi.aiasst.service",
        "com.android.mms",
        "com.android.calendar",
    )

    private val TAXI_PACKAGES = setOf(
        "com.sdu.didi.psnger",
        "com.didapinche.booking",
        "com.t3go.passenger",
        "cn.caocaokeji.user",
        "com.autonavi.minimap",
        "com.baidu.BaiduMap",
        "com.ruqi.travel",
        "com.sankuai.meituan",
    )

    private val KNOWN_COURIERS: List<Pair<String, String>> = listOf(
        "顺丰" to "顺丰速运",
        "中通" to "中通快递",
        "圆通" to "圆通速递",
        "申通" to "申通快递",
        "韵达" to "韵达快递",
        "极兔" to "极兔速递",
        "京东" to "京东物流",
        "EMS" to "邮政EMS",
        "邮政" to "中国邮政",
        "德邦" to "德邦快递",
        "菜鸟" to "菜鸟驿站",
        "丰巢" to "丰巢快递柜",
        "兔喜" to "兔喜生活",
        "妈妈驿站" to "妈妈驿站",
        "跨越" to "跨越速运",
        "丹鸟" to "丹鸟物流",
    )

    private val AIRLINE_PREFIX_MAP: Map<String, String> = mapOf(
        "CA" to "中国国航",
        "MU" to "东方航空",
        "CZ" to "南方航空",
        "HU" to "海南航空",
        "ZH" to "深圳航空",
        "MF" to "厦门航空",
        "3U" to "四川航空",
        "FM" to "上海航空",
        "SC" to "山东航空",
        "HO" to "吉祥航空",
        "9C" to "春秋航空",
        "GS" to "天津航空",
        "EU" to "成都航空",
        "KN" to "中国联航",
        "PN" to "西部航空",
        "JD" to "首都航空",
        "G5" to "华夏航空",
        "8L" to "祥鹏航空",
        "TV" to "西藏航空",
        "GJ" to "长龙航空",
        "NS" to "河北航空",
        "QW" to "青岛航空",
    )

    private val PICKUP_CODE_REGEX = Regex(
        """(?:取件码|提货码|取货码|凭码|取件编号|取件密码|验证码|开柜码)[：:\s为是]*([A-Za-z0-9]{1,4}(?:-[A-Za-z0-9]{1,4}){1,3}|[A-Za-z]?\d{4,8})""",
    )
    private val TRACKING_NO_REGEX = Regex(
        """(?:运单号|快递单号|单号|包裹号)[：:\s]*([A-Za-z]{0,4}\d{8,18})|\b((?:SF|YT|JT|JD|ZTO|STO|YD|EMS|DB)[A-Z0-9]{8,16})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val PICKUP_ADDRESS_REGEX = Regex(
        """(?:已到达|已放入|已存放在|已暂存至|投递至|放置于|到|在)([^，。,！!\n]{0,24}(?:菜鸟驿站|丰巢快递柜|妈妈驿站|兔喜生活|快递柜|驿站|代收点|服务站|收发室|自提点|菜鸟|丰巢|兔喜))""",
    )

    private val TRAIN_NO_REGEX = Regex("""(?<![A-Za-z0-9])([GDCZTKYL]\d{1,4})(?![A-Za-z0-9])""")
    private val TRAIN_ROUTE_REGEX = Regex("""([\u4e00-\u9fa5]{2,8}站?)\s*(?:[-—–→>至到]|开往)\s*([\u4e00-\u9fa5]{2,8}站?)""")
    private val TICKET_GATE_REGEX = Regex("""(?:检票口|检票)[：:\s]*([A-Za-z0-9\-一二三四五六七八九十东西南北ABab]{1,8})""")
    private val WAITING_ROOM_REGEX = Regex("""(候车[室厅区][^，。,；;\s]{0,8}|[0-9A-Za-z一二三四五六七八九十]+候车[室厅区])""")
    private val SEAT_NO_REGEX = Regex("""(\d{1,2}车\s*\d{1,3}[A-Fa-f]?(?:上铺|中铺|下铺|座|号|铺)?)""")
    private val RESERVATION_NO_REGEX = Regex("""(?:订单号|取票号)[：:\s]*([E]\d{8,12})""")

    private val FLIGHT_NO_REGEX = Regex(
        """(?<![A-Za-z0-9])((?:CA|MU|CZ|HU|ZH|MF|3U|FM|SC|HO|9C|GS|EU|KN|PN|JD|G5|8L|TV|GJ|NS|QW|DZ|BK|DR|AQ|UQ|FU|GX|GT|9H|Y8)\d{3,4})(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val BOARDING_GATE_REGEX = Regex("""(?:登机口)[：:\s]*([A-Za-z0-9\-]{1,6})""")
    private val CHECKIN_DESK_REGEX = Regex("""(?:值机柜台|值机口|值机区)[：:\s]*([A-Za-z0-9\-/]{1,10})""")
    private val BAGGAGE_REGEX = Regex("""(?:行李转盘|行李提取)[：:\s]*([A-Za-z0-9\-]{1,6})""")
    private val TERMINAL_REGEX = Regex("""(?<![A-Za-z0-9])(T[1-5]|S[1-2])(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)

    private val PLATE_REGEX = Regex(
        """([京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-Z][·•\-\s]?[A-HJ-NP-Z0-9]{5,6})""",
    )
    private val CAR_COLOR_REGEX = Regex("""(白色|黑色|银色|灰色|蓝色|红色|绿色|金色|棕色|香槟色|深灰|浅蓝|珍珠白)""")

    private val DATE_TIME_REGEX = Regex("""(?:(\d{4})[-/年])?(\d{1,2})[-/月](\d{1,2})日?\s*(\d{1,2})[:：](\d{2})""")
    private val TIME_ONLY_REGEX = Regex("""\b(\d{1,2})[:：](\d{2})\b""")

    /**
     * Parses [input] into a Samsung Assistant watch sync entry, or returns `null` if the
     * notification is not an express / train / flight / taxi card.
     */
    fun parse(input: RawNotificationInput, nowMs: Long = input.postTimeMs): SReminderSyncEntry? {
        if (LiveUpdateClassifier.isLoopbackOrExcluded(input)) return null
        val pkg = input.packageName.trim()
        if (pkg == "com.samsung.android.app.sreminder") return null

        val focusFields = LiveUpdateClassifier.parseMiuiFocusParam(input.miuiFocusParamJson)
        val isHyperOsFocus = input.miuiFocusEnable ||
            input.hasMiuiFocusExtra ||
            !input.miuiFocusParamJson.isNullOrBlank() ||
            !input.miuiFocusTicker.isNullOrBlank()

        val title = firstNonBlank(focusFields.title, input.title, input.miuiFocusTicker).orEmpty()
        val body = listOfNotNull(
            focusFields.content,
            input.bigText,
            input.text,
            input.subText,
            focusFields.subText,
            input.miuiFocusTicker,
        ).distinct().joinToString(" ").trim()
        val combined = "$title $body".trim()
        if (combined.isBlank()) return null

        val ts = if (nowMs > 0L) nowMs else System.currentTimeMillis()
        val business = focusFields.business.orEmpty().lowercase(Locale.ROOT)

        // 1. Flight check (explicit flight numbers or flight apps / keywords)
        if (isFlightCandidate(pkg, business, combined)) {
            parseFlight(pkg, title, body, combined, ts)?.let { return it }
        }

        // 2. Train / high-speed rail check
        if (isTrainCandidate(pkg, business, combined)) {
            parseTrain(pkg, title, body, combined, ts)?.let { return it }
        }

        // 3. Express / parcel / pickup code check
        if (isExpressCandidate(pkg, business, combined)) {
            parseExpress(pkg, title, body, combined, ts)?.let { return it }
        }

        // 4. Ride-hailing / taxi check (require HyperOS focus or ongoing or taxi package + plate)
        if (isTaxiCandidate(pkg, business, combined, isHyperOsFocus || input.isOngoing)) {
            parseTaxi(title, body, combined, ts)?.let { return it }
        }

        return null
    }

    /** Creates sample express + train cards so the user can verify end-to-end watch rendering. */
    fun buildSampleExpressEntry(nowMs: Long = System.currentTimeMillis()): SReminderSyncEntry {
        val model = ExpressCardModel(
            clientDatabaseId = 900_001L,
            pkgNumber = "SF202612180001",
            pkgName = "WearBridge 测试快递",
            pkgStatus = SReminderBridgeContract.PKG_STATUS_PICKUP_READY,
            companyName = "顺丰速运",
            lastModifyTime = nowMs,
            trackInfo = "快件已到达菜鸟驿站，凭取件码 12-3-4567 领取",
            latestTrackTime = formatTrackTime(nowMs),
            pickUpCode = "12-3-4567",
            pickUpAddress = "小区东门菜鸟驿站",
            isFinished = false,
        )
        return SReminderSyncEntry(
            key = model.pkgNumber,
            featureName = SReminderBridgeContract.FEATURE_EXPRESS,
            contentJson = model.toWearJson(),
            summary = "顺丰速运 · 取件码 12-3-4567",
            updatedAtMs = nowMs,
            expiresAtMs = nowMs + EXPRESS_TTL_MS,
        )
    }

    fun buildSampleTrainEntry(nowMs: Long = System.currentTimeMillis()): SReminderSyncEntry {
        val depMs = nowMs + 2L * 60 * 60 * 1000L
        val arrMs = depMs + 4L * 60 * 60 * 1000L
        val model = TrainCardModel(
            key = "hyperos_train_G1234_test",
            trainNo = "G1234",
            ticketGate = "12A",
            waitingRoom = "二楼候车厅",
            seatNumber = "05车03A号",
            departureStationName = "北京南",
            arrivalStationName = "上海虹桥",
            departureTime = depMs,
            arrivalTime = arrMs,
            arrivalCityName = "上海",
            lastUpdatedTime = nowMs,
            stage = computeTrainStage(depMs, arrMs, nowMs),
        )
        return SReminderSyncEntry(
            key = model.key,
            featureName = SReminderBridgeContract.FEATURE_TRAIN,
            contentJson = model.toWearJson(),
            summary = "G1234 北京南 → 上海虹桥 · 检票口 12A",
            updatedAtMs = nowMs,
            expiresAtMs = arrMs + 2L * 60 * 60 * 1000L,
        )
    }

    private fun isExpressCandidate(pkg: String, business: String, combined: String): Boolean {
        if (business.contains("express") || business.contains("parcel") || business.contains("package") || business.contains("logistics")) {
            return true
        }
        val hasExpressKeyword = containsAny(
            combined,
            "取件码", "提货码", "取货码", "驿站", "快递柜", "丰巢", "快递", "包裹", "派送中", "已签收", "运单号", "快件", "揽收",
        )
        if (!hasExpressKeyword) return false
        // Exclude pure food-delivery notifications so Meituan/Eleme stay on Now Bar rather than parcel list.
        if (containsAny(combined, "外卖", "骑手", "出餐", "取餐码", "奶茶", "咖啡") &&
            !containsAny(combined, "快递", "驿站", "丰巢", "运单", "包裹")
        ) {
            return false
        }
        return pkg in EXPRESS_PACKAGES ||
            pkg in MIXED_TRAVEL_PACKAGES ||
            PICKUP_CODE_REGEX.containsMatchIn(combined) ||
            TRACKING_NO_REGEX.containsMatchIn(combined)
    }

    private fun parseExpress(
        pkg: String,
        title: String,
        body: String,
        combined: String,
        nowMs: Long,
    ): SReminderSyncEntry? {
        val pickupCode = PICKUP_CODE_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val trackingMatch = TRACKING_NO_REGEX.find(combined)
        val rawTrackingNo = trackingMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            ?: trackingMatch?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }

        // Require at least a pickup code, a tracking number, or a known express app with logistics status.
        if (pickupCode == null && rawTrackingNo == null && pkg !in EXPRESS_PACKAGES) {
            return null
        }

        val courier = detectCourier(pkg, combined)
        val pickupAddress = PICKUP_ADDRESS_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val status = inferPkgStatus(combined, pickupCode != null)
        val isFinished = status == SReminderBridgeContract.PKG_STATUS_SIGNED

        val pkgNumber = rawTrackingNo?.uppercase(Locale.ROOT)
            ?: pickupCode?.let { "HYP_${courier.hashCode().and(0xFFFF)}_$it" }
            ?: "HYP_${abs((pkg + title).hashCode())}"

        val pkgName = when {
            title.isNotBlank() && !title.contains(pkgNumber) -> title.take(40)
            pickupCode != null -> "${courier}待取件"
            else -> "${courier}包裹"
        }

        val trackInfo = body.ifBlank { title }.take(140)
        val model = ExpressCardModel(
            clientDatabaseId = 800_000L + (abs(pkgNumber.hashCode()) % 100_000L),
            pkgNumber = pkgNumber,
            pkgName = pkgName,
            pkgStatus = status,
            companyName = courier,
            lastModifyTime = nowMs,
            trackInfo = trackInfo,
            latestTrackTime = formatTrackTime(nowMs),
            pickUpCode = pickupCode,
            pickUpAddress = pickupAddress,
            isFinished = isFinished,
        )

        val summary = buildString {
            append(courier)
            if (pickupCode != null) {
                append(" · 取件码 ").append(pickupCode)
            } else {
                append(" · ").append(pkgStatusLabel(status))
            }
        }
        return SReminderSyncEntry(
            key = model.pkgNumber,
            featureName = SReminderBridgeContract.FEATURE_EXPRESS,
            contentJson = model.toWearJson(),
            summary = summary,
            updatedAtMs = nowMs,
            expiresAtMs = if (isFinished) nowMs + 2L * 60 * 60 * 1000L else nowMs + EXPRESS_TTL_MS,
        )
    }

    private fun isTrainCandidate(pkg: String, business: String, combined: String): Boolean {
        if (business.contains("train") || business.contains("rail")) return true
        val hasTrainNo = TRAIN_NO_REGEX.containsMatchIn(combined)
        val hasTrainKeyword = containsAny(combined, "高铁", "动车", "列车", "火车", "车次", "检票口", "候车", "12306", "发车")
        return (hasTrainNo && hasTrainKeyword) || (pkg in TRAIN_PACKAGES && (hasTrainNo || hasTrainKeyword))
    }

    private fun parseTrain(
        pkg: String,
        title: String,
        body: String,
        combined: String,
        nowMs: Long,
    ): SReminderSyncEntry? {
        val trainNo = TRAIN_NO_REGEX.find(combined)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
            ?: return null
        val routeMatch = TRAIN_ROUTE_REGEX.find(combined)
        val depStation = routeMatch?.groupValues?.getOrNull(1)?.removeSuffix("站")?.trim()
            ?.takeIf { it.isNotBlank() } ?: "出发站"
        val arrStation = routeMatch?.groupValues?.getOrNull(2)?.removeSuffix("站")?.trim()
            ?.takeIf { it.isNotBlank() }

        val ticketGate = TICKET_GATE_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val waitingRoom = WAITING_ROOM_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val seatNumber = SEAT_NO_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val reservationNo = RESERVATION_NO_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()

        val times = extractTimestamps(combined, nowMs)
        val depTime = times.firstOrNull() ?: (nowMs + 60L * 60 * 1000L)
        val arrTime = times.getOrNull(1)?.takeIf { it > depTime } ?: (depTime + 2L * 60 * 60 * 1000L)

        val dayBucket = formatDayBucket(depTime)
        val key = "hyperos_train_${trainNo}_$dayBucket"
        val stage = computeTrainStage(depTime, arrTime, nowMs)

        val model = TrainCardModel(
            key = key,
            trainNo = trainNo,
            reservationNumber = reservationNo,
            ticketGate = ticketGate,
            waitingRoom = waitingRoom,
            seatNumber = seatNumber,
            departureStationName = depStation,
            arrivalStationName = arrStation,
            departureTime = depTime,
            arrivalTime = arrTime,
            arrivalCityName = arrStation?.removeSuffix("东")?.removeSuffix("西")?.removeSuffix("南")?.removeSuffix("北"),
            lastUpdatedTime = nowMs,
            stage = stage,
        )

        val summary = buildString {
            append(trainNo).append(' ').append(depStation)
            if (!arrStation.isNullOrBlank()) append(" → ").append(arrStation)
            if (!ticketGate.isNullOrBlank()) append(" · 检票口 ").append(ticketGate)
            else if (!seatNumber.isNullOrBlank()) append(" · ").append(seatNumber)
        }
        return SReminderSyncEntry(
            key = key,
            featureName = SReminderBridgeContract.FEATURE_TRAIN,
            contentJson = model.toWearJson(),
            summary = summary,
            updatedAtMs = nowMs,
            expiresAtMs = maxOf(arrTime + 2L * 60 * 60 * 1000L, nowMs + TRIP_TTL_MS),
        )
    }

    private fun isFlightCandidate(pkg: String, business: String, combined: String): Boolean {
        if (business.contains("flight") || business.contains("air")) return true
        val hasFlightNo = FLIGHT_NO_REGEX.containsMatchIn(combined)
        val hasFlightKeyword = containsAny(combined, "航班", "登机口", "值机", "起飞", "航站楼", "机场", "行李转盘", "登机")
        return (hasFlightNo && hasFlightKeyword) || (pkg in FLIGHT_PACKAGES && (hasFlightNo || hasFlightKeyword))
    }

    private fun parseFlight(
        pkg: String,
        title: String,
        body: String,
        combined: String,
        nowMs: Long,
    ): SReminderSyncEntry? {
        val flightNum = FLIGHT_NO_REGEX.find(combined)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
            ?: return null
        val prefix = flightNum.take(2)
        val airline = AIRLINE_PREFIX_MAP[prefix]

        val routeMatch = TRAIN_ROUTE_REGEX.find(combined)
        val depName = routeMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val arrName = routeMatch?.groupValues?.getOrNull(2)?.trim()?.takeIf { it.isNotBlank() }

        val terminals = TERMINAL_REGEX.findAll(combined).map { it.groupValues[1].uppercase(Locale.ROOT) }.toList()
        val boardingGate = BOARDING_GATE_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val checkDesk = CHECKIN_DESK_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val baggageId = BAGGAGE_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()

        val times = extractTimestamps(combined, nowMs)
        val depTime = times.firstOrNull() ?: (nowMs + 2L * 60 * 60 * 1000L)
        val arrTime = times.getOrNull(1)?.takeIf { it > depTime } ?: (depTime + 2L * 60 * 60 * 1000L)

        val status = when {
            containsAny(combined, "已到达", "已落地", "到达") -> "到达"
            containsAny(combined, "已起飞", "飞行中") -> "起飞"
            containsAny(combined, "正在登机", "开始登机", "催促登机") -> "登机"
            containsAny(combined, "延误") -> "延误"
            containsAny(combined, "取消") -> "取消"
            containsAny(combined, "值机") -> "值机"
            else -> "计划"
        }
        val stage = when (status) {
            "到达" -> 6
            "起飞" -> 5
            "登机" -> 4
            "值机" -> 3
            else -> if (depTime - nowMs > 24L * 60 * 60 * 1000L) 1 else 2
        }

        val dayBucket = formatDayBucket(depTime)
        val key = "hyperos_flight_${flightNum}_$dayBucket"
        val model = FlightCardModel(
            key = key,
            flightNum = flightNum,
            flightStatus = status,
            checkDesk = checkDesk,
            boardingGate = boardingGate,
            baggageId = baggageId,
            flightCompany = airline,
            depPlanTime = depTime,
            arrTime = arrTime,
            depAirportName = depName,
            depCityName = depName?.removeSuffix("机场")?.removeSuffix("国际"),
            depAirportTerminal = terminals.getOrNull(0),
            arrAirportName = arrName,
            arrCityName = arrName?.removeSuffix("机场")?.removeSuffix("国际"),
            arrAirportTerminal = terminals.getOrNull(1),
            stage = stage,
            lastUpdatedTime = nowMs,
        )

        val summary = buildString {
            append(flightNum)
            if (!depName.isNullOrBlank()) {
                append(' ').append(depName)
                if (!arrName.isNullOrBlank()) append(" → ").append(arrName)
            }
            if (!boardingGate.isNullOrBlank()) append(" · 登机口 ").append(boardingGate)
            else append(" · ").append(status)
        }
        return SReminderSyncEntry(
            key = key,
            featureName = SReminderBridgeContract.FEATURE_FLIGHT,
            contentJson = model.toWearJson(),
            summary = summary,
            updatedAtMs = nowMs,
            expiresAtMs = maxOf(arrTime + 3L * 60 * 60 * 1000L, nowMs + TRIP_TTL_MS),
        )
    }

    private fun isTaxiCandidate(
        pkg: String,
        business: String,
        combined: String,
        isLiveOrOngoing: Boolean,
    ): Boolean {
        if (!isLiveOrOngoing) return false
        if (business.contains("taxi") || business.contains("ride")) return true
        if (pkg !in TAXI_PACKAGES && pkg != "com.miui.personalassistant") return false
        return PLATE_REGEX.containsMatchIn(combined) &&
            containsAny(combined, "打车", "快车", "专车", "网约车", "司机", "接驾", "上车", "行程中", "距您", "到达上车点")
    }

    private fun parseTaxi(
        title: String,
        body: String,
        combined: String,
        nowMs: Long,
    ): SReminderSyncEntry? {
        val plate = PLATE_REGEX.find(combined)?.groupValues?.getOrNull(1)
            ?.replace(" ", "")?.trim() ?: return null
        val color = CAR_COLOR_REGEX.find(combined)?.groupValues?.getOrNull(1).orEmpty()
        val orderStatus = when {
            containsAny(combined, "行程中", "送往", "预计到达") -> 2
            containsAny(combined, "已到达", "请上车", "等待上车") -> 1
            else -> 0
        }
        val model = TaxiCardModel(
            key = plate,
            name = title.take(24),
            carType = body.take(28),
            carNumber = plate,
            carColor = color,
            orderStatus = orderStatus,
        )
        return SReminderSyncEntry(
            key = plate,
            featureName = SReminderBridgeContract.FEATURE_TAXI,
            contentJson = model.toWearJson(),
            summary = "$plate · ${title.ifBlank { "网约车行程" }}",
            updatedAtMs = nowMs,
            expiresAtMs = nowMs + TAXI_TTL_MS,
        )
    }

    internal fun computeTrainStage(depTime: Long, arrTime: Long, nowMs: Long): Int {
        val effectiveArr = if (arrTime > depTime) arrTime else depTime + 2L * 60 * 60 * 1000L
        return when {
            nowMs < depTime - 86_400_000L -> 1
            nowMs < depTime - 10_800_000L -> 2
            nowMs < depTime - 3_600_000L -> 3
            nowMs < depTime -> 4
            nowMs < effectiveArr -> 5
            nowMs < effectiveArr + 3_600_000L -> 7
            else -> 8
        }
    }

    private fun detectCourier(pkg: String, combined: String): String {
        for ((needle, name) in KNOWN_COURIERS) {
            if (combined.contains(needle, ignoreCase = true)) return name
        }
        return when (pkg) {
            "com.sf.activity" -> "顺丰速运"
            "com.cainiao.wireless" -> "菜鸟驿站"
            "com.jingdong.app.mall" -> "京东物流"
            "com.fcbox.hivebox" -> "丰巢快递柜"
            else -> "快递包裹"
        }
    }

    private fun inferPkgStatus(combined: String, hasPickupCode: Boolean): Int = when {
        containsAny(combined, "已签收", "已领取", "已完成提货", "已取件") ->
            SReminderBridgeContract.PKG_STATUS_SIGNED
        hasPickupCode || containsAny(combined, "待取件", "驿站", "快递柜", "代收点", "丰巢", "取件码", "已暂存") ->
            SReminderBridgeContract.PKG_STATUS_PICKUP_READY
        containsAny(combined, "派送中", "正在派件", "派件中", "快递员正在为您派送") ->
            SReminderBridgeContract.PKG_STATUS_DELIVERING
        containsAny(combined, "运输中", "到达", "发往", "已发出", "干线") ->
            SReminderBridgeContract.PKG_STATUS_IN_TRANSIT
        else -> SReminderBridgeContract.PKG_STATUS_ORDERED
    }

    private fun pkgStatusLabel(status: Int): String = when (status) {
        SReminderBridgeContract.PKG_STATUS_SIGNED -> "已签收"
        SReminderBridgeContract.PKG_STATUS_PICKUP_READY -> "待取件"
        SReminderBridgeContract.PKG_STATUS_DELIVERING -> "派送中"
        SReminderBridgeContract.PKG_STATUS_IN_TRANSIT -> "运输中"
        else -> "已揽件"
    }

    private fun extractTimestamps(text: String, nowMs: Long): List<Long> {
        val tz = TimeZone.getTimeZone("GMT+08:00")
        val nowCal = Calendar.getInstance(tz).apply { timeInMillis = nowMs }
        val results = mutableListOf<Long>()

        for (match in DATE_TIME_REGEX.findAll(text)) {
            val year = match.groupValues[1].toIntOrNull() ?: nowCal.get(Calendar.YEAR)
            val month = match.groupValues[2].toIntOrNull() ?: continue
            val day = match.groupValues[3].toIntOrNull() ?: continue
            val hour = match.groupValues[4].toIntOrNull() ?: continue
            val minute = match.groupValues[5].toIntOrNull() ?: continue
            if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) continue
            val cal = Calendar.getInstance(tz).apply {
                set(year, month - 1, day, hour, minute, 0)
                set(Calendar.MILLISECOND, 0)
            }
            results.add(cal.timeInMillis)
        }
        if (results.isNotEmpty()) return results

        for (match in TIME_ONLY_REGEX.findAll(text)) {
            val hour = match.groupValues[1].toIntOrNull() ?: continue
            val minute = match.groupValues[2].toIntOrNull() ?: continue
            if (hour !in 0..23 || minute !in 0..59) continue
            val cal = Calendar.getInstance(tz).apply {
                timeInMillis = nowMs
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            results.add(cal.timeInMillis)
        }
        return results
    }

    private fun formatTrackTime(timeMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        fmt.timeZone = TimeZone.getTimeZone("GMT+08:00")
        return fmt.format(Date(timeMs))
    }

    private fun formatDayBucket(timeMs: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.CHINA)
        fmt.timeZone = TimeZone.getTimeZone("GMT+08:00")
        return fmt.format(Date(timeMs))
    }

    private fun containsAny(haystack: String, vararg needles: String): Boolean =
        needles.any { haystack.contains(it, ignoreCase = true) }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()
}
