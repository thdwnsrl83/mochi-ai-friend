/**
 * 송이네 키오스크 — 장부 · 우리집 간식 메뉴판 · CCTV 사진 구글 시트 + 드라이브 동기화 백엔드
 * ================================================================================
 * 집안 태블릿·아빠 폰 어디서 열어도 같은 장부·메뉴판·CCTV 인증샷을 보게 해 주는 작은 API입니다.
 *
 * [처음 준비 — 새 스프레드시트에 붙이기]
 *  1. https://sheets.new 를 열어 새 Google 스프레드시트를 만들고 이름을 「송이네 키오스크」로 바꿉니다.
 *  2. 시트 상단 메뉴 [확장 프로그램] → [Apps Script] 를 클릭합니다.
 *  3. 편집기에 있던 기본 코드를 모두 지우고, 이 파일(Code.gs) 전체를 붙여넣고 저장(Ctrl+S)합니다.
 *  4. 오른쪽 위 [배포] → [새 배포]
 *     - 왼쪽 톱니(⚙ 선택 유형) → [웹 앱]
 *     - 설명: 아무거나 (예: 송이네 키오스크 동기화)
 *     - 실행 계정: 나 (내 계정)
 *     - 액세스 권한: **모든 사용자**  ← 꼭!!
 *  5. [배포] → 처음 한 번 권한 승인([액세스 승인] → 계정 → [고급] → [계정으로 이동(안전하지 않음)] → [허용]).
 *  6. 배포 완료 화면에서 **웹 앱 URL**(https://script.google.com/macros/s/…/exec)을 복사합니다.
 *  7. 키오스크 주소 끝에 ?api=<웹 앱 URL> 을 붙여 열면 자동 연결되고, ⚙ 설정에서도 붙여넣을 수 있습니다.
 *
 * [시트 구성 — 코드가 자동으로 만듭니다]
 *  - Records : id | date | time | kid | itemsJson | totalChips | paidChips | changeChips | changeBreakdown | photoId | photoUrl | updatedAt
 *  - Snacks  : code | name | origPrice | chipPrice | updatedAt      (우리집 간식 메뉴판 — 1~3자리 간편 번호 포함)
 *  - Config  : key | value
 *  - PCBalance : kid | remainingSec | updatedAt | pc   (PC방 컨트롤러 남은 시간 공유 — 첫 조회/저장 때 자동 생성)
 *  - Google 드라이브 폴더 「송이네 키오스크 CCTV」 자동 생성 → 인증샷(≤20KB JPEG) 저장.
 *    ※ 사진 파일은 공개 공유하지 않습니다. 앱은 doGet?action=photo&id=… 로만 읽습니다.
 *
 * [API]
 *  GET  ?action=ping                       → { ok, pong, serverTime }
 *  GET  ?action=pull                       → { ok, records:[…], snacks:[…], config:{…} }
 *  GET  ?action=photo&id=<Drive file id>   → { ok, id, dataUrl:'data:image/jpeg;base64,…' }
 *  GET  ?action=pcBalances                 → { ok, balances:{ '이산':{ remainingSec, updatedAt, pc }, … } }
 *  POST { action:'add'|'update', record }  → 기록 upsert (같은 id면 덮어씀)
 *  POST { action:'delete', id }            → 기록 삭제 (+ 연결된 드라이브 사진 휴지통)
 *  POST { action:'uploadPhoto', id, data } → 사진(dataURL) 드라이브 저장 → 그 기록에 photoId 연결
 *  POST { action:'saveSnack', snack }      → 메뉴판 upsert ({ code, name, origPrice, chipPrice, updatedAt })
 *  POST { action:'deleteSnack', code }     → 메뉴판 삭제
 *  POST { action:'savePCBalance', balance } → 아이별 남은 시간 저장 (최신 updatedAt만 반영, 예전 요청은 skipped)
 *
 *  🔗 정산표 자동 연동 (2027-01-02) — 「핸드폰&태블릿」 결제(ptChips>0) 저장 시:
 *    · 정산 날짜 = 기록의 settleDate(아이앱 정산일)와 유효하면 그 날짜, 없으면 결제일 전날
 *      (itemsJson.settleDate 에 저장하고, readRecords_ 결과에 settleDate 키로 돌려줍니다)
 *    · 저장 직후 vacation-time 배포에 POST { action:'kioskSync', date:<정산 날짜>, kid:<who>, record:<방금 저장한 기록> } 를 보내
 *      Records 의 paid · kioskPaid · shortage · kioskAt 을 자동으로 갱신합니다(실패해도 기록 저장은 성공).
 *      ※ 방금 저장한 기록은 같은 실행의 쓰기가 다른 실행에 바로 안 보일 수 있어 record 로 함께 넘깁니다.
 *    · 응답에 kioskSync:{ ok, date, kid, result } 가 추가됩니다. 기존 필드·동작은 그대로입니다.
 *
 * ※ 코드를 고친 뒤에는 [배포] → [배포 관리] → 수정(연필) → 버전: 새 버전 → [배포] 로 다시 배포해야 반영됩니다.
 */

