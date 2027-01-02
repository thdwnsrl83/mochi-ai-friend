/**
 * 사용시간 정산기 — 구글 시트 실시간 동기화 백엔드 (Google Apps Script)
 * =====================================================================
 * 다섯 아이(이산·이서·이설·이수·이솔)의 하루 사용시간을 시트에 모아 두고,
 * 아빠 폰에서 '확정하기'로 공개하면 태블릿(아이들 확인 전용)에서 보고
 * '칩 내고 정산완료'를 누르면 아빠 폰에서 '정산완료 ✓'로 바로 보이게 하는 작은 API입니다.
 *
 * [배포 방법]
 *  1. https://sheets.new 를 열어 새 Google 스프레드시트를 만듭니다. (이름 예: 방학 사용시간 정산기)
 *  2. 시트 상단 메뉴 [확장 프로그램] → [Apps Script] 를 클릭합니다.
 *  3. 편집기에 있던 기본 코드를 모두 지우고, 이 파일(Code.gs) 전체를 붙여넣고 저장(Ctrl+S)합니다.
 *  4. 오른쪽 위 [배포] → [새 배포]
 *     - 왼쪽 톱니(⚙ 선택 유형) → [웹 앱]
 *     - 설명: 아무거나 (예: 방학 사용시간 동기화)
 *     - 실행 계정: 나 (내 계정)
 *     - 액세스 권한: **모든 사용자**  ← 꼭!!
 *  5. [배포] → 처음 한 번 권한 승인([액세스 승인] → 계정 → [고급] → [계정으로 이동(안전하지 않음)] → [허용]).
 *  6. 배포 완료 화면에서 **웹 앱 URL**(https://script.google.com/macros/s/…/exec)을 복사합니다.
 *  7. 정산기 상단 ⚙ 설정 → [구글 시트 API 주소]에 붙여넣고 저장하면 [시트 연동됨]으로 바뀝니다.
 *     (또는 주소 끝에 ?api=<웹 앱 URL> 을 붙여 열면 자동 연결됩니다.)
 *
 * [시트 구성 — 코드가 자동으로 만듭니다]
 *  - Records : date | kid | minutes | overMin | exactChips | payoutChips | paid | updatedAt | confirmed | kioskPaid | shortage | kioskAt
 *      ※ 예전 8열(date~updatedAt)만 있던 시트는 'confirmed' 열을 9열(J)에 자동으로 덧붙입니다.
 *        기존 행은 confirmed 값이 비어 있으므로 '미확정'으로 읽힙니다(필요하면 아빠가 다시 확정).
 *      ※ v10: 10열 kioskPaid · 11열 shortage · 12열 kioskAt — 키오스크 「핸드폰&태블릿」 결제 자동 연동 정보.
 *             예전 9열 시트에는 헤더만 자동으로 덧붙이고, 기존 행은 kioskPaid 0 · shortage 0 · kioskAt '' 로 읽힙니다.
 *             saveDay · updateRecord 처럼 kiosk* 없이 저장하는 action 은 기존 10~12열 값을 보존합니다.
 *  - Config  : key | value   (freeMin=180, chipPer30=500, payoutMode=round100)
 *  - DeviceUsage : date | kid | device | minutes | deviceId | model | appVersion | updatedAt | appsJson | timelineJson | rawMinutes | manualOffset
 *      ※ 안드로이드 앱 「핸드폰 사용시간」이 기기(폰/태블릿)별 실제 사용시간을 보내는 별도 시트.
 *        정산표 Records 와 완전히 별개로 쌓입니다. (첫 saveDeviceUsage 때 자동 생성)
 *      ※ v6: appsJson = 앱별 합계 JSON([{app, sec, inst, del}] · 상위 40개) /
 *             timelineJson = 시간순 사용 세션 JSON([{s, e, app, sec}] · 최대 80개, 셀 50,000자 제한 안전).
 *             예전 8열 시트에는 9·10열 헤더를 자동으로 덧붙이고, 앱 v2.5 이전처럼 apps/timeline 이
 *             오지 않으면 기존 값을 그대로 유지합니다(100% 호환).
 *      ※ v9 (부모님 수정이 기기 전송에 덮어써지던 버그 수정): 11열 rawMinutes · 12열 manualOffset 추가.
 *             rawMinutes = 기기가 마지막으로 보낸 원본 분 · manualOffset = 부모님 보정값(수정 분 − 기기 원본 분).
 *             표시용 minutes = max(0, rawMinutes + manualOffset). 예전 10열 시트에는 11·12열 헤더를 자동으로 덧붙이고,
 *             비어 있던 행은 현재 minutes 를 rawMinutes · manualOffset 0 으로 취급합니다(기존 컬럼 순서·읽기 100% 호환).
 *             - updateDeviceUsage(부모님 수정): minutes=target, manualOffset=target−raw (raw 는 기존 rawMinutes, 없으면 기존 minutes)
 *             - saveDeviceUsage(기기 전송): rawMinutes=기기 원본, minutes=max(0, rawMin+manualOffset) → 부모님 수정 유지
 *             - deleteDeviceUsage: 행 전체 삭제(다음 기기 전송은 새 행·offset 0 으로 새 출발)
 *
 * [동작]
 *  - saveDay(confirmed=true)  : 그 날짜 5명 기록을 '확정'으로 저장 → 태블릿에 공개
 *  - saveDay(confirmed=false) : '임시 저장' — 태블릿에 공개되지 않음
 *  - saveDay(confirmed 없음)  : 기존 행의 confirmed 상태를 그대로 유지 (예전 앱 호환)
 *  - markPaid                 : 태블릿용. '확정된' 기록에만 paid=true 를 설정
 *  - togglePaid / deleteRecord / saveConfig : 아빠 폰용 기존 동작 그대로
 *  - saveDeviceUsage : 안드로이드 앱 전용. (날짜·아이·기기) 1행 upsert → DeviceUsage 시트
 *  - list            : records / config / deviceUsage(오늘·최근 기기별 수신) / serverTime
 *
 *  v7 위치 · 동선 (안드로이드 앱 v2.6 이 보내는 위치 — 첫 쓰기 때 시트 자동 생성 · 읽기 전용에서는 만들지 않음)
 *   - LocationCurrent : key(kid|device) | kid | device | lat | lng | acc | speed | battery | moving | updatedAt
 *                       (아이·기기별 최신 핀 1행 덮어쓰기)
 *   - LocationLog     : id | date | time | kid | device | lat | lng | acc | speed | battery | kind(move/stay) | createdAt
 *                       (10m 이동 또는 정지 10분마다 날짜별로 쌓이는 이동 동선)
 *   - POST saveLocation          : 항상 LocationCurrent upsert + appendLog:true 일 때만 LocationLog append
 *   - GET  ?action=locations     : { ok, date, kid, current[], log[], serverTime } — date(기본 오늘 KST)·kid 로 LocationLog 필터 (list 와 별도 경량 action)
 *   - POST deleteLocationDate    : 날짜(선택 kid)의 LocationLog 행 삭제
 *   - POST deleteLocationCurrent : kid·device(선택)의 LocationCurrent 행 삭제
 *   ※ 기존 Records·Config·DeviceUsage·Allowance·StudyLog·PCUsage·FamilySchedule 은 그대로(무변경)입니다.
 *
 *  v8 속도 튜닝 (2027-01-01) — 응답 키/시트 구조 무변경(additive 아님 · 동작만 빨라짐)
 *   - GET ?action=list 응답을 CacheService.getScriptCache() 에 **15초** 캐시한다(키 'list_v1').
 *     캐시에서 꺼낼 때 serverTime 만 지금 시각으로 새로 채워 돌려준다. (응답 키 집합은 v7 과 동일)
 *   - **모든 쓰기 action 이 ok:true 로 성공하면 그 즉시 cache.remove('list_v1') 로 캐시를 무효화**한다:
 *     saveDay · togglePaid · markPaid · deleteRecord · updateRecord · saveConfig · saveDeviceUsage ·
 *     updateDeviceUsage · deleteDeviceUsage · saveAllowance · deleteAllowance · saveStudyLog · deleteStudyLog ·
 *     savePCUsage · deletePCUsage · saveSchedule · deleteSchedule
 *   - 캐시 값이 100KB 제한(안전 여유 95,000자)을 넘으면 캐시하지 않고 그대로 응답한다(오류 없음).
 *   - saveSchedule: 클라이언트가 미리 만든 임시 id(예: sch_lq3k9a_x7f2)를 그대로 채택한다(normScheduleId_ ·
 *     최대 64자 [A-Za-z0-9_.:-]). 같은 id 재전송(재시도)은 기존 행을 갱신하므로 중복 생성되지 않는다.
 *   ※ saveLocation·deleteLocationDate·deleteLocationCurrent 는 list 응답에 포함되지 않아 list 캐시와 무관합니다.
 *
 *  v8 단어장 Words 시트 (앱 재설치 없이 새 단어 추가 — Additive ONLY · list 응답과는 별도의 가벼운 action)
 *   - Words : id | date | word | pos | pron | meaning | exEn | exKo | formsJson | tip | defEn | dialog | createdAt
 *             (첫 쓰기 때 자동 생성 · 읽기 전용 ?action=words 는 시트를 만들지 않음)
 *   - GET  ?action=words    : { ok, action:'words', count, words:[{ id, date, word, pos, pron, meaning, exEn, exKo,
 *                             forms:{past,ing,pl,deriv}, formsJson, tip, defEn, dialog, createdAt }], serverTime }
 *                             **60초 스크립트 캐시**(키 'words_v1') · 캐시 히트 때 serverTime 만 새 시각 · 95,000자 넘으면 캐시 생략
 *   - POST saveWord        : { action:'saveWord', word:{ id?, date, word, pos, pron, meaning, exEn, exKo, formsJson|forms,
 *                             tip, defEn, dialog } } — id 가 있으면 그 행, 없으면 같은 단어(소문자) 행을 갱신(중복 생성 0),
 *                             둘 다 없으면 새 id(w…) 로 추가. 날짜 생략 시 오늘(KST).
 *   - POST deleteWord      : { action:'deleteWord', id } 또는 { action:'deleteWord', word } — 그 단어를 지운다.
 *   - saveWord · deleteWord 가 ok:true 로 성공하면 words_v1 캐시를 즉시 무효화한다 (list_v1 캐시와 별개).
 *   ※ 단어는 list 에 섞지 않습니다 — 앱은 assets 의 28단어(fallback)를 먼저 보여 주고 ?action=words 로 합칩니다.
 *
 *  v10 키오스크 결제 ↔ 정산표 자동 연동 (2027-01-02) — Additive ONLY
 *   - POST kioskSync { date?(정산 날짜 YYYY-MM-DD), kid?(선택), record?(방금 저장한 기록) } : chip-ledger 가 「핸드폰&태블릿」 결제(ptChips>0)를
 *     저장할 때 호출. chip-ledger GET ?action=pull 로 장부를 읽어(UrlFetchApp) 그 정산 날짜의 Records 를 갱신한다.
 *     방금 저장한 기록은 pull 에 바로 안 보일 수 있어 body.record 로 받아 목록에 합친다(같은 id 면 교체).
 *     정산 날짜 = 결제 기록의 settleDate(아이앱 정산일)가 유효하면 그 날짜, 없으면 결제일 전날.
 *     · 인정 금액 = 결제 1건당 min(ptChips, paid). 같은 아이·같은 정산 날짜에 ptChips·paid 가 같은 결제가
 *       10분 안에 겹치면(중복 저장·재시도) 1건만 센다 — 중복 기록은 지우지 않는다.
 *     · Records 행이 없으면 DeviceUsage(폰+태블릿 합계 분) + calcChips_ 로 새 행을 만든다(confirmed=true).
 *     · paid = 이미 true 였으면 true 유지, 아니면 (인정 금액 >= payoutChips). shortage = max(0, payoutChips − 인정 금액).
 *     · list 응답 records[] 에 kioskPaid · shortage · kioskAt 키가 추가된다(예전 앱들은 모르는 키라 무시).
 *     · kioskSync 가 ok:true 로 성공하면 list 캐시를 즉시 무효화한다. 다른 시트·action 은 무변경.
 *
 *  v12 0칩 지난 날 자동 정산완료 (2027-01-02) — Additive ONLY · 시트 쓰기 없음
 *   - GET ?action=list 응답 records[] 에서, date < 오늘(KST) 이고 폰+태블릿 합산 사용시간 기준 payoutChips === 0 인 아이가
 *     Records 에 아직 행이 없으면 합성 행 { ..., paid:true, confirmed:true, autoZeroPaid:true } 을 돌려준다.
 *     → 부모님 앱(v1.10)·아이들 앱(v2.11)·웹 정산기 모두 '정산완료' 초록 표시(앱 재설치 불필요).
 *   - 오늘·미래(date >= 오늘 KST)는 절대 자동 처리하지 않는다(아직 사용 중일 수 있음).
 *   - Records 에 기존 행이 있으면(아빠가 paid:false 로 둔 경우 포함) 그대로 둔다 — 기존 records[] 는 무변경.
 *   - Records 시트에는 쓰지 않는다(읽기 전용 합성). 기존 kioskSync·DeviceUsage·PCUsage·Words·FamilySchedule·Allowances 무변경.
 *
 *  v13 Android 시스템 자동 제외 (2027-01-02) — 앱 재설치 없이 서버에서 처리 · 시트 구조 무변경(12열 그대로)
 *   - 아이들 앱 v2.11 의 pending/USER_INTERACTION 복구가 OS 팝업·시스템 다이얼로그를 장시간 세션으로 잘못 잡아
 *     'Android 시스템' 이 가짜 사용시간(예: 2027-01-02 이솔 폰 8,748초 = 146분)으로 올라온다.
 *     서버가 이 항목만 정확히 골라 appsJson·timelineJson 에서 지우고, 그 초만큼 사용 분에서 뺀다.
 *     · 대상: 앱 이름이 정확히 'Android 시스템' 또는 'Android System'(대소문자 무시 · trim 후) 또는 패키지명 'android'.
 *       YouTube·Roblox·Instagram·Chrome·Minecraft·카카오톡·'시스템 자녀 보호 기능' 등 나머지 앱은 절대 건드리지 않는다.
 *   - saveDeviceUsage: appsJson·timelineJson 에서 Android 시스템 제거 · rawMinutes = max(0, 기기 원본 − round(excludedSec/60))
 *       · v9 공식 유지: minutes = max(0, rawMinutes + manualOffset) → 수동 보정이 없는 날은 필터된 원본이 그대로 minutes.
 *       · 부모님이 이미 수동 보정한 행(manualOffset !== 0)은 기존 표시 분이 흔들리지 않도록 첫 필터 적용 때 보정값에 제외 분을 더해 상쇄.
 *   - GET ?action=list: deviceUsage[] 의 apps·timeline 에서 Android 시스템을 제거하고, 제외된 초가 있으면
 *       minutes = max(0, minutes − round(excludedSec/60)) (manualOffset !== 0 인 행은 보정값 보호를 위해 차감하지 않음).
 *       → 배포 즉시(v13 이전에 저장된 행도 기기 재전송 없이) 정확한 분으로 보인다.
 *   - Records 시트 값·기존 v9(rawMinutes/manualOffset)·v10(kioskSync)·v12(autoZeroPaid)·PCUsage·Words·FamilySchedule·Allowances 무변경.
 *
 * ※ 코드를 고친 뒤에는 [배포] → [배포 관리] → 수정(연필) → 버전: 새 버전 → [배포] 로 다시 배포해야 반영됩니다.
 *   (이렇게 하면 배포 URL/ID가 바뀌지 않습니다!)
 */

var SHEET_RECORDS = 'Records';
var SHEET_CONFIG = 'Config';
/* v10: 10~12열 kioskPaid · shortage · kioskAt 추가(키오스크 「핸드폰&태블릿」 결제 자동 연동). 기존 1~9열은 그대로! */
var REC_HEADERS = ['date', 'kid', 'minutes', 'overMin', 'exactChips', 'payoutChips', 'paid', 'updatedAt', 'confirmed', 'kioskPaid', 'shortage', 'kioskAt'];
var LEGACY_REC_HEADER_COUNT = 8; // confirmed 이전 버전의 열 개수
var REC_KIOSK_HEADER_COUNT = 9;  // kioskPaid·shortage·kioskAt(v10) 이전 버전의 열 개수
var CONFIG_HEADERS = ['key', 'value'];
var KIDS = ['이산', '이서', '이설', '이수', '이솔'];
var DEFAULT_CONFIG = { freeMin: 180, chipPer30: 500, payoutMode: 'round100' };

/* ── 안드로이드 앱 「핸드폰 사용시간」이 보내는 기기별 사용시간 시트 (정산표 Records 와 별개!) ── */
var SHEET_DEVICE = 'DeviceUsage';
var DEVICE_HEADERS = ['date', 'kid', 'device', 'minutes', 'deviceId', 'model', 'appVersion', 'updatedAt', 'appsJson', 'timelineJson', 'rawMinutes', 'manualOffset'];
var DEVICE_LEGACY_HEADER_COUNT = 8;  // appsJson·timelineJson(v6) 이전 버전의 열 개수
var DEVICE_BASE_HEADER_COUNT = 10;   // appsJson·timelineJson(v6)까지의 열 개수 (v9 rawMinutes·manualOffset 이전)
var DEVICE_RAW_COL = 11;             // v9: rawMinutes (기기가 마지막으로 보낸 원본 분)
var DEVICE_OFFSET_COL = 12;          // v9: manualOffset (부모님 보정값 = 수정 분 − 기기 원본 분)
var DEVICE_TYPES = ['폰', '태블릿'];
var DEVICE_APPS_MAX = 40;            // 앱별 합계 상위 N개
var DEVICE_TIMELINE_MAX = 80;        // 타임라인 최대 N개 구간
var DEVICE_CELL_MAX_CHARS = 45000;   // 구글 시트 셀 한도 50,000자 — 안전 여유를 둔 상한
var DEVICE_MAX_SEC = 86400;          // 하루(초)

