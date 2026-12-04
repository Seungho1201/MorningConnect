package com.example.morningconnect

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class Station(val name: String, val roman: String, val lat: Double, val lng: Double)

// 호선 하나: 번호 + 역 목록 (양 끝이 종점)
class LineData(val number: Int, val stations: List<Station>)

/**
 * 지금 타고 있는 호선 (기본 1호선, 고를 수 있는 건 1~9호선 본선. 2~9호선은 Lines.kt).
 * 순환선이 아니라 양 끝이 종점: 열차는 종점에서 멈추고, 지나온 역은 하차역이 될 수 없음.
 * 호선은 홈 테스트 메뉴(디버그 빌드)에서 바꾸고 Store 에 저장, 앱이 켜질 때 select. 호선 색은 화면 테마 (App)
 */
object Line {
    // 1호선 본선 소요산 ↔ 인천 62개 역 (경원선·서울 지하 구간·경인선). 광명·서동탄·천안 방면 지선은 뺌.
    // 좌표: OpenStreetMap 역 위치 (© OpenStreetMap contributors, ODbL). GPS 로 지나는 역을 알아볼 때 씀
    private val LINE1 = LineData(1, listOf(
        Station("소요산", "Soyosan", 37.948001, 127.060818),
        Station("동두천", "Dongducheon", 37.927826, 127.054782),
        Station("보산", "Bosan", 37.914153, 127.057251),
        Station("동두천중앙", "Dongducheon Jungang", 37.901809, 127.056541),
        Station("지행", "Jihaeng", 37.892269, 127.055806),
        Station("덕정", "Deokjeong", 37.843445, 127.061549),
        Station("덕계", "Deokgye", 37.818636, 127.056651),
        Station("양주", "Yangju", 37.774200, 127.044756),
        Station("녹양", "Nogyang", 37.759442, 127.042336),
        Station("가능", "Ganeung", 37.748321, 127.044363),
        Station("의정부", "Uijeongbu", 37.737704, 127.046050),
        Station("회룡", "Hoeryong", 37.724410, 127.047350),
        Station("망월사", "Mangwolsa", 37.710253, 127.047397),
        Station("도봉산", "Dobongsan", 37.689836, 127.046078),
        Station("도봉", "Dobong", 37.679208, 127.045547),
        Station("방학", "Banghak", 37.667690, 127.044303),
        Station("창동", "Chang-dong", 37.652598, 127.047978),
        Station("녹천", "Nokcheon", 37.644627, 127.051398),
        Station("월계", "Wolgye", 37.633063, 127.058865),
        Station("광운대", "Kwangwoon Univ.", 37.623699, 127.061819),
        Station("석계", "Seokgye", 37.614808, 127.065839),
        Station("신이문", "Sinimun", 37.601638, 127.067290),
        Station("외대앞", "Hankuk Univ. of Foreign Studies", 37.596306, 127.063743),
        Station("회기", "Hoegi", 37.589497, 127.057624),
        Station("청량리", "Cheongnyangni", 37.580596, 127.048257),
        Station("제기동", "Jegi-dong", 37.578378, 127.034467),
        Station("신설동", "Sinseol-dong", 37.576054, 127.024666),
        Station("동묘앞", "Dongmyo", 37.573508, 127.017434),
        Station("동대문", "Dongdaemun", 37.571862, 127.011489),
        Station("종로5가", "Jongno 5(o)-ga", 37.570987, 127.002022),
        Station("종로3가", "Jongno 3(sam)-ga", 37.570440, 126.992324),
        Station("종각", "Jonggak", 37.570175, 126.983183),
        Station("시청", "City Hall", 37.565477, 126.977138),
        Station("서울역", "Seoul Station", 37.556072, 126.972360),
        Station("남영", "Namyeong", 37.540538, 126.971321),
        Station("용산", "Yongsan", 37.529953, 126.964827),
        Station("노량진", "Noryangjin", 37.514238, 126.942040),
        Station("대방", "Daebang", 37.513358, 126.926478),
        Station("신길", "Singil", 37.516649, 126.918744),
        Station("영등포", "Yeongdeungpo", 37.515363, 126.906935),
        Station("신도림", "Sindorim", 37.509133, 126.891665),
        Station("구로", "Guro", 37.503447, 126.882509),
        Station("구일", "Guil", 37.496207, 126.869706),
        Station("개봉", "Gaebong", 37.494593, 126.858754),
        Station("오류동", "Oryu-dong", 37.494347, 126.844537),
        Station("온수", "Onsu", 37.492299, 126.823534),
        Station("역곡", "Yeokgok", 37.485219, 126.811811),
        Station("소사", "Sosa", 37.482766, 126.795590),
        Station("부천", "Bucheon", 37.484110, 126.782735),
        Station("중동", "Jung-dong", 37.486778, 126.763967),
        Station("송내", "Songnae", 37.487704, 126.752885),
        Station("부개", "Bugae", 37.488491, 126.740606),
        Station("부평", "Bupyeong", 37.489454, 126.724559),
        Station("백운", "Baegun", 37.483123, 126.707111),
        Station("동암", "Dongam", 37.471046, 126.702877),
        Station("간석", "Ganseok", 37.464734, 126.693531),
        Station("주안", "Juan", 37.465081, 126.680631),
        Station("도화", "Dohwa", 37.466124, 126.668264),
        Station("제물포", "Jemulpo", 37.466815, 126.656985),
        Station("도원", "Dowon", 37.468826, 126.642401),
        Station("동인천", "Dongincheon", 37.475129, 126.633057),
        Station("인천", "Incheon", 37.476569, 126.617366),
    ))

