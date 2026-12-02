package com.example.morningconnect

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * GPS 로 지나는 역을 알아봄: 역에서 [RADIUS_M] 안에 들어오면 그 역을 지난 역으로 최근 3개 저장하고 열차 위치를 그 역으로 맞춤.
 * 두 번째 역부터는 노선도 순서(앞 역 → 뒤 역)로 진행 방향(인천/소요산 방면)을 정함.
 * shortcut: 지하 구간(서울역~청량리 등)은 GPS 가 거의 안 잡혀 지상 구간에서만 맞춰짐. 역사 비콘이 생기면 그 신호로
 */
object StationTracker : LocationListener {
    const val RADIUS_M = 250.0              // 역 중심에서 이 안이면 그 역에 있는 것으로 (승강장 길이·GPS 오차)
    private const val KEEP_MS = 15 * 60_000L // 이보다 오래된 지난 역은 버림 (어제 탄 역과 섞여 방향이 틀리지 않게)
    private const val MIN_TIME_MS = 5_000L
    private const val MIN_DISTANCE_M = 20f

    val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    private var app: Context? = null

    fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    val running get() = app != null

    @SuppressLint("MissingPermission")  // allowed() 로 확인
    fun start(context: Context) {
        if (app != null || !allowed(context)) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter(lm.allProviders::contains)
        if (providers.isEmpty()) return
        app = context.applicationContext
        providers.forEach { lm.requestLocationUpdates(it, MIN_TIME_MS, MIN_DISTANCE_M, this, Looper.getMainLooper()) }
    }

    fun stop() {
        val c = app ?: return
        c.getSystemService(LocationManager::class.java)?.removeUpdates(this)
        app = null
    }

    override fun onLocationChanged(location: Location) {
        onFix(app ?: return, location.latitude, location.longitude)
    }

    // 위치 하나를 받았을 때 (테스트에서 바로 부름). 역 근처면 지난 역으로 저장하고 열차 위치·방향을 맞춤
    fun onFix(context: Context, lat: Double, lng: Double, now: Long = System.currentTimeMillis()) {
        val (station, meters) = Line.nearest(lat, lng)
        if (meters > RADIUS_M) return
        val store = context.store
        val recent = store.passed.filter { now - it.second < KEEP_MS }
        if (recent.lastOrNull()?.first == station) return  // 같은 역에 머무는 중
        val passed = (recent + (station to now)).takeLast(3)
        store.passed = passed
        // 두 번째 역부터: 노선도에서 앞 역보다 뒤(인천 쪽)면 인천 방면, 앞(소요산 쪽)이면 소요산 방면
        val prev = passed.getOrNull(passed.size - 2)?.first
        val dir = if (prev == null) store.clock.dir else if (station > prev) Line.FORWARD else Line.BACKWARD
        if (dir != store.clock.dir) {
            // 방향이 바뀌면 지금 하차역은 지나온 쪽이 되므로 지움 (노선명 눌러 방향을 바꿀 때와 같게)
            store.destination = null
            ArrivalAlarm.cancel(context)
        }
        ArrivalAlarm.setClock(context, TrainClock(station, now, dir))
    }
}
