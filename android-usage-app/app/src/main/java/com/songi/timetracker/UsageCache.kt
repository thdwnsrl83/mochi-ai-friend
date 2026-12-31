package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.time.LocalDate

/**
 * 날짜별 사용시간 스냅샷 캐시 (SharedPreferences JSON) — 최근 30일치 보관.
 *
 *  - 키  : "d_YYYY-MM-DD" (Asia/Seoul 날짜)
 *  - 값  : { "com.package": { "label": "앱 이름", "maxDurationMs": 12345,
 *                             "installedToday": false, "uninstalled": false }, ... }
 *  - 전화/문자 시간은 "p_YYYY-MM-DD" · "s_YYYY-MM-DD" Long 값으로 따로 보관
 *
 * 왜 필요한가:
 *  - 앱을 지우면(패키지 제거) 사용 이벤트가 사라져 그 날 기록이 줄어들 수 있다.
 *    그래서 집계할 때마다 패키지별 최댓값(max)을 캐시에 남겨 두고,
 *    같은 날에는 다시 줄어들지 않게 maxOf(지금 이벤트 합계, 캐시값)으로만 갱신한다.
 *  - 앱이 나중에 삭제되어 이름을 읽을 수 없게 되면, 캐시에 남은 원래 앱 이름으로 보여 준다.
 *  - 날짜별 검색(◀ YYYY-MM-DD ▶)을 위해 자정이 지나도 지난 30일 스냅샷은 지우지 않고 남긴다.
 */
object UsageCache {

    const val KEEP_DAYS = 30
    private const val SP_NAME = "songi_usage_cache"
    private const val APP_PREFIX = "d_"
    private const val PHONE_PREFIX = "p_"
    private const val SMS_PREFIX = "s_"

    data class Snapshot(
        val label: String?,
        val maxDurationMs: Long,
        val installedToday: Boolean = false,
        val uninstalled: Boolean = false
    )

    private fun sp(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)

    private fun appKey(date: String) = APP_PREFIX + date
    private fun phoneKey(date: String) = PHONE_PREFIX + date
    private fun smsKey(date: String) = SMS_PREFIX + date

    /** 그 날짜 스냅샷 키가 있는지 (앱을 한 번이라도 집계했는지) */
    fun hasSnapshot(context: Context, date: String): Boolean = try {
        sp(context).contains(appKey(date))
    } catch (_: Throwable) {
        false
    }

