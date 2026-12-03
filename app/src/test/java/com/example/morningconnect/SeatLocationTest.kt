package com.example.morningconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 내 자리: 위치 문장 · 블루투스 번호 · 한 줄 룩 (JSON 은 안드로이드 org.json 이라 Robolectric)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SeatLocationTest {
    private fun say(side: Side, section: Int) = SeatLocation.describe(SeatLocation(side, section))

    @Test
    fun sentences() {
        assertEquals("왼쪽 줄, 앞쪽 끝 노약자석", say(Side.LEFT, 0))
        assertEquals("왼쪽 줄, 1번과 2번 문 사이", say(Side.LEFT, 1))
        assertEquals("오른쪽 줄, 2번과 3번 문 사이", say(Side.RIGHT, 2))
        assertEquals("오른쪽 줄, 3번과 4번 문 사이", say(Side.RIGHT, 3))
        assertEquals("오른쪽 줄, 뒤쪽 끝 노약자석", say(Side.RIGHT, 4))
    }

    @Test
    fun shortLabel() {
        assertEquals("왼쪽 앞 끝", SeatLocation(Side.LEFT, 0).short())
        assertEquals("오른쪽 2·3번 문 사이", SeatLocation(Side.RIGHT, 2).short())
        assertEquals("왼쪽 뒤 끝", SeatLocation(Side.LEFT, 4).short())
    }

    @Test
    fun codeRoundTrip_everyBlock() {
        val all = Side.entries.flatMap { side -> CAR_LAYOUT.indices.map { SeatLocation(side, it) } }
        assertEquals(SeatLocation.COUNT, all.size)
        assertEquals(all.indices.toList(), all.map { it.code })
        all.forEach { assertEquals(it, SeatLocation.fromCode(it.code)) }
        assertNull(SeatLocation.fromCode(-1))
        assertNull(SeatLocation.fromCode(all.size))
    }

    @Test
    fun lookLine_andTags() {
        val look = LookSummary(0, "패딩", 6, "청바지", setOf(LookTag.GLASSES, LookTag.BACKPACK))
        assertEquals("검정 패딩 · 청바지 · 백팩 · 안경", look.line())  // 태그는 정해진 순서
        assertEquals(setOf(LookTag.GLASSES, LookTag.BACKPACK), LookTag.fromBits(LookTag.toBits(look.tags)))
        assertEquals("남색 코트 · 회색 슬랙스", LookSummary(5, "코트", 2, "슬랙스").line())
    }

    @Test
    fun oldAvatarLook_becomesOneLine() {
        // 예전 아바타: 상의·하의만 옮기고 신발·가방·모자는 버림
        val old = Look.DEFAULT.with("상의", Item(5, "코트")).with("가방", Item(0, "백팩"))
        val s = LookSummary.from(old)
        assertEquals(LookSummary(5, "코트", 6, "청바지"), s)
        assertEquals("남색 코트 · 청바지", s.line())
        // 다시 오늘의 룩에 넣어도 신발·가방·모자는 그대로
        assertEquals(old, s.applyTo(old))
    }

    @Test
    fun todaySeat_json() {
        val seat = TodaySeat(SeatLocation(Side.RIGHT, 2), LookSummary(1, "니트", 3, "면바지", setOf(LookTag.UMBRELLA)), 123L)
        assertEquals(seat, TodaySeat.fromJson(seat.toJson(), Look.DEFAULT))
        assertNull(TodaySeat.fromJson(null, Look.DEFAULT))
    }
}

// 오늘의 룩 색상 띠: 요약 · 블루투스 4비트 · 예전 아바타에서 옮기기
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ColorStripLookTest {
    @Test
    fun summary_onlyPickedParts() {
        assertEquals("검정 · 청 · 흰색", ColorStripLook(0, 6, 1).summary())
        assertEquals("검정 · 흰색", ColorStripLook(top = 0, shoes = 1).summary())  // 하의 안 고름
        assertEquals("", ColorStripLook().summary())
        assertTrue(ColorStripLook().isEmpty)
        assertEquals("상의 남색, 하의 선택 안 함, 신발 노랑, 가방 없음, 모자 없음", ColorStripLook(5, null, 11).spoken())
        assertEquals("검정 · 청 · 갈색 가방 · 빨강 모자", ColorStripLook(0, 6, null, 4, 10).summary())
    }

    @Test
    fun pack_roundTrip_withUnpicked() {
        listOf(ColorStripLook(0, 6, 1), ColorStripLook(11, null, 3, 4, 10), ColorStripLook()).forEach {
            assertEquals(it, ColorStripLook.unpack(it.pack()))
        }
    }

    @Test
    fun fromOldAvatar_colorsOnly() {
        val old = Look.DEFAULT.with("상의", Item(5, "코트")).with("신발", Item(2, "부츠"))
        assertEquals(ColorStripLook(5, 6, 2), ColorStripLook.from(old))
        // 다시 아바타 모델에 넣으면 색만 바뀌고 종류·가방·모자는 그대로
        // 고른 색으로 기본 모양 아바타 (가방·모자는 고른 것만)
        val avatar = ColorStripLook(top = 0, bag = 4).toAvatarLook()
        assertEquals(Item(0, "티셔츠"), avatar["상의"])
        assertEquals(Item(4, "백팩"), avatar["가방"])
        assertTrue(!avatar["모자"].worn)
    }

    @Test
    fun json_roundTrip() {
        val s = ColorStripLook(3, null, 7, 4, null, 99L)
        assertEquals(s, ColorStripLook.fromJson(s.toJson()))
    }
}
