package com.songi.timetracker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * 사용시간 스냅샷 갱신 + 시트(DeviceUsage) 자동 전송 규칙 (v2.0 ~ v2.3).
 *
 *  - 매일 저녁 9시(21:00, Asia/Seoul) 정각 알람(SendSchedule → DailySendReceiver → SendWorker)으로
 *    그날 사용시간을 시트로 자동 전송한다. (아이들이 누르는 수동 전송 버튼은 없다)
 *  - v2.3 실시간 공유: 화면 꺼질 때(ScreenOffWorker) · 15분 주기(PeriodicWorker) · 앱 열기(MainActivity)
 *    에는 당일 누적 사용시간을 DeviceUsage 시트로 '조용히' upsert 해 다른 기기가 최신 시간을 읽게 한다.
 *    — (날짜·아이·기기) 1행 upsert 이고 전송 완료 표시(prefs.markSent)를 남기지 않아
 *      21:00 정각 최종 전송 · 정산내역(Records 무변경)에 영향을 주지 않는다.
 *  - 21:00 이후 아직 못 보낸 오늘 기록, 그리고 놓친 지난 날(어제 등) 미전송 기록은
 *    15분 주기 워커 · 화면 꺼짐 워커 · 네트워크 복귀 워커가 "즉시" 보낸다.
 *  - 15분 주기 워커는 '화면 꺼짐 시간 자동 유지'와 '미전송 전날 기록 재시도'를 위한 보완이다.
 */
object UsageSync {

    /** 화면 꺼짐 즉시(스냅샷 갱신 + 밀린 전송) OneTimeWorkRequest 의 고유 이름 */
    const val WORK_SCREEN_OFF = "songi-usage-screen-off"

    /** 저녁 9시 자동 전송 / 네트워크 복귀 재전송 OneTimeWorkRequest 의 고유 이름 */
    const val WORK_DAILY_SEND = "songi-usage-daily-send"

    /** 자동 전송 시각 (오후 9시) */
    const val SEND_HOUR = 21

    /** v2.3: 앱을 자주 껐다 켜도 실시간 공유 요청이 몰리지 않게 하는 최소 간격 (ms) */
    const val LIVE_SHARE_OPEN_GAP_MS = 30_000L

    private val TZ: TimeZone = TimeZone.getTimeZone("Asia/Seoul")

    /** 자동 전송을 실제로 할 수 있는 상태인지: 자동 전송 ON + 기기 주인 선택됨 + 사용 정보 접근 허용 */
    fun canSend(context: Context, prefs: Prefs): Boolean {
        if (!prefs.autoSend) return false
        if (prefs.kid.isNullOrEmpty()) return false
        if (!UsageCollector.hasPermission(context)) return false
        return true
    }

    /** 시트 Config(무료 시간·칩 단가)를 6시간에 한 번만 새로 읽어 온다 */
    fun refreshConfigIfStale(prefs: Prefs, now: Long) {
        if (now - prefs.lastConfigAt <= 6 * 3600 * 1000L) return
        SheetClient.fetchConfig(prefs.apiUrl)?.let { cfg ->
            prefs.saveRemoteConfig(
                cfg.optInt("freeMin", prefs.freeMin),
                cfg.optInt("chipPer30", prefs.chipPer30),
                cfg.optString("payoutMode", if (prefs.payoutRound100) "round100" else "exact")
            )
        }
    }

    private fun hourOfDayKst(now: Long): Int {
        val c = Calendar.getInstance(TZ)
        c.timeInMillis = now
        return c.get(Calendar.HOUR_OF_DAY)
    }

    /**
     * 오늘 사용시간 스냅샷을 갱신하고, 전송할 때가 된 날짜만 시트로 보낸다.
     * v2.3: 전송과 별개로 오늘 누적 시간을 조용히 실시간 공유(DeviceUsage upsert)한다.
     *       — 21:00 전에도 공유한다 (정산내역은 21시 전 오늘 기록을 무시하므로 오염 없음).
     *
     * @param forceToday 부모님 PIN 설정의 '지금 시트로 전송' — 21시 전이라도 오늘 기록을 바로 보낸다
     * @return 보낼 것이 있었다면 모두 성공했는지 (보낼 것이 없었으면 true) — 실시간 공유 결과는 포함하지 않는다
     */
    fun collectAndSendIfDue(
        context: Context,
        prefs: Prefs,
        now: Long = System.currentTimeMillis(),
        forceToday: Boolean = false
    ): Boolean {
        val kid = prefs.kid
        if (kid.isNullOrEmpty()) return true
        if (!UsageCollector.hasPermission(context)) return true

        val today = UsageCollector.todayString(now)
        // 1) 오늘 스냅샷 갱신 (21시 전에도 캐시는 계속 최신으로)
        val res = try {
            UsageCollector.collect(context, now)
        } catch (_: Throwable) {
            null
        }
        fun todayMinutes(): Int =
            if (res != null) Math.round(res.totalMs / 60000.0).toInt()
            else Math.round(UsageCache.totalMs(context, today) / 60000.0).toInt()

        var allOk = true
        var sentTodayNow = false

        // 2) 오늘 기록: 21시 이후 && 아직 미전송이거나, 부모님 수동 전송(forceToday)
        val after21 = hourOfDayKst(now) >= SEND_HOUR
        if ((after21 || forceToday) && !prefs.isSent(today)) {
            val minutes = todayMinutes()
            val r = SheetClient.sendDeviceUsage(
                context, prefs, minutes, today, now,
                reportApps = res?.reportApps ?: emptyList(),
                timeline = res?.timeline ?: emptyList()
            )
            if (!r.ok) allOk = false else sentTodayNow = true
        }

        // 3) 놓친 지난 날 미전송 기록 재전송 (어제 등, 최근 30일 스냅샷 기준)
        for (d in unsentPastDates(context, prefs, today)) {
            val resDay = try {
                UsageCollector.collectDay(context, d)
            } catch (_: Throwable) {
                null
            }
            if (!UsageCache.hasSnapshot(context, d)) continue
            val minutes = Math.round(UsageCache.totalMs(context, d) / 60000.0).toInt()
            val r = SheetClient.sendDeviceUsage(
                context, prefs, minutes, d, now,
                reportApps = resDay?.reportApps ?: emptyList(),
                timeline = resDay?.timeline ?: emptyList()
            )
            if (!r.ok) allOk = false
        }

        // 4) v2.3 실시간 공유 — 오늘 누적 시간을 조용히 DeviceUsage 로 upsert (방금 최종 전송했으면 생략)
        if (!sentTodayNow && prefs.autoSend) {
            try {
                SheetClient.shareDeviceUsage(
                    context, prefs, todayMinutes(), today,
                    reportApps = res?.reportApps ?: emptyList(),
                    timeline = res?.timeline ?: emptyList()
                )
            } catch (_: Throwable) {
            }
            prefs.lastShareAt = now
        }
        return allOk
    }