var SHEET_RECORDS = 'Records';
var SHEET_SNACKS = 'Snacks';
var SHEET_CONFIG = 'Config';
var REC_HEADERS = ['id', 'date', 'time', 'kid', 'itemsJson', 'totalChips', 'paidChips', 'changeChips', 'changeBreakdown', 'photoId', 'photoUrl', 'updatedAt'];
var SNACK_HEADERS = ['code', 'name', 'origPrice', 'chipPrice', 'updatedAt'];
var CONFIG_HEADERS = ['key', 'value'];
var SHEET_PC_BALANCE = 'PCBalance';
var PCBAL_HEADERS = ['kid', 'remainingSec', 'updatedAt', 'pc'];
var DRIVE_FOLDER_NAME = '송이네 키오스크 CCTV';
var TZ = 'Asia/Seoul';
var CHIP_NAMES = { '100': '검정', '200': '하양', '300': '파랑', '400': '빨강', '500': '초록' };
var MAX_PHOTO_BYTES = 400 * 1024;   // 320px JPEG(~20KB)의 넉넉한 상한
var SCHEMA_VERSION = '1';

/* ── 정산표(핸드폰사용시간 정산기 · vacation-time) 자동 연동 ──
 * 「핸드폰&태블릿」 결제(ptChips > 0)를 저장하면 그 정산 날짜로 kioskSync 를 보내 Records 를 갱신합니다. */
var VACATION_API_URL = 'https://script.google.com/macros/s/AKfycbw_p1zPCKOoIur41IWCtdn_pHqg8jIwzX6GdRLKE2XQZkvxO3okWrXbck1w-YwNGBKfcQ/exec';
var KIOSK_SYNC_TRIES = 2;

/* ───────────────────────────── GET ───────────────────────────── */

function doGet(e) {
  try {
    var action = (e && e.parameter && e.parameter.action) || 'pull';
    if (action === 'ping') {
      return jsonOut_({ ok: true, pong: true, serverTime: new Date().toISOString() });
    }
    if (action === 'photo') {
      return jsonOut_(readPhoto_(String((e && e.parameter && e.parameter.id) || '').trim()));
    }
    if (action === 'pcBalances') {
      return jsonOut_({ ok: true, balances: readPcBalances_(), serverTime: new Date().toISOString() });
    }
    if (action === 'pull') {
      return jsonOut_({
        ok: true,
        records: readRecords_(),
        snacks: readSnacks_(),
        config: readConfig_(),
        serverTime: new Date().toISOString()
      });
    }
    return jsonOut_({ ok: false, error: 'unknown action: ' + action });
  } catch (err) {
    return jsonOut_({ ok: false, error: String(err && err.message ? err.message : err) });
  }
}

/* ───────────────────────────── POST ───────────────────────────── */

function doPost(e) {
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(20000);
    var body = {};
    try {
      body = JSON.parse((e && e.postData && e.postData.contents) || '{}');
    } catch (parseErr) {
      return jsonOut_({ ok: false, error: 'invalid JSON body' });
    }
    var action = String(body.action || '');

    if (action === 'add' || action === 'update') {
      return jsonOut_(saveRecord_(body.record || {}));
    }
    if (action === 'delete') {
      return jsonOut_(deleteRecord_(String(body.id || '')));
    }
    if (action === 'uploadPhoto') {
      return jsonOut_(uploadPhoto_(String(body.id || ''), String(body.data || '')));
    }
    if (action === 'saveSnack') {
      return jsonOut_(saveSnack_(body.snack || {}));
    }
    if (action === 'deleteSnack') {
      return jsonOut_(deleteSnack_(String(body.code || '')));
    }
    if (action === 'savePCBalance') {
      return jsonOut_(savePcBalance_(body.balance || {}));
    }
    return jsonOut_({ ok: false, error: 'unknown action: ' + action });
  } catch (err) {
    return jsonOut_({ ok: false, error: String(err && err.message ? err.message : err) });
  } finally {
    try { lock.releaseLock(); } catch (e2) {}
  }
}

