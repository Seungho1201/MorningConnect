package com.example.morningconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 미니게임 규칙: 같은 seed 면 모든 폰에 같은 문제, 판정·순위가 맞는지
class MiniGameTest {
    @Test
    fun chosung_andSameInitialStationsCount() {
        assertEquals("ㄱㄴ", chosung("강남"))
        assertEquals("ㅅㅇㄷㅇㄱ", chosung("서울대입구"))
        assertTrue(chosungCorrect("신길", "석계"))   // ㅅㄱ 둘 다 1호선 역이라 정답
        assertTrue(chosungCorrect("구로", " 구로 "))
        assertFalse(chosungCorrect("구로", "구일"))
        assertFalse(chosungCorrect("구로", "가락"))   // 초성은 같지만 1호선 역이 아님
    }

    @Test
    fun sameSeed_sameQuestionsOnEveryPhone() {
        assertEquals(chosungQuestions(42), chosungQuestions(42))
        assertEquals(Line.size, chosungQuestions(42).toSet().size)
        assertEquals(stationsStart(7), stationsStart(7))
        // 먼 종점 쪽으로 출발
        repeat(20) { seed -> stationsStart(seed).let { (s, d) -> assertTrue(Line.ahead(s, d) >= Line.size / 2 - 1) } }
        assertEquals(reactionDelays(3), reactionDelays(3))
        assertTrue(reactionDelays(3).all { it in 1_500L until 4_000L })
        val secret = baseballSecret(5)
        assertEquals(secret, baseballSecret(5))
        assertTrue(baseballValid(secret))
    }

    @Test
    fun baseball_judges() {
        assertEquals(3 to 0, baseballJudge("123", "123"))
        assertEquals(1 to 2, baseballJudge("123", "132"))
        assertEquals(0 to 0, baseballJudge("123", "456"))
        assertFalse(baseballValid("112"))
        assertFalse(baseballValid("012"))
        assertFalse(baseballValid("12"))
    }

    @Test
    fun ranking_putsFailLastAndRespectsDirection() {
        assertEquals(listOf(5, 9, MiniGame.FAIL), listOf(9, MiniGame.FAIL, 5).sortedWith(MiniGame.BASEBALL.order))
        assertEquals(listOf(7, 3, 0), listOf(3, 0, 7).sortedWith(MiniGame.CHOSUNG.order))
        assertEquals("한 명 더 오면 바로 시작해요", MiniGame.CHOSUNG.waitingText(3, 7))
        assertEquals("곧 시작해요", MiniGame.CHOSUNG.waitingText(2, 2))   // 칸에 둘뿐이면 둘이 모이면 시작
        assertEquals(2, MiniGame.BASEBALL.startTarget(7))
    }
}
