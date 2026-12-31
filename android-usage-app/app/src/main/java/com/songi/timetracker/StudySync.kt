package com.songi.timetracker

import android.content.Context

/**
 * v2.4 영단어 공부 시간 → 시트 `StudyLog` 탭 (날짜·아이 1행 upsert) 전송.
 *  - 60초마다(공부 타이머) · 화면을 나갈 때 · 21:00 정산 때(SendWorker) · 앱을 열 때
 *  - 마지막으로 보낸 초(Prefs.studySentSec)보다 늘었을 때만 보낸다 (같은 값 반복 전송 없음)
 *  - 사용 정보 접근 권한과 무관하게 동작한다 (공부 시간은 사용시간 권한이 필요 없다)
 */
object StudySync {

    /** 지금 초를 그대로 시트로 보낸다 (네트워크 — 백그라운드 스레드에서 호출) */
    fun sendNow(prefs: Prefs, date: String, secs: Long): Boolean {
        val kid = prefs.kid
        if (kid.isNullOrEmpty()) return false
        val clamped = StudySyncLogic.clampedSeconds(secs)
        if (clamped <= 0) return false
        val r = try {
            SheetClient.saveStudyLog(prefs.apiUrl, date, kid, clamped)
        } catch (_: Throwable) {
            SheetClient.WriteResult(false, "network")
        }
        if (r.ok) prefs.markStudySent(date, secs)
        return r.ok
    }

    /**
     * 그 날짜 공부 시간이 마지막 전송량보다 늘었을 때만 보낸다.
     * @return 이번에 보냈으면 true (보낼 필요 없었거나 실패면 false)
     */
    fun sendIfChanged(context: Context, prefs: Prefs, date: String = UsageCollector.todayString()): Boolean {
        val kid = prefs.kid
        if (kid.isNullOrEmpty()) return false
        val secs = StudyStore.seconds(context, kid, date)
        if (!StudySyncLogic.shouldSend(prefs.studySentSec(date), secs)) return false
        return sendNow(prefs, date, secs)
    }
}