/* ───────────────────────────── 응답 ───────────────────────────── */

function jsonOut_(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}

/* ───────────────────────────── 시트 준비 ───────────────────────────── */

function ss_() {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  if (ss) return ss;
  var id = PropertiesService.getScriptProperties().getProperty('spreadsheetId');
  if (id) return SpreadsheetApp.openById(id);
  throw new Error('스프레드시트를 찾을 수 없어요');
}

/** 시트 이름으로 가져오고, 없으면 헤더와 함께 만든다. */
function getSheet_(name, headers) {
  var ss = ss_();
  var sh = ss.getSheetByName(name);
  if (!sh) sh = ss.insertSheet(name);
  ensureHeaders_(sh, headers);
  cleanupDefaultSheet_(ss);
  return sh;
}

function ensureHeaders_(sh, headers) {
  if (sh.getLastRow() === 0) {
    sh.getRange(1, 1, 1, headers.length).setValues([headers]);
    sh.getRange(1, 1, 1, headers.length).setFontWeight('bold');
    sh.setFrozenRows(1);
  }
}

/** 새 시트에 자동으로 생기는 빈 기본 시트(Sheet1)는 정리한다. (비어 있을 때만) */
function cleanupDefaultSheet_(ss) {
  try {
    if (ss.getSheets().length <= 1) return;
    var def = ss.getSheetByName('Sheet1') || ss.getSheetByName('시트1');
    if (def && def.getLastRow() === 0) {
      // Records/Snacks/Config 시트가 생긴 뒤에만 지워 안전하다 (비어 있을 때만)
      ss.deleteSheet(def);
    }
  } catch (e) {}
}

function findRowByCol_(sh, col, value) {
  var last = sh.getLastRow();
  if (last < 2) return -1;
  var vals = sh.getRange(2, col, last - 1, 1).getValues();
  for (var i = vals.length - 1; i >= 0; i--) {
    if (String(vals[i][0]) === value) return i + 2;
  }
  return -1;
}

/* 웹 앱 실행 환경에서는 instanceof Date 가 false 로 나올 수 있어 getTime/toString 으로 판별한다 */
function isDate_(v) {
  return !!(v && typeof v.getTime === 'function' && Object.prototype.toString.call(v) === '[object Date]');
}

function cellStr_(v, fmt) {
  if (isDate_(v)) return Utilities.formatDate(new Date(v.getTime()), TZ, fmt || 'yyyy-MM-dd');
  return String(v == null ? '' : v).trim();
}

function cellIso_(v) {
  if (isDate_(v)) return new Date(v.getTime()).toISOString();
  return String(v == null ? '' : v).trim();
}

/* ───────────────────────────── Config ───────────────────────────── */

function readConfig_() {
  var out = { schemaVersion: SCHEMA_VERSION, photoFolderName: DRIVE_FOLDER_NAME };
  var sh = getSheet_(SHEET_CONFIG, CONFIG_HEADERS);
  var last = sh.getLastRow();
  if (last < 2) return out;
  var vals = sh.getRange(2, 1, last - 1, 2).getValues();
  for (var i = 0; i < vals.length; i++) {
    var k = String(vals[i][0] || '').trim();
    if (k) out[k] = String(vals[i][1] == null ? '' : vals[i][1]);
  }
  return out;
}

function setConfig_(key, value) {
  var sh = getSheet_(SHEET_CONFIG, CONFIG_HEADERS);
  var row = findRowByCol_(sh, 1, key);
  if (row > 0) {
    sh.getRange(row, 2).setValue(String(value));
  } else {
    sh.getRange(sh.getLastRow() + 1, 1, 1, 2).setValues([[key, String(value)]]);
  }
}

/* ───────────────────────────── Records ───────────────────────────── */

function normMinutes_(arr) {
  var out = [0, 0, 0, 0];
  if (Array.isArray(arr)) {
    for (var i = 0; i < 4; i++) {
      var m = Math.round(Number(arr[i]) || 0);
      if (m < 0) m = 0;
      out[i] = m;
    }
  }
  return out;
}

function changeTotal_(change) {
  var total = 0;
  if (change && typeof change === 'object') {
    var keys = Object.keys(change);
    for (var i = 0; i < keys.length; i++) {
      var v = Number(keys[i]) || 0;
      var n = Math.floor(Number(change[keys[i]]) || 0);
      if (v > 0 && n > 0) total += v * n;
    }
  }
  return total;
}

