package com.songi.timetracker

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Telephony
import android.telecom.TelecomManager
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import java.util.TimeZone

data class AppUsage(
    val pkg: String,
    val label: String,
    val ms: Long,
    /** 지금 이 기기에 설치되어 있지 않아서(삭제됨) 캐시에 남은 기록으로 보여 주는 앱 */
    val deleted: Boolean = false,
    /** 이 날짜에 새로 설치된 앱 */
    val installedToday: Boolean = false
)

data class UsageResult(
    val totalMs: Long,
    val apps: List<AppUsage>,
    val phoneMs: Long,
    val smsMs: Long,
    val dayStartMs: Long,
    val endMs: Long,
    /** v2.5 — 부모님 앱 「앱별 사용시간」용 합계 (전화/문자 제외 · 새로 설치/삭제됨 포함 · 상위 40개) */
    val reportApps: List<AppAgg> = emptyList(),
    /** v2.5 — 부모님 앱 「타임라인」용 시간순 사용 구간 (최대 80개) */
    val timeline: List<TimelineEntry> = emptyList()
)

/**
 * 실제 앱 사용시간 집계 (Asia/Seoul 날짜 기준).
 *
 * UsageStatsManager.queryEvents() 로 받은 이벤트를 순서대로 따라가며
 * "화면이 켜져 있고(잠금 아님) + 앱이 앞에 떠 있는" 구간만 더한다.
 *  - ACTIVITY_RESUMED(1) / MOVE_TO_FOREGROUND(1)  → 앱이 앞으로 나옴 (가운데 앱 교체)
 *  - ACTIVITY_PAUSED(2)  / MOVE_TO_BACKGROUND(2) → 앱이 뒤로 감
 *  - ACTIVITY_STOPPED                            → 앱이 멈춤
 *  - SCREEN_INTERACTIVE / SCREEN_NON_INTERACTIVE  → 화면 켜짐/꺼짐
 *  - KEYGUARD_SHOWN / KEYGUARD_HIDDEN             → 잠금 화면에 가려짐/풀림 (화면 꺼짐과 구분 — 아래 v2.11)
 *
 * v2.11 — 게임(Roblox 등) 장시간 사용 누락 수정 (2027-01-02 이설 폰):
 *  - 이벤트 재생 상태 기계를 UsageEventLogic.kt(순수 Kotlin · JVM 단위 테스트 대상)로 분리했다.
 *  - start 이전 6시간 lookback(queryEvents(start - 6h, end))으로 start 시점의 screenOn · fgPkg 를 복원한다.
 *  - ACTIVITY_PAUSED/STOPPED · KEYGUARD_SHOWN 뒤 다른 앱의 RESUMED 없이 같은 패키지의
 *    USER_INTERACTION(7)·RESUMED·KEYGUARD_HIDDEN 이 이어지면 끊긴 구간을 복구한다(일시정지 모델).
 *  - KEYGUARD_SHOWN 은 화면이 켜진 채일 수도 있으므로 screenOn 을 끄지 않는다 — 진짜 화면 꺼짐은 SCREEN_NON_INTERACTIVE.
 *  - 오늘 집계(isToday)이고 PowerManager.isInteractive 가 true 면 화면 꺼짐 없이 이벤트가 끊겨도 end 까지 안전하게 잇는다.
 *  - 제외 규칙(이 앱 · 홈 · 시스템UI · 설정 · 설치기)과 전화·문자 분리는 그대로다.
 *
 * 합계에서 빼는 것:
 *  - 전화(통화) 앱 · 기본 문자(SMS/MMS) 앱  → 따로 전화/문자 시간으로만 표시 (계산 제외)
 *  - 잠금화면/시스템UI(com.android.systemui), 기본 홈 런처, 설정, 패키지 인스톨러/권한 대화상자
 *  - 이 앱 자신
 *  - 카카오톡 같은 메신저/채팅 앱은 전화·문자가 아니므로 그대로 포함
 *
 * v1.1 — 삭제된 앱 사용시간 보존:
 *  - 이벤트(ACTIVITY_RESUMED 등)에 실제로 잡힌 패키지라면, 지금 설치되어 있지 않거나
 *    런처 아이콘이 없어도 (위 제외 목록만 아니라면) 사용시간에 포함한다.
 *  - 집계할 때마다 UsageCache(날짜별 JSON, 최근 30일)에
 *    {packageName: {label, maxDurationMs, installedToday, uninstalled}} 를 저장하고,
 *    같은 날 기록은 절대 줄어들지 않게 maxOf(지금 이벤트 합계, 캐시값)으로 보존한다.
 *
 * v2.0 — 날짜별 검색:
 *  - collect(context, now)        : 오늘 00:00 ~ now
 *  - collectDay(context, date)    : 지난 날짜(최근 7일 이내) 00:00 ~ 24:00 — 놓친 전날 기록 재전송·과거 조회용
 */
