package com.example.morningconnect

import kotlin.math.max

class Station(val name: String, val roman: String)

// 예시 노선: 1호선 본선 소요산 ↔ 인천 62개 역 (경원선·서울 지하 구간·경인선). 광명·서동탄·천안 방면 지선은 뺌.
// 순환선이 아니라 양 끝이 종점: 열차는 종점에서 멈추고, 지나온 역은 하차역이 될 수 없음
object Line {
    const val NUMBER = 1
    val stations = listOf(
        Station("소요산", "Soyosan"), Station("동두천", "Dongducheon"), Station("보산", "Bosan"),
        Station("동두천중앙", "Dongducheon Jungang"), Station("지행", "Jihaeng"), Station("덕정", "Deokjeong"),
        Station("덕계", "Deokgye"), Station("양주", "Yangju"), Station("녹양", "Nogyang"), Station("가능", "Ganeung"),
        Station("의정부", "Uijeongbu"), Station("회룡", "Hoeryong"), Station("망월사", "Mangwolsa"),
        Station("도봉산", "Dobongsan"), Station("도봉", "Dobong"), Station("방학", "Banghak"), Station("창동", "Chang-dong"),
        Station("녹천", "Nokcheon"), Station("월계", "Wolgye"), Station("광운대", "Kwangwoon Univ."),
        Station("석계", "Seokgye"), Station("신이문", "Sinimun"), Station("외대앞", "Hankuk Univ. of Foreign Studies"),
        Station("회기", "Hoegi"), Station("청량리", "Cheongnyangni"), Station("제기동", "Jegi-dong"),
        Station("신설동", "Sinseol-dong"), Station("동묘앞", "Dongmyo"), Station("동대문", "Dongdaemun"),
        Station("종로5가", "Jongno 5(o)-ga"), Station("종로3가", "Jongno 3(sam)-ga"), Station("종각", "Jonggak"),
        Station("시청", "City Hall"), Station("서울역", "Seoul Station"), Station("남영", "Namyeong"),
        Station("용산", "Yongsan"), Station("노량진", "Noryangjin"), Station("대방", "Daebang"), Station("신길", "Singil"),
        Station("영등포", "Yeongdeungpo"), Station("신도림", "Sindorim"), Station("구로", "Guro"), Station("구일", "Guil"),
        Station("개봉", "Gaebong"), Station("오류동", "Oryu-dong"), Station("온수", "Onsu"), Station("역곡", "Yeokgok"),
        Station("소사", "Sosa"), Station("부천", "Bucheon"), Station("중동", "Jung-dong"), Station("송내", "Songnae"),
        Station("부개", "Bugae"), Station("부평", "Bupyeong"), Station("백운", "Baegun"), Station("동암", "Dongam"),
        Station("간석", "Ganseok"), Station("주안", "Juan"), Station("도화", "Dohwa"), Station("제물포", "Jemulpo"),
        Station("도원", "Dowon"), Station("동인천", "Dongincheon"), Station("인천", "Incheon"),
    )
    val size get() = stations.size

    const val FORWARD = 1    // 인천 방면 (목록 뒤쪽으로)
    const val BACKWARD = -1  // 소요산 방면

    fun dirName(dir: Int) = "${stations[if (dir == FORWARD) size - 1 else 0].name} 방면"

    fun at(index: Int) = stations[index.coerceIn(0, size - 1)]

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
