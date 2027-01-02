# 핸드폰 사용시간 (PhoneUsageTracker.apk / SongiTimeTracker.apk)

다섯 아이(이산·이서·이설·이수·이솔)의 안드로이드 폰·태블릿에 직접 설치하는 전용 앱.
**실제 앱 사용시간만** 집계하고, 화면 꺼짐 시간을 **30초로 자동 유지**하며, 오늘 사용시간을
`사용시간 정산 시트`(Google Apps Script `vacation-time`)로 보낸다.
v1.2 부터는 하단 탭 3개로 **정산 확인**(확정된 내 정산 내역·`칩 내고 정산완료`)과 **키오스크**(chip-ledger WebView)까지 한 앱에 들어 있다.

- 패키지: `com.songi.timetracker` · 앱 이름: `우리집 통합어플` · minSdk 26 / targetSdk 34
- 버전: **v2.11** (`versionCode 15`, `versionName 2.11`) — v1.0~v2.9, v2.11은 debug 키스토어(인증서 SHA-256 `48953edf…2dcb06`), **v2.10만** 정식 릴리스 키스토어(`CN=Songi Family Apps, O=Songi Family, C=KR`, 인증서 SHA-256 `71a95cbe…bb5f9e`)로 서명한 릴리스 빌드(`debuggable=false`, v1+v2+v3 서명)
  - ⚠️ v2.10은 정식 키라 v2.9 이하 위로 덮어쓰기 설치가 안 된다 — **아이들 폰에 깔린 v2.9 를 덮어쓰는 업데이트용은 v2.11**(v2.9와 같은 debug 키, `versionCode 15` → 덮어쓰기 가능).
  - 릴리스 키스토어·비밀번호(`keystore.properties`)는 저장소에 넣지 않는다(gitignore). 로컬 `work/android-release-keystore/`에만 보관.

## v2.11 변경 (2027-01-02)

- **🎮 Roblox 등 게임/장시간 앱 사용시간 누락 수정** (2027-01-02 `이설 폰`: Family Link `Roblox 1시간 4분` vs 우리 앱 `10초` — 서버 timeline 에는 `11:02 Roblox 2초`·`11:35 Roblox 9초`만 찍히고 `11:02~12:07` 65분이 통째로 빔).
  - **원인** — `UsageCollector` 의 이벤트 재생이 `ACTIVITY_PAUSED`/`ACTIVITY_STOPPED`/`KEYGUARD_SHOWN` 한 번에 `fgPkg = null`(· `screenOn = false`) 로 세션을 지워 버렸다. 게임은 서브 액티비티·오버레이·게임부스터·잠금화면으로 중간에 pause 이벤트가 튀고, **예전 액티비티의 PAUSED 가 새 액티비티의 RESUMED 뒤에 늦게 도착**하면 앞 앱 세션을 통째로 닫아 버려 그 뒤 30분~1시간을 버렸다.
  - **`UsageEventLogic.kt`**(순수 Kotlin 상태 기계 · Android 의존 없음 · JVM 단위 테스트 대상)로 재생 로직을 분리:
    - ① **6시간 lookback** — `usm.queryEvents(start - 6h, end)` 로 start 시점의 `screenOn`·`fgPkg`·일시정지 상태를 복원(자정 넘긴 세션 누락 방지). 시간 합산은 반드시 `[start, end]` 로 clamp.
    - ② **일시정지 모델** — `ACTIVITY_PAUSED`/`STOPPED` 로 닫혀도 다른 앱의 `ACTIVITY_RESUMED` 가 오지 않았으면 일시정지로 기억하고, 같은 패키지의 `USER_INTERACTION(7)` · `ACTIVITY_RESUMED` · `KEYGUARD_HIDDEN` 이 이어지면 `[pendingAt, 복귀]` 구간을 이어서 복구.
    - ③ **`KEYGUARD_SHOWN` 구분** — 화면이 켜진 채일 수도 있는 이벤트라 `screenOn` 을 끄지 않는다(진짜 화면 꺼짐은 `SCREEN_NON_INTERACTIVE`/`DEVICE_SHUTDOWN` 뿐). 잠금이 `KEYGUARD_GRACE_MS`(30초) 안에 풀리면 그 구간까지 복구, 오래 유지되면 잠금 화면 시간은 세지 않는다.
    - ④ **서브 액티비티 방어** — 같은 패키지 안에서 다른 액티비티(`className`)가 RESUMED 된 뒤 예전 액티비티의 PAUSED/STOPPED 가 늦게 와도 지금 세션을 닫지 않는다.
    - ⑤ **유령 시간 금지** — `SCREEN_NON_INTERACTIVE` 에서 세션을 닫고 일시정지·잠금 복구 후보를 모두 버린다. `SCREEN_NON_INTERACTIVE → SCREEN_INTERACTIVE` 사이(밤새 화면 꺼짐 등)는 절대 세지 않는다.
    - ⑥ **오늘 끝마무리** — 수집 시점이 오늘이고 `PowerManager.isInteractive == true` 면 화면 꺼짐 이벤트 없이 이벤트가 끊겨도 `end` 까지 안전하게 잇는다(지난 날짜는 추정하지 않는다).
  - 제외 규칙(우리집 통합어플 · 홈 · 시스템UI · 설정 · 설치기/권한 대화상자) · 전화·문자 분리 · `apps`/`timeline`/`UsageCache`/`PackageEventsReceiver`/`LocationCollector`/`Words`/`Schedules` 등 기존 기능은 **그대로**. UA `PhoneUsageTracker/2.11`.
  - **빌드** — v2.9 와 **같은 debug 서명 키**(`48953edf…2dcb06`, `versionCode 15`) → 아이들 폰에 깔린 v2.9 위로 덮어쓰기 설치 가능.
  - APK: `/workspace/downloads/PhoneUsageTracker-v2.11.apk` — `versionCode 15` / `versionName 2.11` / 서명 인증서 SHA-256 `48953edf…2dcb06`(v2.9와 동일 · v2 서명) / 크기 7,483,085바이트 / SHA-256 `0d046af1…d8b4826b`.
  - 검증: `work/apk-v211-verify/UsageEventLogicTest.kt` 88/88 OK (시나리오 A 이설 폰 재현 65분 · B 화면 꺼짐 유령 0 · C 자정 넘김 20분 · D 앱 전환 · E 우리 앱 제외 · KEYGUARD · lookback clamp 등) · `verify_apk_v211.py` 정적 검증 · 회귀 `work/apk-v29-verify` 48/48 OK. 실기기 확인은 남아 있음.

## v2.10 변경 (2027-01-01)

