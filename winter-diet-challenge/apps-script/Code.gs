/**
 * 겨울방학 챌린지 — 구글 시트 실시간 동기화 백엔드 (Google Apps Script)
 * ================================================================
 * 아빠·딸이 같은 구글 시트 하나를 저장소처럼 함께 쓰는 아주 작은 API입니다.
 *
 * [배포 방법 — 처음 1분이면 끝나요]
 *  1. https://sheets.new 를 열어 새 Google 스프레드시트를 만듭니다. (이름 예: 겨울방학 챌린지)
 *  2. 시트 상단 메뉴에서 [확장 프로그램] → [Apps Script] 를 클릭합니다.
 *  3. 편집기에 있던 기본 코드를 모두 지우고, 이 파일(Code.gs) 전체를 붙여넣고 저장(Ctrl+S)합니다.
 *  4. 오른쪽 위 [배포] → [새 배포] 를 클릭합니다.
 *     - 왼쪽 톱니(⚙ 선택 유형) → [웹 앱] 선택
 *     - 설명: 아무거나 (예: 겨울방학 챌린지 동기화)
 *     - 실행 계정: 나 (내 계정)
 *     - 액세스 권한: **모든 사용자**  ← 꼭!! (딸이 구글 로그인 없이도 접근할 수 있어야 해요)
 *  5. [배포] 클릭 → 처음 한 번 권한 승인 창이 뜨면 [액세스 승인] → 계정 선택 →
 *     "확인되지 않은 앱" 경고가 나오면 [고급] → [계정으로 이동(안전하지 않음)] → [허용].
 *  6. 배포 완료 화면에서 **웹 앱 URL**(https://script.google.com/macros/s/…/exec)을 복사합니다.
 *  7. 겨울방학 챌린지 앱 상단의 [동기화] 버튼 → 복사한 주소 붙여넣기 → [연결 테스트] → [저장].
 *  8. [공유 링크 복사] 를 눌러 카톡으로 딸에게 보내면, 딸은 크롬에서 링크만 눌러도 바로 연동됩니다!
 *
 * [시트 구성 — 자동으로 만들어집니다]
 *  - entries  시트 : key(예: daughter:2026-12-28) | value(JSON) | updatedAt
 *  - profiles 시트 : key(예: daughter / dad)      | value(JSON) | updatedAt
 *
 * ※ 코드를 고친 뒤에는 [배포] → [배포 관리] → 수정(연필) → 버전: 새 버전 → [배포] 로 다시 배포해야 반영됩니다.
 */

var SHEET_ENTRIES = 'entries';
var SHEET_PROFILES = 'profiles';
var HEADERS = ['key', 'value', 'updatedAt'];

/** GET ?action=pull (기본): entries·profiles 전체를 JSON으로 돌려줍니다. ?action=ping: 연결 확인용 */
function doGet(e) {
  try {
    var action = (e && e.parameter && e.parameter.action) || 'pull';
    if (action === 'ping') {
      return jsonOut_({ ok: true, pong: true, serverTime: new Date().toISOString() });
    }
    var entries = readSheetAsMap_(SHEET_ENTRIES);
    var profiles = readSheetAsMap_(SHEET_PROFILES);
    return jsonOut_({
      ok: true,
      entries: entries,
      profiles: profiles,
      serverTime: new Date().toISOString()
    });
  } catch (err) {
    return jsonOut_({ ok: false, error: String(err && err.message ? err.message : err) });
  }
}

/** POST: body = { type: "entry" | "profile", key: "...", value: {...} } → 해당 시트에 upsert */
function doPost(e) {
  var lock = LockService.getScriptLock();
  try {
    // 아빠·딸이 동시에 저장해도 행이 겹치지 않도록 잠금
    lock.waitLock(15000);

    var body = {};
    try {
      body = JSON.parse((e && e.postData && e.postData.contents) || '{}');
    } catch (parseErr) {
      return jsonOut_({ ok: false, error: 'invalid JSON body' });
    }

    var type = body.type;
    var key = String(body.key || '').trim();
    var value = body.value;
    if ((type !== 'entry' && type !== 'profile') || !key || value === undefined || value === null) {
      return jsonOut_({ ok: false, error: 'type(entry|profile), key, value 가 필요합니다.' });
    }

    var sheetName = type === 'entry' ? SHEET_ENTRIES : SHEET_PROFILES;
    var updatedAt = (value && typeof value === 'object' && value.updatedAt)
      ? String(value.updatedAt)
      : new Date().toISOString();

    upsertRow_(sheetName, key, JSON.stringify(value), updatedAt);

    return jsonOut_({
      ok: true,
      type: type,
      key: key,
      updatedAt: updatedAt,
      serverTime: new Date().toISOString()
    });
  } catch (err) {
    return jsonOut_({ ok: false, error: String(err && err.message ? err.message : err) });
  } finally {
    try { lock.releaseLock(); } catch (ignore) {}
  }
}

/** JSON 응답 (CORS 안전 — 브라우저 fetch에서 바로 읽을 수 있음) */
function jsonOut_(obj) {
  return ContentService
    .createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}

/** 시트를 가져오고, 없으면 헤더와 함께 새로 만듭니다. */
function getSheet_(name) {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var sh = ss.getSheetByName(name);
  if (!sh) sh = ss.insertSheet(name);

  if (sh.getLastRow() === 0) {
    sh.getRange(1, 1, 1, HEADERS.length).setValues([HEADERS]).setFontWeight('bold');
    sh.setFrozenRows(1);
  } else {
    var a1 = String(sh.getRange(1, 1).getValue()).trim();
    if (a1 !== 'key') {
      sh.insertRowBefore(1);
      sh.getRange(1, 1, 1, HEADERS.length).setValues([HEADERS]).setFontWeight('bold');
      sh.setFrozenRows(1);
    }
  }
  return sh;
}

/** key → value(JSON 객체) 맵으로 시트 전체를 읽습니다. */
function readSheetAsMap_(name) {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var sh = ss.getSheetByName(name);
  var map = {};
  if (!sh || sh.getLastRow() < 2) return map;

  var rows = sh.getRange(2, 1, sh.getLastRow() - 1, 3).getValues();
  for (var i = 0; i < rows.length; i++) {
    var key = String(rows[i][0] || '').trim();
    if (!key) continue;
    var val = rows[i][1];
    if (typeof val === 'string' && val.trim() !== '') {
      try { val = JSON.parse(val); } catch (ignore) { /* 문자열 그대로 두기 */ }
    }
    if (val === '' || val === null) continue;
    map[key] = val;
  }
  return map;
}

/** 같은 key 행이 있으면 value·updatedAt만 갱신, 없으면 맨 아래에 추가합니다. */
function upsertRow_(name, key, valueStr, updatedAt) {
  var sh = getSheet_(name);
  var lastRow = sh.getLastRow();
  if (lastRow >= 2) {
    var keys = sh.getRange(2, 1, lastRow - 1, 1).getValues();
    for (var i = 0; i < keys.length; i++) {
      if (String(keys[i][0]).trim() === key) {
        sh.getRange(i + 2, 2, 1, 2).setValues([[valueStr, updatedAt]]);
        return;
      }
    }
  }
  sh.appendRow([key, valueStr, updatedAt]);
}
