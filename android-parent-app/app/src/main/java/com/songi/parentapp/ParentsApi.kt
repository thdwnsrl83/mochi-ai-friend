package com.songi.parentapp

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 부모님 앱 API 클라이언트.
 *  - vacation-time Apps Script (`?action=list`, POST 각 action)
 *  - chip-ledger Apps Script (`?action=pull`, POST add/update/delete/saveSnack/deleteSnack, GET action=photo)
 * Apps Script 웹앱은 POST 시 302 로 googleusercontent 주소를 주고 그 주소는 GET 으로 읽는다.
 */
object ParentsApi {

    const val VACATION_API =
        "https://script.google.com/macros/s/AKfycbw_p1zPCKOoIur41IWCtdn_pHqg8jIwzX6GdRLKE2XQZkvxO3okWrXbck1w-YwNGBKfcQ/exec"
    const val CHIP_API =
        "https://script.google.com/macros/s/AKfycbxWe_IBdDIw94ZghFTvZvk6YpR87PZhNLDjjA6CsXTWKUZgQnX9bwbTQewSvwl1LaXq/exec"

    const val KIOSK_WEB_URL =
        "https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/?api=https%3A%2F%2Fscript.google.com%2Fmacros%2Fs%2FAKfycbxWe_IBdDIw94ZghFTvZvk6YpR87PZhNLDjjA6CsXTWKUZgQnX9bwbTQewSvwl1LaXq%2Fexec"

    private const val UA = "SongiParentApp/1.11"

    /** v1.4: GET ?action=words 결과 */
    data class WordsResult(val ok: Boolean, val words: List<RemoteWord>, val error: String)

    private data class HttpResult(val code: Int, val body: String)

