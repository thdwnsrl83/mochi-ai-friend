# 우리집 부모님 (SongiParentApp.apk) v1.11

다섯 아이(이산·이서·이설·이수·이솔)의 **가족 현황을 한눈에 보고 고치는 부모님 전용 안드로이드 앱**.
애들용 「우리집 통합어플」(`com.songi.timetracker`)과 **별도 패키지**(`com.songi.parentapp`)라서
같은 폰에 동시에 설치할 수 있고, 같은 debug 키스토어(`/workspace/.android/debug.keystore`, SHA-256 `48953edf…`)로 서명한다.

- 패키지: `com.songi.parentapp` · 앱 이름: `우리집 부모님` · minSdk 26 / targetSdk 34
- 버전: **v1.11** (`versionCode 12`, `versionName 1.11`) — v1.10 의 7탭·Optimistic UI·캐시·Words·시험지 PDF·타임라인 설치/삭제 배지·전체화면 동선 지도·키오스크 칩 배지 자동 줄바꿈(`FlowLayout`)·PC 기록 행 오른쪽 시각·PC 최근 기록 남은 시간만·용돈기입장 `제외` 체크박스 그대로 + **🛒 키오스크 구매내역 「핸드폰&태블릿」 문구를 `{M}월{d}일 핸드폰 초과시간 (시간 · 칩칩)` 으로(settleDate 규칙)** + **📱 `핸드폰 사용시간` 탭 상단 전환 탭 `일별 사용시간` | `미정산 내역`(정말 미정산인 지난 날만 · 아이 필터 · `미정산 N건 · 합계 X,XXX칩`)**
- 권한: **INTERNET 만** (사용정보 접근·시스템 설정 수정·카메라·위치 없음 — 지도는 WebView 로만 표시)
- 실시간 백엔드: `vacation-time` Apps Script(배포 ID `AKfycbw_p1zPCKO…`, **버전 8** — list 15초 캐시+무효화 · saveSchedule 클라이언트 id 채택 · `Words` 탭/`?action=words` 60초 캐시 · 위치 전용 경량 `?action=locations`) + `chip-ledger` Apps Script(`AKfycbxWe_IBdDIw9…`, 변경 없음)

## v1.11 변경 (2027-01-02)

- **🛒 키오스크 구매내역 「핸드폰&태블릿」 정산 대상 날짜 표시 (Code.gs · chip-ledger 웹 무변경)**
  - 사용자 지정 문구: `1월1일 핸드폰 초과시간 (1시간 36분 · 1,600칩)` — 일반 형식 `{M}월{d}일 핸드폰 초과시간 ({시간} · {칩}칩)`.
  - 날짜 규칙은 `chip-ledger ptSettleDateOf` · `vacation-time kioskTargetDate_` 와 1:1 동일: 기록의 `settleDate`(최상위 우선, 없으면 `itemsJson.settleDate`)가 `YYYY-MM-DD` 로 유효하고 결제일 `date` 이하이면 그 날짜, 없거나 유효하지 않으면 결제일 전날. 예) `2027-01-02` → `2027-01-01` → `1월1일`. 연도 경계 `2027-01-01` → `2026-12-31` → `12월31일`.
  - **PC / TV / 간식 / 과거 핸드폰·태블릿 분** 표시 문구는 기존 그대로. 날짜가 깨진 기록만 예전 문구 `핸드폰&태블릿 (…)` 로 폴백.
  - `Models.ChipRecord.settleDate: String = ""` 추가 · `ParentsApi.parseRecords` 가 `settleDate` → `itemsJson.settleDate` → `items.settleDate` 순으로 추출 · `ParentCacheCodec` KREC 18번 칸에 저장(옛 17칸 캐시는 `""`). 편집(`update`)은 `settleDate` 를 보내지 않아 Code.gs 가 기존 값을 보존.
  - 순수 로직: `ptSettleDateOf(date, settleDate)` · `fmtSettleDateCompact(date)` · `ptSummaryText(r)` — `itemsSummary(r)` 의 `ptChips > 0` 부분만 교체.
- **📱 `핸드폰 사용시간` 탭 상단 전환 탭 — `일별 사용시간` | `미정산 내역`**
  - `미정산 내역` 에는 **정말 미정산인 것만**: `date < 오늘(KST)` 이면서 `!paid && payoutChips > 0`. (정산완료 ✓ · 0칩 자동완료 ✓ · 부분 납부 배지 등은 모두 제외 — 별도 상태 배지 없이 `미정산` 하나)
  - **기록(`records[]`) 행이 없고 `deviceUsage` 만 있는 지난 날도 포함** — 핸드폰+태블릿 분을 합산해 `calcChips` 로 `overMin · payoutChips` 계산. 예) 2027-01-02 기준 1/1 이서 296분 → 1,900칩 · 이솔 415분 → 3,900칩, 12/31 이산 기록 1,900칩 → 3건 합계 7,700칩.
  - 필터는 기존 상단 `전체 | 이산·이서·이설·이수·이솔` 알약 그대로. 상단 요약 1줄 `미정산 N건 · 합계 X,XXX칩`, 0건이면 `미정산 내역이 없어요! 🎉`.
  - 각 항목: `1월 1일 (금) · 이솔`(제목) / `6시간 55분 (초과 235분)`(상세) / `3,900칩` / 빨간 `미정산` 배지.
  - **추가 네트워크 조회 없음** — 기존 `refreshAll` 의 `vacation-time ?action=list` 응답(`records` · `deviceUsage` · `config`)만 사용. `SettleRec` 에 `kioskPaid · shortage · kioskAt · autoZeroPaid`(기본값) 파싱 · `ParentCacheCodec` REC 10~13번 칸 추가(옛 9칸 캐시는 기본값).
  - 순수 로직: `UnpaidItem` · `UnpaidSummary` · `unpaidSettleItems(records, usage, config, kidFilter, today)` · `unpaidSummary(items)` · `unpaidDateLabel` · `unpaidItemTitle` · `unpaidItemDetail` · `unpaidItemText`. `renderPhone` 은 `phoneMode == "unpaid"` 일 때 `DateBar` 를 숨기고 `renderUnpaid(v)` 를 그린다.
  - `일별 사용시간` · 수정/삭제 · 정산완료 체크 · PC · 용돈기입장 제외 · 영단어 · 카카오맵 등 기존 기능 100% 보존. UA `SongiParentApp/1.11`.
- APK: `/workspace/downloads/SongiParentApp.apk` (== `SongiParentApp-v1.11.apk`) — `versionCode 12` / `versionName 1.11` / 7,085,562 bytes / 서명 SHA-256 `48953edf…2dcb06`(v1.10 과 동일 → 덮어쓰기 설치) / 파일 SHA-256 `c2bb3e27f5a2b5d84bb11e41ce8c2a73fb6f50ea6ad12e62c9020f381f756fed`.
- Drive: `우리집 PC방 컨트롤러`(`1oENjzOwkddBN943Nc-tBTsxonuxeufO9`) 에 `SongiParentApp-v1.11.apk`(`1fa7qhmSZVcnq51FfaADzI-XYalQyHNHx`) 업로드 · 재다운로드 SHA-256 일치 · 구버전 `SongiParentApp-v1.10.apk`(`1b6ARJcXh07i5q3X3pIRRiIplAwwtzN0A`) 휴지통 이동.
- 검증: `work/apk-parent-v111-verify/ParentV111LogicTest.kt` **56/56 OK**(settleDate 있음/없음/미래 무시/연도 경계/형식 오류 · 문구 정확 일치 · PC·TV·간식 무영향 · 미정산 조건/기록 없는 날 deviceUsage 합산/아이 필터/라이브 모양 3건 7,700칩/0건/exact 모드 · 캐시 왕복·옛 캐시 호환) · 회귀 `PcRowTextTest` 116/116 · `AllowanceExcludeTest` 45/45 · `FlowLogicTest` 49/49 · `PcRowStampTest` 32/32 · `verify_apk_parent_v111.py` **60/60 OK**(aapt2 · apksigner 서명 일치 · 빌드 소스 diff 없음 · 소스 정적 · dex 문자열). **실기기 렌더링은 검증 못 함** — 코드·계산·정적 검증만.

## v1.10 변경 (2027-01-01)