object UsageCollector {

    private val TZ: TimeZone = TimeZone.getTimeZone("Asia/Seoul")
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val SYSTEM_UI = "com.android.systemui"

    private val SETTINGS_PKGS = setOf(
        "com.android.settings",
        "com.android.settings.intelligence",
        "com.samsung.android.settings"
    )

    private val INSTALLER_PKGS = setOf(
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller"
    )

    /** 알려진 전화/통화 UI 패키지 (삼성·구글·AOSP) */
    private val KNOWN_DIALER_PKGS = setOf(
        "com.samsung.android.dialer",
        "com.samsung.android.incallui",
        "com.android.incallui",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.phone",
        "com.android.server.telecom"
    )

    /** 알려진 문자/메시지 패키지 (삼성·구글·AOSP) */
    private val KNOWN_SMS_PKGS = setOf(
        "com.samsung.android.messaging",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.android.messaging"
    )

    fun todayStartMs(now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance(TZ)
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun todayString(now: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance(TZ)
        c.timeInMillis = now
        return String.format(
            "%04d-%02d-%02d",
            c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)
        )
    }

    /** "YYYY-MM-DD" 의 KST 하루 경계 [시작, 끝) */
    fun dayBoundsMs(date: String): LongArray {
        return try {
            val d = LocalDate.parse(date)
            val s = d.atStartOfDay(TZ.toZoneId()).toInstant().toEpochMilli()
            longArrayOf(s, s + DAY_MS)
        } catch (_: Throwable) {
            val s = todayStartMs()
            longArrayOf(s, s + DAY_MS)
        }
    }

    private fun resolvePackages(pm: PackageManager, intent: Intent): Set<String> {
        val out = HashSet<String>()
        try {
            val list = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            for (ri in list) {
                val p = ri.activityInfo?.packageName
                if (!p.isNullOrEmpty()) out.add(p)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** 기본 홈 런처 패키지 (Intent.CATEGORY_HOME 으로 해석) */
    fun homePackages(pm: PackageManager): Set<String> {
        val i = Intent(Intent.ACTION_MAIN)
        i.addCategory(Intent.CATEGORY_HOME)
        return resolvePackages(pm, i)
    }

    /** 전화(통화) 앱 패키지 — 동적 감지 + 알려진 패키지 */
    fun dialerPackages(context: Context, pm: PackageManager): Set<String> {
        val out = HashSet<String>(KNOWN_DIALER_PKGS)
        try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            val def = tm?.defaultDialerPackage
            if (!def.isNullOrBlank()) out.add(def)
        } catch (_: Throwable) {
        }
        out.addAll(resolvePackages(pm, Intent(Intent.ACTION_DIAL)))
        try {
            out.addAll(resolvePackages(pm, Intent("android.media.action.DIAL")))
        } catch (_: Throwable) {
        }
        try {
            out.addAll(resolvePackages(pm, Intent(Intent.ACTION_CALL)))
        } catch (_: Throwable) {
        }
        return out
    }

    /** 기본 문자(SMS/MMS) 앱 패키지 — 동적 감지 + 알려진 패키지 */
    fun smsPackages(context: Context, pm: PackageManager): Set<String> {
        val out = HashSet<String>(KNOWN_SMS_PKGS)
        try {
            @Suppress("DEPRECATION")
            val def = Telephony.Sms.getDefaultSmsPackage(context)
            if (!def.isNullOrBlank()) out.add(def)
        } catch (_: Throwable) {
        }
        try {
            out.addAll(resolvePackages(pm, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))))
        } catch (_: Throwable) {
        }
        try {
            out.addAll(resolvePackages(pm, Intent(Intent.ACTION_SENDTO, Uri.parse("sms:"))))
        } catch (_: Throwable) {
        }
        try {
            out.addAll(resolvePackages(pm, Intent(Intent.ACTION_SENDTO, Uri.parse("mms:"))))
        } catch (_: Throwable) {
        }
        try {
            out.addAll(resolvePackages(pm, Intent(Intent.ACTION_VIEW, Uri.parse("sms:"))))
        } catch (_: Throwable) {
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun appOpsMode(context: Context): Int {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName
            )
        }
    }

