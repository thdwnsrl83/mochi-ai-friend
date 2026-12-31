package com.songi.timetracker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * v2.4 가족 스케줄 로컬 캐시 (SharedPreferences JSON) — 마지막으로 받은 FamilySchedule 목록을 저장해
 * 앱을 열자마자(오프라인에서도) 홈 부제·달력에 바로 보여 준다. 서버가 진실의 원천이고,
 * GET ?action=list 성공 때마다 통째로 덮어쓴다.
 */
object ScheduleStore {

    private const val SP = "songi_schedule_cache"
    private const val KEY = "schedules"
    private const val KEY_AT = "fetchedAt"
    private const val KEY_OPS = "pending_ops"

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun toJson(s: ScheduleItem): JSONObject = JSONObject()
        .put("id", s.id)
        .put("date", s.date)
        .put("time", s.time)
        .put("endDate", s.endDate)
        .put("title", s.title)
        .put("who", s.who)
        .put("memo", s.memo)
        .put("color", s.color)
        .put("createdBy", s.createdBy)
        .put("updatedAt", s.updatedAt)

    fun save(context: Context, list: List<ScheduleItem>) {
        try {
            val arr = JSONArray()
            for (s in list) arr.put(toJson(s))
            sp(context).edit().putString(KEY, arr.toString()).putLong(KEY_AT, System.currentTimeMillis()).apply()
        } catch (_: Throwable) {
        }
    }

    fun load(context: Context): List<ScheduleItem> {
        val out = ArrayList<ScheduleItem>()
        val raw = try {
            sp(context).getString(KEY, null)
        } catch (_: Throwable) {
            null
        }
        if (raw.isNullOrBlank()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                SheetClient.parseSchedule(o)?.let { out.add(it) }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun fetchedAt(context: Context): Long = try {
        sp(context).getLong(KEY_AT, 0L)
    } catch (_: Throwable) {
        0L
    }

    /* ── v2.7: 아직 서버에 못 보낸 변경 대기열 (재시도용 · ScheduleSync.encodeOps 형식) ── */

    fun saveOps(context: Context, ops: List<ScheduleSync.PendingOp>) {
        try {
            sp(context).edit().putString(KEY_OPS, ScheduleSync.encodeOps(ops)).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadOps(context: Context): List<ScheduleSync.PendingOp> = try {
        ScheduleSync.decodeOps(sp(context).getString(KEY_OPS, null))
    } catch (_: Throwable) {
        emptyList()
    }
}