function changeBreakdown_(change) {
  var parts = [];
  if (change && typeof change === 'object') {
    var keys = Object.keys(change).sort(function (a, b) { return Number(a) - Number(b); });
    for (var i = 0; i < keys.length; i++) {
      var n = Math.floor(Number(change[keys[i]]) || 0);
      if (n <= 0) continue;
      var name = CHIP_NAMES[String(keys[i])] || String(keys[i]);
      parts.push(name + ' ' + Number(keys[i]) + '×' + n);
    }
  }
  return parts.join(', ');
}

function saveRecord_(rec) {
  var id = String(rec.id || '').trim();
  if (!/^[A-Za-z0-9_-]{4,64}$/.test(id)) return { ok: false, error: 'id가 올바르지 않아요' };
  var date = String(rec.date || '');
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return { ok: false, error: 'date(YYYY-MM-DD)가 필요해요' };
  var who = String(rec.who || '').trim().slice(0, 20);
  if (!who) return { ok: false, error: 'who(이름)가 필요해요' };

  var ts = Number(rec.ts) || Date.parse(String(rec.updatedAt || '')) || Date.now();
  var minutes = normMinutes_(rec.minutes);
  var ptChips = Math.max(0, Math.round(Number(rec.ptChips) || 0));
  var snacks = Array.isArray(rec.snacks) ? rec.snacks : [];
  var chips = [0, 0, 0, 0, 0];
  if (Array.isArray(rec.chips)) {
    for (var c = 0; c < 5; c++) chips[c] = Math.max(0, Math.min(99, Math.floor(Number(rec.chips[c]) || 0)));
  }
  var change = {};
  if (rec.change && typeof rec.change === 'object' && !Array.isArray(rec.change)) {
    var ck = Object.keys(rec.change);
    for (var i = 0; i < ck.length; i++) {
      var n = Math.floor(Number(rec.change[ck[i]]) || 0);
      if (n > 0) change[String(ck[i])] = Math.min(99, n);
    }
  }
  var items = { ts: ts, minutes: minutes, ptChips: ptChips, snacks: snacks, chips: chips, change: change };
  // settleDate: 아이앱 정산 화면에서 넘어온 정산일(없으면 비움 → 결제일 전날로 계산). 예전 기록·다른 앱 저장은 기존 값 유지
  var settleDate = String(rec.settleDate || '').trim();
  if (!/^\d{4}-\d{2}-\d{2}$/.test(settleDate) || settleDate > date) settleDate = '';
  var totalChips = Math.max(0, Math.round(Number(rec.needed) || 0));
  var paidChips = Math.max(0, Math.round(Number(rec.paid) || 0));
  var updatedAt = typeof rec.updatedAt === 'string' && rec.updatedAt ? rec.updatedAt : new Date(ts).toISOString();

  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var row = findRowByCol_(sh, 1, id);
  var oldPhotoId = '', oldPhotoUrl = '', oldSettleDate = '';
  if (row > 0) {
    var old = sh.getRange(row, 10, 1, 2).getValues()[0];
    oldPhotoId = String(old[0] || '');
    oldPhotoUrl = String(old[1] || '');
    try {
      var oldItems = JSON.parse(String(sh.getRange(row, 5).getValue() || '{}'));
      var osd = String(oldItems && oldItems.settleDate || '');
      if (/^\d{4}-\d{2}-\d{2}$/.test(osd) && osd <= date) oldSettleDate = osd;
    } catch (eOld) {}
  }
  if (!settleDate) settleDate = oldSettleDate;   // 부모님 앱 수정(settleDate 미전송)에서도 기존 정산일 보존
  if (settleDate) items.settleDate = settleDate;
  var photoId = String(rec.photoId || oldPhotoId || '');
  var photoUrl = String(rec.photoUrl || oldPhotoUrl || '');

  var timeStr = Utilities.formatDate(new Date(ts), TZ, 'HH:mm');
  var vals = [id, date, timeStr, who, JSON.stringify(items), totalChips, paidChips, changeTotal_(change), changeBreakdown_(change), photoId, photoUrl, updatedAt];
  var target = row > 0 ? row : sh.getLastRow() + 1;
  sh.getRange(target, 2, 1, 2).setNumberFormat('@');           // date·time 열은 항상 문자열로 고정
  sh.getRange(target, 1, 1, REC_HEADERS.length).setValues([vals]);
  // 🔗 핸드폰&태블릿 결제면 정산표 자동 연동 — 실패해도 기록 저장은 성공
  //    ※ 방금 저장한 이 기록은 같은 실행 안의 쓰기가 아직 다른 실행(pull)에 안 보일 수 있어서, 기록 내용을 함께 넘긴다.
  var kioskSync = null;
  if (ptChips > 0) {
    kioskSync = syncKioskSettlement_(kioskTargetDateOf_(date, settleDate), who, id, {
      id: id, date: date, who: who, ptChips: ptChips, paid: paidChips, settleDate: settleDate, ts: ts, updatedAt: updatedAt
    });
  }
  return { ok: true, id: id, row: target, new: row < 0, photoId: photoId, kioskSync: kioskSync, serverTime: new Date().toISOString() };
}

