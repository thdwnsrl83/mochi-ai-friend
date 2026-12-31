package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences

/**
 * 이 기기의 설정값 (SharedPreferences).
 * - kid / deviceType : 누구 기기인지 (이산~이솔 · 폰/태블릿)
 * - apiUrl : 사용시간 정산 시트 Apps Script 웹 앱 주소
 * - auto30 : 30초로 자동 유지 여부
 * - autoSend : 15분마다 + 화면 꺼질 때 자동 전송 여부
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