/* ── v13: Android 시스템 자동 제외 ──
 * OS 팝업·시스템 다이얼로그를 장시간 세션으로 잘못 잡은 'Android 시스템'/'Android System'(패키지 android) 만 정확히 골라
 * appsJson·timelineJson 에서 지우고 그 초만큼 사용 분에서 뺀다. 다른 앱은 그대로. */
var EXCLUDED_SYSTEM_APP_NAMES = ['android 시스템', 'android system'];   // trim + 소문자 비교
var EXCLUDED_SYSTEM_APP_PKGS = ['android'];

/* ── 안드로이드 앱 「우리집 부모님」(com.songi.parentapp) 전용 시트 3종 (기존 Records·Config·DeviceUsage 는 그대로!) ── */
var SHEET_ALLOWANCE = 'Allowance';
var ALLOWANCE_HEADERS = ['id', 'kid', 'type', 'amount', 'date', 'category', 'memo', 'createdAt'];
var SHEET_STUDY = 'StudyLog';
var STUDY_HEADERS = ['date', 'kid', 'seconds', 'chips', 'settled', 'updatedAt'];
var SHEET_PCUSAGE = 'PCUsage';
var PCUSAGE_HEADERS = ['id', 'date', 'pc', 'kid', 'event', 'minutes', 'usedSec', 'remainSec', 'remainingMinutes', 'status', 'updatedAt'];
var SHEET_SCHEDULE = 'FamilySchedule';
var SCHEDULE_HEADERS = ['id', 'date', 'time', 'endDate', 'title', 'who', 'memo', 'color', 'createdBy', 'updatedAt'];
var SCHEDULE_WHOS = ['가족전체', '엄마', '아빠', '이산', '이서', '이설', '이수', '이솔'];
var STUDY_CHIP_PER_30 = 500;   // 30분(1800초)당 보상 칩
var TZ_KST = 'Asia/Seoul';

/* ── v7: 위치 · 동선 (아이들 앱 v2.6 이 보내는 위치 — 첫 쓰기 때 시트 자동 생성, 읽기 전용에서는 만들지 않음) ── */
var SHEET_LOCNOW = 'LocationCurrent';   // 아이·기기별 최신 핀 1행 덮어쓰기
var LOCNOW_HEADERS = ['key', 'kid', 'device', 'lat', 'lng', 'acc', 'speed', 'battery', 'moving', 'updatedAt'];
var SHEET_LOCLOG = 'LocationLog';       // 날짜별 이동 동선 (10m 이동 · 정지 10분)
var LOCLOG_HEADERS = ['id', 'date', 'time', 'kid', 'device', 'lat', 'lng', 'acc', 'speed', 'battery', 'kind', 'createdAt'];
var LOC_LOG_READ_MAX = 6000;            // list 응답 시 LocationLog 맨 아래(최근)에서 읽는 최대 행 수
var LOC_DEVICES = ['폰', '태블릿'];

/* ── v8: GET ?action=list 15초 스크립트 캐시 + 쓰기 성공 즉시 무효화 ── */
var LIST_CACHE_KEY = 'list_v1';
var LIST_CACHE_TTL_SEC = 15;            // 15초
var LIST_CACHE_MAX_CHARS = 95000;       // CacheService 값 100KB 한도 — 안전 여유
var LIST_CACHE_WRITE_ACTIONS = {
  saveDay: true, togglePaid: true, markPaid: true, deleteRecord: true, updateRecord: true,
  saveConfig: true, saveDeviceUsage: true, updateDeviceUsage: true, deleteDeviceUsage: true,
  saveAllowance: true, deleteAllowance: true, saveStudyLog: true, deleteStudyLog: true,
  savePCUsage: true, deletePCUsage: true, saveSchedule: true, deleteSchedule: true,
  kioskSync: true
};

/* ── v10: 송이네 키오스크(chip-ledger) 「핸드폰&태블릿」 결제 ↔ 정산표 Records 자동 연동 ──
 *   POST { action:'kioskSync', date?:'YYYY-MM-DD'(정산 대상 날짜), kid?:'이솔'(선택), record?:방금 저장한 결제 1건 }
 *     · chip-ledger 가 「핸드폰&태블릿」 결제(ptChips > 0)를 저장할 때 그 정산 날짜로 불러 줍니다.
 *     · record 로 방금 저장한 기록을 함께 받으면 pull 목록에 합쳐 계산합니다(같은 실행의 쓰기가 pull 에 바로 안 보일 수 있음).
 *     · date 가 없으면 키오스크 결제 전체가 가리키는 정산 날짜를 한 번에 다시 계산합니다(수동 복구용).
 *   · 정산 날짜(kioskTargetDate_): 기록의 settleDate(아이앱 정산일)가 유효하면 그 날짜, 없으면 결제일 전날.
 *   · 인정 금액: 결제 1건당 min(ptChips, paid) — 실제로 낸 칩까지만. 같은 아이·같은 정산 날짜에
 *     '같은 ptChips · 같은 paid' 결제가 10분 안에 겹치면(중복 저장·재시도) 1건만 셉니다(기록은 지우지 않음).
 *   · Records 행이 없으면 DeviceUsage(그 날짜 폰+태블릿 분)로 calcChips_ 를 계산해 새 행을 만듭니다(confirmed=true).
 *   · paid = 이미 paid=true 였으면 그대로 true, 아니면 (인정 금액 >= payoutChips).
 *   · 부족분은 shortage = max(0, payoutChips − 인정 금액), 키오스크로 낸 칩 합계는 kioskPaid(10열), 시각은 kioskAt(12열).
 */
var KIOSK_API_URL = 'https://script.google.com/macros/s/AKfycbxWe_IBdDIw94ZghFTvZvk6YpR87PZhNLDjjA6CsXTWKUZgQnX9bwbTQewSvwl1LaXq/exec';
var KIOSK_DUP_WINDOW_MS = 10 * 60 * 1000;   // 같은 금액 결제 중복 판정 시간 창(10분)

/* ── v8: 단어장 Words 시트 + ?action=words 60초 캐시 (list 와 별개 — Additive ONLY) ── */
var SHEET_WORDS = 'Words';
var WORD_HEADERS = ['id', 'date', 'word', 'pos', 'pron', 'meaning', 'exEn', 'exKo', 'formsJson', 'tip', 'defEn', 'dialog', 'createdAt'];
var WORDS_CACHE_KEY = 'words_v1';
var WORDS_CACHE_TTL_SEC = 60;          // 60초
var WORDS_CACHE_MAX_CHARS = 95000;     // CacheService 값 100KB 한도 — 안전 여유
var WORD_CACHE_WRITE_ACTIONS = { saveWord: true, deleteWord: true };

/** 스크립트 캐시에서 list 응답 JSON 문자열 꺼내기 (없거나 만료 → '') */
function listCacheGet_() {
  try {
    var s = CacheService.getScriptCache().get(LIST_CACHE_KEY);
    return s ? String(s) : '';
  } catch (e) {
    return '';
  }
}

/** list 응답 JSON 문자열을 15초 캐시에 저장 (한도 초과·오류는 조용히 넘어감 — 응답은 그대로) */
function listCachePut_(json) {
  try {
    if (typeof json === 'string' && json.length > 0 && json.length <= LIST_CACHE_MAX_CHARS) {
      CacheService.getScriptCache().put(LIST_CACHE_KEY, json, LIST_CACHE_TTL_SEC);
    }
  } catch (e) {}
}

/** list 캐시 즉시 무효화 — 모든 쓰기 action 성공 직후 */
function listCacheClear_() {
  try {
    CacheService.getScriptCache().remove(LIST_CACHE_KEY);
  } catch (e) {}
}

/** words 캐시 즉시 무효화 — saveWord · deleteWord 성공 직후 */
function wordCacheClear_() {
  try {
    CacheService.getScriptCache().remove(WORDS_CACHE_KEY);
  } catch (e) {}
}

/** words 응답 JSON 문자열을 60초 캐시에 저장 (한도 초과·오류는 조용히 — 응답은 그대로) */
function wordCachePut_(json) {
  try {
    if (typeof json === 'string' && json.length > 0 && json.length <= WORDS_CACHE_MAX_CHARS) {
      CacheService.getScriptCache().put(WORDS_CACHE_KEY, json, WORDS_CACHE_TTL_SEC);
    }
  } catch (e) {}
}

/** words 캐시에서 응답 JSON 문자열 꺼내기 (없거나 만료 → '') */
function wordCacheGet_() {
  try {
    var s = CacheService.getScriptCache().get(WORDS_CACHE_KEY);
    return s ? String(s) : '';
  } catch (e) {
    return '';
  }
}

/**
 * POST 응답 공통 마무리 — 쓰기 action 이 ok:true 로 성공했으면 그 캐시를 즉시 무효화한 뒤 응답한다.
 *  - list_v1 : saveDay … deleteSchedule (목록에 반영되는 17개 쓰기 action)
 *  - words_v1: saveWord · deleteWord
 * (실패 ok:false 응답은 캐시를 건드리지 않는다)
 */
function postOut_(action, res) {
  if (res && res.ok === true) {
    if (LIST_CACHE_WRITE_ACTIONS[action] === true) listCacheClear_();
    if (WORD_CACHE_WRITE_ACTIONS[action] === true) wordCacheClear_();
  }
  return jsonOut_(res);
}

/* ───────────────────────────── GET ───────────────────────────── */

/** GET ?action=list (기본): 전체 기록·설정 JSON / ?action=ping: 연결 확인 */
function doGet(e) {
  try {
    var action = (e && e.parameter && e.parameter.action) || 'list';
    if (action === 'ping') {
      return jsonOut_({ ok: true, pong: true, serverTime: new Date().toISOString() });
    }
    // v7: 가벼운 위치 전용 조회 — list 를 무겁게 하지 않도록 별도 action 으로 분리
    //   GET ?action=locations&date=YYYY-MM-DD&kid=이산 → { ok, current[], log[], date, kid, serverTime }
    if (action === 'locations') {
      return jsonOut_(handleLocations_(e && e.parameter ? e.parameter : {}));
    }
    // v8: 가벼운 단어장 전용 조회 — list 를 무겁게 하지 않도록 별도 action · 60초 스크립트 캐시
    //   GET ?action=words → { ok, action:'words', count, words[], serverTime }
    if (action === 'words') {
      return jsonOut_(handleWords_());
    }
    if (action !== 'list') {
      return jsonOut_({ ok: false, error: 'unknown action: ' + action });
    }
    // v8: 15초 스크립트 캐시 — 있으면 시트를 읽지 않고 바로 돌려준다 (serverTime 만 지금 시각으로 새로)
    var cachedList = listCacheGet_();
    if (cachedList) {
      try {
        var cachedObj = JSON.parse(cachedList);
        if (cachedObj && cachedObj.ok === true) {
          cachedObj.serverTime = new Date().toISOString();
          return jsonOut_(cachedObj);
        }
      } catch (cacheErr) {}
    }
    var listConfig = readConfig_();
    var listDeviceUsage = readDeviceUsage_();
    var listPayload = {
      ok: true,
      // v12: records[] 에 0칩 지난 날 자동 정산완료 합성 행 포함(DeviceUsage·Config 기준)
      records: readRecords_(listDeviceUsage, listConfig),
      config: listConfig,
      deviceUsage: listDeviceUsage,
      allowances: readAllowances_(),
      studyLogs: readStudyLogs_(),
      pcUsage: readPcUsage_(),
      schedules: readSchedules_(),
      serverTime: new Date().toISOString()
    };
    listCachePut_(JSON.stringify(listPayload));
    return jsonOut_(listPayload);
  } catch (err) {
    return jsonOut_({ ok: false, error: String(err && err.message ? err.message : err) });
  }
}

/* ───────────────────────────── POST ───────────────────────────── */

/**
 * POST body(JSON):
 *  { action: 'saveDay', date: 'YYYY-MM-DD', records: [{ kid, minutes, paid? }], confirmed?: boolean }
 *      → 그 날짜 5명 일괄 upsert. 목록에 없는 아이의 그 날짜 기록은 삭제. 기존 paid는 유지.
 *        confirmed=true → 태블릿에 공개(확정) / false → 임시 저장 / 생략 → 기존 확정 상태 유지
 *  { action: 'togglePaid', date, kid, paid? }  → paid 지정값(없으면 반전)으로 저장 (아빠 폰)
 *  { action: 'markPaid', date, kid }           → 태블릿용. confirmed=true 인 기록만 paid=true 로 저장
 *  { action: 'deleteRecord', date, kid }
 *  { action: 'saveConfig', config: { freeMin, chipPer30, payoutMode } }
 */
