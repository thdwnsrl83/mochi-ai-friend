# 핸드폰 사용시간 (PhoneUsageTracker.apk / SongiTimeTracker.apk)

다섯 아이(이산·이서·이설·이수·이솔)의 안드로이드 폰·태블릿에 직접 설치하는 전용 앱.
**실제 앱 사용시간만** 집계하고, 화면 꺼짐 시간을 **30초로 자동 유지**하며, 오늘 사용시간을
`사용시간 정산 시트`(Google Apps Script `vacation-time`)로 보낸다.

- 패키지: `com.songi.timetracker` · 앱 이름: `핸드폰 사용시간` · minSdk 26 / targetSdk 34
- 버전: v1.1 (`versionCode 2`, `versionName 1.1`) — v1.0(`versionCode 1`)과 같은 패키지명·같은 debug 키스토어라서 위로 덮어쓰기 설치됨
- Kotlin + XML ViewBinding (Compose 없음) · Gradle 8.7 / AGP 8.5.0 / Kotlin 1.9.24 / Java 17

## 빌드 (GitHub Actions)

`.github/workflows/build-usage-apk.yml` 이 `android-usage-app/**` 가 바뀌거나 수동 실행될 때
`gradle assembleDebug` 로 APK 를 만들고 Artifact `SongiTimeTracker-apk` 로 올린다.

```
gh workflow run build-usage-apk.yml -R thdwnsrl83/mochi-ai-friend
gh run list -R thdwnsrl83/mochi-ai-friend -w build-usage-apk.yml -L 3
gh run download <run-id> -R thdwnsrl83/mochi-ai-friend -n SongiTimeTracker-apk -D downloads/apk
```

## v1.1 화면에서 하는 일

1. **필수 권한 게이트 (전체화면)** — `사용 정보 접근`·`시스템 설정 수정` 둘 중 하나라도 꺼져 있으면
   메인 화면을 열지 않고 전용 게이트 화면(`view_gate.xml` + `MainActivity` 의 게이트 모드)을 먼저 보여 준다.
   - 버튼 2개: `① 사용 정보 접근 허용하기` → `Settings.ACTION_USAGE_ACCESS_SETTINGS`,
     `② 시스템 설정 수정 허용하기` → `Settings.ACTION_MANAGE_WRITE_SETTINGS`
   - 안내: `권한 2개를 모두 허용해야 앱을 시작할 수 있어요`
   - 설정에 다녀와 `onResume` 될 때 둘 다 허용되어 있으면 **자동으로 메인 화면 진입** (메인 화면에는 권한 카드가 없다).
   - 권한 통과 후 기기 주인(`누구 기기인가요?`)을 아직 고르지 않았으면 최초 1회 선택창을 띄운다.
2. **오늘 실제 앱 사용시간** — `UsageStatsManager.queryEvents()` 로 00:00~현재(Asia/Seoul) 구간을 계산.
   - `ACTIVITY_RESUMED`(하위 버전 `MOVE_TO_FOREGROUND`) / `ACTIVITY_PAUSED`(`MOVE_TO_BACKGROUND`)·`ACTIVITY_STOPPED` 로 앱이 앞에 있는 구간을 재고,
     `SCREEN_NON_INTERACTIVE`·`KEYGUARD_SHOWN` 에서 끊고 `SCREEN_INTERACTIVE`·`KEYGUARD_HIDDEN` 에서 다시 잇는다.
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

- 이 action 이 아직 없는 서버(현재 배포본)는 `{ ok:false, error:'unknown action: saveDeviceUsage' }` 를 돌려주고
  아무것도 바꾸지 않는다. 앱은 상태 줄에 "Apps Script 패치 후 새 버전으로 배포하면 켜져요" 라고 표시한다.
- 켜는 법: Apps Script 편집기에 `android-usage-app/apps-script/Code.gs` 전체를 붙여넣고 저장 →
  `[배포] → [배포 관리] → 수정(연필) → 버전: 새 버전 → [배포]` (URL·배포 ID 그대로 유지).
- `Records`(정산표)와 `Config` 는 그대로다. `saveDay`·`markPaid` 등 기존 동작도 그대로다.

## GitHub Actions 워크플로 파일 위치

- 실제 실행 위치: 저장소 루트의 `.github/workflows/build-usage-apk.yml`
- 이 저장소에 연결된 Pickle GitHub App 토큰에는 `workflows` 권한이 없어, 2026-12-31 빌드 때는 이 파일을 push 하지 못했다
  (`refusing to allow a GitHub App to create or update workflow ... without workflows permission`).
  대신 같은 파일을 `android-usage-app/github-workflow/build-usage-apk.yml` 에 복사해 두었다.
- GitHub 웹에서 `.github/workflows/build-usage-apk.yml` 을 새로 만들고 이 내용을 붙여넣으면, 다음부터
  `android-usage-app/**` 변경 시(또는 Actions 탭 → Run workflow) 자동으로 APK 가 빌드된다.
- 2026-12-31 APK 는 같은 툴체인(JDK 17 · Gradle 8.7 · AGP 8.5.0 · Kotlin 1.9.24 · Android SDK 34)으로 로컬 빌드해
  `downloads/PhoneUsageTracker.apk` (v1.1) 로 전달했다. (`downloads/SongiTimeTracker.apk` 도 같은 v1.1 파일로 갱신)
