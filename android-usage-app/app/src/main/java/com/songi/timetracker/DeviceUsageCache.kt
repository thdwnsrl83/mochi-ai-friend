package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate

/**
 * v2.3: 다른 기기(폰↔태블릿)의 최신 수신 사용시간 로컬 캐시.
 *
 * GET ?action=list 의 deviceUsage 에서 읽은 값을 (아이·날짜·기기) 별로 저장해 두어
 * 서버 조회가 잠깐 실패하거나 오프라인이어도 폰+태블릿 합산 표시가 유지된다.
 *
 *  - 키  : "아이|YYYY-MM-DD|기기"  (기기 값은 서버 키 그대로 "폰" / "태블릿")
 *  - 값  : 최신 분(Int)
 *  - 이 기기 주인(Prefs.kid) 것만 저장한다 — 형제·자매 기록은 캐시에도 넣지 않는다.
 *  - 최근 14일치만 남기고 오래된 키는 정리한다.
 */
object DeviceUsageCache {

    private const val SP_NAME = "songi_device_usage_cache"
    private const val KEEP_DAYS = 14

    private fun sp(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)

    private fun key(kid: String, date: String, device: String) = "$kid|$date|$device"

    /**
     * list 조회 성공 때 deviceUsage 전체를 받아 현재 아이(kid) 것만 저장하고,
     * 다른 아이 키·오래된 날짜 키는 지운다.
     */
    @Synchronized
    fun putAll(context: Context, usage: List<DeviceUse>, kid: String, today: String) {
        if (kid.isBlank()) return
        try {
            val cutoff = try {
                LocalDate.parse(today).minusDays((KEEP_DAYS - 1).toLong()).toString()
            } catch (_: Throwable) {
                ""
            }
            val ed = sp(context).edit()
            for (u in usage) {
                if (u.kid != kid || u.date.isBlank()) continue
                if (cutoff.isNotEmpty() && u.date < cutoff) continue
                val dev = if (u.device == "태블릿") "태블릿" else "폰"
                ed.putInt(key(kid, u.date, dev), Math.max(0, u.minutes))
            }
            // 다른 아이 키 · 오래된 날짜 키 정리
            for (k in sp(context).all.keys.toList()) {
                val parts = k.split("|")
                if (parts.size != 3) {
                    ed.remove(k)
                    continue
                }
                val kDate = parts[1]
                if (parts[0] != kid || (cutoff.isNotEmpty() && kDate < cutoff)) ed.remove(k)
            }
            ed.apply()
        } catch (_: Throwable) {
        }
    }

    /** 그 아이·날짜·기기의 최신 수신 분 (없으면 0) */
    fun minutes(context: Context, kid: String, date: String, device: String): Int {
        return try {
            sp(context).getInt(key(kid, date, device), 0)
        } catch (_: Throwable) {
            0
        }
    }

    /** 이 기기(myDevice) 기준 '다른 기기'의 최신 수신 분 (없으면 0) */
    fun otherMinutes(context: Context, kid: String, date: String, myDevice: String): Int {
        val other = SettleLogic.otherDeviceOf(if (myDevice == "태블릿") "태블릿" else "폰")
        return minutes(context, kid, date, other)
    }
}