function deleteRecord_(id) {
  if (!id) return { ok: false, error: 'id가 필요해요' };
  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var row = findRowByCol_(sh, 1, id);
  if (row < 0) return { ok: true, id: id, deleted: false };
  var photoId = String(sh.getRange(row, 10).getValue() || '');
  sh.deleteRow(row);
  var photoTrashed = false;
  if (photoId) photoTrashed = trashFile_(photoId);
  return { ok: true, id: id, deleted: true, photoTrashed: photoTrashed, serverTime: new Date().toISOString() };
}

function readRecords_() {
  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var last = sh.getLastRow();
  var out = [];
  if (last < 2) return out;
  var vals = sh.getRange(2, 1, last - 1, REC_HEADERS.length).getValues();
  for (var i = 0; i < vals.length; i++) {
    var v = vals[i];
    var id = String(v[0] || '').trim();
    if (!id) continue;
    var items = {};
    try { items = JSON.parse(String(v[4] || '{}')) || {}; } catch (e) { items = {}; }
    var date = cellStr_(v[1], 'yyyy-MM-dd');
    var time = cellStr_(v[2], 'HH:mm');
    var ts = Number(items.ts) || Date.parse(date + 'T' + (time || '00:00') + ':00+09:00') || 0;
    out.push({
      id: id,
      date: date,
      time: time,
      ts: ts,
      who: String(v[3] || '').trim(),
      minutes: normMinutes_(items.minutes),
      ptChips: Math.max(0, Math.round(Number(items.ptChips) || 0)),
      settleDate: (/^\d{4}-\d{2}-\d{2}$/.test(String(items.settleDate || '')) ? String(items.settleDate) : ''),
      snacks: Array.isArray(items.snacks) ? items.snacks : [],
      chips: Array.isArray(items.chips) ? items.chips : [0, 0, 0, 0, 0],
      change: (items.change && typeof items.change === 'object') ? items.change : {},
      needed: Number(v[5]) || 0,
      paid: Number(v[6]) || 0,
      changeChips: Number(v[7]) || 0,
      changeBreakdown: String(v[8] || ''),
      photoId: String(v[9] || ''),
      photoUrl: String(v[10] || ''),
      updatedAt: cellStr_(v[11], 'yyyy-MM-dd HH:mm:ss')
    });
  }
  out.sort(function (a, b) { return (a.ts || 0) - (b.ts || 0); });
  return out;
}

/* ───────────────────────────── 정산표 자동 연동 (vacation-time kioskSync) ─────────────────────────────
 * 「핸드폰&태블릿」 결제(ptChips > 0)가 저장되면 그 정산 날짜의 정산표 Records 를 갱신해 달라고
 * vacation-time 배포로 kioskSync 를 보냅니다. (vacation-time 이 chip-ledger ?action=pull 로 장부를 직접 읽어 계산)
 *   · 정산 날짜: settleDate(아이앱 정산일)가 결제일과 같거나 이전이면 그 날짜, 없으면 결제일 전날
 *   · 실패해도 기록 저장은 성공하며 응답의 kioskSync.ok=false 로 알려 줍니다(2회까지 재시도).
 *   · UrlFetchApp 은 POST 의 302 리다이렉트를 GET 으로 바꿔 버리므로 followRedirects:false 로 받아
 *     Location 을 GET 으로 한 번 더 읽는다.
 */
function addDaysStr_(date, delta) {
  var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(date || ''));
  if (!m) return '';
  var d = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3])));
  d.setUTCDate(d.getUTCDate() + delta);
  return d.getUTCFullYear() + '-' + ('0' + (d.getUTCMonth() + 1)).slice(-2) + '-' + ('0' + d.getUTCDate()).slice(-2);
}

