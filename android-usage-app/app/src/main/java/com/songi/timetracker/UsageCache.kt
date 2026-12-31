package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * 오늘 하루 사용시간 스냅샷 캐시 (SharedPreferences JSON).
 *
 *  - 키  : "d_YYYY-MM-DD" (Asia/Seoul 날짜)
 *  - 값  : { "com.package": { "label": "앱 이름", "maxDurationMs": 12345 }, ... }
 *
 * 왜 필요한가:
 *  - 앱을 지우면(패키지 제거) 사용 이벤트가 사라져 오늘 기록이 줄어들 수 있다.
 *    그래서 집계할 때마다 패키지별 최댓값(max)을 캐시에 남겨 두고,
 *    같은 날에는 다시 줄어들지 않게 maxOf(지금 이벤트 합계, 오늘 캐시값)으로만 갱신한다.
 *  - 앱이 나중에 삭제되어 이름을 읽을 수 없게 되면, 캐시에 남은 원래 앱 이름으로 보여 준다.
 *  - 날짜(자정, Asia/Seoul)가 바뀌면 예전 날짜 키는 지우고 새 날짜 키로 새로 시작한다.
 */
object UsageCache {

    private const val SP_NAME = "songi_usage_cache"
    private const val APP_PREFIX = "d_"
    private const val PHONE_PREFIX = "p_"
    private const val SMS_PREFIX = "s_"

    data class Snapshot(val label: String?, val maxDurationMs: Long)

    data class Merged(
        /** pkg -> 오늘 최대 사용시간(ms) — 오늘 캐시에 있던 앱도 모두 포함 */
        val packages: Map<String, Long>,
        /** pkg -> 캐시에 저장된 원래 앱 이름 (이름을 읽을 수 없던 앱은 없을 수 있음) */
        val labels: Map<String, String>,
        val phoneMs: Long,
        val smsMs: Long
    )

    private fun sp(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)

    private fun appKey(date: String) = APP_PREFIX + date
    private fun phoneKey(date: String) = PHONE_PREFIX + date
    private fun smsKey(date: String) = SMS_PREFIX + date

    /** 오늘 날짜 키에 저장된 스냅샷 읽기 */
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
                out[pkg] = Snapshot(label, o.optLong("maxDurationMs", 0L))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /**
     * 이번 집계값(countedNow)과 오늘 캐시를 합쳐 패키지별 최댓값으로 저장하고 돌려준다.
     *
     * @param installedLabels 지금 설치되어 있는 앱의 이름 (설치되어 있지 않으면 맵에 없음)
     */
    @Synchronized
    fun merge(
        context: Context,
        date: String,
        countedNow: Map<String, Long>,
        phoneMsNow: Long,
        smsMsNow: Long,
        installedLabels: Map<String, String>
    ): Merged {
        val cached = load(context, date)
        val prefs = sp(context)

        val pkgs = LinkedHashMap<String, Long>()
        val labels = HashMap<String, String>()

        // 1) 오늘 캐시에 있던 앱 (지금 이벤트에 없어도 이미 기록된 시간은 유지)
        for ((pkg, snap) in cached) {
            if (snap.maxDurationMs > 0) pkgs[pkg] = snap.maxDurationMs
            val l = snap.label
            if (!l.isNullOrBlank()) labels[pkg] = l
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

        val phoneMs = maxOf(readLong(prefs, phoneKey(date)), phoneMsNow)
        val smsMs = maxOf(readLong(prefs, smsKey(date)), smsMsNow)

        // 오늘 날짜 키로 저장
        try {
            val j = JSONObject()
            for ((pkg, ms) in pkgs) {
                val o = JSONObject()
                val l = labels[pkg]
                if (!l.isNullOrBlank()) o.put("label", l)
                o.put("maxDurationMs", ms)
                j.put(pkg, o)
            }
            prefs.edit()
                .putString(appKey(date), j.toString())
                .putLong(phoneKey(date), phoneMs)
                .putLong(smsKey(date), smsMs)
                .apply()
        } catch (_: Throwable) {
        }

        // 자정이 지나 날짜가 바뀌면 지난 날짜 스냅샷은 정리
        try {
            val ed = prefs.edit()
            var removed = false
            for (k in prefs.all.keys.toList()) {
                val ours = k.startsWith(APP_PREFIX) || k.startsWith(PHONE_PREFIX) || k.startsWith(SMS_PREFIX)
                if (!ours) continue
                val d = k.substring(2)
                if (d < date) {
                    ed.remove(k)
                    removed = true
                }
            }
            if (removed) ed.apply()
        } catch (_: Throwable) {
        }

        return Merged(pkgs, labels, phoneMs, smsMs)
    }

    private fun readLong(prefs: SharedPreferences, key: String): Long = try {
        prefs.getLong(key, 0L)
    } catch (_: Throwable) {
        0L
    }
}
