package com.songi.timetracker

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 사용시간 정산 시트(vacation-time) Apps Script 와 통신.
 *
 * 요청/응답 형식 (vacation-time/Code.gs 와 동일한 규칙):
 *  - GET  ?action=list   → { ok, records[], config{freeMin,chipPer30,payoutMode}, deviceUsage[], serverTime }
 *  - POST (본문 JSON, Content-Type text/plain) → { ok, ... } / { ok:false, error }
 *
 * 쓰기(write) action 은 코드와 정확히 같은 모양으로만 보낸다:
 *  - saveDeviceUsage : 앱 전용 기기별 사용시간 → DeviceUsage 시트 (정산표 Records 와 별개)
 *                      POST { action:'saveDeviceUsage', date, kid, device, minutes, deviceId, model, appVersion,
 *                             apps:[{app,sec,inst,del}], timeline:[{s,e,app,sec,k?}] }
 *                      → (날짜·아이·기기) 1행 upsert. Records(정산표)는 절대 건드리지 않는다.
 *                      v2.5: apps(앱별 합계 상위 40개) · timeline(시간순 구간 최대 80개)도 함께 보낸다.
 *                            보낼 앱/구간이 없으면 그 필드는 빼고 보내서 서버가 기존 값을 유지하게 한다.
 *                      v2.3: 최종 전송(sendDeviceUsage, markSent O)과 별개로, 하루 중 누적 시간을 조용히 upsert 하는
 *                            shareDeviceUsage(전송 완료 표시 X)도 같은 action 을 쓴다 — 다른 기기가 최신 시간을 읽는다.
 *  - markPaid        : (v1.2 호환) POST { action:'markPaid', date, kid } — 확정(confirmed=true) 기록만 paid=true
 *
 * 이 앱은 기존 정산표(Records)에 직접 쓰지 않는다 — 기기별 사용시간은 DeviceUsage 시트에만 쌓는다.
 */
object SheetClient {

    data class SendResult(val ok: Boolean, val message: String, val minutes: Int = 0)

    /** GET list 결과 — config(null 이면 응답에 없었던 것) */
    data class RemoteConfig(val freeMin: Int, val chipPer30: Int, val payoutMode: String)

    data class ListResult(
        val ok: Boolean,
        val records: List<SettleRec>,
        val deviceUsage: List<DeviceUse>,
        val config: RemoteConfig?,
        val allowances: List<RemoteAllowance>,
        val studyLogs: List<RemoteStudyLog>,
        val schedules: List<ScheduleItem>,
        val error: String
    )

    /** 쓰기(POST) 결과 — saveAllowance · deleteAllowance · saveStudyLog · deleteSchedule 공통 */
    data class WriteResult(val ok: Boolean, val error: String)

    /** v2.7: GET ?action=words 결과 — 시트 Words 탭의 원격 단어 목록 */
    data class WordsResult(val ok: Boolean, val words: List<RemoteWord>, val error: String)

    /** saveSchedule 결과 — 성공이면 서버가 정리해 돌려준 schedule */
    data class ScheduleSaveResult(val ok: Boolean, val item: ScheduleItem?, val error: String)

    /** POST markPaid 결과 — 성공이면 record(서버가 돌려준 정산완료 기록) */
    data class PayResult(val ok: Boolean, val record: SettleRec?, val error: String)

    private data class HttpResult(val code: Int, val body: String)

