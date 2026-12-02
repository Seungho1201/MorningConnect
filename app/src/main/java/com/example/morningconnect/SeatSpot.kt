package com.example.morningconnect

import org.json.JSONObject

/**
 * 지금 앉아 있는지, 앉아 있다면 칸 안의 대략 위치 (진행 방향 기준).
 * side: 0 진행 방향 왼쪽 줄, 1 오른쪽 줄
 * block: 문 사이 구간. 0 앞 끝(노약자석) · 1 앞쪽 의자 · 2 가운데 의자 · 3 뒤쪽 의자 · 4 뒤 끝(노약자석)
 */
class SeatSpot(val seated: Boolean, val side: Int = 0, val block: Int = 2, val at: Long = System.currentTimeMillis()) {

    // 앉아 있는데 칸 안 위치를 아직 안 고름 (자리를 막 받았을 때)
    val spotKnown get() = side >= 0 && block >= 0

    // 홈 칩·시트 요약: "앉아 있음 · 왼쪽 가운데" / "앉아 있음" / "서 있음"
    fun label() = when {
        !seated -> "서 있음"
        spotKnown -> "앉아 있음 · ${where()}"
        else -> "앉아 있음"
    }

    fun where() = "${SIDES[side]} ${BLOCKS[block]}"

    // 블루투스로 보낼 때 한 바이트 (줄 × 5 + 구간, 모르면 -1)
    val code get() = if (seated && spotKnown) side * BLOCKS.size + block else -1

    fun toJson(): JSONObject = JSONObject().put("seated", seated).put("side", side).put("block", block).put("at", at)

    companion object {
        const val UNKNOWN = -1
        val SIDES = listOf("왼쪽", "오른쪽")
        val BLOCKS = listOf("앞 끝", "앞쪽", "가운데", "뒤쪽", "뒤 끝")

        // code → 위치 (모르면 null)
        fun fromCode(c: Int): SeatSpot? =
            if (c < 0 || c >= SIDES.size * BLOCKS.size) null else SeatSpot(true, c / BLOCKS.size, c % BLOCKS.size)

        fun fromJson(o: JSONObject?): SeatSpot? = o?.let {
            runCatching {
                SeatSpot(
                    it.getBoolean("seated"),
                    it.optInt("side").let { v -> if (v == UNKNOWN) v else v.coerceIn(SIDES.indices) },
                    it.optInt("block", 2).let { v -> if (v == UNKNOWN) v else v.coerceIn(BLOCKS.indices) },
                    it.optLong("at"),
                )
            }.getOrNull()
        }
    }
}