function doPost(e) {
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(15000);

    var body = {};
    try {
      body = JSON.parse((e && e.postData && e.postData.contents) || '{}');
    } catch (parseErr) {
      return jsonOut_({ ok: false, error: 'invalid JSON body' });
    }

    var action = String(body.action || '');

    // 설정만 저장하는 요청은 Records 시트를 만들 필요 없음
    if (action === 'saveConfig') {
      var incoming = body.config || {};
      var cur = readConfig_();
      var next = {
        freeMin: validNum_(incoming.freeMin, cur.freeMin, 0, 1440),
        chipPer30: validNum_(incoming.chipPer30, cur.chipPer30, 0, 100000),
        payoutMode: (incoming.payoutMode === 'exact' || incoming.payoutMode === 'round100') ? incoming.payoutMode : cur.payoutMode
      };
      writeConfig_(next);
      return postOut_(action, { ok: true, action: action, config: next, serverTime: new Date().toISOString() });
    }

    /* ── 「우리집 부모님」 앱 전용 — 새 시트(Allowance · StudyLog · PCUsage) CRUD 와 기존 시트 수정·삭제 ──
       (Records·Config·DeviceUsage 의 기존 동작은 그대로 두고, 새 action 만 여기서 먼저 처리합니다) */
    // v8: postOut_ 는 ok:true 로 성공한 쓰기 action 이면 list 캐시를 즉시 무효화한다.
    if (action === 'saveAllowance') return postOut_(action, saveAllowance_(body));
    if (action === 'deleteAllowance') return postOut_(action, deleteAllowance_(body));
    if (action === 'saveStudyLog') return postOut_(action, saveStudyLog_(body));
    if (action === 'deleteStudyLog') return postOut_(action, deleteStudyLog_(body));
    if (action === 'savePCUsage') return postOut_(action, savePCUsage_(body));
    if (action === 'deletePCUsage') return postOut_(action, deletePCUsage_(body));
    if (action === 'updateDeviceUsage') return postOut_(action, updateDeviceUsage_(body));
    if (action === 'deleteDeviceUsage') return postOut_(action, deleteDeviceUsage_(body));
    if (action === 'updateRecord') return postOut_(action, updateRecord_(body));
    if (action === 'saveSchedule') return postOut_(action, saveSchedule_(body));
    if (action === 'deleteSchedule') return postOut_(action, deleteSchedule_(body));

    // v8: 단어장 Words (saveWord · deleteWord) — 첫 쓰기 때 Words 시트 자동 생성 · words_v1 캐시만 무효화
    if (action === 'saveWord') return postOut_(action, saveWord_(body));
    if (action === 'deleteWord') return postOut_(action, deleteWord_(body));

    // v7: 위치 · 동선 (LocationCurrent · LocationLog) — 기존 시트/동작과 완전히 별개(additive)
    //     (list 응답에 포함되지 않으므로 list 캐시는 건드리지 않는다 — postOut_ 도 무효화 대상 아님)
    if (action === 'saveLocation') return postOut_(action, saveLocation_(body));
    if (action === 'deleteLocationDate') return postOut_(action, deleteLocationDate_(body));
    if (action === 'deleteLocationCurrent') return postOut_(action, deleteLocationCurrent_(body));

    // v10: 키오스크 「핸드폰&태블릿」 결제 → 정산표 Records 자동 반영 (chip-ledger 가 결제 저장 직후 호출)
    if (action === 'kioskSync') return postOut_(action, kioskSync_(body));

    var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);

    if (action === 'saveDay') {
      var date = normDate_(body.date);
      if (!date) return jsonOut_({ ok: false, error: 'date(YYYY-MM-DD) 가 필요합니다.' });
      var cfg = readConfig_();
      var list = body.records || [];
      var hasConfirmFlag = (typeof body.confirmed === 'boolean');
      var paidBefore = {};
      var confirmBefore = {};
      var existing = readRecordRows_(sh);
      for (var i = 0; i < existing.length; i++) {
        if (existing[i].date === date) {
          paidBefore[existing[i].kid] = existing[i].paid;
          confirmBefore[existing[i].kid] = existing[i].confirmed;
        }
      }

      var keep = {};
      for (var a = 0; a < list.length; a++) {
        var item = list[a];
        var kid = String(item.kid || '').trim();
        if (KIDS.indexOf(kid) < 0) continue;
        var minutes = Math.max(0, Math.round(Number(item.minutes) || 0));
        if (minutes <= 0) continue;
        var c = calcChips_(minutes, cfg);
        var paid = (paidBefore[kid] !== undefined) ? (paidBefore[kid] === true) : (item.paid === true);
        var confirmed;
        if (hasConfirmFlag) confirmed = (body.confirmed === true);
        else if (confirmBefore[kid] !== undefined) confirmed = (confirmBefore[kid] === true);
        else confirmed = (item.confirmed === true);
        upsertRecord_(sh, {
          date: date, kid: kid, minutes: minutes,
          overMin: c.overMin, exactChips: c.exactChips, payoutChips: c.payoutChips,
          paid: paid, updatedAt: new Date().toISOString(), confirmed: confirmed
        });
        keep[kid] = true;
      }

      // 이 날짜에서 빠진 아이(0분으로 지운 경우)는 행 삭제
      var rows = readRecordRows_(sh);
      var toDelete = [];
      for (var r = 0; r < rows.length; r++) {
        if (rows[r].date === date && !keep[rows[r].kid]) toDelete.push(rows[r].rowIndex);
      }
      deleteRows_(sh, toDelete);

      return postOut_(action, { ok: true, action: action, date: date, confirmed: hasConfirmFlag ? (body.confirmed === true) : null, records: readRecordsForDate_(sh, date), serverTime: new Date().toISOString() });
    }

    if (action === 'saveDeviceUsage') {
      // 안드로이드 앱 「핸드폰 사용시간」 전용 — 기기(폰/태블릿)별 실제 앱 사용시간을
      // 별도 시트(DeviceUsage)에 (날짜·아이·기기) 1행으로 upsert.
      // ※ Records(정산표)는 절대 건드리지 않습니다. 기존 saveDay 와 완전히 별개예요.
      //    GET ?action=list 응답의 deviceUsage 로도 같이 읽힙니다(아래 readDeviceUsage_).
      var dd = normDate_(body.date);
      var dk = String(body.kid || '').trim();
      var dv = String(body.device || '').trim();
      if (!dd || !dk) return jsonOut_({ ok: false, error: 'date, kid 가 필요합니다.' });
      if (KIDS.indexOf(dk) < 0) return jsonOut_({ ok: false, error: 'unknown kid: ' + dk });
      if (DEVICE_TYPES.indexOf(dv) < 0) dv = '폰';
      var rawMin = Math.max(0, Math.round(Number(body.minutes) || 0));   // v9: 기기가 보낸 원본 분
      var dsh = getSheet_(SHEET_DEVICE, DEVICE_HEADERS);
      ensureDeviceHeaders_(dsh);
      dsh.getRange(1, 1, Math.max(dsh.getMaxRows(), 1000), 1).setNumberFormat('@');
      var hitDev = findDeviceUsageRow_(dsh, dd, dk, dv);
      // v9: 부모님이 수정해 둔 보정값(manualOffset)을 유지한다.
      //   기존 행의 manualOffset 이 숫자면 그것, 비어 있으면 0(예전 행은 현재 minutes=raw·offset 0 으로 취급).
      //   표시용 minutes = max(0, 기기 원본 + manualOffset) → 부모님 수정값이 기기 전송에 덮어써지지 않는다.
      var prevOffset = (hitDev.rowIndex > 0 && typeof hitDev.manualOffset === 'number' && isFinite(hitDev.manualOffset))
        ? Math.round(hitDev.manualOffset) : 0;
      // v6: apps/timeline 이 함께 오면 정리해서 저장, 오지 않으면(구버전 앱) 기존 값 유지
      var hasApps = Object.prototype.toString.call(body.apps) === '[object Array]';
      var hasTimeline = Object.prototype.toString.call(body.timeline) === '[object Array]';
      var prevAppsJson = hitDev.rowIndex > 0 ? String(hitDev.appsJson || '') : '';
      var prevTimelineJson = hitDev.rowIndex > 0 ? String(hitDev.timelineJson || '') : '';
      var prevAppsArr = parseJsonArray_(prevAppsJson);
      var prevTimelineArr = parseJsonArray_(prevTimelineJson);
      // v13: 저장돼 있던 앱/타임라인에 아직 Android 시스템이 남아 있는지(첫 필터 적용 여부)
      var prevAppsF = filterExcludedApps_(prevAppsArr);
      var prevTimelineF = filterExcludedTimeline_(prevTimelineArr);
      var prevHadExcluded = (prevAppsF.list.length !== prevAppsArr.length) || (prevTimelineF.list.length !== prevTimelineArr.length);
      var appsJson, timelineJson, filteredRaw, offsetOut;
      if (hasApps || hasTimeline) {
        // v13: Android 시스템(OS 팝업) 가짜 사용시간을 서버에서 제외 —
        //   appsJson·timelineJson 에서 Android 시스템 항목을 지우고 그 초(exclSec)만큼 rawMinutes 에서 뺀다(최소 0).
        //   · v9 공식 유지: minutes = max(0, rawMinutes + manualOffset) → 수동 보정이 없는 날은 필터된 원본이 그대로 minutes.
        //   · 부모님이 이미 수동 보정한 행(manualOffset !== 0)은 기존 표시 분이 흔들리지 않도록,
        //     저장돼 있던 앱/타임라인에 아직 Android 시스템이 남아 있는 첫 필터 적용 때만 보정값에 제외 분을 더해 상쇄한다.
        var exclSec = excludedSystemSec_(hasApps ? body.apps : null, hasTimeline ? body.timeline : null);
        var exclMin = Math.round(exclSec / 60);
        filteredRaw = Math.max(0, rawMin - exclMin);
        offsetOut = (prevOffset !== 0 && prevHadExcluded) ? (prevOffset + exclMin) : prevOffset;
        appsJson = hasApps
          ? encodeDeviceApps_(body.apps)
          : (hitDev.rowIndex > 0 && prevAppsF.list.length !== prevAppsArr.length ? encodeDeviceApps_(prevAppsArr) : prevAppsJson);
        timelineJson = hasTimeline
          ? encodeDeviceTimeline_(body.timeline)
          : (hitDev.rowIndex > 0 && prevTimelineF.list.length !== prevTimelineArr.length ? encodeDeviceTimeline_(prevTimelineArr) : prevTimelineJson);
      } else {
        // 구버전 앱(apps·timeline 없이 minutes 만) — 저장돼 있던 앱/타임라인은 그대로 두고 v9 공식 그대로.
        //   (Android 시스템이 남아 있는 행의 표시 분 차감은 list 응답의 publicDeviceUsage_ 가 맡는다)
        filteredRaw = rawMin;
        offsetOut = prevOffset;
        appsJson = prevAppsJson;
        timelineJson = prevTimelineJson;
      }
      var dmin = Math.max(0, filteredRaw + offsetOut);
      var rec = upsertDeviceUsage_(dsh, {
        date: dd, kid: dk, device: dv, minutes: dmin,
        deviceId: String(body.deviceId || '').slice(0, 64),
        model: String(body.model || '').slice(0, 64),
        appVersion: String(body.appVersion || '').slice(0, 24),
        updatedAt: new Date().toISOString(),
        appsJson: appsJson,
        timelineJson: timelineJson,
        rawMinutes: filteredRaw,
        manualOffset: offsetOut
      });
      var outRec = publicDeviceUsage_(rec);
      outRec.deviceId = rec.deviceId;
      outRec.model = rec.model;
      outRec.appVersion = rec.appVersion;
      return postOut_(action, { ok: true, action: action, record: outRec, serverTime: new Date().toISOString() });
    }

    if (action === 'togglePaid') {
      var d2 = normDate_(body.date);
      var kid2 = String(body.kid || '').trim();
      if (!d2 || !kid2) return jsonOut_({ ok: false, error: 'date, kid 가 필요합니다.' });
      var hit = findRecordRow_(sh, d2, kid2);
      if (hit.rowIndex < 0) return jsonOut_({ ok: false, error: 'record not found' });
      var newPaid = (typeof body.paid === 'boolean') ? body.paid : !hit.paid;
      sh.getRange(hit.rowIndex, 7).setValue(newPaid);
      sh.getRange(hit.rowIndex, 8).setValue(new Date().toISOString());
      return postOut_(action, { ok: true, action: action, record: readRecordAtRow_(sh, hit.rowIndex), serverTime: new Date().toISOString() });
    }

    if (action === 'markPaid') {
      // 태블릿(아이들 확인 전용)에서 '칩 내고 정산완료'를 눌렀을 때:
      // 아빠가 확정(confirmed=true)한 기록만 정산완료로 바꿀 수 있어요.
      var d4 = normDate_(body.date);
      var kid4 = String(body.kid || '').trim();
      if (!d4 || !kid4) return jsonOut_({ ok: false, error: 'date, kid 가 필요합니다.' });
      var hit4 = findRecordRow_(sh, d4, kid4);
      if (hit4.rowIndex < 0) return jsonOut_({ ok: false, error: 'record not found' });
      if (!hit4.confirmed) return jsonOut_({ ok: false, error: 'not confirmed' });
      if (!hit4.paid) {
        sh.getRange(hit4.rowIndex, 7).setValue(true);
        sh.getRange(hit4.rowIndex, 8).setValue(new Date().toISOString());
      }
      return postOut_(action, { ok: true, action: action, record: readRecordAtRow_(sh, hit4.rowIndex), serverTime: new Date().toISOString() });
    }

    if (action === 'deleteRecord') {
      var d3 = normDate_(body.date);
      var kid3 = String(body.kid || '').trim();
      if (!d3 || !kid3) return jsonOut_({ ok: false, error: 'date, kid 가 필요합니다.' });
      var rows3 = readRecordRows_(sh);
      var del = [];
      for (var k = 0; k < rows3.length; k++) {
        if (rows3[k].date === d3 && rows3[k].kid === kid3) del.push(rows3[k].rowIndex);
      }
      deleteRows_(sh, del);
      return postOut_(action, { ok: true, action: action, deleted: del.length, serverTime: new Date().toISOString() });
    }

    return jsonOut_({ ok: false, error: 'unknown action: ' + action });
  } catch (err) {
    return jsonOut_({ ok: false, error: String(err && err.message ? err.message : err) });
  } finally {
    try { lock.releaseLock(); } catch (ignore) {}
  }
}

/* ─────────────────────────── 계산 규칙 ─────────────────────────── */

/** 180분 무료 → 초과분 × 500/30 정확칩 → 100칩 단위 반올림 실지급칩 (exact 모드면 정확값 그대로) */
function calcChips_(totalMin, cfg) {
  var freeMin = Number(cfg.freeMin) || 0;
  var chipPer30 = (cfg.chipPer30 === 0 || cfg.chipPer30) ? Number(cfg.chipPer30) : 500;
  var overMin = Math.max(0, totalMin - freeMin);
  var exactChips = Math.round(overMin * chipPer30 / 30);
  var payoutChips = 0;
  if (overMin > 0) {
    payoutChips = cfg.payoutMode === 'exact' ? exactChips : Math.round(exactChips / 100) * 100;
  }
  return { overMin: overMin, exactChips: exactChips, payoutChips: payoutChips };
}

function validNum_(v, fallback, min, max) {
  var n = Number(v);
  if (v === undefined || v === null || v === '' || !isFinite(n)) return fallback;
  n = Math.round(n);
  if (n < min) return fallback;
  if (n > max) return max;
  return n;
}

/* ─────────────────────────── 시트 읽기/쓰기 ─────────────────────────── */

function jsonOut_(obj) {
  return ContentService
    .createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}

/** 날짜 문자열(YYYY-MM-DD) 정규화. Date 객체가 들어와도 문자열로 바꿔요. */
function normDate_(v) {
  if (v === undefined || v === null) return '';
  if (Object.prototype.toString.call(v) === '[object Date]') {
    return Utilities.formatDate(v, Session.getScriptTimeZone(), 'yyyy-MM-dd');
  }
  var s = String(v).trim();
  var m = s.match(/^(\d{4})[-./](\d{1,2})[-./](\d{1,2})/);
  if (!m) return '';
  return m[1] + '-' + ('0' + m[2]).slice(-2) + '-' + ('0' + m[3]).slice(-2);
}

/** 셀의 불리언 값 해석 (true/'true'/TRUE → true, 빈칸·그 외 → false) */
function parseBool_(x) {
  return x === true || String(x === undefined || x === null ? '' : x).trim().toLowerCase() === 'true';
}

/** 예전 8열(date~updatedAt) 시트에 confirmed 헤더(9열)를, v10 이전 9열 시트에 kioskPaid·shortage·kioskAt 헤더(10~12열)를 자동으로 덧붙입니다. */
function ensureRecordHeaders_(sh) {
  var have = sh.getRange(1, 1, 1, REC_HEADERS.length).getValues()[0];
  for (var i = 0; i < LEGACY_REC_HEADER_COUNT; i++) {
    if (String(have[i] === undefined || have[i] === null ? '' : have[i]).trim() !== REC_HEADERS[i]) return;
  }
  if (String(have[8] === undefined || have[8] === null ? '' : have[8]).trim() !== REC_HEADERS[8]) {
    sh.getRange(1, 9).setValue(REC_HEADERS[8]).setFontWeight('bold');
  }
  // v10: 기존 1~9열은 그대로 두고 10~12열 헤더만 덧붙인다
  for (var c = REC_KIOSK_HEADER_COUNT; c < REC_HEADERS.length; c++) {
    var cur = String(have[c] === undefined || have[c] === null ? '' : have[c]).trim();
    if (cur !== REC_HEADERS[c]) sh.getRange(1, c + 1).setValue(REC_HEADERS[c]).setFontWeight('bold');
  }
}

function getSheet_(name, headers) {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var sh = ss.getSheetByName(name);
  if (!sh) sh = ss.insertSheet(name);

  if (sh.getLastRow() === 0) {
    sh.getRange(1, 1, 1, headers.length).setValues([headers]).setFontWeight('bold');
    sh.setFrozenRows(1);
  } else {
    var first = String(sh.getRange(1, 1).getValue()).trim();
    if (first !== headers[0]) {
      sh.insertRowBefore(1);
      sh.getRange(1, 1, 1, headers.length).setValues([headers]).setFontWeight('bold');
      sh.setFrozenRows(1);
    }
  }

  if (name === SHEET_RECORDS) {
    // ★ 예전 시트 호환 — confirmed 열이 없으면 9열에 추가
    ensureRecordHeaders_(sh);
    // ★ 날짜 셀 자동 Date 변환 버그 차단 — 날짜 열 전체를 문자열(@) 서식으로 고정
    var maxRows = Math.max(sh.getMaxRows(), 1000);
    sh.getRange(1, 1, maxRows, 1).setNumberFormat('@');
  }
  return sh;
}

function readRecordAtRow_(sh, rowIndex) {
  var v = sh.getRange(rowIndex, 1, 1, REC_HEADERS.length).getValues()[0];
  return rowToRecord_(v, rowIndex);
}

function rowToRecord_(v, rowIndex) {
  return {
    rowIndex: rowIndex,
    date: normDate_(v[0]),
    kid: String(v[1] || '').trim(),
    minutes: Number(v[2]) || 0,
    overMin: Number(v[3]) || 0,
    exactChips: Number(v[4]) || 0,
    payoutChips: Number(v[5]) || 0,
    paid: parseBool_(v[6]),
    updatedAt: v[7] instanceof Date ? v[7].toISOString() : String(v[7] || ''),
    confirmed: parseBool_(v[8]),
    // v10: 키오스크 자동 연동 정보 — 예전 9열 시트의 빈 칸은 0 · '' 로 읽힌다
    kioskPaid: Number(v[9]) || 0,
    shortage: Number(v[10]) || 0,
    kioskAt: isDateCell_(v[11]) ? new Date(v[11].getTime()).toISOString() : String(v[11] === undefined || v[11] === null ? '' : v[11])
  };
}

function readRecordRows_(sh) {
  var last = sh.getLastRow();
  var out = [];
  if (last < 2) return out;
  var vals = sh.getRange(2, 1, last - 1, REC_HEADERS.length).getValues();
  for (var i = 0; i < vals.length; i++) {
    var rec = rowToRecord_(vals[i], i + 2);
    if (!rec.date || !rec.kid) continue;
    out.push(rec);
  }
  return out;
}

function publicRecord_(r) {
  return {
    date: r.date, kid: r.kid, minutes: r.minutes, overMin: r.overMin,
    exactChips: r.exactChips, payoutChips: r.payoutChips, paid: r.paid,
    confirmed: r.confirmed, updatedAt: r.updatedAt,
    // v10: 키오스크 「핸드폰&태블릿」 결제 자동 연동(부분 납부면 shortage > 0) — 예전 앱들은 모르는 키라 그대로 무시
    kioskPaid: Number(r.kioskPaid) || 0, shortage: Number(r.shortage) || 0, kioskAt: r.kioskAt || ''
  };
}

function readRecords_(deviceUsage, cfg) {
  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var rows = readRecordRows_(sh);
  var out = [];
  var have = {};
  for (var i = 0; i < rows.length; i++) {
    out.push(publicRecord_(rows[i]));
    have[rows[i].date + '|' + rows[i].kid] = true;
  }
  // v12: 지난 날(오늘 KST 이전) 0칩 자동 정산완료 — Records 에 행이 없는 아이만 합성 행으로 덧붙인다
  if (deviceUsage === undefined) deviceUsage = readDeviceUsage_();
  if (cfg === undefined) cfg = readConfig_();
  var auto = autoZeroPaidRecords_(have, deviceUsage, cfg);
  for (var j = 0; j < auto.length; j++) out.push(auto[j]);
  return out;
}

/** 오늘 날짜(KST, YYYY-MM-DD) */
function todayKst_() {
  return Utilities.formatDate(new Date(), TZ_KST, 'yyyy-MM-dd');
}

/**
 * v12: 0칩 지난 날 자동 정산완료 합성 행.
 *  - date < 오늘(KST) · Records 에 (date, kid) 행이 없음 · DeviceUsage 폰+태블릿 합산 분의 payoutChips === 0 →
 *    { date, kid, minutes, overMin, exactChips, payoutChips:0, paid:true, confirmed:true, updatedAt, kioskPaid:0, shortage:0, kioskAt:'', autoZeroPaid:true }
 *  - 오늘·미래는 절대 포함하지 않는다. 기존 Records 행이 있는 (date, kid) 는 existingKeys 로 제외한다.
 *  - 시트에는 쓰지 않는다(읽기 전용).
 */
