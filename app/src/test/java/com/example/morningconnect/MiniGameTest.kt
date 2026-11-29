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
        assertTrue(chosungCorrect("사당", "신당"))   // ㅅㄷ 둘 다 정답
        assertTrue(chosungCorrect("강남", " 강남 "))
        assertFalse(chosungCorrect("강남", "강변"))
        assertFalse(chosungCorrect("강남", "가나"))   // 2호선 역이 아님
    }

    @Test
    fun sameSeed_sameQuestionsOnEveryPhone() {
        assertEquals(chosungQuestions(42), chosungQuestions(42))
        assertEquals(Line2.size, chosungQuestions(42).toSet().size)
        assertEquals(stationsStart(7), stationsStart(7))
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
