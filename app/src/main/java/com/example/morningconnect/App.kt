package com.example.morningconnect

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.os.Build
import android.os.Bundle

// 앱 화면이 하나라도 보이면 블루투스를 쉬지 않고 찾음 (홈에 상대 알림이 바로 뜨게).
// 화면 사이를 옮기거나 돌릴 때는 안 바뀌어서 스캔 재시작 제한(30초에 5번)에 걸리지 않음
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Line.select(store.lineNumber)
        // 알림음을 '띵'으로 바꾸며 채널 id 를 새로 씀: 기본 소리였던 옛 채널은 지움
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .run { listOf("arrival", "seat", "talk").forEach(::deleteNotificationChannel) }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { if (visible++ == 0) fast(true) }
            override fun onActivityStopped(a: Activity) { if (--visible == 0 && !a.isChangingConfigurations) fast(false) }
            // 지금 호선 색을 화면 테마에 덧입힘 (1호선은 기본 테마). super.onCreate 안에서 불려 화면을 그리기 전에 적용됨
            override fun onActivityCreated(a: Activity, s: Bundle?) { LINE_THEMES[Line.number]?.let { a.theme.applyStyle(it, true) } }
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun fast(on: Boolean) { (SeatNetwork.instance as? BleSeatNetwork)?.fastScan = on }

    companion object {
        private val LINE_THEMES = mapOf(
            2 to R.style.ThemeOverlay_Line2, 3 to R.style.ThemeOverlay_Line3, 4 to R.style.ThemeOverlay_Line4,
            5 to R.style.ThemeOverlay_Line5, 6 to R.style.ThemeOverlay_Line6, 7 to R.style.ThemeOverlay_Line7,
            8 to R.style.ThemeOverlay_Line8, 9 to R.style.ThemeOverlay_Line9,
        )

        var visible = 0
            internal set  // 테스트에서 '앱 밖' 상태로 되돌릴 때만
    }
}
