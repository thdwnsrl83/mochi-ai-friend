package com.songi.timetracker

import android.content.Context
import android.provider.Settings

/** 화면 꺼짐 시간(Settings.System.SCREEN_OFF_TIMEOUT) 읽기·쓰기 도우미 */
object ScreenTimeout {

    const val TARGET_MS = 30_000

    fun current(context: Context): Int = try {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, TARGET_MS)
    } catch (_: Throwable) {
        TARGET_MS
    }

    fun canWrite(context: Context): Boolean = try {
        Settings.System.canWrite(context)
    } catch (_: Throwable) {
        false
    }

    fun set(context: Context, ms: Int): Boolean {
        if (!canWrite(context)) return false
        return try {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms)
        } catch (_: Throwable) {
            false
        }
    }

    /** '30초로 자동 유지'가 켜져 있고 30초보다 길어져 있으면 30초로 되돌린다. */
    fun enforceIfNeeded(context: Context, auto30: Boolean): Boolean {
        if (!auto30) return false
        if (!canWrite(context)) return false
        val cur = current(context)
        if (cur > TARGET_MS) return set(context, TARGET_MS)
        return false
    }

    fun format(ms: Int): String {
        if (ms <= 0) return "설정값 없음"
        if (ms >= 30 * 60 * 1000) return "30분 이상"
        val totalSec = ms / 1000
        val m = totalSec / 60
        val s = totalSec % 60
        return when {
            m == 0 -> "${s}초"
            s == 0 -> "${m}분"
            else -> "${m}분 ${s}초"
        }
    }
}
