package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * v2.7 — GET ?action=list 의 records · deviceUsage(정산내역 계산 입력)를 SharedPreferences 에 캐시.
 * 앱을 다시 열 때 첫 list 응답을 기다리지 않고 정산내역·홈 미정산 배지를 0초에 먼저 보여 주고,
 * 뒤에서 조용히 최신 list 로 바꾼다.
 */
object VacationCache {

    private const val SP = "songi_vacation_cache"
    private const val KEY = "list_v1"

    data class Snapshot(val records: List<SettleRec>, val deviceUsage: List<DeviceUse>, val savedAt: Long)

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun save(context: Context, records: List<SettleRec>, deviceUsage: List<DeviceUse>, nowMs: Long = System.currentTimeMillis()) {
        try {
            val o = JSONObject()
                .put("savedAt", nowMs)
                .put("records", SheetClient.recordsToJson(records))
                .put("deviceUsage", SheetClient.deviceUsageToJson(deviceUsage))
            sp(context).edit().putString(KEY, o.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun load(context: Context): Snapshot? {
        val raw = try {
            sp(context).getString(KEY, null)
        } catch (_: Throwable) {
            null
        }
        if (raw.isNullOrBlank()) return null
        return try {
            val o = JSONObject(raw)
            Snapshot(
                records = SheetClient.parseRecordsArray(o.optJSONArray("records")),
                deviceUsage = SheetClient.parseDeviceUsageArray(o.optJSONArray("deviceUsage")),
                savedAt = o.optLong("savedAt", 0L)
            )
        } catch (_: Throwable) {
            null
        }
    }
}
