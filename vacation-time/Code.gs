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
 *  - Records : date | kid | minutes | overMin | exactChips | payoutChips | paid | updatedAt | confirmed
 *      ※ 예전 8열(date~updatedAt)만 있던 시트는 'confirmed' 열을 9열(J)에 자동으로 덧붙입니다.
 *        기존 행은 confirmed 값이 비어 있으므로 '미확정'으로 읽힙니다(필요하면 아빠가 다시 확정).
 *  - Config  : key | value   (freeMin=180, chipPer30=500, payoutMode=round100)
 *  - DeviceUsage : date | kid | device | minutes | deviceId | model | appVersion | updatedAt
 *      ※ 안드로이드 앱 「핸드폰 사용시간」이 기기(폰/태블릿)별 실제 사용시간을 보내는 별도 시트.
 *        정산표 Records 와 완전히 별개로 쌓입니다. (첫 saveDeviceUsage 때 자동 생성)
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
 * ※ 코드를 고친 뒤에는 [배포] → [배포 관리] → 수정(연필) → 버전: 새 버전 → [배포] 로 다시 배포해야 반영됩니다.
 *   (이렇게 하면 배포 URL/ID가 바뀌지 않습니다!)
 */

var SHEET_RECORDS = 'Records';
var SHEET_CONFIG = 'Config';
var REC_HEADERS = ['date', 'kid', 'minutes', 'overMin', 'exactChips', 'payoutChips', 'paid', 'updatedAt', 'confirmed'];
var LEGACY_REC_HEADER_COUNT = 8; // confirmed 이전 버전의 열 개수
var CONFIG_HEADERS = ['key', 'value'];
var KIDS = ['이산', '이서', '이설', '이수', '이솔'];
var DEFAULT_CONFIG = { freeMin: 180, chipPer30: 500, payoutMode: 'round100' };

/* ── 안드로이드 앱 「핸드폰 사용시간」이 보내는 기기별 사용시간 시트 (정산표 Records 와 별개!) ── */
var SHEET_DEVICE = 'DeviceUsage';
var DEVICE_HEADERS = ['date', 'kid', 'device', 'minutes', 'deviceId', 'model', 'appVersion', 'updatedAt'];
var DEVICE_TYPES = ['폰', '태블릿'];

/* ───────────────────────────── GET ───────────────────────────── */