function autoZeroPaidRecords_(existingKeys, deviceUsage, cfg) {
  var out = [];
  if (!deviceUsage || !deviceUsage.length) return out;
  var today = todayKst_();
  var agg = {};
  for (var i = 0; i < deviceUsage.length; i++) {
    var u = deviceUsage[i] || {};
    var d = normDate_(u.date);
    var k = String(u.kid || '').trim();
    if (!d || !k || KIDS.indexOf(k) < 0) continue;
    if (!(d < today)) continue;               // 오늘·미래는 제외 (아직 사용 중일 수 있음)
    var key = d + '|' + k;
    if (existingKeys && existingKeys[key]) continue;   // 기존 Records 행은 손대지 않는다
    if (!agg[key]) agg[key] = { date: d, kid: k, minutes: 0, updatedAt: '' };
    agg[key].minutes += Math.max(0, Math.round(Number(u.minutes) || 0));
    var at = String(u.updatedAt || '');
    if (at && at > agg[key].updatedAt) agg[key].updatedAt = at;
  }
  var keys = Object.keys(agg).sort();
  for (var j = 0; j < keys.length; j++) {
    var a = agg[keys[j]];
    var c = calcChips_(a.minutes, cfg || DEFAULT_CONFIG);
    if (c.payoutChips !== 0) continue;
    out.push({
      date: a.date, kid: a.kid, minutes: a.minutes,
      overMin: c.overMin, exactChips: c.exactChips, payoutChips: 0,
      paid: true, confirmed: true, updatedAt: a.updatedAt,
      kioskPaid: 0, shortage: 0, kioskAt: '',
      autoZeroPaid: true
    });
  }
  return out;
}

function readRecordsForDate_(sh, date) {
  var rows = readRecordRows_(sh);
  var out = [];
  for (var i = 0; i < rows.length; i++) {
    if (rows[i].date === date) out.push(publicRecord_(rows[i]));
  }
  return out;
}

function findRecordRow_(sh, date, kid) {
  var rows = readRecordRows_(sh);
  for (var i = 0; i < rows.length; i++) {
    if (rows[i].date === date && rows[i].kid === kid) return rows[i];
  }
  return { rowIndex: -1, paid: false, confirmed: false };
}

/** (date, kid) 행이 있으면 덮어쓰고, 없으면 마지막 줄 아래에 추가 */
function upsertRecord_(sh, rec) {
  var hit = findRecordRow_(sh, rec.date, rec.kid);
  var has = hit.rowIndex > 0;
  var row = has ? hit.rowIndex : sh.getLastRow() + 1;
  // v10: kiosk* 값이 안 넘어온 저장(saveDay · updateRecord · togglePaid 등)은 기존 10~12열 값을 그대로 보존한다
  var kioskPaid = (rec.kioskPaid === undefined || rec.kioskPaid === null)
    ? (has ? (Number(hit.kioskPaid) || 0) : 0)
    : Math.max(0, Math.round(Number(rec.kioskPaid) || 0));
  var shortage = (rec.shortage === undefined || rec.shortage === null)
    ? (has ? (Number(hit.shortage) || 0) : 0)
    : Math.max(0, Math.round(Number(rec.shortage) || 0));
  var kioskAt = (rec.kioskAt === undefined || rec.kioskAt === null)
    ? (has ? String(hit.kioskAt || '') : '')
    : String(rec.kioskAt || '');
  var vals = [rec.date, rec.kid, rec.minutes, rec.overMin, rec.exactChips, rec.payoutChips, rec.paid, rec.updatedAt, rec.confirmed, kioskPaid, shortage, kioskAt];
  // 날짜 셀만 문자열(@) 서식으로 고정하고 나머지 열은 원래 타입(숫자·불리언) 그대로 저장 (kioskAt 도 ISO 글자 그대로)
  sh.getRange(row, 1).setNumberFormat('@').setValue(String(rec.date));
  sh.getRange(row, 12).setNumberFormat('@');
  sh.getRange(row, 2, 1, REC_HEADERS.length - 1).setValues([vals.slice(1)]);
}

/** 아래 행부터 지워야 인덱스가 밀리지 않아요. */
function deleteRows_(sh, rowIndexes) {
  var sorted = rowIndexes.slice().sort(function (a, b) { return b - a; });
  for (var i = 0; i < sorted.length; i++) {
    if (sorted[i] > 1) sh.deleteRow(sorted[i]);
  }
}

function readConfig_() {
  var cfg = {
    freeMin: DEFAULT_CONFIG.freeMin,
    chipPer30: DEFAULT_CONFIG.chipPer30,
    payoutMode: DEFAULT_CONFIG.payoutMode
  };
  var sh = getSheet_(SHEET_CONFIG, CONFIG_HEADERS);
  var last = sh.getLastRow();
  if (last < 2) return cfg;
  var vals = sh.getRange(2, 1, last - 1, 2).getValues();
  for (var i = 0; i < vals.length; i++) {
    var key = String(vals[i][0] || '').trim();
    var val = vals[i][1];
    if (!key) continue;
    if (key === 'freeMin') { var f = Number(val); if (isFinite(f) && f >= 0) cfg.freeMin = Math.round(f); }
    if (key === 'chipPer30') { var c = Number(val); if (isFinite(c) && c >= 0) cfg.chipPer30 = Math.round(c); }
    if (key === 'payoutMode' && (val === 'exact' || val === 'round100')) cfg.payoutMode = val;
  }
  return cfg;
}

function writeConfig_(cfg) {
  var sh = getSheet_(SHEET_CONFIG, CONFIG_HEADERS);
  var pairs = [['freeMin', cfg.freeMin], ['chipPer30', cfg.chipPer30], ['payoutMode', cfg.payoutMode]];
  for (var i = 0; i < pairs.length; i++) {
    var found = -1;
    var last = sh.getLastRow();
    if (last >= 2) {
      var keys = sh.getRange(2, 1, last - 1, 1).getValues();
      for (var j = 0; j < keys.length; j++) {
        if (String(keys[j][0] || '').trim() === pairs[i][0]) { found = j + 2; break; }
      }
    }
    if (found > 0) {
      sh.getRange(found, 2).setValue(pairs[i][1]);
    } else {
      sh.getRange(sh.getLastRow() + 1, 1, 1, 2).setValues([[pairs[i][0], pairs[i][1]]]);
    }
  }
}

/* ─────────────────── 안드로이드 앱 기기별 사용시간 (DeviceUsage · v6: appsJson/timelineJson) ─────────────────── */

function deviceUsageRowToRecord_(v, rowIndex) {
  return {
    rowIndex: rowIndex,
    date: normDate_(v[0]),
    kid: String(v[1] || '').trim(),
    device: String(v[2] || '').trim(),
    minutes: Number(v[3]) || 0,
    deviceId: String(v[4] || ''),
    model: String(v[5] || ''),
    appVersion: String(v[6] || ''),
    updatedAt: v[7] instanceof Date ? v[7].toISOString() : String(v[7] || ''),
    appsJson: String(v[8] === undefined || v[8] === null ? '' : v[8]),
    timelineJson: String(v[9] === undefined || v[9] === null ? '' : v[9]),
    rawMinutes: parseOptionalNum_(v[10]),      // v9: 빈칸 → null (숫자면 그 값)
    manualOffset: parseOptionalNum_(v[11])     // v9: 빈칸 → null (숫자면 그 값, 음수 가능)
  };
}

/** v9 — 셀 값이 숫자(또는 숫자 문자열)면 Number, 빈칸·해석 불가 → null */
function parseOptionalNum_(v) {
  if (v === undefined || v === null) return null;
  if (typeof v === 'number') return isFinite(v) ? v : null;
  var s = String(v).trim();
  if (!s) return null;
  var n = Number(s);
  return isFinite(n) ? n : null;
}

/** DeviceUsage 시트에서 읽을 수 있는 열 개수 (예전 8열 시트·10열 시트 모두 안전) */
function deviceReadCols_(sh) {
  return Math.min(DEVICE_HEADERS.length, Math.max(DEVICE_LEGACY_HEADER_COUNT, sh.getMaxColumns()));
}

/**
 * v6 — 예전 8열(date~updatedAt) DeviceUsage 시트에 appsJson(9열)·timelineJson(10열) 헤더를
 * 자동으로 덧붙이고, 두 열을 문자열(@) 서식으로 고정합니다. 기존 행·값은 그대로 둡니다.
 */
function ensureDeviceHeaders_(sh) {
  if (sh.getMaxColumns() < DEVICE_HEADERS.length) {
    sh.insertColumnsAfter(sh.getMaxColumns(), DEVICE_HEADERS.length - sh.getMaxColumns());
  }
  var have = sh.getRange(1, 1, 1, DEVICE_HEADERS.length).getValues()[0];
  for (var i = 0; i < DEVICE_LEGACY_HEADER_COUNT; i++) {
    if (String(have[i] === undefined || have[i] === null ? '' : have[i]).trim() !== DEVICE_HEADERS[i]) return;
  }
  for (var k = DEVICE_LEGACY_HEADER_COUNT; k < DEVICE_HEADERS.length; k++) {
    if (String(have[k] === undefined || have[k] === null ? '' : have[k]).trim() !== DEVICE_HEADERS[k]) {
      sh.getRange(1, k + 1).setValue(DEVICE_HEADERS[k]).setFontWeight('bold');
    }
  }
  var maxRows = Math.max(sh.getMaxRows(), 1000);
  // 9~10열(appsJson·timelineJson)은 문자열(@), 11~12열(v9 rawMinutes·manualOffset)은 숫자(0) 서식
  sh.getRange(1, DEVICE_LEGACY_HEADER_COUNT + 1, maxRows, DEVICE_BASE_HEADER_COUNT - DEVICE_LEGACY_HEADER_COUNT)
    .setNumberFormat('@');
  if (DEVICE_HEADERS.length > DEVICE_BASE_HEADER_COUNT) {
    sh.getRange(1, DEVICE_BASE_HEADER_COUNT + 1, maxRows, DEVICE_HEADERS.length - DEVICE_BASE_HEADER_COUNT)
      .setNumberFormat('0');
  }
}

/** 셀 값(JSON 문자열)을 배열로 안전하게 — 비어 있거나 배열이 아니면 [] */
function parseJsonArray_(v) {
  if (v === undefined || v === null) return [];
  var s = String(v).trim();
  if (!s || s.charAt(0) !== '[') return [];
  try {
    var x = JSON.parse(s);
    return Object.prototype.toString.call(x) === '[object Array]' ? x : [];
  } catch (e) {
    return [];
  }
}

/** true/'true'/1/'y' → true */
function boolish_(v) {
  if (v === true) return true;
  if (v === false || v === undefined || v === null) return false;
  var s = String(v).trim().toLowerCase();
  return s === 'true' || s === '1' || s === 'y' || s === 'yes';
}

/** 앱 이름 정리 — 제어문자·줄바꿈 제거, 공백 정리, 최대 60자 */
function cleanAppName_(v, maxLen) {
  var s = String(v === undefined || v === null ? '' : v)
    .replace(/[\u0000-\u001F\u007F]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return s.slice(0, maxLen || 60);
}

/* ── v13: Android 시스템 자동 제외 필터 ── */

/** 비교용 앱 이름 키(trim + 소문자) */
function appKey_(v) {
  return String(v === undefined || v === null ? '' : v).trim().toLowerCase();
}

/**
 * v13 — 제외 대상(Android 시스템)인가?
 *  앱 이름이 정확히 'Android 시스템' · 'Android System'(대소문자 무시 · trim 후) 이거나 패키지명(pkg)이 'android' 이면 true.
 *  '시스템 자녀 보호 기능' · '자녀 보호 기능' · '보안 위험 자동 차단' · '소프트웨어 업데이트' 등은 false.
 */
function isExcludedSystemApp_(v) {
  var name = '', pkg = '';
  if (v && typeof v === 'object') { name = v.app; pkg = v.pkg; }
  else { name = v; }
  if (EXCLUDED_SYSTEM_APP_PKGS.indexOf(appKey_(pkg)) >= 0) return true;
  return EXCLUDED_SYSTEM_APP_NAMES.indexOf(appKey_(name)) >= 0;
}

/** v13 — apps 배열에서 제외 대상 항목을 뺀 목록과, 제외된 초 합계 */
function filterExcludedApps_(arr) {
  var list = (Object.prototype.toString.call(arr) === '[object Array]') ? arr : [];
  var kept = [], sec = 0;
  for (var i = 0; i < list.length; i++) {
    var it = list[i];
    if (it && typeof it === 'object' && isExcludedSystemApp_(it)) {
      sec += Math.max(0, Math.round(Number(it.sec) || 0));
      continue;
    }
    kept.push(it);
  }
  return { list: kept, sec: sec };
}

/** v13 — timeline 세션 배열에서 제외 대상 항목을 뺀 목록과, 제외된 초 합계 */
function filterExcludedTimeline_(arr) {
  var list = (Object.prototype.toString.call(arr) === '[object Array]') ? arr : [];
  var kept = [], sec = 0;
  for (var i = 0; i < list.length; i++) {
    var it = list[i];
    if (it && typeof it === 'object' && isExcludedSystemApp_(it)) {
      sec += Math.max(0, Math.round(Number(it.sec) || 0));
      continue;
    }
    kept.push(it);
  }
  return { list: kept, sec: sec };
}

/**
 * v13 — apps 와 timeline 각각의 제외 초 중 큰 값(둘은 같은 시간을 다르게 묶은 것 · 이중 계산 방지).
 *  배열이 아니거나 없으면(null/undefined) 그쪽은 0 으로 본다.
 */
function excludedSystemSec_(apps, timeline) {
  var a = 0, t = 0;
  if (Object.prototype.toString.call(apps) === '[object Array]') a = filterExcludedApps_(apps).sec;
  if (Object.prototype.toString.call(timeline) === '[object Array]') t = filterExcludedTimeline_(timeline).sec;
  return Math.max(a, t);
}

/**
 * v6 — 앱별 합계 배열 정리.
 *  입력: [{ app, sec, inst, del }] (문자열 불리언도 허용)
 *  - 이름이 같으면 합산(초 합, inst/del 은 OR)
 *  - 합계 시간(sec) 내림차순, 같으면 이름순 · 최대 DEVICE_APPS_MAX(40)개
 */
function sanitizeDeviceApps_(arr) {
  var list = filterExcludedApps_(arr).list;   // v13: Android 시스템 항목은 저장하지 않는다
  var merged = {};
  var order = [];
  for (var i = 0; i < list.length; i++) {
    var it = list[i];
    if (!it || typeof it !== 'object') continue;
    var name = cleanAppName_(it.app, 60);
    if (!name) continue;
    var sec = Math.round(Number(it.sec) || 0);
    if (!(sec > 0)) continue;
    var slot = merged[name];
    if (!slot) {
      slot = { app: name, sec: 0, inst: false, del: false };
      merged[name] = slot;
      order.push(name);
    }
    slot.sec = Math.min(DEVICE_MAX_SEC, slot.sec + sec);
    if (boolish_(it.inst)) slot.inst = true;
    if (boolish_(it.del)) slot.del = true;
  }
  var out = [];
  for (var k = 0; k < order.length; k++) out.push(merged[order[k]]);
  out.sort(function (a, b) {
    if (b.sec !== a.sec) return b.sec - a.sec;
    return a.app < b.app ? -1 : (a.app > b.app ? 1 : 0);
  });
  return out.slice(0, DEVICE_APPS_MAX);
}

/** "9:05" · "09:05" → "09:05", 해석 불가 → '' */
function normHhmm_(v) {
  var s = String(v === undefined || v === null ? '' : v).trim();
  var m = s.match(/^(\d{1,2}):(\d{2})$/);
  if (!m) return '';
  var h = Number(m[1]);
  var mi = Number(m[2]);
  if (h < 0 || h > 23 || mi < 0 || mi > 59) return '';
  return ('0' + h).slice(-2) + ':' + ('0' + mi).slice(-2);
}

/**
 * v6 — 타임라인 세션 배열 정리.
 *  입력: [{ s:"HH:mm", e:"HH:mm", app, sec }]
 *  - 시각(HH:mm)·앱 이름·초가 올바른 항목만 남기고 시작 시각 오름차순 정렬
 *  - 최대 DEVICE_TIMELINE_MAX(80)개가 넘으면 최근(늦은) 80개를 남김
 */
function sanitizeDeviceTimeline_(arr) {
  var list = filterExcludedTimeline_(arr).list;   // v13: Android 시스템 세션은 저장하지 않는다
  var out = [];
  for (var i = 0; i < list.length; i++) {
    var it = list[i];
    if (!it || typeof it !== 'object') continue;
    var app = cleanAppName_(it.app, 60);
    if (!app) continue;
    var s = normHhmm_(it.s);
    var e = normHhmm_(it.e);
    if (!s || !e) continue;
    var sec = Math.round(Number(it.sec) || 0);
    if (!(sec > 0)) continue;
    out.push({ s: s, e: e, app: app, sec: Math.min(DEVICE_MAX_SEC, sec) });
  }
  out.sort(function (a, b) {
    if (a.s !== b.s) return a.s < b.s ? -1 : 1;
    if (a.e !== b.e) return a.e < b.e ? -1 : 1;
    return a.app < b.app ? -1 : (a.app > b.app ? 1 : 0);
  });
  if (out.length > DEVICE_TIMELINE_MAX) out = out.slice(out.length - DEVICE_TIMELINE_MAX);
  return out;
}

/** JSON 문자열이 maxChars 를 넘지 않도록 끝(또는 앞)에서 항목을 덜어 내며 직렬화 */
function encodeLimitedJson_(list, dropFromFront, maxChars) {
  var arr = list.slice();
  while (arr.length > 0) {
    var json = JSON.stringify(arr);
    if (json.length <= maxChars) return json;
    if (dropFromFront) arr.shift(); else arr.pop();
  }
  return '[]';
}

/** v6 — apps 입력 → 정리 후 셀에 넣을 JSON 문자열(최대 40개·45,000자) */
function encodeDeviceApps_(arr) {
  return encodeLimitedJson_(sanitizeDeviceApps_(arr), false, DEVICE_CELL_MAX_CHARS);
}

/** v6 — timeline 입력 → 정리 후 셀에 넣을 JSON 문자열(최대 80개·45,000자) */
function encodeDeviceTimeline_(arr) {
  return encodeLimitedJson_(sanitizeDeviceTimeline_(arr), true, DEVICE_CELL_MAX_CHARS);
}

/** list 응답용 DeviceUsage 항목 — apps·timeline 배열 포함 (v13: Android 시스템 자동 제외) */
function publicDeviceUsage_(r) {
  var off = (typeof r.manualOffset === 'number' && isFinite(r.manualOffset)) ? Math.round(r.manualOffset) : 0;
  var appsAll = parseJsonArray_(r.appsJson);
  var timelineAll = parseJsonArray_(r.timelineJson);
  var appsF = filterExcludedApps_(appsAll);
  var timelineF = filterExcludedTimeline_(timelineAll);
  var exclSec = Math.max(appsF.sec, timelineF.sec);
  var minutes = Math.max(0, Math.round(Number(r.minutes) || 0));
  // v13: 저장된 앱/타임라인에 Android 시스템이 있어 제외된 경우에만 그 분만큼 차감(최소 0).
  //   · v13 이후 저장된 행은 이미 제외된 값이라 exclSec 0 → 그대로.
  //   · 부모님이 수동 보정한 행(manualOffset !== 0)은 보정값을 보호하기 위해 차감하지 않는다.
  if (exclSec > 0 && off === 0) minutes = Math.max(0, minutes - Math.round(exclSec / 60));
  return {
    date: r.date,
    kid: r.kid,
    device: (r.device === '태블릿') ? '태블릿' : '폰',
    minutes: minutes,
    updatedAt: r.updatedAt,
    apps: appsF.list,
    timeline: timelineF.list
  };
}

/**
 * list 응답용 — 기기별 자동 수신(DeviceUsage) 기록을 시트 맨 아래(최근) 400행까지 돌려줍니다.
 *  [{ date, kid, device, minutes, updatedAt, apps:[{app,sec,inst,del}], timeline:[{s,e,app,sec}] }]
 *  ※ 읽기만 하고 DeviceUsage 시트가 아직 없으면 빈 배열(시트를 만들지 않음).
 */
function readDeviceUsage_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_DEVICE);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var startRow = Math.max(2, last - 399);
  var vals = sh.getRange(startRow, 1, last - startRow + 1, deviceReadCols_(sh)).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = deviceUsageRowToRecord_(vals[i], startRow + i);
    if (!r.date || !r.kid) continue;
    out.push(publicDeviceUsage_(r));
  }
  return out;
}