- **🔐 정식 릴리스 서명판** — 갤럭시 태블릿(One UI)이 `악성 앱 설치 차단됨`으로 debug 서명 APK 설치를 막아서, 정식 릴리스 키스토어(`songi-release.jks`, RSA 2048, 10000일)로 서명한 릴리스 빌드로 전환.
  - `buildTypes.release`(`debuggable false`, `minifyEnabled false`, `signingConfig release`) + v1·v2·v3 서명 모두 켬(`enableV1Signing/enableV2Signing/enableV3Signing`). `signingConfigs.release`는 gitignore 된 `keystore.properties` 가 있을 때만 붙는다(없으면 GitHub Actions debug 빌드는 그대로).
  - 릴리스 전용 lint(`lintVitalAnalyzeRelease`, 4GB 빌드 서버에서 JVM OOM) 끔 — `lint { checkReleaseBuilds false; abortOnError false }`.
  - 기능·권한 변경 없음(같은 소스, 클래스 7518개 동일). UA만 `PhoneUsageTracker/2.10`.
  - APK: `/workspace/downloads/PhoneUsageTracker-v2.10.apk` — `versionCode 14` / `versionName 2.10` / 서명 인증서 SHA-256 `71a95cbe…bb5f9e`(v1·v2·v3 모두 검증) / `application-debuggable` 없음 / SHA-256 `fac93670…d96096b2`.
  - 기존 v2.9 APK(`PhoneUsageTracker-v2.9.apk` = `PhoneUsageTracker.apk`)는 다른 아이 폰의 덮어쓰기 업데이트용으로 그대로 보존.

## v2.9 변경 (2027-01-01)

- **🕒 타임라인에 `📲 설치` · `🗑️ 삭제` 시각 기록** — `Code.gs` 재배포 없이 기존 `timelineJson` 문자열을 그대로 쓴다(기존 엔트리 `{s, e, app, sec}` 에 선택 필드 `k?: "install" | "uninstall"` 만 추가 — `k` 가 없거나 `"use"` 면 기존 사용 구간 그대로 100% 호환).
- **실시간 설치/삭제 감지 — `PackageEventsReceiver`** (`ACTION_PACKAGE_ADDED` · `ACTION_PACKAGE_REMOVED`, manifest 등록 · `package` scheme): `EXTRA_REPLACING == true` 인 단순 업데이트는 제외한다. 발생 시각(KST `HH:mm`)을 `AppEventStore`(날짜별 `e_YYYY-MM-DD` SharedPreferences JSON · 최근 30일)에 저장하고, 앱 이름은 설치면 지금 라벨 · 삭제면 `AppEventStore.lastLabel` → `UsageCache.findLabel` 로 캐시에서 복원(없으면 패키지명). 자기 패키지(`com.songi.timetracker`)는 제외.
- **보완 — `UsageCollector`**: 집계 때 `PackageManager.getInstalledPackages(0)` 의 `PackageInfo.firstInstallTime` 이 그 날짜(KST 00:00~24:00)인 앱 중 아직 `install` 이벤트가 없는 앱은 그 설치 시각으로 `install` 이벤트를 자동 보완한다(`AppEventLogic.missingInstalls` → `AppEventStore.ensureInstalls`, 중복 없음).
- **타임라인 합치기 — `AppEventLogic.kt`**(순수 로직 · JVM 단위 테스트 대상): `buildTimeline` 결과 사용 구간 + 설치/삭제 `{s:"HH:mm", e:"HH:mm", app, sec:0, k:"install"|"uninstall"}` 를 시각순으로 합친다(같은 분이면 설치 → 사용 → 삭제). 최대 80개 제한에서 이벤트는 우선 보존하고 이른 사용 구간부터 덜어 낸다. `UsageReportLogic.TimelineEntry` 에 `k: String = "use"` 추가 · `timelineJson`/`SheetClient.postDeviceUsage` 는 `install`/`uninstall` 일 때만 `"k"` 를 넣는다(사용 구간 JSON 은 v2.8 과 완전히 동일).
- v2.8 기능(Optimistic UI · `TimePickerDialog` · Words · extraEx 퀴즈 · 위치·동선 수집 등) **100% 보존**. UA `PhoneUsageTracker/2.9`.
- APK: `/workspace/downloads/PhoneUsageTracker.apk` (== `PhoneUsageTracker-v2.9.apk` == `SongiTimeTracker.apk`) — `versionCode 13` / `versionName 2.9` / 서명 SHA-256 `48953edf…2dcb06`(v2.8 과 동일 → 덮어쓰기 설치).
- 검증: `work/apk-v29-verify/V29LogicTest.kt` 48/48 OK(업데이트 제외 · 병합 정렬 · 80개 제한 · `k` JSON 호환 · 자동 보완) · `work/apk-v29-verify/verify_apk_v29.py` 113/113 OK(aapt2 xmltree receiver · dexdump `PackageEventsReceiver`/`AppEventStore`/`AppEventLogic` · dex 문자열) · 회귀 `work/apk-v27-verify` 61/61 OK. 실기기 확인은 남아 있음.

## v2.8 변경 (2027-01-01)

- **📅 가족 스케줄 시작 시간 — 수기 입력 → `TimePickerDialog` 선택기**: 일정 추가/수정 다이얼로그의 `시작 시간` 칸을 탭하면 `android.app.TimePickerDialog` 가 열리고(24시간/오전·오후 표시는 시스템 설정 `DateFormat.is24HourFormat` 을 따름) 고르는 즉시 `HH:mm` 이 칸에 자동으로 들어간다. 초기 시각은 기존 시간이 있으면 그 값, 없으면 지금 시각(5분 단위). 칸은 `isFocusable = false · isFocusableInTouchMode = false · isClickable = true` 라서 탭해도 키보드가 뜨지 않는다(열기 전에 소프트 키보드 숨김).
- **옆에 「하루 종일」 작은 버튼**: 누르면 시간이 비워지고(종일 일정), 시간이 비어 있을 때 버튼이 진한 초록(`green_600`/흰 글자)으로 표시된다. 시간을 고르면 다시 연한 초록으로 돌아온다.
- 저장 검증(`ScheduleLogic.isTimeInputValid → normalizeTime`)·Optimistic UI·재시도 대기열·캐시·Words·퀴즈 등 v2.7 기능은 그대로.
- APK: `/workspace/downloads/PhoneUsageTracker.apk` (== `PhoneUsageTracker-v2.8.apk` == `SongiTimeTracker.apk`) — `versionCode 12` / `versionName 2.8` / 서명 SHA-256 `48953edf…2dcb06`(v2.7 과 동일 → 덮어쓰기 설치). UA `PhoneUsageTracker/2.8`.
- 검증: `work/apk-v28-verify/verify_apk_v28.py` 89/89 OK(aapt2 · apksigner · dexdump `TimePickerDialog.<init>/show` · `DateFormat.is24HourFormat` · dex 문자열) · 순수 로직 회귀 `work/apk-v27-verify` 61/61 OK. 실기기 터치 확인은 남아 있음.

## v2.7 v2.7 배포·검증 메모 (2027-01-01)

