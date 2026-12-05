package com.example.morningconnect

import org.json.JSONObject

/**
 * 오늘의 룩: 상의 · 하의 · 신발 · 가방 · 모자 색만 고름 (종류는 고르지 않음). 아바타는 이 색으로 그림 ([toAvatarLook]).
 * 같은 칸 사람만 봄. 색 번호는 [CLOTH_COLORS] 그대로. 안 고른 부위는 null (가방·모자는 안 고르면 없음).
 * 나중에 소품 태그·좌석 같은 단서를 붙이기 쉽게 따로 둠 (좌석은 [TodaySeat]).
 */
data class ColorStripLook(
    val top: Int? = null,
    val bottom: Int? = null,
    val shoes: Int? = null,
    val bag: Int? = null,
    val hat: Int? = null,
    val updatedAt: Long = 0L,
    val bagStyle: Int = BACKPACK,  // 가방을 고른 때만 의미: 백팩(등) / 숄더백(어깨) / 손가방(손)
    val bag2: Int? = null,         // 가방을 하나 더 들었을 때 (예: 크로스백 + 손가방). 없으면 null
    val bag2Style: Int = HAND,
) {
    val parts get() = listOf(top, bottom, shoes, bag, hat)
    val isEmpty get() = parts.all { it == null } && bag2 == null

    fun color(part: Int) = parts[part]
    fun with(part: Int, color: Int?) = when (part) {
        TOP -> copy(top = color)
        BOTTOM -> copy(bottom = color)
        SHOES -> copy(shoes = color)
        BAG -> copy(bag = color)
        else -> copy(hat = color)
    }

    val bagStyleName get() = BAG_STYLES[bagStyle.coerceIn(BAG_STYLES.indices)]
    val bag2StyleName get() = BAG_STYLES[bag2Style.coerceIn(BAG_STYLES.indices)]

    // 두 번째 가방 이름 ("흰색 손가방"), 없으면 null
    fun bag2Label() = bag2?.let { "${SHORT_NAMES[it]} $bag2StyleName" }

    // 부위 하나의 이름: 상의·하의·신발은 색만 ("검정"), 가방은 종류까지 ("갈색 숄더백"), 모자는 "갈색 모자"
    fun partLabel(part: Int): String? = color(part)?.let { c ->
        when {
            part == BAG -> "${SHORT_NAMES[c]} $bagStyleName"
            part >= BAG -> "${SHORT_NAMES[c]} ${PARTS[part]}"
            else -> SHORT_NAMES[c]
        }
    }

    // "검정 · 청 · 흰색 · 갈색 가방" (고른 부위만)
    fun summary() = (PARTS.indices.mapNotNull(::partLabel) + listOfNotNull(bag2Label())).joinToString(" · ")

    // 화면 읽기: "상의 검정, 하의 청, 신발 선택 안 함, 가방 없음, 모자 없음"
    fun spoken() = PARTS.indices.joinToString(", ") { i ->
        val c = parts[i]
        "${PARTS[i]} ${c?.let { SHORT_NAMES[it] + if (i == BAG) " $bagStyleName" else "" } ?: if (i >= BAG) "없음" else "선택 안 함"}"
    } + (bag2Label()?.let { ", 가방 하나 더 $it" } ?: "")

    // 블루투스: 부위마다 4비트 (15 = 안 고름) → 상의 | 하의<<4 | 신발<<8 | 가방<<12 | 모자<<16 (20비트, 그 위 4비트는 호선)
    // 가방 종류는 여기 넣지 않음: 같은 메시지의 아바타 룩(가방 kind)으로 이미 감 → Handoff.partnerColorLook
    fun pack() = parts.foldIndexed(0) { i, acc, c -> acc or ((c ?: NONE_BITS) shl (i * 4)) }

    fun toJson(): JSONObject = JSONObject().apply {
        top?.let { put("t", it) }; bottom?.let { put("b", it) }; shoes?.let { put("s", it) }
        bag?.let { put("g", it) }; hat?.let { put("h", it) }
        put("gs", bagStyle)
        bag2?.let { put("g2", it) }; put("gs2", bag2Style)
        put("at", updatedAt)
    }

    companion object {
        const val TOP = 0
        const val BOTTOM = 1
        const val SHOES = 2
        const val BAG = 3
        const val HAT = 4
        val PARTS = listOf("상의", "하의", "신발", "가방", "모자")
        const val PACK_BYTES = 3  // 블루투스로 보낼 때 (5부위 × 4비트 = 20비트 + 호선 4비트)
        private const val NONE_BITS = 15

        // 가방 종류 (번호는 블루투스·저장 값이라 순서 바꾸지 않기). 아바타 그림 이름과 같음
        const val BACKPACK = 0  // 등에 메는
        const val SHOULDER = 1  // 어깨에 메는
        const val HAND = 2      // 손에 드는
        val BAG_STYLES = listOf("백팩", "숄더백", "손가방")
        val BAG_STYLE_HINTS = listOf("등에 메요", "어깨에 메요", "손에 들어요")

        // 짧은 색 이름 (요약 · 화면 읽기). CLOTH_COLORS 순서
        val SHORT_NAMES = listOf("검정", "흰색", "회색", "베이지", "갈색", "남색", "청", "하늘", "초록", "카키", "빨강", "노랑")

        // 가방 종류는 pack 에 없음: 따로 받은 값 (모르면 백팩)
        fun unpack(bits: Int, bagStyle: Int = BACKPACK): ColorStripLook {
            fun part(i: Int) = ((bits shr (i * 4)) and 0xF).takeIf { it in CLOTH_COLORS.indices }
            return ColorStripLook(part(0), part(1), part(2), part(3), part(4), bagStyle = bagStyle)
        }

        fun bagStyleOf(bag: Item) = when (bag.kind) { "숄더백" -> SHOULDER; "에코백", "손가방" -> HAND; else -> BACKPACK }

        // 예전 오늘의 룩(아바타)에서 옮김: 색만 (가방·모자는 썼을 때만). 가방 종류는 비슷한 쪽으로
        fun from(look: Look) = ColorStripLook(
            look["상의"].color, look["하의"].color, look["신발"].color,
            look["가방"].takeIf { it.worn }?.color, look["모자"].takeIf { it.worn }?.color,
            bagStyle = bagStyleOf(look["가방"]),
            bag2 = look.items["가방2"]?.takeIf { it.worn }?.color,
            bag2Style = look.items["가방2"]?.let(::bagStyleOf) ?: HAND,
        )

        fun fromJson(o: JSONObject): ColorStripLook {
            fun c(key: String) = if (o.has(key)) o.optInt(key).takeIf { it in CLOTH_COLORS.indices } else null
            val style = o.optInt("gs", BACKPACK).takeIf { it in BAG_STYLES.indices } ?: BACKPACK
            val style2 = o.optInt("gs2", HAND).takeIf { it in BAG_STYLES.indices } ?: HAND
            return ColorStripLook(c("t"), c("b"), c("s"), c("g"), c("h"), o.optLong("at"), style, c("g2"), style2)
        }
    }
}

