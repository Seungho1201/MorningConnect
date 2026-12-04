package com.example.morningconnect

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Calendar
import kotlin.math.roundToInt

class PointEntry(val at: Long, val amount: Int, val label: String)

class Destination(val station: Int, val alertBefore: Int, val arrivalAt: Long)

/**
 * 앱 데이터 저장소 (SharedPreferences).
 * 포인트·신뢰도·내역, 오늘의 룩, 하차역, 열차 위치, 쿠폰을 기기에 저장한다.
 */
class Store private constructor(private val prefs: SharedPreferences) {

    init {
        if (!prefs.getBoolean("joined", false)) {
            prefs.edit { putBoolean("joined", true) }
            addPoints(WELCOME_POINTS, "가입 축하 포인트")
        }
    }

    // 권한 설명 시트를 앱 시작 때 한 번 보여줬는지 (다음부터는 기능을 쓸 때만 다시 보여줌)
    // 지금 타고 있는 호선 (1~9, 홈 테스트 메뉴에서 바꿈). 앱이 켜질 때 Line.select
    var lineNumber: Int
        get() = prefs.getInt("line", 1)
        set(value) = prefs.edit { putInt("line", value) }

    var permissionsExplained: Boolean
        get() = prefs.getBoolean("permissionsExplained", false)
        set(value) = prefs.edit { putBoolean("permissionsExplained", value) }

    // ---------- 포인트 ----------
    val points get() = prefs.getInt("points", 0)