- **🕒 `PC 사용시간` 탭 `최근 사용 기록` — 사용 시작 · 일시정지 · 종료 시각 옆에 「남은 시간만」 (Code.gs · pc-kiosk 무변경)**
  - 사용자 요청: "사용시작, 일시정지, 종료시 컴터작동기록시간 옆에 남은시간만 표기해줘" — v1.9 에서 목록 부제의 `사용 · 남은` 을 둘 다 걷어 냈더니, 사용 시작·일시정지·종료 때 남은 시간이 보이지 않아 **사용 시간은 빼고 남은 시간만** 시각 옆에 붙입니다.
  - **`ParentLogic.kt` 순수 로직**: `pcRowRemainSec(r)` (remainSec > 0 우선 → 없으면 remainingMinutes × 60 → 둘 다 없으면 0) · `pcRowRemainLabel(r) = "남은 ${fmtHms(pcRowRemainSec(r))}"`. `pcRowText` 부제:
    - `사용 시작` / `이어하기` → `로그인 시각 17:13 · 남은 02:02:59` (남은 시간이 없으면 v1.9 그대로 `로그인 시각 17:13`; 시각이 없고 남은 시간만 있으면 `남은 02:02:59`)
    - `일시정지` → `일시정지 시각 18:48 · 남은 00:28:24` (남은 시간 0이면 v1.9 그대로, 시각 없으면 `남은 …`)
    - `바로 종료` · `대기 30분 종료` · `시간 만료` · `프로그램 종료` · `사용 종료` · `로그아웃` → `종료 시각 18:48 · 남은 00:28:24` — **0초(시간 만료)도 `남은 00:00:00` 으로 표시** (시각 없으면 `남은 00:00:00`)
    - `전원 켜짐` · `전원 꺼짐` · `시간 충전 …` · 기타 · 상태 행(`pcNlive`)은 v1.9 그대로. **`usedSec`(사용 시간)은 어디에도 넣지 않는다.**
    - 포맷은 v1.9 상태 행과 같은 `fmtHms` (HH:MM:SS) — 예: 실제 이산 데이터 12:58 → `로그인 시각 12:58 · 남은 04:13:34`, 17:13 → `로그인 시각 17:13 · 남은 02:02:59`, 18:48 일시정지/바로 종료 → `남은 00:28:24`, 14:18 시간 만료 → `종료 시각 14:18 · 남은 00:00:00`.
- **🪙 `용돈기입장` 내역 각 줄 `제외` 체크박스 — 로컬 전용, 통계에서만 제외 (Code.gs · 시트 스키마 · 아이들 앱 무변경)**
  - 사용자 확정 사양: 수입·지출 분류 목록(`EXPENSE_CATS` · `INCOME_CATS` · `지출 분류 비율` 칩)은 **기존 그대로** — `제외` 분류를 추가하지 않는다. 대신 **내역 목록 각 줄(수입·지출 모두)** 에 작은 `CheckBox("제외")` 하나를 둔다(기존 `수정` · `삭제` 버튼 그대로, `line3` 왼쪽에 배치).
  - 체크 상태는 `ParentCacheStore` (`SharedPreferences` 키 `excluded_allowance_ids`, `StringSet`) 에 로컬 저장 → 앱을 다시 열어도 유지되고 서버·시트로 보내지 않는다. `ParentLogic` 순수 로직 `withoutExcludedAllow(list, ids)` · `toggleExcludedId(ids, id)`.
  - **체크된 항목은 삭제되지 않고 목록에 그대로 보이며** 줄 내용이 살짝 흐려진다(`line1` · `meta` · `잔액` alpha 0.45, 체크박스·버튼은 또렷하게 유지).
  - **통계 계산에서 해당 항목만 제외**: `periodSummary(..., excludedIds)` (이번 달 수입 합계 · 지출 합계) · `expenseView(monthList, enabled, excludedIds)` (수입 대비 지출 %, `선택한 지출 X원 / 수입 Y원`, 분류별 금액·비율 막대). 체크 해제하면 즉시 다시 포함. **누적 잔액 · 줄별 통장식 잔액은 실제 돈 그대로 유지**(제외 체크와 무관).
  - v1.7 FlowLayout 칩 배지 줄바꿈 · v1.8 `pcRowStamp` 오른쪽 시각 · v1.9 시각 이벤트 라벨 · 7탭 전체 기능 100% 보존. UA `SongiParentApp/1.10`.
- APK: `/workspace/downloads/SongiParentApp.apk` (== `SongiParentApp-v1.10.apk`) — `versionCode 11` / `versionName 1.10` / 7,079,546 bytes / 서명 SHA-256 `48953edf…2dcb06`(v1.9 와 동일 → 덮어쓰기 설치) / 파일 SHA-256 `109dfb92e00a6f429756cc0e4d2f505e9dae44a2760335e82e72f38061d749a2`.
- 검증: `work/apk-parent-v110-verify/PcRowTextTest.kt` **116/116 OK**(실제 이산 데이터 행별 문자열 · 남은시간 0/대체(remainingMinutes) · 시각 없음 · usedSec 미표기 · 상태 행/전원/충전 회귀) · `AllowanceExcludeTest.kt` **45/45 OK**(제외 ON/OFF 시 수입·지출 합계·비율·분류 막대 재계산 · 목록·잔액 불변 · 분류 목록에 제외 없음) · `verify_apk_parent_v110.py` **92/92 OK**(aapt2 · apksigner · zip gap · dexdump · dex 문자열 · 소스 정적 · Code.gs/아이들 앱 무변경) · 회귀 `PcRowStampTest` 32/32 · `FlowLogicTest` 49/49 · v1.0 `ParentLogicTest` 171/171 OK. **실기기 렌더링은 검증 못 함** — 코드·계산·정적 검증만.

## v1.9 변경 (2027-01-01)

- **🕒 `PC 사용시간` 탭 `최근 사용 기록` 행 — 시각 이벤트 중심 부제 (Code.gs · pc-kiosk 무변경)**
  - 사용자 피드백: "목록에 사용 남은시간은 위에서 확인할수있잖아 / 내가 원한건 컴퓨터 켜진시간, 로그인한시간 / 종료한시간, 컴퓨터 꺼진시간 표시야". 사용·남은 시간은 위 1·2·3컴 상태 카드에 이미 실시간으로 보이므로, 목록 각 행의 부제에서 `사용 00:08:28 · 남은 04:13:34` 를 빼고 **이벤트가 일어난 시각과 그 의미**를 한 줄로 보여 줍니다. 오른쪽 v1.8 도장(`HH:mm` 초록 굵게 + `MM. dd.`)은 그대로입니다.
  - **`ParentLogic.kt` 순수 로직 신규** (`data class PcRowText(title, subtitle)` · `enum class PcRowKind` · `pcRowKind(r)` · `isPcLiveRow(r)` · `isPcLiveAlive(r, nowMs)` · `pcRowText(r, nowMs = 0L)`):
    - `전원 켜짐` → 제목 `1컴 · 전원 켜짐`, 부제 `컴퓨터 켜짐 · 12:55`
    - `사용 시작` / `이어하기` → 제목 `1컴 · 이산 로그인 (사용 시작)` / `1컴 · 이산 로그인 (이어하기)`, 부제 `로그인 시각 12:58`
    - `시간 충전 4시간` → 제목 그대로 `1컴 · 이산 시간 충전 4시간`, 부제 `충전 시각 12:58`
    - `일시정지` → 제목 그대로, 부제 `일시정지 시각 14:02`
    - `바로 종료` · `대기 30분 종료` · `시간 만료` · `프로그램 종료` · `사용 종료` · `로그아웃` → 제목 그대로, 부제 `종료 시각 14:02`
    - `전원 끄기`(실제 pc-kiosk 문구) · `전원 꺼짐` → 제목 `1컴 · 전원 꺼짐`, 부제 `꺼진 시각 14:05`
    - 상태 행(고정 id `pcNlive` · 60초 하트비트): `이산 사용 중` → 부제 `현재 사용 중 · 남은 03:28:34`(5분 넘게 수신이 없으면 `마지막 상태 · 사용 중 · 남은 …`), `대기 중` → `현재 대기 중`, `이산 일시정지` → `현재 일시정지 · 남은 …`, `이산 시간 충전 중` · `이산 시간 확인 중` · `부모님 모드` → `현재 …`
    - 그 밖의 수동 기록 → 제목 그대로, 부제 `기록 시각 HH:mm`. `updatedAt` 이 없거나 해석 불가면 시각 없는 짧은 라벨(`컴퓨터 켜짐` · `로그인` · `충전` · `종료` · `꺼짐` · `기록`).
  - **`MainActivity.buildPcUsageRow(r, nowMs)`**: `pcRowTitle` + `pcUsedRemainLabel` 대신 `pcRowText(r, nowMs)` 의 `title`·`subtitle` 을 그립니다. `renderPc` 가 `now` 를 넘겨 줍니다. `pcUsedRemainLabel` 함수는 호환용으로 남겨 두고 호출은 없앴습니다.
  - **pc-kiosk 확인만(재설치 불필요)** — `pc-kiosk.ps1.in` · 드라이브의 `pc-kiosk-1~3com.zip` 이 이미 `전원 켜짐` · `사용 시작` · `이어하기` · `시간 충전 …` · `일시정지` · `바로 종료` · `대기 30분 종료` · `시간 만료` · `전원 끄기` · `프로그램 종료` · 상태 행(`… 사용 중` · `일시정지` · `대기 중` · `시간 충전 중` · `시간 확인 중` · `부모님 모드` · `전원 끄기` · `프로그램 종료`)을 보내고 있습니다 — v1.9 앱 라벨이 이 실제 문구를 모두 처리합니다.
  - v1.7 FlowLayout 칩 배지 줄바꿈 · v1.8 `pcRowStamp` 오른쪽 시각 · 7탭 전체 기능 100% 보존. UA `SongiParentApp/1.9`.