- APK: `/workspace/downloads/PhoneUsageTracker.apk` (== `PhoneUsageTracker-v2.7.apk` == `SongiTimeTracker.apk`) — `versionCode 11` / `versionName 2.7` / 서명 SHA-256 `48953edf…2dcb06`(v2.6 과 동일 → 덮어쓰기 설치).
- 코드(Code.gs v8 · Words · extraEx)는 커밋 `7f33c44` 로 푸시, Apps Script 는 같은 배포 ID 로 버전 8 배포 완료(2027-01-01 03:28).
- 검증: `work/apk-v27-verify/V27LogicTest.kt` 61/61 · `verify_apk_v27.py` 전부 OK · 회귀(v2.6 52 · v2.5 65 · v2.4 177) OK · 실운영 `live_v8_check.py` ALL OK.
- 주의: 실기기 UI 렌더링(Optimistic 0초 반영 체감 · 재시도 대기열 실패 시나리오 실기기)은 서버·순수 로직 검증까지이고, 실기기 확인은 남아 있음.

## v2.7 변경 (2027-01-01)

- **⚡ 속도 튜닝 — `체감 0.01초 즉시 반응` (Optimistic UI + 재시도 대기열 + 캐시 우선 표시 + 중복 조회 제거)**:
  - **📅 가족 스케줄 즉시 반영(Optimistic UI)** — 추가/수정하면 **클라이언트 임시 id(`sch_…`)를 미리 발급 → 메모리 목록·`ScheduleStore` 캐시에 0초 반영 → 다이얼로그 즉시 닫기**. 백그라운드에서 `POST saveSchedule` 전송(Code.gs v8 이 임시 id 를 그대로 채택 → 재시도해도 중복 0). 실패하면 `ScheduleStore` 의 **재시도 대기열에 남겨** 다음 진입(스케줄 화면 · 앱 열기) / 30초 tick / list 조회 뒤 자동 재시도하고, 토스트는 가볍게 `저장 대기 — 연결되면 자동으로 반영돼요` (15초에 한 번).
  - **삭제도 즉시 반영** — 화면·캐시에서 바로 빼고 `POST deleteSchedule` 백그라운드 전송. **삭제 대기 id 는 `GET ?action=list` 재조회 때 서버 목록에 남아 있어도 되살리지 않는다** (`ScheduleSync.mergeFetched`). 저장 대기 item 은 서버 목록에 없으면 더하고(새 일정), 있으면 로컬 최신 값으로 덮는다(수정). 전송 중 더 새 수정이 들어오면 옛 응답이 덮지 않는다(`applyServerSaved`).
  - **불필요한 `refreshSettle(force=true)` 제거** — `용돈기입장`·`가족 스케줄` 화면 진입 시 강제 list 재조회를 없애고 캐시를 0초에 보여 준 뒤 간격(10초)을 두고 조용히 최신화. list 강제 조회는 21시 전송 후 · 프로필(아이) 변경 후 · 수동 새로고침 버튼에만 남는다.
  - **정산내역도 캐시 우선 표시** — `VacationCache`(SharedPreferences)에 마지막 list 의 `records`·`deviceUsage` 를 저장, 앱을 다시 열면 첫 응답 전에 정산내역·홈 미정산 배지를 먼저 보여 준다(`저장된 기록 표시 중 · 새로 불러오는 중…`). 용돈기입장은 기존 로컬(`AllowanceStore` + pending ops), 영단어 공부 시간은 `StudyStore` 로컬 캐시 그대로.
  - 순수 로직(Android 의존 없음 · JVM 단위 테스트 대상): **`ScheduleSync.kt`** (`newClientId` · `nowIso` · `applySave/applyDelete` · `enqueue/dequeue` · `pendingDeleteIds/pendingSaveIds` · `mergeFetched` · `applyServerSaved` · `encodeOps/decodeOps` 다기열 캐시 코덱).
- **📖 원격 단어(시트 `Words` 탭) 동기화 — 앱 재설치 없이 새 단어 추가**:
  - 기본 `assets/words28.json`(28단어)을 즉시 표시하고, 백그라운드에서 `GET ?action=words` 를 읽어 **`WordsSync.merge` 로 병합(word 소문자 기준 원격 우선 — 빈 칸은 기본값 유지, 새 단어는 뒤에 추가)** → 단어장·퀴즈에 바로 반영하고 `WordsCache`(SharedPreferences · `WordsSync.encodeRemote/decodeRemote`)에 캐시.
  - 조회 시점: 앱 열기(`enterMain`) · 영단어 화면 진입 · 30초 tick(영단어 화면일 때) · 최소 간격 15초. 원격 단어의 `defEn`·`dialog` 가 있으면 `quiz_extra.json` 값보다 우선한다.
  - 원격 단어만으로도 단어장 카드 · 퀴즈(`QuizLogic`) · 공부 시간이 그대로 동작한다 (실패해도 기본 28단어로 동작).
- **📝 `quiz_extra.json` 에 28단어 각각 `extraEx` 2세트 추가 + `QuizLogic` 랜덤 선택**:
  - 28개 단어 모두 `extraEx: [{"en","ko"},{"en","ko"}]` — 각 문장에 **원형 단어가 어형 변형 없이 정확히 포함**되도록 쉬운 일상 문장으로 작성(기존 `exEn` 과 합쳐 단어마다 3문장).
  - `QuizLogic` 에 `QuizExample` · `QuizWord.extraEx` · `sentenceCandidates` · `pickBlankSentence` 추가 — `SENTENCE_BLANK` · `CHOICE2` · `CONTEXT4` 빈칸·문맥 문제는 **[기존 exEn] + extraEx 총 3문장 중 랜덤 1개**를 뽑아 출제하고, 주관식 `[한글 해석]` 은 고른 문장의 `ko` 를 쓴다. `DIALOG_BLANK`(중1)는 대화(`dialog`)가 있으면 대화 우선, 없으면 랜덤 예문.
- v2.6 기능(백그라운드 위치 수집 · 앱별/타임라인 · 21시 전송 · 실시간 공유 · 홈 6칸 · 용돈 · 퀴즈 · 단어장) **100% 보존!**

## v2.6 변경 (2027-01-01)

