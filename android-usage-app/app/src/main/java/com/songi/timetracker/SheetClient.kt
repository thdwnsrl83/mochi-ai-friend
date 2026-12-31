package com.songi.timetracker

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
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
 *  - markPaid        : v1.2 「정산 확인」 탭의 '칩 내고 정산완료'
 *                      POST { action:'markPaid', date:'YYYY-MM-DD', kid:'이산' }
 *                      → 확정(confirmed=true)된 기록만 paid=true 로 저장
 *                      → { ok:true, action:'markPaid', record:{date,kid,minutes,overMin,exactChips,payoutChips,paid,confirmed,updatedAt}, serverTime }
 *                      → 실패 { ok:false, error:'not confirmed' | 'record not found' | ... }
 *
 * 이 앱은 기존 정산표(Records)에 직접 쓰지 않는다.
 *  - 기존 saveDay 는 (날짜,아이) 한 줄에 minutes 하나만 저장하고, 목록에 없는 아이의 그 날 행을 지운다.
 *    → 앱이 saveDay 를 부르면 아빠가 입력한 다른 아이 기록·폰/태블릿 기록을 덮어쓰게 된다.
 *  - 그래서 기기별 사용시간은 별도 시트(DeviceUsage)에 쌓는 새 action 'saveDeviceUsage' 로 보낸다.
 *    (android-usage-app/apps-script/Code.gs 패치를 Apps Script 에 붙이고 새 버전으로 배포하면 켜진다.
 *     패치 전 서버는 { ok:false, error:'unknown action: saveDeviceUsage' } 를 돌려주고, 아무것도 바뀌지 않는다.)
 */
object SheetClient {

    data class SendResult(val ok: Boolean, val message: String, val minutes: Int = 0)

    /** GET list 결과 — config(null 이면 응답에 없었던 것) */
    data class RemoteConfig(val freeMin: Int, val chipPer30: Int, val payoutMode: String)

    data class ListResult(
        val ok: Boolean,
        val records: List<SettleRec>,
        val config: RemoteConfig?,
        val error: String
    )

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
                conn.setRequestProperty("User-Agent", "PhoneUsageTracker/1.2 (Android ${Build.VERSION.RELEASE})")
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

    /* ─────────────────────── v1.2 정산 확인 — GET ?action=list ─────────────────────── */

    /**
     * GET ?action=list (읽기 전용) → records 전체 + config.
     * 응답 모양은 Code.gs doGet 과 동일: { ok:true, records:[...], config:{freeMin,chipPer30,payoutMode}, deviceUsage, serverTime }
     */
    fun fetchList(apiUrl: String): ListResult {
        return try {
            val sep = if (apiUrl.contains("?")) "&" else "?"
            val r = request(apiUrl + sep + "action=list", "GET", null)
            if (r.code !in 200..299) return ListResult(false, emptyList(), null, "HTTP ${r.code}")
            val j = JSONObject(r.body)
            if (!j.optBoolean("ok")) {
                return ListResult(false, emptyList(), null, j.optString("error", "알 수 없는 오류"))
            }
            val out = ArrayList<SettleRec>()
            val arr = j.optJSONArray("records")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    parseRec(o)?.let { out.add(it) }
                }
            }
            val cfg = j.optJSONObject("config")?.let { c ->
                RemoteConfig(
                    freeMin = c.optInt("freeMin", 180),
                    chipPer30 = c.optInt("chipPer30", 500),
                    payoutMode = c.optString("payoutMode", "round100")
                )
            }
            ListResult(true, out, cfg, "")
        } catch (e: Throwable) {
            ListResult(false, emptyList(), null, e.message ?: e.javaClass.simpleName)
        }
    }

    /* ─────────────────────── v1.2 정산 확인 — POST markPaid ─────────────────────── */

    /**
     * POST { action:'markPaid', date, kid } — Code.gs doPost 의 markPaid 와 파라미터 이름까지 동일.
     * 확정(confirmed)된 기록만 정산완료(paid=true)로 바꾼다. 확인 다이얼로그에서 사용자가 한 번 더 확인한 뒤에만 부른다.
     */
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

    /* ─────────────────────── 기기별 사용시간 전송 (v1.1) ─────────────────────── */

    /** 이 기기의 오늘 실제 앱 사용시간(분)을 시트 DeviceUsage 로 전송 */
    fun sendDeviceUsage(
        context: Context,
        prefs: Prefs,
        minutes: Int,
        now: Long = System.currentTimeMillis()
    ): SendResult {
        val result = try {
            val body = JSONObject()
                .put("action", "saveDeviceUsage")
                .put("date", UsageCollector.todayString(now))
                .put("kid", prefs.kid ?: "")
                .put("device", prefs.deviceType)
                .put("minutes", minutes)
                .put("deviceId", androidDeviceId(context))
                .put("model", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                .put("appVersion", appVersion(context))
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

    private fun androidDeviceId(context: Context): String {
        return try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun appVersion(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.2"
        } catch (_: Throwable) {
            "1.2"
        }
    }
}
