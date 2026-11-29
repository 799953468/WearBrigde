package com.alfred.wearbridge.extra

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.reflect.Array as JArray
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 小米运动健康写入 Hook。
 *
 * 模块 App 用 root 把队列文件放到小米运动健康的私有目录
 * `/data/data/com.mi.health/files/watchsleepdnd/queue.json`，然后发广播
 * `com.alfred.watchsleepdnd.ACTION_IMPORT_MIHEALTH`。这里在小米运动健康主进程里
 * 读取队列，反射构造它自己的数据对象，并调用 `FitnessDataRecorderImpl` 入库，
 * 这样序列化、聚合、云同步都走小米自己的逻辑。
 *
 * 结果写到 `/data/data/com.mi.health/files/watchsleepdnd/result.json`。
 */
object MiHealthSinkHook {

    private const val TAG = "[WatchSleepDnd]"
    private const val MI_PKG = "com.mi.health"
    const val ACTION_IMPORT = "com.alfred.watchsleepdnd.ACTION_IMPORT_MIHEALTH"
    private const val ACTION_SUMMARY_POKE = "com.alfred.watchsleepdnd.ACTION_SUMMARY_POKE"
    private const val QUEUE_FILE = "watchsleepdnd/queue.json"
    private const val RESULT_FILE = "watchsleepdnd/result.json"
    private const val STATE_FILE = "watchsleepdnd/state.json"
    private const val SID = "samsung_watch"
    private const val CHUNK = 1000
    private const val DAY = 86_400L

    private val importing = AtomicBoolean(false)

    fun install(lpparam: XC_LoadPackage.LoadPackageParam, application: Application) {
        if (lpparam.packageName != MI_PKG) return
        registerPokeReceiver(application)
        if (lpparam.processName != MI_PKG) {
            log("Mi Health sink hook installed in ${lpparam.processName} (summary poke only)")
            return
        }
        registerReceiver(application)
        log("Mi Health sink hook installed in ${lpparam.processName}")
    }

