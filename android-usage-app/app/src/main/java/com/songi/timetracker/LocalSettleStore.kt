package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences

/**
 * 이 기기에서 키오스크 결제 완료(AndroidBridge.onSettled)로 표시된 날짜별 정산완료 기록.
 *  - 키 : "이산|2026-12-30" → 낸 칩 (Int)
 *  - 정산내역 화면에서 서버 records 의 paid == true 와 함께 확인해 '정산완료' 초록 배지를 띄운다.
 */
object LocalSettleStore {

    private const val SP = "songi_local_settle"

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    private fun key(kid: String, date: String) = "$kid|$date"

    fun set(context: Context, kid: String, date: String, chips: Int) {
        try {
            sp(context).edit().putInt(key(kid, date), chips).apply()
        } catch (_: Throwable) {
        }
    }

    fun isSettled(context: Context, kid: String, date: String): Boolean = try {
        sp(context).contains(key(kid, date))
    } catch (_: Throwable) {
        false
    }

    fun chips(context: Context, kid: String, date: String): Int = try {
        sp(context).getInt(key(kid, date), 0)
    } catch (_: Throwable) {
        0
    }

    /** 이 아이의 로컬 정산완료 날짜들 */
    fun settledDates(context: Context, kid: String): Set<String> {
        val out = HashSet<String>()
        try {
            val prefix = "$kid|"
            for (k in sp(context).all.keys) {
                if (k.startsWith(prefix)) out.add(k.substring(prefix.length))
            }
        } catch (_: Throwable) {
        }
        return out
    }
}
