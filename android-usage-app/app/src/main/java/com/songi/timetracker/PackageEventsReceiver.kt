package com.songi.timetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * v2.9 — 앱 설치(ACTION_PACKAGE_ADDED) · 삭제(ACTION_PACKAGE_REMOVED) 시각 기록.
 *
 *  - 단순 업데이트(EXTRA_REPLACING == true)는 설치/삭제로 남기지 않는다.
 *  - 앱 이름: 설치면 지금 PackageManager 라벨, 삭제면 캐시(AppEventStore · UsageCache)에서 복원, 없으면 패키지명.
 *  - 기록은 AppEventStore(날짜별 JSON)에 남고, UsageCollector 가 타임라인에 합쳐 시트로 보낸다.
 */
class PackageEventsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        try {
            val action = intent.action
            val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            val kind = AppEventLogic.kindFor(action, replacing) ?: return
            val data = intent.data ?: return
            val pkg = data.schemeSpecificPart ?: return
            if (pkg.isBlank()) return
            if (pkg == context.packageName) return
            val pm = context.packageManager
            val label = if (kind == AppEventLogic.K_INSTALL) {
                UsageCollector.installedLabel(pm, pkg) ?: pkg
            } else {
                AppEventStore.lastLabel(context, pkg) ?: UsageCache.findLabel(context, pkg) ?: pkg
            }
            val ts = System.currentTimeMillis()
            AppEventStore.add(context, UsageCollector.todayString(ts), AppEvent(ts, kind, pkg, label))
        } catch (_: Throwable) {
        }
    }
}