    val all = listOf(LINE1) + LINES_2_TO_9
    var current = LINE1
        private set

    fun select(number: Int) { current = all.firstOrNull { it.number == number } ?: LINE1 }

    val number get() = current.number
    val stations get() = current.stations
    val size get() = stations.size

    const val FORWARD = 1    // 인천 방면 (목록 뒤쪽으로)
    const val BACKWARD = -1  // 소요산 방면

    fun dirName(dir: Int) = "${stations[if (dir == FORWARD) size - 1 else 0].name} 방면"

    fun at(index: Int) = stations[index.coerceIn(0, size - 1)]

    // 위치에서 가장 가까운 역 (번호, 거리 m)
    fun nearest(lat: Double, lng: Double): Pair<Int, Double> =
        stations.indices.map { it to distanceM(lat, lng, stations[it].lat, stations[it].lng) }.minBy { it.second }

    // 두 위경도 사이 거리 (m, 하버사인)
    fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }

    // from 에서 dir 방향으로 몇 정거장 가야 to 인지 (0 = 같은 역, 음수 = 이미 지나온 역)
    fun stopsBetween(from: Int, to: Int, dir: Int) = (to - from) * dir

    // 종점을 넘어가지 않음
    fun step(from: Int, stops: Int, dir: Int) = (from + stops * dir).coerceIn(0, size - 1)

    // dir 방향 종점까지 남은 정거장
    fun ahead(from: Int, dir: Int) = if (dir == FORWARD) size - 1 - from else from

    fun indexOf(name: String) = stations.indexOfFirst { it.name == name }
}

/**
 * 지금 열차 위치.
 *
 * 지하에서 GPS가 잡히지 않아 실제 서비스에서는 역사 비콘·기지국 정보로 위치를 받아야 하는데,
 * 그 부분(주변 탐지)은 이번 구현 범위에서 빠져 있어서 "출발역 + 출발 시각 + 역당 평균 소요 시간"으로 계산한다.
 * 출발역은 하차역 화면에서 역을 길게 눌러 다시 맞출 수 있다.
 */
class TrainClock(val origin: Int, val startedAt: Long, val dir: Int) {
    fun stopsTravelled(now: Long = System.currentTimeMillis()) = (max(0L, now - startedAt) / MS_PER_STOP).toInt()

    fun current(now: Long = System.currentTimeMillis()) = Line.step(origin, stopsTravelled(now), dir)

    // 지금 역을 떠나 다음 역까지 간 정도 (0~1)
    fun progress(now: Long = System.currentTimeMillis()) = (max(0L, now - startedAt) % MS_PER_STOP) / MS_PER_STOP.toFloat()

    // target 역에 닿는 시각. 이미 지났거나 지금 역이면 다음 바퀴가 아니라 지금으로 본다
    fun arrivalAt(target: Int, now: Long = System.currentTimeMillis()): Long {
        val travelled = stopsTravelled(now)
        val ahead = Line.stopsBetween(current(now), target, dir)
        return startedAt + (travelled + ahead) * MS_PER_STOP
    }

    companion object {
        const val MS_PER_STOP = 2 * 60 * 1000L  // 수도권 전철 역간 평균 약 2분
        fun minutesFor(stops: Int) = stops * (MS_PER_STOP / 60_000).toInt()
    }
}

// 받침 유무에 따라 조사 고르기: 사당 → "사당으로", 교대 → "교대로"
fun String.josa(withBatchim: String, without: String): String {
    val c = lastOrNull() ?: return this + without
    if (c !in '가'..'힣') return this + without
    val jong = (c - '가') % 28
    // '으로/로'는 ㄹ 받침(8)도 '로'
    if (withBatchim == "으로" && jong == 8) return this + without
    return this + if (jong != 0) withBatchim else without
}