// 아바타는 그대로 쓰되 고른 색만으로 그림: 기본 모양 (티셔츠 · 바지 · 운동화 · 가방 종류대로 · 캡모자).
// 상의·하의·신발을 안 고르면 회색 (화면에는 '선택 안 함' 글자를 함께), 가방·모자를 안 고르면 그리지 않음
fun ColorStripLook.toAvatarLook(): Look = Look(
    mapOf(
        "상의" to Item(top ?: UNPICKED, "티셔츠"),
        "하의" to Item(bottom ?: UNPICKED, "바지"),
        "신발" to Item(shoes ?: UNPICKED, "운동화"),
        "가방" to (bag?.let { Item(it, bagStyleName) } ?: Item(0, NONE)),
        "모자" to (hat?.let { Item(it, "캡모자") } ?: Item(0, NONE)),
    ) + listOfNotNull(bag2?.let { "가방2" to Item(it, bag2StyleName) })
)

private const val UNPICKED = 2  // 회색

// 가짜 승객의 오늘의 룩: 상의·하의는 꼭, 신발·가방·모자는 가끔 안 고름
fun randomColorLook(random: kotlin.random.Random): ColorStripLook {
    fun some() = if (random.nextInt(3) == 0) null else random.nextInt(CLOTH_COLORS.size)
    return ColorStripLook(
        random.nextInt(CLOTH_COLORS.size), random.nextInt(CLOTH_COLORS.size), some(), some(), some(),
        bagStyle = random.nextInt(ColorStripLook.BAG_STYLES.size),
        bag2 = if (random.nextInt(4) == 0) random.nextInt(CLOTH_COLORS.size) else null,
        bag2Style = ColorStripLook.HAND,
    )
}