- APK: `/workspace/downloads/SongiParentApp.apk` (== `SongiParentApp-v1.9.apk`) — `versionCode 10` / `versionName 1.9` / 7,077,906 bytes / 서명 SHA-256 `48953edf…2dcb06`(v1.8 과 동일 → 덮어쓰기 설치) / 파일 SHA-256 `4284a98a4e000933d0b6cc2da0ed0f65b9076d01efd7a1dfd1d9995144700b2e`.
- 검증: `work/apk-parent-v19-verify/PcRowTextTest.kt` **90/90 OK**(실제 pc-kiosk 이벤트 13종 · 상태 행 10종 · 오프라인/생존 경계 · KST 자정 · 시각 없음 · 이벤트 행 부제에 사용/남은 없음) · `verify_apk_parent_v19.py` **83/83 OK**(aapt2 · apksigner · dexdump `pcRowText`/`PcRowText`/`PcRowKind` · dex 문자열 · 소스 정적) · 회귀 `PcRowStampTest` 32/32 · `FlowLogicTest` 49/49 OK. **실기기 렌더링은 검증 못 함** — 코드·계산·정적 검증만.

## v1.8 변경 (2027-01-01)

- **🕒 `PC 사용시간` 탭 `최근 사용 기록` 각 행 오른쪽 시각 표시 (Code.gs 무변경)**
  - 실기기에서 `1컴 · 전원 켜짐` / `1컴 · 이산 이어하기` / `1컴 · 이산 사용 중` 같은 이벤트 기록이 실시간으로 들어왔는데, 각 행 오른쪽에 `01. 01.` 날짜만 보이고 **몇 시에 켜졌는지·사용을 시작했는지 시각이 빠져** 있었습니다.
  - **`ParentLogic.kt` 순수 로직 `pcRowStamp(updatedAt, date)` 신규** (`data class PcRowStamp(time, date)`): `updatedAt` ISO 시각을 `parseMillis` → `Asia/Seoul(KST)` 로 바꿔 **시각 `HH:mm`(24시간 · 예 `10:52`)** 과 **날짜 `MM. dd.`(예 `01. 01.`)** 를 돌려줍니다. `updatedAt` 이 없거나 해석 불가면 시각은 `""` 이고 `date`(`YYYY-MM-DD`)만 `MM. dd.` 로 표시합니다(날짜도 이상하면 원문 그대로).
  - **`MainActivity.buildPcUsageRow` 오른쪽 칸**: 기존 한 줄 `fmtShortKor(ms)`(`01. 01. 오전 10:52`) 대신 **`10:52`(14.5sp · `green_700` 굵게) 위 + `01. 01.`(12sp · `text_secondary`) 아래** 로 짧은 두 조각을 쌓습니다. 둘 다 `maxLines = 1` + `setHorizontallyScrolling(true)` 라 **줄이 꺾이거나 옆 `수정` 버튼과 겹치지 않습니다**. 두 조각 폭(≈39dp)이 `수정` 버튼(≈44dp)보다 좁아 오른쪽 칸 너비·가운데 칸 너비는 v1.7 과 동일합니다.
  - `fmtShortKor` 함수는 남겨 둠(호출 없음). v1.7 FlowLayout 칩 배지 줄바꿈·전 탭 기능 100% 보존. UA `SongiParentApp/1.8`.
- APK: `/workspace/downloads/SongiParentApp.apk` (== `SongiParentApp-v1.8.apk`) — `versionCode 9` / `versionName 1.8` / 서명 SHA-256 `48953edf…2dcb06`(v1.7 과 동일 → 덮어쓰기 설치) / 파일 SHA-256 `f62019c14c95d53d92a00d4f97cd02adc0ddfd625a7fe0b16ab560cb892ac8a1`.
- 검증: `work/apk-parent-v18-verify/PcRowStampTest.kt` **32/32 OK**(UTC→KST 자정 경계 · 24시간제 0채움 · +09:00/공백/숫자 ms 형식 · updatedAt 없음/오류 → 날짜만 · 스크린샷 4행 시각) · `verify_apk_parent_v18.py` **57/57 OK**(aapt2 · apksigner · dexdump pcRowStamp/FlowLayout/TextView.setHorizontallyScrolling · 소스 정적) · 회귀 `work/apk-parent-v17-verify` FlowLogic 49/49 OK. **실기기 렌더링은 검증 못 함** — 코드·계산·정적 검증만.

## v1.7 변경 (2027-01-01)

- **🧩 칩 배지 자동 줄바꿈 — `FlowLayout` (`FlowLayout.kt` 신규, `FlowLogic.kt` 순수 계산)**
  - 기존: `총 구매내역 합계` 카드의 `낸 칩`/`거스름` 배지 줄이 **`HorizontalScrollView` + 가로 `LinearLayout`** 이라 4번째 배지가 **화면 오른쪽 밖으로 잘려** 사라졌고(스크롤할 줄 모르는 배지 줄), `구매내역 목록` 카드의 `냄`/`거스름` 배지 줄은 가로 `LinearLayout` 안에서 폭이 모자라 **알약 안 글자가 두 줄(`● 빨강` / `×2`)로 찌그러졌다**.
  - 이제 칩 배지 행을 렌더링하는 **세 곳 모두**(`chipBadgeRow` = 합계 낸 칩·거스름, `buildKioskRecordRow` 의 `냄`, `거스름`)가 **`FlowLayout`**(커스텀 `ViewGroup`)을 쓴다: 자식을 **자연 크기**(`MeasureSpec.UNSPECIFIED`)로 재서 글자가 절대 줄바꿈되지 않게 하고(`maxLines = 1` 도 모든 알약 글자에 적용), 한 줄에 안 들어가면 **통째로 다음 줄**로 내린다(줄 안 세로 가운데 정렬 · `hGap`/`vGap`).
  - `FlowLayout.onMeasure`: `FlowLogic.arrangeLines(widths, avail, hGap)` 그리디 줄 나누기 → `lineHeights` · `maxLineWidth` · `totalHeight` 로 크기 결정. 한 항목이 한 줄 폭보다 넓으면 그 줄 폭(`AT_MOST`)으로 다시 잰다. `GONE` 자식은 건너뛴다. 자식 margin 은 쓰지 않고 `hGap`(같은 줄 이웃, 합계 6dp · 목록 5dp) · `vGap`(줄 사이, 합계 6dp · 목록 5dp)을 쓴다.
  - 360dp 폭 기준: 합계 카드(안쪽 300dp)에서 배지 4종 → 2줄, 5종 → 2~3줄로 모두 표시. 목록 카드 왼쪽 칸(~238dp)에서 `냄 ●검정×2 ●하양×2 ●파랑×2` + 둘째 줄 `●빨강×2` 로 자연스럽게 내려간다(320dp 폭에서도).
  - `flow.addView(pill)` 은 `LayoutParams` 없이 붙여 `FlowLayout.generateDefaultLayoutParams`(WRAP_CONTENT)를 쓴다.
- **키오스크 웹(`deploy/mochi-ai-friend/chip-ledger/`) — 확인만, 수정 없음**: `.kid-sum-chips`(아이 합계 카드 칩 배지) `display:flex; flex-wrap: wrap`, `.rec-line2`(구매내역 냄·거스름 줄) `flex-wrap: wrap`, `.sum-line` `flex-wrap: wrap`, `.pbadge` `white-space: nowrap` — 이미 줄바꿈 OK / 배지 안 글자 한 줄 고정.
- v1.6 기능(타임라인 설치·삭제 배지 · 실시간 미니 핀 · 전체화면 동선 지도 · 지도 성능 최적화 3종) **100% 보존**. UA `SongiParentApp/1.7`.
- APK: `/workspace/downloads/SongiParentApp.apk` (== `SongiParentApp-v1.7.apk`) — `versionCode 8` / `versionName 1.7` / 서명 SHA-256 `48953edf…2dcb06`(v1.6 과 동일 → 덮어쓰기 설치) / 파일 SHA-256 `153e6317f66fee332fbf18400991dbbcc1e560d626e853609af3e439210d4312`.
- 검증: `work/apk-parent-v17-verify/FlowLogicTest.kt` **49/49 OK**(줄 나누기 경계값 · 360dp/320dp·density 2.0/2.75/3.5 실기기 폭 재현 · 글꼴 확대 · 무작위 2000조합) · `verify_apk_parent_v17.py` **67/67 OK**(aapt2 · apksigner · dexdump · dex 문자열/클래스 · 소스 정적) · 회귀 `work/apk-parent-v16-verify` 32+37 OK. **실기기/에뮬레이터 렌더링(실제 픽셀 줄바꿈)은 검증 못 함** — 코드·계산 검증만.