    /**
     * v2.3: 앱을 열었을 때 오늘 누적 사용시간을 조용히 시트로 upsert (다른 기기가 최신 시간을 읽게).
     *  - 전송 완료 표시(prefs.markSent)를 남기지 않는다 — 21:00 최종 전송과는 별개.
     *  - minGapMs 안에 이미 공유했으면 건너뛴다 (앱을 자주 껐다 켜도 요청이 몰리지 않게).
     */
    fun shareTodayLive(
        context: Context,
        prefs: Prefs,
        now: Long = System.currentTimeMillis(),
        minGapMs: Long = 0L
    ): Boolean {
        if (prefs.kid.isNullOrEmpty()) return false
        if (!canSend(context, prefs)) return false
        if (minGapMs > 0 && now - prefs.lastShareAt < minGapMs) return false
        val today = UsageCollector.todayString(now)
        val res = try {
            UsageCollector.collect(context, now)
        } catch (_: Throwable) {
            null
        }
        val minutes = if (res != null) Math.round(res.totalMs / 60000.0).toInt()
        else Math.round(UsageCache.totalMs(context, today) / 60000.0).toInt()
        val ok = try {
            SheetClient.shareDeviceUsage(
                context, prefs, minutes, today,
                reportApps = res?.reportApps ?: emptyList(),
                timeline = res?.timeline ?: emptyList()
            )
        } catch (_: Throwable) {
            false
        }
        prefs.lastShareAt = now
        return ok
    }

    /** today 이전 날짜 중 캐시 스냅샷이 있고 아직 시트로 못 보낸 날짜들 (오래된 날 → 최근 날 순) */
    private fun unsentPastDates(context: Context, prefs: Prefs, today: String): List<String> {
        val out = ArrayList<String>()
        try {
            val cutoff = java.time.LocalDate.parse(today).minusDays((UsageCache.KEEP_DAYS - 1).toLong()).toString()
            val p = context.applicationContext
                .getSharedPreferences("songi_usage_cache", Context.MODE_PRIVATE)
            for (k in p.all.keys) {
                if (!k.startsWith("d_")) continue
                val d = k.substring(2)
                if (d >= today || d < cutoff) continue
                if (!prefs.isSent(d)) out.add(d)
            }
        } catch (_: Throwable) {
        }
        out.sort()
        return out
    }

    /**
     * 지난 날짜의 사용시간(분). 최근 7일 이내면 UsageEvents 로 그 날 하루를 다시 계산해 캐시를
     * 최신(그날 마지막까지)으로 맞춘 뒤 합계를 쓴다. 캐시가 없으면(7일보다 오래된 날) null (전송하지 않음).
     */
    @Suppress("unused")
    private fun minutesForPastDate(context: Context, date: String): Int? {
        try {
            UsageCollector.collectDay(context, date)
        } catch (_: Throwable) {
        }
        if (!UsageCache.hasSnapshot(context, date)) return null
        return Math.round(UsageCache.totalMs(context, date) / 60000.0).toInt()
    }

    /**
     * 화면이 꺼졌을 때(ACTION_SCREEN_OFF) 실행할 워커를 WorkManager 큐에 넣는다.
     * (오늘 스냅샷 갱신 + 21시 이후/밀린 기록이 있으면 전송 — 21시 전 당일 기록은 보내지 않는다)
     */
    fun enqueueScreenOffSend(context: Context) {
        try {
            val req = OneTimeWorkRequestBuilder<ScreenOffWorker>().build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_SCREEN_OFF, ExistingWorkPolicy.KEEP, req)
        } catch (_: Throwable) {
        }
    }

    /**
     * 저녁 9시 자동 전송(또는 네트워크 복귀 재전송) 워커를 넣는다.
     * 네트워크가 연결되어 있을 때만 실행되도록 제약(NetworkType.CONNECTED)을 건다 —
     * 인터넷이 끊겼다가 다시 연결되면 WorkManager 가 자동으로 실행해 준다.
     */
    fun enqueueDailySend(context: Context) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<SendWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_DAILY_SEND, ExistingWorkPolicy.REPLACE, req)
        } catch (_: Throwable) {
        }
    }
}
