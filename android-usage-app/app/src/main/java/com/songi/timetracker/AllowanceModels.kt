package com.songi.timetracker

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
 * v2.4: GET ?action=list 응답의 allowances[] 한 줄 — 시트 `Allowance` 탭(부모님 앱과 공용).
 *   { id, kid, type:'in'|'out', amount, date, category, memo, createdAt(ISO) }
 */
data class RemoteAllowance(
    val id: String,
    val kid: String,
    val isIncome: Boolean,
    val amount: Int,
    val date: String,
    val category: String,
    val memo: String,
    val createdAt: String
)

/**
 * v2.4: GET ?action=list 응답의 studyLogs[] 한 줄 — 시트 `StudyLog` 탭(부모님 앱과 공용).
 *   { date, kid, seconds, chips, settled, updatedAt }
 */
data class RemoteStudyLog(
    val date: String,
    val kid: String,
    val seconds: Int,
    val chips: Int,
    val settled: Boolean,
    val updatedAt: String
)

/**
 * v2.4: 시트 `Allowance` 탭에 아직 반영하지 못한 변경 한 건.
 *  - op = "save"   : 이 id 의 항목을 saveAllowance 로 upsert 해야 함
 *  - op = "delete" : 이 id 를 deleteAllowance 로 지워야 함 (그때까지 시트의 같은 id 는 되살리지 않는다)
 */
data class PendingOp(val op: String, val id: String)