    private fun request(apiUrl: String, method0: String, body: String?): HttpResult {
        var currentUrl = apiUrl
        var method = method0
        var payload = body
        for (hop in 0 until 6) {
            val conn = URL(currentUrl).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15000
                conn.readTimeout = 25000
                conn.instanceFollowRedirects = false
                conn.requestMethod = method
                conn.setRequestProperty("User-Agent", UA)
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

    private fun getJson(apiUrl: String, query: String): JSONObject {
        val sep = if (apiUrl.contains("?")) "&" else "?"
        val r = request(apiUrl + sep + query, "GET", null)
        if (r.code !in 200..299) throw IOException("HTTP ${r.code}")
        return JSONObject(r.body)
    }

    /** POST JSON → 응답 JSON. ok:false 이면 error 메시지로 IOException */
    private fun postJson(apiUrl: String, body: JSONObject): JSONObject {
        val r = request(apiUrl, "POST", body.toString())
        if (r.code !in 200..299) throw IOException("HTTP ${r.code}")
        val j = JSONObject(r.body)
        if (!j.optBoolean("ok")) throw IOException(j.optString("error", "알 수 없는 오류"))
        return j
    }

    /* ─────────────────────────── 읽기 ─────────────────────────── */

    /** GET vacation-time ?action=list → records · config · deviceUsage · allowances · studyLogs · pcUsage */
    fun fetchVacation(): VacationData {
        val j = getJson(VACATION_API, "action=list")
        if (!j.optBoolean("ok")) throw IOException(j.optString("error", "알 수 없는 오류"))

        val records = ArrayList<SettleRec>()
        j.optJSONArray("records")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val date = o.optString("date", "").trim()
                val kid = o.optString("kid", "").trim()
                if (date.isEmpty() || kid.isEmpty()) continue
                records.add(
                    SettleRec(
                        date = date, kid = kid,
                        minutes = o.optInt("minutes", 0),
                        overMin = o.optInt("overMin", 0),
                        exactChips = o.optInt("exactChips", 0),
                        payoutChips = o.optInt("payoutChips", 0),
                        paid = optBool(o, "paid"),
                        confirmed = optBool(o, "confirmed"),
                        updatedAt = o.optString("updatedAt", ""),
                        kioskPaid = o.optInt("kioskPaid", 0),
                        shortage = o.optInt("shortage", 0),
                        kioskAt = o.optString("kioskAt", ""),
                        autoZeroPaid = optBool(o, "autoZeroPaid")
                    )
                )
            }
        }

        val usage = ArrayList<DeviceUse>()
        j.optJSONArray("deviceUsage")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val date = o.optString("date", "").trim()
                val kid = o.optString("kid", "").trim()
                if (date.isEmpty() || kid.isEmpty()) continue
                val dev = o.optString("device", "폰").trim()
                usage.add(
                    DeviceUse(
                        date = date, kid = kid,
                        device = if (dev == "태블릿") "태블릿" else "폰",
                        minutes = o.optInt("minutes", 0),
                        updatedAt = o.optString("updatedAt", ""),
                        apps = parseDeviceApps(o.opt("apps")),
                        timeline = parseDeviceTimeline(o.opt("timeline"))
                    )
                )
            }
        }

        val cfgObj = j.optJSONObject("config")
        val config = VacationConfig(
            freeMin = cfgObj?.optInt("freeMin", 180) ?: 180,
            chipPer30 = cfgObj?.optInt("chipPer30", 500) ?: 500,
            payoutMode = cfgObj?.optString("payoutMode", "round100") ?: "round100"
        )

        val allowances = ArrayList<AllowanceRec>()
        j.optJSONArray("allowances")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val kid = o.optString("kid", "").trim()
                val date = o.optString("date", "").trim()
                if (id.isEmpty() || kid.isEmpty() || date.isEmpty()) continue
                val type = if (o.optString("type", "out").trim() == "in") "in" else "out"
                allowances.add(
                    AllowanceRec(
                        id = id, kid = kid, type = type,
                        amount = Math.max(0, o.optInt("amount", 0)),
                        date = date,
                        category = normalizeCategory(o.optString("category", "기타"), type == "in"),
                        memo = o.optString("memo", ""),
                        createdAt = o.optString("createdAt", "")
                    )
                )
            }
        }

        val studyLogs = ArrayList<StudyLogRec>()
        j.optJSONArray("studyLogs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val date = o.optString("date", "").trim()
                val kid = o.optString("kid", "").trim()
                if (date.isEmpty() || kid.isEmpty()) continue
                studyLogs.add(
                    StudyLogRec(
                        date = date, kid = kid,
                        seconds = Math.max(0, o.optInt("seconds", 0)),
                        chips = Math.max(0, o.optInt("chips", 0)),
                        settled = optBool(o, "settled"),
                        updatedAt = o.optString("updatedAt", "")
                    )
                )
            }
        }

        val pcUsage = ArrayList<PcUsageRec>()
        j.optJSONArray("pcUsage")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val date = o.optString("date", "").trim()
                if (id.isEmpty() || date.isEmpty()) continue
                val pcRaw = o.optString("pc", "").trim()
                val pc = if (pcRaw in K.PCS) pcRaw else "1컴"
                pcUsage.add(
                    PcUsageRec(
                        id = id, date = date, pc = pc,
                        kid = o.optString("kid", "").trim(),
                        event = o.optString("event", "").trim(),
                        minutes = o.optInt("minutes", 0),
                        usedSec = o.optInt("usedSec", 0),
                        remainSec = o.optInt("remainSec", 0),
                        remainingMinutes = o.optInt("remainingMinutes", 0),
                        status = o.optString("status", "").trim(),
                        updatedAt = o.optString("updatedAt", "")
                    )
                )
            }
        }

        return VacationData(records, usage, config, allowances, studyLogs, pcUsage, parseSchedules(j.optJSONArray("schedules")), j.optString("serverTime", ""))
    }

    /** deviceUsage[].apps — 배열 또는 JSON 문자열(문자열이면 파싱). 없으면 빈 목록. */
    private fun parseDeviceApps(v: Any?): List<AppUsageRec> {
        val arr = asJsonArray(v) ?: return emptyList()
        val out = ArrayList<AppUsageRec>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val app = o.optString("app", "").trim()
            val sec = o.optInt("sec", 0)
            if (app.isEmpty() || sec <= 0) continue
            out.add(AppUsageRec(app = app, sec = sec, inst = optBool(o, "inst"), del = optBool(o, "del")))
        }
        return out
    }

    /**
     * deviceUsage[].timeline — 배열 또는 JSON 문자열(문자열이면 파싱). 없으면 빈 목록.
     * v1.6: k 가 "install" | "uninstall" 이면 설치/삭제 시각 항목(s == e, sec == 0 허용) · 없거나 그 외 값이면 "use"(기존 사용 구간).
     */
    private fun parseDeviceTimeline(v: Any?): List<TimelineRec> {
        val arr = asJsonArray(v) ?: return emptyList()
        val out = ArrayList<TimelineRec>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val app = o.optString("app", "").trim()
            val s = o.optString("s", "").trim()
            val e = o.optString("e", "").trim()
            val sec = o.optInt("sec", 0)
            val rawK = o.optString("k", "").trim()
            val k = if (rawK == "install" || rawK == "uninstall") rawK else "use"
            if (app.isEmpty() || s.isEmpty() || e.isEmpty()) continue
            if (k == "use" && sec <= 0) continue
            out.add(TimelineRec(s = s, e = e, app = app, sec = sec, k = k))
        }
        return out
    }

    private fun asJsonArray(v: Any?): JSONArray? {
        if (v == null) return null
        if (v is JSONArray) return v
        if (v is String) {
            val t = v.trim()
            if (t.startsWith("[")) {
                try {
                    return JSONArray(t)
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    private fun parseSchedules(arr: JSONArray?): List<ScheduleRec> {
        val out = ArrayList<ScheduleRec>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            val date = o.optString("date", "").trim()
            val title = o.optString("title", "").trim()
            if (id.isEmpty() || date.isEmpty() || title.isEmpty()) continue
            out.add(
                ScheduleRec(
                    id = id, date = date,
                    time = o.optString("time", "").trim(),
                    endDate = o.optString("endDate", "").trim(),
                    title = title,
                    who = o.optString("who", "가족전체").trim().ifEmpty { "가족전체" },
                    memo = o.optString("memo", ""),
                    color = o.optString("color", "#16A34A").trim().ifEmpty { "#16A34A" },
                    createdBy = o.optString("createdBy", "").trim(),
                    updatedAt = o.optString("updatedAt", "")
                )
            )
        }
        return out
    }

    /**
     * v1.3 — GET vacation-time ?action=locations&date=YYYY-MM-DD&kid=이름 (kid 생략 = 전체)
     *  → 최신 핀(LocationCurrent) 전체 + 그 날짜의 기록점(LocationLog) — list 와 별도 경량 엔드포인트
     */
    fun fetchLocations(date: String, kid: String): LocationData {
        val q = StringBuilder("action=locations")
        if (date.isNotBlank()) q.append("&date=").append(java.net.URLEncoder.encode(date, "UTF-8"))
        if (kid.isNotBlank() && kid != K.ALL) q.append("&kid=").append(java.net.URLEncoder.encode(kid, "UTF-8"))
        val j = getJson(VACATION_API, q.toString())
        if (!j.optBoolean("ok")) throw IOException(j.optString("error", "알 수 없는 오류"))

        val current = ArrayList<LocationCurrentRec>()
        j.optJSONArray("current")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val kidName = o.optString("kid", "").trim()
                if (kidName.isEmpty()) continue
                val dev = o.optString("device", "폰").trim()
                val lat = optDbl(o, "lat")
                val lng = optDbl(o, "lng")
                if (lat == 0.0 && lng == 0.0) continue
                current.add(
                    LocationCurrentRec(
                        key = o.optString("key", kidName + "|" + dev).trim(),
                        kid = kidName,
                        device = if (dev == "태블릿") "태블릿" else "폰",
                        lat = lat, lng = lng,
                        acc = optDbl(o, "acc"), speed = optDbl(o, "speed"),
                        battery = o.optInt("battery", -1),
                        moving = optBool(o, "moving"),
                        updatedAt = o.optString("updatedAt", "").trim()
                    )
                )
            }
        }

        val log = ArrayList<LocationLogRec>()
        j.optJSONArray("log")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val kidName = o.optString("kid", "").trim()
                val dateStr = o.optString("date", "").trim()
                if (id.isEmpty() || kidName.isEmpty() || dateStr.isEmpty()) continue
                val dev = o.optString("device", "폰").trim()
                log.add(
                    LocationLogRec(
                        id = id, date = dateStr,
                        time = o.optString("time", "").trim(),
                        kid = kidName,
                        device = if (dev == "태블릿") "태블릿" else "폰",
                        lat = optDbl(o, "lat"), lng = optDbl(o, "lng"),
                        acc = optDbl(o, "acc"), speed = optDbl(o, "speed"),
                        battery = o.optInt("battery", -1),
                        kind = if (o.optString("kind", "move").trim() == "stay") "stay" else "move",
                        createdAt = o.optString("createdAt", "").trim()
                    )
                )
            }
        }
        return LocationData(
            date = j.optString("date", date).trim(),
            current = current, log = log, serverTime = j.optString("serverTime", "")
        )
    }

    /** GET chip-ledger ?action=pull → records · snacks */
    fun fetchKiosk(): KioskData {
        val j = getJson(CHIP_API, "action=pull")
        if (!j.optBoolean("ok")) throw IOException(j.optString("error", "알 수 없는 오류"))
        return KioskData(parseRecords(j.optJSONArray("records")), parseSnacks(j.optJSONArray("snacks")))
    }

    private fun parseRecords(arr: JSONArray?): List<ChipRecord> {
        val out = ArrayList<ChipRecord>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            if (id.isEmpty()) continue
            val minutes = IntArray(4)
            o.optJSONArray("minutes")?.let { a -> for (k in 0 until 4) minutes[k] = if (k < a.length()) a.optInt(k, 0) else 0 }
            val chips = IntArray(5)
            o.optJSONArray("chips")?.let { a -> for (k in 0 until 5) chips[k] = if (k < a.length()) a.optInt(k, 0) else 0 }
            val snacks = ArrayList<SnackItem>()
            o.optJSONArray("snacks")?.let { a ->
                for (k in 0 until a.length()) {
                    if (a.isNull(k)) continue
                    val v = a.opt(k)
                    if (v is JSONObject) {
                        snacks.add(SnackItem(v.optString("label", ""), Math.round(optDbl(v, "chips")).toInt()))
                    } else {
                        snacks.add(SnackItem("", Math.round(optDbl(a, k)).toInt()))
                    }
                }
            }
            val change = HashMap<Int, Int>()
            o.optJSONObject("change")?.let { c ->
                val keys = c.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val v = key.toIntOrNull() ?: continue
                    val n = c.optInt(key, 0)
                    if (v > 0 && n > 0) change[v] = n
                }
            }
            out.add(
                ChipRecord(
                    id = id,
                    date = o.optString("date", "").trim(),
                    time = o.optString("time", "").trim(),
                    ts = o.optLong("ts", 0L),
                    who = o.optString("who", "").trim(),
                    minutes = minutes.toList(),
                    ptChips = o.optInt("ptChips", 0),
                    snacks = snacks,
                    chips = chips.toList(),
                    change = change,
                    needed = o.optInt("needed", 0),
                    paid = o.optInt("paid", 0),
                    changeChips = o.optInt("changeChips", 0),
                    changeBreakdown = o.optString("changeBreakdown", ""),
                    photoId = o.optString("photoId", ""),
                    photoUrl = o.optString("photoUrl", ""),
                    updatedAt = o.optString("updatedAt", ""),
                    settleDate = extractSettleDate(o)
                )
            )
        }
        return out
    }

    /** v1.11 — 기록의 정산 대상 날짜: 최상위 settleDate 우선, 없으면 itemsJson(또는 items).settleDate */
    private fun extractSettleDate(o: JSONObject): String {
        val direct = o.optString("settleDate", "").trim()
        if (direct.isNotEmpty()) return direct
        val raw = o.opt("itemsJson")
        val jo: JSONObject? = when (raw) {
            is JSONObject -> raw
            is String -> if (raw.trim().startsWith("{")) runCatching { JSONObject(raw) }.getOrNull() else null
            else -> null
        }
        val fromItems = jo?.optString("settleDate", "")?.trim() ?: ""
        if (fromItems.isNotEmpty()) return fromItems
        return o.optJSONObject("items")?.optString("settleDate", "")?.trim() ?: ""
    }

    private fun parseSnacks(arr: JSONArray?): List<SnackMenu> {
        val out = ArrayList<SnackMenu>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = o.optString("code", "").trim()
            val name = o.optString("name", "").trim()
            if (code.isEmpty() || name.isEmpty()) continue
            out.add(
                SnackMenu(
                    code = code, name = name,
                    origPrice = o.optInt("origPrice", 0),
                    chipPrice = o.optInt("chipPrice", 0),
                    updatedAt = o.optString("updatedAt", "")
                )
            )
        }
        return out
    }

    /** GET chip-ledger ?action=photo&id=… → dataUrl("data:image/jpeg;base64,…") or null */
    fun fetchPhoto(id: String): String? {
        return try {
            val j = getJson(CHIP_API, "action=photo&id=" + java.net.URLEncoder.encode(id, "UTF-8"))
            if (j.optBoolean("ok")) j.optString("dataUrl", "") else null
        } catch (_: Throwable) {
            null
        }
    }

    /* ─────────────────────────── 쓰기 — vacation-time ─────────────────────────── */

    fun saveAllowance(a: JSONObject): JSONObject = postJson(VACATION_API, JSONObject().put("action", "saveAllowance").put("allowance", a))

    fun deleteAllowance(id: String): JSONObject = postJson(VACATION_API, JSONObject().put("action", "deleteAllowance").put("id", id))

    fun saveStudyLog(s: JSONObject): JSONObject = postJson(VACATION_API, JSONObject().put("action", "saveStudyLog").put("studyLog", s))

    fun deleteStudyLog(date: String, kid: String): JSONObject =
        postJson(VACATION_API, JSONObject().put("action", "deleteStudyLog").put("date", date).put("kid", kid))

    fun savePCUsage(p: JSONObject): JSONObject = postJson(VACATION_API, JSONObject().put("action", "savePCUsage").put("pcUsage", p))

    fun saveSchedule(s: JSONObject): JSONObject = postJson(VACATION_API, JSONObject().put("action", "saveSchedule").put("schedule", s))

    fun deleteSchedule(id: String): JSONObject = postJson(VACATION_API, JSONObject().put("action", "deleteSchedule").put("id", id))

    /* ─────────────────────────── 쓰기 · 읽기 — v1.4 단어장 Words ─────────────────────────── */

    /**
     * GET ?action=words → 시트 Words 탭의 원격 단어 목록 (서버 60초 캐시 · list 와 별개 경량 action).
     *  { ok, action:'words', count, words:[{ id, date, word, pos, pron, meaning, exEn, exKo, forms:{past,ing,pl,deriv}, tip, defEn, dialog, createdAt }] }
     */
    fun fetchWords(): WordsResult {
        return try {
            val j = getJson(VACATION_API, "action=words")
            if (!j.optBoolean("ok")) return WordsResult(false, emptyList(), j.optString("error", "알 수 없는 오류"))
            WordsResult(true, parseRemoteWords(j.optJSONArray("words")), "")
        } catch (e: Throwable) {
            WordsResult(false, emptyList(), e.message ?: e.javaClass.simpleName)
        }
    }

    private fun parseRemoteWords(arr: JSONArray?): List<RemoteWord> {
        val out = ArrayList<RemoteWord>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parseRemoteWordObject(o)?.let { out.add(it) }
        }
        return out
    }

    /** words[] 한 항목(또는 saveWord 응답의 word) → RemoteWord */
    fun parseRemoteWordObject(o: JSONObject?): RemoteWord? {
        if (o == null) return null
        val w = o.optString("word", "").trim()
        if (w.isEmpty()) return null
        val forms = o.optJSONObject("forms") ?: run {
            try {
                val fj = o.optString("formsJson", "").trim()
                if (fj.startsWith("{")) JSONObject(fj) else null
            } catch (_: Throwable) {
                null
            }
        }
        return RemoteWord(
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
    }

    /** POST saveWord — 성공하면 서버가 정리해 돌려준 단어(응답 word)를 RemoteWord 로 */
    fun saveWord(w: JSONObject): RemoteWord? {
        val j = postJson(VACATION_API, JSONObject().put("action", "saveWord").put("word", w))
        return parseRemoteWordObject(j.optJSONObject("word"))
    }

    /** POST deleteWord — id 로 한 단어 삭제 */
    fun deleteWord(id: String): JSONObject = postJson(VACATION_API, JSONObject().put("action", "deleteWord").put("id", id))

    fun deletePCUsage(ids: List<String>): JSONObject {
        val arr = JSONArray()
        for (id in ids) arr.put(id)
        return postJson(VACATION_API, JSONObject().put("action", "deletePCUsage").put("ids", arr))
    }

    fun updateDeviceUsage(date: String, kid: String, device: String, minutes: Int): JSONObject =
        postJson(
            VACATION_API,
            JSONObject().put("action", "updateDeviceUsage").put("date", date).put("kid", kid)
                .put("device", device).put("minutes", minutes)
        )

    fun deleteDeviceUsage(date: String, kid: String, device: String): JSONObject =
        postJson(
            VACATION_API,
            JSONObject().put("action", "deleteDeviceUsage").put("date", date).put("kid", kid).put("device", device)
        )

    /** minutes 를 안 보내면(null) 기존 분을 유지하고 paid/confirmed 만 바꾼다 */
    fun updateRecord(date: String, kid: String, minutes: Int?, paid: Boolean? = null, confirmed: Boolean? = null): JSONObject {
        val b = JSONObject().put("action", "updateRecord").put("date", date).put("kid", kid)
        if (minutes != null) b.put("minutes", minutes)
        if (paid != null) b.put("paid", paid)
        if (confirmed != null) b.put("confirmed", confirmed)
        return postJson(VACATION_API, b)
    }

    /* ─────────────────────────── 쓰기 — chip-ledger ─────────────────────────── */

    /** 기록 수정 — 전체 레코드를 그대로 다시 보낸다 (action:'update') */
    fun updateChipRecord(r: ChipRecord, updatedAtIso: String): JSONObject {
        val minutes = JSONArray()
        for (i in 0 until 4) minutes.put(r.minutes.getOrNull(i) ?: 0)
        val snacks = JSONArray()
        for (s in r.snacks) {
            if (s.label.isNotBlank()) snacks.put(JSONObject().put("label", s.label).put("chips", s.chips))
            else snacks.put(s.chips)
        }
        val chips = JSONArray()
        for (i in 0 until 5) chips.put(r.chips.getOrNull(i) ?: 0)
        val change = JSONObject()
        for ((k, v) in r.change) if (v > 0) change.put(k.toString(), v)
        val rec = JSONObject()
            .put("id", r.id)
            .put("date", r.date)
            .put("ts", if (r.ts > 0) r.ts else parseMillis(r.updatedAt))
            .put("who", r.who)
            .put("minutes", minutes)
            .put("ptChips", r.ptChips)
            .put("snacks", snacks)
            .put("chips", chips)
            .put("change", change)
            .put("needed", r.needed)
            .put("paid", r.paid)
            .put("updatedAt", updatedAtIso)
        return postJson(CHIP_API, JSONObject().put("action", "update").put("record", rec))
    }

    fun deleteChipRecord(id: String): JSONObject = postJson(CHIP_API, JSONObject().put("action", "delete").put("id", id))

    fun saveSnack(sn: JSONObject): JSONObject = postJson(CHIP_API, JSONObject().put("action", "saveSnack").put("snack", sn))

    fun deleteSnack(code: String): JSONObject = postJson(CHIP_API, JSONObject().put("action", "deleteSnack").put("code", code))

    /* ─────────────────────────── 영단어 28단어 (assets/words28.json) ─────────────────────────── */

    /** assets/words28.json (애들용 앱과 같은 파일) → 28단어 목록. 형식이 어긋나면 빈 목록. */
    fun parseWordsJson(text: String): List<WordEntry> {
        val out = ArrayList<WordEntry>()
        try {
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val word = o.optString("word", "").trim()
                if (word.isEmpty()) continue
                out.add(
                    WordEntry(
                        word = word,
                        date = o.optString("date", "").trim(),
                        pos = o.optString("pos", "").trim(),
                        mean = o.optString("mean", "").trim(),
                        pron = o.optString("pron", "").trim(),
                        past = o.optString("past", "—").trim(),
                        ing = o.optString("ing", "—").trim(),
                        pl = o.optString("pl", "—").trim(),
                        deriv = o.optString("deriv", "—").trim(),
                        tip = o.optString("tip", "").trim(),
                        exEn = o.optString("exEn", "").trim(),
                        exKo = o.optString("exKo", "").trim()
                    )
                )
            }
        } catch (_: Throwable) {
            return emptyList()
        }
        return out
    }

    /* ─────────────────────────── 작은 파싱 도우미 ─────────────────────────── */

    private fun optBool(o: JSONObject, key: String): Boolean {
        val v = o.opt(key) ?: return false
        return when (v) {
            is Boolean -> v
            is String -> v.trim().equals("true", ignoreCase = true)
            is Number -> v.toInt() != 0
            else -> false
        }
    }

    private fun optDbl(o: JSONObject, key: String): Double = o.optDouble(key, 0.0).let { if (it.isNaN()) 0.0 else it }

    private fun optDbl(a: JSONArray, idx: Int): Double = a.optDouble(idx, 0.0).let { if (it.isNaN()) 0.0 else it }
}