    private fun request(apiUrl: String, method0: String, body: String?): HttpResult {
        var currentUrl = apiUrl
        var method = method0
        var payload = body
        for (hop in 0 until 5) {
            val conn = URL(currentUrl).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = false
                conn.requestMethod = method
                conn.setRequestProperty("User-Agent", "PhoneUsageTracker/2.10 (Android ${Build.VERSION.RELEASE})")
                if (method == "POST" && payload != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "text/plain;charset=utf-8")
                    val bytes = payload.toByteArray(Charsets.UTF_8)
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    if (loc.isNullOrBlank()) return HttpResult(code, "")
                    currentUrl = if (loc.startsWith("http://") || loc.startsWith("https://")) {
                        loc
                    } else {
                        URL(URL(currentUrl), loc).toString()
                    }
                    // Apps Script POST 는 302 로 googleusercontent 주소를 주고, 그 주소는 GET 으로 읽는다
                    method = "GET"
                    payload = null
                    continue
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                return HttpResult(code, text)
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("리디렉션이 너무 많아요")
    }

    /** 시트의 Config(무료 시간·칩 단가·반올림 방식) 읽기 — GET list (읽기 전용) */
    fun fetchConfig(apiUrl: String): JSONObject? {
        return try {
            val sep = if (apiUrl.contains("?")) "&" else "?"
            val r = request(apiUrl + sep + "action=list", "GET", null)
            if (r.code !in 200..299) return null
            val j = JSONObject(r.body)
            if (!j.optBoolean("ok")) return null
            j.optJSONObject("config")
        } catch (_: Throwable) {
            null
        }
    }

    /* ─────────────────────── 정산내역 — GET ?action=list ─────────────────────── */

    /**
     * GET ?action=list (읽기 전용) → records 전체 + deviceUsage + config.
     * 응답 모양은 Code.gs doGet 과 동일: { ok:true, records:[...], config:{freeMin,chipPer30,payoutMode}, deviceUsage, serverTime }
     */
    fun fetchList(apiUrl: String): ListResult {
        return try {
            val sep = if (apiUrl.contains("?")) "&" else "?"
            val r = request(apiUrl + sep + "action=list", "GET", null)
            if (r.code !in 200..299) {
                return ListResult(false, emptyList(), emptyList(), null, emptyList(), emptyList(), emptyList(), "HTTP ${r.code}")
            }
            val j = JSONObject(r.body)
            if (!j.optBoolean("ok")) {
                return ListResult(
                    false, emptyList(), emptyList(), null, emptyList(), emptyList(), emptyList(),
                    j.optString("error", "알 수 없는 오류")
                )
            }
            val out = parseRecordsArray(j.optJSONArray("records"))
            val usage = parseDeviceUsageArray(j.optJSONArray("deviceUsage"))
            val cfg = j.optJSONObject("config")?.let { c ->
                RemoteConfig(
                    freeMin = c.optInt("freeMin", 180),
                    chipPer30 = c.optInt("chipPer30", 500),
                    payoutMode = c.optString("payoutMode", "round100")
                )
            }
            ListResult(true, out, usage, cfg, parseAllowances(j.optJSONArray("allowances")), parseStudyLogs(j.optJSONArray("studyLogs")), parseSchedules(j.optJSONArray("schedules")), "")
        } catch (e: Throwable) {
            ListResult(false, emptyList(), emptyList(), null, emptyList(), emptyList(), emptyList(), e.message ?: e.javaClass.simpleName)
        }
    }

    /* ─────────────────────── v2.7: list records · deviceUsage 직렬화/파싱 (캐시용 공용) ─────────────────────── */

    fun parseRecordsArray(arr: JSONArray?): List<SettleRec> {
        val out = ArrayList<SettleRec>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parseRec(o)?.let { out.add(it) }
        }
        return out
    }

