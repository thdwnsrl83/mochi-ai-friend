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
 * 방학 사용시간 정산기(vacation-time) Apps Script 와 통신.
 *
 * 요청/응답 형식 (vacation-time/Code.gs 와 동일한 규칙):
 *  - GET  ?action=list   → { ok, records[], config{freeMin,chipPer30,payoutMode}, serverTime }
 *  - POST (본문 JSON, Content-Type text/plain) → { ok, ... } / { ok:false, error }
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
                conn.setRequestProperty("User-Agent", "SongiTimeTracker/1.0 (Android ${Build.VERSION.RELEASE})")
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
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
        } catch (_: Throwable) {
            "1.0"
        }
    }
}