## v1.6 변경 (2027-01-01)

- **🕒 타임라인 `📲 설치` · `🗑️ 삭제` 표시 (Code.gs 무변경)** — `Models.TimelineRec` 에 `val k: String = "use"` 추가. `ParentsApi.parseDeviceTimeline` 은 `k` 가 `install`/`uninstall` 이면 보존하고(그때는 `sec 0` 허용), 없거나 다른 값이면 `"use"`(기존 사용 구간 — `sec > 0` 만). `ParentCacheCodec` 은 timeline 5번째 칸에 `k` 를 저장하고 4칸짜리 옛 v1.5 캐시는 `"use"` 로 복원한다. `ParentLogic.timelineRows` 는 이벤트 항목(`k != "use"`)을 `sec 0` 이어도 통과시키고 `timelineRowTitle`(설치 `HH:mm · 앱 · 설치됨` / 삭제 `HH:mm · 앱 · 삭제됨` / 사용 기존 형식)·`timelineKindBadge`(`📲 설치` · `🗑️ 삭제`)를 추가. `renderPhoneTimeline` 은 **파란 `📲 설치` 배지**(`blue_100`/`blue_700`) · **빨간 `🗑️ 삭제` 배지**(`red_100`/`red_600`) + 기기 배지를 붙인다.
- **📍 실시간 위치 지도 미니 핀 축소** — 큰 초록 박스 말풍선(`.pin`) 대신 슬림한 **미니 핀 라벨**(`.sp`: 작은 컬러 점 + 라벨 + `🔋100%` 배터리 아이콘). `LocationLogic.miniPinTitle` 은 **`전체` 탭일 때만 이름**(`이산 9분전`), 아이를 고르면 이름을 숨기고 `9분전` 만 표시. `onReady` → `hideNote()` 로 **카카오맵 로드가 끝나면 우상단 `지도 준비 중…` 배지를 바로 숨긴다**.
- **🗺️ 전체화면 동선 지도 (`🗺️ 동선 지도 크게 보기` 버튼 → `SCR_LOCATION` 위 전체화면 오버레이, `assets/parent_route_map.html`)** — 왼쪽 위 원형 `←` 뒤로 버튼, 하단 떠 있는 `M월 d일 (요일) ▼` 날짜 시트(◀ ▶ · 가운데를 누르면 달력 · 미래 날짜 비활성 · 메인 날짜 바와 동기화), 하루 이동 경로 **매끈한 실선 폴리라인**(아이별 파랑 계열 `ROUTE_KID_COLORS`, 기본 `#2563EB`).
  - **머문 지점 `◎` 쌍동그라미**(흰 테두리 + 컬러 링 + 흰 속 + 컬러 점) — `LocationLogic.buildRouteNodes()` 가 연속으로 가까운 지점(반경 25m 이내 · 또는 `kind == "stay"` · 또는 2점 이상 3분 이상 머문 묶음)을 클러스터링해 시작/종료 시각·체류 분을 계산. 탭하면 흰색 둥근 말풍선에 `HH:mm ~ HH:mm · N분 머묾`(단독 점은 `HH:mm · 머묾`).
  - **이동 지점** — 10px 작은 점(흰 테두리). 탭하면 말풍선에 `오전/오후 h:mm`. 같은 마커를 다시 누르면 닫히고, 지도를 누르면 닫힌다. **카카오맵 · OSM(Leaflet) 폴백 모두 동일 마커·말풍선 지원.** 뒤로가기 키는 오버레이를 먼저 닫는다.
- **지도 성능 최적화 3종** — ① 인라인 지도 WebView `setOnTouchListener` 가 `ACTION_DOWN`/`ACTION_MOVE` 에 `requestDisallowInterceptTouchEvent(true)`, `ACTION_UP`/`ACTION_CANCEL` 에 `false` (스크롤 간섭 제거) + 전체화면 동선 지도는 `ScrollView` 밖(`root` 바로 아래) ② 지도 WebView 둘 다 `setLayerType(View.LAYER_TYPE_HARDWARE, null)` + manifest `android:hardwareAccelerated="true"` ③ 20초 자동 갱신은 `fit=false` 로 보내고 JS 는 사용자가 지도를 만졌으면(`userMoved`) `setBounds`/`fitBounds` 를 건너뛰어 **기존 시야를 유지한 채 핀·선만 갱신**하며, Kotlin(payload 문자열)과 JS(state signature) 양쪽에서 **데이터가 같으면 redraw 를 생략**한다. 날짜·아이 변경·페이지 로드 직후에만 범위 맞춤.
- v1.5 기능(`TimePickerDialog`·단어장 기본 접힘·전 탭 Optimistic UI·캐시·Words·시험지 PDF·카카오맵 위치·동선) **100% 보존**. UA `SongiParentApp/1.6`.
- APK: `/workspace/downloads/SongiParentApp.apk` (== `SongiParentApp-v1.6.apk`) — `versionCode 7` / `versionName 1.6` / 서명 SHA-256 `48953edf…2dcb06`(v1.5 와 동일 → 덮어쓰기 설치).
- 검증: `work/apk-parent-v16-verify/ParentV16LogicTest.kt` 32/32 OK(k 보존 왕복 · 옛 캐시 호환 · 설치/삭제 행) · `LocationV16LogicTest.kt` 37/37 OK(클러스터링 · 말풍선 · 미니 핀) · `verify_apk_parent_v16.py` 134/134 OK(aapt2 · apksigner · dexdump · dex 문자열 · 자산) · 회귀 `work/apk-parent-v14-verify` 54/54 OK. 실기기 터치·지도 확인은 남아 있음.

## v1.5 변경 (2027-01-01)

- **📅 가족 스케줄 시작 시간 — 수기 입력 → `TimePickerDialog` 선택기**: 일정 추가/수정 다이얼로그의 `시작 시간` 칸을 탭하면 `android.app.TimePickerDialog` 가 열리고(시스템 24시간 설정 `DateFormat.is24HourFormat` 을 따름) 고르는 즉시 `HH:mm` 이 자동으로 들어간다. 초기 시각은 기존 시간(`normalizeTimeInput`: `8:00`·`08.30` → `08:00`)이 있으면 그 값, 없으면 지금 시각(5분 단위). 칸은 `isFocusable = false · isFocusableInTouchMode = false · isClickable = true` · 열기 전에 소프트 키보드 숨김.
- **옆에 「하루 종일」 작은 버튼**: 누르면 시간을 비우고(종일 일정) 시간이 비어 있을 때 진한 초록으로 표시된다.
- **📖 영단어 공부 — `📖 단어장` 카드 기본 접힘**: 상단에 요약 `전체 N개 · 기본 28 · 시트 M` + **`📖 단어장 보기 (N개)` 토글 버튼**(펼치면 `▲ 단어장 접기`) + **`＋ 단어 추가`** 버튼만 보이고, 단어 목록(`wordsBox`)은 기본 `GONE` 이다. 길던 설명 문단을 걷어내 **`📄 시험지 PDF 만들기` 카드가 스크롤 거의 없이 바로 아래**에 보인다. 단어 추가/삭제·시험지 PDF 기간 필터·출제는 그대로.
- v1.4 기능(전 탭 Optimistic UI · 로컬 캐시 · 위치 조건부 조회 · Words · 시험지 PDF) **100% 보존**.
- APK: `/workspace/downloads/SongiParentApp.apk` (== `SongiParentApp-v1.5.apk`) — `versionCode 6` / `versionName 1.5` / 서명 SHA-256 `48953edf…2dcb06`(v1.4 와 동일 → 덮어쓰기 설치). UA `SongiParentApp/1.5`.
- 검증: `work/apk-parent-v15-verify/verify_apk_parent_v15.py` 99/99 OK · 순수 로직 회귀 `work/apk-parent-v14-verify` 54/54 OK. 실기기 터치 확인은 남아 있음.

## v1.4 변경 (2027-01-01)