function kioskTargetDateOf_(date, settleDate) {
  var d = String(date || '');
  if (!/^\d{4}-\d{2}-\d{2}$/.test(d)) return '';
  var sd = String(settleDate || '');
  if (/^\d{4}-\d{2}-\d{2}$/.test(sd) && sd <= d) return sd;
  return addDaysStr_(d, -1);
}

/** vacation-time 으로 JSON POST → 응답 JSON (302 리다이렉트는 Location 을 GET 으로 따라가 읽는다) */
function postToVacation_(payload) {
  var res = UrlFetchApp.fetch(VACATION_API_URL, {
    method: 'post',
    contentType: 'text/plain;charset=utf-8',
    payload: JSON.stringify(payload),
    followRedirects: false,
    muteHttpExceptions: true
  });
  var code = res.getResponseCode();
  if (code >= 300 && code < 400) {
    var headers = res.getHeaders() || {};
    var loc = headers['Location'] || headers['location'] || '';
    if (!loc) return { ok: false, error: 'redirect ' + code + ' without Location' };
    res = UrlFetchApp.fetch(loc, { method: 'get', muteHttpExceptions: true });
    code = res.getResponseCode();
  }
  if (code !== 200) return { ok: false, error: 'HTTP ' + code };
  try {
    return JSON.parse(res.getContentText());
  } catch (e) {
    return { ok: false, error: 'invalid json response' };
  }
}

function syncKioskSettlement_(targetDate, kid, recordId, recordLite) {
  if (!targetDate) return { ok: false, skipped: true, error: 'no target date' };
  var payload = { action: 'kioskSync', date: targetDate, kid: kid, source: 'chip-ledger', recordId: recordId || '', record: recordLite || null };
  var last = null;
  for (var attempt = 0; attempt < KIOSK_SYNC_TRIES; attempt++) {
    try {
      var j = postToVacation_(payload);
      if (j && j.ok === true) {
        var mine = null;
        var ups = j.updated || [];
        for (var i = 0; i < ups.length; i++) {
          if (ups[i] && ups[i].kid === kid) { mine = ups[i]; break; }
        }
        return { ok: true, date: targetDate, kid: kid, result: mine, attempts: attempt + 1 };
      }
      last = j || { ok: false, error: 'empty response' };
    } catch (e) {
      last = { ok: false, error: String(e && e.message ? e.message : e) };
    }
  }
  return { ok: false, date: targetDate, kid: kid, error: (last && last.error) || 'kiosk sync failed', attempts: KIOSK_SYNC_TRIES };
}

/* ───────────────────────────── 드라이브 CCTV 사진 ───────────────────────────── */

function getCctvFolder_() {
  var props = PropertiesService.getScriptProperties();
  var fid = props.getProperty('cctvFolderId');
  if (fid) {
    try {
      var f = DriveApp.getFolderById(fid);
      if (!f.isTrashed()) return f;
    } catch (e) {}
  }
  var it = DriveApp.getFoldersByName(DRIVE_FOLDER_NAME);
  var folder = it.hasNext() ? it.next() : DriveApp.createFolder(DRIVE_FOLDER_NAME);
  props.setProperty('cctvFolderId', folder.getId());
  try { setConfig_('photoFolderId', folder.getId()); } catch (e2) {}
  return folder;
}

function trashFile_(fileId) {
  if (!fileId) return false;
  try {
    var f = DriveApp.getFileById(fileId);
    if (!f.isTrashed()) f.setTrashed(true);
    return true;
  } catch (e) { return false; }
}

