package com.songi.timetracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * v2.6 — 백그라운드 위치 권한 상태 도우미 (아이들 앱 UI 에는 노출하지 않고 권한 게이트 1회 설정에만 사용).
 *  - 기본 권한: ACCESS_FINE_LOCATION (+ ACCESS_COARSE_LOCATION)
 *  - 백그라운드: ACCESS_BACKGROUND_LOCATION ("항상 허용", API 29+)
 *    API 28 이하에서는 기본 권한만 있으면 백그라운드에서도 수집할 수 있다.
 *  - 권한을 거부해도 사용시간 등 나머지 기능은 그대로 동작한다 (위치 수집만 멈춤).
 */
object LocationPerm {

    fun hasFine(ctx: Context): Boolean = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasCoarse(ctx: Context): Boolean = granted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** 위치 수집을 시작할 수 있는 기본 권한 보유 여부 */
    fun hasFineOrCoarse(ctx: Context): Boolean = hasFine(ctx) || hasCoarse(ctx)

    /** 백그라운드(앱이 뒤에 있을 때)에서도 위치를 받을 수 있는지 */
    fun hasBackground(ctx: Context): Boolean {
        if (!hasFineOrCoarse(ctx)) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    private fun granted(ctx: Context, perm: String): Boolean {
        return try {
            ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }
}