- **백그라운드 위치 수집 (부모님 앱 「📍 위치 · 동선」 전용 — 아이들 앱 화면에는 메뉴·지도·`위치` 문구 0건!)**:
  - `UsageMonitorService` 안에 `LocationCollector` 를 결합 — `foregroundServiceType="specialUse|location"`(Android 14 호환, 권한이 없거나 타입 승격이 막히면 `specialUse` 만으로 폴백) + 권한 `ACCESS_FINE_LOCATION` · `ACCESS_COARSE_LOCATION` · `ACCESS_BACKGROUND_LOCATION` · `FOREGROUND_SERVICE_LOCATION`.
  - **스마트 가변 주기**: 평소(정지) **60초**, 이동 감지(이전 유효점 대비 `10m+` 또는 `speed > 0.8 m/s`) 시 **25초**(20~30초 범위) — `LocationManager.requestLocationUpdates(GPS·NETWORK, intervalMs)` 를 필터가 알려 준 간격으로 다시 등록한다.
  - **GPS 보정 `LocationFilter.kt`(순수 로직 · JVM 단위 테스트 대상)**: `accuracy > 35m` 흐린 신호 폐기 · 이전 유효점 대비 순간이동(암시 속도 또는 보고 속도 `> 45 m/s` ≈ 162km/h) 폐기 · 지수 이동 평균 스무딩(이동 중 α 0.6 · 정지 중 α 0.25 — 정지 중 흔들림 억제) · 중복/과거 시각 무시.
  - **`10m` 동선 저장 규칙**: 매 유효 수집마다 `POST saveLocation` 으로 **`LocationCurrent`**(아이·기기별 최신 핀 1행)를 `appendLog:false` 로 덮어쓰고, **이전 기록점 대비 `10m` 이상 이동(`kind:"move"`)** 또는 **정지 상태에서 10분 경과·날짜 바뀜(`kind:"stay"`)** 이면 `appendLog:true` 로 날짜별 **`LocationLog`** 에 추가. 전송 성공(true)했을 때만 기록점을 확정(commitLog)해서 네트워크가 끊겨도 다음 유효점에서 다시 시도한다.
  - **배터리 %**(`BatteryManager.BATTERY_PROPERTY_CAPACITY`, 폴백 `ACTION_BATTERY_CHANGED`)를 함께 전송.
  - **최초 권한 게이트 1회 설정에만 노출**: 게이트 ③ `백그라운드 동작 (선택)` 카드 — 기본 권한 요청 → API 29는 `ACCESS_BACKGROUND_LOCATION` 런타임 요청 → API 30+는 설정 화면에서 `'항상 허용'` 안내(`ACTION_APPLICATION_DETAILS_SETTINGS`). **거부해도 앱 시작·사용시간 등 나머지 기능은 100% 정상 동작**.
  - `SheetClient.saveLocation` 페이로드: `{ action:'saveLocation', kid, device, lat, lng, acc, speed, battery, moving, appendLog, kind, date, time, updatedAt }` → Code.gs v7.
- v2.5 기존 기능(홈 6칸 · 앱별+타임라인 전송 · 스케줄 · 용돈 · 퀴즈 · 영단어) **100% 보존!**

## v2.5 변경 (2027-01-01)

- **`saveDeviceUsage` 페이로드에 `apps`(앱별 합계) · `timeline`(오늘 시간순 사용 세션) 자동 추가** — 부모님 앱 v1.2의 「📊 앱별 사용시간 · 🕒 타임라인」이 이 데이터를 읽는다. v2.4 기능(홈·스케줄·용돈·퀴즈·영단어·공부시간)은 100% 그대로.
  - **`apps`** `[{app, sec, inst, del}]` — `UsageStatsManager.queryEvents()` 집계에서 이미 계산하는 앱별 사용시간(전화·문자 제외, `새로 설치`/`삭제됨` 포함, 최근 기록 최대값 보존)을 **이름이 같으면 합산**, 합계 시간 내림차순 **상위 40개**.
  - **`timeline`** `[{s:"HH:mm", e:"HH:mm", app, sec}]` — 오늘 이벤트에서 뽑은 사용 구간(화면 켜짐 + 앱이 앞에 있던 구간, 전화·문자·시스템UI·런처·설정·이 앱 자신 제외)을 시작 시각순으로 정리, **같은 앱의 연속/짧은 간격(≤60초) 구간은 하나로 병합**해 **최대 80개**(넘치면 최근 구간 보존).
  - **셀 50,000자 제한 보호**: `UsageReportLogic.MAX_CELL_CHARS = 45,000` — 정리 후 JSON 이 한도를 넘으면 apps 는 적게 쓴 앱부터, timeline 은 이른 구간부터 덜어 낸다. 앱/구간이 비면 그 필드를 빼고 보내 서버(Code.gs v6)가 기존 값을 유지한다(v2.4 이하 앱과 100% 호환).
  - 전송 시점은 v2.3/v2.4와 동일 — 21:00 최종 전송(`sendDeviceUsage`) · 화면 꺼짐/15분 주기/앱 열기 실시간 공유(`shareDeviceUsage`) · 놓친 지난 날 재전송(`collectDay`).
  - 순수 로직 파일(Android 의존 없음 — JVM 단위 테스트 대상): **`UsageReportLogic.kt`** (`normalizeApps` · `buildTimeline` · `appsJson` · `timelineJson` · `hhmm` KST · `jsonString`).

## v2.4 변경 (2027-01-01)

- **홈 2열×3줄 6칸 대칭**: `핸드폰 & 태블릿`(사용시간 | 초과사용시간 정산) · `키오스크 | 용돈기입장` · **`영단어 공부 | 📅 가족 스케줄`**. 마지막 줄 전체폭이던 영단어 카드를 반으로 줄이고 가족 스케줄 카드를 나란히 넣었다. 가족 스케줄 카드 부제는 `오늘 일정 N건` 또는 `다음 · 1/5(화) 18:30 가족회의` / `일정 없음` (`ScheduleLogic.homeSubtitle`).
- **`📅 가족 스케줄` 화면 (`SCR_SCHEDULE`) — 부모님 앱과 실시간 공유**: `GET ?action=list` 의 `schedules[]`(FamilySchedule 시트)를 화면 진입 시 + `↻ 새로고침` 버튼으로 조회. 월간 달력(`◀ YYYY년 M월 ▶` + `오늘`, 일요일 시작)에 일정 있는 날짜 색깔 점(최대 3개), 사람 필터 칩 `전체 / 가족 / 이산 / 이서 / 이설 / 이수 / 이솔`, 선택 날짜 일정 목록 + 다가오는 일정, `＋ 일정 추가` / `수정` / `삭제` → `POST saveSchedule` / `deleteSchedule` (`createdBy` = 현재 기기 아이 이름). 마지막으로 받은 목록은 `ScheduleStore`(SharedPreferences)에 캐시해 앱을 열자마자 보여 준다.
- **`📒 용돈기입장` 실시간 시트 연동 (Allowance 탭)**: 화면 진입 시 `GET ?action=list` 의 `allowances[]` 에서 **내 이름(Prefs.kid)만** 골라 로컬에 병합(`AllowanceSync.mine/merge`)하고, 추가·수정·삭제는 `POST saveAllowance` / `deleteAllowance` 로 시트에 바로 반영한다. 시트에 없는 로컬 항목은 `save` 대기로 올려 **최초 1회 안전 업로드(upsert)** — 기존 로컬 내역을 잃지 않는다. 시트에만 있는 내역(부모님 앱에서 넣은 것 등)은 로컬로 합쳐 보여 주고, 같은 id 는 로컬 값을 유지한다. 실패한 변경은 `AllowanceStore` 대기 목록(`p_<아이>`)에 남아 ticker(30초)·화면 진입·다음 변경 때 재시도하며, 삭제 대기 중인 id 는 시트에 남아 있어도 되살리지 않는다.
- **`📚 영단어 공부` 공부 시간 → 시트 StudyLog 탭**: `POST saveStudyLog` (`date, kid, seconds` — 서버가 (날짜·아이) 1행 upsert, chips 계산, settled 유지). **60초마다**(공부 타이머 틱) · **화면을 나갈 때**(`showScreen`/`pauseStudy`/`onPause`/`onStop`) · **21:00 정산 때**(`SendWorker`) · 15분 주기(`PeriodicWorker`) · 앱 열기(`enterMain`)에, 마지막으로 보낸 초(`Prefs.studySentSec`)보다 늘었을 때만 보낸다(`StudySync` · `StudySyncLogic`).
- **`📚 영단어 공부` 안의 `🧩 퀴즈` 서브 탭**: 상단 세그먼트 `📖 단어장 | 🧩 퀴즈` — 퀴즈를 푸는 동안에도 공부 시간 자동 카운트 유지.
  - **학년별 자동 난이도**(`QuizLogic.levelForKid`, 설정 화면에서 `자동/초6/중1/중3` 변경 가능 · 기본 자동): `이산` → **중3**(영문 예문 빈칸 + 4지선다 뜻 + 문맥 선택) · `이서` → **중1**(대화 빈칸 + 뜻 맞추기 + 영영풀이) · `이설·이수·이솔` → **초6**(한글 뜻 보고 영단어 쓰기 + 쉬운 문장 빈칸 + 괄호 2지선다).
  - `assets/words28.json` 28단어 + `assets/quiz_extra.json`(28단어 영영풀이·대화)에서 **중복 없이 랜덤 N문제**(`5문제 / 10문제 / 전체`, 기본 10) 자체 생성.
  - **보기(단어 목록) 없음** — 주관식 빈칸에는 `힌트: (j, 5글자)`(첫 글자·글자 수) + `[한글 뜻]`/`[한글 해석]` 만.
  - 즉시 채점(진행 중 `✅ N · ❌ M`) → 정답/오답 배너 + **`📘 어형 변형 · 문법 해설` 카드**(과거·-ing·복수·파생어·팁·예문) 즉시 노출 → `다음 문제`. 끝나면 점수(`8 / 10 · 80점`)와 틀린 단어 목록 + **`🔁 틀린 문제만 다시 풀기`** · `🔄 새 퀴즈 시작`.
