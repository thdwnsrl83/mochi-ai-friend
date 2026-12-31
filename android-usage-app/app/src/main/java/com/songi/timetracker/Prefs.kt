package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.time.LocalDate

/**
 * 이 기기의 설정값 (SharedPreferences).
 * - kid / deviceType : 누구 기기인지 (이산~이솔 · 폰/태블릿) — 부모님 PIN 으로만 변경
 *   (v2.3: deviceType 의 저장 값은 시트 호환을 위해 "폰"/"태블릿" 그대로 — 화면 표시만 "핸드폰")
 * - screenOffMs : 화면 꺼짐 시간 (15초/30초/1분, 기본 30초) — 부모님 PIN 으로만 변경
 * - apiUrl : 사용시간 정산 시트 Apps Script 웹 앱 주소
 * - auto30 : 화면 꺼짐 시간 자동 유지 여부 (항상 true 로 유지)
 * - sentDates : 날짜별 자동 전송 성공 기록 (YYYY-MM-DD → 전송 시각 ms)
 * - freeMin / chipPer30 / payoutRound100 : 시트 Config 값 (기본 180분 · 500칩/30분 · 100칩 반올림)
 */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("songi_time", Context.MODE_PRIVATE)

    var kid: String?
        get() = sp.getString("kid", null)
        set(v) {
            sp.edit().putString("kid", v).apply()
        }

    val hasProfile: Boolean
        get() = !kid.isNullOrEmpty()

    var deviceType: String
        get() = sp.getString("device", "폰") ?: "폰"
        set(v) {
            sp.edit().putString("device", v).apply()
        }

    var auto30: Boolean
        get() = sp.getBoolean("auto30", true)
        set(v) {
            sp.edit().putBoolean("auto30", v).apply()
        }

    /** 화면 꺼짐 시간(ms) — 15초(15000) / 30초(30000) / 1분(60000) */
    var screenOffMs: Int
        get() = sp.getInt("screenOffMs", 30_000)
        set(v) {
            sp.edit().putInt("screenOffMs", v).apply()
        }

    /** v2.2: 최초 설치/권한 허용 직후 화면 꺼짐 30초를 한 번 자동으로 맞췄는지 */
    var screenOffInit: Boolean
        get() = sp.getBoolean("screenOffInit", false)
        set(v) {
            sp.edit().putBoolean("screenOffInit", v).apply()
        }

    var autoSend: Boolean
        get() = sp.getBoolean("autoSend", true)
        set(v) {
            sp.edit().putBoolean("autoSend", v).apply()
        }

    var apiUrl: String
        get() {
            val v = sp.getString("api", DEFAULT_API)
            return if (v.isNullOrBlank()) DEFAULT_API else v
        }
        set(v) {
            sp.edit().putString("api", v).apply()
        }

    var freeMin: Int
        get() = sp.getInt("freeMin", 180)
        set(v) {
            sp.edit().putInt("freeMin", v).apply()
        }

    var chipPer30: Int
        get() = sp.getInt("chipPer30", 500)
        set(v) {
            sp.edit().putInt("chipPer30", v).apply()
        }

    var payoutRound100: Boolean
        get() = sp.getBoolean("payoutRound100", true)
        set(v) {
            sp.edit().putBoolean("payoutRound100", v).apply()
        }

    var lastConfigAt: Long
        get() = sp.getLong("lastConfigAt", 0L)
        set(v) {
            sp.edit().putLong("lastConfigAt", v).apply()
        }

    var lastSendAt: Long
        get() = sp.getLong("lastSendAt", 0L)
        set(v) {
            sp.edit().putLong("lastSendAt", v).apply()
        }

    var lastSendOk: Boolean
        get() = sp.getBoolean("lastSendOk", false)
        set(v) {
            sp.edit().putBoolean("lastSendOk", v).apply()
        }

    var lastSendMsg: String
        get() = sp.getString("lastSendMsg", "") ?: ""
        set(v) {
            sp.edit().putString("lastSendMsg", v).apply()
        }

    var lastSendMinutes: Int
        get() = sp.getInt("lastSendMinutes", 0)
        set(v) {
            sp.edit().putInt("lastSendMinutes", v).apply()
        }

    /** v2.3: 마지막 실시간 공유(오늘 누적 분을 조용히 DeviceUsage 로 upsert) 시각 ms */
    var lastShareAt: Long
        get() = sp.getLong("lastShareAt", 0L)
        set(v) {
            sp.edit().putLong("lastShareAt", v).apply()
        }

    /**
     * v2.4: 퀴즈 난이도 설정 — "auto"(기본: 아이 이름 기준 자동) | "elem6"(초6) | "mid1"(중1) | "mid3"(중3)
     * 부모님 PIN 설정 화면에서 바꿀 수 있다.
     */
    var quizLevel: String
        get() = sp.getString("quizLevel", QuizLogic.LEVEL_AUTO) ?: QuizLogic.LEVEL_AUTO
        set(v) {
            sp.edit().putString("quizLevel", v).apply()
        }

    /** v2.4: 날짜별로 시트 StudyLog 에 마지막으로 보낸 공부 시간(초) — 늘었을 때만 다시 보낸다 */
    fun studySentSec(date: String): Long {
        return try {
            sp.getLong("studySent_$date", 0L)
        } catch (_: Throwable) {
            0L
        }
    }

    fun markStudySent(date: String, secs: Long) {
        try {
            val ed = sp.edit().putLong("studySent_$date", secs)
            // 최근 30일치만 남기고 정리
            val cutoff = LocalDate.parse(date).minusDays(30).toString()
            for (k in sp.all.keys.toList()) {
                if (!k.startsWith("studySent_")) continue
                if (k.substring("studySent_".length) < cutoff) ed.remove(k)
            }
            ed.apply()
        } catch (_: Throwable) {
            try {
                sp.edit().putLong("studySent_$date", secs).apply()
            } catch (_: Throwable) {
            }
        }
    }

    /** 날짜별 전송 성공 기록 읽기 (없으면 빈 맵) */
    fun sentMap(): Map<String, Long> {
        val out = HashMap<String, Long>()
        val raw = try {
            sp.getString("sentDates", null)
        } catch (_: Throwable) {
            null
        }
        if (raw.isNullOrBlank()) return out
        try {
            val j = JSONObject(raw)
            val keys = j.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = j.optLong(k, 0L)
                if (v > 0) out[k] = v
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun sentAt(date: String): Long = sentMap()[date] ?: 0L

    fun isSent(date: String): Boolean = sentAt(date) > 0L

    /** 이 날짜를 시트(DeviceUsage)로 보낸 사실을 기록한다. 오래된 기록은 정리한다. */
    fun markSent(date: String, ts: Long = System.currentTimeMillis()) {
        val map = HashMap(sentMap())
        map[date] = ts
        try {
            val cutoff = LocalDate.parse(date).minusDays(60).toString()
            val j = JSONObject()
            for ((k, v) in map) {
                if (k >= cutoff) j.put(k, v)
            }
            sp.edit().putString("sentDates", j.toString()).apply()
        } catch (_: Throwable) {
            try {
                val j = JSONObject()
                for ((k, v) in map) j.put(k, v)
                sp.edit().putString("sentDates", j.toString()).apply()
            } catch (_: Throwable) {
            }
        }
    }

    fun saveRemoteConfig(freeMin: Int, chipPer30: Int, payoutMode: String) {
        sp.edit()
            .putInt("freeMin", freeMin)
            .putInt("chipPer30", chipPer30)
            .putBoolean("payoutRound100", payoutMode != "exact")
            .putLong("lastConfigAt", System.currentTimeMillis())
            .apply()
    }

    companion object {
        /** 사용시간 정산 시트 (vacation-time) Apps Script 웹 앱 주소 */
        const val DEFAULT_API =
            "https://script.google.com/macros/s/AKfycbw_p1zPCKOoIur41IWCtdn_pHqg8jIwzX6GdRLKE2XQZkvxO3okWrXbck1w-YwNGBKfcQ/exec"
    }
}