/** (날짜, 아이, 기기) 행 찾기 — 없으면 rowIndex: -1 */
function findDeviceUsageRow_(sh, date, kid, device) {
  var last = sh.getLastRow();
  if (last < 2) return { rowIndex: -1 };
  var vals = sh.getRange(2, 1, last - 1, deviceReadCols_(sh)).getValues();
  for (var i = 0; i < vals.length; i++) {
    var r = deviceUsageRowToRecord_(vals[i], i + 2);
    if (r.date === date && r.kid === kid && r.device === device) return r;
  }
  return { rowIndex: -1 };
}

/** (날짜, 아이, 기기) 행이 있으면 덮어쓰고, 없으면 마지막 줄 아래에 추가 */
function upsertDeviceUsage_(sh, rec) {
  var hit = findDeviceUsageRow_(sh, rec.date, rec.kid, rec.device);
  var row = hit.rowIndex > 0 ? hit.rowIndex : sh.getLastRow() + 1;
  sh.getRange(row, 1).setNumberFormat('@').setValue(String(rec.date));
  // 2~8열: kid | device | minutes | deviceId | model | appVersion | updatedAt
  sh.getRange(row, 2, 1, DEVICE_LEGACY_HEADER_COUNT - 1)
    .setValues([[rec.kid, rec.device, rec.minutes, rec.deviceId, rec.model, rec.appVersion, rec.updatedAt]]);
  // 9~10열: appsJson | timelineJson (문자열 서식 고정)
  sh.getRange(row, 9).setNumberFormat('@').setValue(String(rec.appsJson || ''));
  sh.getRange(row, 10).setNumberFormat('@').setValue(String(rec.timelineJson || ''));
  // v9 11~12열: rawMinutes | manualOffset (숫자)
  var rawOut = (typeof rec.rawMinutes === 'number' && isFinite(rec.rawMinutes)) ? Math.round(rec.rawMinutes) : (Number(rec.minutes) || 0);
  var offOut = (typeof rec.manualOffset === 'number' && isFinite(rec.manualOffset)) ? Math.round(rec.manualOffset) : 0;
  sh.getRange(row, DEVICE_RAW_COL, 1, 2).setValues([[rawOut, offOut]]);
  var out = {};
  for (var k in rec) if (k !== 'rowIndex') out[k] = rec[k];
  return out;
}

/* ═══════════════════════════════════════════════════════════════════════
 * 「우리집 부모님」 앱 확장 (2026-12-31, v4)
 *   - 새 시트: Allowance(용돈기입장) · StudyLog(영단어 공부) · PCUsage(PC 사용 기록)
 *   - 기존 시트: DeviceUsage 수정/삭제, Records 수정(updateRecord) — 기존 action 은 그대로
 *   - GET list 응답에 allowances · studyLogs · pcUsage 배열 추가 (읽기 전용 — 없으면 [] 이고 시트를 만들지 않음)
 * ═══════════════════════════════════════════════════════════════════════ */

/* ── 공통 도우미 ── */

function isDateCell_(v) {
  return !!(v && typeof v.getTime === 'function' && Object.prototype.toString.call(v) === '[object Date]');
}

/** 셀 값을 ISO 문자열로 (Date 로 자동 변환된 값도 안전하게) */
function isoCell_(v) {
  if (isDateCell_(v)) return new Date(v.getTime()).toISOString();
  return String(v === undefined || v === null ? '' : v).trim();
}

/** updatedAt 입력 정규화 — Date · ms 숫자 · 날짜 문자열 → ISO 문자열 (빈 값·해석 불가 → '') */
function normIso_(v) {
  if (isDateCell_(v)) return new Date(v.getTime()).toISOString();
  if (typeof v === 'number' && isFinite(v) && v > 0) return new Date(v).toISOString();
  var s = String(v === undefined || v === null ? '' : v).trim();
  if (!s) return '';
  if (/^\d{10,16}$/.test(s)) return new Date(Number(s)).toISOString();
  var d = new Date(s);
  if (!isNaN(d.getTime())) return d.toISOString();
  return '';
}

/** 새 시트는 없으면 헤더와 함께 만들고, 있으면 헤더가 비었을 때만 채운다 */
function getNewSheet_(name, headers) {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var sh = ss.getSheetByName(name);
  if (!sh) sh = ss.insertSheet(name);
  if (sh.getLastRow() === 0) {
    sh.getRange(1, 1, 1, headers.length).setValues([headers]).setFontWeight('bold');
    sh.setFrozenRows(1);
  } else {
    var first = String(sh.getRange(1, 1).getValue() || '').trim();
    if (first !== headers[0]) {
      sh.insertRowBefore(1);
      sh.getRange(1, 1, 1, headers.length).setValues([headers]).setFontWeight('bold');
      sh.setFrozenRows(1);
    }
  }
  return sh;
}

/** 1열(id/code) 값으로 행 찾기 — 없으면 -1 */
function findRowById_(sh, id) {
  var last = sh.getLastRow();
  if (last < 2) return -1;
  var vals = sh.getRange(2, 1, last - 1, 1).getValues();
  for (var i = 0; i < vals.length; i++) {
    if (String(vals[i][0] === undefined || vals[i][0] === null ? '' : vals[i][0]).trim() === id) return i + 2;
  }
  return -1;
}

/** 새 id — prefix + 시각(base36) + 무작위 4자 */
function newId_(prefix) {
  return prefix + Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
}

/* ─────────────────────────── Allowance (용돈기입장) ─────────────────────────── */

function allowanceRowToRecord_(v, rowIndex) {
  return {
    rowIndex: rowIndex,
    id: String(v[0] === undefined || v[0] === null ? '' : v[0]).trim(),
    kid: String(v[1] === undefined || v[1] === null ? '' : v[1]).trim(),
    type: String(v[2] === undefined || v[2] === null ? '' : v[2]).trim() === 'in' ? 'in' : 'out',
    amount: Math.max(0, Math.round(Number(v[3]) || 0)),
    date: normDate_(v[4]),
    category: String(v[5] === undefined || v[5] === null ? '' : v[5]).trim() || '기타',
    memo: String(v[6] === undefined || v[6] === null ? '' : v[6]).trim(),
    createdAt: isoCell_(v[7])
  };
}

function publicAllowance_(r) {
  return { id: r.id, kid: r.kid, type: r.type, amount: r.amount, date: r.date, category: r.category, memo: r.memo, createdAt: r.createdAt };
}

/** list 응답용 — 읽기만 하고 시트가 없으면 [] (시트를 만들지 않음) */
function readAllowances_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_ALLOWANCE);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var vals = sh.getRange(2, 1, last - 1, ALLOWANCE_HEADERS.length).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = allowanceRowToRecord_(vals[i], i + 2);
    if (!r.id || !r.kid || !r.date) continue;
    out.push(publicAllowance_(r));
  }
  return out;
}

function saveAllowance_(body) {
  var a = body.allowance || {};
  var kid = String(a.kid === undefined || a.kid === null ? '' : a.kid).trim();
  if (KIDS.indexOf(kid) < 0) return { ok: false, error: 'unknown kid: ' + kid };
  var type = String(a.type === undefined || a.type === null ? '' : a.type).trim();
  if (type !== 'in' && type !== 'out') return { ok: false, error: 'type 은 in(수입) 또는 out(지출) 이어야 합니다.' };
  var amount = Math.round(Number(a.amount) || 0);
  if (!(amount > 0)) return { ok: false, error: 'amount(금액)가 필요합니다.' };
  if (amount > 100000000) return { ok: false, error: 'amount 가 너무 큽니다.' };
  var date = normDate_(a.date);
  if (!date) return { ok: false, error: 'date(YYYY-MM-DD) 가 필요합니다.' };
  var category = String(a.category === undefined || a.category === null ? '' : a.category).trim().slice(0, 20) || '기타';
  var memo = String(a.memo === undefined || a.memo === null ? '' : a.memo).trim().slice(0, 100);

  var sh = getNewSheet_(SHEET_ALLOWANCE, ALLOWANCE_HEADERS);
  var incomingId = String(a.id === undefined || a.id === null ? '' : a.id).trim();
  var id = /^[A-Za-z0-9_-]{4,40}$/.test(incomingId) ? incomingId : newId_('a');
  var row = findRowById_(sh, id);
  var isNew = row < 0;
  var now = new Date().toISOString();
  var createdAt = '';
  if (!isNew) createdAt = isoCell_(sh.getRange(row, 8).getValue()) || normIso_(a.createdAt) || now;
  else createdAt = normIso_(a.createdAt) || now;

  var target = isNew ? sh.getLastRow() + 1 : row;
  sh.getRange(target, 1).setNumberFormat('@').setValue(id);
  sh.getRange(target, 2, 1, 2).setValues([[kid, type]]);
  sh.getRange(target, 4).setValue(amount);
  sh.getRange(target, 5).setNumberFormat('@').setValue(date);
  sh.getRange(target, 6, 1, 2).setValues([[category, memo]]);
  sh.getRange(target, 8).setNumberFormat('@').setValue(createdAt);
  var rec = { id: id, kid: kid, type: type, amount: amount, date: date, category: category, memo: memo, createdAt: createdAt };
  return { ok: true, action: 'saveAllowance', id: id, new: isNew, allowance: rec, serverTime: new Date().toISOString() };
}

function deleteAllowance_(body) {
  var id = String(body.id === undefined || body.id === null ? '' : body.id).trim();
  if (!id) return { ok: false, error: 'id 가 필요합니다.' };
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_ALLOWANCE);
  if (!sh) return { ok: true, action: 'deleteAllowance', id: id, deleted: 0, serverTime: new Date().toISOString() };
  var row = findRowById_(sh, id);
  if (row < 0) return { ok: true, action: 'deleteAllowance', id: id, deleted: 0, serverTime: new Date().toISOString() };
  sh.deleteRow(row);
  return { ok: true, action: 'deleteAllowance', id: id, deleted: 1, serverTime: new Date().toISOString() };
}

/* ─────────────────────────── StudyLog (영단어 공부) ─────────────────────────── */

function studyChips_(seconds) {
  var s = Math.max(0, Math.round(Number(seconds) || 0));
  return Math.round(s / 1800 * STUDY_CHIP_PER_30);
}

function studyRowToRecord_(v, rowIndex) {
  return {
    rowIndex: rowIndex,
    date: normDate_(v[0]),
    kid: String(v[1] === undefined || v[1] === null ? '' : v[1]).trim(),
    seconds: Math.max(0, Math.round(Number(v[2]) || 0)),
    chips: Math.max(0, Math.round(Number(v[3]) || 0)),
    settled: parseBool_(v[4]),
    updatedAt: isoCell_(v[5])
  };
}

function publicStudyLog_(r) {
  return { date: r.date, kid: r.kid, seconds: r.seconds, chips: r.chips, settled: r.settled, updatedAt: r.updatedAt };
}

function readStudyLogs_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_STUDY);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var vals = sh.getRange(2, 1, last - 1, STUDY_HEADERS.length).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = studyRowToRecord_(vals[i], i + 2);
    if (!r.date || !r.kid) continue;
    out.push(publicStudyLog_(r));
  }
  return out;
}

/** (date, kid) 행 찾기 — 없으면 -1 */
function findStudyRow_(sh, date, kid) {
  var last = sh.getLastRow();
  if (last < 2) return -1;
  var vals = sh.getRange(2, 1, last - 1, STUDY_HEADERS.length).getValues();
  for (var i = 0; i < vals.length; i++) {
    var r = studyRowToRecord_(vals[i], i + 2);
    if (r.date === date && r.kid === kid) return i + 2;
  }
  return -1;
}

/** (date, kid) 1행 upsert — 같은 날 같은 아이 기록은 한 줄로 갱신 */
function saveStudyLog_(body) {
  var s = body.studyLog || {};
  var date = normDate_(s.date);
  if (!date) return { ok: false, error: 'date(YYYY-MM-DD) 가 필요합니다.' };
  var kid = String(s.kid === undefined || s.kid === null ? '' : s.kid).trim();
  if (KIDS.indexOf(kid) < 0) return { ok: false, error: 'unknown kid: ' + kid };
  var seconds = Math.max(0, Math.round(Number(s.seconds) || 0));
  if (seconds > 86400) return { ok: false, error: 'seconds 는 하루(86400초)를 넘을 수 없습니다.' };
  var chips = (s.chips === undefined || s.chips === null || s.chips === '')
    ? studyChips_(seconds)
    : Math.max(0, Math.round(Number(s.chips) || 0));
  if (chips > 1000000) return { ok: false, error: 'chips 가 너무 큽니다.' };

  var sh = getNewSheet_(SHEET_STUDY, STUDY_HEADERS);
  var row = findStudyRow_(sh, date, kid);
  var isNew = row < 0;
  var settled;
  if (s.settled === undefined || s.settled === null) {
    settled = isNew ? false : parseBool_(sh.getRange(row, 5).getValue());
  } else {
    settled = parseBool_(s.settled);
  }
  var updatedAt = new Date().toISOString();
  var target = isNew ? sh.getLastRow() + 1 : row;
  sh.getRange(target, 1).setNumberFormat('@').setValue(date);
  sh.getRange(target, 2, 1, 2).setValues([[kid, seconds]]);
  sh.getRange(target, 4).setValue(chips);
  sh.getRange(target, 5).setValue(settled);
  sh.getRange(target, 6).setNumberFormat('@').setValue(updatedAt);
  var rec = { date: date, kid: kid, seconds: seconds, chips: chips, settled: settled, updatedAt: updatedAt };
  return { ok: true, action: 'saveStudyLog', new: isNew, studyLog: rec, serverTime: new Date().toISOString() };
}

function deleteStudyLog_(body) {
  var date = normDate_(body.date);
  var kid = String(body.kid === undefined || body.kid === null ? '' : body.kid).trim();
  if (!date || !kid) return { ok: false, error: 'date, kid 가 필요합니다.' };
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_STUDY);
  if (!sh) return { ok: true, action: 'deleteStudyLog', deleted: 0, serverTime: new Date().toISOString() };
  var last = sh.getLastRow();
  var del = [];
  if (last >= 2) {
    var vals = sh.getRange(2, 1, last - 1, STUDY_HEADERS.length).getValues();
    for (var i = 0; i < vals.length; i++) {
      var r = studyRowToRecord_(vals[i], i + 2);
      if (r.date === date && r.kid === kid) del.push(i + 2);
    }
  }
  deleteRows_(sh, del);
  return { ok: true, action: 'deleteStudyLog', deleted: del.length, serverTime: new Date().toISOString() };
}

/* ─────────────────────────── PCUsage (PC 사용 기록) ─────────────────────────── */

/** pc 값 정규화 — '1컴' / '1컴퓨터' / 'PC1' / '1' → '1컴' (2컴·3컴 동일), 그 외 '' */
function normPc_(v) {
  var s = String(v === undefined || v === null ? '' : v).trim().toUpperCase();
  if (!s) return '';
  var m = s.match(/([123])/);
  if (!m) return '';
  if (s.indexOf('컴') >= 0 || s.indexOf('PC') >= 0 || s === m[1]) return m[1] + '컴';
  return '';
}