- 순수 로직 파일(Android 의존 없음 — JVM 단위 테스트 대상): `QuizLogic.kt` · `ScheduleLogic.kt` · `AllowanceSync.kt` · `AllowanceModels.kt` · `StudySyncLogic.kt`.

## v2.3 변경 (2026-12-31)

- **홈 사용시간 배지 크게**: 이름 옆 `📱 5시간 27분` 알약 배지 — 글씨 `17sp` bold · 패딩 `13/6dp` 넉넉하게(360dp 좁은 화면에서도 이름과 한 줄).
- **홈 그룹 제목 `핸드폰 & 태블릿`**: 가운데 정렬 · 15.5sp bold · 진녹색(`green_700`).
- **기기 표기 `핸드폰`으로 통일** — 화면(홈 기기 배지·프로필 설정 선택지·전송 상태·정산 상세 내역·합산 한 줄)은 `핸드폰` / `핸드폰&태블릿` 으로 표시하고, **저장·시트 전송 키(`Prefs.deviceType`, `saveDeviceUsage.device`)는 기존처럼 `폰`/`태블릿`** 그대로라 기존 시트·웹 데이터와 100% 호환 (`SettleLogic.deviceLabel`).
- **실시간 공유 (정산 오염 0)**: 당일 누적 사용시간을 **화면 꺼질 때(ScreenOffWorker) · 15분 주기(PeriodicWorker) · 앱 열기(MainActivity.enterMain, 30초 간격)** 에 `saveDeviceUsage` 로 조용히 upsert (`SheetClient.shareDeviceUsage`, `UsageSync.shareTodayLive`) — `prefs.markSent`·`lastSend*`·`ACTION_SENT` 를 건드리지 않아 **21:00 정각 최종 전송(`DailySendReceiver`·`SendSchedule`)과 전송 완료 표시에는 영향 없음**. `Records`(정산표)도 건드리지 않는다.
- **정산내역 보호**: `SettleLogic.isSettleTarget(date, today, after21)` — `date < today` 또는 `date == today && 21시 이후`만 정산 대상. 낮 동안 오늘 deviceUsage 가 올라가 있어도 `정산내역` 탭·홈 빨간 점 배지에는 뜨지 않고, 21시 최종 전송 뒤 한 번 list 를 다시 읽어(`maybeRefreshAfterDailySend`) 오늘 기록까지 반영된다. 21시 전에 오늘 날짜를 열면 "오늘 기록은 저녁 9시(21시) 정산 이후에 올라와요" 안내.
- **폰 + 태블릿 자동 합산**: 홈 진입 · `사용시간` 탭 진입 · 새로고침 때 `GET ?action=list` 의 `deviceUsage` 에서 같은 날짜·같은 아이의 **다른 기기 최신 분**(`SettleLogic.otherDeviceMinutes`)을 읽어 `DeviceUsageCache`(본인 것만, 최근 14일)에 저장 → **로컬 실시간 분 + 다른 기기 최신 수신 분**으로 합산(`SettleLogic.usageTotal`).
  - 다른 기기 기록이 있으면(이설·이수·이솔): 홈 기기 배지 **`핸드폰&태블릿`** · 시간 배지와 `사용시간` 카드 부제는 합산 총 시간, `사용시간` 탭 요약(`사용시간`·`초과시간`·`지불할 칩`)은 합산 기준 + 요약 카드 바로 아래 **`📱 핸드폰 X시간 Y분 + 📟 태블릿 Z분`** 한 줄 + 앱별 목록 위 "이 기기 기록만" 안내 1줄.
  - 다른 기기 기록이 없으면(이산·이서, 또는 태블릿 0분): 기존처럼 `핸드폰`/`태블릿` 배지 + 이 기기 시간만.

## v2.2 변경 (2026-12-31)

- **앱 이름 `우리집 통합어플`** (`strings.xml app_name` · 권한 게이트 제목 · 알림 제목 모두 `@string/app_name`).
- **키오스크 완료 화면 1초 멈춤 · 정산 화면 흐림 수정** — WebView `onPause()` 뒤 `onResume()` 에서 `kioskWeb?.onResume()` 을 부르지 않아 WebView 가 숨김 상태(애니메이션·화면 갱신 정지)로 남아 있던 것이 원인. Activity `onResume()`·카메라 권한 결과 뒤 `kioskWeb?.onResume()` 추가, `openKioskSettle()` 진입 시 재생 후 URL 새로 열기.
  - `chip-ledger` 쪽: 완료 3초 카운트다운을 마감 시각 기준 + 안전 타임아웃(3.3초)으로 강화, `visibilitychange`/`focus`/`pageshow` 때 지났으면 바로 복귀, 단계 전환 애니메이션에서 opacity 제거(얼어도 흐려지지 않음), 정산 완료 시 `settleDate`·`settleChips` 주소 제거·flag 초기화.
