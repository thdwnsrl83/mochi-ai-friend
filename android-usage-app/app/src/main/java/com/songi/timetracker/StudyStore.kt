package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/**
 * 영단어 공부 타이머 기록 (날짜별 공부 시간 · 보상 칩).
 *  - 키 : "d_YYYY-MM-DD" → 그 날 공부한 초(second)
 *  - 보상 칩 : 30분(1800초)당 500칩 → Math.round(초 / 1800 * 500)
 *  - 이 기기 · 본인 이름(Prefs.kid) 전용 저장소 ("songi_study_<이름>")
 */
object StudyStore {

    private const val SP_PREFIX = "songi_study_"

    private fun sp(context: Context, kid: String): SharedPreferences =
        context.applicationContext.getSharedPreferences(SP_PREFIX + kid, Context.MODE_PRIVATE)

    fun seconds(context: Context, kid: String, date: String): Long = try {
        sp(context, kid).getLong("d_$date", 0L)
    } catch (_: Throwable) {
        0L
    }

    /** 1초 추가하고 새 누적 초를 돌려준다 */
    fun addSecond(context: Context, kid: String, date: String): Long {
        val cur = seconds(context, kid, date) + 1L
        try {
            val p = sp(context, kid)
            p.edit().putLong("d_$date", cur).apply()
            // 최근 90일치만 남기고 아주 오래된 기록은 정리
            try {
                val cutoff = java.time.LocalDate.parse(date).minusDays(90).toString()
                val ed = p.edit()
                var removed = false
                for (k in p.all.keys.toList()) {
                    if (!k.startsWith("d_")) continue
                    if (k.substring(2) < cutoff) {
                        ed.remove(k)
                        removed = true
                    }
                }
                if (removed) ed.apply()
            } catch (_: Throwable) {
            }
        } catch (_: Throwable) {
        }
        return cur
    }

    /** 30분당 500칩 보상 */
    fun reward(seconds: Long): Int {
        if (seconds <= 0L) return 0
        return Math.round(seconds / 1800.0 * 500.0).toInt()
    }

    /** "12분 34초" · "1시간 2분 3초" · "0초" */
    fun fmtTime(seconds: Long): String {
        val s = Math.max(0L, seconds)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return when {
            h > 0 -> "${h}시간 ${m}분 ${sec}초"
            m > 0 -> "${m}분 ${sec}초"
            else -> "${sec}초"
        }
    }

    /** 부제용 짧은 표기: "12분" (1시간 이상이면 "1시간 12분") */
    fun fmtShort(seconds: Long): String {
        val totalMin = Math.round(seconds / 60.0).toInt()
        if (totalMin <= 0) return "0분"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h == 0 -> "${m}분"
            m == 0 -> "${h}시간"
            else -> "${h}시간 ${m}분"
        }
    }

    fun fmtNum(n: Int): String = String.format(Locale.KOREA, "%,d", n)
}
