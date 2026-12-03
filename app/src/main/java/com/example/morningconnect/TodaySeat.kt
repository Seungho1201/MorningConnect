package com.example.morningconnect

import org.json.JSONObject

/**
 * 내 좌석: 칸 안 대략 위치. 좌석 하나하나가 아니라 줄(왼쪽/오른쪽) × 구간(문 사이)만 고름.
 *
 * 칸 배치 = 서울 지하철 일반 전동차, 한 줄(진행 방향 앞쪽부터):
 *   앞 끝(노약자석 3석) · 문1 · 7석 · 문2 · 7석 · 문3 · 7석 · 문4 · 뒤 끝(노약자석 3석)
 * 노선·차량마다 다르면 [CAR_LAYOUT] 만 바꾸면 됨 (구간마다 좌석 수, 문은 구간 사이마다 하나). 그림에서 구간 폭에 씀.
 */
val CAR_LAYOUT = intArrayOf(3, 7, 7, 7, 3)

// 진행 방향 기준 왼쪽 줄 / 오른쪽 줄
enum class Side(val label: String) { LEFT("왼쪽"), RIGHT("오른쪽") }

/** section: 0 = 앞쪽 끝(노약자석), 1~ = 문 사이 (n번과 n+1번 문 사이), 마지막 = 뒤쪽 끝(노약자석) */
data class SeatLocation(val side: Side, val section: Int) {
    init {
        require(section in CAR_LAYOUT.indices)
    }

    val isPriority get() = section == 0 || section == CAR_LAYOUT.lastIndex

    // 블루투스로 보낼 한 바이트: 왼쪽 줄 0..4, 오른쪽 줄 5..9
    val code get() = side.ordinal * CAR_LAYOUT.size + section

    /** 사람이 읽는 위치 문장 (화면 · 화면 읽기 공통). [describe] 참고 */
    fun sentence() = describe(this)

    // 짧게: "왼쪽 1·2번 문 사이" · "왼쪽 앞 끝"
    fun short(): String = when (section) {
        0 -> "${side.label} 앞 끝"
        CAR_LAYOUT.lastIndex -> "${side.label} 뒤 끝"
        else -> "${side.label} ${section}·${section + 1}번 문 사이"
    }

    companion object {
        val COUNT = CAR_LAYOUT.size * Side.entries.size

        fun fromCode(code: Int): SeatLocation? =
            if (code < 0 || code >= COUNT) null
            else SeatLocation(Side.entries[code / CAR_LAYOUT.size], code % CAR_LAYOUT.size)

        /**
         * 위치 문장 (순수 함수). 문 번호는 진행 방향 앞쪽부터 1, 2, …
         * - 끝 구간: "왼쪽 줄, 앞쪽 끝 노약자석"
         * - 문 사이: "왼쪽 줄, 2번과 3번 문 사이"
         */
        fun describe(seat: SeatLocation): String {
            val s = "${seat.side.label} 줄"
            return when (seat.section) {
                0 -> "$s, 앞쪽 끝 노약자석"
                CAR_LAYOUT.lastIndex -> "$s, 뒤쪽 끝 노약자석"
                else -> "$s, ${seat.section}번과 ${seat.section + 1}번 문 사이"
            }
        }
    }
}

// 한 줄 룩에 붙이는 눈에 띄는 것 (여러 개 고름)
enum class LookTag(val label: String) {
    BACKPACK("백팩"), EARPHONES("이어폰"), GLASSES("안경"), CAP("모자"), SCARF("목도리"), SHOPPING_BAG("쇼핑백"), UMBRELLA("우산");

    companion object {
        // 블루투스용 한 바이트 (태그마다 한 비트)
        fun toBits(tags: Set<LookTag>) = tags.fold(0) { acc, t -> acc or (1 shl t.ordinal) }
        fun fromBits(bits: Int) = entries.filter { bits and (1 shl it.ordinal) != 0 }.toSet()
    }
}

/**
 * 한 줄 룩: 상의·하의 색과 종류 + 태그. 색 번호는 [CLOTH_COLORS], 종류는 [LookCatalog] 의 상의·하의를 그대로 씀.
 * 상의·하의는 오늘의 룩([Look])에도 같이 저장해서, 오픈톡 이름("남색 코트")·블루투스 인상착의와 맞춤.
 */
data class LookSummary(
    val topColor: Int, val topType: String,
    val bottomColor: Int, val bottomType: String,
    val tags: Set<LookTag> = emptySet(),
) {
    val top get() = Item(topColor, topType)
    val bottom get() = Item(bottomColor, bottomType)

    // "검정 패딩 · 청바지 · 백팩 · 안경"
    fun line() = (listOf(top.label(), bottom.label()) + tags.sortedBy { it.ordinal }.map { it.label }).joinToString(" · ")

    // 오늘의 룩에 상의·하의를 옮김 (신발·가방·모자는 그대로)
    fun applyTo(look: Look) = look.with("상의", top).with("하의", bottom)

    fun toJson(): JSONObject = JSONObject()
        .put("tc", topColor).put("tt", topType).put("bc", bottomColor).put("bt", bottomType)
        .put("tags", LookTag.toBits(tags))

    companion object {
        val TOP_TYPES get() = LookCatalog.kinds.getValue("상의")
        val BOTTOM_TYPES = listOf("청바지", "슬랙스", "면바지", "반바지", "치마", "트레이닝")  // '바지'(예전 값)는 고를 수 없음

        // 예전 오늘의 룩(아바타)에서 옮겨 옴: 상의·하의만, 신발·가방·모자는 버림
        fun from(look: Look, tags: Set<LookTag> = emptySet()) =
            LookSummary(look["상의"].color, look["상의"].kind, look["하의"].color, look["하의"].kind, tags)

        fun fromJson(o: JSONObject?, fallback: Look): LookSummary {
            if (o == null) return from(fallback)
            val colors = CLOTH_COLORS.indices
            val tt = o.optString("tt").takeIf { it in LookCatalog.kinds.getValue("상의") } ?: fallback["상의"].kind
            val bt = o.optString("bt").takeIf { it in LookCatalog.kinds.getValue("하의") } ?: fallback["하의"].kind
            return LookSummary(
                o.optInt("tc", fallback["상의"].color).coerceIn(colors), tt,
                o.optInt("bc", fallback["하의"].color).coerceIn(colors), bt,
                LookTag.fromBits(o.optInt("tags")),
            )
        }
    }
}

// 저장되는 내 자리 (자리는 꼭, 룩은 선택)
data class TodaySeat(val location: SeatLocation, val look: LookSummary, val updatedAt: Long = System.currentTimeMillis()) {
    fun toJson(): JSONObject = JSONObject()
        .put("seat", location.code).put("look", look.toJson()).put("at", updatedAt)

    companion object {
        fun fromJson(o: JSONObject?, fallbackLook: Look): TodaySeat? {
            o ?: return null
            val loc = SeatLocation.fromCode(o.optInt("seat", -1)) ?: return null
            return TodaySeat(loc, LookSummary.fromJson(o.optJSONObject("look"), fallbackLook), o.optLong("at"))
        }
    }
}

// 상대(자리 넘겨줄 분)를 찾는 한 줄: 오늘의 룩 색 "검정 · 청 · 흰색"
// TODO(동료 담당): 넘겨주는 분의 좌석 문장(h.partnerSeatLocation?.sentence())도 여기에 붙이기
fun partnerText(h: Handoff): String = h.partnerColorLook?.summary().orEmpty()