    /**
     * 摘要聚合的 SummaryConnector 只在写库的进程里注册（记录由 com.mi.health:device
     * 写入），主进程里调 SummarySyncManager 只会得到 "no database to update"。
     * 所以每个进程都注册一个广播接收器，让真正持有连接的进程去重建日报。
     */
    private fun registerPokeReceiver(application: Application) {
        val processName = application.applicationInfo.processName
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                runCatching { triggerSummarySync(application.classLoader) }
                    .onFailure { log("summary poke failed in $processName: $it") }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                application.registerReceiver(receiver, IntentFilter(ACTION_SUMMARY_POKE), Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                application.registerReceiver(receiver, IntentFilter(ACTION_SUMMARY_POKE))
            }
        }.onFailure { log("register poke receiver failed: $it") }
    }

    private fun triggerSummarySync(loader: ClassLoader) {
        val cls = Class.forName("com.xiaomi.fitness.aggregation.summary.SummarySyncManager", false, loader)
        val instance = cls.getDeclaredField("instance").apply { isAccessible = true }.get(null)
            ?: throw IllegalStateException("SummarySyncManager instance null")
        instance.javaClass
            .getMethod("doSummarySync", String::class.java, String::class.java)
            .invoke(instance, "recent_data_changed_broadcast", "watch_import")
    }

    private fun registerReceiver(application: Application) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                log("import requested by broadcast")
                triggerImport(application, "broadcast")
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                application.registerReceiver(receiver, IntentFilter(ACTION_IMPORT), Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                application.registerReceiver(receiver, IntentFilter(ACTION_IMPORT))
            }
        }.onFailure { log("register import receiver failed: $it") }
    }

    private fun triggerImport(application: Application, reason: String) {
        if (!importing.compareAndSet(false, true)) {
            log("import already running ($reason)")
            return
        }
        Thread({
            try {
                val result = importAll(application)
                File(application.filesDir, RESULT_FILE).writeText(result.toString(2), Charsets.UTF_8)
                log("import finished: $result")
            } catch (t: Throwable) {
                log("import failed: $t")
                runCatching {
                    File(application.filesDir, RESULT_FILE).writeText(
                        JSONObject().put("error", t.toString()).toString(2), Charsets.UTF_8
                    )
                }
            } finally {
                importing.set(false)
            }
        }, "WatchSleepDnd-Import").start()
    }

    private fun importAll(application: Application): JSONObject {
        val queueFile = File(application.filesDir, QUEUE_FILE)
        if (!queueFile.exists()) {
            return JSONObject().put("error", "queue file not found: ${queueFile.absolutePath}")
        }
        val queue = JSONObject(queueFile.readText(Charsets.UTF_8))
        val loader = application.classLoader
        val tzOffsetSec = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000
        val result = JSONObject().apply {
            put("startedAt", System.currentTimeMillis())
            put("tzOffsetSec", tzOffsetSec)
        }

        // 已导入过的时间点，只推送新数据：每批记录都会经 :device 进程转发给
        // com.xiaomi.healthkit（每 50 条约 1.5 秒），全量重推会把队列堵死。
        val state = loadState(application)

        // 活动阶段算法升级时，先清掉旧算法写进去的阶段行再全量重导，
        // 否则新旧阶段会在步数详情里重叠显示。
        runStep(result, "purgeStages") { purgeStagesIfNeeded(application, loader, queue, state) }

        val sleep = filterSleep(queue.optJSONArray("sleep"), state.optLong("sleep", 0))
        val hr = filterRows(queue.optJSONArray("hr"), state.optLong("hr", 0), 0)
        val spo2 = filterRows(queue.optJSONArray("spo2"), state.optLong("spo2", 0), 0)
        val steps = filterRows(queue.optJSONArray("steps"), state.optLong("steps", 0), 0)
        val stages = filterRows(queue.optJSONArray("activeStages"), state.optLong("activeStages", 0), 1, DAY)
        val mhIntensity = filterRows(queue.optJSONArray("mhIntensity"), state.optLong("mhIntensity", 0), 0, DAY)
        val validStand = filterRows(queue.optJSONArray("validStand"), state.optLong("validStand", 0), 0, DAY)
        val floors = filterRows(queue.optJSONArray("floors"), state.optLong("floors", 0), 0, DAY)
        val calories = filterRows(queue.optJSONArray("calories"), state.optLong("calories", 0), 0)
        val stress = filterRows(queue.optJSONArray("stress"), state.optLong("stress", 0), 0)

        runStep(result, "sleep") { recordSleep(loader, sleep, tzOffsetSec) }
        runStep(result, "hr") { recordHr(loader, hr, tzOffsetSec) }
        runStep(result, "spo2") { recordSpo2(loader, spo2, tzOffsetSec) }
        runStep(result, "steps") { recordSteps(loader, steps, tzOffsetSec) }
        runStep(result, "activeStages") { recordActiveStages(loader, stages, tzOffsetSec) }
        runStep(result, "stageDays") { touchStageDays(loader, queue, stages, tzOffsetSec) }
        runStep(result, "mhIntensity") { recordMhIntensity(loader, mhIntensity, tzOffsetSec) }
        runStep(result, "validStand") { recordValidStand(loader, validStand, tzOffsetSec) }
        runStep(result, "floors") { recordFloors(loader, floors, tzOffsetSec) }
        runStep(result, "calories") { recordCalories(loader, calories, tzOffsetSec) }
        runStep(result, "stress") { recordStress(loader, stress, tzOffsetSec) }

        state.put("sleep", maxOf(state.optLong("sleep"), maxField(queue.optJSONArray("sleep"), "wake")))
        state.put("hr", maxOf(state.optLong("hr"), maxTime(queue.optJSONArray("hr"), 0)))
        state.put("spo2", maxOf(state.optLong("spo2"), maxTime(queue.optJSONArray("spo2"), 0)))
        state.put("steps", maxOf(state.optLong("steps"), maxTime(queue.optJSONArray("steps"), 0)))
        state.put("activeStages", maxOf(state.optLong("activeStages"), maxTime(queue.optJSONArray("activeStages"), 1)))
        state.put("mhIntensity", maxOf(state.optLong("mhIntensity"), maxTime(queue.optJSONArray("mhIntensity"), 0)))
        state.put("validStand", maxOf(state.optLong("validStand"), maxTime(queue.optJSONArray("validStand"), 0)))
        state.put("floors", maxOf(state.optLong("floors"), maxTime(queue.optJSONArray("floors"), 0)))
        state.put("calories", maxOf(state.optLong("calories"), maxTime(queue.optJSONArray("calories"), 0)))
        state.put("stress", maxOf(state.optLong("stress"), maxTime(queue.optJSONArray("stress"), 0)))
        saveState(application, state)

        runCatching { scheduleSummarySync(application, loader) }
            .onSuccess { result.put("summarySync", it) }
            .onFailure { result.put("summarySync", "failed: $it") }

        result.put("finishedAt", System.currentTimeMillis())
        queueFile.delete()
        return result
    }

    // ------------------------------------------------------------ 增量过滤

    /**
     * 活动阶段（key = "dynamic"）换算法时，先按库里的实际行时间把旧阶段删掉，
     * 并把 state 里的时间点归零，后续过滤就会把新队列里的阶段全部重导一遍。
     * 队列里的 stageScheme 版本号与 state 一致时什么都不做。
     */
    private fun purgeStagesIfNeeded(
        application: Application,
        loader: ClassLoader,
        queue: JSONObject,
        state: JSONObject
    ): Int {
        val scheme = queue.optInt("stageScheme", 1)
        if (scheme <= state.optInt("stageScheme", 1)) return 0
        val dbFile = findFitnessData(application)
            ?: throw IllegalStateException("fitness_data not found")
        val times = ArrayList<Long>()
        // WAL 模式下只读打开也需要 -shm 写权限，直接用读写打开（只做查询）
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery(
                "SELECT time FROM step_record WHERE key='dynamic' AND sid=? AND isDeleted=0",
                arrayOf(SID)
            ).use { c ->
                while (c.moveToNext()) times.add(c.getLong(0))
            }
        }
        if (times.isNotEmpty()) {
            val itemCls = Class.forName("com.xiaomi.fit.fitness.export.data.item.ActiveStageItem", false, loader)
            val dailyCls = Class.forName("com.xiaomi.fit.fitness.export.data.item.DailyRecordItem", false, loader)
            val ctor = itemCls.getConstructor(
                java.lang.Long.TYPE, java.lang.Long.TYPE, Integer.TYPE,
                Integer::class.java, Integer.TYPE, Integer.TYPE
            )
            val setSid = dailyCls.getMethod("setSid", String::class.java)
            val recorder = recorder(loader)
            val arrayCls = JArray.newInstance(dailyCls, 0).javaClass
            val method = recorder.javaClass.getMethod("deleteDailyItems", String::class.java, arrayCls)
            var offset = 0
            while (offset < times.size) {
                val size = minOf(CHUNK, times.size - offset)
                val arg = JArray.newInstance(dailyCls, size)
                for (i in 0 until size) {
                    val t = times[offset + i]
                    val item = ctor.newInstance(t, t + 60L, 3, 0, 0, 0)
                    setSid.invoke(item, SID)
                    JArray.set(arg, i, item)
                }
                val ok = method.invoke(recorder, "dynamic", arg) as Boolean
                if (!ok) throw IllegalStateException("deleteDailyItems(dynamic) returned false")
                offset += size
            }
        }
        log("purged ${times.size} old active stages (scheme=$scheme)")
        state.put("activeStages", 0L)
        state.put("stageScheme", scheme)
        saveState(application, state)
        return times.size
    }

    /** 找到小米运动健康里写数据用的 fitness_data（位于 databases/<userId>/cn/ 下）。 */
    private fun findFitnessData(application: Application): File? {
        val root = File(application.dataDir, "databases")
        root.listFiles()?.forEach { userDir ->
            if (!userDir.isDirectory) return@forEach
            val f = File(File(userDir, "cn"), "fitness_data")
            if (f.exists()) return f
        }
        return null
    }

    private fun loadState(application: Application): JSONObject {
        val f = File(application.filesDir, STATE_FILE)
        return runCatching { JSONObject(f.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
    }

    private fun saveState(application: Application, state: JSONObject) {
        runCatching {
            File(application.filesDir, STATE_FILE).writeText(state.toString(), Charsets.UTF_8)
        }.onFailure { log("save import state failed: $it") }
    }

    /** 只保留 time 列晚于上次导入的记录（margin 让最近的数据可以重复写入）。 */
    private fun filterRows(arr: JSONArray?, sinceSec: Long, timeIndex: Int, marginSec: Long = 0L): JSONArray? {
        if (arr == null || sinceSec <= 0L) return arr
        val threshold = sinceSec - marginSec
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val row = arr.getJSONArray(i)
            if (row.getLong(timeIndex) > threshold) out.put(row)
        }
        return out
    }

    /** 睡眠记录还没结束前可能被重新计算，保留最近两天的。 */
    private fun filterSleep(arr: JSONArray?, sinceWake: Long): JSONArray? {
        if (arr == null || sinceWake <= 0L) return arr
        val threshold = sinceWake - 2 * DAY
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optLong("wake") > threshold) out.put(o)
        }
        return out
    }

    private fun maxTime(arr: JSONArray?, timeIndex: Int): Long {
        if (arr == null) return 0L
        var max = 0L
        for (i in 0 until arr.length()) {
            max = maxOf(max, arr.getJSONArray(i).getLong(timeIndex))
        }
        return max
    }

    private fun maxField(arr: JSONArray?, name: String): Long {
        if (arr == null) return 0L
        var max = 0L
        for (i in 0 until arr.length()) {
            max = maxOf(max, arr.getJSONObject(i).optLong(name, 0L))
        }
        return max
    }

    /**
     * 通知小米运动健康把新写入的记录聚合成首页/日报用的摘要表。
     *
     * 聚合在 com.xiaomi.healthkit 进程里跑：它只监听
     * `recent_data_changed_broadcast`，本进程直接调 SummarySyncManager 是空转
     * （日志 "no database to update"）。而且健康数据要经过它自己的增量同步才落库，
     * 所以隔一段时间重复发几次广播，等数据到位后自然会重建摘要。
     */
    private fun scheduleSummarySync(application: Application, loader: ClassLoader): String {
        val action = "recent_data_changed_broadcast"
        fun poke() {
            runCatching {
                application.sendBroadcast(
                    Intent(action).putExtra("reason_data_changed", "watch_import")
                )
            }.onFailure { log("summary broadcast failed: $it") }
            // 同时让本应用各进程里的接收器直接触发一次，负责写库的 :device 进程才真正有效
            runCatching {
                application.sendBroadcast(Intent(ACTION_SUMMARY_POKE).setPackage(MI_PKG))
            }
        }
        poke()
        Thread({
            repeat(19) {
                Thread.sleep(15_000)
                poke()
            }
            log("summary sync broadcast poked 20 times")
        }, "WatchSleepDnd-SummaryPoke").start()
        return "broadcast"
    }

    /**
     * 活动阶段存的是 step_record 里的 "dynamic" 键，而小米的摘要触发器只认
     * steps/floors/gait_data，所以单写活动阶段不会让当天的日报重建。这里对这些天
     * 重新写一条已有的步数记录（同 key+sid+time 会覆盖，数值不变），把日子标记成
     * 待聚合，摘要重建时才会带上 activeStageList。
     */
    private fun touchStageDays(
        loader: ClassLoader,
        queue: JSONObject,
        stages: JSONArray?,
        tzOffsetSec: Int
    ): Int {
        if (stages == null || stages.length() == 0) return 0
        val days = HashSet<Long>()
        for (i in 0 until stages.length()) {
            val start = stages.getJSONArray(i).getLong(0)
            days.add((start + tzOffsetSec) / DAY)
        }
        val all = queue.optJSONArray("steps") ?: return 0
        val best = HashMap<Long, JSONArray>()
        for (i in 0 until all.length()) {
            val row = all.getJSONArray(i)
            val day = (row.getLong(0) + tzOffsetSec) / DAY
            if (day !in days) continue
            val cur = best[day]
            if (cur == null || row.getInt(1) > cur.getInt(1)) best[day] = row
        }
        if (best.isEmpty()) return 0
        val arr = JSONArray()
        for (row in best.values) arr.put(row)
        return recordSteps(loader, arr, tzOffsetSec)
    }

    private fun runStep(result: JSONObject, name: String, block: () -> Int) {
        try {
            val count = block()
            result.put(name, JSONObject().put("ok", true).put("count", count))
            log("$name imported: $count")
        } catch (t: Throwable) {
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            result.put(name, JSONObject().put("ok", false).put("error", cause.toString()))
            log("$name import failed: $cause")
        }
    }

    // ------------------------------------------------------------ 睡眠

    private fun recordSleep(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val builderCls = Class.forName("com.xiaomi.fit.fitness.export.data.item.SleepSegmentReport\$Builder", false, loader)
        val reportCls = Class.forName("com.xiaomi.fit.fitness.export.data.item.SleepSegmentReport", false, loader)
        val itemCls = Class.forName("com.xiaomi.fit.data.common.data.daily.SleepStateItem", false, loader)
        val itemCtor = itemCls.getDeclaredConstructor(java.lang.Long.TYPE, java.lang.Long.TYPE, Integer.TYPE)
        val setSleepState = builderCls.getMethod("setSleepState", List::class.java)
        val build = builderCls.getMethod("build")
        val setTz = builderCls.getMethod("setTzIn15Min", Integer::class.java)
        val bedTime = builderCls.getMethod("bedTime", java.lang.Long.TYPE)
        val wakeupTime = builderCls.getMethod("wakeupTime", java.lang.Long.TYPE)
        val deviceBedTime = builderCls.getMethod("deviceBedTime", java.lang.Long::class.java)
        val deviceWakeupTime = builderCls.getMethod("deviceWakeupTime", java.lang.Long::class.java)
        val deepDur = builderCls.getMethod("deepSleepDuration", Integer.TYPE)
        val lightDur = builderCls.getMethod("lightSleepDuration", Integer.TYPE)
        val remDur = builderCls.getMethod("remDuration", Integer.TYPE)
        val sleepDur = builderCls.getMethod("sleepDuration", Integer.TYPE)
        val wakeCount = builderCls.getMethod("setWakeCount", Integer::class.java)
        val wakeDur = builderCls.getMethod("setWakeDuration", Integer::class.java)
        val efficiency = builderCls.getMethod("sleepEfficiency", Integer::class.java)
        val hrMethod = builderCls.getMethod("hr", Integer.TYPE, Integer.TYPE, Integer.TYPE)
        val spo2Method = builderCls.getMethod("spo2", Integer.TYPE, Integer.TYPE, Integer.TYPE)
        val breathMethod = builderCls.getMethod("avgBreathRate", Integer.TYPE)
        val hrvMethod = builderCls.getMethod(
            "hrv", java.lang.Long::class.java,
            Integer::class.java, Integer::class.java, Integer::class.java,
            Integer::class.java, Integer::class.java, Integer::class.java,
            Integer::class.java, Integer::class.java, Integer::class.java,
            Integer::class.java
        )

        val reports = ArrayList<Any>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val builder = builderCls.getDeclaredConstructor().newInstance()
            val tz = r.optInt("tzOffsetSec", tzOffsetSec) / 900
            val bed = r.getLong("bed")
            val wake = r.getLong("wake")
            setTz.invoke(builder, tz)
            bedTime.invoke(builder, bed)
            wakeupTime.invoke(builder, wake)
            deviceBedTime.invoke(builder, bed)
            deviceWakeupTime.invoke(builder, wake)
            deepDur.invoke(builder, r.optInt("deep"))
            lightDur.invoke(builder, r.optInt("light"))
            remDur.invoke(builder, r.optInt("rem"))
            sleepDur.invoke(builder, r.optInt("sleepMin"))
            wakeCount.invoke(builder, r.optInt("wakeCount"))
            wakeDur.invoke(builder, r.optInt("wakeMin"))
            if (!r.isNull("efficiency")) efficiency.invoke(builder, r.getInt("efficiency"))
            if (r.has("hrAvg")) {
                hrMethod.invoke(builder, r.getInt("hrAvg"), r.getInt("hrMax"), r.getInt("hrMin"))
            }
            if (r.has("spo2Avg")) {
                spo2Method.invoke(builder, r.getInt("spo2Avg"), r.getInt("spo2Max"), r.getInt("spo2Min"))
            }
            if (r.has("breathAvg")) breathMethod.invoke(builder, r.getInt("breathAvg"))
            if (r.has("hrvAvg")) {
                hrvMethod.invoke(
                    builder, r.optLong("hrvTime", wake),
                    r.getInt("hrvAvg"), r.getInt("hrvMin"), r.getInt("hrvMax"),
                    null, null, r.getInt("hrvStd"),
                    null, null, null, null
                )
            }
            val stages = r.optJSONArray("stages") ?: JSONArray()
            val items = ArrayList<Any>(stages.length())
            for (j in 0 until stages.length()) {
                val s = stages.getJSONArray(j)
                items.add(itemCtor.newInstance(s.getLong(0), s.getLong(1), s.getInt(2)))
            }
            setSleepState.invoke(builder, items)
            reports.add(build.invoke(builder))
        }

        val recorder = recorder(loader)
        val arrayCls = JArray.newInstance(reportCls, 0).javaClass
        val method = recorder.javaClass.getMethod(
            "recordSleepSegment", String::class.java, Integer.TYPE, arrayCls
        )
        val arg = JArray.newInstance(reportCls, reports.size)
        reports.forEachIndexed { i, v -> JArray.set(arg, i, v) }
        val ok = method.invoke(recorder, SID, tzOffsetSec, arg) as Boolean
        if (!ok) throw IllegalStateException("recordSleepSegment returned false")
        return reports.size
    }

    // ------------------------------------------------------------ 每日数据

    private fun recordHr(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.HrItem", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE, Integer.TYPE)
        return recordItems(loader, "recordDailyHr", cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(row.getLong(0), row.getInt(1))
        }
    }

    private fun recordSpo2(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.Spo2Item", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE, Integer.TYPE)
        val method = "recordDailySpo2"
        return recordItems(loader, method, cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(row.getLong(0), row.getInt(1))
        }
    }

    private fun recordSteps(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.StepItem", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE, Integer.TYPE, Integer.TYPE, java.lang.Float.TYPE)
        return recordItems(loader, "recordStep", cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(row.getLong(0), row.getInt(1), row.getInt(2), row.getDouble(3).toFloat())
        }
    }

    /** 活动阶段：步数详情页的阶段条；首页「活动时长」来自 MHStrengthItem。 */
    private fun recordActiveStages(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.ActiveStageItem", false, loader)
        val ctor = cls.getConstructor(
            java.lang.Long.TYPE, java.lang.Long.TYPE, Integer.TYPE,
            Integer::class.java, Integer.TYPE, Integer.TYPE
        )
        return recordItems(loader, "recordActiveStage", cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(
                row.getLong(0), row.getLong(1), row.getInt(2), row.getInt(3),
                row.getInt(4), row.getInt(5)
            )
        }
    }

    /** 中高强度活动：小米首页「活动时长」按这些分钟记录累计。 */
    private fun recordMhIntensity(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.MHStrengthItem", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE)
        return recordItems(loader, "recordMHStrength", cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(row.getLong(0))
        }
    }

    /** 有效站立：小米首页「活动次数」按有活动的整点小时计数。 */
    private fun recordValidStand(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.ValidStandItem", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE, java.lang.Long.TYPE)
        return recordItems(loader, "recordValidStand", cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(row.getLong(0), row.getLong(1))
        }
    }

    /** 楼层：3.61 起才有独立的 recordFloors；旧版本直接跳过。 */
    private fun recordFloors(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.FloorsItem", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE, Integer.TYPE)
        val recorder = recorder(loader)
        val arrayCls = JArray.newInstance(cls, 0).javaClass
        val method = runCatching {
            recorder.javaClass.getMethod("recordFloors", String::class.java, Integer.TYPE, arrayCls)
        }.getOrNull() ?: return 0
        var total = 0
        var offset = 0
        while (offset < arr.length()) {
            val size = minOf(CHUNK, arr.length() - offset)
            val arg = JArray.newInstance(cls, size)
            for (i in 0 until size) {
                val row = arr.getJSONArray(offset + i)
                JArray.set(arg, i, ctor.newInstance(row.getLong(0), row.getInt(1)))
            }
            val ok = method.invoke(recorder, SID, tzOffsetSec, arg) as Boolean
            if (!ok) throw IllegalStateException("recordFloors returned false")
            total += size
            offset += size
        }
        return total
    }

    private fun recordCalories(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.CaloriesItem", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE, java.lang.Float.TYPE)
        return recordItems(loader, "recordCalorie", cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(row.getLong(0), row.getDouble(1).toFloat())
        }
    }

    private fun recordStress(loader: ClassLoader, arr: JSONArray?, tzOffsetSec: Int): Int {
        if (arr == null || arr.length() == 0) return 0
        val cls = Class.forName("com.xiaomi.fit.fitness.export.data.item.StressItem", false, loader)
        val ctor = cls.getConstructor(java.lang.Long.TYPE, Integer.TYPE)
        return recordItems(loader, "recordDailyStress", cls, arr, tzOffsetSec) { row ->
            ctor.newInstance(row.getLong(0), row.getInt(1))
        }
    }

    private fun recordItems(
        loader: ClassLoader,
        recorderMethod: String,
        itemCls: Class<*>,
        arr: JSONArray,
        tzOffsetSec: Int,
        toItem: (JSONArray) -> Any
    ): Int {
        val recorder = recorder(loader)
        val arrayCls = JArray.newInstance(itemCls, 0).javaClass
        val method = recorder.javaClass.getMethod(
            recorderMethod, String::class.java, Integer.TYPE, arrayCls
        )
        var total = 0
        var offset = 0
        while (offset < arr.length()) {
            val size = minOf(CHUNK, arr.length() - offset)
            val arg = JArray.newInstance(itemCls, size)
            for (i in 0 until size) {
                JArray.set(arg, i, toItem(arr.getJSONArray(offset + i)))
            }
            val ok = method.invoke(recorder, SID, tzOffsetSec, arg) as Boolean
            if (!ok) throw IllegalStateException("$recorderMethod returned false")
            total += size
            offset += size
        }
        return total
    }

    private fun recorder(loader: ClassLoader): Any {
        val implCls = Class.forName("com.xiaomi.fit.fitness.impl.FitnessDataRecorderImpl", false, loader)
        val companion = implCls.getField("Companion").get(null)
        return companion.javaClass.getMethod("getInstance").invoke(companion)
            ?: throw IllegalStateException("FitnessDataRecorderImpl.getInstance() null")
    }

    private fun log(msg: String) {
        XposedBridge.log("$TAG $msg")
    }
}