- **⚡ 모든 탭 Optimistic UI 통일** — 핸드폰 사용시간 · PC · 키오스크 장부 · 용돈기입장 · 영단어 공부 · 가족 스케줄의 **추가 · 수정 · 삭제 17곳** 모두, 버튼을 누르는 순간 `OptimisticLogic` 으로 메모리 상태(`vac`·`kiosk`)·화면을 **0초에 바꾸고 다이얼로그는 바로 닫는다**. 백그라운드에서 POST 전송 후 **성공해도 전체 `refreshAll()` 을 부르지 않는다**(중복 조회 제거 — 수동 새로고침 버튼 2곳만 남음). 실패하면 이전 스냅샷(`prevVac`·`prevKiosk`)으로 복원 + 짧은 에러 토스트. 전송 중에는 `pendingWrites` 로 `refreshAll` 을 잠시 건너뛰어 서버의 옛 값이 화면을 덮지 않는다. 새 기록은 클라이언트 임시 id(`a…`·`p…`·`sch_…`·`w…`)를 써서 서버(Code.gs v8)가 그대로 채택한다.
- **로컬 캐시(SharedPreferences)** — `ParentCacheStore` 가 마지막 `VacationData`·`KioskData`(앱 전체 탭 데이터)를 `ParentCacheCodec`(순수 문자열 코덱, 매직 `PCACHE1`)으로 저장한다. 앱을 다시 열면 첫 응답을 기다리지 않고 **캐시를 0초에 먼저 표시**하고 뒤에서 조용히 최신화하며, 탭 전환도 메모리 캐시로 즉시 그린다. 위치(`LocationData`)·원격 단어(`Words`)도 각각 캐시한다.
- **20초 자동 갱신에서 `locations` 조회 제거** — 위치·동선은 **`📍 위치 · 동선` 화면이 열려 있을 때만** 조회한다(화면에 들어올 때 캐시 먼저 → 최신 조회, 날짜/아이 변경 시에도 캐시 먼저). 홈 위치 카드 부제는 캐시가 없으면 `탭해서 확인`.
- **📖 Words 시트 단어 관리** — `영단어 공부` 화면에 **`📖 단어장` 카드**(기본 28단어 + 시트 `Words` 병합 목록)와 **`＋ 단어 추가`** 버튼(date · word · meaning · pos · exEn · exKo · tip) 추가. 누르면 **Optimistic 으로 목록·시험지 대상 수에 즉시 반영**하고 백그라운드로 `POST saveWord`(실패 시 롤백 + 토스트). 시트에 있는 단어에는 `삭제`(deleteWord, Optimistic + 롤백) 버튼. 기본 28단어(앱 내장)는 삭제 대상이 아니다. 병합 규칙은 word 소문자 기준 **원격 우선**(빈 칸은 기본값 유지), 새 단어는 뒤에 추가 — `WordsLogic.kt`(순수 로직).
- **📄 시험지 PDF 가 병합 목록을 대상으로** — `examWords = WordsLogic.merge(assetWords, remoteWords)` 를 기간 필터(`wordsInRange`)·빠른 선택(`examQuickRange`)·출제(`generateExam`)에 그대로 쓴다. 단어를 추가하면 `대상 단어 N개 → …점 만점`·단어 날짜/대상 수 문구가 바로 바뀐다. 앱을 열 때 `GET ?action=words` 를 함께 읽어(서버 60초 캐시) 자동 최신화.
- v1.3 기능(7탭 · 카카오맵 WebView/OSM 폴백 · 위치 핀/동선 · 앱별/타임라인 · 시험지 PDF · INTERNET 권한만) **100% 보존!**

## v1.3 변경 (2027-01-01)

- **홈 화면에 전체폭 `📍 위치 · 동선` 카드 추가** (기존 2열×3줄 6칸 아래 7번째 카드) — 부제는 `실시간 N대 · 이동 M · HH:mm` (아직 수신 전이면 `아직 수신된 기록 없음`).
- **`📍 위치 · 동선` 화면 (`SCR_LOCATION = 7`, `assets/parent_map.html` + `loadDataWithBaseURL("https://thdwnsrl83.github.io/", html, …)` — 카카오맵 등록 도메인 검증 통과)**:
  - **지도**: 카카오맵 JavaScript SDK(`kakao.maps.load` · JS 키는 `LocationLogic.KAKAO_JS_KEY`, 앱에서 런타임 치환) — SDK 실패·6초 타임아웃 시 **OpenStreetMap(Leaflet 1.9.4 · `tile.openstreetmap.org`) 자동 폴백**.
  - **실시간 현재 위치 핀**: 아이 칩 `전체 / 이산 / 이서 / 이설 / 이수 / 이솔` + 기기 배지 `핸드폰`/`태블릿`, 이름 · 마지막 수신 시각(`HH:mm 수신 · N분 전`) · 배터리% · **이동중/정지** · 실시간/최근/오래됨 배지 · 좌표·정확도. 카드를 누르면 지도의 그 핀으로 이동. **20초 자동 갱신 + `↻ 새로고침`**.
  - **`◀ YYYY-MM-DD ▶` 날짜 검색**(날짜를 누르면 달력, 미래 날짜 불가) → 그 날짜의 **`10m` 이동 동선 폴리라인**(아이별 색 5종) + **출발(start)·도착(end)·시간대별(HH시, hour) 마커** + **하단 시간순 동선 기록 리스트**(시간 · 아이 · 기기 · 이동/정지 · 좌표 · 배터리% · 정확도 — 탭하면 지도 해당 지점으로 `window.__focus`).
  - 데이터: `GET ?action=locations&date=YYYY-MM-DD&kid=이름` (list 와 별도 경량 엔드포인트 — `current[]` 최신 핀 전체 + `log[]` 날짜별 기록점). `ParentsApi.fetchLocations` · `Models.LocationCurrentRec/LocationLogRec/LocationData` · 순수 로직 `LocationLogic.kt`(`filterCurrent` · `filterLog` · `buildTracks` · `markersFor` · `batteryLabel` · `movingLabel` · `deviceLabel` · `freshLevel` · `receivedAgo` · `homeSubtitle` · `summaryLine`).
  - 위치 조회가 실패해도 다른 화면·자동 갱신에는 영향 없다(`runCatching { fetchLocations }` 별도 처리).
- v1.2 기존 기능(6탭 + 앱별/타임라인 + 총 시간 + 영단어 시험지 PDF) **100% 보존!**

## v1.2 변경 (2027-01-01)

- **`📱 핸드폰 사용시간` 탭 — 아이를 탭해서 들어갔을 때만 세부 카드**:
  - **`전체` 선택 시**: 기존처럼 실시간 합계 카드만 보인다(앱별/타임라인 숨김).
  - **특정 아이(이산/이서/이설/이수/이솔) 선택 시**: 맨 위 그 아이의 **실시간 합계 카드**(날짜 이동·핸드폰+태블릿 합산·정산 상태·수정/삭제)는 그대로, 그 바로 아래에 **`📊 앱별 사용시간 | 🕒 타임라인`** 세그먼트 카드.
    - **기기 필터 칩** `전체 / 핸드폰 / 태블릿` — 태블릿 기록이 있는 아이에게만 표시(아이를 바꾸면 `전체`로 초기화).
    - **`📊 앱별 사용시간`**: 맨 위 **`오늘 앱별 총합`** 요약(`N개 앱 · 총 X시간 Y분`) → 앱 이름 · 사용 시간(굵게) · **색깔 비율 막대** · 기기 배지(`핸드폰`/`태블릿`) · `새로 설치`/`삭제됨` 배지.
      - 기기 필터 `전체`에서 핸드폰·태블릿 양쪽 모두 쓴 앱은 **합산한 `총 1시간 23분`** 으로 굵게 표시하고, 아래 작은 글씨로 **`핸드폰 50분 · 태블릿 33분`** 기기별 분해.
      - 기기 필터 `핸드폰`/`태블릿`이면 그 기기의 앱별 총 시간과 비율 막대.
    - **`🕒 타임라인`**: **`시간순 | 최신순`** 토글 · 구간 수(`N개 구간`) · 각 줄 **`HH:mm ~ HH:mm · 앱 이름 · N분`** + 기기 배지(`핸드폰`/`태블릿`).
    - v2.5 기기 앱이 아직 보내지 않은 날(구버전 데이터만 있음)에는 **`아직 앱별/타임라인 기록이 없어요 (아이 기기 앱 v2.5 업데이트 후 자동 수신)`** 안내.
  - 데이터: `GET ?action=list` 의 `deviceUsage[]` 각 항목에 v6가 붙여 준 `apps:[{app,sec,inst,del}]` · `timeline:[{s,e,app,sec}]` 를 `DeviceUse` 에 파싱(`ParentsApi.parseDeviceApps/parseDeviceTimeline`). 순수 로직은 `ParentLogic.kt` 의 `appUsageSummary` · `timelineRows` · `fmtSecDur` · `appSharePct` · `hasTablet` · `APPS_EMPTY_GUIDE`.

## 화면 구성

