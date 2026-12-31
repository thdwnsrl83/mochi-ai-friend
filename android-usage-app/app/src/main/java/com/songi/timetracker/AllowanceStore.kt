package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 용돈기입장 한 줄 (이 기기 · 본인 이름 전용 로컬 저장).
 *  - date      : 사용 날짜 (YYYY-MM-DD)
 *  - isIncome  : true = 수입, false = 지출
 *  - amount    : 금액(원)
 *  - memo      : 내용
 *  - createdAt : 최초 입력 시각 (ms) — 화면에 "최초 입력: YYYY-MM-DD HH:mm" 로 표시
 */
data class AllowanceEntry(
    val id: String,
    val date: String,
    val isIncome: Boolean,
    val amount: Int,
    val memo: String,
    val createdAt: Long
)

data class AllowanceSummary(val totalIn: Int, val totalOut: Int, val balance: Int)

/**
 * 용돈기입장 저장소 — SharedPreferences JSON, 아이 이름별로 따로 보관한다.
 * 다른 형제·자매 기록은 읽지도 쓰지도 않는다.
 */
object AllowanceStore {

    private const val SP = "songi_allowance"

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    private fun key(kid: String) = "k_$kid"

    fun list(context: Context, kid: String): List<AllowanceEntry> {
        val out = ArrayList<AllowanceEntry>()
        val raw = try {
            sp(context).getString(key(kid), null)
        } catch (_: Throwable) {
            null
        }
        if (raw.isNullOrBlank()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val date = o.optString("date", "")
                if (id.isEmpty() || date.isEmpty()) continue
                out.add(
                    AllowanceEntry(
                        id = id,
                        date = date,
                        isIncome = o.optBoolean("income", false),
                        amount = Math.max(0, o.optInt("amount", 0)),
                        memo = o.optString("memo", ""),
                        createdAt = o.optLong("createdAt", 0L)
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun save(context: Context, kid: String, list: List<AllowanceEntry>) {
        try {
            val arr = JSONArray()
            for (e in list) {
                val o = JSONObject()
                    .put("id", e.id)
                    .put("date", e.date)
                    .put("income", e.isIncome)
                    .put("amount", e.amount)
                    .put("memo", e.memo)
                    .put("createdAt", e.createdAt)
                arr.put(o)
            }
            sp(context).edit().putString(key(kid), arr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    /** 새 항목 추가 — createdAt 은 최초 입력 시각 (지금) */
    fun add(
        context: Context,
        kid: String,
        date: String,
        isIncome: Boolean,
        amount: Int,
        memo: String,
        now: Long = System.currentTimeMillis()
    ): AllowanceEntry {
        val entry = AllowanceEntry(
            id = "a" + now.toString(36) + UUID.randomUUID().toString().substring(0, 4),
            date = date,
            isIncome = isIncome,
            amount = amount,
            memo = memo.trim(),
            createdAt = now
        )
        val cur = ArrayList(list(context, kid))
        cur.add(entry)
        save(context, kid, cur)
        return entry
    }

    fun delete(context: Context, kid: String, id: String) {
        val cur = list(context, kid).filter { it.id != id }
        save(context, kid, cur)
    }

    fun summary(list: List<AllowanceEntry>): AllowanceSummary {
        var tIn = 0
        var tOut = 0
        for (e in list) {
            if (e.isIncome) tIn += e.amount else tOut += e.amount
        }
        return AllowanceSummary(tIn, tOut, tIn - tOut)
    }

    fun balance(context: Context, kid: String): Int = summary(list(context, kid)).balance
}