- **홈 v2.2**: 프로필 카드 이름 옆 연녹색 배지 `📱 5시간 14분`(오늘 사용시간 실시간), `⚙ 부모님` 글자/톱니 없음(프로필 카드를 **길게 누를 때만** 부모님 PIN → 설정), `핸드폰&태블릿` 그룹 카드 안에 `📱 사용시간` + `🪙 초과사용시간 정산`(빨간 점 배지 유지), 그 아래 `키오스크`·`용돈기입장` 2열 + `영단어 공부` 전체폭.
- **최초 설치/권한 허용 시 화면 꺼짐 30초 자동 설정** (`prefs.screenOffInit` 1회 플래그 — 현재 값과 상관없이 30000ms 로 맞춤, 이후 `30초 자동 유지` 로직 그대로).
- **용돈기입장**: 각 내역에 `수정` 버튼 추가 → 기존 값(수입/지출·금액·날짜·분류·내용) 미리 채운 `용돈 기록 수정` 모달(`AllowanceStore.update`, **최초 입력 시각 `createdAt`·id 유지**). 나갔다 다시 들어오면 항상 첫 화면(`📋 내역` · 전체 필터 · 전체 보기 · 오늘 날짜 · 통계 이번 달).
  - **통장식 누적 잔액**: 각 내역 금액 바로 아래 `잔액 XX,XXX원` (`AllowanceStore.runningBalances`) — 전체 내역을 오래된 순(`date → createdAt → id`)으로 누적해 각 거래 직후 잔액을 계산하므로 수입/지출 필터·날짜 검색으로 일부만 보여도 그 거래 시점 잔액이 흔들리지 않는다.
- **키오스크 재진입 시 1단계 첫 화면** — `chip-ledger` `window.__chipLedgerResetToStart()` 추가, 앱에서 같은 주소면 JS 로 초기화(다른 주소면 새로 열기).
- **영단어 카드 좌우 스와이프 수정** — `StudyDeckView` 가 `onInterceptTouchEvent` 와 `onTouchEvent` 에서 같은 판정(`decide`)을 쓰게 통일(카드 글자를 누른 채 밀면 MOVE 가 onIntercept 로 오지 않던 문제), `|dx| > touchSlop && |dx| > |dy| * 1.1` 에서 즉시 부모 `requestDisallowInterceptTouchEvent(true)`, `VelocityTracker` 플릭 또는 폭 15% 드래그로 전환, 카드가 손가락을 따라 `translationX` 로 밀림, `◀ 이전`/`다음 ▶` 버튼 유지.
- **`chip-ledger` `?kidApp=1`**: 본인 구매내역 합계 카드 안에 칩별 개수 배지(예: `● 초록×1 500칩`) 표시.

## v2.1 변경 (2026-12-31)

- **영단어 공부 탭 전면 개편** — `공부 시작/일시정지` 버튼 삭제, 탭에 들어오면 자동 카운트(2분 무조작 시 자동 일시정지 — `일시정지됨 (화면을 만지면 이어집니다)`, 화면을 만지거나 넘기면 자동 재개, `← 홈`/onPause/onStop 시 즉시 정지).
  - 검색창(영어 단어 철자 · 한글 뜻 실시간) + 정렬 토글 2개(`A~Z 알파벳순` / `날짜순 (최신 먼저)`).
  - `assets/words28.json` 28단어에 정확한 학습 날짜(`date`, 2026-12-07~2027-01-03) 추가.
  - 상세 카드 1장을 바로 표시(날짜 배지 · 영단어 · 발음 · 🔊 발음 듣기(TTS) · 품사·뜻 · 어형 변형 · 문법·스펠링 팁 · 예문+해석), 좌우 스와이프(`StudyDeckView`) + `◀` `▶` 보조 버튼 + `현재 / 전체` 카운터, 검색 0건 안내.
- **용돈기입장 v2.1**: `+ 입력` 다이얼로그에 `+ 수입 / − 지출` 토글 · 금액 · 날짜(DatePicker) · `분류` 선택칩(지출: 간식·식사·학용품·취미·쇼핑·기타 / 수입: 용돈·선물·심부름·기타) · `내용(선택)` · `저장하기`. 기존 데이터에 분류가 없으면 `기타`로 자동 호환. 내역 카드에 `[분류 배지]`·내용·금액·사용 날짜·`최초 입력: YYYY-MM-DD HH:mm` 표시.
  - `📋 내역 / 📊 분류 통계` 토글 — 기존 `전체/수입/지출` 필터·일별 검색·`전체 보기`는 내역 화면에 그대로.
  - 기간 선택: `월별 (◀ YYYY년 M월 ▶)` 기본 + `기간 직접 선택 (시작일~종료일)`.
  - **지출 분류 카드**: `이번 달(기간) 수입 대비 지출 XX.X%` 진행 바(수입 0원이면 `—`·`수입 없음`) + `총 수입 대비 분류별 지출 비율`(금액 큰 순 색상 막대·금액·%). **수입 분류 카드**: 총 수입 금액 + 분류별 막대·금액·%.
- **키오스크(`chip-ledger` `?kidApp=1` 모드만)**: 바코드 스캔 후면 카메라(`environment` 우선, 실패 시 deviceId back/rear/0 fallback — CCTV 셀카는 전면 유지), 장부에서 `오늘의 칩 통 정산`·`인원별 합계`·삭제 버튼 숨김, 본인 구매내역 목록 + 합계만 표시.

## v2.0 (애들용 통합앱 — 홈 아이콘 5메뉴)

- 홈: 내 원형 캐리커처 + 이름 + 기기 배지, 큰 아이콘 카드 5개(⏱️ 핸드폰 시간 · 🪙 정산내역 · 🛒 키오스크 · 📒 용돈기입장 · 📚 영단어 공부), 각 화면 `← 홈`.
- 21시 자동 전송, 정산내역 자동계산(빨간 점 배지), chip-ledger `?kidApp=1` 최소 지원, 용돈기입장(최초 입력 시각 표시).

---

*(아래 v1.2 설명은 초기 하단 탭 3개 시절 기록입니다.)*
- Kotlin + XML ViewBinding (Compose 없음) · Gradle 8.7 / AGP 8.5.0 / Kotlin 1.9.24 / Java 17

## 빌드 (GitHub Actions)

`.github/workflows/build-usage-apk.yml` 이 `android-usage-app/**` 가 바뀌거나 수동 실행될 때
`gradle assembleDebug` 로 APK 를 만들고 Artifact `SongiTimeTracker-apk` 로 올린다.

```
gh workflow run build-usage-apk.yml -R thdwnsrl83/mochi-ai-friend
gh run list -R thdwnsrl83/mochi-ai-friend -w build-usage-apk.yml -L 3
gh run download <run-id> -R thdwnsrl83/mochi-ai-friend -n SongiTimeTracker-apk -D downloads/apk
```

## v1.2 하단 탭 3개