    fun history(): List<PointEntry> {
        val arr = JSONArray(prefs.getString("history", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            PointEntry(o.getLong("t"), o.getInt("a"), o.getString("l"))
        }.asReversed().sortedByDescending { it.at }  // 같은 시각이면 나중에 쌓인 것이 먼저
    }

    fun addPoints(amount: Int, label: String, at: Long = System.currentTimeMillis()) {
        val arr = JSONArray(prefs.getString("history", "[]"))
        arr.put(JSONObject().put("t", at).put("a", amount).put("l", label))
        prefs.edit {
            putInt("points", points + amount)
            putString("history", arr.toString())
        }
    }

    fun earnedThisMonth(now: Long = System.currentTimeMillis()): Int {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return history().filter { it.at >= cal.timeInMillis && it.amount > 0 }.sumOf { it.amount }
    }

    // ---------- 신뢰도 ----------
    // 약속 = '알리기' 후 매칭됐거나 '갈게요'를 누른 것. 끝까지 지키면 kept 도 오른다
    val promisesKept get() = prefs.getInt("kept", 0)
    val promisesTotal get() = prefs.getInt("total", 0)
    val compliments get() = prefs.getInt("compliments", 0)
    val seatsGiven get() = prefs.getInt("given", 0)
    val seatsReceived get() = prefs.getInt("received", 0)

    val trust get() = trustOf(promisesKept, promisesTotal)

    fun keepPromise(gave: Boolean) = prefs.edit {
        putInt("kept", promisesKept + 1)
        putInt("total", promisesTotal + 1)
        if (gave) putInt("given", seatsGiven + 1) else putInt("received", seatsReceived + 1)
    }

    fun breakPromise() = prefs.edit { putInt("total", promisesTotal + 1) }

    // ---------- 오늘의 룩 ----------
    var look: Look
        get() = Look.fromJson(prefs.getString("look", null)?.let(::JSONObject))
        set(value) = prefs.edit { putString("look", value.toJson().toString()) }

    // ---------- 열차 위치 ----------
    var clock: TrainClock
        get() {
            if (!prefs.contains("startedAt")) prefs.edit { putLong("startedAt", System.currentTimeMillis()) }
            val saved = TrainClock(
                prefs.getInt("origin", Line.indexOf("서울역")),
                prefs.getLong("startedAt", 0),
                prefs.getInt("dir", Line.FORWARD),
            )
            // 노선에 끝이 있어서, 종점에 닿으면 한 정거장 시간만큼 섰다가 반대 방향으로 돌아 나옴 (두 폰이 같은 계산)
            var c = saved
            val now = System.currentTimeMillis()
            while (true) {
                val leave = c.startedAt + (Line.ahead(c.origin, c.dir) + 1) * TrainClock.MS_PER_STOP
                if (now < leave) break
                c = TrainClock(Line.step(c.origin, Line.size, c.dir), leave, -c.dir)
            }
            if (c !== saved) clock = c
            return c
        }
        set(value) = prefs.edit {
            putInt("origin", value.origin)
            putLong("startedAt", value.startedAt)
            putInt("dir", value.dir)
        }

    // ---------- GPS 로 지나온 역 (최근 3개, 역 번호 → 지난 시각) ----------
    var passed: List<Pair<Int, Long>>
        get() {
            val arr = JSONArray(prefs.getString("passed", "[]"))
            return (0 until arr.length()).map { arr.getJSONArray(it).let { p -> p.getInt(0) to p.getLong(1) } }
        }
        set(value) = prefs.edit { putString("passed", JSONArray(value.map { JSONArray().put(it.first).put(it.second) }).toString()) }

    // ---------- 오늘의 룩 = 색상 띠 (상의 · 하의 · 신발 색) ----------
    // 저장한 적 없으면 예전 오늘의 룩(아바타)에서 색만 옮겨 옴. 예전 것도 없으면 빈 띠
    var colorLook: ColorStripLook
        get() = prefs.getString("colorLook", null)?.let { ColorStripLook.fromJson(JSONObject(it)) }
            ?: if (prefs.contains("look")) ColorStripLook.from(look) else ColorStripLook()
        set(value) = prefs.edit { putString("colorLook", value.toJson().toString()) }

    // ---------- 내 자리 (좌석 위치 + 한 줄 룩) ----------
    // 없으면 null. 한 줄 룩 기본값은 예전 오늘의 룩(아바타)의 상의·하의
    var todaySeat: TodaySeat?
        get() = TodaySeat.fromJson(prefs.getString("todaySeat", null)?.let(::JSONObject), look)
        set(value) = prefs.edit { putString("todaySeat", value?.toJson()?.toString()) }

    // 저장 전에도 쓰는 한 줄 룩 (내 자리가 없으면 오늘의 룩에서 옮겨 옴)
    val lookSummary get() = todaySeat?.look ?: LookSummary.from(look)

    // ---------- 착석 여부 · 칸 안 대략 위치 ----------
    var seat: SeatSpot?
        get() = SeatSpot.fromJson(prefs.getString("seat", null)?.let(::JSONObject))
        set(value) = prefs.edit { putString("seat", value?.toJson()?.toString()) }

    // ---------- 하차역 ----------
    var destination: Destination?
        get() {
            val s = prefs.getInt("dest", -1)
            if (s < 0) return null
            return Destination(s, prefs.getInt("alertBefore", 2), prefs.getLong("arrivalAt", 0))
        }
        set(value) = prefs.edit {
            putInt("dest", value?.station ?: -1)
            if (value != null) {
                putInt("alertBefore", value.alertBefore)
                putLong("arrivalAt", value.arrivalAt)
            }
        }

    // 하차역까지 남은 정거장. 하차역이 없거나, 이미 도착 시각이 지났거나, 지나온 역이면 null (지난 하차역은 지움)
    fun stopsLeft(now: Long = System.currentTimeMillis()): Int? {
        val d = destination ?: return null
        val c = clock
        val left = Line.stopsBetween(c.current(now), d.station, c.dir)
        if (now >= d.arrivalAt + ARRIVED_GRACE_MS || left < 0) {
            destination = null
            return null
        }
        return left
    }

    var alertBefore: Int
        get() = prefs.getInt("alertBefore", 2)
        set(value) = prefs.edit { putInt("alertBefore", value) }

    var voiceGuide: Boolean
        get() = prefs.getBoolean("voice", true)
        set(value) = prefs.edit { putBoolean("voice", value) }

    var autoSuggest: Boolean
        get() = prefs.getBoolean("autoSuggest", false)
        set(value) = prefs.edit { putBoolean("autoSuggest", value) }

    // 블루투스에서 나를 가리키는 번호. 연결 중이면 앱이 다시 켜져도 같은 번호를 써서 상대가 내 해제·확인 신호를 알아봄.
    // 연결이 없으면 켤 때마다 새 번호 (한 사람을 오래 추적하지 못하게)
    fun deviceId(): Int {
        if (handoff == null || !prefs.contains("me")) prefs.edit { putInt("me", SecureRandom().nextInt()) }
        return prefs.getInt("me", 0)
    }

    // ---------- 쿠폰 ----------
    fun coupons(): List<JSONObject> {
        val arr = JSONArray(prefs.getString("coupons", "[]"))
        return (0 until arr.length()).map { arr.getJSONObject(it) }.reversed()
    }

    fun addCoupon(name: String, code: String) {
        val arr = JSONArray(prefs.getString("coupons", "[]"))
        arr.put(JSONObject().put("name", name).put("code", code).put("t", System.currentTimeMillis()))
        prefs.edit { putString("coupons", arr.toString()) }
    }

    // ---------- 자리 넘기기 진행 상태 ----------
    var handoff: JSONObject?
        get() = prefs.getString("handoff", null)?.let(::JSONObject)
        set(value) = prefs.edit { putString("handoff", value?.toString()) }

    companion object {
        const val WELCOME_POINTS = 500
        const val ARRIVED_GRACE_MS = 60_000L  // 도착 후 1분은 '도착'으로 보여 주고 그다음 하차역을 지움

        // 기록이 없으면 100, 있으면 약속 이행률
        fun trustOf(kept: Int, total: Int) = if (total == 0) 100 else (kept * 100f / total).roundToInt()

        @Volatile private var instance: Store? = null

        // 테스트마다 새 저장소로
        @androidx.annotation.VisibleForTesting
        fun resetForTest() { instance = null }
        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext.getSharedPreferences("morning", Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}

val Context.store get() = Store.get(this)
