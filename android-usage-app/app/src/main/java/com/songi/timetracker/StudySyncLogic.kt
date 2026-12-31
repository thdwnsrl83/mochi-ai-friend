package com.songi.timetracker

/**
 * v2.4 영단어 공부 시간 → 시트 `StudyLog` 탭 전송 규칙 (순수 로직 — JVM 단위 테스트 대상).
 *
 *  - 공부 타이머가 1초씩 쌓일 때: 마지막으로 보낸 초보다 60초 이상 늘면 주기 전송
 *  - 화면을 나갈 때 · 21:00 정산 때 · 앱을 열 때: 마지막으로 보낸 초보다 늘었으면 전송
 *  - 서버(saveStudyLog)는 (date, kid) 1행 upsert 라 같은 날 여러 번 보내도 한 줄로 갱신된다.
 */
object StudySyncLogic {

    /** 주기 전송 간격(초) — 60초마다 */
    const val PERIODIC_SEC = 60

    /** 보낼 필요가 있는지 — 오늘 공부 시간이 마지막 전송량보다 늘었나 */
    fun shouldSend(lastSentSec: Long, currentSec: Long): Boolean {
        return currentSec > 0L && currentSec > lastSentSec
    }

    /** 주기 전송 시점인지 — 60초 이상 새로 쌓였나 */
    fun shouldSendPeriodic(lastSentSec: Long, currentSec: Long): Boolean {
        return currentSec > 0L && currentSec - lastSentSec >= PERIODIC_SEC
    }

    /** 전송할 초 — 하루(86400초)를 넘지 않게 (Code.gs saveStudyLog 제한) */
    fun clampedSeconds(currentSec: Long): Int = Math.max(0, Math.min(86400L, currentSec)).toInt()
}