/** GET ?action=list (기본): 전체 기록·설정 JSON / ?action=ping: 연결 확인 */
function doGet(e) {
  try {
    var action = (e && e.parameter && e.parameter.action) || 'list';
    if (action === 'ping') {
      return jsonOut_({ ok: true, pong: true, serverTime: new Date().toISOString() });
    }
    if (action !== 'list') {
      return jsonOut_({ ok: false, error: 'unknown action: ' + action });
    }
    return jsonOut_({
      ok: true,
      records: readRecords_(),
      config: readConfig_(),
      deviceUsage: readDeviceUsage_(),
      serverTime: new Date().toISOString()
    });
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
      return jsonOut_({ ok: true, action: action, config: next, serverTime: new Date().toISOString() });
    }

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

      return jsonOut_({ ok: true, action: action, date: date, confirmed: hasConfirmFlag ? (body.confirmed === true) : null, records: readRecordsForDate_(sh, date), serverTime: new Date().toISOString() });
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
      var dmin = Math.max(0, Math.round(Number(body.minutes) || 0));
      var dsh = getSheet_(SHEET_DEVICE, DEVICE_HEADERS);
      dsh.getRange(1, 1, Math.max(dsh.getMaxRows(), 1000), 1).setNumberFormat('@');
      var rec = upsertDeviceUsage_(dsh, {
        date: dd, kid: dk, device: dv, minutes: dmin,
        deviceId: String(body.deviceId || '').slice(0, 64),
        model: String(body.model || '').slice(0, 64),
        appVersion: String(body.appVersion || '').slice(0, 24),
        updatedAt: new Date().toISOString()
      });
      return jsonOut_({ ok: true, action: action, record: rec, serverTime: new Date().toISOString() });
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
      return jsonOut_({ ok: true, action: action, record: readRecordAtRow_(sh, hit.rowIndex), serverTime: new Date().toISOString() });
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
      return jsonOut_({ ok: true, action: action, record: readRecordAtRow_(sh, hit4.rowIndex), serverTime: new Date().toISOString() });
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
      return jsonOut_({ ok: true, action: action, deleted: del.length, serverTime: new Date().toISOString() });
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

/** 예전 8열(date~updatedAt) 시트에 confirmed 헤더(9열)를 자동으로 덧붙입니다. */
function ensureRecordHeaders_(sh) {
  var have = sh.getRange(1, 1, 1, REC_HEADERS.length).getValues()[0];
  for (var i = 0; i < LEGACY_REC_HEADER_COUNT; i++) {
    if (String(have[i] === undefined || have[i] === null ? '' : have[i]).trim() !== REC_HEADERS[i]) return;
  }
  if (String(have[8] === undefined || have[8] === null ? '' : have[8]).trim() !== REC_HEADERS[8]) {
    sh.getRange(1, 9).setValue(REC_HEADERS[8]).setFontWeight('bold');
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
    confirmed: parseBool_(v[8])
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
    confirmed: r.confirmed, updatedAt: r.updatedAt
  };
}

function readRecords_() {
  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var rows = readRecordRows_(sh);
  var out = [];
  for (var i = 0; i < rows.length; i++) out.push(publicRecord_(rows[i]));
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
  var vals = [rec.date, rec.kid, rec.minutes, rec.overMin, rec.exactChips, rec.payoutChips, rec.paid, rec.updatedAt, rec.confirmed];
  var hit = findRecordRow_(sh, rec.date, rec.kid);
  var row = hit.rowIndex > 0 ? hit.rowIndex : sh.getLastRow() + 1;
  // 날짜 셀만 문자열(@) 서식으로 고정하고 나머지 열은 원래 타입(숫자·불리언) 그대로 저장
  sh.getRange(row, 1).setNumberFormat('@').setValue(String(rec.date));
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

/* ─────────────────── 안드로이드 앱 기기별 사용시간 (DeviceUsage) ─────────────────── */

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
    updatedAt: v[7] instanceof Date ? v[7].toISOString() : String(v[7] || '')
  };
}

/**
 * list 응답용 — 기기별 자동 수신(DeviceUsage) 기록을 시트 맨 아래(최근) 400행까지 돌려줍니다.
 *  [{ date, kid, device, minutes, updatedAt }]
 *  ※ 읽기만 하고 DeviceUsage 시트가 아직 없으면 빈 배열(시트를 만들지 않음).
 */
function readDeviceUsage_() {
  var sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_DEVICE);
  if (!sh) return [];
  var last = sh.getLastRow();
  if (last < 2) return [];
  var startRow = Math.max(2, last - 399);
  var vals = sh.getRange(startRow, 1, last - startRow + 1, DEVICE_HEADERS.length).getValues();
  var out = [];
  for (var i = 0; i < vals.length; i++) {
    var r = deviceUsageRowToRecord_(vals[i], startRow + i);
    if (!r.date || !r.kid) continue;
    var dev = (r.device === '태블릿') ? '태블릿' : '폰';
    out.push({ date: r.date, kid: r.kid, device: dev, minutes: r.minutes, updatedAt: r.updatedAt });
  }
  return out;
}

/** (날짜, 아이, 기기) 행 찾기 — 없으면 rowIndex: -1 */
function findDeviceUsageRow_(sh, date, kid, device) {
  var last = sh.getLastRow();
  if (last < 2) return { rowIndex: -1 };
  var vals = sh.getRange(2, 1, last - 1, DEVICE_HEADERS.length).getValues();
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
  sh.getRange(row, 2, 1, DEVICE_HEADERS.length - 1)
    .setValues([[rec.kid, rec.device, rec.minutes, rec.deviceId, rec.model, rec.appVersion, rec.updatedAt]]);
  var out = {};
  for (var k in rec) if (k !== 'rowIndex') out[k] = rec[k];
  return out;
}