- **홈**: `우리집 부모님` 제목 + **[↻ 실시간 새로고침]** 버튼 + `최근 확인 오후 9:26:49 · 20초마다 자동 갱신` 줄
  + 큼직한 아이콘 카드 **2열 × 3줄 (6개)**
  | 왼쪽 | 오른쪽 |
  |---|---|
  | 📱 핸드폰 사용시간 | 🖥️ PC 사용시간 |
  | 🛒 키오스크 | 📒 용돈기입장 |
  | 📚 영단어 공부 | 📅 가족 스케줄 |
  각 카드 부제는 실시간 요약(오늘 기록 인원·시간, 온라인 대수, 오늘 구매 합계, 전체 잔액, 오늘 공부 보상, 오늘/다음 일정).
- **모든 하위 화면** 상단 왼쪽 **`← 홈`** · 오른쪽 **`↻ 새로고침`** · 상태 줄(`최근 확인 …`).
- **자동 갱신**: 화면 진입 시(`showScreen`) + **20초 주기**(`REFRESH_MS = 20_000L`, `Handler` ticker — `onResume` 예약 / `onPause` 해제).
  한 번의 갱신에서 `vacation-time ?action=list` 와 `chip-ledger ?action=pull` 을 함께 읽는다.

### 1탭 📱 핸드폰 사용시간
- 필터: `전체 / 이산 / 이서 / 이설 / 이수 / 이솔` (PillStrip) · 날짜 검색 `◀ YYYY-MM-DD ▶` (기본 오늘)
- 아이별 **실시간 핸드폰 + 태블릿 합산 시간**, 개별(`📱 핸드폰` / `📟 태블릿`) 분해, **초과시간 · 지불할 칩(정확 칩)**, **밤 9시 정산 상태 배지**
  (`밤 9시 정산완료 ✓` / `오늘 밤 9시 정산 전` / `밤 9시 정산 대기 · 미정산`)
- 각 기기 항목 **수정**(분 수정 → `updateDeviceUsage`, 정산완료 체크 → `updateRecord paid`) · **삭제**(확인 팝업 → `deleteDeviceUsage`)

### 2탭 🖥️ PC 사용시간 — 참고 스크린샷(`우리 가족 PC`) 레이아웃
- **상단 PC 상태 카드 3개** (`1컴` · `2컴` · `3컴`): 왼쪽 이름 + 작은 회색 `마지막 수신 2026. 12. 31. 오전 11:10:16`,
  오른쪽 **`온라인`(초록 배지)** / **`오프라인`(회색 배지)** — 마지막 수신이 **5분(`PC_ONLINE_MS`) 이내면 온라인**.
  아래 줄 `오늘 사용 00:30:00 · 남은 00:30:00 · 이벤트`.
- **하단 `최근 사용 기록` 카드**: 우상단 **`선택 삭제 (N)`**(체크박스 다중 선택 → 확인 팝업 → `deletePCUsage(ids)`),
  세그먼트 탭 **`전체 | 1컴 | 2컴 | 3컴`**, 아이별 필터 칩, `◀ 날짜 ▶`, `＋ 기록 추가`.
  각 행: **체크박스 + `2컴 · 이설 시간 만료` + 우측 `12. 31. 오후 08:06` + 아래 `사용 00:30:00 · 남은 00:00:00` + `수정` 버튼**.
  수정 다이얼로그: PC · 아이(없음 포함) · 이벤트명 · 상태 · 날짜 · 사용(분/초) · 남은(분/초).
- **칩 병합 표시**: `chip-ledger` 시트 Records 의 **`PC` 기록(`minutes[0] > 0`)** 을 `PCUsage` 탭과 함께 표시 —
  `🖥️ PC 구매 내역 (키오스크 결제)` 카드(아이 필터·날짜 적용)에 PC 시간·칩·필요/낸 칩, `수정`(PC 분 수정 → 필요 칩 재계산, `chip-ledger update`) · `삭제`(`chip-ledger delete`).

### 3탭 🛒 키오스크 — **장부·정산 전용**(주문 입력 없음)
- 상단 날짜 `◀ ▶` · 아이별 필터 · **`＋ 물품 등록`** 버튼(바코드/간편번호 · 간식명 · 편의점 정가 → **50% 칩 자동 계산** = `round(정가×0.5/100)×100`, 100~3000칩, 100칩 단위 반올림 — `chip-ledger` 와 동일)
- **총 구매내역 합계** 카드: 총 칩·건수·낸 칩 합계 + **칩 단위·색상별 개수 배지**(`● 초록×1 500칩`, 거스름 배지)
- **구매내역 목록**(선택 아이의 합계 요약): 시각·아이·내역 요약·냄 칩 배지·거스름 배지·부족/거스름 표시·📸 CCTV 인증샷 보기(`action=photo`) + **`수정`**(아이 · PC 시간 · 핸드폰&태블릿 칩 · 간식 담기/빼기 · 필요 칩 재계산) / **`삭제`**(확인 팝업)
- **우리집 간식 메뉴판**: 등록된 간식 목록 + `수정` / `삭제`
- API: `GET ?action=pull`, `POST add|update|delete|saveSnack|deleteSnack`, `GET ?action=photo` (기존 태블릿 키오스크 URL 동작 0 영향)

### 4탭 📒 용돈기입장
- 상단 **5명 원형 캐리커처 + `전체`** 선택(선택 시 초록 링) — 캐리커처는 애들용 앱과 같은 `kid_*.png` 내장
- 맨 위 **`누적 잔액`**(30sp 크게) · **`◀ 2026년 12월 ▶` 월별 검색** · **총 수입 / 총 지출**
- 내역 필터 **`전체 | 수입만 | 지출만`** · 통장식 누적 잔액 **`잔액 XX,XXX원`** · **`최초 입력: YYYY-MM-DD HH:mm`** · **추가 / 수정 / 삭제**(확인 팝업, 수정해도 `createdAt` 유지)
- **지출 분류 비율 & 이번 달 수입 대비 지출 XX.X%**:
  - 지출 6분류(`간식·식사·학용품·취미·쇼핑·기타`) **토글칩 — 기본 전부 ON**
  - 체크를 끄면 **지출 합계 · 수입 대비 지출 % · 분류별 비율 막대 · 막대 비율이 실시간 재계산**(끈 분류는 합계·비율에서 제외)
- 데이터: `Allowance` 시트 (`saveAllowance` / `deleteAllowance` / `list.allowances`)

### 5탭 📚 영단어 공부
- 필터 `전체 / 아이별` · 날짜 `◀ YYYY-MM-DD ▶` · 규칙 줄 `30분당 500칩 · 매일 밤 9시 정산완료 배지`
- 아이별 **공부 시간 · 보상 칩(`30분당 500칩` = `round(초/1800×500)`) · 정산 상태 배지**(`밤 9시 정산완료 ✓` / `매일 밤 9시 정산 예정`)
- 부모님 **추가 · 수정 · 삭제**(분/초 입력 → 보상 칩 미리보기, 정산완료 체크박스)
- 데이터: `StudyLog` 시트 (`saveStudyLog` / `deleteStudyLog` / `list.studyLogs`)

### 5탭+ 📄 시험지 PDF 만들기 (v1.1 추가 — 영단어 공부 탭 맨 아래 카드)
- **기간 선택:** 시작일 ~ 종료일 (`YYYY-MM-DD`, 눌러서 달력 선택) — 기본값 **`2026-12-07 ~ 2027-01-03` (전체 28단어)**
  - 빠른 선택 버튼: **`전체 28개` · `최근 7일` · `최근 14일` · `직접 선택`** (`최근 7/14일` 은 오늘 기준 양끝 포함 · `직접 선택` 은 시작일→종료일 달력)
  - 해당 기간 단어 수 실시간 표시: `대상 단어 28개 → 10문제 × 10점 = 100점 만점` (단어가 없으면 빨간 안내)
- **대상 아이 선택 — 학년별 난이도 자동:**
  | 아이 | 학년 | 유형 (10문제) |
  |---|---|---|
  | 이산 | **중3** | 문맥/예문 빈칸 (주관식) 5 + 예문 빈칸 **4지선다** 5 |
  | 이서 | **중1** | 쉬운 문장/대화 빈칸 (주관식) + **영영풀이 2지선다** + 뜻 → 단어 2지선다 |
  | 이설 · 이수 · 이솔 | **초6** | 기초 빈칸 (첫 글자 + `j _ _ _ _` 틀) + 뜻 → 단어 2지선다 + **뜻 맞추기 2지선다** |