function pcUsageRowToRecord_(v, rowIndex) {
  return {
    rowIndex: rowIndex,
    id: String(v[0] === undefined || v[0] === null ? '' : v[0]).trim(),
    date: normDate_(v[1]),
    pc: normPc_(v[2]) || String(v[2] === undefined || v[2] === null ? '' : v[2]).trim(),
    kid: String(v[3] === undefined || v[3] === null ? '' : v[3]).trim(),
    event: String(v[4] === undefined || v[4] === null ? '' : v[4]).trim(),
    minutes: Math.max(0, Math.round(Number(v[5]) || 0)),
    usedSec: Math.max(0, Math.round(Number(v[6]) || 0)),
    remainSec: Math.max(0, Math.round(Number(v[7]) || 0)),
    remainingMinutes: Math.max(0, Math.round(Number(v[8]) || 0)),
    status: String(v[9] === undefined || v[9] === null ? '' : v[9]).trim(),
    updatedAt: isoCell_(v[10])
  };
}

function publicPcUsage_(r) {
  return {
    id: r.id, date: r.date, pc: r.pc, kid: r.kid, event: r.event,
    minutes: r.minutes, usedSec: r.usedSec, remainSec: r.remainSec,
    remainingMinutes: r.remainingMinutes, status: r.status, updatedAt: r.updatedAt
  };
}

/** list 응답용 — 시트 맨 아래(최근) 600행까지. 시트가 없으면 [] 이고 만들지 않음 */
function readPcUsage_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_PCUSAGE);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var startRow = Math.max(2, last - 599);
  var vals = sh.getRange(startRow, 1, last - startRow + 1, PCUSAGE_HEADERS.length).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = pcUsageRowToRecord_(vals[i], startRow + i);
    if (!r.id || !r.date) continue;
    out.push(publicPcUsage_(r));
  }
  return out;
}

/** PCUsage 1행 upsert — id 가 있으면 그 행을 갱신, 없으면 새 id 로 추가 */
function savePCUsage_(body) {
  var p = body.pcUsage || body.pcusage || body.record || {};
  var pc = normPc_(p.pc);
  if (!pc) return { ok: false, error: 'pc(1컴/2컴/3컴) 가 필요합니다.' };
  var kid = String(p.kid === undefined || p.kid === null ? '' : p.kid).trim();
  if (kid && KIDS.indexOf(kid) < 0) return { ok: false, error: 'unknown kid: ' + kid };
  var now = new Date().toISOString();
  var updatedAt = normIso_(p.updatedAt) || now;
  var date = normDate_(p.date);
  if (!date) {
    try { date = Utilities.formatDate(new Date(updatedAt), TZ_KST, 'yyyy-MM-dd'); } catch (e) { date = ''; }
  }
  if (!date) return { ok: false, error: 'date(YYYY-MM-DD) 가 필요합니다.' };
  var usedSec = Math.max(0, Math.round(Number(p.usedSec) || 0));
  var remainSec = Math.max(0, Math.round(Number(p.remainSec) || 0));
  var minutes = (p.minutes === undefined || p.minutes === null || p.minutes === '')
    ? Math.round(usedSec / 60)
    : Math.max(0, Math.round(Number(p.minutes) || 0));
  var remainingMinutes = (p.remainingMinutes === undefined || p.remainingMinutes === null || p.remainingMinutes === '')
    ? Math.round(remainSec / 60)
    : Math.max(0, Math.round(Number(p.remainingMinutes) || 0));
  var event = String(p.event === undefined || p.event === null ? '' : p.event).trim().slice(0, 40);
  var status = String(p.status === undefined || p.status === null ? '' : p.status).trim().slice(0, 24);

  var sh = getNewSheet_(SHEET_PCUSAGE, PCUSAGE_HEADERS);
  var incomingId = String(p.id === undefined || p.id === null ? '' : p.id).trim();
  var id = /^[A-Za-z0-9_-]{4,40}$/.test(incomingId) ? incomingId : newId_('p');
  var row = findRowById_(sh, id);
  var isNew = row < 0;
  var target = isNew ? sh.getLastRow() + 1 : row;
  sh.getRange(target, 1).setNumberFormat('@').setValue(id);
  sh.getRange(target, 2).setNumberFormat('@').setValue(date);
  sh.getRange(target, 3, 1, 4).setValues([[pc, kid, event, minutes]]);
  sh.getRange(target, 7, 1, 4).setValues([[usedSec, remainSec, remainingMinutes, status]]);
  sh.getRange(target, 11).setNumberFormat('@').setValue(updatedAt);
  var rec = {
    id: id, date: date, pc: pc, kid: kid, event: event, minutes: minutes,
    usedSec: usedSec, remainSec: remainSec, remainingMinutes: remainingMinutes, status: status, updatedAt: updatedAt
  };
  return { ok: true, action: 'savePCUsage', id: id, new: isNew, pcUsage: rec, serverTime: new Date().toISOString() };
}

/** id 하나 또는 ids 배열로 여러 행 삭제 */
function deletePCUsage_(body) {
  var ids = [];
  if (Object.prototype.toString.call(body.ids) === '[object Array]') {
    for (var n = 0; n < body.ids.length; n++) {
      var s = String(body.ids[n] === undefined || body.ids[n] === null ? '' : body.ids[n]).trim();
      if (s) ids.push(s);
    }
  }
  if (body.id) ids.push(String(body.id).trim());
  if (!ids.length) return { ok: false, error: 'id 또는 ids 가 필요합니다.' };
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_PCUSAGE);
  if (!sh) return { ok: true, action: 'deletePCUsage', deleted: 0, ids: [], serverTime: new Date().toISOString() };
  var last = sh.getLastRow();
  var del = [];
  var hitIds = {};
  if (last >= 2) {
    var vals = sh.getRange(2, 1, last - 1, 1).getValues();
    for (var i = 0; i < vals.length; i++) {
      var cid = String(vals[i][0] === undefined || vals[i][0] === null ? '' : vals[i][0]).trim();
      if (cid && ids.indexOf(cid) >= 0) { del.push(i + 2); hitIds[cid] = true; }
    }
  }
  deleteRows_(sh, del);
  return { ok: true, action: 'deletePCUsage', deleted: del.length, ids: Object.keys(hitIds), serverTime: new Date().toISOString() };
}

/* ─────────────────────────── DeviceUsage 수정·삭제 (기존 시트, 부모님 앱 전용) ─────────────────────────── */

function updateDeviceUsage_(body) {
  var date = normDate_(body.date);
  var kid = String(body.kid === undefined || body.kid === null ? '' : body.kid).trim();
  var device = String(body.device === undefined || body.device === null ? '' : body.device).trim();
  if (device !== '태블릿') device = '폰';
  if (!date || !kid) return { ok: false, error: 'date, kid 가 필요합니다.' };
  var minutes = Math.max(0, Math.round(Number(body.minutes) || 0));
  if (minutes > 1440) return { ok: false, error: 'minutes 는 1440(하루) 을 넘을 수 없습니다.' };
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_DEVICE);
  if (!sh) return { ok: false, error: 'device usage not found' };
  var hit = findDeviceUsageRow_(sh, date, kid, device);
  if (!(hit.rowIndex > 0)) return { ok: false, error: 'device usage not found' };
  ensureDeviceHeaders_(sh);   // v9: rawMinutes·manualOffset 헤더 보장(예전 10열 시트 포함)
  // v9: 기기 원본(raw) 기준으로 부모님 보정값(manualOffset)을 계산해 저장한다.
  //   기존 rawMinutes 가 숫자면 그것, 비어 있으면(예전 행) 현재 minutes 를 기기 원본으로 취급.
  //   이후 기기가 원본을 다시 보내도 표시용 minutes = max(0, rawMinutes + manualOffset) 로 유지된다.
  var raw = (typeof hit.rawMinutes === 'number' && isFinite(hit.rawMinutes))
    ? Math.max(0, Math.round(hit.rawMinutes))
    : Math.max(0, Math.round(Number(hit.minutes) || 0));
  var manualOffset = minutes - raw;
  var updatedAt = new Date().toISOString();
  sh.getRange(hit.rowIndex, 4).setValue(minutes);
  sh.getRange(hit.rowIndex, DEVICE_RAW_COL, 1, 2).setValues([[raw, manualOffset]]);
  sh.getRange(hit.rowIndex, 8).setNumberFormat('@').setValue(updatedAt);
  var rec = {
    date: hit.date, kid: hit.kid, device: device, minutes: minutes,
    deviceId: hit.deviceId || '', model: hit.model || '', appVersion: hit.appVersion || '', updatedAt: updatedAt,
    apps: filterExcludedApps_(parseJsonArray_(hit.appsJson)).list, timeline: filterExcludedTimeline_(parseJsonArray_(hit.timelineJson)).list
  };
  return { ok: true, action: 'updateDeviceUsage', record: rec, serverTime: updatedAt };
}

function deleteDeviceUsage_(body) {
  var date = normDate_(body.date);
  var kid = String(body.kid === undefined || body.kid === null ? '' : body.kid).trim();
  var device = String(body.device === undefined || body.device === null ? '' : body.device).trim();
  if (device !== '태블릿') device = '폰';
  if (!date || !kid) return { ok: false, error: 'date, kid 가 필요합니다.' };
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_DEVICE);
  if (!sh) return { ok: true, action: 'deleteDeviceUsage', deleted: 0, serverTime: new Date().toISOString() };
  var last = sh.getLastRow();
  var del = [];
  if (last >= 2) {
    var vals = sh.getRange(2, 1, last - 1, deviceReadCols_(sh)).getValues();
    for (var i = 0; i < vals.length; i++) {
      var r = deviceUsageRowToRecord_(vals[i], i + 2);
      var dv = (r.device === '태블릿') ? '태블릿' : '폰';
      if (r.date === date && r.kid === kid && dv === device) del.push(i + 2);
    }
  }
  deleteRows_(sh, del);
  return { ok: true, action: 'deleteDeviceUsage', deleted: del.length, serverTime: new Date().toISOString() };
}

/* ─────────────────────────── Records 수정 (정산표, 부모님 앱 전용) ─────────────────────────── */

/**
 * (date, kid) 정산 기록 수정 — minutes 가 오면 칩을 다시 계산하고, paid·confirmed 도 바꿀 수 있어요.
 * 행이 아직 없으면 새로 만듭니다 (새 행의 confirmed 기본값은 true, paid 기본값은 false).
 * ※ saveDay 처럼 다른 아이 행을 지우지 않고 그 행 하나만 다룹니다.
 */
function updateRecord_(body) {
  var date = normDate_(body.date);
  var kid = String(body.kid === undefined || body.kid === null ? '' : body.kid).trim();
  if (!date || !kid) return { ok: false, error: 'date, kid 가 필요합니다.' };
  if (KIDS.indexOf(kid) < 0) return { ok: false, error: 'unknown kid: ' + kid };
  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var hit = findRecordRow_(sh, date, kid);
  var isNew = !(hit.rowIndex > 0);
  var cfg = readConfig_();
  var curMinutes = isNew ? 0 : (Number(hit.minutes) || 0);
  var minutes = (body.minutes === undefined || body.minutes === null || body.minutes === '')
    ? curMinutes
    : Math.max(0, Math.round(Number(body.minutes) || 0));
  if (minutes > 1440) return { ok: false, error: 'minutes 는 1440(하루) 을 넘을 수 없습니다.' };
  var curPaid = isNew ? false : (hit.paid === true);
  var curConfirmed = isNew ? true : (hit.confirmed === true);
  var paid = (body.paid === undefined) ? curPaid : parseBool_(body.paid);
  var confirmed = (body.confirmed === undefined) ? curConfirmed : parseBool_(body.confirmed);
  var c = calcChips_(minutes, cfg);
  var nowIso = new Date().toISOString();
  upsertRecord_(sh, {
    date: date, kid: kid, minutes: minutes,
    overMin: c.overMin, exactChips: c.exactChips, payoutChips: c.payoutChips,
    paid: paid, updatedAt: nowIso, confirmed: confirmed
  });
  var rec = {
    date: date, kid: kid, minutes: minutes, overMin: c.overMin, exactChips: c.exactChips,
    payoutChips: c.payoutChips, paid: paid, confirmed: confirmed, updatedAt: nowIso
  };
  return { ok: true, action: 'updateRecord', new: isNew, record: rec, serverTime: nowIso };
}

/* ─────────────────────────── v10: 키오스크 결제 ↔ 정산표 자동 연동 ───────────────────────────
 * 송이네 키오스크(chip-ledger)에서 「핸드폰&태블릿」 결제(ptChips > 0)가 저장되면 chip-ledger 가 이 action 을 불러
 * 그 결제가 정산하려는 날짜의 Records(paid · kioskPaid · shortage · kioskAt)를 자동으로 갱신합니다.
 *   POST { action:'kioskSync', date?:'YYYY-MM-DD'(정산 날짜), kid?:'이솔'(선택) }
 *   ※ 기록을 지우지는 않습니다(중복 결제 기록도 그대로 보존 — 계산에서만 한 번 셈).
 *   ※ Records · DeviceUsage · PCBalance 등 기존 데이터의 다른 열·다른 action 은 그대로입니다.
 */

/** 'YYYY-MM-DD' 에 delta 일을 더한 날짜 문자열 (형식이 아니면 '') */
function addDaysStr_(date, delta) {
  var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(date || ''));
  if (!m) return '';
  var d = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3])));
  d.setUTCDate(d.getUTCDate() + delta);
  var mm = ('0' + (d.getUTCMonth() + 1)).slice(-2);
  var dd = ('0' + d.getUTCDate()).slice(-2);
  return d.getUTCFullYear() + '-' + mm + '-' + dd;
}

/**
 * 키오스크 결제 1건이 정산 대상으로 삼는 날짜.
 *  - settleDate(아이앱 정산 화면에서 넘어온 정산일)가 있고 결제일과 같거나 이전이면 그 날짜
 *  - 없으면 결제일 전날 (아침에 어제 사용분을 정산하는 기본 흐름)
 */
function kioskTargetDate_(rec) {
  if (!rec) return '';
  var d = normDate_(rec.date);
  if (!d) return '';
  var sd = normDate_(rec.settleDate);
  if (sd && sd <= d) return sd;
  return addDaysStr_(d, -1);
}

/** chip-ledger GET ?action=pull → records[] (실패면 throw) */
function fetchKioskRecords_() {
  var url = KIOSK_API_URL + (KIOSK_API_URL.indexOf('?') >= 0 ? '&' : '?') + 'action=pull&t=' + Date.now();
  var res = UrlFetchApp.fetch(url, { method: 'get', muteHttpExceptions: true, followRedirects: true });
  var code = res.getResponseCode();
  if (code !== 200) throw new Error('HTTP ' + code);
  var j = JSON.parse(res.getContentText());
  if (!j || j.ok !== true || Object.prototype.toString.call(j.records) !== '[object Array]') throw new Error('응답 형식이 달라요');
  return j.records;
}

/**
 * 키오스크 「핸드폰&태블릿」 결제 목록 → 실제 인정 금액.
 *  · 결제 1건당 min(ptChips, paid) — 낸 칩까지만 인정한다.
 *  · 같은 아이 · 같은 정산 날짜에 ptChips·paid 가 똑같은 결제가 10분 안에 겹치면 중복 저장·재시도로 보고 1건만 센다.
 */
function kioskSumPayments_(pays) {
  var list = (pays || []).slice().sort(function (a, b) {
    return (a.ts - b.ts) || (a.id < b.id ? -1 : (a.id > b.id ? 1 : 0));
  });
  var kept = [];
  for (var i = 0; i < list.length; i++) {
    var p = list[i];
    var dup = false;
    for (var k = kept.length - 1; k >= 0; k--) {
      var q = kept[k];
      if (p.ts - q.ts > KIOSK_DUP_WINDOW_MS) break;   // kept 는 시각순 — 이보다 오래된 것과는 비교 끝
      if (q.pt === p.pt && q.paid === p.paid) { dup = true; break; }
    }
    if (!dup) kept.push(p);
  }
  var credited = 0, ids = [];
  for (var j = 0; j < kept.length; j++) {
    credited += Math.max(0, Math.min(kept[j].pt, kept[j].paid));
    ids.push(kept[j].id);
  }
  return { credited: credited, ids: ids, count: kept.length, rawCount: list.length };
}

/** 그 날짜 · 아이의 DeviceUsage(폰+태블릿) 합계 분 — 시트 전체에서 읽는다(최근 400행 제한 없이) */
function kioskDeviceMinutes_(date, kid) {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_DEVICE);
  if (!sh) return 0;
  var last = sh.getLastRow();
  if (last < 2) return 0;
  var vals = sh.getRange(2, 1, last - 1, 4).getValues();   // date | kid | device | minutes
  var total = 0;
  for (var i = 0; i < vals.length; i++) {
    if (normDate_(vals[i][0]) === date && String(vals[i][1] || '').trim() === kid) total += Math.max(0, Math.round(Number(vals[i][3]) || 0));
  }
  return total;
}