    /** '사용 정보 접근' 허용 여부 */
    fun hasPermission(context: Context): Boolean {
        return try {
            val mode = appOpsMode(context)
            if (mode == AppOpsManager.MODE_DEFAULT) {
                context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
            } else {
                mode == AppOpsManager.MODE_ALLOWED
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** 지금 설치되어 있는 앱의 이름 — 설치되어 있지 않으면(삭제됨) null */
    fun installedLabel(pm: PackageManager, pkg: String): String? {
        return try {
            val ai = pm.getApplicationInfo(pkg, 0)
            try {
                pm.getApplicationLabel(ai).toString()
            } catch (_: Throwable) {
                pkg
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 그 앱의 첫 설치 시각(ms) — 설치되어 있지 않으면 null */
    fun firstInstallTime(pm: PackageManager, pkg: String): Long? {
        return try {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0).firstInstallTime
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveInstalledLabels(pm: PackageManager, pkgs: Set<String>): Map<String, String> {
        val out = HashMap<String, String>()
        for (pkg in pkgs) {
            val l = installedLabel(pm, pkg)
            if (l != null) out[pkg] = l
        }
        return out
    }

    /** 오늘(00:00 ~ now) 실제 앱 사용시간 집계 → UsageCache 에 스냅샷 저장 */
    fun collect(context: Context, now: Long = System.currentTimeMillis()): UsageResult {
        val start = todayStartMs(now)
        return collectRange(context, start, now, todayString(now), isToday = true)
    }

    /**
     * 지난 날짜(오늘 이전, 최근 7일 이내)의 하루 사용시간을 UsageEvents 로 다시 계산해 캐시에 저장한다.
     * 이벤트 보존 기간 밖(7일보다 오래된 날)이거나 미래 날짜면 null.
     */
    fun collectDay(context: Context, date: String): UsageResult? {
        val d = try {
            LocalDate.parse(date)
        } catch (_: Throwable) {
            return null
        }
        val zone: ZoneId = TZ.toZoneId()
        val today = LocalDate.now(zone)
        if (d.isAfter(today)) return null
        if (d == today) return collect(context)
        if (d.isBefore(today.minusDays(7))) return null
        val start = d.atStartOfDay(zone).toInstant().toEpochMilli()
        return collectRange(context, start, start + DAY_MS, date, isToday = false)
    }

    private fun cachedLabelMap(cached: Map<String, UsageCache.Snapshot>): Map<String, String> {
        val out = HashMap<String, String>()
        for ((pkg, snap) in cached) {
            val l = snap.label
            if (!l.isNullOrBlank()) out[pkg] = l
        }
        return out
    }

    private fun collectRange(
        context: Context,
        startMs: Long,
        endMs: Long,
        date: String,
        isToday: Boolean = false
    ): UsageResult {
        val pm = context.packageManager
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val start = startMs
        val end = maxOf(endMs, startMs)
        val dayEnd = start + DAY_MS

        val dialer = dialerPackages(context, pm)
        val sms = smsPackages(context, pm)

        // 제외: 시스템UI · 이 앱 · 홈 런처 · 설정 · 인스톨러/권한 대화상자
        val excludedOther = HashSet<String>()
        excludedOther.add(SYSTEM_UI)
        excludedOther.add(context.packageName)
        excludedOther.addAll(homePackages(pm))
        excludedOther.addAll(SETTINGS_PKGS)
        excludedOther.addAll(INSTALLER_PKGS)

        // v2.11 — 지금 화면이 실제로 켜져 있는지 (오늘 집계일 때만 사용). 권한 없이 읽을 수 있다.
        val interactiveNow = if (isToday) {
            try {
                (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
            } catch (_: Throwable) {
                false
            }
        } else false

        // v2.11 — start 이전 6시간 lookback 이벤트까지 읽어 start 시점의 상태(화면 켜짐 · 앞 앱 · 일시정지)를 복원하고,
        //          UsageEventLogic(순수 Kotlin 상태 기계)이 [start, end] 로 clamp 한 사용 구간을 돌려준다.
        //          — 이전에는 queryEvents(start, end) 만 읽고 screenOn=false 로 시작해,
        //            자정을 넘긴 세션 · 게임의 중간 PAUSED/KEYGUARD_SHOWN 뒤 시간을 통째로 버렸다.
        val usageEvents = ArrayList<UsageEvent>()
        val events = usm.queryEvents(start - UsageEventLogic.LOOKBACK_MS, end)
        val ev = UsageEvents.Event()
        if (events != null) {
            while (events.hasNextEvent()) {
                if (!events.getNextEvent(ev)) break
                val t = ev.timeStamp
                if (t > end) break
                usageEvents.add(UsageEvent(ev.eventType, ev.packageName, t, ev.className))
            }
        }
        val calc = UsageEventLogic.compute(
            events = usageEvents,
            start = start,
            end = end,
            isToday = isToday,
            interactiveNow = interactiveNow,
            excluded = excludedOther
        )
        val acc = HashMap<String, Long>(calc.totals)
        // v2.5 — 타임라인용 원본 구간 (패키지, 시작, 끝). 합계(acc)와 같은 스팬에서 뽑는다.
        val sessionTriples = ArrayList<Triple<String, Long, Long>>()
        for (sp in calc.spans) sessionTriples.add(Triple(sp.pkg, sp.startMs, sp.endMs))

        var phoneMs = 0L
        var smsMs = 0L
        val countedNow = HashMap<String, Long>()
        for ((pkg, ms) in acc) {
            if (ms <= 0) continue
            if (dialer.contains(pkg)) {
                phoneMs += ms
            } else if (sms.contains(pkg)) {
                smsMs += ms
            } else if (!excludedOther.contains(pkg)) {
                countedNow[pkg] = (countedNow[pkg] ?: 0L) + ms
            }
        }

        // 지금 설치되어 있는 앱 이름 읽기 (그 날 캐시에 있던 패키지까지 합쳐서 — 나중에 삭제돼도 이름을 붙이려고)
        val cached = try {
            UsageCache.load(context, date)
        } catch (_: Throwable) {
            emptyMap()
        }
        val allPkgs = HashSet<String>()
        allPkgs.addAll(countedNow.keys)
        allPkgs.addAll(cached.keys)
        val installedLabels = resolveInstalledLabels(pm, allPkgs)

        // 이 날짜(KST 00:00~23:59)에 새로 설치된 앱
        val installedTodayPkgs = HashSet<String>()
        for (pkg in allPkgs) {
            val fit = firstInstallTime(pm, pkg)
            if (fit != null && fit >= start && fit < dayEnd) installedTodayPkgs.add(pkg)
        }

        // 그 날 캐시와 max 로 합치고 저장 — 같은 날 기록은 줄어들지 않는다
        val merged = UsageCache.merge(
            context, date, countedNow, phoneMs, smsMs, installedLabels, installedTodayPkgs
        )

        var total = 0L
        val apps = ArrayList<AppUsage>()
        for ((pkg, snap) in merged) {
            val ms = snap.maxDurationMs
            if (ms <= 0) continue
            total += ms
            val installed = installedLabels[pkg]
            val cachedName = snap.label
            val isNew = snap.installedToday
            if (installed != null) {
                apps.add(AppUsage(pkg, installed, ms, deleted = false, installedToday = isNew))
            } else {
                val name = if (!cachedName.isNullOrBlank()) cachedName else "삭제된 앱 ($pkg)"
                apps.add(AppUsage(pkg, name, ms, deleted = true, installedToday = false))
            }
        }
        apps.sortByDescending { it.ms }

        // v2.5 — 앱별 합계(전화/문자 제외 · 새로 설치/삭제됨 포함)와 오늘 타임라인을 정리해 돌려준다.
        val labelByPkg = HashMap<String, String>()
        val snaps = ArrayList<AppSnapshot>()
        for ((pkg, snap) in merged) {
            if (snap.maxDurationMs <= 0) continue
            val name = installedLabels[pkg] ?: snap.label
            if (!name.isNullOrBlank()) labelByPkg[pkg] = name
            snaps.add(AppSnapshot(pkg, snap.label, snap.maxDurationMs, snap.installedToday))
        }
        val reportApps = UsageReportLogic.appsFromSnapshots(snaps, installedLabels)

        val rawSessions = ArrayList<RawSession>()
        for (s in sessionTriples) rawSessions.add(RawSession(s.first, s.second, s.third))
        val sessions = UsageReportLogic.sessionsForTimeline(
            raw = rawSessions,
            labelByPkg = labelByPkg,
            installedLabels = installedLabels,
            cachedLabels = cachedLabelMap(cached),
            dialer = dialer,
            sms = sms,
            excluded = excludedOther
        )
        val timeline = UsageReportLogic.buildTimeline(sessions)

        // v2.9 — 앱 설치·삭제 시각을 타임라인에 합친다.
        //  · PackageEventsReceiver 가 기록한 이벤트(AppEventStore)를 그 날짜 것으로 읽고,
        //  · 이 날짜(KST)에 firstInstallTime 이 들어온 앱 중 설치 이벤트가 아직 없는 앱은 그 시각으로 자동 보완
        val autoCandidates = ArrayList<AppEvent>()
        try {
            val firstInstalls = HashMap<String, Long>()
            @Suppress("DEPRECATION")
            val installedApps = pm.getInstalledPackages(0)
            for (pi in installedApps) {
                val p = pi.packageName ?: continue
                if (p == context.packageName) continue
                val fit = pi.firstInstallTime
                if (fit > 0L) firstInstalls[p] = fit
            }
            val existingEvents = AppEventStore.load(context, date)
            autoCandidates.addAll(
                AppEventLogic.missingInstalls(
                    firstInstalls = firstInstalls,
                    existing = existingEvents,
                    dayStartMs = start,
                    dayEndMs = dayEnd
                ) { p -> installedLabels[p] ?: installedLabel(pm, p) ?: p }
            )
        } catch (_: Throwable) {
        }
        val dayEvents = try {
            AppEventStore.ensureInstalls(context, date, autoCandidates)
        } catch (_: Throwable) {
            emptyList()
        }
        val timelineWithEvents = AppEventLogic.merge(timeline, dayEvents)

        return UsageResult(
            total, apps, UsageCache.phoneMs(context, date), UsageCache.smsMs(context, date), start, end,
            reportApps, timelineWithEvents
        )
    }
}