    /** 날짜 키에 저장된 스냅샷 읽기 */
    @Synchronized
    fun load(context: Context, date: String): Map<String, Snapshot> {
        val out = HashMap<String, Snapshot>()
        val raw = try {
            sp(context).getString(appKey(date), null)
        } catch (_: Throwable) {
            null
        }
        if (raw.isNullOrBlank()) return out
        try {
            val j = JSONObject(raw)
            val keys = j.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val o = j.optJSONObject(pkg) ?: continue
                val label = if (o.isNull("label")) null else o.optString("label", "").ifBlank { null }
                out[pkg] = Snapshot(
                    label = label,
                    maxDurationMs = o.optLong("maxDurationMs", 0L),
                    installedToday = o.optBoolean("installedToday", false),
                    uninstalled = o.optBoolean("uninstalled", false)
                )
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** 그 날짜의 앱 사용시간 합계(ms) — 캐시 기준 */
    fun totalMs(context: Context, date: String): Long {
        var t = 0L
        for (s in load(context, date).values) t += s.maxDurationMs
        return t
    }

    /**
     * v2.9 — 최근 날짜 스냅샷(최신 날짜부터)에서 그 패키지의 앱 이름을 찾는다.
     * 삭제 브로드캐스트(PackageEventsReceiver) 때 패키지가 이미 지워져 라벨을 읽을 수 없을 때 사용.
     */
    @Synchronized
    fun findLabel(context: Context, pkg: String): String? {
        if (pkg.isEmpty()) return null
        val prefs = try {
            sp(context)
        } catch (_: Throwable) {
            return null
        }
        val keys = try {
            prefs.all.keys.filter { it.startsWith(APP_PREFIX) }.sortedDescending()
        } catch (_: Throwable) {
            emptyList()
        }
        for (k in keys) {
            val raw = try {
                prefs.getString(k, null)
            } catch (_: Throwable) {
                null
            }
            if (raw.isNullOrBlank()) continue
            try {
                val o = JSONObject(raw).optJSONObject(pkg) ?: continue
                val label = if (o.isNull("label")) null else o.optString("label", "").ifBlank { null }
                if (!label.isNullOrBlank()) return label
            } catch (_: Throwable) {
            }
        }
        return null
    }

    fun phoneMs(context: Context, date: String): Long = readLong(sp(context), phoneKey(date))

    fun smsMs(context: Context, date: String): Long = readLong(sp(context), smsKey(date))

    /**
     * 이번 집계값(countedNow)과 그 날 캐시를 합쳐 패키지별 최댓값으로 저장하고 돌려준다.
     *
     * @param installedLabels   지금 설치되어 있는 앱의 이름 (설치되어 있지 않으면 맵에 없음)
     * @param installedTodayPkgs 이 날짜(KST 00:00~23:59)에 새로 설치된 패키지
     */
    @Synchronized
    fun merge(
        context: Context,
        date: String,
        countedNow: Map<String, Long>,
        phoneMsNow: Long,
        smsMsNow: Long,
        installedLabels: Map<String, String>,
        installedTodayPkgs: Set<String>
    ): Map<String, Snapshot> {
        val cached = load(context, date)
        val prefs = sp(context)

        val pkgs = LinkedHashMap<String, Long>()
        val labels = HashMap<String, String>()
        val installedTodayFlags = HashMap<String, Boolean>()

        // 1) 그 날 캐시에 있던 앱 (지금 이벤트에 없어도 이미 기록된 시간은 유지)
        for ((pkg, snap) in cached) {
            if (snap.maxDurationMs > 0) pkgs[pkg] = snap.maxDurationMs
            val l = snap.label
            if (!l.isNullOrBlank()) labels[pkg] = l
            if (snap.installedToday) installedTodayFlags[pkg] = true
        }
        // 2) 이번 집계 — 더 클 때만 갱신 (같은 날 기록은 줄어들지 않음)
        for ((pkg, ms) in countedNow) {
            if (ms <= 0) continue
            val prev = pkgs[pkg] ?: 0L
            if (ms > prev) pkgs[pkg] = ms
        }
        // 3) 지금 설치된 앱은 최신 이름으로 바꿔 둔다 (삭제된 앱은 캐시 이름 그대로)
        for (pkg in pkgs.keys) {
            val now = installedLabels[pkg]
            if (!now.isNullOrBlank()) labels[pkg] = now
        }
        for (pkg in installedTodayPkgs) {
            if (pkgs.containsKey(pkg)) installedTodayFlags[pkg] = true
        }

        val phoneMs = maxOf(readLong(prefs, phoneKey(date)), phoneMsNow)
        val smsMs = maxOf(readLong(prefs, smsKey(date)), smsMsNow)

        val out = LinkedHashMap<String, Snapshot>()
        for ((pkg, ms) in pkgs) {
            val uninstalled = !installedLabels.containsKey(pkg)
            out[pkg] = Snapshot(labels[pkg], ms, installedTodayFlags[pkg] == true, uninstalled)
        }

        // 그 날짜 키로 저장
        try {
            val j = JSONObject()
            for ((pkg, s) in out) {
                val o = JSONObject()
                val l = s.label
                if (!l.isNullOrBlank()) o.put("label", l)
                o.put("maxDurationMs", s.maxDurationMs)
                o.put("installedToday", s.installedToday)
                o.put("uninstalled", s.uninstalled)
                j.put(pkg, o)
            }
            prefs.edit()
                .putString(appKey(date), j.toString())
                .putLong(phoneKey(date), phoneMs)
                .putLong(smsKey(date), smsMs)
                .apply()
        } catch (_: Throwable) {
        }

        // 최근 30일치만 남기고 그보다 오래된 날짜 키는 정리
        try {
            val cutoff = try {
                LocalDate.parse(date).minusDays((KEEP_DAYS - 1).toLong()).toString()
            } catch (_: Throwable) {
                ""
            }
            if (cutoff.isNotEmpty()) {
                val ed = prefs.edit()
                var removed = false
                for (k in prefs.all.keys.toList()) {
                    val ours = k.startsWith(APP_PREFIX) || k.startsWith(PHONE_PREFIX) || k.startsWith(SMS_PREFIX)
                    if (!ours) continue
                    val d = k.substring(2)
                    if (d < cutoff) {
                        ed.remove(k)
                        removed = true
                    }
                }
                if (removed) ed.apply()
            }
        } catch (_: Throwable) {
        }

        return out
    }

    private fun readLong(prefs: SharedPreferences, key: String): Long = try {
        prefs.getLong(key, 0L)
    } catch (_: Throwable) {
        0L
    }
}
