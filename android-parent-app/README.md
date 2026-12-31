# 우리집 부모님 (SongiParentApp.apk) v1.0

다섯 아이(이산·이서·이설·이수·이솔)의 **가족 현황을 한눈에 보고 고치는 부모님 전용 안드로이드 앱**.
애들용 「우리집 통합어플」(`com.songi.timetracker`)과 **별도 패키지**(`com.songi.parentapp`)라서
같은 폰에 동시에 설치할 수 있고, 같은 debug 키스토어(`/workspace/.android/debug.keystore`, SHA-256 `48953edf…`)로 서명한다.

- 패키지: `com.songi.parentapp` · 앱 이름: `우리집 부모님` · minSdk 26 / targetSdk 34
- 버전: **v1.0** (`versionCode 1`, `versionName 1.0`)
- 권한: **INTERNET 만** (사용정보 접근·시스템 설정 수정·카메라 없음)
- 실시간 백엔드: `vacation-time` Apps Script(배포 ID `AKfycbw_p1zPCKO…`, **버전 5**) + `chip-ledger` Apps Script(`AKfycbxWe_IBdDIw9…`, 변경 없음)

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
  (`AKfycbw_p1zPCKOoIur41IWCtdn_pHqg8jIwzX6GdRLKE2XQZkvxO3okWrXbck1w-YwNGBKfcQ`, 2026-12-31 오후 10:17 **버전 5**)

## 빌드

로컬(Gradle 8.7 / AGP 8.5.0 / Kotlin 1.9.24 / JDK 17 · `android-usage-build` 의 툴체인·Gradle 캐시 재사용):

```sh
sh /workspace/work/android-parent-build/rebuild.sh
# → /workspace/downloads/SongiParentApp.apk
```

소스: `app/src/main/java/com/songi/parentapp/`
- `Models.kt` — 데이터 모델 (Android·org.json 의존 없음)
- `ParentLogic.kt` — 순수 로직(합산·칩 계산·PC 상태·용돈 통계·스케줄 달력) → 단위 테스트 대상
- `ParentsApi.kt` — HTTP(리디렉션 처리) + JSON 파싱/전송 + `vacation-time`/`chip-ledger` API
- `Ui.kt` — 공통 뷰 도우미 · `DateBarView` · `PillStrip` · `SegTabs`
- `MainActivity.kt` — 홈 + 6개 화면 + 다이얼로그 + 20초 자동 갱신

## 검증 (2026-12-31)

- `work/apk-parent-verify/run_tests.sh` — `ParentLogic` 단위 테스트 **121개 전부 OK**
  (용돈 분류 체크/해제 재계산, PC·핸드폰 합산·필터, 칩별 집계, 밤 9시 정산 표시, PC 온라인/오프라인·행 제목, 50% 칩, 스케줄 달력·필터)
- `work/apk-parent-verify/verify_apk_parent.py` — 정적 검증 **116개 전부 OK**
  (badging `com.songi.parentapp` / `versionCode 1` / `versionName 1.0` / `application-label:'우리집 부모님'`, 서명 인증서 일치, 빌드 소스 == 저장소 소스, dex 문자열, 백엔드 헤더·action)
- `work/vacation-time-verify/sim_parent.py` — Apps Script 모의(QuickJS) 테스트 **전부 OK** · 기존 `sim_gs.py`·`check.py` 회귀 없음
- `work/vacation-time-verify/live_parent_check.py` · `live_schedule_check.py` — 실운영 `/exec` 왕복 검증 후 **테스트 더미 전부 삭제**
  (운영 시트: `Records` 1행·`DeviceUsage` 1행 그대로, `Allowance`·`StudyLog`·`PCUsage`·`FamilySchedule` 헤더만 남음)

### 실기기에서만 확인되는 한계
- 실제 안드로이드 화면 렌더링(글꼴 크기·360dp 폭에서의 줄바꿈·달력 셀 터치·체크박스 크기)은 에뮬레이터/실기기가 없어 검증하지 못함 — 레이아웃은 전부 코드(프로그램matic)로 만든다.
- 알림창(AlertDialog) 안 ScrollView 의 스크롤·키보드 가림, 20초 자동 갱신의 배터리/네트워크 동작은 실기기 확인 필요.
- 이 APK 는 `assembleDebug` 산출물(debug 서명)이다.
