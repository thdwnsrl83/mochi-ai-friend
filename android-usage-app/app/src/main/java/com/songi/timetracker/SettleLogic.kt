package com.songi.timetracker

import java.time.LocalDate
import java.util.Locale

/**
 * 사용시간 정산 시트(vacation-time)의 확정 기록 한 줄.
 * GET ?action=list 응답의 records[] → publicRecord_() 한 줄과 같은 모양:
 *   { date, kid, minutes, overMin, exactChips, payoutChips, paid, confirmed, updatedAt }
 */
data class SettleRec(
    val date: String,
    val kid: String,
    val minutes: Int,
    val overMin: Int,
    val exactChips: Int,
    val payoutChips: Int,
    val paid: Boolean,
    val confirmed: Boolean,
    val updatedAt: String
)

enum class SettleStatus { UNPAID, PAID, NO_CHIPS }

/**
 * 「정산 확인」 탭의 순수 로직 — vacation-time/index.html 의 &mode=kid 화면과 100% 같은 규칙.
 *  - 이 기기 주인(Prefs.kid)의 확정(confirmed == true) 기록만, 날짜 최신순
 *  - 낼 칩(payoutChips)은 서버(Code.gs calcChips_)가 지급 모드(exact / round100)까지 반영해 계산해 둔 값
 *  - 미정산 = 낼 칩 > 0 && paid == false
 */
object SettleLogic {

    private val WEEKDAYS = arrayOf("월", "화", "수", "목", "금", "토", "일")

    /** 이 아이의 확정 기록만 남겨 날짜 내림차순(최신순)으로 */
    fun confirmedFor(records: List<SettleRec>, kid: String): List<SettleRec> =
        records.filter { it.kid == kid && it.confirmed }.sortedByDescending { it.date }

    /** 미정산(낼 칩이 있고 아직 정산하지 않은) 확정 기록 */
    fun unpaidOf(list: List<SettleRec>): List<SettleRec> =
        list.filter { it.payoutChips > 0 && !it.paid }

    fun unpaidChips(list: List<SettleRec>): Int = unpaidOf(list).sumOf { it.payoutChips }

    fun paidCount(list: List<SettleRec>): Int = list.count { it.payoutChips > 0 && it.paid }

    fun statusOf(r: SettleRec): SettleStatus = when {
        r.payoutChips <= 0 -> SettleStatus.NO_CHIPS
        r.paid -> SettleStatus.PAID
        else -> SettleStatus.UNPAID
    }

    /** 요약 카드 큰 글씨 — "낼 칩 합계 1,300칩 · 1건" / "모두 정산 완료했어요! 🎉" / "아직 확정된 내역이 없어요" */
    fun summaryText(list: List<SettleRec>): String {
        val unpaid = unpaidOf(list)
        return when {
            list.isEmpty() -> "아직 확정된 내역이 없어요"
            unpaid.isEmpty() -> "모두 정산 완료했어요! 🎉"
            else -> "낼 칩 합계 ${fmtNum(unpaidChips(list))}칩 · ${unpaid.size}건"
        }
    }

    fun summarySubText(list: List<SettleRec>): String {
        val unpaid = unpaidOf(list)
        return when {
            list.isEmpty() -> "확정되면 여기에 보여요"
            unpaid.isEmpty() -> "확정 ${list.size}건 모두 정산 완료"
            else -> "확정 ${list.size}건 중 ${paidCount(list)}건 정산 완료"
        }
    }

    fun fmtNum(n: Int): String = String.format(Locale.KOREA, "%,d", n)

    fun fmtMin(totalMin: Int): String {
        if (totalMin <= 0) return "0분"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h == 0 -> "${m}분"
            m == 0 -> "${h}시간"
            else -> "${h}시간 ${m}분"
        }
    }

    fun parseDate(s: String): LocalDate? = try {
        LocalDate.parse(s.trim())
    } catch (_: Throwable) {
        null
    }

    fun weekdayKo(d: LocalDate): String = WEEKDAYS[d.dayOfWeek.value - 1]

    /** "2026-12-30" → "12-30(수)" */
    fun shortDate(date: String): String {
        val d = parseDate(date) ?: return date
        return String.format(Locale.KOREA, "%02d-%02d(%s)", d.monthValue, d.dayOfMonth, weekdayKo(d))
    }

    /** 사용일 다음 날이 지급일 (vacation-time/index.html 의 payDate = addDays(date, 1) 과 동일) */
    fun payDate(date: String): String {
        val d = parseDate(date) ?: return date
        return d.plusDays(1).toString()
    }

    /** "사용일 12-30(수) → 지급일 12-31(목)" */
    fun dateLabel(date: String): String = "사용일 ${shortDate(date)} → 지급일 ${shortDate(payDate(date))}"

    fun useText(r: SettleRec): String =
        if (r.overMin > 0) "사용 ${fmtMin(r.minutes)} · 초과 ${fmtMin(r.overMin)}"
        else "사용 ${fmtMin(r.minutes)} · 초과 없음 (기본 이내)"

    /** markPaid 응답의 error(Code.gs) → 화면에 보여 줄 사유 */
    fun payErrorText(raw: String): String {
        val e = raw.trim()
        return when {
            e.isEmpty() -> "알 수 없는 오류"
            e.contains("not confirmed", true) -> "아직 확정되지 않은 기록이에요"
            e.contains("record not found", true) -> "시트에서 이 날짜 기록을 찾지 못했어요"
            e.contains("unknown action", true) -> "시트가 markPaid 를 받지 못했어요 (배포 버전 확인)"
            e.contains("invalid JSON", true) -> "요청 형식이 잘못됐어요"
            else -> e
        }
    }
}
