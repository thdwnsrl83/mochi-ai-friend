package com.songi.parentapp

import android.content.Context
import android.content.SharedPreferences

/**
 * v1.4 부모님 앱 로컬 캐시 (SharedPreferences) — 앱을 다시 열거나 탭을 옮길 때
 * 마지막으로 받은 데이터를 0초에 먼저 보여 주고, 뒤에서 조용히 최신화한다.
 * 직렬화/복원은 순수 코덱(ParentCacheCodec · WordsLogic)을 쓴다 — JVM 단위 테스트로 왕복을 검증한다.
 */
object ParentCacheStore {

    private const val SP = "songi_parent_cache"
    private const val KEY_SNAPSHOT = "snapshot_v1"
    private const val KEY_SAVED_AT = "saved_at"
    private const val KEY_WORDS = "remote_words_v1"
    private const val KEY_LOC_PREFIX = "loc_v1_"

    data class Loaded(val vacation: VacationData?, val kiosk: KioskData?, val savedAt: Long)

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun saveData(context: Context, vacation: VacationData?, kiosk: KioskData?, nowMs: Long = System.currentTimeMillis()) {
        try {
            val text = ParentCacheCodec.encodeSnapshot(vacation, kiosk)
            sp(context).edit().putString(KEY_SNAPSHOT, text).putLong(KEY_SAVED_AT, nowMs).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadData(context: Context): Loaded? {
        val raw = try {
            sp(context).getString(KEY_SNAPSHOT, null)
        } catch (_: Throwable) {
            null
        }
        val snap = ParentCacheCodec.decodeSnapshot(raw) ?: return null
        val at = try {
            sp(context).getLong(KEY_SAVED_AT, 0L)
        } catch (_: Throwable) {
            0L
        }
        if (snap.vacation == null && snap.kiosk == null) return null
        return Loaded(snap.vacation, snap.kiosk, at)
    }

    fun saveWords(context: Context, list: List<RemoteWord>) {
        try {
            sp(context).edit().putString(KEY_WORDS, WordsLogic.encodeRemote(list)).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadWords(context: Context): List<RemoteWord> = try {
        WordsLogic.decodeRemote(sp(context).getString(KEY_WORDS, null))
    } catch (_: Throwable) {
        emptyList()
    }

    private fun locKey(date: String, kid: String) = KEY_LOC_PREFIX + date + "_" + kid

    fun saveLocation(context: Context, date: String, kid: String, d: LocationData) {
        try {
            sp(context).edit().putString(locKey(date, kid), ParentCacheCodec.encodeLocation(d)).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadLocation(context: Context, date: String, kid: String): LocationData? = try {
        ParentCacheCodec.decodeLocation(sp(context).getString(locKey(date, kid), null))
    } catch (_: Throwable) {
        null
    }
}
