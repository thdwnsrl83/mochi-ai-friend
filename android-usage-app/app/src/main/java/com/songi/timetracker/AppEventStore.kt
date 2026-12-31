package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * v2.9 — 날짜별 앱 설치/삭제 이벤트 저장 (SharedPreferences JSON · 최근 30일).
 *
 *  - 키  : "e_YYYY-MM-DD" (Asia/Seoul 날짜)
 *  - 값  : [{ "ts": 1798761600123, "k": "install"|"uninstall", "pkg": "com.foo", "app": "앱 이름" }, ...]
 *  - PackageEventsReceiver 가 기록한 실제 발생 시각과 UsageCollector 가 보완한 설치 시각을 함께 보관한다.
 *  - 그 날짜의 UsageCollector 집계마다 이 목록을 읽어 타임라인(timelineJson)에 합친다.
 */
object AppEventStore {

    const val KEEP_DAYS = UsageCache.KEEP_DAYS
    private const val SP_NAME = "songi_app_events"
    private const val PREFIX = "e_"

    private fun sp(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)

    /** 그 날짜에 저장된 설치/삭제 이벤트 (시간순) */
    @Synchronized
    fun load(context: Context, date: String): List<AppEvent> {
        val out = ArrayList<AppEvent>()
        val raw = try {
            sp(context).getString(PREFIX + date, null)
        } catch (_: Throwable) {
            null
        }
        if (raw.isNullOrBlank()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val k = AppEventLogic.normalizeKind(o.optString("k", AppEventLogic.K_USE))
                if (k == AppEventLogic.K_USE) continue
                val pkg = o.optString("pkg", "")
                val app = o.optString("app", "")
                val ts = o.optLong("ts", 0L)
                if (ts <= 0L) continue
                out.add(AppEvent(ts, k, pkg, app))
            }
        } catch (_: Throwable) {
        }
        out.sortBy { it.ts }
        return out
    }

    private fun saveAndPrune(context: Context, date: String, events: List<AppEvent>) {
        val prefs = sp(context)
        try {
            val arr = JSONArray()
            for (e in events) {
                arr.put(
                    JSONObject()
                        .put("ts", e.ts)
                        .put("k", AppEventLogic.normalizeKind(e.k))
                        .put("pkg", e.pkg)
                        .put("app", e.app)
                )
            }
            val ed = prefs.edit().putString(PREFIX + date, arr.toString())
            // 최근 30일치만 남기고 오래된 날짜 키 정리
            val cutoff = try {
                LocalDate.parse(date).minusDays((KEEP_DAYS - 1).toLong()).toString()
            } catch (_: Throwable) {
                ""
            }
            if (cutoff.isNotEmpty()) {
                for (k in prefs.all.keys.toList()) {
                    if (!k.startsWith(PREFIX)) continue
                    val d = k.substring(PREFIX.length)
                    if (d < cutoff) ed.remove(k)
                }
            }
            ed.apply()
        } catch (_: Throwable) {
        }
    }

    /** 이벤트 한 건 추가 (PackageEventsReceiver) */
    @Synchronized
    fun add(context: Context, date: String, ev: AppEvent) {
        if (AppEventLogic.normalizeKind(ev.k) == AppEventLogic.K_USE) return
        val cur = load(context, date).toMutableList()
        cur.add(ev)
        saveAndPrune(context, date, cur)
    }

    /**
     * 설치 이벤트 보완 — 같은 날 이미 "install" 이벤트가 있는 앱은 건너뛰고 나머지만 더한 뒤,
     * 그 날짜의 전체 이벤트 목록을 돌려준다.
     */
    @Synchronized
    fun ensureInstalls(context: Context, date: String, candidates: List<AppEvent>): List<AppEvent> {
        val cur = load(context, date).toMutableList()
        val have = HashSet<String>()
        for (e in cur) {
            if (AppEventLogic.normalizeKind(e.k) == AppEventLogic.K_INSTALL) have.add(e.pkg)
        }
        var changed = false
        for (c in candidates) {
            if (AppEventLogic.normalizeKind(c.k) != AppEventLogic.K_INSTALL) continue
            if (c.pkg.isEmpty() || have.contains(c.pkg)) continue
            cur.add(c)
            have.add(c.pkg)
            changed = true
        }
        if (changed) saveAndPrune(context, date, cur)
        cur.sortBy { it.ts }
        return cur
    }

    /** 같은 패키지의 가장 최근 이벤트에 저장된 앱 이름 (삭제 이벤트 라벨 복원용 · 없으면 null) */
    @Synchronized
    fun lastLabel(context: Context, pkg: String): String? {
        if (pkg.isEmpty()) return null
        val prefs = sp(context)
        val keys = try {
            prefs.all.keys.filter { it.startsWith(PREFIX) }.sortedDescending()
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
                val arr = JSONArray(raw)
                var bestTs = -1L
                var bestApp: String? = null
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("pkg", "") != pkg) continue
                    val app = o.optString("app", "")
                    if (app.isBlank() || app == pkg) continue
                    val ts = o.optLong("ts", 0L)
                    if (ts > bestTs) {
                        bestTs = ts
                        bestApp = app
                    }
                }
                if (bestApp != null) return bestApp
            } catch (_: Throwable) {
            }
        }
        return null
    }
}