function kioskSync_(body) {
  body = (body && typeof body === 'object') ? body : {};
  var nowIso = new Date().toISOString();
  var onlyDate = normDate_(body.date);
  var onlyKid = String(body.kid === undefined || body.kid === null ? '' : body.kid).replace(/\s+/g, '');
  if (onlyKid && onlyKid !== 'ALL' && onlyKid !== '전체' && KIDS.indexOf(onlyKid) < 0) {
    return { ok: false, action: 'kioskSync', error: 'unknown kid: ' + onlyKid, serverTime: nowIso };
  }

  var all;
  try {
    all = fetchKioskRecords_();
  } catch (eFetch) {
    return { ok: false, action: 'kioskSync', error: '키오스크 장부를 불러오지 못했습니다: ' + String(eFetch && eFetch.message ? eFetch.message : eFetch), serverTime: nowIso };
  }

  // v10: 호출한 쪽(chip-ledger)이 방금 저장한 기록(body.record)을 함께 넘기면 목록에 합친다.
  //   ※ 같은 실행에서 쓴 시트 행은 건너온 pull 에 아직 안 보일 수 있어서(읽기 지연) 그 기록은 body 로 받는다.
  //     이미 목록에 있으면(같은 id) 건너온 값으로 교체해 새로 저장된 값(ptChips·paid)을 따른다.
  if (body.record && typeof body.record === 'object' && body.record.id) {
    var inId = String(body.record.id);
    var inRec = {
      id: inId,
      date: normDate_(body.record.date),
      who: String(body.record.who === undefined || body.record.who === null ? '' : body.record.who).trim(),
      ptChips: Math.max(0, Math.round(Number(body.record.ptChips) || 0)),
      paid: Math.max(0, Math.round(Number(body.record.paid) || 0)),
      settleDate: normDate_(body.record.settleDate),
      ts: Number(body.record.ts) || Date.parse(body.record.updatedAt || '') || 0,
      updatedAt: String(body.record.updatedAt || '')
    };
    var replacedIn = false;
    for (var mi = 0; mi < all.length; mi++) {
      if (all[mi] && String(all[mi].id) === inId) { all[mi] = inRec; replacedIn = true; break; }
    }
    if (!replacedIn) all.push(inRec);
  }

  // 정산 날짜 → 아이 → [핸드폰&태블릿 결제] 로 모은다 (PC·TV·간식 기록은 제외)
  var groups = {};
  for (var i = 0; i < all.length; i++) {
    var r = all[i] || {};
    var pt = Math.max(0, Math.round(Number(r.ptChips) || 0));
    if (pt <= 0) continue;
    var kid = String(r.who === undefined || r.who === null ? '' : r.who).trim();
    if (KIDS.indexOf(kid) < 0) continue;
    var tDate = kioskTargetDate_(r);
    if (!tDate) continue;
    if (onlyDate && tDate !== onlyDate) continue;
    if (onlyKid && onlyKid !== 'ALL' && onlyKid !== '전체' && kid !== onlyKid) continue;
    if (!groups[tDate]) groups[tDate] = {};
    if (!groups[tDate][kid]) groups[tDate][kid] = [];
    groups[tDate][kid].push({
      id: String(r.id || ''),
      pt: pt,
      paid: Math.max(0, Math.round(Number(r.paid) || 0)),
      ts: Number(r.ts) || Date.parse(r.updatedAt || '') || 0
    });
  }

  var dates = Object.keys(groups).sort();
  if (!dates.length) {
    return { ok: true, action: 'kioskSync', date: onlyDate || '', updated: [], serverTime: nowIso };
  }

  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var cfg = readConfig_();
  var updated = [];
  for (var di = 0; di < dates.length; di++) {
    var date = dates[di];
    var kids = groups[date];
    var kidNames = Object.keys(kids);
    for (var ki = 0; ki < kidNames.length; ki++) {
      var kd = kidNames[ki];
      var sum = kioskSumPayments_(kids[kd]);
      var hit = findRecordRow_(sh, date, kd);
      var hasRec = hit.rowIndex > 0;
      var minutes, overMin, exactChips, payoutChips, confirmed;
      if (hasRec) {
        minutes = hit.minutes; overMin = hit.overMin; exactChips = hit.exactChips; payoutChips = hit.payoutChips; confirmed = hit.confirmed;
      } else {
        var devMin = kioskDeviceMinutes_(date, kd);
        if (devMin <= 0) {
          updated.push({ date: date, kid: kd, skipped: true, reason: 'no usage', kioskPaid: sum.credited });
          continue;
        }
        var c = calcChips_(devMin, cfg);
        minutes = devMin; overMin = c.overMin; exactChips = c.exactChips; payoutChips = c.payoutChips; confirmed = true;
      }
      var wasPaid = hasRec ? (hit.paid === true) : false;
      var shortage = Math.max(0, payoutChips - sum.credited);
      var paidNow = wasPaid || (sum.credited >= payoutChips);   // 한 번 정산완료가 되면 키오스크 동기화가 되돌리지 않는다
      upsertRecord_(sh, {
        date: date, kid: kd, minutes: minutes, overMin: overMin, exactChips: exactChips, payoutChips: payoutChips,
        paid: paidNow, updatedAt: nowIso, confirmed: confirmed,
        kioskPaid: sum.credited, shortage: shortage, kioskAt: nowIso
      });
      updated.push({
        date: date, kid: kd, created: !hasRec, paid: paidNow, minutes: minutes, payoutChips: payoutChips,
        kioskPaid: sum.credited, shortage: shortage, payments: sum.count, duplicatesIgnored: sum.rawCount - sum.count, recordIds: sum.ids
      });
    }
  }
  return { ok: true, action: 'kioskSync', date: onlyDate || '', updated: updated, serverTime: nowIso };
}

/* ─────────────────────────── FamilySchedule (가족 스케줄) ─────────────────────────── */

function scheduleWho_(v) {
  var s = String(v === undefined || v === null ? '' : v).trim();
  if (s === '가족' || s === '전체' || s === '가족 전체') s = '가족전체';
  if (SCHEDULE_WHOS.indexOf(s) < 0) s = '가족전체';
  return s;
}

/** "8:00" · "08.30" → "08:00" / "08:30", 해석 불가 · 빈 값 → '' */
function normTime_(v) {
  var s = String(v === undefined || v === null ? '' : v).trim();
  if (!s) return '';
  var m = s.match(/^(\d{1,2})[:.\s]?(\d{2})$/);
  if (!m) return '';
  var h = Number(m[1]);
  var mi = Number(m[2]);
  if (h < 0 || h > 23 || mi < 0 || mi > 59) return '';
  return ('0' + h).slice(-2) + ':' + ('0' + mi).slice(-2);
}

function normColor_(v) {
  var s = String(v === undefined || v === null ? '' : v).trim();
  if (/^#[0-9A-Fa-f]{6}$/.test(s)) return s;
  return '#16A34A';
}

function scheduleRowToRecord_(v, rowIndex) {
  return {
    rowIndex: rowIndex,
    id: String(v[0] === undefined || v[0] === null ? '' : v[0]).trim(),
    date: normDate_(v[1]),
    time: normTime_(v[2]),
    endDate: normDate_(v[3]),
    title: String(v[4] === undefined || v[4] === null ? '' : v[4]).trim(),
    who: scheduleWho_(v[5]),
    memo: String(v[6] === undefined || v[6] === null ? '' : v[6]).trim(),
    color: normColor_(v[7]),
    createdBy: String(v[8] === undefined || v[8] === null ? '' : v[8]).trim(),
    updatedAt: isoCell_(v[9])
  };
}

function publicSchedule_(r) {
  return {
    id: r.id, date: r.date, time: r.time, endDate: r.endDate, title: r.title,
    who: r.who, memo: r.memo, color: r.color, createdBy: r.createdBy, updatedAt: r.updatedAt
  };
}

/** list 응답용 — 읽기만 하고 시트가 없으면 [] (시트를 만들지 않음) */
function readSchedules_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_SCHEDULE);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var vals = sh.getRange(2, 1, last - 1, SCHEDULE_HEADERS.length).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = scheduleRowToRecord_(vals[i], i + 2);
    if (!r.id || !r.date || !r.title) continue;
    out.push(publicSchedule_(r));
  }
  return out;
}

/** 스케줄 1행 upsert — id 가 있으면 그 행을 갱신, 없으면 새 id 로 추가 */
function saveSchedule_(body) {
  var s = body.schedule || {};
  var date = normDate_(s.date);
  if (!date) return { ok: false, error: 'date(YYYY-MM-DD) 가 필요합니다.' };
  var title = String(s.title === undefined || s.title === null ? '' : s.title).replace(/\s+/g, ' ').trim().slice(0, 60);
  if (!title) return { ok: false, error: 'title(일정 제목)이 필요합니다.' };
  var time = normTime_(s.time);
  var endDate = normDate_(s.endDate);
  if (endDate && endDate < date) endDate = date;
  var who = scheduleWho_(s.who);
  var memo = String(s.memo === undefined || s.memo === null ? '' : s.memo).trim().slice(0, 200);
  var color = normColor_(s.color);
  var createdBy = String(s.createdBy === undefined || s.createdBy === null ? '' : s.createdBy).trim().slice(0, 20) || '부모님앱';
  var updatedAt = new Date().toISOString();

  var sh = getNewSheet_(SHEET_SCHEDULE, SCHEDULE_HEADERS);
  // v8: 클라이언트 생성 임시 id(예: sch_lq3k9a_x7f2)도 그대로 채택 → 재시도해도 같은 행을 갱신(중복 0)
  var incomingId = normScheduleId_(s.id);
  var id = incomingId || newId_('s');
  var row = findRowById_(sh, id);
  var isNew = row < 0;
  var target = isNew ? sh.getLastRow() + 1 : row;
  sh.getRange(target, 1).setNumberFormat('@').setValue(id);
  sh.getRange(target, 2).setNumberFormat('@').setValue(date);
  sh.getRange(target, 3).setNumberFormat('@').setValue(time);
  sh.getRange(target, 4).setNumberFormat('@').setValue(endDate);
  sh.getRange(target, 5, 1, 4).setValues([[title, who, memo, color]]);
  sh.getRange(target, 9).setNumberFormat('@').setValue(createdBy);
  sh.getRange(target, 10).setNumberFormat('@').setValue(updatedAt);
  var rec = { id: id, date: date, time: time, endDate: endDate, title: title, who: who, memo: memo, color: color, createdBy: createdBy, updatedAt: updatedAt };
  return { ok: true, action: 'saveSchedule', id: id, new: isNew, schedule: rec, serverTime: new Date().toISOString() };
}

/**
 * v8 — 클라이언트가 미리 만들어 보낸 스케줄 id 정리.
 *  - 시트 셀에 '@' 문자열로 저장하므로 안전 문자([A-Za-z0-9_.:-])만 남기고 최대 64자로 자른다.
 *  - 남는 값이 4자 미만이면 '' → 서버가 새 id(s…)를 만든다.
 *  - 같은 id 로 다시 보내면 saveSchedule_ 의 findRowById_ 가 기존 행을 찾아 덮어쓰므로 중복 생성이 없다.
 */
function normScheduleId_(v) {
  var s = String(v === undefined || v === null ? '' : v).trim();
  if (!s) return '';
  if (!/^[A-Za-z0-9_.:-]+$/.test(s)) s = s.replace(/[^A-Za-z0-9_.:-]/g, '');
  if (s.length > 64) s = s.slice(0, 64);
  return s.length >= 4 ? s : '';
}

function deleteSchedule_(body) {
  var id = String(body.id === undefined || body.id === null ? '' : body.id).trim();
  if (!id) return { ok: false, error: 'id 가 필요합니다.' };
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_SCHEDULE);
  if (!sh) return { ok: true, action: 'deleteSchedule', id: id, deleted: 0, serverTime: new Date().toISOString() };
  var row = findRowById_(sh, id);
  if (row < 0) return { ok: true, action: 'deleteSchedule', id: id, deleted: 0, serverTime: new Date().toISOString() };
  sh.deleteRow(row);
  return { ok: true, action: 'deleteSchedule', id: id, deleted: 1, serverTime: new Date().toISOString() };
}

/* ═══════════════════════════════════════════════════════════════════════
 * v8 — 단어장 Words (앱 재설치 없이 새 단어 추가)
 *   - Words : id | date | word | pos | pron | meaning | exEn | exKo | formsJson | tip | defEn | dialog | createdAt
 *   - GET  ?action=words : 60초 스크립트 캐시(words_v1) · 읽기 전용(시트 없으면 [] · 만들지 않음)
 *   - POST saveWord      : id 가 있으면 그 행, 없으면 같은 단어(소문자) 행을 갱신, 둘 다 없으면 새 id(w…)로 추가
 *   - POST deleteWord    : id 또는 word 로 한 줄 삭제
 *   ※ 기존 Records·Config·DeviceUsage·Allowance·StudyLog·PCUsage·FamilySchedule·Location* 및 list 응답은 무변경
 * ═══════════════════════════════════════════════════════════════════════ */

/** 단어 id 정리 — 클라이언트 임시 id(w…)도 그대로 채택 (normScheduleId_ 와 같은 안전 규칙) */
function normWordId_(v) {
  return normScheduleId_(v);
}

/** 단어·문자열 정리 — 제어문자 제거 · 공백 정리 · 길이 제한 */
function cleanWordText_(v, maxLen) {
  var s = String(v === undefined || v === null ? '' : v)
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, ' ')
    .replace(/\r\n?/g, '\n');
  if (maxLen === 40) s = s.replace(/\s+/g, ' ');
  return s.trim().slice(0, maxLen || 200);
}

/** formsJson 문자열 → { past, ing, pl, deriv } 객체 (해석 불가 → {}) */
function parseWordForms_(v) {
  var out = {};
  var s = String(v === undefined || v === null ? '' : v).trim();
  if (!s) return out;
  if (s.charAt(0) !== '{') return out;
  try {
    var o = JSON.parse(s);
    if (!o || typeof o !== 'object') return out;
    var keys = ['past', 'ing', 'pl', 'deriv'];
    for (var i = 0; i < keys.length; i++) {
      var val = o[keys[i]];
      if (val !== undefined && val !== null && String(val).trim() !== '') out[keys[i]] = String(val).trim().slice(0, 200);
    }
  } catch (e) {}
  return out;
}

/** forms 입력(forms 객체 또는 formsJson 문자열) → 저장할 formsJson 문자열 (past/ing/pl/deriv 만) */
function normWordFormsJson_(w) {
  var src = {};
  if (w && typeof w.forms === 'object' && w.forms !== null) {
    var f = w.forms;
    if (f.past !== undefined) src.past = f.past;
    if (f.ing !== undefined) src.ing = f.ing;
    if (f.pl !== undefined) src.pl = f.pl;
    if (f.deriv !== undefined) src.deriv = f.deriv;
  } else if (w && w.formsJson !== undefined) {
    src = parseWordForms_(w.formsJson);
  }
  var out = {};
  var keys = ['past', 'ing', 'pl', 'deriv'];
  for (var i = 0; i < keys.length; i++) {
    var val = src[keys[i]];
    if (val !== undefined && val !== null) {
      var t = String(val).replace(/[\u0000-\u001F\u007F]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 200);
      if (t) out[keys[i]] = t;
    }
  }
  return JSON.stringify(out);
}

function wordRowToRecord_(v, rowIndex) {
  var formsJson = String(v[8] === undefined || v[8] === null ? '' : v[8]).trim();
  return {
    rowIndex: rowIndex,
    id: String(v[0] === undefined || v[0] === null ? '' : v[0]).trim(),
    date: normDate_(v[1]),
    word: String(v[2] === undefined || v[2] === null ? '' : v[2]).trim(),
    pos: String(v[3] === undefined || v[3] === null ? '' : v[3]).trim(),
    pron: String(v[4] === undefined || v[4] === null ? '' : v[4]).trim(),
    meaning: String(v[5] === undefined || v[5] === null ? '' : v[5]).trim(),
    exEn: String(v[6] === undefined || v[6] === null ? '' : v[6]).trim(),
    exKo: String(v[7] === undefined || v[7] === null ? '' : v[7]).trim(),
    formsJson: formsJson,
    tip: String(v[9] === undefined || v[9] === null ? '' : v[9]).trim(),
    defEn: String(v[10] === undefined || v[10] === null ? '' : v[10]).trim(),
    dialog: String(v[11] === undefined || v[11] === null ? '' : v[11]).trim(),
    createdAt: isoCell_(v[12])
  };
}

function publicWord_(r) {
  return {
    id: r.id, date: r.date, word: r.word, pos: r.pos, pron: r.pron, meaning: r.meaning,
    exEn: r.exEn, exKo: r.exKo, forms: parseWordForms_(r.formsJson), formsJson: r.formsJson,
    tip: r.tip, defEn: r.defEn, dialog: r.dialog, createdAt: r.createdAt
  };
}

/** ?action=words 응답용 — 읽기만 하고 시트가 없으면 [] (시트를 만들지 않음) */
function readWords_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_WORDS);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var cols = Math.min(WORD_HEADERS.length, Math.max(1, sh.getMaxColumns()));
  var vals = sh.getRange(2, 1, last - 1, cols).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = wordRowToRecord_(vals[i], i + 2);
    if (!r.id || !r.word) continue;
    out.push(publicWord_(r));
  }
  return out;
}

/** GET ?action=words — 60초 캐시. { ok, action:'words', count, words[], serverTime } */
function handleWords_() {
  var cached = wordCacheGet_();
  if (cached) {
    try {
      var o = JSON.parse(cached);
      if (o && o.ok === true) {
        o.serverTime = new Date().toISOString();
        return o;
      }
    } catch (e) {}
  }
  var words = readWords_();
  var payload = { ok: true, action: 'words', count: words.length, words: words, serverTime: new Date().toISOString() };
  wordCachePut_(JSON.stringify(payload));
  return payload;
}

/** 단어(소문자)로 행 찾기 — 없으면 -1 (중복 단어 방지) */
function findWordRowByWord_(sh, word) {
  var target = String(word || '').trim().toLowerCase();
  if (!target) return -1;
  var last = sh.getLastRow();
  if (last < 2) return -1;
  var vals = sh.getRange(2, 1, last - 1, Math.min(WORD_HEADERS.length, Math.max(1, sh.getMaxColumns()))).getValues();
  for (var i = 0; i < vals.length; i++) {
    if (String(vals[i][2] === undefined || vals[i][2] === null ? '' : vals[i][2]).trim().toLowerCase() === target) return i + 2;
  }
  return -1;
}