- **출제 규칙:**
  - 기간 단어 중 **랜덤 10문제 × 10점 = 100점 만점** (`EXAM_MAX_QUESTIONS = 10`, `EXAM_POINTS_PER_Q = 10`) — 기간 단어가 10개 미만이면 있는 만큼 (만점 = 문제 수 × 10점)
  - 같은 단어 중복 출제 0 · **워드뱅크 없음** (주관식은 보기 없음, 선택형은 2/4개만)
  - **모든 문항에 `[한글 해석]`** (예문이면 `exKo`, 영영풀이면 뜻, 뜻 → 단어면 예문 해석)
  - **주관식 빈칸에는 `(첫 글자 j, 5글자)` 힌트** (`blankHint`) · 초6 기초 빈칸은 `j _ _ _ _` 글자 틀 (`letterPattern`)
  - **어형 변형 문제 금지 — 원형 단어만 출제:** 빈칸은 예문에 원형이 낱말로 들어 있을 때만(문장 첫 대문자는 대소문자 무시, `sentenceWithBlank`), 정답·영어 보기 모두 `words28.json` 의 원형 `word`
  - 중1 영영풀이 28개는 `WordDefs` 에 직접 작성 (정의문에 답 단어가 들어가지 않게 — 단위 테스트로 검사)
- **A4 PDF 2쪽 (`android.graphics.pdf.PdfDocument`, 595×842pt):**
  - **1쪽 (시험지):** 제목 `영단어 시험지 · 이산 (중3)` · 기간/문항 줄 · **날짜 / 이름 / 점수 `____ / 100점` 칸** · 1~10번 (지시문 → 본문 → `[한글 해석]` → `답: ______ (첫 글자 …)` 또는 `① ② ③ ④` 보기)
  - **2쪽 (정답 및 변형 해설표):** 번호 · 정답 · 뜻 · 품사 · **어형 변형 해설**(`복수 · 과거 · 진행·3인칭 · 파생·참고`, `inflectionNote`) · **예문**(영어 + 한글 해석)
  - 내용이 A4 한 쪽에 들어오도록 글자 배율을 자동으로 고름 (`SCALES` 1.0 → 0.66) · 글꼴은 시스템 sans-serif(한글 지원)
- **저장 & 공유:**
  - 파일 이름 **`영단어_시험지_{이름}_{학년}_{YYYYMMDD}.pdf`** (예: `영단어_시험지_이산_중3_20270101.pdf`)
  - Android 10+ → **`MediaStore` Downloads** (`RELATIVE_PATH = Downloads`, `IS_PENDING`) · Android 8~9 → 앱 전용 Downloads 폴더(권한 없음)
  - 저장 완료 토스트 + 결과 카드(저장 위치 · 파일 이름 · 정답 한 줄 · 버튼)
  - **`📤 공유 / 인쇄`** → `FileProvider` URI + `ACTION_SEND`(`application/pdf`) chooser · **`🖨️ 인쇄`** → `PrintManager`(2쪽 PDF 바이트 그대로) · **`🔄 다른 문제로 다시 만들기`** (같은 기간에서 새 랜덤)
  - 새 권한 없음 — 매니페스트는 `INTERNET` 만 (FileProvider 는 `androidx.core.content.FileProvider`, `res/xml/exam_file_paths.xml` → `cacheDir/exam/`)

### 6탭 📅 가족 스케줄 (추가 요청)
- **월간 달력 그리드** `◀ 2026년 12월 ▶` (+ `오늘` 버튼) — 일요일 시작, 일정 있는 날짜에 **색깔 점**(최대 4개), 오늘=연초록 링, 선택 날짜=초록 채움
- **사람 필터 칩**: `전체 / 가족 / 이산 / 이서 / 이설 / 이수 / 이솔` (`가족` = `가족전체` 일정)
- **선택 날짜 일정 목록** + **다가오는 일정**(오늘 이후, 범위 일정 포함) + **`＋ 일정 추가` / `수정` / `삭제`**
  - 폼: 제목 · 날짜 · 종료일(선택, 여러 날 일정) · 시작 시간(선택 `HH:mm`, 비우면 종일) · 대상(`가족전체·엄마·아빠·이산~이솔`) · 색깔 8색 · 메모
- 데이터: `FamilySchedule` 시트 (`saveSchedule` / `deleteSchedule` / `list.schedules`) — 애들용 앱 v2.4 가 같은 탭을 읽어 실시간 공유 예정
- 컬럼: `id, date, time, endDate, title, who, memo, color, createdBy, updatedAt`

## 백엔드 확장 (vacation-time/Code.gs v5 — Additive ONLY)

- 새 시트 4종(첫 쓰기 때 자동 생성, 읽기 전용 `list` 는 만들지 않음):
  - `Allowance` : `id, kid, type(in/out), amount, date, category, memo, createdAt`
  - `StudyLog` : `date, kid, seconds, chips, settled, updatedAt` — (date, kid) 1행 upsert
  - `PCUsage` : `id, date, pc, kid, event, minutes, usedSec, remainSec, remainingMinutes, status, updatedAt` — 최근 600행 반환, `pc` 별칭(`1컴퓨터`/`PC1`/`1`) 정규화
  - `FamilySchedule` : `id, date, time, endDate, title, who, memo, color, createdBy, updatedAt`
- `GET ?action=list` 응답에 `allowances · studyLogs · pcUsage · schedules` 추가 (기존 `records · config · deviceUsage · serverTime` 그대로)
- 새 action: `saveAllowance` · `deleteAllowance` · `saveStudyLog` · `deleteStudyLog` · `savePCUsage` · `deletePCUsage`(id/ids 일괄) · `updateDeviceUsage` · `deleteDeviceUsage` · `updateRecord` · `saveSchedule` · `deleteSchedule`
- 기존 `saveDay · togglePaid · markPaid · deleteRecord · saveConfig · saveDeviceUsage` 와 `Records · Config · DeviceUsage` 헤더·동작은 그대로
- 배포: 기존 프로젝트(`1nFZeRi…`)에 붙여넣고 **배포 관리 → 수정(연필) → 새 버전 → 배포** — **배포 ID/URL 변경 없음**
  (`AKfycbw_p1zPCKOoIur41IWCtdn_pHqg8jIwzX6GdRLKE2XQZkvxO3okWrXbck1w-YwNGBKfcQ`, 2027-01-01 오전 2:08 **버전 6**)

### Code.gs v6 (2027-01-01) — DeviceUsage `appsJson` · `timelineJson` (Additive ONLY)
- `DeviceUsage` 헤더 9·10열에 **`appsJson`**(앱별 합계 `[{app,sec,inst,del}]` · 합산·시간 내림차순 상위 40개) · **`timelineJson`**(시간순 세션 `[{s,e,app,sec}]` · HH:mm 정규화·최대 80개 — 넘치면 최근 것 보존) 추가. 예전 8열 시트에는 헤더를 자동으로 덧붙이고 기존 행은 그대로 둔다.
- `saveDeviceUsage` 에 `apps`/`timeline` 이 오면 정리해 저장하고, 오지 않으면(앱 v2.4 이하) 기존 값을 유지. JSON 셀은 **45,000자**(시트 셀 50,000자 한도 안전 여유) 이하로 항목을 덜어 내며 직렬화.
- `GET ?action=list` 의 `deviceUsage` 각 항목에 `apps:[]` · `timeline:[]` 포함. `updateDeviceUsage`(분 수정) · `deleteDeviceUsage` 는 두 JSON 을 건드리지 않고 그대로 호환.

### Code.gs v8 (2027-01-01) — 속도 튜닝 · Words 단어장 (Additive ONLY · 기존 응답 키/시트 무변경)

- **list 15초 스크립트 캐시**: `GET ?action=list` 응답을 `CacheService.getScriptCache()` 키 `list_v1` 에 **15초** 캐시(캐시 히트 때 `serverTime` 만 새 시각). **모든 쓰기 action 이 `ok:true` 로 성공하면 그 즉시 무효화**(`saveDay · togglePaid · markPaid · deleteRecord · updateRecord · saveConfig · saveDeviceUsage · updateDeviceUsage · deleteDeviceUsage · saveAllowance · deleteAllowance · saveStudyLog · deleteStudyLog · savePCUsage · deletePCUsage · saveSchedule · deleteSchedule` — 실패 응답·위치 action 은 건드리지 않음). 캐시 값이 95,000자를 넘으면 캐시를 생략하고 정상 응답.
- **saveSchedule 클라이언트 id 채택**: `normScheduleId_` — 클라이언트가 미리 만든 임시 id(예: `sch_lq3k9a_x7f2` · 최대 64자 `[A-Za-z0-9_.:-]`)를 그대로 사용. 같은 id 재전송은 기존 행을 갱신해 중복이 생기지 않는다.
- **`Words` 시트 탭**(첫 쓰기 때 자동 생성 · 읽기 전용은 만들지 않음): 컬럼 `id, date, word, pos, pron, meaning, exEn, exKo, formsJson, tip, defEn, dialog, createdAt`
  - `GET ?action=words` → `{ ok, action:'words', count, words:[{ id, date, word, pos, pron, meaning, exEn, exKo, forms:{past,ing,pl,deriv}, formsJson, tip, defEn, dialog, createdAt }], serverTime }` — **60초 캐시**(키 `words_v1`) · 95,000자 한도 · `list` 응답과는 별개(가벼운 경량 action).
  - `POST saveWord` `{ action:'saveWord', word:{ id?, date, word, pos, pron, meaning, exEn, exKo, forms|formsJson, tip, defEn, dialog } }` — id 가 있으면 그 행, 없으면 같은 단어(소문자) 행을 갱신(중복 0), 둘 다 없으면 새 id(`w…`)로 추가. 날짜 생략 시 오늘(KST).
  - `POST deleteWord` `{ action:'deleteWord', id }` 또는 `{ action:'deleteWord', word }`.
  - `saveWord · deleteWord` 성공 시 `words_v1` 만 무효화(`list_v1` 과 분리).
