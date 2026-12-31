package com.songi.timetracker

import android.content.Context
import android.content.SharedPreferences

/**
 * v2.7 — 시트 `Words` 탭에서 받은 원격 단어 목록 캐시 (SharedPreferences).
 * 앱을 다시 열면 마지막으로 받은 원격 단어를 먼저 합쳐 보여 주고, 뒤에서 ?action=words 로 최신화한다.
 * 저장 형식은 WordsSync.encodeRemote (순수 코덱) — 단위 테스트로 왕복을 검증한다.
 */
object WordsCache {

    private const val SP = "songi_words_cache"
    private const val KEY = "remote_words"
    private const val KEY_AT = "fetchedAt"

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun save(context: Context, list: List<RemoteWord>, nowMs: Long = System.currentTimeMillis()) {
        try {
            sp(context).edit()
                .putString(KEY, WordsSync.encodeRemote(list))
                .putLong(KEY_AT, nowMs)
                .apply()
        } catch (_: Throwable) {
        }
    }

    fun load(context: Context): List<RemoteWord> = try {
        WordsSync.decodeRemote(sp(context).getString(KEY, null))
    } catch (_: Throwable) {
        emptyList()
    }

    fun fetchedAt(context: Context): Long = try {
        sp(context).getLong(KEY_AT, 0L)
    } catch (_: Throwable) {
        0L
    }
}