/** POST saveWord — id · 같은 단어(소문자) 순으로 기존 행을 찾아 갱신, 없으면 새 id(w…)로 추가 */
function saveWord_(body) {
  var w = body.word || body.entry || {};
  var word = cleanWordText_(w.word, 40);
  if (!word) return { ok: false, error: 'word(영단어)가 필요합니다.' };
  var date = normDate_(w.date) || kstNowDate_();
  var pos = cleanWordText_(w.pos, 20);
  var pron = cleanWordText_(w.pron, 40);
  var meaning = cleanWordText_(w.meaning, 200);
  var exEn = cleanWordText_(w.exEn, 300);
  var exKo = cleanWordText_(w.exKo, 300);
  var tip = cleanWordText_(w.tip, 300);
  var defEn = cleanWordText_(w.defEn, 300);
  var dialog = cleanWordText_(w.dialog, 600);
  var formsJson = normWordFormsJson_(w);

  var sh = getNewSheet_(SHEET_WORDS, WORD_HEADERS);
  var incomingId = normWordId_(w.id);
  var row = incomingId ? findRowById_(sh, incomingId) : -1;
  if (row < 0) row = findWordRowByWord_(sh, word);
  var isNew = row < 0;
  var id;
  if (isNew) id = incomingId || newId_('w');
  else id = String(sh.getRange(row, 1).getValue() || '').trim();
  var nowIso = new Date().toISOString();
  var createdAt;
  if (!isNew) createdAt = isoCell_(sh.getRange(row, 13).getValue()) || normIso_(w.createdAt) || nowIso;
  else createdAt = normIso_(w.createdAt) || nowIso;

  var target = isNew ? sh.getLastRow() + 1 : row;
  if (sh.getMaxColumns() < WORD_HEADERS.length) {
    sh.insertColumnsAfter(sh.getMaxColumns(), WORD_HEADERS.length - sh.getMaxColumns());
  }
  sh.getRange(target, 1, 1, WORD_HEADERS.length)
    .setNumberFormat('@')
    .setValues([[id, date, word, pos, pron, meaning, exEn, exKo, formsJson, tip, defEn, dialog, createdAt]]);
  var rec = {
    id: id, date: date, word: word, pos: pos, pron: pron, meaning: meaning, exEn: exEn, exKo: exKo,
    formsJson: formsJson, tip: tip, defEn: defEn, dialog: dialog, createdAt: createdAt
  };
  return { ok: true, action: 'saveWord', id: id, new: isNew, word: publicWord_(rec), serverTime: nowIso };
}

/** POST deleteWord — id 우선, 없으면 word(소문자) 로 한 줄 삭제 */
function deleteWord_(body) {
  var id = String(body.id === undefined || body.id === null ? '' : body.id).trim();
  var word = cleanWordText_(body.word, 40);
  if (!id && !word) return { ok: false, error: 'id 또는 word 가 필요합니다.' };
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_WORDS);
  if (!sh) return { ok: true, action: 'deleteWord', deleted: 0, ids: [], serverTime: new Date().toISOString() };
  var last = sh.getLastRow();
  var del = [];
  var hitIds = [];
  if (last >= 2) {
    var cols = Math.min(WORD_HEADERS.length, Math.max(1, sh.getMaxColumns()));
    var vals = sh.getRange(2, 1, last - 1, cols).getValues();
    var target = word.toLowerCase();
    for (var i = 0; i < vals.length; i++) {
      var cid = String(vals[i][0] === undefined || vals[i][0] === null ? '' : vals[i][0]).trim();
      var cw = String(vals[i][2] === undefined || vals[i][2] === null ? '' : vals[i][2]).trim().toLowerCase();
      var hit = id ? (cid === id) : (cw === target);
      if (hit) { del.push(i + 2); hitIds.push(cid); }
    }
  }
  deleteRows_(sh, del);
  return { ok: true, action: 'deleteWord', deleted: del.length, ids: hitIds, serverTime: new Date().toISOString() };
}

/* ═══════════════════════════════════════════════════════════════════════
 * v7 — 위치 · 동선 (LocationCurrent · LocationLog)
 *   - POST saveLocation         : 항상 LocationCurrent 1행 upsert(key=kid|device) + appendLog:true 일 때만 LocationLog append
 *   - GET  ?action=locations    : locationCurrent 전체 + date(기본 오늘 KST)·선택 kid 로 거른 locationLog  (읽기 전용 · 시트 없으면 [] · 만들지 않음)
 *   - POST deleteLocationDate   : 날짜(선택 kid)의 LocationLog 행 삭제 (정리용)
 *   - POST deleteLocationCurrent: kid·device(선택)의 LocationCurrent 행 삭제 (정리용)
 *   기존 Records·Config·DeviceUsage·Allowance·StudyLog·PCUsage·FamilySchedule 은 건드리지 않습니다.
 * ═══════════════════════════════════════════════════════════════════════ */

/** 기기 이름 정규화 — '태블릿' 또는 '폰' */
function normLocDevice_(v) {
  return String(v === undefined || v === null ? '' : v).trim() === '태블릿' ? '태블릿' : '폰';
}

/** KST 기준 지금 날짜(yyyy-MM-dd) / 시각(HH:mm:ss) */
function kstNowDate_() {
  return Utilities.formatDate(new Date(), TZ_KST, 'yyyy-MM-dd');
}
function kstNowTime_() {
  return Utilities.formatDate(new Date(), TZ_KST, 'HH:mm:ss');
}

/** "9:05:07" · "09:05:07" · "09:05" → "HH:mm:ss" (초 없으면 :00), 해석 불가 → '' */
function normTimeSec_(v) {
  var s = String(v === undefined || v === null ? '' : v).trim();
  var m = s.match(/^(\d{1,2}):(\d{2})(?::(\d{2}))?$/);
  if (!m) return '';
  var h = Number(m[1]);
  var mi = Number(m[2]);
  var se = m[3] === undefined ? 0 : Number(m[3]);
  if (h < 0 || h > 23 || mi < 0 || mi > 59 || se < 0 || se > 59) return '';
  return ('0' + h).slice(-2) + ':' + ('0' + mi).slice(-2) + ':' + ('0' + se).slice(-2);
}

/** 소수 1자리 반올림 (좌표 정밀도 유지 · acc/speed 정리) */
function round1_(n) {
  return Math.round(Number(n) * 10) / 10;
}

function locCurrentRowToRecord_(v, rowIndex) {
  var battery = Number(v[7]);
  return {
    rowIndex: rowIndex,
    key: String(v[0] === undefined || v[0] === null ? '' : v[0]).trim(),
    kid: String(v[1] === undefined || v[1] === null ? '' : v[1]).trim(),
    device: normLocDevice_(v[2]),
    lat: Number(v[3]),
    lng: Number(v[4]),
    acc: Number(v[5]) || 0,
    speed: Number(v[6]) || 0,
    battery: (isFinite(battery) && battery >= 0) ? Math.min(100, Math.round(battery)) : -1,
    moving: parseBool_(v[8]),
    updatedAt: isoCell_(v[9])
  };
}

function publicLocCurrent_(r) {
  return {
    key: r.key, kid: r.kid, device: r.device, lat: r.lat, lng: r.lng,
    acc: r.acc, speed: r.speed, battery: r.battery, moving: r.moving, updatedAt: r.updatedAt
  };
}

function locLogRowToRecord_(v, rowIndex) {
  var battery = Number(v[9]);
  return {
    rowIndex: rowIndex,
    id: String(v[0] === undefined || v[0] === null ? '' : v[0]).trim(),
    date: normDate_(v[1]),
    time: normTimeSec_(v[2]) || String(v[2] === undefined || v[2] === null ? '' : v[2]).trim(),
    kid: String(v[3] === undefined || v[3] === null ? '' : v[3]).trim(),
    device: normLocDevice_(v[4]),
    lat: Number(v[5]),
    lng: Number(v[6]),
    acc: Number(v[7]) || 0,
    speed: Number(v[8]) || 0,
    battery: (isFinite(battery) && battery >= 0) ? Math.min(100, Math.round(battery)) : -1,
    kind: String(v[10] === undefined || v[10] === null ? '' : v[10]).trim() === 'stay' ? 'stay' : 'move',
    createdAt: isoCell_(v[11])
  };
}

function publicLocLog_(r) {
  return {
    id: r.id, date: r.date, time: r.time, kid: r.kid, device: r.device,
    lat: r.lat, lng: r.lng, acc: r.acc, speed: r.speed, battery: r.battery, kind: r.kind, createdAt: r.createdAt
  };
}

/** LocationCurrent 읽기 — 시트가 없으면 [] (읽기 전용 · 시트를 만들지 않음) */
function readLocationCurrent_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_LOCNOW);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var cols = Math.min(LOCNOW_HEADERS.length, Math.max(1, sh.getMaxColumns()));
  var vals = sh.getRange(2, 1, last - 1, cols).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = locCurrentRowToRecord_(vals[i], i + 2);
    if (!r.key || !r.kid || !isFinite(r.lat) || !isFinite(r.lng)) continue;
    out.push(publicLocCurrent_(r));
  }
  return out;
}

/** LocationLog 읽기 — date(YYYY-MM-DD) 로 거르고 선택 kid 필터 · 시트 없으면 [] */
function readLocationLog_(date, kid) {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_LOCLOG);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var startRow = Math.max(2, last - LOC_LOG_READ_MAX + 1);
  var cols = Math.min(LOCLOG_HEADERS.length, Math.max(1, sh.getMaxColumns()));
  var vals = sh.getRange(startRow, 1, last - startRow + 1, cols).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = locLogRowToRecord_(vals[i], startRow + i);
    if (!r.id || !r.date) continue;
    if (date && r.date !== date) continue;
    if (kid && r.kid !== kid) continue;
    out.push(publicLocLog_(r));
  }
  // 시각(HH:mm:ss) 오름차순 — 늦게 도착한 기록이 있어도 시간순 동선으로 돌려줍니다
  out.sort(function (a, b) {
    if (a.time !== b.time) return a.time < b.time ? -1 : 1;
    if (a.createdAt !== b.createdAt) return a.createdAt < b.createdAt ? -1 : 1;
    if (a.kid !== b.kid) return a.kid < b.kid ? -1 : 1;
    if (a.device !== b.device) return a.device < b.device ? -1 : 1;
    return 0;
  });
  return out;
}

/** GET ?action=locations — { ok, action, date, kid, current[], log[], serverTime } */
function handleLocations_(params) {
  var p = params || {};
  var date = normDate_(p.date) || kstNowDate_();
  var kid = String(p.kid === undefined || p.kid === null ? '' : p.kid).trim();
  if (KIDS.indexOf(kid) < 0) kid = '';
  return {
    ok: true, action: 'locations', date: date, kid: kid,
    current: readLocationCurrent_(),
    log: readLocationLog_(date, kid),
    serverTime: new Date().toISOString()
  };
}

/** LocationCurrent 에 key(kid|device) 행 upsert */
function upsertLocationCurrent_(sh, rec) {
  var key = rec.kid + '|' + rec.device;
  var row = findRowById_(sh, key);
  var isNew = row < 0;
  var target = isNew ? sh.getLastRow() + 1 : row;
  sh.getRange(target, 1).setNumberFormat('@').setValue(key);
  sh.getRange(target, 2, 1, 8).setValues([[
    rec.kid, rec.device, rec.lat, rec.lng, rec.acc, rec.speed, rec.battery, rec.moving
  ]]);
  sh.getRange(target, 10).setNumberFormat('@').setValue(rec.updatedAt);
  return isNew;
}

/** POST saveLocation — 최신 핀 upsert(+appendLog 시 LocationLog append) */
function saveLocation_(body) {
  var kid = String(body.kid === undefined || body.kid === null ? '' : body.kid).trim();
  if (KIDS.indexOf(kid) < 0) return { ok: false, error: 'unknown kid: ' + kid };
  var device = normLocDevice_(body.device);
  var lat = Number(body.lat);
  var lng = Number(body.lng);
  if (!isFinite(lat) || !isFinite(lng)) return { ok: false, error: 'lat, lng 가 필요합니다.' };
  if (lat < -90 || lat > 90 || lng < -180 || lng > 180) return { ok: false, error: 'lat, lng 범위가 잘못되었습니다.' };
  var acc = Number(body.acc);
  if (!isFinite(acc) || acc < 0) acc = 0;
  acc = round1_(Math.min(100000, acc));
  var speed = Number(body.speed);
  if (!isFinite(speed) || speed < 0) speed = 0;
  speed = round1_(Math.min(1000, speed));
  var battery = Number(body.battery);
  battery = (isFinite(battery) && battery >= 0) ? Math.min(100, Math.round(battery)) : -1;
  var moving = parseBool_(body.moving);
  var nowIso = new Date().toISOString();
  var updatedAt = normIso_(body.updatedAt) || nowIso;

  var cur = { kid: kid, device: device, lat: lat, lng: lng, acc: acc, speed: speed, battery: battery, moving: moving, updatedAt: updatedAt };
  var nowSh = getNewSheet_(SHEET_LOCNOW, LOCNOW_HEADERS);
  if (nowSh.getMaxColumns() < LOCNOW_HEADERS.length) {
    nowSh.insertColumnsAfter(nowSh.getMaxColumns(), LOCNOW_HEADERS.length - nowSh.getMaxColumns());
  }
  var curNew = upsertLocationCurrent_(nowSh, cur);
  cur.key = kid + '|' + device;

  var logged = false;
  var logRec = null;
  if (boolish_(body.appendLog)) {
    var date = normDate_(body.date) || Utilities.formatDate(new Date(updatedAt), TZ_KST, 'yyyy-MM-dd');
    var time = normTimeSec_(body.time) || Utilities.formatDate(new Date(updatedAt), TZ_KST, 'HH:mm:ss');
    var kind = String(body.kind === undefined || body.kind === null ? '' : body.kind).trim().toLowerCase() === 'stay' ? 'stay' : 'move';
    var incomingId = String(body.id === undefined || body.id === null ? '' : body.id).trim();
    var id = /^[A-Za-z0-9_-]{4,40}$/.test(incomingId) ? incomingId : newId_('l');
    var logSh = getNewSheet_(SHEET_LOCLOG, LOCLOG_HEADERS);
    if (logSh.getMaxColumns() < LOCLOG_HEADERS.length) {
      logSh.insertColumnsAfter(logSh.getMaxColumns(), LOCLOG_HEADERS.length - logSh.getMaxColumns());
    }
    var createdAt = nowIso;
    var target = logSh.getLastRow() + 1;
    logSh.getRange(target, 1).setNumberFormat('@').setValue(id);
    logSh.getRange(target, 2).setNumberFormat('@').setValue(date);
    logSh.getRange(target, 3).setNumberFormat('@').setValue(time);
    logSh.getRange(target, 4, 1, 8).setValues([[kid, device, lat, lng, acc, speed, battery, kind]]);
    logSh.getRange(target, 12).setNumberFormat('@').setValue(createdAt);
    logged = true;
    logRec = {
      id: id, date: date, time: time, kid: kid, device: device,
      lat: lat, lng: lng, acc: acc, speed: speed, battery: battery, kind: kind, createdAt: createdAt
    };
  }
  return {
    ok: true, action: 'saveLocation', new: curNew, current: cur,
    logged: logged, log: logRec, serverTime: nowIso
  };
}

/** POST deleteLocationDate — 날짜(선택 kid)의 LocationLog 행 삭제 */
function deleteLocationDate_(body) {
  var date = normDate_(body.date);
  if (!date) return { ok: false, error: 'date(YYYY-MM-DD) 가 필요합니다.' };
  var kid = String(body.kid === undefined || body.kid === null ? '' : body.kid).trim();
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_LOCLOG);
  if (!sh) return { ok: true, action: 'deleteLocationDate', date: date, kid: kid, deleted: 0, serverTime: new Date().toISOString() };
  var last = sh.getLastRow();
  var del = [];
  if (last >= 2) {
    var cols = Math.min(LOCLOG_HEADERS.length, Math.max(1, sh.getMaxColumns()));
    var vals = sh.getRange(2, 1, last - 1, cols).getValues();
    for (var i = 0; i < vals.length; i++) {
      var r = locLogRowToRecord_(vals[i], i + 2);
      if (r.date !== date) continue;
      if (kid && r.kid !== kid) continue;
      del.push(i + 2);
    }
  }
  deleteRows_(sh, del);
  return { ok: true, action: 'deleteLocationDate', date: date, kid: kid, deleted: del.length, serverTime: new Date().toISOString() };
}

/** POST deleteLocationCurrent — kid·device(선택)의 LocationCurrent 행 삭제 (정리용) */
function deleteLocationCurrent_(body) {
  var kid = String(body.kid === undefined || body.kid === null ? '' : body.kid).trim();
  var deviceRaw = String(body.device === undefined || body.device === null ? '' : body.device).trim();
  var device = deviceRaw ? normLocDevice_(deviceRaw) : '';
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_LOCNOW);
  if (!sh) return { ok: true, action: 'deleteLocationCurrent', kid: kid, device: device, deleted: 0, serverTime: new Date().toISOString() };
  var last = sh.getLastRow();
  var del = [];
  if (last >= 2) {
    var cols = Math.min(LOCNOW_HEADERS.length, Math.max(1, sh.getMaxColumns()));
    var vals = sh.getRange(2, 1, last - 1, cols).getValues();
    for (var i = 0; i < vals.length; i++) {
      var r = locCurrentRowToRecord_(vals[i], i + 2);
      if (kid && r.kid !== kid) continue;
      if (device && r.device !== device) continue;
      del.push(i + 2);
    }
  }
  deleteRows_(sh, del);
  return { ok: true, action: 'deleteLocationCurrent', kid: kid, device: device, deleted: del.length, serverTime: new Date().toISOString() };
}
