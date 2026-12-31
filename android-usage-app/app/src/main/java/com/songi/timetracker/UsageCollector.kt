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
import android.provider.Telephony
import android.telecom.TelecomManager
import java.util.Calendar
import java.util.TimeZone

data class AppUsage(val pkg: String, val label: String, val ms: Long)

data class UsageResult(
    val totalMs: Long,
    val apps: List<AppUsage>,
    val phoneMs: Long,
    val smsMs: Long,
    val dayStartMs: Long,
    val endMs: Long
)

/**
 * 오늘(00:00 ~ 현재, Asia/Seoul) 실제 앱 사용시간 집계.
 *
 * UsageStatsManager.queryEvents() 로 받은 이벤트를 순서대로 따라가며
 * "화면이 켜져 있고(잠금 아님) + 앱이 앞에 떠 있는" 구간만 더한다.
 *  - ACTIVITY_RESUMED(1) / MOVE_TO_FOREGROUND(1)  → 앱이 앞으로 나옴 (가운데 앱 교체)
 *  - ACTIVITY_PAUSED(2)  / MOVE_TO_BACKGROUND(2) → 앱이 뒤로 감
 *  - SCREEN_INTERACTIVE / SCREEN_NON_INTERACTIVE  → 화면 켜짐/꺼짐
 *  - KEYGUARD_SHOWN                              → 잠금(화면 꺼짐과 같은 취급)
 *
 * 합계에서 빼는 것:
 *  - 전화(통화) 앱 · 기본 문자(SMS/MMS) 앱  → 따로 전화/문자 시간으로만 표시 (계산 제외)
 *  - 잠금화면/시스템UI(com.android.systemui), 기본 홈 런처, 설정, 패키지 인스톨러/권한 대화상자
 *  - 이 앱 자신, 그리고 런처에 보이는 실제 앱이 아닌 것(런처 아이콘 없는 패키지)
 *  - 카카오톡 같은 메신저/채팅 앱은 전화·문자가 아니므로 그대로 포함
 */
object UsageCollector {

    private val TZ: TimeZone = TimeZone.getTimeZone("Asia/Seoul")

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

    private fun appLabel(pm: PackageManager, pkg: String): String {
        return try {
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
        } catch (_: Throwable) {
            pkg
        }
    }

    fun collect(context: Context, now: Long = System.currentTimeMillis()): UsageResult {
        val pm = context.packageManager
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val start = todayStartMs(now)

        val dialer = dialerPackages(context, pm)
        val sms = smsPackages(context, pm)

        // 제외: 시스템UI · 이 앱 · 홈 런처 · 설정 · 인스톨러/권한 대화상자
        val excludedOther = HashSet<String>()
        excludedOther.add(SYSTEM_UI)
        excludedOther.add(context.packageName)
        excludedOther.addAll(homePackages(pm))
        excludedOther.addAll(SETTINGS_PKGS)
        excludedOther.addAll(INSTALLER_PKGS)

        // 런처에 아이콘이 있는 실제 앱만 집계 대상
        val launchables = HashSet<String>()
        try {
            val li = Intent(Intent.ACTION_MAIN)
            li.addCategory(Intent.CATEGORY_LAUNCHER)
            for (ri in pm.queryIntentActivities(li, 0)) {
                ri.activityInfo?.packageName?.let { launchables.add(it) }
            }
        } catch (_: Throwable) {
        }

        val acc = HashMap<String, Long>()
        val events = usm.queryEvents(start, now)
        val ev = UsageEvents.Event()
        var screenOn = false
        var fgPkg: String? = null
        var fgStart = 0L

        fun close(ts: Long) {
            val p = fgPkg
            if (p != null && screenOn && ts > fgStart) {
                acc[p] = (acc[p] ?: 0L) + (ts - fgStart)
            }
            fgPkg = null
            fgStart = 0L
        }

        if (events != null) {
            while (events.hasNextEvent()) {
                if (!events.getNextEvent(ev)) break
                val t = ev.timeStamp
                if (t < start) continue
                val pkg = ev.packageName
                val type = ev.eventType
                // ACTIVITY_RESUMED(API 29+) 와 MOVE_TO_FOREGROUND(하위) 는 같은 값(1)
                if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                    if (!pkg.isNullOrEmpty()) {
                        close(t)
                        fgPkg = pkg
                        fgStart = t
                    }
                } else if (type == UsageEvents.Event.ACTIVITY_PAUSED) {
                    // ACTIVITY_PAUSED(API 29+) 와 MOVE_TO_BACKGROUND(하위) 는 같은 값(2)
                    if (pkg != null && pkg == fgPkg) close(t)
                } else if (type == UsageEvents.Event.ACTIVITY_STOPPED) {
                    if (pkg != null && pkg == fgPkg) close(t)
                } else if (type == UsageEvents.Event.SCREEN_INTERACTIVE) {
                    screenOn = true
                    if (fgPkg != null) fgStart = t
                } else if (type == UsageEvents.Event.SCREEN_NON_INTERACTIVE) {
                    close(t)
                    screenOn = false
                } else if (type == UsageEvents.Event.KEYGUARD_SHOWN) {
                    close(t)
                    screenOn = false
                } else if (type == UsageEvents.Event.KEYGUARD_HIDDEN) {
                    screenOn = true
                    if (fgPkg != null) fgStart = t
                }
            }
        }
        close(now)

        var total = 0L
        var phoneMs = 0L
        var smsMs = 0L
        val counted = ArrayList<Pair<String, Long>>()
        for ((pkg, ms) in acc) {
            if (ms <= 0) continue
            if (dialer.contains(pkg)) {
                phoneMs += ms
            } else if (sms.contains(pkg)) {
                smsMs += ms
            } else if (!excludedOther.contains(pkg) && launchables.contains(pkg)) {
                counted.add(pkg to ms)
                total += ms
            }
        }
        val apps = counted
            .map { (pkg, ms) -> AppUsage(pkg, appLabel(pm, pkg), ms) }
            .sortedByDescending { it.ms }
        return UsageResult(total, apps, phoneMs, smsMs, start, now)
    }
}
