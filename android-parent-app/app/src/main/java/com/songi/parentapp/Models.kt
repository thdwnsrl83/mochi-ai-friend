package com.songi.parentapp

/**
 * 「우리집 부모님」 데이터 모델 (Android·org.json 의존성 없음 → 순수 로직 단위 테스트와 함께 컴파일).
 */

/* ─────────────────────────── 데이터 모델 ─────────────────────────── */

data class VacationConfig(val freeMin: Int, val chipPer30: Int, val payoutMode: String)

data class SettleRec(
    val date: String,
    val kid: String,
    val minutes: Int,
    val overMin: Int,
    val exactChips: Int,
    val payoutChips: Int,
    val paid: Boolean,
    val confirmed: Boolean,
    val updatedAt: String,
    /** v1.11 — 키오스크 「핸드폰&태블릿」 결제 자동 연동 정보 (vacation-time list records[]) */
    val kioskPaid: Int = 0,
    val shortage: Int = 0,
    val kioskAt: String = "",
    /** v1.11 — 지난 날 0칩 자동 정산완료 합성 행 여부 */
    val autoZeroPaid: Boolean = false
)

/** v1.2 — 기기(DeviceUsage)가 함께 보내온 앱별 사용시간 합계 한 줄 [{app, sec, inst, del}] */
data class AppUsageRec(
    val app: String,
    val sec: Int,
    val inst: Boolean = false,   // 이 날짜에 새로 설치된 앱
    val del: Boolean = false     // 지금 기기에 없음(삭제됨 — 캐시에 남은 기록)
)

/**
 * v1.2 — 기기(DeviceUsage)가 함께 보내온 타임라인 구간 한 줄 [{s:"HH:mm", e:"HH:mm", app, sec, k?}]
 * v1.6 — k: 없거나 "use" 면 기존 사용 구간 / "install" · "uninstall" 은 앱 설치·삭제 시각 (s == e, sec == 0)
 */
data class TimelineRec(
    val s: String,
    val e: String,
    val app: String,
    val sec: Int,
    val k: String = "use"
)

data class DeviceUse(
    val date: String,
    val kid: String,
    val device: String,
    val minutes: Int,
    val updatedAt: String,
    /** v1.2 — 앱별 사용시간 합계 (v2.5 기기 앱이 보내온 것 · 구버전 기기 데이터는 빈 목록) */
    val apps: List<AppUsageRec> = emptyList(),
    /** v1.2 — 시간순 사용 구간 (v2.5 기기 앱이 보내온 것 · 구버전 기기 데이터는 빈 목록) */
    val timeline: List<TimelineRec> = emptyList()
)

data class AllowanceRec(
    val id: String,
    val kid: String,
    val type: String,          // "in"(수입) | "out"(지출)
    val amount: Int,
    val date: String,
    val category: String,
    val memo: String,
    val createdAt: String
) {
    val isIncome: Boolean get() = type == "in"
}

data class StudyLogRec(
    val date: String,
    val kid: String,
    val seconds: Int,
    val chips: Int,
    val settled: Boolean,
    val updatedAt: String
)

data class PcUsageRec(
    val id: String,
    val date: String,
    val pc: String,
    val kid: String,
    val event: String,
    val minutes: Int,
    val usedSec: Int,
    val remainSec: Int,
    val remainingMinutes: Int,
    val status: String,
    val updatedAt: String
)

data class VacationData(
    val records: List<SettleRec>,
    val deviceUsage: List<DeviceUse>,
    val config: VacationConfig,
    val allowances: List<AllowanceRec>,
    val studyLogs: List<StudyLogRec>,
    val pcUsage: List<PcUsageRec>,
    val schedules: List<ScheduleRec>,
    val serverTime: String
)

/** 가족 스케줄 한 줄 (FamilySchedule 시트) — who: 가족전체/엄마/아빠/이산/이서/이설/이수/이솔 */
data class ScheduleRec(
    val id: String,
    val date: String,
    val time: String,
    val endDate: String,
    val title: String,
    val who: String,
    val memo: String,
    val color: String,
    val createdBy: String,
    val updatedAt: String
)

data class SnackItem(val label: String, val chips: Int)

data class ChipRecord(
    val id: String,
    val date: String,
    val time: String,
    val ts: Long,
    val who: String,
    val minutes: List<Int>,       // [0]=PC, [1]=핸드폰(과거), [2]=태블릿(과거), [3]=TV
    val ptChips: Int,
    val snacks: List<SnackItem>,
    val chips: List<Int>,         // [검정100, 하양200, 파랑300, 빨강400, 초록500]
    val change: Map<Int, Int>,    // {100: n, ...}
    val needed: Int,
    val paid: Int,
    val changeChips: Int,
    val changeBreakdown: String,
    val photoId: String,
    val photoUrl: String,
    val updatedAt: String,
    /** v1.11 — 「핸드폰&태블릿」 정산 대상 날짜(아이앱 정산일, YYYY-MM-DD). 없으면 '' → 결제일 전날 */
    val settleDate: String = ""
)

data class SnackMenu(
    val code: String,
    val name: String,
    val origPrice: Int,
    val chipPrice: Int,
    val updatedAt: String
)

data class KioskData(val records: List<ChipRecord>, val snacks: List<SnackMenu>)

/** v1.3 — 위치 · 동선: 아이·기기별 최신 핀 (시트 LocationCurrent · GET ?action=locations 의 current[]) */
data class LocationCurrentRec(
    val key: String,
    val kid: String,
    val device: String,      // "폰" | "태블릿" (화면 표시는 핸드폰/태블릿)
    val lat: Double,
    val lng: Double,
    val acc: Double,
    val speed: Double,
    val battery: Int,        // % (-1 = 모름)
    val moving: Boolean,
    val updatedAt: String    // ISO UTC
)

/** v1.3 — 위치 · 동선: 날짜별 기록점 (시트 LocationLog · GET ?action=locations 의 log[]) */
data class LocationLogRec(
    val id: String,
    val date: String,        // YYYY-MM-DD
    val time: String,        // HH:mm:ss (KST)
    val kid: String,
    val device: String,
    val lat: Double,
    val lng: Double,
    val acc: Double,
    val speed: Double,
    val battery: Int,
    val kind: String,        // "move" | "stay"
    val createdAt: String    // ISO UTC
)

/** v1.3 — GET ?action=locations 응답 */
data class LocationData(
    val date: String,
    val current: List<LocationCurrentRec>,
    val log: List<LocationLogRec>,
    val serverTime: String
)

/** 영단어 28단어 (assets/words28.json) 한 줄 — 단어·날짜·품사·뜻·발음·어형 변형·예문 */
data class WordEntry(
    val word: String,
    val date: String,
    val pos: String,
    val mean: String,
    val pron: String,
    val past: String,
    val ing: String,
    val pl: String,
    val deriv: String,
    val tip: String,
    val exEn: String,
    val exKo: String
)