function uploadPhoto_(id, dataUrl) {
  if (!id) return { ok: false, error: 'id가 필요해요' };
  var m = /^data:(image\/(?:jpeg|jpg|png|webp));base64,([A-Za-z0-9+\/=\r\n]+)$/.exec(dataUrl);
  if (!m) return { ok: false, error: '사진 형식이 올바르지 않아요 (data:image/jpeg;base64,…)' };
  var mime = m[1] === 'image/jpg' ? 'image/jpeg' : m[1];
  var bytes;
  try { bytes = Utilities.base64Decode(m[2].replace(/[\r\n]/g, '')); } catch (e) { return { ok: false, error: 'base64 디코딩 실패' }; }
  if (!bytes || !bytes.length) return { ok: false, error: '사진 데이터가 비어 있어요' };
  if (bytes.length > MAX_PHOTO_BYTES) return { ok: false, error: '사진이 너무 커요 (' + bytes.length + ' bytes)' };

  var sh = getSheet_(SHEET_RECORDS, REC_HEADERS);
  var row = findRowByCol_(sh, 1, id);
  if (row < 0) return { ok: false, error: '기록을 먼저 저장해 주세요 (record not found)' };
  var oldId = String(sh.getRange(row, 10).getValue() || '');

  var folder = getCctvFolder_();
  var ext = mime === 'image/png' ? '.png' : mime === 'image/webp' ? '.webp' : '.jpg';
  var blob = Utilities.newBlob(bytes, mime, 'cctv_' + id + ext);
  var file = folder.createFile(blob);
  file.setDescription('송이네 키오스크 CCTV 인증샷 · ' + id);
  var photoId = file.getId();
  var photoUrl = 'https://drive.google.com/file/d/' + photoId + '/view';
  sh.getRange(row, 10, 1, 2).setValues([[photoId, photoUrl]]);
  if (oldId && oldId !== photoId) trashFile_(oldId);   // 같은 기록의 예전 사진은 휴지통
  return { ok: true, id: id, photoId: photoId, photoUrl: photoUrl, bytes: bytes.length, serverTime: new Date().toISOString() };
}

function readPhoto_(id) {
  if (!id) return { ok: false, error: 'id가 필요해요' };
  try {
    var file = DriveApp.getFileById(id);
    if (file.isTrashed()) return { ok: false, error: '삭제된 사진이에요', trashed: true };
    var blob = file.getBlob();
    var dataUrl = 'data:' + blob.getContentType() + ';base64,' + Utilities.base64Encode(blob.getBytes());
    return { ok: true, id: id, name: file.getName(), dataUrl: dataUrl };
  } catch (e) {
    return { ok: false, error: '사진을 찾을 수 없어요' };
  }
}

/* ───────────────────────────── Snacks (우리집 간식 메뉴판) ───────────────────────────── */

function saveSnack_(sn) {
  var code = String(sn.code == null ? '' : sn.code).trim().slice(0, 40);
  if (!code) return { ok: false, error: 'code(바코드 또는 간편 번호)가 필요해요' };
  var name = String(sn.name == null ? '' : sn.name).replace(/\s+/g, ' ').trim().slice(0, 24);
  if (!name) return { ok: false, error: 'name(간식 이름)이 필요해요' };
  var origPrice = Math.max(0, Math.round(Number(sn.origPrice) || 0));
  var chipPrice = Math.round(Number(sn.chipPrice) || 0);
  if (!(chipPrice >= 100 && chipPrice <= 3000)) return { ok: false, error: 'chipPrice는 100~3000 사이여야 해요' };
  var updatedAt = (typeof sn.updatedAt === 'string' && sn.updatedAt) ? sn.updatedAt : new Date().toISOString();

  var sh = getSheet_(SHEET_SNACKS, SNACK_HEADERS);
  var row = findRowByCol_(sh, 1, code);
  var target = row > 0 ? row : sh.getLastRow() + 1;
  sh.getRange(target, 1).setNumberFormat('@');   // code(바코드)는 문자열 그대로
  sh.getRange(target, 1, 1, SNACK_HEADERS.length).setValues([[code, name, origPrice, chipPrice, updatedAt]]);
  return { ok: true, code: code, row: target, new: row < 0, serverTime: new Date().toISOString() };
}

function deleteSnack_(code) {
  code = String(code == null ? '' : code).trim();
  if (!code) return { ok: false, error: 'code가 필요해요' };
  var sh = getSheet_(SHEET_SNACKS, SNACK_HEADERS);
  var row = findRowByCol_(sh, 1, code);
  if (row < 0) return { ok: true, code: code, deleted: false };
  sh.deleteRow(row);
  return { ok: true, code: code, deleted: true, serverTime: new Date().toISOString() };
}

function readSnacks_() {
  var sh = getSheet_(SHEET_SNACKS, SNACK_HEADERS);
  var last = sh.getLastRow();
  var out = [];
  if (last < 2) return out;
  var vals = sh.getRange(2, 1, last - 1, SNACK_HEADERS.length).getValues();
  for (var i = 0; i < vals.length; i++) {
    var v = vals[i];
    var code = String(v[0] == null ? '' : v[0]).trim();
    var name = String(v[1] == null ? '' : v[1]).trim();
    if (!code || !name) continue;
    out.push({
      code: code,
      name: name,
      origPrice: Math.max(0, Math.round(Number(v[2]) || 0)),
      chipPrice: Math.round(Number(v[3]) || 0),
      updatedAt: cellIso_(v[4])
    });
  }
  return out;
}