- 실운영 왕복 검증: `work/vacation-time-verify/live_v8_check.py` **전부 OK** — list 캐시 히트/쓰기 즉시 무효화 확인, Words 더미 0건 원복, 기존 시트 기준과 동일.

### Code.gs v7 (2027-01-01) — 위치 · 동선 `LocationCurrent` · `LocationLog` (Additive ONLY)
- 새 시트 탭 2개(첫 쓰기 때 자동 생성, 읽기 전용 조회에서는 만들지 않음):
  - **`LocationCurrent`**: `key(kid|device) | kid | device | lat | lng | acc | speed | battery | moving | updatedAt` — 아이·기기별 최신 핀 1행 덮어쓰기
  - **`LocationLog`**: `id | date | time | kid | device | lat | lng | acc | speed | battery | kind(move/stay) | createdAt` — 날짜별 10m 이동 동선
- `POST saveLocation`: 항상 `LocationCurrent` upsert + `appendLog:true` 일 때만 `LocationLog` append (`kind` move/stay · `date`·`time` 생략 시 updatedAt/지금의 KST 기준).
- `GET ?action=locations&date=YYYY-MM-DD&kid=이름`: `{ ok, date, kid, current[], log[], serverTime }` — `list` 와 별도 경량 엔드포인트, `log` 는 시각(HH:mm:ss) 오름차순·기본 날짜는 오늘(KST).
- `POST deleteLocationDate` (날짜·선택 kid 정리) · `POST deleteLocationCurrent` (kid·device 정리) — 정리용.
- 기존 `Records` · `Config` · `DeviceUsage` · `Allowance` · `StudyLog` · `PCUsage` · `FamilySchedule` 및 `list` 응답은 무변경(additive).
- 배포: 같은 프로젝트(`1nFZeRi…`)에서 **배포 관리 → 수정 → 새 버전 → 배포** 완료 — **버전 8(2027-01-01 오전 3:28)**, 설명 `방학 사용시간 동기화 v8 (속도 튜닝 캐시 · 단어장 Words)` · 배포 ID/URL 변경 없음 (`AKfycbw_p1zPCKO…`).
- 커밋: `7f33c44` (Code.gs v8 · 통합어플 v2.7 · 부모님 v1.4 · README). 실운영 왕복 검증 `work/vacation-time-verify/live_v8_check.py` **ALL OK** (list 캐시 히트/무효화 · saveSchedule 클라 id 중복 0 · Words 60초 캐시/saveWord upsert/deleteWord · 더미 0건 · 기존 records 1행·실제 schedules 2건 불변).
- 실운영 왕복 검증: `work/vacation-time-verify/live_v7_check.py` **전부 OK** — 더미 current/log 0건 원복, 기존 `records`·`config`·`deviceUsage`·`allowances`·`studyLogs`·`pcUsage`·`schedules` 기준과 동일.

## 빌드

로컬(Gradle 8.7 / AGP 8.5.0 / Kotlin 1.9.24 / JDK 17 · `android-usage-build` 의 툴체인·Gradle 캐시 재사용):

```sh
sh /workspace/work/android-parent-build/rebuild.sh
# → /workspace/downloads/SongiParentApp.apk
```

소스: `app/src/main/java/com/songi/parentapp/`
- `Models.kt` — 데이터 모델 (Android·org.json 의존 없음)
- `ParentLogic.kt` — 순수 로직(합산·칩 계산·PC 상태·용돈 통계·스케줄 달력·**시험지 출제·힌트·어형 해설·영영풀이**) → 단위 테스트 대상
- `ParentsApi.kt` — HTTP(리디렉션 처리) + JSON 파싱/전송 + `vacation-time`/`chip-ledger` API + `parseWordsJson`(assets/words28.json)
- `Ui.kt` — 공통 뷰 도우미 · `DateBarView` · `PillStrip` · `SegTabs`
- `FlowLayout.kt` — **v1.7** 칩 배지 줄바꿈 `ViewGroup`(자연 크기 측정 UNSPECIFIED · 남은 폭 초과 시 통째로 다음 줄 · 줄 안 세로 가운데 · hGap/vGap)
- `FlowLogic.kt` — **v1.7** 줄 나누기 순수 계산(`arrangeLines` · `lineWidth` · `lineHeights` · `totalHeight` · `maxLineWidth`) → 단위 테스트 대상
- `ExamPdf.kt` — **v1.1** A4 시험지 PDF 2쪽 그리기(PdfDocument) · MediaStore 저장 · FileProvider 공유 · PrintManager 인쇄
- `MainActivity.kt` — 홈 + 6개 화면 + 다이얼로그 + 20초 자동 갱신 + 📄 시험지 PDF 카드 + **v1.3 📍 위치 · 동선 화면**
- `LocationLogic.kt` — **v1.3** 위치·동선 순수 로직(필터·트랙·마커·표시 문자열·카카오 키/baseUrl) → 단위 테스트 대상
- `assets/parent_map.html` — **v1.3** 카카오맵 WebView 지도(+OpenStreetMap Leaflet 자동 폴백) · 폴리라인/마커/현재 핀 · `__setData`/`__focus`
- `assets/words28.json` — 애들용 앱(`android-usage-app`)과 같은 28단어 데이터(단어·뜻·날짜·품사·발음·변형·예문) 그대로 복사

## 검증 (2027-01-01 · v1.1)

- `work/apk-parent-verify/run_tests.sh` — `ParentLogic` 단위 테스트 **171개 전부 OK**
  (v1.0 121개 + 시험지 50개: 기간 필터·28단어 날짜 범위·빠른 선택·학년 매핑·10문제 중복 0·워드뱅크 0건·힌트 정확성·어형 변형 0건·`[한글 해석]` 100%·영영풀이 28개(정의문에 답 단어 0)·파일 이름·10개 미만 기간·랜덤성)
- `work/apk-parent-verify/verify_apk_parent.py` — 정적 검증 **158개 전부 OK**
  (badging `com.songi.parentapp` / `versionCode 2` / `versionName 1.1` / `application-label:'우리집 부모님'`, 서명 인증서 `48953edf…2dcb06` 일치, 빌드 소스 == 저장소 소스,
  APK dex 문자열(시험지 문구·`[한글 해석]` 등) · `assets/words28.json` 내장 == 애들용 앱 파일 · FileProvider · `PdfDocument` 2쪽 · MediaStore · `ACTION_SEND` · PrintManager · 기존 6탭·백엔드 무변경)
- `work/vacation-time-verify/sim_parent.py` — Apps Script 모의(QuickJS) 테스트 **전부 OK** · 기존 `sim_gs.py`·`check.py` 회귀 없음
- `work/vacation-time-verify/live_parent_check.py` · `live_schedule_check.py` — 실운영 `/exec` 왕복 검증 후 **테스트 더미 전부 삭제**
  (운영 시트: `Records` 1행·`DeviceUsage` 1행 그대로, `Allowance`·`StudyLog`·`PCUsage`·`FamilySchedule` 헤더만 남음)

### 실기기에서만 확인되는 한계
- 실제 안드로이드 화면 렌더링(글꼴 크기·360dp 폭에서의 줄바꿈·달력 셀 터치·체크박스 크기)은 에뮬레이터/실기기가 없어 검증하지 못함 — 레이아웃은 전부 코드(프로그램matic)로 만든다.
- **시험지 PDF 의 실제 픽셀 렌더링(PdfDocument 한글 글꼴·줄바꿈·쪽 넘침)**, MediaStore 저장, 공유 chooser·인쇄 미리보기 창은 실기기에서만 확인할 수 있다. 글자 배율 자동 맞춤(1.0→0.66)과 줄바꿈 함수는 코드로 검증했으나 실제 그려 보는 확인은 필요하다.
- 알림창(AlertDialog) 안 ScrollView 의 스크롤·키보드 가림, 20초 자동 갱신의 배터리/네트워크 동작은 실기기 확인 필요.
- 이 APK 는 `assembleDebug` 산출물(debug 서명)이다.
