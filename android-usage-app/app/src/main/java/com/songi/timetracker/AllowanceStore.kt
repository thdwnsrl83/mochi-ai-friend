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
 *  - category  : 분류 — 지출(간식·식사·학용품·취미·쇼핑·기타) / 수입(용돈·선물·심부름·기타), 없으면 "기타"
 *  - createdAt : 최초 입력 시각 (ms) — 화면에 "최초 입력: YYYY-MM-DD HH:mm" 로 표시
 */
data class AllowanceEntry(
    val id: String,
    val date: String,
    val isIncome: Boolean,
    val amount: Int,
    val memo: String,
    val category: String,
    val createdAt: Long
)

data class AllowanceSummary(val totalIn: Int, val totalOut: Int, val balance: Int)

/**
 * 용돈기입장 저장소 — SharedPreferences JSON, 아이 이름별로 따로 보관한다.
 * 다른 형제·자매 기록은 읽지도 쓰지도 않는다.
 */
object AllowanceStore {

    private const val SP = "songi_allowance"

    /** v2.1 분류 목록 — 지출 6종 · 수입 4종 */
    val EXPENSE_CATS: List<String> = listOf("간식", "식사", "학용품", "취미", "쇼핑", "기타")
    val INCOME_CATS: List<String> = listOf("용돈", "선물", "심부름", "기타")

    fun categoriesFor(isIncome: Boolean): List<String> = if (isIncome) INCOME_CATS else EXPENSE_CATS

    /** 목록에 없는 분류(예전 데이터 · 빈 값)는 "기타" 로 안전하게 맞춘다 */
    fun normalizeCategory(raw: String?, isIncome: Boolean): String {
        val c = (raw ?: "").trim()
        return if (c in categoriesFor(isIncome)) c else "기타"
    }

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
                val inc = o.optBoolean("income", false)
                out.add(
                    AllowanceEntry(
                        id = id,
                        date = date,
                        isIncome = inc,
                        amount = Math.max(0, o.optInt("amount", 0)),
                        memo = o.optString("memo", ""),
                        category = normalizeCategory(o.optString("category", "기타"), inc),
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
                    .put("category", e.category)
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
        category: String = "기타",
        now: Long = System.currentTimeMillis()
    ): AllowanceEntry {
        val entry = AllowanceEntry(
            id = "a" + now.toString(36) + UUID.randomUUID().toString().substring(0, 4),
            date = date,
            isIncome = isIncome,
            amount = amount,
            memo = memo.trim(),
            category = normalizeCategory(category, isIncome),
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

    /**
     * v2.2: 기존 항목 수정 — 최초 입력 시각(createdAt)과 id 는 절대 덮어쓰지 않고 그대로 유지한다.
     * 수입/지출 · 금액 · 날짜 · 분류 · 내용만 바꿔 저장한다.
     */
    fun update(
        context: Context,
        kid: String,
        id: String,
        date: String,
        isIncome: Boolean,
        amount: Int,
        memo: String,
        category: String = "기타"
    ): Boolean {
        val cur = ArrayList(list(context, kid))
        val idx = cur.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val old = cur[idx]
        cur[idx] = old.copy(
            date = date,
            isIncome = isIncome,
            amount = Math.max(0, amount),
            memo = memo.trim(),
            category = normalizeCategory(category, isIncome)
        )
        save(context, kid, cur)
        return true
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

    /** v2.1: 기간(YYYY-MM-DD ~ YYYY-MM-DD, 양끝 포함) 안의 분류별 합계 — 금액 큰 순 */
    fun categoryTotals(list: List<AllowanceEntry>, start: String, end: String, isIncome: Boolean): List<Pair<String, Int>> {
        val map = LinkedHashMap<String, Int>()
        for (e in list) {
            if (e.isIncome != isIncome) continue
            if (e.date < start || e.date > end) continue
            val c = normalizeCategory(e.category, e.isIncome)
            map[c] = (map[c] ?: 0) + e.amount
        }
        return map.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    /** v2.1: 기간 요약 (총 수입 · 총 지출 · 건수) */
    fun periodSummary(list: List<AllowanceEntry>, start: String, end: String): AllowanceSummary {
        var tIn = 0
        var tOut = 0
        for (e in list) {
            if (e.date < start || e.date > end) continue
            if (e.isIncome) tIn += e.amount else tOut += e.amount
        }
        return AllowanceSummary(tIn, tOut, tIn - tOut)
    }

    /**
     * v2.2: 통장식 누적 잔액 — 전체 내역을 오래된 순(date → createdAt → id)으로 합산해
     * 각 거래 직후의 잔액(runningBalance)을 id 별로 돌려준다.
     * 목록을 날짜 검색·수입/지출 필터로 일부만 보여 줘도 각 거래 시점의 실제 잔액이 흔들리지 않는다.
     */
    fun runningBalances(list: List<AllowanceEntry>): Map<String, Int> {
        val out = HashMap<String, Int>()
        var run = 0
        val chrono = list.sortedWith(
            compareBy<AllowanceEntry> { it.date }.thenBy { it.createdAt }.thenBy { it.id }
        )
        for (e in chrono) {
            run += if (e.isIncome) e.amount else -e.amount
            out[e.id] = run
        }
        return out
    }
}