    fun parseDeviceUsageArray(arr: JSONArray?): List<DeviceUse> {
        val out = ArrayList<DeviceUse>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val date = o.optString("date", "").trim()
            val kid = o.optString("kid", "").trim()
            if (date.isEmpty() || kid.isEmpty()) continue
            val dev = o.optString("device", "폰").trim()
            out.add(
                DeviceUse(
                    date = date,
                    kid = kid,
                    device = if (dev == "태블릿") "태블릿" else "폰",
                    minutes = o.optInt("minutes", 0),
                    updatedAt = o.optString("updatedAt", "")
                )
            )
        }
        return out
    }

    fun recordsToJson(list: List<SettleRec>): JSONArray {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject()
                    .put("date", r.date).put("kid", r.kid).put("minutes", r.minutes)
                    .put("overMin", r.overMin).put("exactChips", r.exactChips).put("payoutChips", r.payoutChips)
                    .put("paid", r.paid).put("confirmed", r.confirmed).put("updatedAt", r.updatedAt)
            )
        }
        return arr
    }

    fun deviceUsageToJson(list: List<DeviceUse>): JSONArray {
        val arr = JSONArray()
        for (u in list) {
            arr.put(
                JSONObject()
                    .put("date", u.date).put("kid", u.kid).put("device", u.device)
                    .put("minutes", u.minutes).put("updatedAt", u.updatedAt)
            )
        }
        return arr
    }

    /* ─────────────────────── v2.7: 단어장 Words — GET ?action=words ─────────────────────── */

    /**
     * GET ?action=words → 시트 Words 탭의 원격 단어 목록 (서버 60초 캐시 · list 와 별개 경량 action).
     * 응답: { ok, action:'words', count, words:[{ id, date, word, pos, pron, meaning, exEn, exKo, forms:{past,ing,pl,deriv}, formsJson, tip, defEn, dialog, createdAt }] }
     */
    fun fetchWords(apiUrl: String): WordsResult {
        return try {
            val sep = if (apiUrl.contains("?")) "&" else "?"
            val r = request(apiUrl + sep + "action=words", "GET", null)
            if (r.code !in 200..299) return WordsResult(false, emptyList(), "HTTP ${r.code}")
            val j = JSONObject(r.body)
            if (!j.optBoolean("ok")) return WordsResult(false, emptyList(), j.optString("error", "알 수 없는 오류"))
            WordsResult(true, parseRemoteWords(j.optJSONArray("words")), "")
        } catch (e: Throwable) {
            WordsResult(false, emptyList(), e.message ?: e.javaClass.simpleName)
        }
    }

    /** words[] JSON 배열 → RemoteWord 목록 */
    fun parseRemoteWords(arr: JSONArray?): List<RemoteWord> {
        val out = ArrayList<RemoteWord>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val w = o.optString("word", "").trim()
            if (w.isEmpty()) continue
            val forms = o.optJSONObject("forms") ?: run {
                try {
                    val fj = o.optString("formsJson", "").trim()
                    if (fj.startsWith("{")) JSONObject(fj) else null
                } catch (_: Throwable) {
                    null
                }
            }
            out.add(
                RemoteWord(
                    id = o.optString("id", "").trim(),
                    date = o.optString("date", "").trim(),
                    word = w,
                    pos = o.optString("pos", "").trim(),
                    pron = o.optString("pron", "").trim(),
                    meaning = o.optString("meaning", "").trim(),
                    exEn = o.optString("exEn", "").trim(),
                    exKo = o.optString("exKo", "").trim(),
                    past = forms?.optString("past", "")?.trim() ?: "",
                    ing = forms?.optString("ing", "")?.trim() ?: "",
                    pl = forms?.optString("pl", "")?.trim() ?: "",
                    deriv = forms?.optString("deriv", "")?.trim() ?: "",
                    tip = o.optString("tip", "").trim(),
                    defEn = o.optString("defEn", "").trim(),
                    dialog = o.optString("dialog", "").trim(),
                    createdAt = o.optString("createdAt", "").trim()
                )
            )
        }
        return out
    }

    /** RemoteWord 목록 → words[] 와 같은 모양의 JSON 배열 (로컬 캐시 저장용) */
    fun remoteWordsToJson(list: List<RemoteWord>): JSONArray {
        val arr = JSONArray()
        for (w in list) {
            arr.put(
                JSONObject()
                    .put("id", w.id).put("date", w.date).put("word", w.word).put("pos", w.pos)
                    .put("pron", w.pron).put("meaning", w.meaning).put("exEn", w.exEn).put("exKo", w.exKo)
                    .put("forms", JSONObject().put("past", w.past).put("ing", w.ing).put("pl", w.pl).put("deriv", w.deriv))
                    .put("tip", w.tip).put("defEn", w.defEn).put("dialog", w.dialog).put("createdAt", w.createdAt)
            )
        }
        return arr
    }

    /* ─────────────────────── v2.4: list 의 새 배열 파싱 ─────────────────────── */

    /** allowances[] — 시트 Allowance 탭 (부모님 앱과 공용) */
    private fun parseAllowances(arr: JSONArray?): List<RemoteAllowance> {
        val out = ArrayList<RemoteAllowance>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            val kid = o.optString("kid", "").trim()
            val date = o.optString("date", "").trim()
            if (id.isEmpty() || kid.isEmpty() || date.isEmpty()) continue
            out.add(
                RemoteAllowance(
                    id = id, kid = kid,
                    isIncome = o.optString("type", "out").trim() == "in",
                    amount = Math.max(0, o.optInt("amount", 0)),
                    date = date,
                    category = o.optString("category", "기타").trim().ifEmpty { "기타" },
                    memo = o.optString("memo", ""),
                    createdAt = o.optString("createdAt", "")
                )
            )
        }
        return out
    }

    /** studyLogs[] — 시트 StudyLog 탭 */
    private fun parseStudyLogs(arr: JSONArray?): List<RemoteStudyLog> {
        val out = ArrayList<RemoteStudyLog>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val date = o.optString("date", "").trim()
            val kid = o.optString("kid", "").trim()
            if (date.isEmpty() || kid.isEmpty()) continue
            out.add(
                RemoteStudyLog(
                    date = date, kid = kid,
                    seconds = Math.max(0, o.optInt("seconds", 0)),
                    chips = Math.max(0, o.optInt("chips", 0)),
                    settled = optBool(o, "settled"),
                    updatedAt = o.optString("updatedAt", "")
                )
            )
        }
        return out
    }

    /** schedules[] — 시트 FamilySchedule 탭 (부모님 앱과 공용) */
    private fun parseSchedules(arr: JSONArray?): List<ScheduleItem> {
        val out = ArrayList<ScheduleItem>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parseSchedule(o)?.let { out.add(it) }
        }
        return out
    }

    /** schedule JSON 한 건 → ScheduleItem (id·date·title 이 없으면 null) */
    fun parseSchedule(o: JSONObject): ScheduleItem? {
        val id = o.optString("id", "").trim()
        val date = o.optString("date", "").trim()
        val title = o.optString("title", "").trim()
        if (id.isEmpty() || date.isEmpty() || title.isEmpty()) return null
        return ScheduleItem(
            id = id, date = date,
            time = o.optString("time", "").trim(),
            endDate = o.optString("endDate", "").trim(),
            title = title,
            who = ScheduleLogic.normalizeWho(o.optString("who", ScheduleLogic.WHO_FAMILY)),
            memo = o.optString("memo", ""),
            color = ScheduleLogic.normalizeColor(o.optString("color", "")),
            createdBy = o.optString("createdBy", "").trim(),
            updatedAt = o.optString("updatedAt", "")
        )
    }

    /* ─────────────────────── v2.4: 시트 쓰기 (용돈 · 영단어 · 스케줄) ─────────────────────── */

    /** POST 공통 — { ok:true } 이면 성공, 아니면 error 메시지 */
    private fun postWrite(apiUrl: String, body: JSONObject): WriteResult {
        return try {
            val r = request(apiUrl, "POST", body.toString())
            if (r.code !in 200..299) return WriteResult(false, "HTTP ${r.code}")
            val j = JSONObject(r.body)
            if (j.optBoolean("ok")) WriteResult(true, "")
            else WriteResult(false, j.optString("error", "알 수 없는 오류"))
        } catch (e: Throwable) {
            WriteResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * saveAllowance — 용돈기입장 한 건을 시트 Allowance 탭에 upsert (id 가 있으면 그 행 갱신).
     *  POST { action:'saveAllowance', allowance:{ id, kid, type:'in'|'out', amount, date, category, memo, createdAt(ISO) } }
     */
    fun saveAllowance(apiUrl: String, kid: String, e: AllowanceEntry): WriteResult {
        return try {
            val a = JSONObject()
                .put("id", e.id)
                .put("kid", kid)
                .put("type", if (e.isIncome) "in" else "out")
                .put("amount", e.amount)
                .put("date", e.date)
                .put("category", e.category)
                .put("memo", e.memo)
            val iso = AllowanceSync.toIso(e.createdAt)
            if (iso.isNotEmpty()) a.put("createdAt", iso)
            postWrite(apiUrl, JSONObject().put("action", "saveAllowance").put("allowance", a))
        } catch (e2: Throwable) {
            WriteResult(false, e2.message ?: e2.javaClass.simpleName)
        }
    }

    /** deleteAllowance — 용돈기입장 한 건을 시트 Allowance 탭에서 지운다. POST { action:'deleteAllowance', id } */
    fun deleteAllowance(apiUrl: String, id: String): WriteResult {
        return try {
            postWrite(apiUrl, JSONObject().put("action", "deleteAllowance").put("id", id))
        } catch (e: Throwable) {
            WriteResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * saveStudyLog — 오늘 공부 시간(초)을 시트 StudyLog 탭에 (날짜·아이) 1행 upsert.
     *  POST { action:'saveStudyLog', studyLog:{ date, kid, seconds } } — chips 는 서버가 계산, settled 는 기존 값 유지
     */
    fun saveStudyLog(apiUrl: String, date: String, kid: String, seconds: Int): WriteResult {
        return try {
            val s = JSONObject()
                .put("date", date)
                .put("kid", kid)
                .put("seconds", Math.max(0, seconds))
            postWrite(apiUrl, JSONObject().put("action", "saveStudyLog").put("studyLog", s))
        } catch (e: Throwable) {
            WriteResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * saveSchedule — 가족 스케줄 한 건을 시트 FamilySchedule 탭에 upsert.
     *  POST { action:'saveSchedule', schedule:{ id?, date, time, endDate, title, who, memo, color, createdBy } }
     *  → 서버가 정리한 schedule 을 돌려준다.
     */
    fun saveSchedule(apiUrl: String, s: ScheduleItem, createdBy: String): ScheduleSaveResult {
        return try {
            val o = JSONObject()
                .put("date", s.date)
                .put("time", s.time)
                .put("endDate", s.endDate)
                .put("title", s.title)
                .put("who", s.who)
                .put("memo", s.memo)
                .put("color", s.color)
                .put("createdBy", createdBy)
            if (s.id.isNotBlank()) o.put("id", s.id)
            val r = request(apiUrl, "POST", JSONObject().put("action", "saveSchedule").put("schedule", o).toString())
            if (r.code !in 200..299) return ScheduleSaveResult(false, null, "HTTP ${r.code}")
            val j = JSONObject(r.body)
            if (!j.optBoolean("ok")) {
                return ScheduleSaveResult(false, null, j.optString("error", "알 수 없는 오류"))
            }
            val item = j.optJSONObject("schedule")?.let { parseSchedule(it) }
            ScheduleSaveResult(true, item, "")
        } catch (e: Throwable) {
            ScheduleSaveResult(false, null, e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * v2.6 — saveLocation: 현위치 핀(LocationCurrent) 덮어쓰기 + (appendLog 일 때만) 날짜별 동선(LocationLog) 추가.
     *  POST { action:'saveLocation', kid, device, lat, lng, acc, speed, battery, moving,
     *         appendLog, kind:'move'|'stay', date:'YYYY-MM-DD', time:'HH:mm:ss', updatedAt(ISO) }
     *  서버(Code.gs v7)는 항상 LocationCurrent 를 upsert 하고 appendLog:true 일 때만 LocationLog 에 append 한다.
     *  기록 동선은 부모님 앱 전용이며 이 앱 화면에는 표시하지 않는다.
     */
    fun saveLocation(
        apiUrl: String,
        kid: String,
        device: String,
        fix: LocFix,
        moving: Boolean,
        appendLog: Boolean,
        kind: String,
        date: String,
        time: String
    ): WriteResult {
        return try {
            val dev = if (device.trim() == "태블릿") "태블릿" else "폰"
            val body = JSONObject()
                .put("action", "saveLocation")
                .put("kid", kid)
                .put("device", dev)
                .put("lat", fix.lat)
                .put("lng", fix.lng)
                .put("acc", fix.acc)
                .put("speed", if (fix.speed.isFinite() && fix.speed > 0.0) fix.speed else 0.0)
                .put("battery", fix.battery)
                .put("moving", moving)
                .put("appendLog", appendLog)
                .put("kind", if (kind == LocationFilter.KIND_STAY) LocationFilter.KIND_STAY else LocationFilter.KIND_MOVE)
                .put("date", date)
                .put("time", time)
                .put("updatedAt", isoUtc(fix.timeMs))
            postWrite(apiUrl, body)
        } catch (e: Throwable) {
            WriteResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /** epoch ms → ISO-8601 UTC 문자열 ("2027-01-01T02:00:00.000Z") */
    private fun isoUtc(timeMs: Long): String {
        return try {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            f.timeZone = java.util.TimeZone.getTimeZone("UTC")
            f.format(java.util.Date(timeMs))
        } catch (_: Throwable) {
            java.time.Instant.ofEpochMilli(timeMs).toString()
        }
    }

    /** deleteSchedule — 가족 스케줄 한 건 삭제. POST { action:'deleteSchedule', id } */
    fun deleteSchedule(apiUrl: String, id: String): WriteResult {
        return try {
            postWrite(apiUrl, JSONObject().put("action", "deleteSchedule").put("id", id))
        } catch (e: Throwable) {
            WriteResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /* ─────────────────────── POST markPaid (v1.2 호환) ─────────────────────── */

    fun markPaid(apiUrl: String, date: String, kid: String): PayResult {
        return try {
            val body = JSONObject()
                .put("action", "markPaid")
                .put("date", date)
                .put("kid", kid)
            val r = request(apiUrl, "POST", body.toString())
            if (r.code !in 200..299) return PayResult(false, null, "HTTP ${r.code}")
            val j = JSONObject(r.body)
            if (j.optBoolean("ok")) {
                val rec = j.optJSONObject("record")?.let { parseRec(it) }
                PayResult(true, rec, "")
            } else {
                PayResult(false, null, j.optString("error", ""))
            }
        } catch (e: Throwable) {
            PayResult(false, null, e.message ?: e.javaClass.simpleName)
        }
    }

    /* ─────────────────────── JSON → 모델 ─────────────────────── */

    private fun parseRec(o: JSONObject): SettleRec? {
        val date = o.optString("date", "").trim()
        val kid = o.optString("kid", "").trim()
        if (date.isEmpty() || kid.isEmpty()) return null
        return SettleRec(
            date = date,
            kid = kid,
            minutes = o.optInt("minutes", 0),
            overMin = o.optInt("overMin", 0),
            exactChips = o.optInt("exactChips", 0),
            payoutChips = o.optInt("payoutChips", 0),
            paid = optBool(o, "paid"),
            confirmed = optBool(o, "confirmed"),
            updatedAt = o.optString("updatedAt", "")
        )
    }

    /** Code.gs 의 parseBool_ 처럼 true/'true'/TRUE → true, 그 외 false */
    private fun optBool(o: JSONObject, key: String): Boolean {
        val v = o.opt(key) ?: return false
        return when (v) {
            is Boolean -> v
            is String -> v.trim().equals("true", ignoreCase = true)
            is Number -> v.toInt() != 0
            else -> false
        }
    }

    /* ─────────────────────── 기기별 사용시간 전송 (v1.1 ~ v2.0) ─────────────────────── */

    /**
     * 이 기기의 실제 앱 사용시간(분)을 시트 DeviceUsage 로 전송.
     * 성공하면 prefs.markSent(date) 로 그 날짜 전송 완료를 기록한다.
     * v2.5: reportApps(앱별 합계) · timeline(타임라인)도 함께 보낸다 (비어 있으면 그 필드는 생략).
     */
    fun sendDeviceUsage(
        context: Context,
        prefs: Prefs,
        minutes: Int,
        date: String = UsageCollector.todayString(),
        now: Long = System.currentTimeMillis(),
        reportApps: List<AppAgg> = emptyList(),
        timeline: List<TimelineEntry> = emptyList()
    ): SendResult {
        val result = postDeviceUsage(context, prefs, minutes, date, reportApps, timeline)
        if (result.ok) prefs.markSent(date, now)

        prefs.lastSendAt = now
        prefs.lastSendOk = result.ok
        prefs.lastSendMsg = result.message
        prefs.lastSendMinutes = minutes
        try {
            context.sendBroadcast(Intent(SongiApp.ACTION_SENT).setPackage(context.packageName))
        } catch (_: Throwable) {
        }
        return result
    }

    /**
     * v2.3 실시간 공유 — 당일 누적 사용시간(분)을 DeviceUsage 시트에 조용히 upsert.
     *  - 서버의 saveDeviceUsage 는 (날짜·아이·기기) 1행 upsert 라 다른 기기의 GET list 에 바로 최신 분이 읽힌다.
     *  - 최종 전송(sendDeviceUsage)과 달리 prefs.markSent / lastSend* / ACTION_SENT 를 건드리지 않는다
     *    → 21:00 정각 최종 전송·전송 완료 표시·정산내역에 영향이 없다. Records(정산표)도 건드리지 않는다.
     *  - v2.5: 앱별 합계·타임라인도 함께 보낸다.
     */
    fun shareDeviceUsage(
        context: Context,
        prefs: Prefs,
        minutes: Int,
        date: String,
        reportApps: List<AppAgg> = emptyList(),
        timeline: List<TimelineEntry> = emptyList()
    ): Boolean {
        if (prefs.kid.isNullOrEmpty()) return false
        return postDeviceUsage(context, prefs, minutes, date, reportApps, timeline).ok
    }

    /** saveDeviceUsage POST 한 번 (전송 완료 표시·상태 갱신 없음) */
    private fun postDeviceUsage(
        context: Context,
        prefs: Prefs,
        minutes: Int,
        date: String,
        reportApps: List<AppAgg> = emptyList(),
        timeline: List<TimelineEntry> = emptyList()
    ): SendResult {
        return try {
            val body = JSONObject()
                .put("action", "saveDeviceUsage")
                .put("date", date)
                .put("kid", prefs.kid ?: "")
                .put("device", prefs.deviceType)
                .put("minutes", minutes)
                .put("deviceId", androidDeviceId(context))
                .put("model", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                .put("appVersion", appVersion(context))
            // v2.5 — 앱별 합계(상위 40개) · 타임라인(최대 80개). 비어 있으면 필드를 빼서 서버가 기존 값을 유지.
            val appsOut = UsageReportLogic.normalizeApps(reportApps)
            if (appsOut.isNotEmpty()) {
                val arr = JSONArray()
                for (a in appsOut) {
                    arr.put(
                        JSONObject()
                            .put("app", a.app)
                            .put("sec", a.sec)
                            .put("inst", a.inst)
                            .put("del", a.del)
                    )
                }
                body.put("apps", arr)
            }
            if (timeline.isNotEmpty()) {
                val kept = if (timeline.size > UsageReportLogic.MAX_TIMELINE) {
                    timeline.subList(timeline.size - UsageReportLogic.MAX_TIMELINE, timeline.size)
                } else {
                    timeline
                }
                val arr = JSONArray()
                for (t in kept) {
                    val o = JSONObject()
                        .put("s", t.s)
                        .put("e", t.e)
                        .put("app", t.app)
                        .put("sec", t.sec)
                    // v2.9 — 설치/삭제 항목은 k:"install"|"uninstall" · 사용 구간은 k 를 넣지 않는다(기존과 동일)
                    val kind = AppEventLogic.normalizeKind(t.k)
                    if (kind != AppEventLogic.K_USE) o.put("k", kind)
                    arr.put(o)
                }
                body.put("timeline", arr)
            }
            val r = request(prefs.apiUrl, "POST", body.toString())
            if (r.code !in 200..299) throw IOException("HTTP ${r.code}")
            val j = JSONObject(r.body)
            if (j.optBoolean("ok")) {
                SendResult(true, "성공", minutes)
            } else {
                val err = j.optString("error", "알 수 없는 오류")
                if (err.contains("unknown action", ignoreCase = true)) {
                    SendResult(
                        false,
                        "시트에 기기 사용시간 칸(DeviceUsage)이 아직 없어요 — Apps Script 패치 후 새 버전으로 배포하면 켜져요"
                    )
                } else {
                    SendResult(false, err)
                }
            }
        } catch (e: Throwable) {
            SendResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun androidDeviceId(context: Context): String {
        return try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun appVersion(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "2.0"
        } catch (_: Throwable) {
            "2.0"
        }
    }
}