| 탭 | 내용 |
|---|---|
| 1. `오늘 사용시간` | v1.1 메인 화면 그대로 (실제 앱 사용시간·앱별 목록·전화/문자 제외·화면 꺼짐 시간·시트 전송) |
| 2. `정산 확인` | 이 기기 주인(`Prefs.kid`)의 **확정(`confirmed == true`)** 정산 내역만 최신순 + `칩 내고 정산완료` |
| 3. `키오스크` | `chip-ledger`(키오스크 웹앱)을 WebView 로 (처음 열 때 lazy load) |

### 탭 2 · 정산 확인

`vacation-time/index.html` 의 `&mode=kid` 화면과 같은 규칙을 네이티브로 옮겼다.

- 데이터: `GET ?action=list` (읽기 전용) → `records[]` 중 `kid == Prefs.kid && confirmed == true` 만, 날짜 내림차순
- 상단: **`○○님 정산 확인`** + `↻ 새로고침`
- **미정산 요약 카드**: `낼 칩 합계 N칩 · M건` (M = `payoutChips > 0 && !paid` 인 확정 건수)
  - 미정산 0건: 확정 내역이 있으면 `모두 정산 완료했어요! 🎉`, 없으면 `아직 확정된 내역이 없어요`
- **확정 항목 카드** (`item_settle.xml`): `사용일 MM-DD(요일) → 지급일 MM-DD(요일)` (지급일 = 사용일 + 1일, 웹과 동일) ·
  `사용 N시간 N분 · 초과 N분` · `낼 칩 XXX칩`(서버가 지급 모드 `exact`/`round100` 까지 반영한 `payoutChips`) ·
  상태 배지 **`정산 대기`**(주황) / **`정산 완료`**(초록) / `낼 칩 없음`(회색, `payoutChips <= 0`)
- `정산 대기` 카드에 큰 초록 버튼 **`칩 내고 정산완료`** → 확인 다이얼로그
  제목 `12-30(수) 정산`, 본문 `1,300칩을 통에 넣었나요?` — `[취소]` `[네, 넣었어요]`
  → `[네, 넣었어요]` 일 때만 **`POST { action:'markPaid', date:'YYYY-MM-DD', kid:'이산' }`**
  - 성공(`{ ok:true, action:'markPaid', record:{…, paid:true, confirmed:true, updatedAt}, serverTime }`):
    서버가 돌려준 기록으로 그 카드만 즉시 교체 → **`정산 완료`** 초록 배지 + `정산 완료 ✓` 토스트
  - 실패(`{ ok:false, error:'not confirmed' | 'record not found' | … }`): 사유 토스트(`SettleLogic.payErrorText`) +
    버튼 원상복구(paid 는 그대로 false)
- **탭 배지**: `정산 확인` 탭 위에 미정산 확정 건수(N), 0건이면 숨김 (`BottomNavigationView.getOrCreateBadge`)
- **자동 조회**: 메인 진입 시 + `정산 확인` 탭을 열 때 + `onResume` 시 `list` 1회 (2.5초 안의 연속 호출은 합침).
  **권한 게이트 2개를 통과하지 못하면 호출하지 않는다.**

### 탭 3 · 키오스크 (WebView)

- 주소(상수 `MainActivity.KIOSK_URL`):
  `https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/?api=https%3A%2F%2Fscript.google.com%2Fmacros%2Fs%2FAKfycbxWe_IBdDIw94ZghFTvZvk6YpR87PZhNLDjjA6CsXTWKUZgQnX9bwbTQewSvwl1LaXq%2Fexec`
- **WebView 는 탭 3을 처음 열 때만 만든다(lazy load)** — 다른 탭에 가면 `onPause()`, 돌아오면 `onResume()` 으로 상태만 보존하고 다시 로딩하지 않는다.
  상단에 작은 `↻ 새로고침` 버튼 하나.
- WebSettings: `javaScriptEnabled = true`, `domStorageEnabled = true`(localStorage), `databaseEnabled = true`,
  `mediaPlaybackRequiresUserGesture = false`, `mixedContentMode = MIXED_CONTENT_NEVER_ALLOW`
- **카메라(바코드 스캔)** — `WebChromeClient.onPermissionRequest()`:
  `RESOURCE_VIDEO_CAPTURE` 요청 시 Android `CAMERA` 런타임 권한이 있으면 `request.grant(request.resources)`,
  없으면 `CAMERA` 런타임 권한을 먼저 요청(`ActivityResultContracts.RequestPermission`)하고
  허용되면 `grant`, 거부되면 `deny` + 안내 토스트. (`chip-ledger` 는 BarcodeDetector 가 없으면 번호 직접 입력으로 자동 폴백)
- `CAMERA` 는 **매니페스트에만 넣고 필수 권한 게이트(사용 정보 접근 + 시스템 설정 수정 2개)에는 넣지 않는다** — 게이트 통과 조건은 v1.1 그대로 2개.
- 뒤로가기(`OnBackPressedCallback`, 키오스크 탭일 때만 활성): `webView.canGoBack()` 이면 `goBack()`, 아니면 `오늘 사용시간` 탭으로.
- 바깥 링크(`target="_blank"`·다른 도메인)는 기본 브라우저로 열고, `chip-ledger` 주소 안에서만 WebView 로 이동.
- `chip-ledger` 웹 소스는 이 앱에서 **수정하지 않는다** (WebView 로 불러오기만 함).

## v1.1 화면에서 하는 일 (탭 1 · 그대로)

1. **필수 권한 게이트 (전체화면)** — `사용 정보 접근`·`시스템 설정 수정` 둘 중 하나라도 꺼져 있으면
   메인 화면을 열지 않고 전용 게이트 화면(`view_gate.xml` + `MainActivity` 의 게이트 모드)을 먼저 보여 준다.
   - 버튼 2개: `① 사용 정보 접근 허용하기` → `Settings.ACTION_USAGE_ACCESS_SETTINGS`,
     `② 시스템 설정 수정 허용하기` → `Settings.ACTION_MANAGE_WRITE_SETTINGS`
   - 안내: `권한 2개를 모두 허용해야 앱을 시작할 수 있어요`
   - 설정에 다녀와 `onResume` 될 때 둘 다 허용되어 있으면 **자동으로 메인 화면 진입** (메인 화면에는 권한 카드가 없다).
   - 권한 통과 후 기기 주인(`누구 기기인가요?`)을 아직 고르지 않았으면 최초 1회 선택창을 띄운다.