/* ───────────────────────────── PCBalance (PC방 컨트롤러 남은 시간 공유) ─────────────────────────────
 * PC 1~3대가 「아이별 남은 시간(초)」을 한 칸에 모아 주고받습니다. 기존 장부·간식·CCTV 로직은 그대로입니다.
 *
 *  GET  ?action=pcBalances
 *        → { ok:true, balances:{ '이산': { remainingSec, updatedAt, pc }, … }, serverTime }
 *  POST { action:'savePCBalance', balance:{ kid, remainingSec, updatedAt, pc } }
 *        → 더 최신 updatedAt 이면 { ok:true, balance:{ kid, remainingSec, updatedAt, pc }, serverTime }
 *        → 같거나 오래된 updatedAt 이면 덮어쓰지 않고 { ok:true, skipped:true, balance:<기존 값>, serverTime }
 *
 * 시트 PCBalance — kid | remainingSec | updatedAt | pc   (첫 조회/저장 때 헤더만 자동 생성, 더미 행 없음)
 * 저장은 doPost 가 이미 잡은 LockService 스크립트 잠금 안에서 실행됩니다.
 */

function pcbMs_(v) {
  if (isDate_(v)) return v.getTime();
  var s = String(v == null ? '' : v).trim();
  if (!s) return 0;
  var t = Date.parse(s);
  return isNaN(t) ? 0 : t;
}

function pcbRowToBalance_(v) {
  var sec = Number(v[1]);
  if (!isFinite(sec)) sec = 0;
  return {
    kid: String(v[0] == null ? '' : v[0]).trim(),
    remainingSec: Math.max(0, Math.round(sec)),
    updatedAt: cellIso_(v[2]),
    pc: String(v[3] == null ? '' : v[3]).trim()
  };
}

function readPcBalances_() {
  var sh = getSheet_(SHEET_PC_BALANCE, PCBAL_HEADERS);
  var last = sh.getLastRow();
  var out = {};
  if (last < 2) return out;
  var vals = sh.getRange(2, 1, last - 1, PCBAL_HEADERS.length).getValues();
  for (var i = 0; i < vals.length; i++) {
    var b = pcbRowToBalance_(vals[i]);
    if (!b.kid) continue;
    out[b.kid] = { remainingSec: b.remainingSec, updatedAt: b.updatedAt, pc: b.pc };
  }
  return out;
}

function savePcBalance_(bal) {
  bal = (bal && typeof bal === 'object') ? bal : {};
  var kid = String(bal.kid == null ? '' : bal.kid).replace(/\s+/g, ' ').trim().slice(0, 20);
  if (!kid) return { ok: false, error: 'kid(이름)가 필요해요' };
  var secNum = Number(bal.remainingSec);
  if (!isFinite(secNum)) secNum = 0;
  var remainingSec = Math.max(0, Math.round(secNum));
  var nowIso = new Date().toISOString();
  var rawUpd = (typeof bal.updatedAt === 'string') ? bal.updatedAt.trim() : '';
  var inMs = pcbMs_(rawUpd);
  var updatedAt = inMs > 0 ? new Date(inMs).toISOString() : nowIso;
  inMs = pcbMs_(updatedAt) || inMs;
  var pc = String(bal.pc == null ? '' : bal.pc).trim().slice(0, 20);

  var sh = getSheet_(SHEET_PC_BALANCE, PCBAL_HEADERS);
  var row = findRowByCol_(sh, 1, kid);
  if (row > 0) {
    var existing = pcbRowToBalance_(sh.getRange(row, 1, 1, PCBAL_HEADERS.length).getValues()[0]);
    if (pcbMs_(existing.updatedAt) >= inMs) {
      return { ok: true, skipped: true, balance: existing, serverTime: nowIso };   // 예전 요청은 최신 값을 덮어쓰지 않음
    }
  }
  var saved = { kid: kid, remainingSec: remainingSec, updatedAt: updatedAt, pc: pc };
  var target = row > 0 ? row : sh.getLastRow() + 1;
  sh.getRange(target, 1).setNumberFormat('@');        // kid
  sh.getRange(target, 3, 1, 2).setNumberFormat('@');  // updatedAt · pc 는 글자 그대로
  sh.getRange(target, 1, 1, PCBAL_HEADERS.length).setValues([[kid, remainingSec, updatedAt, pc]]);
  return { ok: true, balance: saved, serverTime: nowIso };
}