2. **오늘 실제 앱 사용시간** — `UsageStatsManager.queryEvents()` 로 00:00~현재(Asia/Seoul) 구간을 계산.
   - `ACTIVITY_RESUMED`(하위 버전 `MOVE_TO_FOREGROUND`) / `ACTIVITY_PAUSED`(`MOVE_TO_BACKGROUND`)·`ACTIVITY_STOPPED` 로 앱이 앞에 있는 구간을 재고,
     `SCREEN_NON_INTERACTIVE` 에서 끊고 `SCREEN_INTERACTIVE` 에서 다시 잇는다. (v2.11 부터는 `UsageEventLogic.kt` — 아래 v2.11 참고: `KEYGUARD_SHOWN` 은 화면 꺼짐과 구분, 6시간 lookback, 일시정지 복구)
   - **빼는 것**: 전화(통화) 앱 · 기본 문자(SMS/MMS) 앱, 시스템UI(`com.android.systemui`), 기본 홈 런처(CATEGORY_HOME),
     설정, 패키지 인스톨러/권한 대화상자, 이 앱 자신.
   - **삭제된 앱도 오늘 사용시간에 포함** — 예전처럼 런처 아이콘(CATEGORY_LAUNCHER)이 있는 패키지만 거르지 않는다.
     이벤트에 잡힌 패키지면 지금 설치되어 있지 않거나 런처 아이콘이 없어도 위 제외 목록만 아니면 집계한다.
   - **오늘 캐시 스냅샷(`UsageCache`)** — 집계할 때마다 SharedPreferences JSON(키 `d_YYYY-MM-DD`,
     값 `{packageName: {label, maxDurationMs}}`)으로 저장하고, 패키지별로
     `maxOf(지금 이벤트 합계, 오늘 캐시값)` 만 쓴다 → 같은 날 기록이 줄어들지 않는다.
     앱이 나중에 지워지면 캐시에 남은 원래 이름 + `(삭제됨)` 으로, 캐시 전에 이미 지워진 앱은 `삭제된 앱 (패키지명)` 으로 표시한다.
     자정(Asia/Seoul)이 지나면 지난 날짜 키는 지운다.
   - **전화·문자 감지**: `TelecomManager.getDefaultDialerPackage()`(기본 전화 앱), `Telephony.Sms.getDefaultSmsPackage()`(기본 문자 앱),
     `ACTION_DIAL`/`ACTION_CALL`/`android.media.action.DIAL`/`ACTION_SENDTO smsto:·sms:·mms:`/`ACTION_VIEW sms:` 를 실행하면 열리는 패키지,
     그리고 알려진 삼성·구글·AOSP 전화·문자 패키지 목록.
   - 전화·문자 시간은 합계에서 빠지고, 앱 목록 맨 아래 `전화·문자 (계산 제외)` 줄에 `전화 N분 · 문자 N분` 으로만 보인다.
   - `3시간 무료 · 초과 시 30분당 500칩` 안내와 `max(0, 총분 − 180) × 500 / 30` 예상 칩 표시(시트 Config 의 freeMin·chipPer30 를 읽어 반영).
3. **화면 꺼짐 시간** — 현재 값을 크게 보여주고 `15초 / 30초 / 1분` 원터치 변경.
   `30초로 자동 유지` 가 켜져 있으면 앱을 열 때와 WorkManager 15분 주기 체크 때 30초보다 길어진 경우 30초로 되돌린다.
4. **사용시간 정산 시트 전송** — 최초 1회 `이름(이산~이솔) + 폰/태블릿` 선택, `지금 시트로 전송` 버튼 + **15분마다 자동 전송**(WorkManager `PeriodicWorker`).
   - **화면 꺼짐 즉시 전송** — `UsageMonitorService`(조용한 `IMPORTANCE_MIN` 알림 하나만 띄우는 얇은 `specialUse` 포그라운드 서비스)가
     `ACTION_SCREEN_OFF` 를 동적 리시버로 받아 `ScreenOffWorker`(OneTimeWorkRequest)를 즉시 큐에 넣어 그때까지의 오늘 사용시간을 바로 보낸다.
     `BootReceiver`(BOOT_COMPLETED)가 재부팅 뒤 서비스를 다시 시작한다.
     알림이 숨겨지지 않게 하려면 Android 13+ 에서는 알림 권한을 허용해 두면 좋다(허용 안 해도 서비스는 동작).
     OS 가 앱을 강제로 멈추지 않게 하려면 설정 → 배터리 → 백그라운드 사용 제한에서 이 앱을 `제한 없음`으로 둔다(앱 안의 안내 문구를 누르면 해당 설정이 열린다).

## 구글 시트 연동 (중요)

기존 `vacation-time/Code.gs` 의 `saveDay` 는 **(날짜, 아이) 한 줄에 `minutes` 하나**만 저장하고,
요청 목록에 없는 아이의 그 날 행을 **지운다**. `deviceType` 필드가 없어 폰과 태블릿이 서로 덮어쓴다.
그래서 이 앱은 `saveDay` 를 부르지 않고, **별도 시트 `DeviceUsage`** 에 쌓는 새 action `saveDeviceUsage` 로 보낸다.

```
POST { action:'saveDeviceUsage', date:'YYYY-MM-DD', kid:'이서', device:'폰'|'태블릿',
       minutes: 123, deviceId, model, appVersion }
  → (날짜, 아이, 기기) 1행 upsert  → { ok:true, record:{...} }
```

v1.2 의 `칩 내고 정산완료` 는 기존 `markPaid` 를 그대로 쓴다 (웹 `&mode=kid` 와 같은 요청):

```
POST { action:'markPaid', date:'YYYY-MM-DD', kid:'이산' }
  → confirmed=true 인 기록만 paid=true 로 저장 (아빠 확정분만 정산완료 가능)
  → { ok:true, action:'markPaid', record:{ date, kid, minutes, overMin, exactChips, payoutChips, paid, confirmed, updatedAt }, serverTime }
  → 실패 { ok:false, error:'not confirmed' | 'record not found' | 'date, kid 가 필요합니다.' | ... }
```

- `Records`(정산표) · `Config` · `DeviceUsage` 구조와 `saveDay`·`togglePaid`·`deleteRecord`·`saveConfig` 동작은 그대로다.
  `android-usage-app/apps-script/Code.gs` 는 `vacation-time/Code.gs` 의 사본(배포 전 참고용)이며, v1.2 는 백엔드를 바꾸지 않는다.

## GitHub Actions 워크플로 파일 위치

- 실제 실행 위치: 저장소 루트의 `.github/workflows/build-usage-apk.yml`
- 이 저장소에 연결된 Pickle GitHub App 토큰에는 `workflows` 권한이 없어, 2026-12-31 빌드 때는 이 파일을 push 하지 못했다
  (`refusing to allow a GitHub App to create or update workflow ... without workflows permission`).
  대신 같은 파일을 `android-usage-app/github-workflow/build-usage-apk.yml` 에 복사해 두었다.
- GitHub 웹에서 `.github/workflows/build-usage-apk.yml` 을 새로 만들고 이 내용을 붙여넣으면, 다음부터
  `android-usage-app/**` 변경 시(또는 Actions 탭 → Run workflow) 자동으로 APK 가 빌드된다.
- 2026-12-31 APK(v1.2) 는 같은 툴체인(JDK 17 · Gradle 8.7 · AGP 8.5.0 · Kotlin 1.9.24 · Android SDK 34)으로 로컬 빌드해
  `downloads/PhoneUsageTracker.apk` (v1.2) 로 전달했다. (`downloads/SongiTimeTracker.apk` 도 같은 v1.2 파일로 갱신)
